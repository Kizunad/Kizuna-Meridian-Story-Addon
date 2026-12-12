package dev.kizuna.meridian.story.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** 清树（{@link Groundwork.TreeSweep}）碰到区块卸载：申请载回、等着，不在主线程上同步载回，载回以后清干净。 */
public final class TreeSweepGameTest {
    private static final int TIMEOUT = 1200;
    /** 离测试场地这么远，不和别的用例共用区块。 */
    private static final int FAR = 30000;
    private static final int HEIGHT = 250;
    /** 原木横着伸出去几个区块：按住的区块会连带把旁边两圈也留在内存里，远的那头要在圈外。 */
    private static final int CHUNKS = 5;

    private enum Stage { LEAVING, AWAY, BACK }

    /** 一根横原木，占地在这头；清到一半那头的区块卸载了：这一刻停手、不载回它；之后等它自己载回来，清得一格不剩。 */
    @GameTest(maxTicks = TIMEOUT)
    public void unloadedCrownIsWaitedForNotLoadedOnTheSpot(GameTestHelper test) {
        ServerLevel level = test.getLevel();
        var start = test.absolutePos(BlockPos.ZERO).offset(-FAR, 0, -FAR);
        int west = start.getX() >> 4;
        int north = start.getZ() >> 4;
        var near = new BlockPos((west << 4) + 8, HEIGHT, (north << 4) + 8);
        int length = (CHUNKS - 1) * 16;
        int far = west + CHUNKS - 1;
        hold(level, west, north, CHUNKS, true);
        for (int dx = 0; dx <= length; dx++) {
            level.setBlock(near.east(dx), Blocks.OAK_LOG.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        var sweep = new Groundwork.TreeSweep(new BoundingBox(near), 0);
        // 一小件一小件推到砍下头一格为止：整根已经找全，剩下的还没清。
        while (logs(level, near, length) == length + 1) {
            test.assertTrue(sweep.advance(level), "区块都在，清树却停手了");
        }
        hold(level, west + 1, north, CHUNKS - 1, false);
        var stage = new Stage[] {Stage.LEAVING};
        test.onEachTick(() -> {
            if (stage[0] == Stage.LEAVING) {
                if (!Paving.loaded(level, far, north)) {
                    while (!sweep.done() && sweep.advance(level)) {
                        test.assertTrue(!Paving.loaded(level, far, north), "清树在主线程上把卸载了的区块同步载了回来");
                    }
                    test.assertTrue(!sweep.done(), "区块卸载着，清树却算做完了");
                    test.assertTrue(!Paving.loaded(level, far, north), "清树在主线程上把卸载了的区块同步载了回来");
                    stage[0] = Stage.AWAY;
                }
            } else if (stage[0] == Stage.AWAY) {
                while (!sweep.done() && sweep.advance(level)) {
                    // 能做多少做多少，区块没回来就下一刻再问。
                }
                if (sweep.done()) {
                    hold(level, west, north, CHUNKS, true);
                    stage[0] = Stage.BACK;
                }
            }
        });
        test.succeedWhen(() -> {
            test.assertTrue(stage[0] == Stage.BACK, "还没清完：" + stage[0]);
            for (int dx = 0; dx < CHUNKS; dx++) {
                test.assertTrue(Paving.loaded(level, west + dx, north), "区块还没载回来");
            }
            test.assertTrue(logs(level, near, length) == 0, "原木没清干净，还剩 " + logs(level, near, length) + " 格");
            hold(level, west, north, CHUNKS, false);
        });
    }

    /** 雪地上的树：冠顶盖着雪也认得出来；砍完冠上的雪、枝上挂的藤蔓一起没了，旁边那棵不在占地里的树原样留着。 */
    @GameTest
    public void snowyCrownGoesWithItsSnowAndVines(GameTestHelper test) {
        ServerLevel level = test.getLevel();
        // 搭在远处高空、整棵在一块区块里：测试场地四周有屏障罩着，从上往下找树先碰到罩顶就找不到（12-12 整仓 cc）。
        var corner = test.absolutePos(BlockPos.ZERO).offset(FAR, 0, FAR);
        int chunkX = corner.getX() >> 4;
        int chunkZ = corner.getZ() >> 4;
        hold(level, chunkX, chunkZ, 1, true);
        var root = new BlockPos((chunkX << 4) + 4, HEIGHT, (chunkZ << 4) + 4);
        int quiet = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        var leaves = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT, false);
        for (int dy = 0; dy < 4; dy++) {
            level.setBlock(root.above(dy), Blocks.SPRUCE_LOG.defaultBlockState(), quiet);
        }
        for (int dx = 1; dx <= 3; dx++) {
            level.setBlock(root.offset(dx, 3, 0), leaves.setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE, dx), quiet);
            level.setBlock(root.offset(dx, 4, 0), Blocks.SNOW.defaultBlockState(), quiet);
        }
        var vine = Blocks.VINE.defaultBlockState().setValue(net.minecraft.world.level.block.VineBlock.WEST, true);
        for (int dy = 3; dy >= 1; dy--) {
            level.setBlock(root.offset(4, dy, 0), vine, quiet);
        }
        var other = root.offset(0, 0, 4);
        level.setBlock(other, Blocks.SPRUCE_LOG.defaultBlockState(), quiet);
        level.setBlock(other.above(), leaves.setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE, 1), quiet);
        level.setBlock(other.above(2), Blocks.SNOW.defaultBlockState(), quiet);
        // 占地只碰到冠的最外一格，那一列最上面是雪。
        new Groundwork.TreeSweep(new BoundingBox(root.offset(3, 0, 0)), 0).finish(level);
        for (int dx = 0; dx <= 4; dx++) {
            for (int dy = 0; dy <= 4; dy++) {
                var state = level.getBlockState(root.offset(dx, dy, 0));
                test.assertTrue(state.isAir(), "砍完 " + dx + "," + dy + " 还剩 " + state + "（占地那列地表高 "
                        + level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, root.getX() + 3, root.getZ())
                        + "，树根在 " + root.getY() + "）");
            }
        }
        test.assertTrue(level.getBlockState(other).is(Blocks.SPRUCE_LOG) && level.getBlockState(other.above(2)).is(Blocks.SNOW),
                "占地外那棵树也动了");
        hold(level, chunkX, chunkZ, 1, false);
        test.succeed();
    }

    private static void hold(ServerLevel level, int west, int north, int chunks, boolean forced) {
        for (int dx = 0; dx < chunks; dx++) {
            level.setChunkForced(west + dx, north, forced);
            if (forced) {
                level.getChunk(west + dx, north);
            }
        }
    }

    private static int logs(ServerLevel level, BlockPos near, int length) {
        int count = 0;
        for (int dx = 0; dx <= length; dx++) {
            count += level.getBlockState(near.east(dx)).is(Blocks.OAK_LOG) ? 1 : 0;
        }
        return count;
    }
}
