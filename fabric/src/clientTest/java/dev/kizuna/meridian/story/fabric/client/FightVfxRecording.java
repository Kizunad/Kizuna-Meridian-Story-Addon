package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.story.fabric.YunxiForms;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.client.TechniqueImpactFeel;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.monster.illager.Vindicator;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 格斗特效只给本机玩家出的招。同一侧视机位录两段：玩家用云溪斜劈劈一头牛；玩家走到一旁，
 * 一名卫道士播同一段斜劈剪辑、用原版近战劈另一头牛。
 *
 * <p>逐刻存图，同时记本机这一帧交出去的风痕条数、血花粒子数、镜头摆幅、视角缩放和闪白。
 * 玩家那段风痕、血花、震屏都该有；NPC 那段全是零，只剩动作和原版受击反馈。
 * 主线上跑同一场景是负对照：NPC 那段不为零，断言失败。</p>
 */
public final class FightVfxRecording implements FabricClientGameTest {
    /** 一段的合计：风痕条数和血花粒子数累加，镜头三样取最大幅度。 */
    record Totals(String take, int ribbons, int blood, double shake, double fov, double flash) {
        boolean any() {
            return ribbons > 0 || blood > 0 || shake > 0 || fov > 0 || flash > 0;
        }
    }

    public static final String SCENE = "fight-vfx";
    /** 测试 mixin 计数：交给 PA 去画的风痕条数、本机加的血花粒子数。每帧读完清零。 */
    public static final AtomicInteger RIBBONS = new AtomicInteger();
    public static final AtomicInteger BLOOD = new AtomicInteger();
    private static final Path ROOT = Path.of("../fight-vfx-frames");
    private static final String CLIP = "yunxi_cloud_cleaver";
    private static final String MOB_ANIMATIONS = "dev.kizuna.playeranimation.mobs.MobAnimationServer";
    private static final int WIDTH = 1200;
    private static final int HEIGHT = 800;
    private static final int GROUND_Y = 65;
    private static final int EAST = -90;
    private static final int WEST = 90;
    private static final double LANE_Z = 0.5;
    private static final double ATTACKER_X = 0.5;
    private static final double REACH = 1.8;
    /** 旁观的玩家站在画面外，离落刀处约六格：改动前旁观也会被震、被闪。 */
    private static final double BYSTANDER_X = -3.5;
    private static final int LEAD = 8;
    private static final int TAKE_TICKS = 40;
    /** 剪辑在 0.3–0.45 秒挥过去，第 8 刻落刀。 */
    private static final int NPC_CONTACT = 8;
    private static final int COOLDOWN = 60;
    private static final int CAMERA_FOV = 44;
    private static final YunxiRecording.Camera SIDE = new YunxiRecording.Camera(1.4, GROUND_Y + 1.18, 4.8, 180, 3);
    private static volatile YunxiRecording.Camera camera;
    private Vindicator npc;
    private Cow cow;

    public static YunxiRecording.Camera camera() {
        return camera;
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            prepare(context, world);
            Totals player = take(context, world, "player", false /* byNpc */);
            Totals byNpc = take(context, world, "npc", true /* byNpc */);
            Files.writeString(ROOT.resolve("summary.txt"), player + "\n" + byNpc + "\n");
            isTrue(player.ribbons() > 0 && player.blood() > 0 && player.shake() > 0, "玩家出招该有格斗特效 " + player);
            isTrue(!byNpc.any(), "NPC 出招不该有格斗特效 " + byNpc);
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            camera = null;
        }
    }

    private static void prepare(ClientGameTestContext context, TestSingleplayerContext world) {
        world.getConnection().waitForChunksRender();
        var host = world.getServer();
        host.runCommand("fill -16 64 -16 16 80 16 air");
        host.runCommand("fill -16 64 -16 16 64 16 grass_block");
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        host.runCommand("gamerule advance_time false");
        host.runOnServer(server -> {
            var player = player(server);
            player.setGameMode(GameType.SURVIVAL);
            player.getInventory().clearContent();
            YunxiPracticeBody.practitioner(player);
            TechniqueFabric.service().learn(player.getUUID(), YunxiForms.CLEAVE);
        });
        context.runOnClient(client -> {
            camera = SIDE;
            client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            client.options.fov().set(CAMERA_FOV);
        });
    }

    private Totals take(ClientGameTestContext context, TestSingleplayerContext world, String name, boolean byNpc)
            throws IOException {
        var host = world.getServer();
        host.runCommand("kill @e[type=!minecraft:player]");
        host.runCommand("tp @a " + (byNpc ? BYSTANDER_X : ATTACKER_X) + " " + GROUND_Y + " " + LANE_Z + " " + EAST + " 0");
        host.runOnServer(server -> {
            var player = player(server);
            player.setItemInHand(InteractionHand.MAIN_HAND, byNpc ? ItemStack.EMPTY : new ItemStack(Items.IRON_SWORD));
            cow = spawn(new Cow(EntityTypes.COW, server.overworld()), ATTACKER_X + REACH, WEST);
            npc = byNpc ? armed(spawn(EntityTypes.VINDICATOR.create(server.overworld(), EntitySpawnReason.COMMAND),
                    ATTACKER_X, EAST)) : null;
            YunxiPracticeBody.fill(player);
        });
        context.getInput().lookAt(EAST, 0);
        context.waitTicks(COOLDOWN);
        context.runOnClient(client -> {
            // 进世界时弹的出身选择（kz gradle 不写出身配置）会挡住画面，先关掉。
            client.gui.setScreen(null);
            client.gui.hud.getChat().clearMessages(false /* clearSentHistory */);
            RIBBONS.set(0);
            BLOOD.set(0);
        });
        Path directory = Files.createDirectories(ROOT.resolve(name));
        List<String> rows = new ArrayList<>();
        int ribbons = 0;
        int blood = 0;
        double shake = 0;
        double fov = 0;
        double flash = 0;
        for (int frame = 0; frame < TAKE_TICKS; frame++) {
            if (frame == LEAD) {
                host.runOnServer(server -> strike(server, byNpc));
            }
            if (byNpc && frame == LEAD + NPC_CONTACT) {
                host.runOnServer(server -> npc.doHurtTarget(server.overworld(), cow));
            }
            context.waitTick();
            var path = directory.resolve(String.format(Locale.ROOT, "frame-%04d.png", frame));
            double[] sample = context.computeOnClient(client -> sample(client, path));
            ribbons += (int) sample[0];
            blood += (int) sample[1];
            shake = Math.max(shake, sample[2]);
            fov = Math.max(fov, sample[3]);
            flash = Math.max(flash, sample[4]);
            rows.add(String.format(Locale.ROOT, "%d\t%d\t%d\t%.4f\t%.4f\t%.4f",
                    frame, (int) sample[0], (int) sample[1], sample[2], sample[3], sample[4]));
        }
        Files.writeString(directory.resolve("frames.tsv"),
                "frame\tribbons\tblood\tshake_deg\tfov_delta\tflash\n" + String.join("\n", rows) + "\n");
        return new Totals(name, ribbons, blood, shake, fov, flash);
    }

    private static double[] sample(Minecraft client, Path path) {
        // 血花在收包的那一刻加，截帧前读；风痕在重画时交给 PA，截帧后读。
        isTrue(client.gui.screen() == null, "画面被界面挡住 %s", client.gui.screen());
        int blood = BLOOD.getAndSet(0);
        double shake = Math.hypot(TechniqueImpactFeel.yawOffset(1), TechniqueImpactFeel.pitchOffset(1));
        double fov = Math.abs(TechniqueImpactFeel.fovScale(1) - 1);
        double flash = TechniqueImpactFeel.flashAlpha(1);
        RIBBONS.set(0);
        ClientFrames.capture(client, path, WIDTH, HEIGHT);
        return new double[] {RIBBONS.getAndSet(0), blood, shake, fov, flash};
    }

    private void strike(MinecraftServer server, boolean byNpc) {
        if (!byNpc) {
            TechniqueFabric.service().tick();
            var outcome = YunxiForms.cast(player(server), YunxiForms.CLEAVE);
            isTrue(outcome.hasBinding(), "玩家起手失败 " + outcome);
            return;
        }
        // PA 的生物动画附属不在剧情的编译路径上，按名字调它的服务端入口。
        try {
            Class.forName(MOB_ANIMATIONS).getMethod("play", LivingEntity.class, String.class).invoke(null, npc, CLIP);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("卫道士播不了斜劈剪辑", error);
        }
    }

    private static <T extends LivingEntity> T spawn(T entity, double x, float yaw) {
        entity.snapTo(x, GROUND_Y, LANE_Z, yaw, 0);
        entity.setYBodyRot(yaw);
        entity.setYHeadRot(yaw);
        if (entity instanceof Mob mob) {
            mob.setNoAi(true /* noAi */);
        }
        isTrue(entity.level().addFreshEntity(entity), "录制用的生物没生成");
        return entity;
    }

    private static Vindicator armed(Vindicator vindicator) {
        vindicator.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        vindicator.setSilent(true /* silent */);
        return vindicator;
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }
}
