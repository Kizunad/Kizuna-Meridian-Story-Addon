package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.server.FameRules.Visitor;
import dev.kizuna.meridian.story.server.StoryProgress;
import dev.kizuna.playeranimation.client.PlayerAnimationClient;
import dev.kizuna.playeranimation.client.PlayerPlayback;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 剧情人物「走来」和「挨打有反应」的真客户端录像（任务 V012-G，用户 12-15）。人都走正式的请人、挂反应那条路，玩家真挥拳打：
 * 慕名行商从远处走来、挨打求饶、再挨打逃走；借宿脚夫烤着火挨打就逃；赏金客挨打拔兵器还手；周前辈挨打还手、真打着玩家。
 * 每段拍两遍：侧面跟拍（不画玩家）、玩家身后偏一侧的第三人称（两个人都在画面里）。周前辈把人打得贴到石柱上，
 * 身后机位会顶到玩家头上，第二遍改用侧面全景（{@link Shot#PAIR}，两个人都入画）；只重拍他用场景 npc-react-zhou。
 * 每刻存一帧到 ../npc-react-frames/&lt;段&gt;-&lt;机位&gt;/，frames.tsv 记这一帧属于哪一节、世界刻、相距、玩家挨了几下、他正在播的片段。
 */
public final class NpcReactRecording implements FabricClientGameTest {
    private static final String SCENE = "npc-react";
    private static final String ZHOU_SCENE = "npc-react-zhou";
    private static final Path FRAMES = Path.of("../npc-react-frames");
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("meridian_story/react-recording");
    private static final int WIDTH = 960;
    private static final int HEIGHT = 540;
    private static final int CAMERA_FOV = 60;
    private static final int RENDER_CHUNKS = 8;
    private static final int SETTLE = 40;
    private static final int TAKE_APART = 640;
    private static final int WAIT_LIMIT = 2400;
    /** 动手前让人站一会儿，看得出打之前是什么样。 */
    private static final int BEFORE_HIT = 60;
    /** 求饶跪下、拜完（剪辑 1.65 秒）再看一会儿；求饶一共 80 刻，第二下要落在这之前。 */
    private static final int PLEAD_LOOK = 60;
    private static final int FLEE_TICKS = 240;
    private static final double FLEE_SEEN = 30;
    private static final int FIGHT_TICKS = 500;
    /** 打着玩家这么多下就够看了。 */
    private static final int BLOWS = 3;
    private static final int AFTER_BLOWS = 30;
    private static final double SMOOTH = 0.12;
    /** 身后机位：他在画面里离玩家身子至少偏开这么多格；偏角夹在这两个数之间。 */
    private static final double BESIDE = 1.3;
    private static final double TURN_FAR = 12;
    private static final double TURN_NEAR = 65;
    private static final double EYE = 1.62;
    private static final BlockPos GRAVE = new BlockPos(-20, 64, -20);
    private static final int GRAVE_LIMIT = 2400;
    private static final int STANDOFF = 2;

    private static final List<String> FAULTS = new ArrayList<>();
    /** 正在拍的这位打中玩家几下（真掉了血的才算）。 */
    private static volatile UUID filmed;
    private static volatile int blows;

    /** SIDE 侧面跟他一个人；BACK 玩家身后；PAIR 侧面对着两人正中，打人的和挨打的都在画面里。 */
    private enum Shot { SIDE, BACK, PAIR }

    /** 侧面全景：离两人正中多远、从低到高依次试的机高（前面有东西挡着就升高）。 */
    private static final double PAIR_BACK = 4.2;
    private static final double[] PAIR_RISES = {0.9, 1.8, 2.8, 3.8};

    /** 固定在世界里的机位；镜头实体仍是本地玩家，所以玩家照样画出来。 */
    public record View(float yaw, float pitch, double x, double y, double z) { }

    private static volatile View view;

    /** 此刻的侧面全景机位，没在拍这种就是空；录像相机 mixin 来取。 */
    public static View view() {
        return view;
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        String scene = System.getProperty("meridian.story.scene");
        if (!SCENE.equals(scene) && !ZHOU_SCENE.equals(scene)) {
            return;
        }
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (entity instanceof ServerPlayer && taken > 0 && source.getEntity() != null
                    && source.getEntity().getUUID().equals(filmed)) {
                blows++;
            }
        });
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            prepare(context, host);
            int slot = 0;
            for (Shot shot : SCENE.equals(scene) ? List.of(Shot.SIDE, Shot.BACK) : List.<Shot>of()) {
                new Take(context, host, "admirer", shot, slot++).film(this::admirer,
                        "gesture_react_plead", "gesture_react_plead_rise");
                new Take(context, host, "footman", shot, slot++).film(this::footman, "gesture_react_panic");
                new Take(context, host, "hunter", shot, slot++).film(this::hunter, "gesture_react_hunter_raise");
            }
            buildGrave(context, host);
            for (Shot shot : List.of(Shot.SIDE, Shot.PAIR)) {
                new Take(context, host, "zhou", shot, -1).film(this::zhou, "gesture_react_draw_bare");
            }
            // 每段录完再一起报：一段有毛病不白费后面几段。
            isTrue(FAULTS.isEmpty(), "录像有毛病：%s", String.join("；", FAULTS));
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void prepare(ClientGameTestContext context, TestServerContext host) {
        host.runOnServer(server -> {
            var player = player(server);
            run(server, "meridian debug origin set " + player.getScoreboardName() + " " + PhysiqueScene.ORDINARY);
            // 和平难度打不到玩家，赏金客还会被清走。
            server.setDifficulty(Difficulty.NORMAL, true /* forced */);
            var level = server.overworld();
            level.getGameRules().set(GameRules.SPAWN_MONSTERS, false /* value */, server);
            var enemies = new ArrayList<Entity>();
            for (var entity : level.getAllEntities()) {
                if (entity instanceof Enemy) {
                    enemies.add(entity);
                }
            }
            enemies.forEach(Entity::discard);
        });
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        host.runCommand("gamerule advance_time false");
        host.runCommand("gamemode survival @a");
        // 要看他真打着人：伤害只减轻，不减光。
        host.runCommand("effect give @a resistance infinite 2 true");
        host.runCommand("effect give @a regeneration infinite 2 true");
        host.runCommand("effect give @a saturation infinite 2 true");
        context.runOnClient(client -> {
            client.options.fov().set(CAMERA_FOV);
            client.options.renderDistance().set(RENDER_CHUNKS);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
        for (int tick = 0; !host.computeOnServer(server -> {
            var player = player(server);
            return StoryChat.wuxia.records.read(player).isPresent() && fame().record(player).isPresent()
                    && CrisisEncounters.current(player).isPresent();
        }); tick++) {
            isTrue(tick < WAIT_LIMIT, "剧情进度和来犯记录没接上");
            context.waitTick();
        }
    }

    // ---- 四位 ----

    private void admirer(Take take) {
        take.server(server -> StoryChat.wuxia.records.change(player(server), (journey, day) -> {
            var builder = journey.toBuilder().setMorality(70);
            for (int i = 0; i < 2; i++) {
                builder.putLedger("recording/" + i + "/act", WuxiaEntry.newBuilder().setDelta(10).build());
            }
            return Optional.of(builder.build());
        }));
        take.visitor(Visitor.ADMIRER, "walk-in");
        take.idle(BEFORE_HIT);
        take.section("plead");
        take.idle(BEFORE_HIT);
        take.strike();
        take.idle(PLEAD_LOOK);
        take.strike();
        take.flee();
    }

    private void footman(Take take) {
        // 养路人的宿地：身边一堆篝火，进度写到借宿那一章。只在这里拼进度，请人、坐下、挂反应都走 RoadFootman。
        var camp = take.compute(server -> {
            var player = player(server);
            var fire = player.blockPosition().relative(player.getDirection(), STANDOFF + 1);
            player.level().setBlockAndUpdate(fire, Blocks.CAMPFIRE.defaultBlockState());
            return fire;
        });
        var store = new StoryStore();
        Predicate<MinecraftServer> lodging = server -> {
            var player = player(server);
            store.ready(player, PhysiqueScene.ORDINARY);
            var view = store.read(player).orElseThrow();
            var progress = view.progress().toBuilder()
                    .putLines(LoneStarRoad.LINE, StoryProgress.begin("lodge", 0))
                    .setRoad(view.progress().getRoad().toBuilder().setCamp(camp.asLong()))
                    .build();
            RoadFootman.tick(player, new StoryStore.View(view.body(), progress, view.facts(), view.crisis()));
            return RoadFootman.visitor(player) != null;
        };
        take.await("脚夫没来", lodging);
        take.cast(server -> RoadFootman.visitor(player(server)));
        take.await("脚夫没走到火边坐下", server -> {
            lodging.test(server);
            var guest = RoadFootman.visitor(player(server));
            return guest != null && guest.entityTags().stream().anyMatch(tag -> tag.endsWith("footman_seated"));
        });
        take.section("flee");
        take.idle(BEFORE_HIT);
        take.strike();
        take.flee();
        take.server(server -> RoadFootman.leave(player(server)));
    }

    private void hunter(Take take) {
        take.visitor(Visitor.BOUNTY_HUNTER, null);
        take.section("fight");
        take.idle(BEFORE_HIT);
        take.strike();
        take.fight();
    }

    private void zhou(Take take) {
        take.server(server -> {
            var level = server.overworld();
            var player = player(server);
            var site = GraveSite.get(level);
            var feet = site.guest().east(STANDOFF);
            player.teleportTo(level, feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, Set.of(), 90, 0,
                    false /* resetCamera */);
        });
        take.pause(SETTLE);
        var id = UUID.randomUUID();
        take.cast(server -> {
            // 和 GraveVisits 请他到冢边时一样装扮、挂反应；这里不等抽签。
            var site = GraveSite.get(server.overworld());
            var friend = HumanoidVisitors.arrive(server.overworld(), site.guest(), id,
                    Component.translatable("story.meridian_story.friend.name")).orElseThrow();
            StorySkins.dress(friend, "friend_zhou");
            StoryReactions.assign(friend, StoryReactions.ELDER, GraveVisits.LINE, site.guest());
            friend.addTag(GraveVisits.FRIEND);
            StoryPoses.pose(friend, StoryPoses.HANDS_BEHIND);
            StoryPoses.face(friend, player(server).position());
            return friend;
        });
        take.section("fight");
        take.idle(BEFORE_HIT);
        take.strike();
        take.fight();
    }

    private static void buildGrave(ClientGameTestContext context, TestServerContext host) {
        String reserved = host.computeOnServer(server -> {
            var level = server.overworld();
            var player = player(server);
            level.getChunkAt(GRAVE);
            var ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, GRAVE);
            player.teleportTo(level, ground.getX(), ground.getY(), ground.getZ(), Set.of(), 0, 0,
                    false /* resetCamera */);
            return GraveSite.get(level).reserve(level, GRAVE).toString();
        });
        for (int tick = 0; !host.computeOnServer(server -> {
            var site = GraveSite.get(server.overworld());
            site.advance(server.overworld());
            return site.anchor().isPresent();
        }); tick++) {
            isTrue(tick < GRAVE_LIMIT, "平地 %d 刻内没有建成剑冢：%s", GRAVE_LIMIT, reserved);
            context.waitTick();
        }
    }

    // ---- 一段录像 ----

    private static final class Take {
        private final ClientGameTestContext context;
        private final TestServerContext host;
        private final String name;
        private final Shot shot;
        private final int slot;
        private final List<String> rows = new ArrayList<>();
        private final Set<String> seen = new HashSet<>();
        private Path directory;
        private String section = "";
        private UUID stand;
        private int standNet = -1;
        private UUID guest;
        private int guestNet = -1;
        private Vec3 cameraAt;
        private Vec3 aimAt;

        Take(ClientGameTestContext context, TestServerContext host, String name, Shot shot, int slot) {
            this.context = context;
            this.host = host;
            this.name = name + "-" + shot.name().toLowerCase(Locale.ROOT);
            this.shot = shot;
            this.slot = slot;
        }

        void film(java.util.function.Consumer<Take> script, String... expected) {
            filmed = null;
            blows = 0;
            try {
                directory = Files.createDirectories(FRAMES.resolve(name));
                try (var stale = Files.list(directory)) {
                    for (Path old : stale.toList()) {
                        Files.delete(old);
                    }
                }
                if (slot >= 0) {
                    ground();
                }
                script.accept(this);
                var missing = java.util.Arrays.stream(expected).filter(clip -> !seen.contains(clip)).toList();
                if (!missing.isEmpty()) {
                    FAULTS.add(name + " 没播 " + missing + "，播过 " + seen);
                }
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            } catch (IllegalStateException error) {
                // 一段没拍成就记下，接着拍下一段。
                LOGGER.error("{} 没拍成", name, error);
                FAULTS.add(name + "：" + error.getMessage());
            } finally {
                write();
                host.runOnServer(server -> {
                    Optional.ofNullable(guest).map(server.overworld()::getEntity).ifPresent(Entity::discard);
                    Optional.ofNullable(stand).map(server.overworld()::getEntity).ifPresent(Entity::discard);
                });
                context.runOnClient(client -> {
                    view = null;
                    client.setCameraEntity(client.player);
                    client.options.setCameraType(CameraType.FIRST_PERSON);
                });
            }
        }

        private void write() {
            try {
                Files.writeString(directory.resolve("frames.tsv"),
                        "frame\tsection\tworld_tick\tdistance\tblows\tentity:clip@seconds/weight\n"
                                + String.join("\n", rows) + "\n");
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }

        private void ground() {
            host.runOnServer(server -> {
                var player = player(server);
                var level = server.overworld();
                int x = TAKE_APART * (slot + 1);
                // 先把这块区块生成好：没加载的区块读高度图只得到世界底。
                level.getChunk(x >> 4, 0);
                var ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, 0, 0));
                player.teleportTo(level, x + 0.5, ground.getY(), 0.5, Set.of(), 180F, 0F, false /* resetCamera */);
            });
            context.waitTicks(SETTLE);
        }

        void server(java.util.function.Consumer<MinecraftServer> action) {
            host.runOnServer(action::accept);
        }

        <T> T compute(Function<MinecraftServer, T> action) {
            return host.computeOnServer(action::apply);
        }

        void pause(int ticks) {
            context.waitTicks(ticks);
        }

        /** 请一位名声访客；{@code walk} 非空就把他从生成到走到跟前这一路录成这一节。 */
        void visitor(Visitor visitor, String walk) {
            server(server -> fame().force(player(server), visitor));
            await("访客没请出来", server -> fame().guest(player(server)).map(server.overworld()::getEntity).isPresent());
            cast(server -> (Mob) server.overworld().getEntity(fame().guest(player(server)).orElseThrow()));
            Predicate<MinecraftServer> here = server ->
                    fame().stage(player(server)).filter(FameVisits.Stage.WAITING::equals).isPresent();
            if (walk == null) {
                await("访客没走到", here);
                return;
            }
            section(walk);
            for (int tick = 0; !host.computeOnServer(here::test); tick++) {
                isState(tick < WAIT_LIMIT, "访客没走到");
                frame();
            }
        }

        /** 认准要拍的人，立机位。 */
        void cast(Function<MinecraftServer, Mob> find) {
            guest = host.computeOnServer(server -> find.apply(server).getUUID());
            guestNet = host.computeOnServer(server -> server.overworld().getEntity(guest).getId());
            filmed = guest;
            if (shot != Shot.SIDE) {
                context.runOnClient(client -> client.options.setCameraType(CameraType.THIRD_PERSON_BACK));
                return;
            }
            String tag = "react_camera_" + name;
            // 盔甲架的标记位只能靠 NBT 设：用 summon 立，再按标签找回来。
            host.runOnServer(server -> {
                var player = player(server);
                run(server, String.format(Locale.ROOT,
                        "summon armor_stand %.2f %.2f %.2f {Marker:1b,Invisible:1b,NoGravity:1b,Silent:1b,Tags:[\"%s\"]}",
                        player.getX() + 4, player.getY() + EYE, player.getZ(), tag));
            });
            stand = host.computeOnServer(server -> {
                for (var entity : server.overworld().getAllEntities()) {
                    if (entity.entityTags().contains(tag)) {
                        standNet = entity.getId();
                        return entity.getUUID();
                    }
                }
                throw new IllegalStateException("机位盔甲架没立起来");
            });
            context.waitTicks(2);
            int id = standNet;
            context.runOnClient(client -> client.setCameraEntity(client.level.getEntity(id)));
        }

        void section(String section) {
            this.section = section;
        }

        void idle(int ticks) {
            for (int tick = 0; tick < ticks; tick++) {
                frame();
            }
        }

        /** 等着，不录。 */
        void await(String failure, Predicate<MinecraftServer> done) {
            for (int tick = 0; !host.computeOnServer(done::test); tick++) {
                isState(tick < WAIT_LIMIT, failure);
                context.waitTick();
            }
        }

        /** 玩家照真打那样挥拳打他一下。 */
        void strike() {
            server(server -> {
                var player = player(server);
                var mob = (Mob) server.overworld().getEntity(guest);
                isState(mob != null && mob.isAlive(), "要打的人不在了");
                player.lookAt(Anchor.EYES, mob.getEyePosition());
                player.swing(InteractionHand.MAIN_HAND, true /* updateSelf */);
                CastCheck.strike(player, mob);
            });
            frame();
        }

        void flee() {
            section("flee");
            for (int tick = 0; tick < FLEE_TICKS; tick++) {
                if (frame() > FLEE_SEEN) {
                    return;
                }
            }
        }

        /** 让他打：打中玩家几下为止；一下没打着就是毛病。 */
        void fight() {
            for (int tick = 0; tick < FIGHT_TICKS && blows < BLOWS; tick++) {
                frame();
                isState(host.computeOnServer(server -> player(server).isAlive()), "玩家被打倒了");
            }
            idle(AFTER_BLOWS);
            isState(blows > 0, "还手 " + FIGHT_TICKS + " 刻一下没打着玩家");
        }

        private void isState(boolean good, String failure) {
            if (!good) {
                throw new IllegalStateException(failure);
            }
        }

        /** 走一刻，摆机位、让玩家看着他，存一帧；回他离玩家多远（不在了回 -1）。 */
        private double frame() {
            context.waitTick();
            double[] state = host.computeOnServer(server -> new double[] {server.overworld().getGameTime(),
                    Optional.ofNullable(server.overworld().getEntity(guest)).filter(Entity::isAlive)
                            .map(found -> (double) found.distanceTo(player(server))).orElse(-1.0)});
            var path = directory.resolve(String.format(Locale.ROOT, "frame-%05d.png", rows.size()));
            String playing = context.computeOnClient(client -> {
                if (client.gui.screen() != null) {
                    // 进世界送的那次抽签会自己弹出来，盖住整段录像；合上就不再弹。
                    client.gui.setScreen(null);
                }
                aim(client);
                ClientFrames.capture(client, path, WIDTH, HEIGHT);
                return clips();
            });
            for (String clip : playing.split(" ")) {
                seen.add(clip.substring(0, Math.max(0, clip.indexOf('@'))));
            }
            rows.add(String.format(Locale.ROOT, "%d\t%s\t%d\t%.2f\t%d\t%s", rows.size(), section, (long) state[0],
                    state[1], blows, playing));
            return state[1];
        }

        private String clips() {
            var playback = PlayerAnimationClient.PLAYBACK.entity(guestNet);
            if (playback == null) {
                return "";
            }
            var clips = new ArrayList<String>();
            for (var clip : playback.active(PlayerPlayback.now(1))) {
                clips.add(String.format(Locale.ROOT, "%s@%.3f/%.3f", clip.entry().id(), clip.time(), clip.weight()));
            }
            return String.join(" ", clips);
        }

        /** 身后机位偏过一个角度：正对着看，他整个被玩家身子挡住；越近偏得越多，两个人都露得出来。 */
        private static void aside(LivingEntity player, Entity them) {
            double gap = Math.max(0.1, player.position().subtract(them.position()).horizontalDistance());
            double turn = Math.toDegrees(Math.asin(Math.min(1, BESIDE / gap)));
            float yaw = player.getYRot() + (float) Math.clamp(turn, TURN_FAR, TURN_NEAR);
            player.setYRot(yaw);
            player.yRotO = yaw;
            player.setYHeadRot(yaw);
            player.yHeadRotO = yaw;
            player.setYBodyRot(yaw);
            player.yBodyRotO = yaw;
        }

        /** 对着两人正中、垂直于他俩连线的一侧；被挡住就换高一档，缓动跟过去。 */
        private void pair(Minecraft client, Vec3 at) {
            if (at == null) {
                return;
            }
            Vec3 me = client.player.position();
            Vec3 line = new Vec3(at.x - me.x, 0, at.z - me.z);
            Vec3 along = line.length() < 1.0E-3 ? new Vec3(0, 0, -1) : line.normalize();
            Vec3 middle = me.add(at).scale(0.5).add(0, 1, 0);
            Vec3 want = null;
            for (double rise : PAIR_RISES) {
                want = middle.add(new Vec3(-along.z, 0, along.x).scale(PAIR_BACK)).add(0, rise, 0);
                var hit = client.level.clip(new ClipContext(middle, want, ClipContext.Block.VISUAL,
                        ClipContext.Fluid.NONE, client.player));
                if (hit.getType() == HitResult.Type.MISS) {
                    break;
                }
            }
            cameraAt = cameraAt == null ? want : cameraAt.add(want.subtract(cameraAt).scale(SMOOTH));
            aimAt = aimAt == null ? middle : aimAt.add(middle.subtract(aimAt).scale(SMOOTH));
            Vec3 look = aimAt.subtract(cameraAt);
            view = new View((float) Math.toDegrees(Math.atan2(-look.x, look.z)),
                    (float) -Math.toDegrees(Math.atan2(look.y, look.horizontalDistance())),
                    cameraAt.x, cameraAt.y, cameraAt.z);
        }

        private void aim(Minecraft client) {
            var player = client.player;
            var them = Optional.ofNullable(client.level.getEntity(guestNet)).filter(Entity::isAlive);
            them.ifPresent(found -> player.lookAt(Anchor.EYES, found.getEyePosition()));
            if (shot == Shot.BACK) {
                them.ifPresent(found -> aside(player, found));
            }
            if (shot == Shot.PAIR) {
                pair(client, them.map(Entity::position).orElse(null));
                return;
            }
            var camera = client.level.getEntity(standNet);
            if (shot == Shot.BACK || camera == null) {
                return;
            }
            // 他的斜前方：看得清手和脸；缓动跟过去，直接摆客户端那个盔甲架，不等服务端同步。
            Vec3 me = player.position();
            Vec3 at = them.map(Entity::position).orElse(aimAt == null ? me.add(0, 0, -6) : aimAt.add(0, -1, 0));
            Vec3 line = new Vec3(at.x - me.x, 0, at.z - me.z);
            Vec3 along = line.length() < 1.0E-3 ? new Vec3(0, 0, -1) : line.normalize();
            Vec3 across = new Vec3(-along.z, 0, along.x);
            Vec3 wantAt = at.add(across.scale(3.6)).subtract(along.scale(1.6)).add(0, 1.6, 0);
            Vec3 wantAim = at.add(0, 1, 0);
            cameraAt = cameraAt == null ? wantAt : cameraAt.add(wantAt.subtract(cameraAt).scale(SMOOTH));
            aimAt = aimAt == null ? wantAim : aimAt.add(wantAim.subtract(aimAt).scale(SMOOTH));
            Vec3 view = aimAt.subtract(cameraAt);
            float yaw = (float) Math.toDegrees(Math.atan2(-view.x, view.z));
            float pitch = (float) -Math.toDegrees(Math.atan2(view.y, Math.sqrt(view.x * view.x + view.z * view.z)));
            camera.snapTo(cameraAt.x, cameraAt.y - camera.getEyeHeight(), cameraAt.z, yaw, pitch);
            camera.xo = camera.getX();
            camera.yo = camera.getY();
            camera.zo = camera.getZ();
            camera.xOld = camera.getX();
            camera.yOld = camera.getY();
            camera.zOld = camera.getZ();
            // 生物的视角取头的朝向，不是身子的。
            camera.setYHeadRot(yaw);
            if (camera instanceof LivingEntity living) {
                living.yHeadRotO = yaw;
            }
            camera.yRotO = yaw;
            camera.xRotO = pitch;
        }
    }

    // ---- 小工具 ----

    private static FameVisits fame() {
        return StoryChat.fame;
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    private static void run(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
    }
}
