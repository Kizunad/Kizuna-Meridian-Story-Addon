package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.meridian.core.Qi.QiAttribute;
import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.story.fabric.YunxiForms;
import dev.kizuna.meridian.story.fabric.client.YunxiRecording.Camera;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.playeranimation.client.PlayerAnimationClient;
import dev.kizuna.playeranimation.client.PlayerPlayback;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 真炁六套整条连招实拍（{@code -PstoryScene=zhenqi-chains}）：苇间五剑、重脊四刀、渡舷五枪、守院四棍、崩岳四锤各拍主手、
 * 副手一遍，透腑四掌空手只拍一遍；只拍其中几段加 {@code -PstoryTakes=段名,段名}。
 * 身前身后各站一个挨打的卫道士；守院四棍有一下往右拨，第二个靶子改站身体右侧，机位都放左边免得被它挡住。每一刻从持兵器那一侧、斜前方两个机位各重画一帧，存到
 * {@code ../zhenqi-chain-frames/<段>/<side|front>-0000.png}；守院四棍、崩岳四锤另拍主手、副手两段第一人称，
 * 透腑四掌另拍一段（eyes-0000.png），看自己眼里兵器握得对不对、挡不挡画面。
 * 没有连招会用到的四件剧情兵器（木背练刀、养父的旧剑、断裂的旧剑、剑鞘）只站着拿，左右手各拍几帧（段名 {@code hold_} 开头）。frames.tsv 记每帧的世界刻、离起手的刻数、
 * PA 正在播的剪辑和两个靶子的血、位置。卫道士靶子关了 AI，谁也推不动；看击退的段（段名带 {@code -push}）换成推得动的牛。
 * 播的不是该播的剪辑（主手版或 _off 版）、或者没起手，记下来最后一起报。
 */
public final class ZhenqiChainRecording implements FabricClientGameTest {
    /**
     * 一段：段名、要读的卷、连招式 ID、该播的剪辑、剪辑刻数、兵器、出招手、第二个靶子离多远、它是否站在身体右侧（否则在身后）、
     * 经脉里的属性、是否第一人称。 */
    private record Take(String name, List<String> volumes, String chain, String clip, int ticks, String weapon,
                        InteractionHand hand, double rear, boolean flank, QiAttribute qi,
                        boolean eyes) {
        Take(String name, List<String> volumes, String chain, String clip, int ticks, String weapon,
                InteractionHand hand, double rear) {
            // 前三套：第二个靶子站身后，末段走金行。
            this(name, volumes, chain, clip, ticks, weapon, hand, rear, false /* flank */, QiAttribute.METAL,
                    false /* eyes */);
        }

        static Take gate(String name, String clip, InteractionHand hand, boolean eyes) {
            // 守院四棍：第二个靶子站身体右侧，末段走火行。
            return new Take(name, GATE, "gate_zhenqi_chain", clip, GATE_TICKS, STAFF, hand, REACH, true /* flank */,
                    QiAttribute.FIRE, eyes);
        }

        static Take hold(String item, InteractionHand hand) {
            // 只站着拿、不出招：没有连招和剪辑，两个靶子挪远，免得挡住兵器。
            String side = hand == InteractionHand.OFF_HAND ? "_off" : "";
            return new Take("hold_" + item + side, List.of(), "" /* chain */, "" /* clip */, 0 /* ticks */,
                    NAMESPACE + item, hand, ASIDE);
        }

        boolean still() {
            // 没有连招就是只站着拿的段。
            return chain.isEmpty();
        }

        static Take palm(String name, boolean eyes) {
            // 透腑四掌：空手，没有 _off 版；第二个靶子站身后，末段走火行。
            return new Take(name, THROUGH, "through_zhenqi_chain", "through_zhenqi_chain", THROUGH_TICKS, BARE,
                    InteractionHand.MAIN_HAND, REACH, false /* flank */, QiAttribute.FIRE, eyes);
        }

        static Take hammer(String name, String clip, InteractionHand hand, boolean eyes) {
            // 崩岳四锤：末锤扫四周一圈，第二个靶子站身后，末段走金行。
            return new Take(name, HAMMER, "hammer_zhenqi_chain", clip, HAMMER_TICKS, MACE, hand, REACH,
                    false /* flank */, QiAttribute.METAL, eyes);
        }
    }

    /** 段名带这个后缀的，靶子换成推得动的牛。 */
    private static final String PUSH = "-push";
    private static final String SCENE = "zhenqi-chains";
    private static final String NAMESPACE = "meridian_story:";
    private static final Path FRAMES = Path.of("../zhenqi-chain-frames");
    private static final int WIDTH = 960;
    private static final int HEIGHT = 720;
    private static final int GROUND_Y = 65;
    private static final double START_X = 0.5;
    private static final double LANE_Z = 0.5;
    private static final int EAST = -90;
    private static final int WEST = 90;
    private static final int NORTH = 180;
    private static final double REACH = 1.6;
    /** 只站着拿兵器的段里，靶子离人多远。 */
    private static final double ASIDE = 6;
    private static final int LEAD = 6;
    private static final int TAIL = 12;
    private static final int SETTLE = 24;
    private static final int CAMERA_FOV = 50;
    /** 第一人称用原版默认视野。 */
    private static final int EYES_FOV = 70;
    private static final float TOUGH_HEALTH = 1000;
    private static final double EYE_Y = GROUND_Y + 1.18;
    /** 主手（右手）一侧和斜前方；副手两个机位按过道中线镜像到左边。 */
    private static final Camera RIGHT_SIDE = new Camera(0.9, EYE_Y, 5.0, 180, 3);
    private static final Camera RIGHT_FRONT = new Camera(3.9, GROUND_Y + 1.7, 3.1, 127, 10);
    private static final Camera LEFT_SIDE = new Camera(0.9, EYE_Y, -4.0, 0, 3);
    private static final Camera LEFT_FRONT = new Camera(3.9, GROUND_Y + 1.7, -2.1, 53, 10);
    /** 只站着拿兵器的段，机位拉近，看得清握法。 */
    private static final Camera RIGHT_SIDE_NEAR = new Camera(0.7, GROUND_Y + 1.1, 3.1, 180, 2);
    private static final Camera RIGHT_FRONT_NEAR = new Camera(2.5, GROUND_Y + 1.4, 2.15, 129.5F, 10);
    private static final Camera LEFT_SIDE_NEAR = new Camera(0.7, GROUND_Y + 1.1, -2.1, 0, 2);
    private static final Camera LEFT_FRONT_NEAR = new Camera(2.5, GROUND_Y + 1.4, -1.15, 50.5F, 10);
    private static final List<String> WEIJIAN = List.of("weijian_upper", "weijian_middle", "weijian_zhenqi");
    private static final List<String> SABER = List.of("saber_upper", "saber_lower", "saber_zhenqi");
    private static final List<String> FERRY = List.of("ferry_upper", "ferry_lower", "ferry_zhenqi");
    private static final List<String> GATE = List.of("gate_upper", "gate_lower", "gate_zhenqi");
    private static final List<String> THROUGH = List.of("through_upper", "through_lower", "through_zhenqi");
    private static final List<String> HAMMER = List.of("hammer_upper", "hammer_lower", "hammer_zhenqi");
    private static final String SWORD = "minecraft:iron_sword";
    private static final String STEEL_SABER = "meridian_story:broad_tipped_steel_saber";
    private static final String SPEAR = "minecraft:iron_spear";
    private static final String STAFF = "meridian_story:white_wax_staff";
    private static final String MACE = "minecraft:mace";
    /** 空手：两手都不放东西。 */
    private static final String BARE = "minecraft:air";
    /** 透腑四掌剪辑 3.85 秒。 */
    private static final int THROUGH_TICKS = 77;
    /** 崩岳四锤剪辑 4.4 秒。 */
    private static final int HAMMER_TICKS = 88;
    /** 守院四棍剪辑 3.95 秒。 */
    private static final int GATE_TICKS = 79;
    /** 渡舷五枪剪辑 4.3 秒；第五枪三百三十度横扫够得着身后，靶子和 GameTest 一样站 1.6 米。 */
    private static final int FERRY_TICKS = 86;
    private static final List<Take> TAKES = List.of(
            new Take("weijian_zhenqi_chain", WEIJIAN, "weijian_zhenqi_chain", "weijian_zhenqi_chain", 78, SWORD,
                    InteractionHand.MAIN_HAND, REACH),
            new Take("weijian_zhenqi_chain_off", WEIJIAN, "weijian_zhenqi_chain", "weijian_zhenqi_chain_off", 78,
                    SWORD, InteractionHand.OFF_HAND, REACH),
            new Take("saber_zhenqi_chain", SABER, "saber_zhenqi_chain", "saber_zhenqi_chain", 69, STEEL_SABER,
                    InteractionHand.MAIN_HAND, 1.0),
            new Take("saber_zhenqi_chain_off", SABER, "saber_zhenqi_chain", "saber_zhenqi_chain_off", 69,
                    STEEL_SABER, InteractionHand.OFF_HAND, 1.0),
            new Take("ferry_zhenqi_chain", FERRY, "ferry_zhenqi_chain", "ferry_zhenqi_chain", FERRY_TICKS, SPEAR,
                    InteractionHand.MAIN_HAND, REACH),
            new Take("ferry_zhenqi_chain_off", FERRY, "ferry_zhenqi_chain", "ferry_zhenqi_chain_off", FERRY_TICKS,
                    SPEAR, InteractionHand.OFF_HAND, REACH),
            new Take("ferry_zhenqi_chain-push", FERRY, "ferry_zhenqi_chain", "ferry_zhenqi_chain", FERRY_TICKS,
                    SPEAR, InteractionHand.MAIN_HAND, REACH),
            Take.gate("gate_zhenqi_chain", "gate_zhenqi_chain", InteractionHand.MAIN_HAND, false /* eyes */),
            Take.gate("gate_zhenqi_chain_off", "gate_zhenqi_chain_off", InteractionHand.OFF_HAND, false /* eyes */),
            Take.gate("gate_zhenqi_chain-eyes", "gate_zhenqi_chain", InteractionHand.MAIN_HAND, true /* eyes */),
            Take.gate("gate_zhenqi_chain_off-eyes", "gate_zhenqi_chain_off", InteractionHand.OFF_HAND,
                    true /* eyes */),
            Take.palm("through_zhenqi_chain", false /* eyes */),
            Take.palm("through_zhenqi_chain-eyes", true /* eyes */),
            Take.hammer("hammer_zhenqi_chain", "hammer_zhenqi_chain", InteractionHand.MAIN_HAND, false /* eyes */),
            Take.hammer("hammer_zhenqi_chain_off", "hammer_zhenqi_chain_off", InteractionHand.OFF_HAND,
                    false /* eyes */),
            Take.hammer("hammer_zhenqi_chain-eyes", "hammer_zhenqi_chain", InteractionHand.MAIN_HAND,
                    true /* eyes */),
            Take.hammer("hammer_zhenqi_chain_off-eyes", "hammer_zhenqi_chain_off", InteractionHand.OFF_HAND,
                    true /* eyes */),
            Take.hold("wooden_training_saber", InteractionHand.MAIN_HAND),
            Take.hold("wooden_training_saber", InteractionHand.OFF_HAND),
            Take.hold("grave_sword", InteractionHand.MAIN_HAND),
            Take.hold("grave_sword", InteractionHand.OFF_HAND),
            Take.hold("broken_grave_sword", InteractionHand.MAIN_HAND),
            Take.hold("broken_grave_sword", InteractionHand.OFF_HAND),
            Take.hold("grave_scabbard", InteractionHand.MAIN_HAND),
            Take.hold("grave_scabbard", InteractionHand.OFF_HAND));
    private static volatile Camera camera;
    private final List<String> problems = new ArrayList<>();
    private Mob front;
    private Mob rear;

    public static Camera view() {
        // 录像期间的固定机位；不录时为空，镜头照常跟人。
        return camera;
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        // 只在点名这一场景时录；点名的几段（没点就是全部）依次拍完再统一报问题。
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            prepare(context, world);
            for (Take take : wanted()) {
                shoot(context, world, take);
            }
            Files.writeString(FRAMES.resolve("problems.txt"), String.join("\n", problems) + "\n");
            isTrue(problems.isEmpty(), "有几段没拍好：\n%s", String.join("\n", problems));
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            camera = null;
        }
    }

    private static List<Take> wanted() {
        // -PstoryTakes 点了段名就只拍那几段，写错的段名当场报错，免得白跑一趟。
        String named = System.getProperty("meridian.story.takes", "");
        if (named.isBlank()) {
            return TAKES;
        }
        var names = List.of(named.split(","));
        var takes = TAKES.stream().filter(take -> names.contains(take.name())).toList();
        isTrue(takes.size() == names.size(), "-PstoryTakes 里有认不出的段名：%s", named);
        return takes;
    }

    private static void prepare(ClientGameTestContext context, TestSingleplayerContext world) throws IOException {
        // 平地场子、正午；练家子到真炁境，学齐六部的上下卷和真炁篇。
        Files.createDirectories(FRAMES);
        world.getConnection().waitForChunksRender();
        var host = world.getServer();
        host.runCommand("fill -16 64 -16 16 80 16 air");
        host.runCommand("fill -16 64 -16 16 64 16 grass_block");
        host.runCommand("fill -10 64 -2 14 64 3 smooth_stone");
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        host.runCommand("gamerule advance_time false");
        host.runCommand("gamerule spawn_monsters false");
        host.runOnServer(server -> {
            var player = player(server);
            player.setGameMode(GameType.SURVIVAL);
            player.getInventory().clearContent();
            YunxiPracticeBody.practitioner(player);
            var volumes = new LinkedHashSet<String>(WEIJIAN);
            volumes.addAll(SABER);
            volumes.addAll(FERRY);
            volumes.addAll(GATE);
            volumes.addAll(THROUGH);
            volumes.addAll(HAMMER);
            volumes.forEach(volume -> TechniqueFabric.service().learn(player.getUUID(), NAMESPACE + volume));
        });
    }

    private static void look(ClientGameTestContext context, boolean eyes) {
        // 固定机位藏掉界面；第一人称留着，藏界面会连手里的兵器一起藏掉。
        context.runOnClient(client -> {
            camera = null;
            client.options.setCameraType(eyes ? CameraType.FIRST_PERSON : CameraType.THIRD_PERSON_BACK);
            client.options.fov().set(eyes ? EYES_FOV : CAMERA_FOV);
            if (client.gui.hud.isHidden() == eyes) {
                client.gui.hud.toggle();
            }
        });
    }

    private void place(ClientGameTestContext context, TestServerContext host, Take take) {
        // 站回原位，清疲劳和冷却、补满血和真元（换成这一段的属性），兵器放到这一段的出招手；身前立一个靶子，另一个立在身后或右侧。
        host.runCommand("tp @a " + START_X + " " + GROUND_Y + " " + LANE_Z + " " + EAST + " 0");
        context.getInput().lookAt(EAST, 0);
        host.runCommand("meridian debug fatigue clear @a all");
        host.runCommand("meridian technique cooldown clear @a");
        host.runOnServer(server -> {
            var player = player(server);
            player.setHealth(player.getMaxHealth());
            player.getFoodData().setFoodLevel(20);
            YunxiPracticeBody.fill(player);
            YunxiPracticeBody.attune(player, YunxiPracticeBody.HANDS, take.qi());
            var item = BuiltInRegistries.ITEM.getOptional(Identifier.parse(take.weapon())).orElseThrow();
            var weapon = new ItemStack(item);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            player.setItemInHand(take.hand(), weapon);
            if (front != null) {
                front.discard();
                rear.discard();
            }
            boolean push = take.name().endsWith(PUSH);
            front = target(player.level(), push, START_X + (take.still() ? ASIDE : REACH), LANE_Z, WEST);
            // 人朝东，右侧是南（+Z）；右侧的靶子面朝北对着人。
            rear = take.flank() ? target(player.level(), push, START_X, LANE_Z + take.rear(), NORTH)
                    : target(player.level(), push, START_X - take.rear(), LANE_Z, EAST);
        });
    }

    private static Mob target(ServerLevel level, boolean push, double x, double z, float yaw) {
        // 不动不出声、血量放大到砍不死的靶子，才看得清每一下砍在哪、数得清掉几次血；看击退时换成自己不走、但推得动的牛。
        EntityType<? extends Mob> type = push ? EntityTypes.COW : EntityTypes.VINDICATOR;
        var mob = type.create(level, EntitySpawnReason.COMMAND);
        mob.snapTo(x, GROUND_Y, z, yaw, 0);
        mob.setYBodyRot(yaw);
        mob.setYHeadRot(yaw);
        if (push) {
            mob.removeFreeWill();
        } else {
            mob.setNoAi(true /* noAi */);
        }
        mob.setSilent(true /* silent */);
        // 挨打的台词气泡会叠在片子左上角的式名上，录像时不让靶子开口。
        mob.addTag("meridian.no_taunt");
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(TOUGH_HEALTH);
        mob.setHealth(TOUGH_HEALTH);
        isTrue(level.addFreshEntity(mob), "没生成挨打的靶子");
        return mob;
    }

    private void shoot(ClientGameTestContext context, TestSingleplayerContext world, Take take) throws IOException {
        // 一段：站好、等落定，开拍后第 LEAD 刻起手，拍完剪辑全长再多几刻，最后核对播的剪辑。
        var host = world.getServer();
        look(context, take.eyes());
        place(context, host, take);
        boolean left = take.flank() || take.hand() == InteractionHand.OFF_HAND;
        List<Camera> views = take.eyes() ? List.of()
                : take.still() ? (left ? List.of(LEFT_SIDE_NEAR, LEFT_FRONT_NEAR)
                        : List.of(RIGHT_SIDE_NEAR, RIGHT_FRONT_NEAR))
                : left ? List.of(LEFT_SIDE, LEFT_FRONT) : List.of(RIGHT_SIDE, RIGHT_FRONT);
        context.waitTicks(SETTLE);
        var reel = new Reel(context, host, take.name(), views);
        reel.advance(LEAD);
        if (take.still()) {
            reel.finish();
            return;
        }
        if (!cast(host, take)) {
            reel.finish();
            return;
        }
        reel.cast = reel.rows.size();
        reel.advance(take.ticks() + TAIL);
        reel.finish();
        if (!reel.seen.contains(take.clip())) {
            problems.add(take.name() + "：该播 " + take.clip() + "，实际播的是 " + reel.seen);
        }
    }

    private boolean cast(TestServerContext host, Take take) {
        // 服务端真正施放整套连招；没受理就记下原因。
        String refusal = host.computeOnServer(server -> {
            TechniqueFabric.service().tick();
            var outcome = YunxiForms.cast(player(server), NAMESPACE + take.chain());
            return outcome.hasBinding() ? "" : outcome.toString().replace('\n', ' ');
        });
        if (!refusal.isEmpty()) {
            problems.add(take.name() + " 没起手：" + refusal);
        }
        return refusal.isEmpty();
    }

    static ServerPlayer player(MinecraftServer server) {
        // 单人世界里唯一的玩家。
        return server.getPlayerList().getPlayers().getFirst();
    }

    /** 一段逐刻录像，每刻每个机位一帧，另记两个靶子的血。 */
    private final class Reel {
        private static final List<String> NAMES = List.of("side", "front");
        private final ClientGameTestContext context;
        private final TestServerContext host;
        private final Path directory;
        private final List<Camera> views;
        private final List<String> rows = new ArrayList<>();
        private final Set<String> seen = new LinkedHashSet<>();
        private int cast = -1;

        Reel(ClientGameTestContext context, TestServerContext host, String name, List<Camera> views)
                throws IOException {
            // 每段一个目录。
            this.context = context;
            this.host = host;
            this.views = views;
            directory = Files.createDirectories(FRAMES.resolve(name));
        }

        void advance(int ticks) {
            // 走一刻拍一帧：世界刻、离起手几刻、两个靶子的血、正在播的剪辑。
            for (int tick = 0; tick < ticks; tick++) {
                context.waitTick();
                String server = host.computeOnServer(level -> String.format(Locale.ROOT, "%d\t%.1f\t%.1f",
                        level.overworld().getGameTime(), front.getHealth(), rear.getHealth()));
                String stood = host.computeOnServer(level -> String.format(Locale.ROOT, "%.3f,%.3f %.3f,%.3f",
                        front.getX(), front.getZ(), rear.getX(), rear.getZ()));
                int frame = rows.size();
                String playing = context.computeOnClient(client -> sample(client, frame));
                int since = cast < 0 ? -1 : frame - cast;
                rows.add(frame + "\t" + since + "\t" + server + "\t" + playing + "\t" + stood);
            }
        }

        private String sample(Minecraft client, int frame) {
            // 两个机位（第一人称只有自己眼里这一个）各重画一帧，再读 PA 这一刻在播哪段剪辑、播到第几秒。
            if (views.isEmpty()) {
                ClientFrames.capture(client, directory.resolve(String.format(Locale.ROOT, "eyes-%04d.png", frame)),
                        WIDTH, HEIGHT);
            }
            for (int view = 0; view < views.size(); view++) {
                camera = views.get(view);
                ClientFrames.capture(client, directory.resolve(String.format(Locale.ROOT, "%s-%04d.png",
                        NAMES.get(view), frame)), WIDTH, HEIGHT);
            }
            var clips = new ArrayList<String>();
            var playback = PlayerAnimationClient.PLAYBACK.player(client.player.getUUID());
            if (playback != null) {
                for (var clip : playback.active(PlayerPlayback.now(1))) {
                    seen.add(clip.entry().id());
                    clips.add(String.format(Locale.ROOT, "%s@%.3f/%.3f", clip.entry().id(), clip.time(),
                            clip.weight()));
                }
            }
            return String.join(" ", clips);
        }

        void finish() throws IOException {
            // 写帧表。
            Files.writeString(directory.resolve("frames.tsv"),
                    "frame\tsince_cast\tworld_tick\tfront_health\trear_health\tclip@seconds/weight\tfront_xz rear_xz\n"
                            + String.join("\n", rows) + "\n");
        }
    }
}
