package dev.kizuna.meridian.story.fabric;

import static org.apache.commons.lang3.Validate.isTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;

/**
 * 江湖布局实拍：新世界里等布局定好，把坐标表和耗时写进 jianghu-sites.txt；
 * 再飞到第一座路亭（等它铺完）拍全景和告示牌，飞回起点村拍钟边的路标。
 */
public final class JianghuRecording implements FabricClientGameTest {
    static final String SCENE = "jianghu-sites";
    private static final long SEED = 20261130L;
    private static final int PLAN_TIMEOUT = 2400;
    private static final int BUILD_TIMEOUT = 2400;
    private static final int SETTLE = 60;
    private static final double READ = 2.6;
    /** tp 给的是脚下：眼睛高出 1.62 格，要和牌面平齐。 */
    private static final double EYE = 0.45 - 1.62;

    private record Eye(double x, double y, double z, float yaw, float pitch) {
        String tp() {
            return "tp @a " + x + " " + y + " " + z + " " + yaw + " " + pitch;
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(settings -> settings.setSeed(Long.toString(SEED))).create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            host.runCommand("gamerule spawn_monsters false");
            host.runCommand("time set noon");
            host.runCommand("weather clear");
            int ticks = waitFor(context, host, server -> JianghuLayout.get(server.overworld()).planned(),
                    PLAN_TIMEOUT);
            isTrue(ticks < PLAN_TIMEOUT, "%d 刻内江湖布局没定下来", PLAN_TIMEOUT);
            var report = new StringBuilder("种子 " + SEED + "\n布局定下用刻 " + ticks + "\n");
            host.runCommand("gamemode spectator @a");
            context.runOnClient(client -> {
                client.gui.setScreen(null);
                if (!client.gui.hud.isHidden()) {
                    client.gui.hud.toggle();
                }
            });
            report.append(pavilion(context, world));
            report.append(start(context, world));
            report.append(site(context, world, "hui_zhan"));
            report.append(ferry(context, world));
            report.append(site(context, world, "mingting_hui"));
            String table = host.computeOnServer(server -> String.join("\n",
                    JianghuLayout.get(server.overworld()).table()));
            report.append(table).append('\n');
            Files.writeString(Path.of("jianghu-sites.txt"), report.toString());
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static int waitFor(ClientGameTestContext context, TestServerContext host,
                               java.util.function.Function<MinecraftServer, Boolean> done, int limit) {
        int ticks = 0;
        while (ticks < limit && !host.computeOnServer(done::apply)) {
            context.waitTick();
            ticks++;
        }
        return ticks;
    }

    /** 第一座路亭：先飞到它上空等区块载入、铺完，拍全景，再贴近拍告示牌。 */
    private static String pavilion(ClientGameTestContext context, TestSingleplayerContext world) {
        var host = world.getServer();
        int index = host.computeOnServer(server -> {
            var pieces = JianghuLayout.get(server.overworld()).pieces();
            for (int i = 0; i < pieces.size(); i++) {
                if (pieces.get(i).plan.kind().equals(JianghuPlan.Piece.PAVILION)) {
                    return i;
                }
            }
            return -1;
        });
        isTrue(index >= 0, "布局里没有路亭");
        var centre = host.computeOnServer(server -> JianghuPlan.centre(
                JianghuLayout.get(server.overworld()).pieces().get(index).box()));
        host.runCommand("tp @a " + (centre.getX() + 0.5) + " " + (centre.getY() + 14) + " " + (centre.getZ() + 22.5)
                + " 180 32");
        int ticks = waitFor(context, host, server -> JianghuLayout.get(server.overworld()).pieces().get(index).done(),
                BUILD_TIMEOUT);
        isTrue(ticks < BUILD_TIMEOUT, "%d 刻内路亭没铺完", BUILD_TIMEOUT);
        settle(context, world, centre);
        context.takeScreenshot("jianghu-pavilion");
        var sign = host.computeOnServer(server -> {
            var layout = JianghuLayout.get(server.overworld());
            var piece = layout.pieces().get(index);
            var local = JianghuPlan.variant(piece.plan.variant()).flatMap(JianghuPlan.Variant::sign).orElseThrow();
            return piece.plan.origin().offset(net.minecraft.world.level.levelgen.structure.templatesystem
                    .StructureTemplate.transform(local, net.minecraft.world.level.block.Mirror.NONE,
                            piece.plan.rotation(), BlockPos.ZERO));
        });
        var text = shootSign(context, world, sign, "jianghu-pavilion-sign");
        return "路亭 " + centre.toShortString() + " 铺完用刻 " + ticks + "\n路亭告示牌 " + sign.toShortString() + " " + text
                + "\n";
    }

    /** 一座据点：飞到它上空等区块载入、按每刻上限铺完，记下总耗时和最慢一刻，拍一张航拍。 */
    private static String site(ClientGameTestContext context, TestSingleplayerContext world, String key) {
        var host = world.getServer();
        int index = host.computeOnServer(server -> {
            var pieces = JianghuLayout.get(server.overworld()).pieces();
            for (int i = 0; i < pieces.size(); i++) {
                if (pieces.get(i).plan.variant().equals(key)) {
                    return i;
                }
            }
            return -1;
        });
        isTrue(index >= 0, "布局里没有 %s", key);
        var box = host.computeOnServer(server -> JianghuLayout.get(server.overworld()).pieces().get(index).box());
        var centre = JianghuPlan.centre(box);
        // 先停在占地正上方等它铺完：大据点（鸣汀会占地连缓坡约 140 格见方）从拍照的位置看，远角出了视距。
        host.runCommand("tp @a " + (centre.getX() + 0.5) + " " + (box.maxY() + 20) + " " + (centre.getZ() + 0.5));
        int ticks = waitFor(context, host, server -> JianghuLayout.get(server.overworld()).pieces().get(index).done(),
                BUILD_TIMEOUT * 2);
        isTrue(ticks < BUILD_TIMEOUT * 2, "%d 刻内 %s 没铺完", BUILD_TIMEOUT * 2, key);
        host.runCommand("tp @a " + (centre.getX() + 0.5) + " " + (box.maxY() + 30) + " " + (box.maxZ() + 40.5)
                + " 180 35");
        settle(context, world, centre);
        context.takeScreenshot("jianghu-site-" + key);
        String cost = host.computeOnServer(server -> {
            var piece = JianghuLayout.get(server.overworld()).pieces().get(index);
            return "铺设共用 " + piece.nanos / 1_000_000 + " ms，动工 " + piece.ticks + " 刻，最慢一刻 "
                    + String.format("%.1f", piece.slowest / 1e6) + " ms，后台读模板 " + piece.prepared / 1_000_000 + " ms";
        });
        return key + " " + centre.toShortString() + " 铺完用刻 " + ticks + "，" + cost + "\n";
    }

    /** 清江渡：飞到码头江面一侧上空，等第四段铺完，从水上朝岸拍码头；数码头前江面取样里几处真是水。 */
    private static String ferry(ClientGameTestContext context, TestSingleplayerContext world) {
        var host = world.getServer();
        var planned = host.computeOnServer(server -> JianghuLayout.get(server.overworld()).ferry().orElseThrow());
        var eye = view(planned);
        host.runCommand(eye.tp());
        int ticks = waitFor(context, host, server -> QingjiangFerry.get(server.overworld()).site().isPresent(),
                BUILD_TIMEOUT * 2);
        isTrue(ticks < BUILD_TIMEOUT * 2, "%d 刻内清江渡没铺完", BUILD_TIMEOUT * 2);
        var site = host.computeOnServer(server -> QingjiangFerry.get(server.overworld()).site().orElseThrow());
        host.runCommand(view(site).tp());
        settle(context, world, site.origin());
        context.takeScreenshot("jianghu-ferry");
        return host.computeOnServer(server -> {
            var ferry = QingjiangFerry.get(server.overworld());
            return "清江渡 原点 " + site.origin().toShortString() + "（预定 " + planned.origin().toShortString() + "）"
                    + " 码头前江面取样 " + QingjiangFerry.frontWater(server.overworld(), site) + "/"
                    + QingjiangFerry.frontSamples() + " 处是水；铺完用刻 " + ticks + "，铺设共用 " + ferry.nanos / 1_000_000
                    + " ms，最慢一刻 " + String.format("%.1f", ferry.slowest / 1e6) + " ms\n";
        });
    }

    /** 码头外江面上空、朝岸看：模板里 -z 是江面，+z 是岸。 */
    private static Eye view(QingjiangFerry.Site site) {
        var at = site.center(new BlockPos(22, 30, -26));
        var toward = net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.transform(
                new BlockPos(0, 0, 1), net.minecraft.world.level.block.Mirror.NONE, site.rotation(), BlockPos.ZERO);
        float yaw = (float) Math.toDegrees(Math.atan2(-toward.getX(), toward.getZ()));
        return new Eye(at.x, at.y, at.z, yaw, 25);
    }

    /** 起点村钟边的路标：飞回去等它立起来再拍。 */
    private static String start(ClientGameTestContext context, TestSingleplayerContext world) {
        var host = world.getServer();
        var anchor = host.computeOnServer(server -> JianghuLayout.get(server.overworld()).nodes().getFirst().anchor());
        host.runCommand("tp @a " + anchor.getX() + " " + (anchor.getY() + 20) + " " + anchor.getZ());
        int ticks = waitFor(context, host,
                server -> JianghuLayout.get(server.overworld()).posts().getFirst().at().isPresent(), BUILD_TIMEOUT);
        isTrue(ticks < BUILD_TIMEOUT, "%d 刻内起点村路标没立起来", BUILD_TIMEOUT);
        var post = host.computeOnServer(server -> JianghuLayout.get(server.overworld()).posts().getFirst().at()
                .orElseThrow());
        var text = shootSign(context, world, post, "jianghu-start-post");
        return "起点村 " + anchor.toShortString() + " 路标 " + post.toShortString() + " 立起用刻 " + ticks + " " + text + "\n";
    }

    /** 站到告示牌正面前方几格看着它拍一张，返回牌上正面的字。 */
    private static String shootSign(ClientGameTestContext context, TestSingleplayerContext world, BlockPos sign,
                                    String name) {
        var host = world.getServer();
        var eye = host.computeOnServer(server -> facing(server, sign));
        isTrue(eye.isPresent(), "%s 处没有告示牌", sign.toShortString());
        host.runCommand(eye.get().tp());
        settle(context, world, sign);
        context.takeScreenshot(name);
        return host.computeOnServer(server -> {
            if (!(server.overworld().getBlockEntity(sign) instanceof SignBlockEntity entity)) {
                return "";
            }
            var lines = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                lines.append('「').append(entity.getFrontText().getMessage(i, false).getString()).append('」');
            }
            return lines.toString();
        });
    }

    private static Optional<Eye> facing(MinecraftServer server, BlockPos sign) {
        var state = server.overworld().getBlockState(sign);
        double fx;
        double fz;
        if (state.hasProperty(WallSignBlock.FACING)) {
            var facing = state.getValue(WallSignBlock.FACING);
            fx = facing.getStepX();
            fz = facing.getStepZ();
        } else if (state.hasProperty(StandingSignBlock.ROTATION)) {
            double angle = Math.toRadians(state.getValue(StandingSignBlock.ROTATION) * 22.5);
            fx = -Math.sin(angle);
            fz = Math.cos(angle);
        } else {
            return Optional.empty();
        }
        float yaw = (float) Math.toDegrees(Math.atan2(fx, -fz));
        return Optional.of(new Eye(sign.getX() + 0.5 + fx * READ, sign.getY() + EYE, sign.getZ() + 0.5 + fz * READ,
                yaw, 4));
    }

    private static void settle(ClientGameTestContext context, TestSingleplayerContext world, BlockPos at) {
        context.waitFor(client -> client.level != null
                && client.level.getChunkSource().hasChunk(at.getX() >> 4, at.getZ() >> 4));
        context.waitTicks(SETTLE);
        world.getConnection().waitForChunksRender();
    }
}
