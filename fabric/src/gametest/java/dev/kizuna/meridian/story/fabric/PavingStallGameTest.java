package dev.kizuna.meridian.story.fabric;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 铺设步不许卡住服务器线程（用户 12-04 Orch：百味馆一刻 25 秒，原版专用服务器 60 秒看门狗会判死）。
 * 实测的卡点：落带数据的方块（箱子）后调 BlockEntity.setChanged → Level.updateNeighbourForOutputSignal。
 * 原版对紧挨的一格先查区块是否载入，但紧挨的是实心方块时，会再读它后面那一格，这一格不查，
 * 落在没载入的区块里就当场生成。所以夹具是：箱子离区块东边两格，中间一块石头，东邻区块没载入。
 */
public final class PavingStallGameTest {
    /** 离出生点和别的夹具都很远的区块；每条用例各用一行，互不载入对方的邻区块。 */
    private static final int CHUNK_X = 9000;
    private static final int EMBEDDED_CHUNK_Z = 9000;
    private static final int LEITAI_CHUNK_Z = 9100;

    /** 夹具自己放方块用的标志：同铺设一样，不发邻格形状更新、不发红石更新。 */
    private static final int QUIET = net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE;

    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    /** 盯着的邻区块 → 它载入时的调用栈。失败时把栈打进日志和报错里，一眼看出是谁读了邻区块。 */
    private static final Map<Long, Throwable> WATCHED = new ConcurrentHashMap<>();
    private static final Throwable PENDING = new Throwable("还没载入");
    private static boolean listening;

    private static synchronized void listen() {
        if (!listening) {
            listening = true;
            ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
                long key = chunk.getPos().pack();
                if (WATCHED.containsKey(key)) {
                    WATCHED.put(key, new Throwable("邻区块载入于此（generated=" + generated + "）"));
                }
            });
        }
    }

    private static String trace(int chunkZ) {
        var where = WATCHED.get(ChunkPos.pack(CHUNK_X + 1, chunkZ));
        if (where == null || where == PENDING) {
            return "（没抓到 CHUNK_LOAD）";
        }
        LOGGER.error("PavingStall 邻区块载入栈", where);
        return Arrays.stream(where.getStackTrace())
                .filter(frame -> frame.getClassName().startsWith("net.minecraft") || frame.getClassName().startsWith("dev.kizuna"))
                .limit(14)
                .map(frame -> frame.getClassName().substring(frame.getClassName().lastIndexOf('.') + 1) + "." + frame.getMethodName()
                        + ":" + frame.getLineNumber())
                .collect(Collectors.joining(" <- "));
    }

    private static ServerLevel level(GameTestHelper test) {
        return test.getLevel().getServer().overworld();
    }

    /** 箱子的位置：本区块东边倒数第二列；最东一列垫一块石头（红石导体），石头东面就是没载入的邻区块。 */
    private static BlockPos edge(GameTestHelper test, ServerLevel level, int chunkZ) {
        listen();
        WATCHED.put(ChunkPos.pack(CHUNK_X + 1, chunkZ), PENDING);
        level.getChunk(CHUNK_X, chunkZ);
        // 前提：东邻没载入。不成立就报错而不是悄悄通过。
        test.assertTrue(level.getChunkSource().getChunkNow(CHUNK_X + 1, chunkZ) == null,
                "测试前提不成立：隔壁区块已经载入");
        var spot = new BlockPos(CHUNK_X * 16 + 14, 120, chunkZ * 16 + 8);
        // 只带「形状已知」：不发邻格形状更新。不带的话，石头会去问东邻那一格的形状，当场把东邻区块载进来（12-05 抓栈实测）。
        level.setBlock(spot.east(), Blocks.STONE.defaultBlockState(), QUIET);
        test.assertTrue(level.getChunkSource().getChunkNow(CHUNK_X + 1, chunkZ) == null,
                "测试夹具自己载入了隔壁区块（垫石头那一步）：" + trace(chunkZ));
        return spot;
    }

    private static void assertNeighbourUntouched(GameTestHelper test, ServerLevel level, int chunkZ, String what) {
        test.assertTrue(level.getChunkSource().getChunkNow(CHUNK_X + 1, chunkZ) == null,
                what + "：落箱子把隔壁区块也载入了（卡主线程的老毛病）：" + trace(chunkZ));
    }

    /** 先撤石头再撤箱子：反过来的话，撤箱子本身也会隔着石头去读邻区块。 */
    private static void clear(ServerLevel level, BlockPos spot) {
        level.setBlock(spot.east(), Blocks.AIR.defaultBlockState(), QUIET);
        level.setBlock(spot, Blocks.AIR.defaultBlockState(), QUIET);
    }

    @GameTest
    public void embeddedTemplateChestAtChunkEdgeDoesNotLoadNeighbour(GameTestHelper test) {
        var level = level(test);
        var spot = edge(test, level, EMBEDDED_CHUNK_Z);
        var chest = new StructureBlockInfo(BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), new CompoundTag());
        test.assertTrue(EmbeddedTemplate.place(level, spot, chest), "箱子没落下");
        test.assertTrue(level.getBlockState(spot).is(Blocks.CHEST), "箱子不在原处");
        assertNeighbourUntouched(test, level, EMBEDDED_CHUNK_Z, "EmbeddedTemplate.place");
        clear(level, spot);
        test.succeed();
    }

    @GameTest
    public void leitaiCellChestAtChunkEdgeDoesNotLoadNeighbour(GameTestHelper test) {
        var level = level(test);
        var spot = edge(test, level, LEITAI_CHUNK_Z);
        var plot = new LeitaiPlot(spot, Rotation.NONE);
        plot.placeCell(level, new StructureBlockInfo(BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), new CompoundTag()));
        test.assertTrue(level.getBlockState(plot.world(BlockPos.ZERO)).is(Blocks.CHEST), "箱子不在原处");
        assertNeighbourUntouched(test, level, LEITAI_CHUNK_Z, "LeitaiPlot.placeCell");
        clear(level, plot.world(BlockPos.ZERO));
        test.succeed();
    }
}
