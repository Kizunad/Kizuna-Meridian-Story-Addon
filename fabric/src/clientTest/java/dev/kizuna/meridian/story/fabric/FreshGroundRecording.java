package dev.kizuna.meridian.story.fabric;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 新地实拍：出生点四周 EXPLORED 格先全生成、隔一段就搭一座「玩家的房子」，模拟走遍、搭满的老档；
 * 玩家站在出生点面朝东开一案传功山洞，等山洞在新地上落成，从出生点一路飞过去拍成一串帧，再拍落成处和出生点的房子。
 */
public final class FreshGroundRecording implements FabricClientGameTest {
    static final String SCENE = "fresh-ground";
    private static final long SEED = 20261203L;
    private static final int EXPLORED = 176;
    private static final int HOUSE_EVERY = 40;
    private static final int HOUSE = 5;
    private static final int WALL = 4;
    private static final int BUILD_TIMEOUT = 6000;
    private static final int SETTLE = 40;
    private static final int FRAMES = 24;
    private static final int FLY = 48;
    private static final int FRAME_SETTLE = 6;
    private static final float EAST = -90;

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
            var spawn = host.computeOnServer(server -> server.overworld().getRespawnData().globalPos().pos());
            var houses = host.computeOnServer(server -> explore(server.overworld(), spawn));
            host.runCommand("tp @a " + spawn.getX() + " " + (spawn.getY() + 1) + " " + spawn.getZ() + " " + EAST + " 0");
            context.waitTicks(SETTLE);
            boolean started = host.computeOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                MountainRetreats.get(server.overworld()).search(player);
                return FreshGround.working(server.overworld(), MountainRetreats.CLAIM);
            });
            isTrue(started, "出生点开案没起选址");
            int ticks = waitFor(context, host, server -> MountainRetreats.get(server.overworld()).nearby(spawn)
                    .isPresent(), BUILD_TIMEOUT);
            isTrue(ticks < BUILD_TIMEOUT, "%d 刻内山洞没落成", BUILD_TIMEOUT);
            var mouth = host.computeOnServer(server -> MountainRetreats.get(server.overworld()).nearby(spawn)
                    .orElseThrow().mouth());
            var report = host.computeOnServer(server -> report(server.overworld(), spawn, mouth, houses, ticks));
            Files.writeString(Path.of("fresh-ground.txt"), report);
            shoot(context, world, spawn, mouth);
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** 出生点四周全生成，每隔 HOUSE_EVERY 格在地表搭一座木板房（带门洞），返回房子的木板格。 */
    private static List<BlockPos> explore(ServerLevel level, BlockPos spawn) {
        var center = ChunkPos.containing(spawn);
        int radius = EXPLORED >> 4;
        for (int x = center.x() - radius; x <= center.x() + radius; x++) {
            for (int z = center.z() - radius; z <= center.z() + radius; z++) {
                level.getChunk(x, z);
            }
        }
        var cells = new ArrayList<BlockPos>();
        for (int dx = -EXPLORED + HOUSE_EVERY / 2; dx < EXPLORED; dx += HOUSE_EVERY) {
            for (int dz = -EXPLORED + HOUSE_EVERY / 2; dz < EXPLORED; dz += HOUSE_EVERY) {
                int x = spawn.getX() + dx;
                int z = spawn.getZ() + dz;
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                var corner = new BlockPos(x, y, z);
                for (var pos : BlockPos.betweenClosed(corner, corner.offset(HOUSE - 1, WALL, HOUSE - 1))) {
                    boolean shell = pos.getX() == x || pos.getX() == x + HOUSE - 1 || pos.getZ() == z
                            || pos.getZ() == z + HOUSE - 1 || pos.getY() == y + WALL;
                    boolean door = pos.getX() == x + HOUSE / 2 && pos.getZ() == z && pos.getY() < y + 2;
                    level.setBlockAndUpdate(pos, shell && !door ? Blocks.OAK_PLANKS.defaultBlockState()
                            : Blocks.AIR.defaultBlockState());
                    if (shell && !door) {
                        cells.add(pos.immutable());
                    }
                }
            }
        }
        return cells;
    }

    private static String report(ServerLevel level, BlockPos spawn, BlockPos mouth, List<BlockPos> houses, int ticks) {
        var fresh = FreshGround.get(level);
        var site = MountainRetreats.get(level).nearby(spawn).orElseThrow();
        var box = PropSites.footprint(level, MountainRetreats.TEMPLATE, site.mouth().subtract(MountainRetreats.MOUTH));
        var chunks = FreshGround.chunks(box, 0);
        long story = chunks.stream().filter(fresh::storyGenerated).count();
        long intact = houses.stream().filter(pos -> level.getBlockState(pos).is(Blocks.OAK_PLANKS)).count();
        int nearest = Integer.MAX_VALUE;
        var center = ChunkPos.containing(spawn);
        int radius = EXPLORED >> 4;
        for (var chunk : chunks) {
            nearest = Math.min(nearest, Math.max(Math.abs(chunk.x() - center.x()), Math.abs(chunk.z() - center.z()))
                    - radius);
        }
        return "种子 " + SEED + "\n出生点 " + spawn.toShortString() + "\n已生成并搭房：出生点四周 ±" + EXPLORED + " 格（"
                + (2 * radius + 1) + "×" + (2 * radius + 1) + " 区块），房子木板 " + houses.size() + " 格"
                + "\n山洞洞口 " + mouth.toShortString() + "，距出生点 " + (int) Math.sqrt(mouth.distSqr(spawn)) + " 格"
                + "\n山洞占地 " + box + "，压 " + chunks.size() + " 块区块，其中剧情量地时新生成 " + story + " 块"
                + "\n占地离已生成区最近隔 " + nearest + " 块区块"
                + "\n房子木板完好 " + intact + "/" + houses.size()
                + "\n开案到落成 " + ticks + " 刻\n";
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

    /** 从出生点上空一路飞到山洞上空，逐帧截图（拼 GIF 用）；再拍山洞近景和出生点的房子。 */
    private static void shoot(ClientGameTestContext context, TestSingleplayerContext world, BlockPos spawn,
                              BlockPos mouth) {
        var host = world.getServer();
        host.runCommand("gamemode spectator @a");
        context.runOnClient(client -> {
            client.gui.setScreen(null);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
        double dx = mouth.getX() - spawn.getX();
        double dz = mouth.getZ() - spawn.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        int high = Math.max(spawn.getY(), mouth.getY()) + FLY;
        for (int frame = 0; frame <= FRAMES; frame++) {
            double t = (double) frame / FRAMES;
            double x = spawn.getX() + dx * t - dx / FRAMES * 2;
            double z = spawn.getZ() + dz * t - dz / FRAMES * 2;
            host.runCommand("tp @a " + x + " " + high + " " + z + " " + yaw + " 35");
            context.waitTicks(frame == 0 ? SETTLE : FRAME_SETTLE);
            world.getConnection().waitForChunksRender();
            context.takeScreenshot(String.format("fresh-ground-fly-%02d", frame));
        }
        host.runCommand("tp @a " + (mouth.getX() + 0.5) + " " + (mouth.getY() + 14) + " " + (mouth.getZ() - 22.5)
                + " 0 30");
        context.waitTicks(SETTLE);
        world.getConnection().waitForChunksRender();
        context.takeScreenshot("fresh-ground-cave");
        host.runCommand("tp @a " + (spawn.getX() + 0.5) + " " + (spawn.getY() + 24) + " " + (spawn.getZ() - 30.5)
                + " 0 35");
        context.waitTicks(SETTLE);
        world.getConnection().waitForChunksRender();
        context.takeScreenshot("fresh-ground-spawn-houses");
    }
}
