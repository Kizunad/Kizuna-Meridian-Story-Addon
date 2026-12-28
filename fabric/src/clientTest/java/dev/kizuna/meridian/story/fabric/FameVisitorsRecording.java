package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import dev.kizuna.meridian.story.server.FameRules.Visitor;
import dev.kizuna.playeranimation.client.PlayerAnimationClient;
import dev.kizuna.playeranimation.client.PlayerPlayback;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 名声访客的真客户端录像：照正式流程请三位访客（调试指令同款的 force），从视线外生成、走来、到跟前摆活计和手势、
 * 应对选项、告辞走远到消失。四段：挑战者（应战、点到三下、指点）、慕名行商（落担、买卷、挑担走）、
 * 赏金客给钱了结（掂钱入怀）、赏金客动手（打到三成血以下认栽退走）。每段拍两遍：侧面跟拍、玩家肩后。
 * 机位是一个隐形标记盔甲架，客户端把镜头挂在它身上；玩家本人照常在场（生存模式，名声调度只排生存的人）。
 * 每刻在客户端线程重画一帧存到 ../fame-visitor-frames/&lt;段&gt;-&lt;机位&gt;/，frames.tsv 记世界刻、来客距离和他正在播的片段。
 */
public final class FameVisitorsRecording implements FabricClientGameTest {
    private static final String SCENE = "fame-visitors";
    /** 只拍苦主和他请来的赏金客（G-022）：还书、赔钱、认错、赶走、动手，再拍请来的那位。 */
    private static final String GRIEVANCE_SCENE = "fame-aggrieved";
    /** 案子的号从这里起，一段一案。 */
    private static final int FIRST_CASE = 100;
    private static final int SCROLL_COPPER_STACKS = 3;
    private static final Path FRAMES = Path.of(System.getProperty("meridian.story.frames", "../fame-visitor-frames"));
    private static final int WIDTH = 960;
    private static final int HEIGHT = 540;
    private static final int CAMERA_FOV = 60;
    private static final int SETTLE = 40;
    /** 每段换一块没人去过的地：上一位走远消失的地方不再用。 */
    private static final int TAKE_APART = 640;
    private static final int WALK_LIMIT = 2400;
    private static final int LEAVE_LIMIT = 1600;
    /** 等人时每隔这么多刻把请人的各道关卡记一笔，请不来时好查。 */
    private static final int GATES_EVERY = 200;
    private static final int RENDER_CHUNKS = 8;
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("meridian_story/fame-recording");
    /** 到跟前等他摆上活计、做完到场那一下，再看一轮多活计（最长 9 秒一轮）才开口。 */
    private static final int LINGER = 200;
    /** 等活计播出来最多这么久。 */
    private static final int WORK_LIMIT = 600;
    private static final int TALK_PAUSE = 70;
    private static final int SPAR_GAP = 30;
    /** 认栽：挨打后 60 刻算打斗，再 60 刻放拳，然后才是 80 刻的认栽。 */
    private static final int AFTER_PAUSE = 240;
    /** 赏金客喊完话半分钟就催、一分钟动手：看完到场那一下（94 刻）就应对。 */
    private static final int HUNTER_LOOK = 175;
    /** 活计进入段加亮榜（约 31 + 88 刻）做完。 */
    private static final int HUNTER_SHOWN = 125;
    private static final int HUNTER_HIT_EVERY = 12;
    private static final float HUNTER_HIT = 0.1F;
    private static final float BROKEN = 0.3F;
    private static final float HUNTER_FLOOR = 0.2F;
    private static final float TAKEN_LEAST = 0.01F;
    /** 肩后机位最多离来客这么远（再加肩后那几格）。 */
    private static final double NEAR = 3;
    /** 来客离玩家这么远以内机位贴近些，更远时退开一点跟着。 */
    private static final double BOTH_WITHIN = 12;
    /** 告辞后走出这么远，玩家转过身去，好让他在没人看见时消失。 */
    private static final double TURN_AWAY = 18;
    private static final double SMOOTH = 0.12;
    private static final double EYE = 1.62;
    private static final Identifier COPPER = Identifier.parse("meridian_currency:copper_cash");
    private static final int COPPER_STACKS = 6;

    /** 镜头实际朝向和要的差这么多度以内才算对准。 */
    private static final float AIM_SLACK = 1;
    private static final List<String> FAULTS = new ArrayList<>();

    private enum Shot { SIDE, SHOULDER }

    private interface Script {
        void run(Take take);
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        String scene = System.getProperty("meridian.story.scene");
        if (!SCENE.equals(scene) && !GRIEVANCE_SCENE.equals(scene)) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            prepare(context, host);
            int slot = 0;
            for (Shot shot : Shot.values()) {
                if (GRIEVANCE_SCENE.equals(scene)) {
                    slot = grievances(context, host, shot, slot);
                    continue;
                }
                new Take(context, host, "challenger", shot, slot++, Visitor.CHALLENGER).film(this::challenger,
                        "idle_fame_challenger", "gesture_fame_challenger_arrive", "gesture_fame_challenger_talk",
                        "gesture_fame_challenger_concede", "gesture_fame_challenger_farewell");
                int wins = slot++;
                retake(3, () -> new Take(context, host, "challenger-wins", shot, wins, Visitor.CHALLENGER),
                        this::challengerWins, "gesture_fame_challenger_arrive", "idle_fame_challenger_exit",
                        "gesture_fame_challenger_triumph", "gesture_fame_challenger_farewell");
                new Take(context, host, "admirer", shot, slot++, Visitor.ADMIRER).film(this::admirer,
                        FameActs.CARRY, "idle_fame_admirer", "gesture_fame_admirer_arrive",
                        "gesture_fame_admirer_talk", "gesture_fame_admirer_present", "gesture_fame_admirer_farewell");
                new Take(context, host, "hunter-pay", shot, slot++, Visitor.BOUNTY_HUNTER).film(this::hunterPays,
                        // 他等不久，付钱这段搭话后立刻给钱，站等的那口气只在动手那段里稳稳露出来。
                        "gesture_fame_bounty_hunter_arrive", "gesture_fame_bounty_hunter_talk",
                        "gesture_fame_bounty_hunter_pocket",
                        "gesture_fame_bounty_hunter_farewell");
                new Take(context, host, "hunter-fight", shot, slot++, Visitor.BOUNTY_HUNTER).film(this::hunterFights,
                        "gesture_fame_bounty_hunter_arrive", "idle_fame_bounty_hunter",
                        "gesture_fame_bounty_hunter_yield");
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
            // 赏金客是卫道士：和平难度会被清走。超平坦的史莱姆会搅场：关掉自然刷怪并清走在场的。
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
        // 赏金客那段真会挨砍：玩家不掉血，免得录到一半倒下。
        host.runCommand("effect give @a resistance infinite 255 true");
        host.runCommand("effect give @a saturation infinite 255 true");
        context.runOnClient(client -> {
            client.options.fov().set(CAMERA_FOV);
            // 来客在 32～64 格外视线外生成：视距要盖住整圈，服务端才把那一圈区块和实体分区都载进来。
            client.options.renderDistance().set(RENDER_CHUNKS);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
        waitFor(context, WALK_LIMIT, "剧情进度和来犯记录没接上", () -> host.computeOnServer(server -> {
            var player = player(server);
            return StoryChat.wuxia.records.read(player).isPresent() && fame().record(player).isPresent()
                    && CrisisEncounters.current(player).isPresent();
        }));
    }

    // ---- 四段剧本 ----

    private void challenger(Take take) {
        take.linger();
        take.talk();
        take.click(FameVisits.ACCEPT);
        take.until("应战后没开打", stage(FameVisits.Stage.SPARRING));
        for (int hit = 0; hit < FameSpar.HITS; hit++) {
            take.idle(SPAR_GAP);
            take.server(server -> {
                var player = player(server);
                var guest = guest(server).orElseThrow();
                player.lookAt(Anchor.EYES, guest.getEyePosition());
                player.swing(InteractionHand.MAIN_HAND, true /* updateSelf */);
                guest.invulnerableTime = 0;
                guest.hurtServer(server.overworld(), player.damageSources().playerAttack(player), 1.0F);
            });
        }
        take.until("三下打中没判赢", stage(FameVisits.Stage.AFTER));
        take.idle(AFTER_PAUSE);
        take.click(FameVisits.TEACH);
        take.leave();
    }

    /** 玩家不还手，让他先打中三下：得意收势。抗性会把伤害减光、不算打中，这一段先撤掉。 */
    /**
     * 谁赢由挑战者自己的打法定：他真气见底会退开，退出十六格就算没比完，录不到得意收势。
     * 这段要的是他赢，没赢就换一个新来的人重拍，最多拍这么多回；最后一回还不齐才记毛病。
     */
    private static void retake(int attempts, java.util.function.Supplier<Take> take, Script script, String... expected) {
        for (int attempt = 1; ; attempt++) {
            int before = FAULTS.size();
            take.get().film(script, expected);
            if (FAULTS.size() == before || attempt == attempts) {
                return;
            }
            var faults = FAULTS.subList(before, FAULTS.size());
            LOGGER.info("第 {} 回没拍齐，换人重拍：{}", attempt, faults);
            faults.clear();
        }
    }

    private void challengerWins(Take take) {
        take.linger();
        take.server(server -> player(server).removeEffect(net.minecraft.world.effect.MobEffects.RESISTANCE));
        take.click(FameVisits.ACCEPT);
        take.until("应战后没开打", stage(FameVisits.Stage.SPARRING));
        take.until("他没打中三下", server -> fame().guest(player(server)).isEmpty());
        take.leave();
        take.server(server -> {
            var player = player(server);
            player.setHealth(player.getMaxHealth());
            run(server, "effect give @a resistance infinite 255 true");
        });
    }

    private void admirer(Take take) {
        take.server(server -> {
            var player = player(server);
            deeds(player, 70, 10, 10);
            for (int stack = 0; stack < COPPER_STACKS; stack++) {
                player.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(COPPER), 64));
            }
        });
        take.until("货担没落地", server -> guest(server).map(FameActs::packDown).orElse(false));
        take.linger();
        take.talk();
        take.click(FameVisits.ACCEPT);
        take.leave();
    }

    private void hunterPays(Take take) {
        take.server(server -> {
            var player = player(server);
            for (int stack = 0; stack < COPPER_STACKS; stack++) {
                player.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(COPPER), 64));
            }
        });
        // 他等不久就动手：亮完榜搭一句话（隔空点人），就给钱。
        take.idle(HUNTER_SHOWN);
        take.server(server -> guest(server).ifPresent(guest -> FameActs.talk(guest, Visitor.BOUNTY_HUNTER)));
        take.idle(HUNTER_LOOK - HUNTER_SHOWN);
        take.click(FameVisits.ACCEPT);
        take.leave();
    }

    private void hunterFights(Take take) {
        take.idle(HUNTER_LOOK);
        take.click(FameVisits.DECLINE);
        take.until("动手后没接进来犯", stage(FameVisits.Stage.FIGHTING));
        // 不带击退的伤害，一成血一下，打到三成以下他认栽退走。
        take.until("打残了没退走", server -> {
            var hunter = guest(server);
            if (hunter.isEmpty()) {
                return true;
            }
            var mob = hunter.get();
            if (mob.isAlive() && mob.getHealth() > mob.getMaxHealth() * BROKEN
                    && server.overworld().getGameTime() % HUNTER_HIT_EVERY == 0) {
                var player = player(server);
                player.swing(InteractionHand.MAIN_HAND, true /* updateSelf */);
                mob.invulnerableTime = 0;
                // 身体会吃掉大半伤害，按上一下实际掉的血折算；封顶到全额吃下也还剩两成血，只打残不打死（同 GameTest）。
                float before = mob.getHealth();
                float amount = Math.min(mob.getMaxHealth() * HUNTER_HIT / take.hitTaken,
                        before - mob.getMaxHealth() * HUNTER_FLOOR);
                mob.hurtServer(server.overworld(), server.overworld().damageSources().generic(), amount);
                float taken = (before - mob.getHealth()) / amount;
                if (taken > TAKEN_LEAST) {
                    take.hitTaken = Math.min(1, taken);
                }
            }
            return false;
        });
        take.leave();
    }

    // ---- 苦主五段、请来的赏金客一段 ----

    private int grievances(ClientGameTestContext context, TestServerContext host, Shot shot, int first) {
        int slot = first;
        new Take(context, host, "aggrieved-return", shot, slot++, Visitor.AGGRIEVED).film(take -> {
            take.linger();
            take.talk();
            take.click(FameVisits.GIVE_BACK);
            take.leave();
        }, "idle_fame_aggrieved_enter", "idle_fame_aggrieved", "gesture_fame_aggrieved_arrive",
                "gesture_fame_aggrieved_talk", "gesture_fame_aggrieved_take");
        new Take(context, host, "aggrieved-pay", shot, slot++, Visitor.AGGRIEVED).film(take -> {
            take.server(server -> {
                for (int stack = 0; stack < SCROLL_COPPER_STACKS; stack++) {
                    player(server).getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(COPPER), 64));
                }
            });
            take.linger();
            take.click(FameVisits.ACCEPT);
            take.leave();
        }, "gesture_fame_aggrieved_arrive", "gesture_fame_aggrieved_take");
        new Take(context, host, "aggrieved-admit", shot, slot++, Visitor.AGGRIEVED).film(take -> {
            take.linger();
            take.click(FameVisits.ADMIT);
            take.leave();
        }, "gesture_fame_aggrieved_arrive", "gesture_fame_aggrieved_relent");
        new Take(context, host, "aggrieved-driven", shot, slot++, Visitor.AGGRIEVED).film(take -> {
            take.linger();
            take.click(FameVisits.DECLINE);
            take.leave();
        }, "gesture_fame_aggrieved_arrive", "gesture_fame_aggrieved_driven");
        // 上一段赶走了人，他家里请的赏金客这就到：不亮榜文，只隔空点人。
        new Take(context, host, "hired-hunter", shot, slot++, Visitor.BOUNTY_HUNTER).film(this::hunterPays,
                "gesture_fame_bounty_hunter_talk", "gesture_fame_bounty_hunter_pocket",
                "gesture_fame_bounty_hunter_farewell");
        new Take(context, host, "aggrieved-struck", shot, slot++, Visitor.AGGRIEVED).film(take -> {
            take.linger();
            take.server(server -> {
                var player = player(server);
                player.swing(InteractionHand.MAIN_HAND, true /* updateSelf */);
                guest(server).orElseThrow().hurtServer(server.overworld(),
                        player.damageSources().playerAttack(player), 0.5F);
            });
            take.until("挨了打没跑", stage(FameVisits.Stage.FLED));
            take.leave();
        }, "gesture_fame_aggrieved_arrive");
        return slot;
    }

    /** 账上添一案早就传开的抢书；还书那段把原卷放回他身上。 */
    private static void robbed(MinecraftServer server, int number, boolean holding) {
        var player = player(server);
        // 头一遍写进去会按没有旁人判成没人知道，再写一遍盖掉（同 FameVisitsGameTest）。
        for (int pass = 0; pass < 2; pass++) {
            int nominal = -10 * pass;
            StoryChat.wuxia.records.change(player, (journey, day) -> Optional.of(journey.toBuilder()
                    .putLedger("roadside/" + number + "/wrested",
                            dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry.newBuilder().setDelta(-10)
                                    .setNominal(nominal).setReason("fallen.wrested").build()).build()));
        }
        if (holding) {
            var stolen = dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase.newBuilder()
                    .setNumber(number).build();
            var scroll = new ItemStack(dev.kizuna.meridian.technique.fabric.TechniqueScrollItems.scrolls().values()
                    .stream().findFirst().orElseThrow());
            scroll.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    FallenCultivator.identity(player, stolen));
            player.getInventory().add(scroll);
        }
    }

    // ---- 一段录像 ----

    private static final class Take {
        private final ClientGameTestContext context;
        private final TestServerContext host;
        private final String name;
        private final Shot shot;
        private final int slot;
        private final Visitor visitor;
        private final List<String> rows = new ArrayList<>();
        private final java.util.Set<String> seen = new java.util.HashSet<>();
        private int astray;
        private int covered;
        private float hitTaken = 1;
        private Path directory;
        private int camera = -1;
        private UUID cameraId;
        private UUID guestId;
        private int guestNetId = -1;
        private Vec3 cameraAt;
        private Vec3 aimAt;
        private boolean turned;

        Take(ClientGameTestContext context, TestServerContext host, String name, Shot shot, int slot,
             Visitor visitor) {
            this.visitor = visitor;
            this.context = context;
            this.host = host;
            this.name = name;
            this.shot = shot;
            this.slot = slot;
        }

        void film(Script script, String... expected) {
            try {
                directory = Files.createDirectories(FRAMES.resolve(name + "-" + shot.name().toLowerCase(Locale.ROOT)));
                // 上一轮更长的录像会留下尾巴，混进这一轮。
                try (var stale = Files.list(directory)) {
                    for (Path old : stale.toList()) {
                        Files.delete(old);
                    }
                }
                place();
                host.runOnServer(server -> {
                    if (visitor == Visitor.AGGRIEVED) {
                        robbed(server, FIRST_CASE + slot, name.equals("aggrieved-return"));
                    }
                    if (name.equals("hired-hunter")) {
                        isTrue(fame().followupsNow(player(server)), "没有排着的赏金客");
                    } else {
                        fame().force(player(server), visitor);
                    }
                });
                until("访客没请出来", server -> fame().guest(player(server)).isPresent());
                guestId = host.computeOnServer(server -> fame().guest(player(server)).orElseThrow());
                guestNetId = host.computeOnServer(server -> server.overworld().getEntity(guestId).getId());
                until("访客没走到", stage(FameVisits.Stage.WAITING));
                script.run(this);
                Files.writeString(directory.resolve("frames.tsv"),
                        "frame\tworld_tick\tdistance\tentity:clip@seconds/weight\n" + String.join("\n", rows) + "\n");
                var missing = java.util.Arrays.stream(expected).filter(clip -> !seen.contains(clip)).toList();
                if (!missing.isEmpty()) {
                    FAULTS.add(name + "-" + shot + " 没播 " + missing);
                }
                if (covered > 0) {
                    FAULTS.add(name + "-" + shot + " 有 " + covered + " 帧被界面盖住");
                }
                if (astray > 0) {
                    FAULTS.add(name + "-" + shot + " 有 " + astray + " 帧镜头没对准");
                }
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            } finally {
                host.runOnServer(server -> {
                    Optional.ofNullable(guestId).map(server.overworld()::getEntity).ifPresent(Entity::discard);
                    Optional.ofNullable(cameraId).map(server.overworld()::getEntity).ifPresent(Entity::discard);
                });
                context.runOnClient(client -> client.setCameraEntity(client.player));
            }
        }

        /** 送玩家去一块新地方，面朝北站好，在旁边立好机位。 */
        private void place() {
            host.runOnServer(server -> {
                var player = player(server);
                var level = server.overworld();
                int x = TAKE_APART * (slot + 1);
                // 先把这块区块生成好：没加载的区块读高度图只得到世界底，玩家会被送进虚空。
                level.getChunk(x >> 4, 0);
                var ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        new net.minecraft.core.BlockPos(x, 0, 0));
                player.teleportTo(level, x + 0.5, ground.getY(), 0.5, java.util.Set.of(), 180F, 0F,
                        false /* resetCamera */);
            });
            context.waitTicks(SETTLE);
            host.runOnServer(server -> {
                var player = player(server);
                if (!player.onGround()) {
                    throw new IllegalStateException("录像落脚没站稳，玩家在 " + player.blockPosition());
                }
            });
            String tag = "fame_camera_" + slot;
            // 盔甲架的标记位只能靠 NBT 设：用 summon 立，再按标签找回来。
            host.runOnServer(server -> {
                var player = player(server);
                run(server, String.format(Locale.ROOT,
                        "summon armor_stand %.2f %.2f %.2f {Marker:1b,Invisible:1b,NoGravity:1b,Silent:1b,Tags:[\"%s\"]}",
                        player.getX() + 4, player.getY() + EYE, player.getZ(), tag));
            });
            cameraId = host.computeOnServer(server -> {
                for (var entity : server.overworld().getAllEntities()) {
                    if (entity.entityTags().contains(tag)) {
                        camera = entity.getId();
                        return entity.getUUID();
                    }
                }
                throw new IllegalStateException("机位盔甲架没立起来");
            });
            context.waitTicks(2);
            int id = camera;
            context.runOnClient(client -> client.setCameraEntity(client.level.getEntity(id)));
            cameraAt = null;
            aimAt = null;
            turned = false;
        }

        void server(java.util.function.Consumer<MinecraftServer> action) {
            host.runOnServer(action::accept);
        }

        void idle(int ticks) {
            for (int tick = 0; tick < ticks; tick++) {
                frame();
            }
        }

        void linger() {
            // 以镜头前真播出来的为准：到场手势播过、此刻在做活计。
            String work = "idle_" + FameActs.work(visitor);
            String arrive = FameActs.gestureClip(visitor, "arrive");
            for (int tick = 0; tick < WORK_LIMIT; tick++) {
                String now = rows.isEmpty() ? "" : rows.getLast();
                if (seen.contains(arrive) && now.contains(work + "@") && !now.contains(arrive + "@")) {
                    break;
                }
                frame();
            }
            idle(LINGER);
        }

        /** 像潜行右键找他说话那样做一次搭话手势（选项到跟前时已经给过）。 */
        void talk() {
            server(server -> guest(server).ifPresent(guest -> FameActs.talk(guest, visitor)));
            idle(TALK_PAUSE);
        }

        void click(int option) {
            server(server -> {
                var player = player(server);
                var selection = fame().selection(player, option);
                isTrue(selection.isPresent(), "%s：没有给出选项 %d", name, option);
                isTrue(fame().choose(player, selection.get()).isPresent(), "%s：选项 %d 没被受理", name, option);
            });
            frame();
        }

        /** 告辞：跟着他走远，走出一段后玩家转身，录到他消失为止。 */
        void leave() {
            until("告辞后没走远消失", server -> {
                var guest = Optional.ofNullable(server.overworld().getEntity(guestId));
                return guest.isEmpty() || guest.get().isRemoved();
            }, LEAVE_LIMIT);
            idle(SETTLE);
        }

        void until(String failure, Predicate<MinecraftServer> done) {
            until(failure, done, WALK_LIMIT);
        }

        void until(String failure, Predicate<MinecraftServer> done, int limit) {
            for (int tick = 0; tick < limit; tick++) {
                if (host.computeOnServer(done::test)) {
                    return;
                }
                if (tick % GATES_EVERY == 0) {
                    int at = tick;
                    host.runOnServer(server -> LOGGER.info("{}-{} 等「{}」第 {} 刻：{}", name, shot, failure, at,
                            fame().gates(player(server))));
                }
                frame();
            }
            String gates = host.computeOnServer(server -> fame().gates(player(server)));
            throw new IllegalStateException(name + "-" + shot + "：" + failure + "（" + gates + "）");
        }

        /** 走一刻，再在客户端挪机位、让玩家看着来客（告辞走远后转身），拍一帧。 */
        private void frame() {
            context.waitTick();
            double[] state = host.computeOnServer(server -> {
                var guest = guest(server, guestId);
                return new double[] {server.overworld().getGameTime(),
                        guest.map(found -> (double) found.distanceTo(player(server))).orElse(-1.0),
                        guest.filter(found -> FameActs.leaving((Mob) found)).isPresent() ? 1 : 0};
            });
            if (state[2] > 0 && state[1] > TURN_AWAY) {
                turned = true;
            }
            var path = directory.resolve(String.format(Locale.ROOT, "frame-%05d.png", rows.size()));
            String playing = context.computeOnClient(client -> {
                // 抽签界面进世界后自己弹出来，会盖住整段录像。
                if (client.gui.screen() != null) {
                    client.gui.setScreen(null);
                }
                if (client.gui.screen() != null) {
                    covered++;
                }
                aim(client);
                String clips = sample(client, path, guestNetId);
                var stand = client.level.getEntity(camera);
                if (stand == null || Math.abs(net.minecraft.util.Mth.wrapDegrees(
                        client.gameRenderer.mainCamera().yRot() - stand.getYRot())) > AIM_SLACK) {
                    astray++;
                }
                return clips;
            });
            for (String clip : playing.split(" ")) {
                seen.add(clip.substring(0, Math.max(0, clip.indexOf('@'))));
            }
            rows.add(String.format(Locale.ROOT, "%d\t%d\t%.2f\t%s", rows.size(), (long) state[0], state[1], playing));
        }

        /** 机位：侧面跟拍或玩家右肩后，缓动跟过去；直接摆客户端那个盔甲架，不等服务端同步。 */
        private void aim(Minecraft client) {
            var stand = client.level.getEntity(camera);
            var player = client.player;
            if (stand == null || player == null) {
                return;
            }
            var guest = Optional.ofNullable(client.level.getEntity(guestNetId)).filter(Entity::isAlive);
            Vec3 me = player.position();
            Vec3 them = guest.map(Entity::position).orElse(me.add(0, 0, -6));
            Vec3 line = new Vec3(them.x - me.x, 0, them.z - me.z);
            double distance = line.length();
            Vec3 along = distance < 1.0E-3 ? new Vec3(0, 0, -1) : line.scale(1 / distance);
            Vec3 across = new Vec3(-along.z, 0, along.x);
            Vec3 wantAt;
            Vec3 wantAim;
            if (shot == Shot.SIDE) {
                // 来客斜前方：看得清手和脸。镜头不在玩家身上时原版不画玩家，框两个人只会空出半边。
                double near = distance > BOTH_WITHIN ? 1.5 : 1;
                wantAt = them.add(across.scale(3.4 * near)).subtract(along.scale(1.5 * near)).add(0, 1.5, 0);
                wantAim = them.add(0, 1.0, 0);
            } else {
                // 玩家右肩后的视线；离远了（走来、走开、打远了）就跟到他跟前几格。
                Vec3 from = distance > NEAR ? them.subtract(along.scale(NEAR)) : me;
                wantAt = from.subtract(along.scale(2)).add(across.scale(-0.9)).add(0, 2.0, 0);
                wantAim = them.add(0, 1.0, 0);
            }
            cameraAt = cameraAt == null ? wantAt : cameraAt.add(wantAt.subtract(cameraAt).scale(SMOOTH));
            aimAt = aimAt == null ? wantAim : aimAt.add(wantAim.subtract(aimAt).scale(SMOOTH));
            Vec3 view = aimAt.subtract(cameraAt);
            float yaw = (float) Math.toDegrees(Math.atan2(-view.x, view.z));
            float pitch = (float) -Math.toDegrees(Math.atan2(view.y, Math.sqrt(view.x * view.x + view.z * view.z)));
            double eye = stand.getEyeHeight();
            stand.snapTo(cameraAt.x, cameraAt.y - eye, cameraAt.z, yaw, pitch);
            stand.xo = stand.getX();
            stand.yo = stand.getY();
            stand.zo = stand.getZ();
            stand.xOld = stand.getX();
            stand.yOld = stand.getY();
            stand.zOld = stand.getZ();
            // 生物的视角取头的朝向，不是身子的：只转身子镜头会一直朝南（12-10 fs 那轮录了一地草）。
            stand.setYHeadRot(yaw);
            if (stand instanceof LivingEntity living) {
                living.yHeadRotO = yaw;
            }
            stand.yRotO = yaw;
            stand.xRotO = pitch;
            var look = guest.map(Entity::getEyePosition).orElse(null);
            if (look != null) {
                var eyes = player.getEyePosition();
                player.lookAt(Anchor.EYES, turned ? eyes.add(eyes.subtract(look)) : look);
            }
        }

        private static String sample(Minecraft client, Path path, int actor) {
            ClientFrames.capture(client, path, WIDTH, HEIGHT);
            var clips = new ArrayList<String>();
            var playback = PlayerAnimationClient.PLAYBACK.entity(actor);
            if (playback != null) {
                double now = PlayerPlayback.now(1);
                for (var clip : playback.active(now)) {
                    clips.add(String.format(Locale.ROOT, "%s@%.3f/%.3f", clip.entry().id(), clip.time(),
                            clip.weight()));
                }
            }
            return String.join(" ", clips);
        }
    }

    // ---- 小工具 ----

    private static FameVisits fame() {
        return StoryChat.fame;
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    private static Optional<Mob> guest(MinecraftServer server) {
        return fame().guest(player(server)).map(server.overworld()::getEntity).map(Mob.class::cast);
    }

    private static Optional<Entity> guest(MinecraftServer server, UUID id) {
        return Optional.ofNullable(id).map(server.overworld()::getEntity).filter(Entity::isAlive);
    }

    private static Predicate<MinecraftServer> stage(FameVisits.Stage stage) {
        return server -> fame().stage(player(server)).filter(stage::equals).isPresent();
    }

    private static void deeds(ServerPlayer player, int morality, int... deltas) {
        StoryChat.wuxia.records.change(player, (journey, day) -> {
            var builder = journey.toBuilder().setMorality(morality);
            for (int i = 0; i < deltas.length; i++) {
                builder.putLedger("recording/" + i + "/act",
                        dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry.newBuilder()
                                .setDelta(deltas[i]).build());
            }
            return Optional.of(builder.build());
        });
    }

    private static void run(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                command);
    }

    private static void waitFor(ClientGameTestContext context, int limit, String failure,
                                java.util.function.BooleanSupplier done) {
        for (int tick = 0; tick < limit; tick++) {
            if (done.getAsBoolean()) {
                return;
            }
            context.waitTick();
        }
        throw new IllegalStateException(failure);
    }
}
