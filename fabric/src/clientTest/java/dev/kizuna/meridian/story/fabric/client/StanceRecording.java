package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.story.fabric.YunxiForms;
import dev.kizuna.meridian.story.fabric.client.YunxiRecording.Camera;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.world.TechniqueShoveScope;
import dev.kizuna.meridian.technique.server.TechniqueService.StaggerKind;
import dev.kizuna.meridian.technique.server.TechniqueShoves;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.illager.Vindicator;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 站位实拍：《行伍铁枪》四式各打一名卫道士，另拍三段站位：开山掌推人撞墙不穿墙、锤钩把人拉到身前停住、
 * 开山掌扫腿对没伤的人只踉跄、对腿伤的人必倒。每刻从侧面、斜前方两个机位各重画一帧，存到
 * {@code ../stance-frames/<段>/<side|front>-0000.png}；frames.tsv 记每帧两人的位置、目标的倒地和踉跄剩余毫秒、
 * PA 正在播的剪辑。哪一段和预期不符记下来接着拍，最后一起报。
 *
 * <p>挨打的卫道士要能被推动，所以不关 AI（关了 AI 的生物不按速度移动），改成走速为零；玩家设成无敌，卫道士就不把他当敌人。
 * 不能用同队：人类附属的出手判定会跳过同队目标。</p>
 */
public final class StanceRecording implements FabricClientGameTest {
    /** 一段：段名、式、兵器、目标在玩家东边多远（负数是身后）、墙在目标东边多远（0 是不砌墙）、目标腿伤不伤、该播的剪辑。 */
    private record Take(String name, String form, String weapon, double reach, double wall, boolean lame,
                        String clip) { }

    private static final String SCENE = "stance";
    private static final String NAMESPACE = "meridian_story:";
    private static final Path FRAMES = Path.of("../stance-frames");
    private static final String SPEAR = "minecraft:iron_spear";
    private static final String MACE = "minecraft:mace";
    private static final String BARE = "";
    private static final int FULL_FOOD = 20;
    private static final int WIDTH = 960;
    private static final int HEIGHT = 720;
    private static final int GROUND_Y = 65;
    private static final double START_X = 0.5;
    private static final double LANE_Z = 0.5;
    private static final int EAST = -90;
    private static final int WEST = 90;
    private static final int LEAD = 6;
    /** 最长的一式（扫腿）起手加收势约 31 刻，再留着看人挪完、倒地。 */
    private static final int TAKE_TICKS = 50;
    private static final int SETTLE = 24;
    private static final int CAMERA_FOV = 50;
    private static final double EYE_Y = GROUND_Y + 1.2;
    private static final Camera SIDE = new Camera(1.0, EYE_Y, 6.2, 180, 4);
    private static final Camera FRONT = new Camera(4.6, GROUND_Y + 1.8, 3.4, 127, 12);
    /** 两人的半宽之和加上拉近留的空隙（功法库默认 0.4 米），再留一点浮点余量。 */
    private static final double HALF_WIDTHS = 0.6;
    private static final double PULL_GAP = 0.4;
    private static final double SLACK = 0.05;
    /** 挪动小于这么多就算没挪。 */
    private static final double MOVED = 0.2;
    /** 腿伤靠摔伤（原版摔落伤只落腿）一点点打出来，打到站不稳为止。 */
    private static final float LEG_HIT = 4;
    private static final double LAME_MAX_HEALTH = 300;
    private static final int LEG_TRIES = 40;
    private static final List<Take> TAKES = List.of(
            new Take("tieqiang_long_thrust", "tieqiang_long_thrust", SPEAR, 2.6, 0, false, "changbing_chuo"),
            new Take("tieqiang_sweep", "tieqiang_sweep", SPEAR, 1.8, 0, false, "changbing_sao"),
            new Take("tieqiang_lift", "tieqiang_lift", SPEAR, 1.8, 0, false, "changbing_tiao"),
            new Take("tieqiang_turn_thrust", "tieqiang_turn_thrust", SPEAR, -1.8, 0, false, "changbing_huishen"),
            new Take("push_wall", "kaishan_push", BARE, 1.4, 1.4, false, "quanjiao_tuizhang"),
            new Take("pull_stop", "hammer_hook", MACE, 2.4, 0, false, "chui_gouyan"),
            new Take("trip_sound", "kaishan_leg_sweep", BARE, 1.4, 0, false, "quanjiao_saotui"),
            new Take("trip_lame", "kaishan_leg_sweep", BARE, 1.4, 0, true, "quanjiao_saotui"));
    private static volatile Camera camera;
    private final List<String> problems = new ArrayList<>();
    private Vindicator target;

    /** 录像机位给镜头钩子读；不在录这一段时是空。 */
    public static Camera view() {
        return camera;
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        // 只在指定站位场景时拍；拍完写结果文件，有不符的段一起报失败。
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            prepare(context, world);
            for (Take take : TAKES) {
                shoot(context, world.getServer(), take);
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

    private static void prepare(ClientGameTestContext context, TestSingleplayerContext world) throws IOException {
        // 平地石板场、正午晴天；玩家练成能出凡人式的身子，学三卷；玩家无敌，卫道士不找他打。
        Files.createDirectories(FRAMES);
        world.getConnection().waitForChunksRender();
        var host = world.getServer();
        host.runCommand("fill -16 64 -16 16 80 16 air");
        host.runCommand("fill -16 64 -16 16 64 16 grass_block");
        host.runCommand("fill -10 64 -3 14 64 4 smooth_stone");
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        host.runCommand("difficulty easy");
        host.runCommand("gamerule advance_time false");
        host.runCommand("gamerule spawn_monsters false");
        host.runOnServer(server -> {
            var player = YunxiRecording.player(server);
            player.setGameMode(GameType.SURVIVAL);
            player.setInvulnerable(true /* invulnerable */);
            player.getInventory().clearContent();
            YunxiPracticeBody.practitioner(player);
            YunxiPracticeBody.fill(player);
            for (String volume : List.of("tieqiang_zhongping", "kaishan_pozhang", "hammer_upper")) {
                TechniqueFabric.service().learn(player.getUUID(), NAMESPACE + volume);
            }
        });
        context.runOnClient(client -> {
            client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            client.options.fov().set(CAMERA_FOV);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
    }

    private void shoot(ClientGameTestContext context, TestServerContext host, Take take) throws IOException {
        // 摆好场地和人，等站稳，起手前后逐刻录，拍完照段名核对结果。
        place(context, host, take);
        String steady = take.lame() ? lame(host) : "";
        if (!steady.isEmpty()) {
            problems.add(take.name() + "：摔了 " + LEG_TRIES + " 下腿还站得稳（" + steady + "）");
        }
        context.waitTicks(SETTLE);
        var before = positions(host);
        var reel = new Reel(context, host, take.name());
        reel.advance(LEAD);
        if (!cast(host, take.form())) {
            return;
        }
        reel.advance(TAKE_TICKS);
        reel.finish();
        if (!reel.seen.contains(take.clip())) {
            problems.add(take.name() + "：该播 " + take.clip() + "，实际播的是 " + reel.seen);
        }
        judge(take, before, positions(host), reel);
    }

    private void place(ClientGameTestContext context, TestServerContext host, Take take) {
        // 拆掉上一段的墙和人，玩家回原位、清冷却疲劳、换兵器，按这一段摆目标和墙。
        host.runCommand("fill -4 65 -2 8 67 3 air");
        host.runCommand("tp @a " + START_X + " " + GROUND_Y + " " + LANE_Z + " " + EAST + " 0");
        context.getInput().lookAt(EAST, 0);
        host.runCommand("meridian debug fatigue clear @a all");
        host.runCommand("meridian technique cooldown clear @a");
        double x = START_X + take.reach();
        if (take.wall() > 0) {
            int column = (int) Math.floor(x + take.wall());
            host.runCommand("fill " + column + " 65 -1 " + column + " 67 2 stone_bricks");
        }
        host.runOnServer(server -> arm(server, take.weapon()));
        host.runOnServer(server -> spawn(server, x));
    }

    private static void arm(MinecraftServer server, String weapon) {
        // 血、真元、饱食补满，主手换成这一段的兵器，副手空着。
        var player = YunxiRecording.player(server);
        player.setHealth(player.getMaxHealth());
        YunxiPracticeBody.fill(player);
        player.getFoodData().setFoodLevel(FULL_FOOD);
        var held = weapon.isEmpty() ? ItemStack.EMPTY
                : new ItemStack(BuiltInRegistries.ITEM.getOptional(Identifier.parse(weapon)).orElseThrow());
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
    }

    private void spawn(MinecraftServer server, double x) {
        // 卫道士空手、面朝玩家站在这一段的位置；走速为零，只会被推着动。
        if (target != null) {
            target.discard();
        }
        var player = YunxiRecording.player(server);
        target = EntityTypes.VINDICATOR.create(player.level(), EntitySpawnReason.COMMAND);
        int yaw = x > START_X ? WEST : EAST;
        target.snapTo(x, GROUND_Y, LANE_Z, yaw, 0);
        target.setYBodyRot(yaw);
        target.setYHeadRot(yaw);
        target.setSilent(true /* silent */);
        target.setPersistenceRequired();
        target.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        isTrue(player.level().addFreshEntity(target), "没生成挨打的目标");
    }

    private String lame(TestServerContext host) {
        // 血量上限调高、补满一次，再一下一下摔伤腿，中途不回血（回血可能连腿一起养好），
        // 直到功法库认定它站不稳；站不稳返回空串，否则返回最后读到的腿力和血量，写进问题单。
        return host.computeOnServer(server -> {
            var level = YunxiRecording.player(server).level();
            target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(LAME_MAX_HEALTH);
            target.setHealth(target.getMaxHealth());
            for (int hit = 0; hit < LEG_TRIES; hit++) {
                if (TechniqueShoves.Scale.DEFAULT.unsteady(TechniqueShoveScope.footing(target))) {
                    return "";
                }
                target.invulnerableTime = 0;
                target.hurtServer(level, level.damageSources().fall(), LEG_HIT);
            }
            var footing = TechniqueShoveScope.footing(target);
            return TechniqueShoves.Scale.DEFAULT.unsteady(footing) ? ""
                    : "腿力 " + footing.legCapability() + "，血 " + target.getHealth();
        });
    }

    private boolean cast(TestServerContext host, String form) {
        // 由服务端真正施放；没起手就记下拒绝的原因。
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

    /** 玩家和目标的东西向坐标、目标的血。 */
    private record Spot(double player, double target, float health) { }

    private Spot positions(TestServerContext host) {
        // 在服务端读，和结算用的是同一份位置。
        return host.computeOnServer(server -> new Spot(YunxiRecording.player(server).getX(), target.getX(),
                target.getHealth()));
    }

    private void judge(Take take, Spot before, Spot after, Reel reel) {
        // 每段只核它要演示的那一件事。
        double moved = Math.abs(after.target() - before.target());
        switch (take.name()) {
            case "tieqiang_sweep" -> expect(take, after.target() - before.target() > MOVED, "没被扫开", after);
            case "tieqiang_turn_thrust" -> expect(take, Math.signum(after.target() - after.player())
                    != Math.signum(before.target() - before.player()), "两人没换位", after);
            case "push_wall" -> {
                double face = Math.floor(START_X + take.reach() + take.wall());
                expect(take, moved > MOVED, "没被推开", after);
                expect(take, after.target() <= face - HALF_WIDTHS / 2 + SLACK, "穿进墙里", after);
            }
            case "pull_stop" -> {
                expect(take, moved > MOVED, "没被拉近", after);
                expect(take, after.target() - after.player() >= HALF_WIDTHS + PULL_GAP - SLACK, "拉过了头", after);
            }
            case "trip_sound" -> {
                expect(take, reel.maxDown == 0, "没伤也倒了", after);
                expect(take, reel.maxHit > 0, "没踉跄", after);
            }
            case "trip_lame" -> expect(take, reel.maxDown > 0, "腿伤了也没倒", after);
            default -> expect(take, after.health() < before.health() || reel.maxHurt > 0 || reel.maxHit > 0,
                    "没打中", after);
        }
    }

    private void expect(Take take, boolean condition, String failure, Spot after) {
        // 不符的记一行，带上收尾时两人的位置，接着拍下一段。
        if (!condition) {
            problems.add(String.format(Locale.ROOT, "%s：%s（玩家 x=%.3f，目标 x=%.3f）", take.name(), failure,
                    after.player(), after.target()));
        }
    }

    /** 一段逐刻录像，每刻每个机位一帧，另记目标的位置和倒地、踉跄。 */
    private final class Reel {
        private static final List<String> NAMES = List.of("side", "front");
        private static final List<Camera> VIEWS = List.of(SIDE, FRONT);
        private final ClientGameTestContext context;
        private final TestServerContext host;
        private final Path directory;
        private final List<String> rows = new ArrayList<>();
        private final Set<String> seen = new LinkedHashSet<>();
        private long maxDown;
        private long maxHit;
        private int maxHurt;

        Reel(ClientGameTestContext context, TestServerContext host, String name) throws IOException {
            this.context = context;
            this.host = host;
            directory = Files.createDirectories(FRAMES.resolve(name));
        }

        void advance(int ticks) {
            // 每刻先读服务端的目标状态，再在客户端各机位画一帧。
            for (int tick = 0; tick < ticks; tick++) {
                context.waitTick();
                String state = host.computeOnServer(this::state);
                int frame = rows.size();
                String playing = context.computeOnClient(client -> sample(client, frame));
                rows.add(frame + "\t" + state + "\t" + playing);
            }
        }

        private String state(MinecraftServer server) {
            // 世界刻、目标坐标、倒地和踉跄剩余毫秒；顺手记最大值（连同受击闪红）给判定用。
            var service = TechniqueFabric.service();
            long down = service.staggerRemainingMillis(target.getUUID(), StaggerKind.DOWN);
            long hit = service.staggerRemainingMillis(target.getUUID(), StaggerKind.HIT);
            maxDown = Math.max(maxDown, down);
            maxHit = Math.max(maxHit, hit);
            maxHurt = Math.max(maxHurt, target.hurtTime);
            return String.format(Locale.ROOT, "%d\t%.3f\t%d\t%d", server.overworld().getGameTime(), target.getX(),
                    down, hit);
        }

        private String sample(Minecraft client, int frame) {
            // 两个机位各画一帧，再记玩家位置和 PA 正在播的剪辑。
            for (int view = 0; view < VIEWS.size(); view++) {
                camera = VIEWS.get(view);
                ClientFrames.capture(client, directory.resolve(String.format(Locale.ROOT, "%s-%04d.png",
                        NAMES.get(view), frame)), WIDTH, HEIGHT);
            }
            camera = null;
            var clips = new ArrayList<String>();
            clips.add(String.format(Locale.ROOT, "x=%.3f", client.player.getX()));
            var playback = PlayerAnimationClient.PLAYBACK.player(client.player.getUUID());
            if (playback != null) {
                for (var clip : playback.active(PlayerPlayback.now(1))) {
                    seen.add(clip.entry().id());
                    clips.add(String.format(Locale.ROOT, "%s@%.3f", clip.entry().id(), clip.time()));
                }
            }
            return String.join(" ", clips);
        }

        void finish() throws IOException {
            // 逐帧表写在帧旁边，拼片时按它烧字。
            Files.writeString(directory.resolve("frames.tsv"), "frame\tworld_tick\ttarget_x\tdown_ms\thit_ms\t"
                    + "player_x clip@seconds\n" + String.join("\n", rows) + "\n");
        }
    }
}
