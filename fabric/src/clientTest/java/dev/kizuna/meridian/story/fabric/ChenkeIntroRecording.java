package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.client.ChatChoices;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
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
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 陈恪冢前首见一幕的真客户端录像（只拍不交付，opus-npc-idle 12-12）：经正式出身入口定下守墓人，等冢址建好、遗物交付，
 * 记下首次祭扫、走远，再回冢：他到场向碑行礼，转身认剑、问那两手、亮剑约定练成再来，然后走；他告辞那一刻玩家背过身，再转回来看他走远。
 * 再记下赢过他，回冢应下口授：他比划着教完，当着面走开。每幕拍两遍：
 * 他右前方的侧面机位、玩家右肩后。每刻存一帧到 ../chenke-intro-frames/&lt;幕&gt;-&lt;机位&gt;/，frames.tsv 记世界刻和他正在播的片段。
 */
public final class ChenkeIntroRecording implements FabricClientGameTest {
    private static final String SCENE = "chenke-intro";
    private static final Path FRAMES = Path.of("../chenke-intro-frames");
    private static final int WIDTH = 960;
    private static final int HEIGHT = 540;
    private static final int CAMERA_FOV = 60;
    private static final int READY_LIMIT = 7200;
    private static final int WAIT_VIEW = 4;
    private static final int FILM_VIEW = 5;
    private static final int REPORT_EVERY = 200;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("chenke-intro");
    private static final int ORIGIN_SETTLE = 40;
    private static final int AWAY_TICKS = 60;
    private static final int AWAY_DISTANCE = 100;
    private static final int WATCH_DISTANCE = 3;
    private static final int ARRIVE_LIMIT = 600;
    private static final int SCENE_LIMIT = 600;
    private static final int TAIL = 30;
    private static final float FACE_NORTH = 180;
    private static final float FACE_SOUTH = 0;
    /** 到场后这么多刻再背过身：约定那段手势已经做完、还没告辞。 */
    private static final int LOOK_AWAY = 288;
    /** 转回来看他。 */
    private static final int LOOK_BACK = RivalVisit.INTRO_LEAVE + 30;
    /** 口授那幕：到场后等这么多刻再应下，先看清他抱剑等人。 */
    private static final int ACCEPT = 50;
    /** 离开站位这么远算走开了，再跟拍这么多刻。 */
    private static final double WALKED = 1.5;
    private static final int WALK = 80;
    private static final ChatChoices CHOICES = new ChatChoices();
    private static final List<String> FAULTS = new ArrayList<>();

    private enum Shot { SIDE, SHOULDER }

    private enum Take {
        INTRO("gesture_chenke_tomb_bow", "gesture_chenke_recognize", "gesture_chenke_ask", "gesture_chenke_promise"),
        LESSON("gesture_chenke_teach");

        private final List<String> expected;

        Take(String... expected) {
            this.expected = List.of(expected);
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        LOG.info("开世界");
        CHOICES.listen();
        try (var world = context.worldBuilder().create()) {
            LOG.info("进世界，等区块画完");
            world.getConnection().waitForChunksRender();
            LOG.info("区块画完");
            var host = world.getServer();
            host.runCommand("time set noon");
            host.runCommand("weather clear");
            host.runCommand("gamerule advance_time false");
            host.runCommand("gamerule spawn_monsters false");
            host.runOnServer(server -> {
                server.setDifficulty(Difficulty.PEACEFUL, true /* forced */);
                YunxiScrolls.origin(player(server), GraveVisits.ORIGIN);
            });
            LOG.info("出身已定");
            context.waitTicks(ORIGIN_SETTLE);
            context.runOnClient(client -> {
                client.gui.setScreen(null);
                client.options.fov().set(CAMERA_FOV);
                // 等冢址时每刻都要画一帧，软件渲染下视距 16 一刻要好几秒：等的时候压到 4，开拍前再放到 8。
                client.options.renderDistance().set(WAIT_VIEW);
                if (!client.gui.hud.isHidden()) {
                    client.gui.hud.toggle();
                }
            });
            // 正式流程每 20 刻才推一步冢址；这里同真实地形实拍一样每刻调正式的 GraveSite.advance，遗物仍走正式交付。
            waitFor(context, READY_LIMIT, "冢址没建好或遗物没交付", () -> host.computeOnServer(server -> {
                var level = server.overworld();
                GraveSite.get(level).advance(level);
                return ready(player(server));
            }));
            context.runOnClient(client -> client.options.renderDistance().set(FILM_VIEW));
            for (Take take : Take.values()) {
                for (Shot shot : Shot.values()) {
                    film(context, host, take, shot);
                }
            }
            isTrue(FAULTS.isEmpty(), "录像有毛病：%s", String.join("；", FAULTS));
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void film(ClientGameTestContext context, TestServerContext host, Take take, Shot shot)
            throws IOException {
        String name = (take + "-" + shot).toLowerCase(Locale.ROOT);
        var directory = Files.createDirectories(FRAMES.resolve(name));
        try (var stale = Files.list(directory)) {
            for (Path old : stale.toList()) {
                Files.delete(old);
            }
        }
        // 记下首次祭扫、还没见过面（口授那幕是赢过他、一式没教），走远；下一次回冢他来露面。
        host.runOnServer(server -> {
            var player = player(server);
            player.setGameMode(GameType.SURVIVAL);
            var bodies = new StoryBodies();
            var body = bodies.read(player).orElseThrow();
            var progress = StoryProgress.read(body);
            var grave = progress.getGrave().toBuilder().setFirstSwept(true /* firstSwept */)
                    .setRivalMet(take == Take.LESSON).setRivalWon(take == Take.LESSON).clearRivalTaught()
                    .clearRivalRefusal().build();
            isTrue(bodies.write(player, body, progress.toBuilder().setGrave(grave).build()), "首次祭扫未写入");
            var site = GraveSite.get(player.level());
            teleport(player, site.guest().south(AWAY_DISTANCE));
        });
        context.waitTicks(AWAY_TICKS);
        // 上一幕里当面走开的那位先走没影。
        waitFor(context, SCENE_LIMIT, name + "：上一幕的陈恪没走", () -> host.computeOnServer(server ->
                server.overworld().getEntity(RivalVisit.guest(player(server).getUUID())) == null));
        CHOICES.dismiss();
        Vec3[] spot = new Vec3[1];
        host.runOnServer(server -> {
            var player = player(server);
            var level = server.overworld();
            var guest = GraveSite.get(level).guest();
            level.setChunkForced(guest.getX() >> 4, guest.getZ() >> 4, true /* forced */);
            level.getChunkAt(guest);
            spot[0] = Vec3.atBottomCenterOf(guest);
            teleport(player, guest.south(WATCH_DISTANCE));
            // 空坪有人看着他就不现身（12-15 起）：先背过身。
            turn(player, FACE_SOUTH);
        });
        Vec3 him = spot[0];
        // 侧面：他右前方（东南），躬身时看侧影、转过来对玩家时看前侧；肩后：玩家右肩后上方。
        Vec3 from = shot == Shot.SIDE ? him.add(3.4, 1.5, 1.6) : him.add(1.1, 2.1, WATCH_DISTANCE + 2.2);
        Vec3 aim = him.add(0, 1.0, 0);
        String tag = "chenke_camera_" + name;
        // 盔甲架的标记位只能靠 NBT 设：用 summon 立，再按标签找回来。
        host.runCommand(String.format(Locale.ROOT,
                "summon armor_stand %.2f %.2f %.2f {Marker:1b,Invisible:1b,NoGravity:1b,Silent:1b,Tags:[\"%s\"]}",
                from.x, from.y, from.z, tag));
        STAND = host.computeOnServer(server -> {
            for (var entity : server.overworld().getAllEntities()) {
                if (entity.entityTags().contains(tag)) {
                    return entity.getId();
                }
            }
            throw new IllegalStateException("机位盔甲架没立起来");
        });
        context.waitTicks(2);
        var rows = new ArrayList<String>();
        Set<String> seen = new HashSet<>();
        int arrived = -1;
        int gone = -1;
        int walked = -1;
        boolean accepted = false;
        String[] left = {""};
        for (int tick = 0; tick < ARRIVE_LIMIT + SCENE_LIMIT; tick++) {
            context.waitTick();
            long[] state = host.computeOnServer(server -> {
                var player = player(server);
                var rival = player.level().getEntity(RivalVisit.guest(player.getUUID()));
                boolean present = rival != null && rival.isAlive() && !rival.isRemoved();
                return new long[] {server.overworld().getGameTime(), present ? 1 : 0, present ? rival.getId() : -1};
            });
            String tags = host.computeOnServer(server -> {
                var rival = server.overworld().getEntity(RivalVisit.guest(player(server).getUUID()));
                return rival == null ? "" : String.join(" ", rival.entityTags().stream()
                        .filter(held -> held.contains(".gesture.")).sorted().toList());
            });
            if (!tags.isEmpty()) {
                left[0] = tags;
            }
            if (state[1] == 1 && arrived < 0) {
                arrived = tick;
                // 他到了再转过来看着他。
                host.runOnServer(server -> turn(player(server), FACE_NORTH));
            }
            if (take == Take.LESSON && arrived >= 0 && !accepted && tick - arrived >= ACCEPT) {
                accepted = context.computeOnClient(client -> {
                    if (!CHOICES.offered()) {
                        return false;
                    }
                    CHOICES.send(client);
                    return true;
                });
            }
            if (take == Take.INTRO && arrived >= 0 && tick - arrived == LOOK_AWAY) {
                // 告辞那一刻背过身，过一会儿再转回来：他得是正在走开，不是没了。
                host.runOnServer(server -> turn(player(server), FACE_SOUTH));
            }
            if (take == Take.INTRO && arrived >= 0 && tick - arrived == LOOK_BACK) {
                host.runOnServer(server -> turn(player(server), FACE_NORTH));
            }
            if (arrived >= 0 && state[1] == 0 && gone < 0) {
                gone = tick;
            }
            if (tick % REPORT_EVERY == 0) {
                LOG.info("{}：第 {} 刻，到场 {}，已拍 {} 帧", name, tick, arrived, rows.size());
            }
            if (arrived < 0) {
                isTrue(tick < ARRIVE_LIMIT, "%s：回冢 %d 刻陈恪没来", name, ARRIVE_LIMIT);
                continue;
            }
            context.runOnClient(client -> client.gui.setScreen(null));
            var path = directory.resolve(String.format(Locale.ROOT, "frame-%05d.png", rows.size()));
            int actor = (int) state[2];
            // 走开以后镜头跟着他转。
            Vec3 at = context.computeOnClient(client -> {
                var rival = client.level.getEntity(actor);
                return rival == null ? him : rival.position();
            });
            if (walked < 0 && at.distanceTo(him) > WALKED) {
                walked = tick;
            }
            Vec3 look = walked < 0 ? aim : at.add(0, 1.0, 0);
            String playing = context.computeOnClient(client -> {
                place(client, from, look);
                ClientFrames.capture(client, path, WIDTH, HEIGHT);
                return clips(actor);
            });
            for (String clip : playing.split(" ")) {
                if (clip.indexOf('@') > 0) {
                    seen.add(clip.substring(0, clip.indexOf('@')));
                }
            }
            rows.add(String.format(Locale.ROOT, "%d\t%d\t%d\t%s", rows.size(), state[0], state[1], playing));
            if (gone >= 0 && tick - gone >= TAIL || walked >= 0 && tick - walked >= WALK) {
                break;
            }
        }
        LOG.info("{} 他身上没人读的手势标签：{}", name, left[0]);
        Files.writeString(directory.resolve("unread-tags.txt"), left[0] + "\n");
        Files.writeString(directory.resolve("frames.tsv"),
                "frame\tworld_tick\tpresent\tentity:clip@seconds/weight\n" + String.join("\n", rows) + "\n");
        if (walked < 0) {
            FAULTS.add(name + " 陈恪演完没走");
        }
        var missing = take.expected.stream().filter(clip -> !seen.contains(clip)).toList();
        if (!missing.isEmpty()) {
            FAULTS.add(name + " 没播 " + missing);
        }
        context.runOnClient(client -> client.setCameraEntity(client.player));
        host.runCommand("kill @e[type=armor_stand,tag=" + tag + "]");
    }

    /** 机位：玩家本人当镜头不行（原版不画自己），这里直接挪客户端的镜头实体到 from，朝 aim。 */
    private static void place(Minecraft client, Vec3 from, Vec3 aim) {
        var camera = client.player;
        if (camera == null) {
            return;
        }
        Vec3 view = aim.subtract(from);
        float yaw = (float) Math.toDegrees(Math.atan2(-view.x, view.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(view.y, Math.sqrt(view.x * view.x + view.z * view.z)));
        var stand = client.level.getEntity(STAND);
        if (stand == null) {
            return;
        }
        double eye = stand.getEyeHeight();
        stand.snapTo(from.x, from.y - eye, from.z, yaw, pitch);
        stand.xo = stand.getX();
        stand.yo = stand.getY();
        stand.zo = stand.getZ();
        stand.xOld = stand.getX();
        stand.yOld = stand.getY();
        stand.zOld = stand.getZ();
        stand.setYHeadRot(yaw);
        if (stand instanceof LivingEntity living) {
            living.yHeadRotO = yaw;
        }
        stand.yRotO = yaw;
        stand.xRotO = pitch;
        if (client.getCameraEntity() != stand) {
            client.setCameraEntity(stand);
        }
    }

    private static int STAND = -1;

    private static String clips(int actor) {
        var clips = new ArrayList<String>();
        var playback = PlayerAnimationClient.PLAYBACK.entity(actor);
        if (playback != null) {
            double now = PlayerPlayback.now(1);
            for (var clip : playback.active(now)) {
                clips.add(String.format(Locale.ROOT, "%s@%.3f/%.3f", clip.entry().id(), clip.time(), clip.weight()));
            }
        }
        return String.join(" ", clips);
    }

    private static boolean ready(ServerPlayer actor) {
        var site = GraveSite.get(actor.level());
        if (site.anchor().isEmpty()) {
            return false;
        }
        var body = new StoryBodies().read(actor);
        return body.isPresent() && StoryProgress.read(body.orElseThrow()).getGrave().getDelivered()
                == GraveItems.GIFTS.size();
    }

    private static void teleport(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        level.getChunkAt(pos);
        var ground = Vec3.atBottomCenterOf(level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos));
        player.teleportTo(level, ground.x, ground.y, ground.z, Set.of(), FACE_NORTH, 0, true /* resetCamera */);
    }

    private static void turn(ServerPlayer player, float yaw) {
        player.teleportTo(player.level(), player.getX(), player.getY(), player.getZ(), Set.of(), yaw, 0,
                true /* resetCamera */);
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    private static void waitFor(ClientGameTestContext context, int limit, String failure,
                                java.util.function.BooleanSupplier done) {
        long start = System.nanoTime();
        for (int tick = 0; tick < limit; tick++) {
            if (done.getAsBoolean()) {
                LOG.info("就绪：{} 刻，{} 秒", tick, (System.nanoTime() - start) / 1_000_000_000L);
                return;
            }
            if (tick % REPORT_EVERY == 0) {
                LOG.info("等冢址和遗物：第 {} 刻，已 {} 秒", tick, (System.nanoTime() - start) / 1_000_000_000L);
            }
            context.waitTick();
        }
        throw new IllegalStateException(failure);
    }
}
