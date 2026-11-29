package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.SavedDataStorage;

public final class GraveSiteTest {
    private static final int TIMEOUT = 1200;
    private static final int SETTLE = 40;
    private static final int REMOTE = 2000;
    private static final int DISTANT = 100;
    private static final int NEAR = 8;
    private static final int FAR = 24;
    private static final int SKY = 24;
    private static final int UNEVEN = 2;

    @GameTest(maxTicks = TIMEOUT)
    public void hillyForestGetsGradedGraveAndGuide(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var center = test.absolutePos(BlockPos.ZERO).south(REMOTE);
        var hills = GraveHills.raise(level, center);
        var cells = template(level);
        var ring = new GraveSite.Ring(center, NEAR, FAR);
        var site = new GraveSite();
        var stone = new BlockPos[1];
        test.startSequence().thenWaitUntil(() -> {
            site.advance(level, ring);
            site.anchor().ifPresent(pos -> stone[0] = pos);
            test.assertTrue(stone[0] != null, "丘陵林地没有建成祖冢");
        }).thenExecute(() -> {
            var origin = stone[0].subtract(GraveSite.STONE);
            test.assertTrue(hills.contains(origin)
                    && hills.contains(origin.offset(GraveSite.WIDTH - 1, 0, GraveSite.DEPTH - 1)),
                    "冢址落到了夹具外的平地 " + origin.toShortString());
            test.assertTrue(relief(hills, origin) >= UNEVEN, "选中的地本来就平，没测到整地");
            verifyGraded(test, level, cells, origin);
            var directions = Component.translatable("story.meridian_story.tomb.directions",
                    stone[0].getX(), stone[0].getY(), stone[0].getZ());
            test.assertTrue(GraveItems.directions(site).equals(directions), "路引没有报出冢址");
        }).thenSucceed();
    }

    private static int relief(GraveHills hills, BlockPos origin) {
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        for (int x = 0; x < GraveSite.WIDTH; x++) {
            for (int z = 0; z < GraveSite.DEPTH; z++) {
                int height = hills.height(origin.getX() + x, origin.getZ() + z);
                low = Math.min(low, height);
                high = Math.max(high, height);
            }
        }
        return high - low;
    }

    private static void verifyGraded(GameTestHelper test, ServerLevel level, Map<BlockPos, BlockState> cells,
                                     BlockPos origin) {
        // 模板格都落成（墙、楼梯按邻格重算形状，只比方块种类）；占地内冢底以上其余格子全是空气；冢底下一格是实地。
        for (int x = 0; x < GraveSite.WIDTH; x++) {
            for (int z = 0; z < GraveSite.DEPTH; z++) {
                var below = origin.offset(x, -1, z);
                test.assertTrue(!GraveSite.cover(level.getBlockState(below)),
                        "冢底下没有填实 " + below.toShortString());
                for (int y = 0; y <= GraveSite.HEIGHT + SKY; y++) {
                    var local = new BlockPos(x, y, z);
                    var expected = cells.getOrDefault(local, Blocks.AIR.defaultBlockState());
                    var actual = level.getBlockState(origin.offset(local));
                    test.assertTrue(actual.is(expected.getBlock()), "整地或落模板不对 " + origin.offset(local).toShortString()
                            + " 应为 " + expected + "，实为 " + actual);
                }
            }
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void reservedSiteClearsRegrowthButWaitsForBlockEntities(GameTestHelper test) throws Exception {
        var level = test.getLevel().getServer().overworld();
        var remote = test.absolutePos(BlockPos.ZERO).east(REMOTE);
        level.getChunkAt(remote);
        var ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, remote).below();
        var site = new GraveSite();
        var blocked = ground.above();
        level.setBlockAndUpdate(blocked, Blocks.CHEST.defaultBlockState());
        unfit(test, site.reserve(level, ground), "方块实体", "在旧箱子上预留祖冢");
        level.setBlockAndUpdate(blocked, Blocks.LAVA.defaultBlockState());
        unfit(test, site.reserve(level, ground), "岩浆", "在岩浆上预留祖冢");
        level.setBlockAndUpdate(blocked, Blocks.AIR.defaultBlockState());
        var shore = ground.offset(GraveSite.WIDTH, 1, 0);
        level.setBlockAndUpdate(shore, Blocks.WATER.defaultBlockState());
        unfit(test, site.reserve(level, ground), "紧邻占地", "贴着水预留祖冢");
        level.setBlockAndUpdate(shore, Blocks.AIR.defaultBlockState());
        var reserved = site.reserve(level, ground);
        test.assertTrue(reserved instanceof GraveSite.Plot, "空地未能预留：" + reserved);
        unfit(test, site.reserve(level, ground.east(DISTANT)), "冢址已定", "同时预留第二座");
        site.advance(level);
        // 预留之后冒出来的草木和雪，续建时都要清掉；箱子是方块实体，施工停下等它移走。
        var regrowth = Map.of(
                ground.offset(1, 1, 1), Blocks.SHORT_DRY_GRASS,
                ground.offset(20, 1, 20), Blocks.TALL_DRY_GRASS,
                ground.offset(5, 1, 18), Blocks.BUSH,
                ground.offset(2, 1, 20), Blocks.SNOW,
                ground.offset(GraveSite.STONE).above(2), Blocks.ACACIA_LEAVES,
                ground.offset(GraveSite.GUEST), Blocks.ACACIA_LOG);
        regrowth.forEach((pos, block) -> level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS));
        var stone = ground.offset(GraveSite.STONE);
        level.setBlockAndUpdate(stone, Blocks.CHEST.defaultBlockState());
        var folder = Files.createTempDirectory("story-grave");
        try (var storage = new SavedDataStorage(folder, level.getServer().getFixerUpper(), level.registryAccess())) {
            storage.set(GraveSite.TYPE, site);
            storage.saveAndJoin();
        }
        var restored = load(level, folder);
        var cells = template(level);
        test.startSequence().thenExecuteFor(SETTLE, () -> {
            restored.advance(level);
            test.assertTrue(restored.anchor().isEmpty(), "施工冲突时提前登记了完成");
            test.assertTrue(level.getBlockState(stone).is(Blocks.CHEST), "续建动了方块实体");
        }).thenExecute(() -> level.setBlockAndUpdate(stone, Blocks.AIR.defaultBlockState())).thenWaitUntil(() -> {
            restored.advance(level);
            test.assertTrue(restored.anchor().isPresent(), "续建卡在植被上");
        }).thenExecute(() -> {
            test.assertTrue(restored.anchor().equals(Optional.of(stone)), "重读后换了冢址");
            regrowth.forEach((pos, block) -> {
                var expected = cells.getOrDefault(pos.subtract(ground), Blocks.AIR.defaultBlockState());
                test.assertTrue(level.getBlockState(pos).is(expected.getBlock()), "续建没有清掉 " + block + " "
                        + pos.toShortString());
            });
            level.setBlockAndUpdate(stone, Blocks.BARREL.defaultBlockState());
            restored.advance(level);
            test.assertTrue(level.getBlockState(stone).is(Blocks.BARREL), "竣工后又改动了冢内方块");
        }).thenSucceed();
    }

    private static void unfit(GameTestHelper test, GraveSite.Survey survey, String reason, String message) {
        test.assertTrue(survey instanceof GraveSite.Unfit unfit && unfit.reason().contains(reason),
                message + "：" + survey);
    }

    private static Map<BlockPos, BlockState> template(ServerLevel level) {
        var structure = level.getStructureManager().get(GraveSite.TEMPLATE).orElseThrow();
        var cells = new HashMap<BlockPos, BlockState>();
        for (var cell : ((GraveTemplateAccessor) structure).meridianStory$palettes().getFirst().blocks()) {
            cells.put(cell.pos(), cell.state());
        }
        return cells;
    }

    private static GraveSite load(ServerLevel level, Path folder) {
        try (var storage = new SavedDataStorage(folder, level.getServer().getFixerUpper(), level.registryAccess())) {
            return storage.get(GraveSite.TYPE);
        }
    }
}
