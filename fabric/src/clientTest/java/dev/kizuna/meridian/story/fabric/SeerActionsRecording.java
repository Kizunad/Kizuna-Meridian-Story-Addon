package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import dev.kizuna.playeranimation.mobs.MobIdlePoses;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 盲眼算命人全套专属动作的真客户端录像（每刻一帧）：
 * <ol>
 *   <li>他走到火边，跪下生火；</li>
 *   <li>坐下铺布，摆一整轮卦；</li>
 *   <li>侧耳听，接着掐指念卦、推碗；</li>
 *   <li>摸骨相时缩手；</li>
 *   <li>拨火；</li>
 *   <li>收钱起身。</li>
 * </ol>
 * 镜头在他斜前方，坐着的人约占画面三成高。帧存到 ../seer-actions-frames/，frames.tsv 记帧号、世界刻和段名。
 */
public final class SeerActionsRecording implements FabricClientGameTest {
    static final String SCENE = "seer-actions";
    private static final Path FRAMES = Path.of("../seer-actions-frames");
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int SETTLE = 40;
    private static final int ARRIVE_LIMIT = FateSeer.WALK_LIMIT + 10 * 20;
    /** 坐定以后拍这么多刻：进入段 2 秒加一整轮 12 秒摆卦，再多一点看循环接回第一帧。 */
    private static final int DIVINE = 300;
    /** 侧耳 1.8 秒；掐指在 38 刻后（3 秒），推碗在 100 刻后（2.2 秒），推完再留一点。 */
    private static final int LISTEN = 170;
    private static final int COLLAR = 64;
    private static final int STOKE = 64;
    /** 起身 1.7 秒，站定再留一秒。 */
    private static final int RISE = 60;
    private static final int TURN = 3;
    /** 镜头离他这么远，偏开正前方这么多度（看得到侧面轮廓，也看得到手在身前做什么）。 */
    private static final double CAMERA = 3.0;
    private static final double OFF_FRONT = 50;
    private static final double KNEEL_AIM = 0.6;
    private static final double SEATED_AIM = 0.5;
    private static final int CAMERA_FOV = 62;
    private static final double WALKED_ON = 4.5;
    private static final float EAST = -90;
    private static final String STOKE_GESTURE = "seer_stoke";

    private final List<String> rows = new ArrayList<>();
    // 只在服务端线程上碰。
    private FateSeer seer;
    private Mob guest;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            host.runCommand("gamerule spawn_monsters false");
            host.runCommand("time set noon");
            host.runCommand("weather clear");
            host.runCommand("gamerule advance_time false");
            context.runOnClient(client -> {
                client.gui.setScreen(null);
                client.options.fov().set(CAMERA_FOV);
                if (!client.gui.hud.isHidden()) {
                    client.gui.hud.toggle();
                }
            });
            Files.createDirectories(FRAMES);
            var fire = host.computeOnServer(server -> {
                var player = player(server);
                player.setGameMode(GameType.CREATIVE);
                player.teleportTo(player.level(), player.getX(), player.getY(), player.getZ(), java.util.Set.of(), EAST, 0,
                        true /* resetCamera */);
                seer = new FateSeer();
                guest = seer.arrive(player, Component.translatable(FateScenes.PREFIX + "seer")).orElseThrow();
                StorySkins.dress(guest, "blind_seer");
                return Vec3.atBottomCenterOf(FateSeer.hearth(guest).orElseThrow());
            });
            host.runOnServer(server -> {
                var onward = fire.subtract(guest.position()).multiply(1, 0, 1).normalize();
                stand(server, fire.add(onward.scale(WALKED_ON)), fire.add(0, KNEEL_AIM, 0));
            });
            context.waitTicks(SETTLE);
            world.getConnection().waitForChunksRender();
            kindleAndSit(context, host, fire);
            film(context, host, "divine", DIVINE);
            host.runOnServer(server -> FateSeer.listen(guest));
            film(context, host, "listen", LISTEN);
            host.runOnServer(server -> FateSeer.feelCollar(guest));
            film(context, host, "collar", COLLAR);
            host.runOnServer(server -> StoryPoses.gesture(guest, STOKE_GESTURE));
            film(context, host, "stoke", STOKE);
            host.runOnServer(server -> FateSeer.rise(guest));
            film(context, host, "rise", RISE);
            Files.writeString(FRAMES.resolve("frames.tsv"), "frame\tworld_tick\tpart\n" + String.join("\n", rows) + "\n");
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** 他走来时不拍；停步跪下那一刻起镜头挪到他斜前方，一直拍到坐定。 */
    private void kindleAndSit(ClientGameTestContext context, TestServerContext host, Vec3 fire) {
        boolean kneeling = false;
        for (int tick = 0; ; tick++) {
            isTrue(tick < ARRIVE_LIMIT, "算命人 %d 刻内没坐定", ARRIVE_LIMIT);
            boolean seated = host.computeOnServer(server -> seer.settle(player(server), guest));
            if (!kneeling && host.computeOnServer(server -> guest.isNoAi())) {
                kneeling = true;
                aim(host, fire, KNEEL_AIM);
                context.waitTicks(TURN);
            }
            if (kneeling) {
                capture(context, host, "kindle");
            } else {
                context.waitTick();
            }
            if (seated) {
                break;
            }
        }
        // 坐下时他挪到离火 18 px 的座位上，镜头跟过去。
        aim(host, fire, SEATED_AIM);
        context.waitTicks(TURN);
        isTrue(host.computeOnServer(server -> guest.entityTags().stream()
                .anyMatch(tag -> tag.endsWith("idle." + FateSeer.DIVINE))), "算命人没打上摆卦的标签");
    }

    private void film(ClientGameTestContext context, TestServerContext host, String part, int ticks) {
        for (int tick = 0; tick < ticks; tick++) {
            capture(context, host, part);
        }
        if (part.equals("divine")) {
            isTrue(host.computeOnServer(server -> MobIdlePoses.seated(guest)), "算命人没摆出坐姿");
        }
    }

    /** 站到他斜前方：从他面朝的方向（朝火）往一侧偏 {@link #OFF_FRONT} 度。 */
    private void aim(TestServerContext host, Vec3 fire, double height) {
        host.runOnServer(server -> {
            var facing = fire.subtract(guest.position()).multiply(1, 0, 1).normalize();
            double turn = Math.toRadians(OFF_FRONT);
            var way = new Vec3(facing.x * Math.cos(turn) - facing.z * Math.sin(turn), 0,
                    facing.x * Math.sin(turn) + facing.z * Math.cos(turn));
            stand(server, guest.position().add(way.scale(CAMERA)), guest.position().add(0, height, 0));
        });
    }

    private void capture(ClientGameTestContext context, TestServerContext host, String part) {
        context.waitTick();
        var path = FRAMES.resolve(String.format(Locale.ROOT, "seer-%04d-%s.png", rows.size(), part));
        context.runOnClient(client -> ClientFrames.capture(client, path, WIDTH, HEIGHT));
        rows.add(rows.size() + "\t" + host.computeOnServer(server -> server.overworld().getGameTime()) + "\t" + part);
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    private static void stand(MinecraftServer server, Vec3 feet, Vec3 at) {
        var player = player(server);
        player.teleportTo(feet.x, feet.y, feet.z);
        player.lookAt(EntityAnchorArgument.Anchor.EYES, at);
    }
}
