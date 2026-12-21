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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.illager.Vindicator;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import org.lwjgl.glfw.GLFW;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 功法书逐式实拍：照拍摄单（{@code scripts/book_forms.py} 出的 tsv，{@code -PstoryForms=} 给绝对路径）一式一段，
 * 学会所在的卷、拿对兵器，由服务端真正施放。每一刻从侧面、斜前方两个机位各重画一帧，存到
 * {@code ../book-forms-frames/<书>/<式>/<side|front>-0000.png}；frames.tsv 记每帧的世界刻和 PA 正在播的剪辑。
 * 某一式没起手或播的不是拍摄单里的剪辑，记下来接着拍，最后一起报。
 * 拍摄单第九格可写拍法，逗号分开：{@code off} 左手持兵器、镜头换到左边；{@code rear} 身后也站一个靶子；
 * {@code struck} 守式成架后由身前靶子打一下；{@code far} 身前靶子站远些，给前冲的式留出路。
 *
 * <p>单子里书名写 tempo 的一行另拍《迸火急息集》：不运功、运完「叩拳引火」「碎步踏灰」各打一遍擂台三手拳、走一段路。</p>
 */
public final class BookFormsRecording implements FabricClientGameTest {
    private record Take(String book, String volume, String form, String name, String clip, int ticks, String weapon,
                        List<String> meridians, List<String> options) {
        static Take parse(String line) {
            // 第八格是内功要开的经脉，第九格是拍法，后者可以不写。
            var cells = line.split("\t", -1);
            return new Take(cells[0], cells[1], cells[2], cells[3], cells[4], Integer.parseInt(cells[5]), cells[6],
                    list(cells[7]), cells.length > 8 ? list(cells[8]) : List.of());
        }

        private static List<String> list(String cell) {
            // 空格子是空表。
            return cell.isEmpty() ? List.of() : List.of(cell.split(","));
        }

        boolean off() {
            // 左手持兵器的一段，另存一个目录。
            return options.contains(OFF);
        }
    }

    private static final String SCENE = "book-forms";
    private static final String TEMPO = "tempo";
    private static final String OFF = "off";
    private static final String REAR = "rear";
    private static final String STRUCK = "struck";
    private static final String FAR = "far";
    /** 守式成架后挨打的那一刻（横舟架浪第 8 刻成架）。 */
    private static final int STRUCK_TICK = 10;
    private static final String NAMESPACE = "meridian_story:";
    private static final Path FRAMES = Path.of("../book-forms-frames");
    private static final int WIDTH = 960;
    private static final int HEIGHT = 720;
    private static final int GROUND_Y = 65;
    private static final double START_X = 0.5;
    private static final double LANE_Z = 0.5;
    private static final int EAST = -90;
    private static final int WEST = 90;
    private static final double REACH = 1.6;
    /** 会往前冲的式，靶子离这么远，冲完不贴到身上。 */
    private static final double FAR_REACH = 2.2;
    private static final int LEAD = 4;
    private static final int TAIL = 6;
    private static final int SETTLE = 24;
    private static final int CAMERA_FOV = 44;
    private static final double EYE_Y = GROUND_Y + 1.18;
    private static final Camera SIDE = new Camera(1.15, EYE_Y, 4.4, 180, 3);
    private static final Camera FRONT = new Camera(3.9, GROUND_Y + 1.7, 3.1, 127, 10);
    private static final Camera LEFT_SIDE = new Camera(1.15, EYE_Y, -3.4, 0, 3);
    private static final Camera LEFT_FRONT = new Camera(3.9, GROUND_Y + 1.7, -2.1, 53, 10);
    private static final Camera WALK = new Camera(2.5, GROUND_Y + 1.6, 8.0, 180, 3);
    private static final List<String> RING = List.of("ring_body_jab", "ring_chin_cross", "ring_hook_finish");
    /** 三手拳一式接一式的间隔：前一式收势还没完就接下一式。 */
    private static final int RING_GAP = 16;
    private static final int RING_TICKS = 70;
    private static final int WALK_TICKS = 50;
    private static final double WALK_START = -3.5;
    private static final int FLINT_TICKS = 78;
    private static final int ASH_TICKS = 100;
    private static volatile Camera camera;
    private final List<String> problems = new ArrayList<>();
    private Vindicator target;
    private Vindicator rear;

    public static Camera view() {
        return camera;
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            var takes = Files.readAllLines(Path.of(System.getProperty("meridian.story.forms"))).stream()
                    .map(Take::parse).toList();
            prepare(context, world, takes);
            for (Take take : takes) {
                if (take.book().equals(TEMPO)) {
                    tempo(context, world);
                } else {
                    shoot(context, world, take);
                }
            }
            Files.writeString(FRAMES.resolve("problems.txt"), String.join("\n", problems) + "\n");
            isTrue(problems.isEmpty(), "有几式没拍好：\n%s", String.join("\n", problems));
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            camera = null;
        }
    }

    private static void prepare(ClientGameTestContext context, TestSingleplayerContext world, List<Take> takes)
            throws IOException {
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
        var volumes = new LinkedHashSet<String>();
        var meridians = new LinkedHashSet<String>();
        takes.forEach(take -> {
            if (!take.volume().isEmpty()) {
                volumes.add(take.volume());
            }
            meridians.addAll(take.meridians());
        });
        if (takes.stream().anyMatch(take -> take.book().equals(TEMPO))) {
            volumes.add("ring_one");
            volumes.add("ember_upper");
        }
        host.runOnServer(server -> {
            var player = YunxiRecording.player(server);
            player.setGameMode(GameType.SURVIVAL);
            player.getInventory().clearContent();
            YunxiPracticeBody.practitioner(player);
            YunxiPracticeBody.openAll(player, List.copyOf(meridians));
            YunxiPracticeBody.fill(player);
            volumes.forEach(volume -> TechniqueFabric.service().learn(player.getUUID(), NAMESPACE + volume));
        });
        context.runOnClient(client -> {
            client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            client.options.fov().set(CAMERA_FOV);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
    }

    /** 站回原位，清掉疲劳和冷却、补满真元，手里换成这一式的兵器。 */
    private void place(ClientGameTestContext context, TestServerContext host, double x, String weapon, boolean enemy) {
        host.runCommand("tp @a " + x + " " + GROUND_Y + " " + LANE_Z + " " + EAST + " 0");
        context.getInput().lookAt(EAST, 0);
        host.runCommand("meridian debug fatigue clear @a all");
        host.runCommand("meridian technique cooldown clear @a");
        host.runOnServer(server -> {
            var player = YunxiRecording.player(server);
            player.setHealth(player.getMaxHealth());
            YunxiPracticeBody.fill(player);
            player.getFoodData().setFoodLevel(20);
            var held = weapon.isEmpty() ? ItemStack.EMPTY
                    : new ItemStack(BuiltInRegistries.ITEM.getOptional(Identifier.parse(weapon)).orElseThrow());
            player.setItemInHand(InteractionHand.MAIN_HAND, held);
            player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            if (target != null) {
                target.discard();
                target = null;
            }
            if (rear != null) {
                rear.discard();
                rear = null;
            }
            if (enemy) {
                target = enemy(player.level(), START_X + REACH, WEST);
            }
        });
    }

    private static Vindicator enemy(ServerLevel level, double x, float yaw) {
        // 不动不出声的靶子。
        var mob = EntityTypes.VINDICATOR.create(level, EntitySpawnReason.COMMAND);
        mob.snapTo(x, GROUND_Y, LANE_Z, yaw, 0);
        mob.setYBodyRot(yaw);
        mob.setYHeadRot(yaw);
        mob.setNoAi(true /* noAi */);
        mob.setSilent(true /* silent */);
        // 挨打的台词气泡会盖住画面上沿，录像时不让靶子开口。
        mob.addTag("meridian.no_taunt");
        isTrue(level.addFreshEntity(mob), "没生成挨打的目标");
        return mob;
    }

    private void arrange(TestServerContext host, Take take) {
        // 按拍法把兵器换到左手、把身前靶子挪远、在身后添一个靶子。
        host.runOnServer(server -> {
            var player = YunxiRecording.player(server);
            if (take.off()) {
                player.setItemInHand(InteractionHand.OFF_HAND, player.getMainHandItem().copy());
                player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }
            if (take.options().contains(FAR)) {
                target.snapTo(START_X + FAR_REACH, GROUND_Y, LANE_Z, WEST, 0);
            }
            if (take.options().contains(REAR)) {
                rear = enemy(player.level(), START_X - REACH, EAST);
            }
        });
    }

    private void shoot(ClientGameTestContext context, TestSingleplayerContext world, Take take) throws IOException {
        var host = world.getServer();
        boolean inner = !take.meridians().isEmpty();
        place(context, host, START_X, take.weapon(), !inner);
        arrange(host, take);
        if (inner) {
            attune(host, take.meridians());
        }
        context.waitTicks(SETTLE);
        String directory = take.book() + "/" + take.form() + (take.off() ? "-off" : "");
        var views = take.off() ? List.of(LEFT_SIDE, LEFT_FRONT) : List.of(SIDE, FRONT);
        var reel = new Reel(context, host, directory, views);
        reel.advance(LEAD);
        if (!cast(host, take.form())) {
            return;
        }
        int left = take.ticks() + TAIL;
        if (take.options().contains(STRUCK)) {
            reel.advance(STRUCK_TICK);
            left -= STRUCK_TICK;
            host.runOnServer(server -> YunxiForms.incoming(YunxiRecording.player(server), target));
        }
        reel.advance(left);
        reel.finish();
        if (!reel.seen.contains(take.clip())) {
            problems.add(directory + "：该播 " + take.clip() + "，实际播的是 " + reel.seen);
        }
    }

    private static void attune(TestServerContext host, List<String> meridians) {
        host.runOnServer(server -> {
            var player = YunxiRecording.player(server);
            YunxiPracticeBody.fill(player);
            YunxiPracticeBody.attune(player, meridians, attribute(meridians.getFirst()));
        });
    }

    private static QiAttribute attribute(String meridian) {
        String organ = meridian.substring(meridian.indexOf('_') + 1, meridian.lastIndexOf('_'));
        return switch (organ) {
            case "liver", "gallbladder" -> QiAttribute.WOOD;
            case "heart", "small_intestine" -> QiAttribute.FIRE;
            case "spleen", "stomach" -> QiAttribute.EARTH;
            case "lung", "large_intestine" -> QiAttribute.METAL;
            default -> QiAttribute.WATER;
        };
    }

    private boolean cast(TestServerContext host, String form) {
        String refusal = host.computeOnServer(server -> {
            TechniqueFabric.service().tick();
            var outcome = YunxiForms.cast(YunxiRecording.player(server), NAMESPACE + form);
            return outcome.hasBinding() ? "" : outcome.toString().replace('\n', ' ');
        });
        if (!refusal.isEmpty()) {
            problems.add(form + " 没起手：" + refusal);
        }
        return refusal.isEmpty();
    }

    /** 动作速度对比：先不运功，再运完两样趁药力最足的时候，各打一遍三手拳、走一段。 */
    private void tempo(ClientGameTestContext context, TestSingleplayerContext world) throws IOException {
        var host = world.getServer();
        fight(context, host, "plain");
        walk(context, host, "plain");
        place(context, host, START_X, "", false);
        attune(host, List.of("left_heart_meridian", "left_small_intestine_meridian", "right_heart_meridian",
                "right_small_intestine_meridian"));
        context.waitTicks(SETTLE);
        cast(host, "ember_strike_flint");
        context.waitTicks(FLINT_TICKS);
        cast(host, "ember_stamp_ash");
        context.waitTicks(ASH_TICKS);
        fight(context, host, "ember");
        walk(context, host, "ember");
    }

    private void fight(ClientGameTestContext context, TestServerContext host, String label) throws IOException {
        // 场地清理不等 SETTLE：运功的药力只撑几秒。
        place(context, host, START_X, "", true);
        context.waitTicks(LEAD);
        var reel = new Reel(context, host, "tempo/fight-" + label, List.of(SIDE));
        int tick = 0;
        for (String form : RING) {
            cast(host, form);
            reel.advance(RING_GAP);
            tick += RING_GAP;
        }
        reel.advance(RING_TICKS - tick);
        reel.finish();
    }

    private void walk(ClientGameTestContext context, TestServerContext host, String label) throws IOException {
        place(context, host, WALK_START, "", false);
        context.waitTicks(LEAD);
        var reel = new Reel(context, host, "tempo/walk-" + label, List.of(WALK));
        context.getInput().holdKey(GLFW.GLFW_KEY_W);
        try {
            reel.advance(WALK_TICKS);
        } finally {
            context.getInput().releaseKey(GLFW.GLFW_KEY_W);
        }
        reel.finish();
    }

    /** 一段逐刻录像，每刻每个机位一帧。 */
    private final class Reel {
        private static final List<String> NAMES = List.of("side", "front");
        private final ClientGameTestContext context;
        private final TestServerContext host;
        private final Path directory;
        private final List<Camera> views;
        private final List<String> rows = new ArrayList<>();
        private final Set<String> seen = new LinkedHashSet<>();

        Reel(ClientGameTestContext context, TestServerContext host, String name, List<Camera> views)
                throws IOException {
            this.context = context;
            this.host = host;
            this.views = views;
            directory = Files.createDirectories(FRAMES.resolve(name));
        }

        void advance(int ticks) {
            for (int tick = 0; tick < ticks; tick++) {
                context.waitTick();
                String now = host.computeOnServer(server -> server.overworld().getGameTime() + "\t" + health());
                int frame = rows.size();
                String playing = context.computeOnClient(client -> sample(client, frame));
                rows.add(frame + "\t" + now + playing);
            }
        }

        private String health() {
            // 身前身后两个靶子的血，没有的不写；和玩家位置、剪辑写在同一格。
            return (target == null ? "" : String.format(Locale.ROOT, "front=%.1f ", target.getHealth()))
                    + (rear == null ? "" : String.format(Locale.ROOT, "rear=%.1f ", rear.getHealth()));
        }

        private String sample(Minecraft client, int frame) {
            for (int view = 0; view < views.size(); view++) {
                camera = views.get(view);
                ClientFrames.capture(client, directory.resolve(String.format(Locale.ROOT, "%s-%04d.png",
                        NAMES.get(view), frame)), WIDTH, HEIGHT);
            }
            var clips = new ArrayList<String>();
            clips.add(String.format(Locale.ROOT, "x=%.3f", client.player.getX()));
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
            Files.writeString(directory.resolve("frames.tsv"),
                    "frame\tworld_tick\tplayer_x clip@seconds/weight\n" + String.join("\n", rows) + "\n");
        }
    }
}
