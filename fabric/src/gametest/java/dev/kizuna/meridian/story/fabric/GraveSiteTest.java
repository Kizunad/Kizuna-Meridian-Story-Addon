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
    private static final int SPREAD = 12;
    private static final int RISE = 6;
    private static final int TILT = 4;
    private static final int POND = 3;
    private static final BlockPos SIGN = new BlockPos(1, 2, 15);

    @GameTest(maxTicks = TIMEOUT)
    public void hillyForestGetsGradedGraveAndGuide(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var center = test.absolutePos(BlockPos.ZERO).south(REMOTE);
        var hills = GraveHills.raise(level, center);
        // 夹具就是「剧情刚量过、还没人去过」的地：记成剧情生成（见 FreshGround）。夹具外是没生成过的新地。
        int reach = GraveHills.RADIUS;
        FreshGround.get(level).markStoryForTest(new net.minecraft.world.level.levelgen.structure.BoundingBox(
                center.getX() - reach, 0, center.getZ() - reach, center.getX() + reach, 0, center.getZ() + reach));
        var cells = template(level);
        var ring = new GraveSite.Ring(center, NEAR, FAR);
        var site = new GraveSite("test_grave_hills");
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
            // 方块实体连内容一起落：西山脚告示牌是用户原字。
            var sign = level.getBlockEntity(origin.offset(SIGN));
            test.assertTrue(sign instanceof net.minecraft.world.level.block.entity.SignBlockEntity board
                    && board.getFrontText().getMessage(1, false).getString().equals("无名剑冢"),
                    "告示牌没有落上原字 " + sign);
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
        // 占地列：模板格都落成（墙、楼梯按邻格重算形状，只比方块种类），模板地表以上全是空气，山脚下一格是实地。
        // 坡脚列：地面落在山脚地表上下 SLOPE×距离之内，既没有断壁也没有悬空的填土墩。
        var air = Blocks.AIR.defaultBlockState();
        var shape = GraveSite.shape(level);
        for (var column : shape.columns()) {
            int x = column.x();
            int z = column.z();
            if (!column.footprint()) {
                int ground = EmbeddedTemplate.ground(level, origin.getX() + x, origin.getZ() + z);
                int rim = origin.getY() + column.rim();
                test.assertTrue(Math.abs(ground - rim) <= EmbeddedTemplate.SLOPE * column.distance(),
                        "坡脚没接上 " + origin.offset(x, 0, z).toShortString() + " 地面 y=" + ground + "，山脚 y=" + rim);
                continue;
            }
            int bottom = shape.bottom(x, z);
            var below = origin.offset(x, bottom - 1, z);
            test.assertTrue(!GraveSite.cover(level.getBlockState(below)), "山脚下没有填实 " + below.toShortString());
            for (int y = bottom; y <= GraveSite.HEIGHT + SKY; y++) {
                var local = new BlockPos(x, y, z);
                var expected = y <= column.rim() ? cells.getOrDefault(local, air) : air;
                var actual = level.getBlockState(origin.offset(local));
                test.assertTrue(actual.is(expected.getBlock()), "整地或落模板不对 " + origin.offset(local).toShortString()
                        + " 应为 " + expected + "，实为 " + actual);
            }
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void slopeBesidePondGetsEmbeddedGrave(GameTestHelper test) {
        // 东高西低的斜坡（每 TILT 格升一格），南边坡脚外一汪水：冢要嵌进坡里，西边填、东边削，水不灌进来。
        var level = test.getLevel().getServer().overworld();
        var center = test.absolutePos(BlockPos.ZERO).west(REMOTE);
        level.getChunkAt(center);
        int flat = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, center).getY() - 1;
        int west = center.getX() - GraveSite.WIDTH / 2;
        int north = center.getZ() - GraveSite.DEPTH / 2;
        for (int x = west - SPREAD; x < west + GraveSite.WIDTH + SPREAD; x++) {
            for (int z = north - SPREAD; z < north + GraveSite.DEPTH + SPREAD; z++) {
                int top = flat + RISE + Math.floorDiv(x - center.getX(), TILT);
                level.getChunkAt(new BlockPos(x, flat, z));
                for (int y = flat; y < top; y++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
                level.setBlock(new BlockPos(x, top, z), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        var pond = new java.util.ArrayList<BlockPos>();
        int shore = north + GraveSite.DEPTH + EmbeddedTemplate.SKIRT + 1;
        for (int x = center.getX() - POND; x <= center.getX() + POND; x++) {
            for (int z = shore; z < shore + POND; z++) {
                var water = new BlockPos(x, flat + RISE + Math.floorDiv(x - center.getX(), TILT), z);
                level.setBlock(water, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
                pond.add(water);
            }
        }
        var site = new GraveSite("test_grave_site");
        var reserved = site.reserve(level, new BlockPos(west, flat, north));
        test.assertTrue(reserved instanceof EmbeddedTemplate.Plot, "斜坡水边未能预留：" + reserved);
        var cells = template(level);
        test.startSequence().thenWaitUntil(() -> {
            site.advance(level);
            test.assertTrue(site.anchor().isPresent(), "斜坡上没有建成剑冢");
        }).thenExecute(() -> {
            var origin = site.anchor().orElseThrow().subtract(GraveSite.STONE);
            var shape = GraveSite.shape(level);
            int low = Integer.MAX_VALUE;
            int high = Integer.MIN_VALUE;
            for (var column : shape.columns()) {
                if (column.footprint() && column.rim() == 0) {
                    int natural = flat + RISE + Math.floorDiv(origin.getX() + column.x() - center.getX(), TILT);
                    low = Math.min(low, natural);
                    high = Math.max(high, natural);
                }
            }
            test.assertTrue(high - low >= EmbeddedTemplate.SLOPE * 2, "山脚一圈本来就平，没测到嵌坡");
            verifyGraded(test, level, cells, origin);
            pond.forEach(water -> test.assertTrue(level.getBlockState(water).is(Blocks.WATER),
                    "整地动了坡脚外的水 " + water.toShortString()));
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void reservedSiteClearsRegrowthButWaitsForBlockEntities(GameTestHelper test) throws Exception {
        var level = test.getLevel().getServer().overworld();
        var remote = test.absolutePos(BlockPos.ZERO).east(REMOTE);
        level.getChunkAt(remote);
        var ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, remote).below();
        var site = new GraveSite("test_grave_site");
        var blocked = ground.above();
        level.setBlockAndUpdate(blocked, Blocks.CHEST.defaultBlockState());
        unfit(test, site.reserve(level, ground), "方块实体", "在旧箱子上预留祖冢");
        level.setBlockAndUpdate(blocked, Blocks.LAVA.defaultBlockState());
        unfit(test, site.reserve(level, ground), "岩浆", "在岩浆上预留祖冢");
        level.setBlockAndUpdate(blocked, Blocks.AIR.defaultBlockState());
        var shore = ground.offset(GraveSite.WIDTH, 1, 0); // 占地方框外、坡脚圈里
        level.setBlockAndUpdate(shore, Blocks.WATER.defaultBlockState());
        unfit(test, site.reserve(level, ground), "紧邻占地", "贴着水预留祖冢");
        level.setBlockAndUpdate(shore, Blocks.AIR.defaultBlockState());
        var reserved = site.reserve(level, ground);
        test.assertTrue(reserved instanceof EmbeddedTemplate.Plot, "空地未能预留：" + reserved);
        unfit(test, site.reserve(level, ground.east(DISTANT)), "冢址已定", "同时预留第二座");
        site.advance(level);
        // 预留之后冒出来的草木和雪，续建时都要清掉；箱子是方块实体，施工停下等它移走。
        // 都在山体占地上：碑前石台、西坡和山脚，模板地表以上的要清，碑顶那格由模板盖掉。
        var regrowth = Map.of(
                ground.offset(GraveSite.GUEST).above(), Blocks.SHORT_DRY_GRASS,
                ground.offset(10, 9, 20), Blocks.TALL_DRY_GRASS,
                ground.offset(5, 5, 18), Blocks.BUSH,
                ground.offset(2, 4, 20), Blocks.SNOW,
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

    private static void unfit(GameTestHelper test, EmbeddedTemplate.Survey survey, String reason, String message) {
        test.assertTrue(survey instanceof EmbeddedTemplate.Unfit unfit && unfit.reason().contains(reason),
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
