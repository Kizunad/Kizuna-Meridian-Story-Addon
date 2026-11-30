package dev.kizuna.meridian.story.fabric;

import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.block.Blocks;

final class FateSites {
    static final Identifier TEMPLE = Identifier.parse("meridian_story:deserted_temple");
    // 第二版玄阴古庙：47×22×52 自带台基山体，坐北朝南，中轴 x=23。香案是殿中一排深色橡木台阶板，ALTAR 是案前中间那格。
    static final BlockPos ALTAR = new BlockPos(23, 6, 18);
    // 第一版 13×7×13 破庙的香案前；老档已登记的庙照旧用。
    static final BlockPos LEGACY_ALTAR = new BlockPos(6, 1, 3);
    private static final int GATE_RANGE = 64;
    private static final int MIN_WALK = 14;
    private static final int MAX_WALK = 42;
    private static final int SEARCH = 4;
    // 庙心离玩家的格数：庙连坡脚南北半宽 29，近边离玩家还有约 19 格；远边约 78 格，常见视距内都已载入。
    static final int TEMPLE_DISTANCE = 48;
    private static final int CANDIDATES = 12;
    // 庙是临时就近放的，没有逐轮放宽的余地：一开始就按单列削填 12 格量。
    private static final int GRADE_LIMIT = 12;

    private FateSites() { }

    static Optional<BlockPos> gate(ServerPlayer player) {
        var level = player.level();
        var origin = player.blockPosition();
        return level.getPoiManager().findClosest(type -> type.is(PoiTypes.MEETING),
                p -> level.isLoaded(p) && level.isVillage(p) && !origin.closerThan(p, MIN_WALK)
                        && origin.closerThan(p, MAX_WALK), origin, GATE_RANGE, PoiManager.Occupancy.ANY);
    }

    static Optional<BlockPos> feet(ServerLevel level, BlockPos around) {
        return BlockPos.findClosestMatch(around, SEARCH, SEARCH, p -> standable(level, p));
    }

    static boolean standable(ServerLevel level, BlockPos p) {
        return level.isLoaded(p) && level.getBlockState(p.below()).isSolid()
                && !level.getBlockState(p.below()).is(BlockTags.CAMPFIRES)
                && level.getBlockState(p).isAir() && level.getBlockState(p.above()).isAir();
    }

    static Optional<BlockPos> fire(ServerPlayer player) {
        var level = player.level();
        return BlockPos.findClosestMatch(player.blockPosition(), SEARCH * 2, SEARCH,
                pos -> level.isLoaded(pos) && level.getBlockState(pos).is(BlockTags.CAMPFIRES));
    }

    static boolean directlyWalkable(ServerLevel level, BlockPos from, BlockPos target) {
        if (from.getY() != target.getY()) {
            return false;
        }
        int stepX = Integer.signum(target.getX() - from.getX());
        int stepZ = Integer.signum(target.getZ() - from.getZ());
        if (stepX != 0 && stepZ != 0) {
            return false;
        }
        var cursor = from;
        while (!cursor.equals(target)) {
            cursor = cursor.offset(stepX, 0, stepZ);
            if (!level.isLoaded(cursor) || !level.getBlockState(cursor).isAir()
                    || !level.getBlockState(cursor.above()).isAir()) {
                return false;
            }
        }
        return true;
    }

    static Optional<BlockPos> temple(ServerPlayer player) {
        var level = player.level();
        var markets = TempleMarkets.get(level);
        var nearby = markets.nearby(player.blockPosition());
        if (nearby.isPresent()) {
            return nearby.filter(altar -> TempleMarkets.intact(level, markets.site(altar)));
        }
        return placeTemple(player);
    }

    static Optional<BlockPos> placeTemple(ServerPlayer player) {
        // 玩家四周一圈候选，只量已载入的地，取整地改动最少的一块；当刻整地落庙，落地完成才签发命帖。
        var level = player.level();
        var shape = EmbeddedTemplate.of(level, TEMPLE);
        EmbeddedTemplate.Plot best = null;
        for (int i = 0; i < CANDIDATES; i++) {
            double angle = Math.TAU * i / CANDIDATES;
            var center = player.blockPosition().offset((int) (Math.cos(angle) * TEMPLE_DISTANCE), 0,
                    (int) (Math.sin(angle) * TEMPLE_DISTANCE));
            int west = center.getX() - shape.width / 2;
            int north = center.getZ() - shape.depth / 2;
            if (!shape.loaded(level, west, north) || protectedArea(player, shape, west, north, center.getY())) {
                continue;
            }
            if (shape.survey(level, west, north, GRADE_LIMIT) instanceof EmbeddedTemplate.Plot plot
                    && (best == null || plot.earthwork() < best.earthwork())) {
                best = plot;
            }
        }
        if (best == null) {
            return Optional.empty();
        }
        var origin = best.origin();
        for (var column : shape.columns()) {
            if (!shape.grade(level, origin, column)) {
                return Optional.empty();
            }
        }
        for (var cell : shape.cells()) {
            if (!EmbeddedTemplate.place(level, origin, cell)) {
                return Optional.empty();
            }
        }
        var altar = origin.offset(ALTAR);
        TempleMarkets.get(level).register(altar, TempleMarkets.VERSION);
        return Optional.of(altar);
    }

    private static boolean protectedArea(ServerPlayer player, EmbeddedTemplate shape, int west, int north, int y) {
        var level = player.level();
        int skirt = EmbeddedTemplate.SKIRT;
        for (int x : new int[] {west - skirt, west + shape.width / 2, west + shape.width + skirt - 1}) {
            for (int z : new int[] {north - skirt, north + shape.depth / 2, north + shape.depth + skirt - 1}) {
                if (level.getServer().isUnderSpawnProtection(level, new BlockPos(x, y, z), player)) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean naturalGround(net.minecraft.world.level.block.state.BlockState ground) {
        return ground.is(Blocks.GRASS_BLOCK) || ground.is(BlockTags.DIRT) || ground.is(BlockTags.SAND)
                || ground.is(BlockTags.BASE_STONE_OVERWORLD);
    }
}
