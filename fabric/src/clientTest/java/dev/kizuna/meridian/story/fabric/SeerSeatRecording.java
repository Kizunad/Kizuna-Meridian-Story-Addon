package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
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
 * 盲眼算命人坐哪边的真客户端录像：平地上请他来，他还在路上玩家就走到火堆对面去了，看他绕过来、生火、坐下摆卦，
 * 再走近听他说认出针脚那句。near 站在他身后，beside 站在他斜旁；across 隔着火看，是他不换边时玩家会看到的样子，留作对比。
 * 每刻一帧存到 ../seer-seat-frames/，frames.tsv 记世界刻和段名。
 */
public final class SeerSeatRecording implements FabricClientGameTest {
    static final String SCENE = "seer-seat";
    private static final Path FRAMES = Path.of("../seer-seat-frames");
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int SETTLE = 40;
    /** 他走到离火堆这么近开拍；走来、生火最多等这么久。 */
    private static final double FILM_FROM = 7;
    private static final int ARRIVE_LIMIT = FateSeer.WALK_LIMIT + 10 * 20;
    /** 坐下铺布接着拍这么多刻。 */
    private static final int SEATED = 80;
    /** 换了站位等这么多刻，客户端的镜头才转到位。 */
    private static final int TURN = 3;
    /** 一句话拍这么多刻；气泡按真实时间显示四秒，连拍时游戏走得慢，前这么多刻里每刻补发同一句。 */
    private static final int LINE = 100;
    private static final int HOLD = 64;
    /** 镜头收窄些：坐着的人占画面高度四成上下，手上的动作看得清，头顶的气泡也还在画面里。 */
    private static final int CAMERA_FOV = 62;
    private static final double WALKED_ON = 4.5;
    private static final double TALK = 3.2;
    /** 隔着火看时离火心这么远，离他和 {@link #TALK} 差不多。 */
    private static final double ACROSS = 2.1;
    private static final double BESIDE = 60;
    private static final double HALF_TURN = 180;
    private static final double FIRE_AIM = 0.8;
    private static final double TALK_AIM = 1.4;
    private static final float EAST = -90;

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
            // 玩家接着往前走，过了火堆；他从玩家原来的身后走来，正好在对面。
            host.runOnServer(server -> {
                var onward = fire.subtract(guest.position()).multiply(1, 0, 1).normalize();
                stand(server, fire.add(onward.scale(WALKED_ON)), fire.add(0, FIRE_AIM, 0));
            });
            context.waitTicks(SETTLE);
            world.getConnection().waitForChunksRender();
            arrive(context, host, fire);
            say(context, host, "near", 0);
            say(context, host, "beside", BESIDE);
            say(context, host, "across", HALF_TURN);
            Files.writeString(FRAMES.resolve("frames.tsv"), "frame\tworld_tick\tpart\n" + String.join("\n", rows) + "\n");
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private void arrive(ClientGameTestContext context, TestServerContext host, Vec3 fire) {
        int seated = 0;
        for (int tick = 0; seated < SEATED; tick++) {
            isTrue(tick < ARRIVE_LIMIT, "算命人 %d 刻内没坐定", ARRIVE_LIMIT);
            if (step(host)) {
                seated++;
            }
            boolean close = host.computeOnServer(server -> guest.position().distanceTo(fire) < FILM_FROM);
            if (close) {
                capture(context, host, "arrive");
            } else {
                context.waitTick();
            }
        }
        isTrue(host.computeOnServer(server -> MobIdlePoses.seated(guest)), "算命人没摆出坐姿");
    }

    /** 站到离他三格出头的地方听一句：degrees 是从「火 → 他」那条线偏开多少，180 就是隔着火。 */
    private void say(ClientGameTestContext context, TestServerContext host, String part, double degrees) {
        host.runOnServer(server -> {
            var fire = Vec3.atBottomCenterOf(FateSeer.hearth(guest).orElseThrow());
            var out = guest.position().subtract(fire).multiply(1, 0, 1).normalize();
            double turn = Math.toRadians(degrees);
            var way = new Vec3(out.x * Math.cos(turn) - out.z * Math.sin(turn), 0,
                    out.x * Math.sin(turn) + out.z * Math.cos(turn));
            // 隔着火的时候从火心量，不然会站进火里。
            var feet = degrees == HALF_TURN ? fire.add(way.scale(ACROSS)) : guest.position().add(way.scale(TALK));
            stand(server, feet, guest.position().add(0, TALK_AIM, 0));
        });
        context.waitTicks(TURN);
        for (int tick = 0; tick < LINE; tick++) {
            if (tick < HOLD) {
                host.runOnServer(server -> HumanoidSpeech.SPOKE.invoker().spoke(guest, player(server),
                        Component.translatable("story.meridian_story.fate_quest.stitch")));
            }
            step(host);
            capture(context, host, part);
        }
    }

    private boolean step(TestServerContext host) {
        return host.computeOnServer(server -> seer.settle(player(server), guest));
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
