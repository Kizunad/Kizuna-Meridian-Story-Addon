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
    static final String CLAIM = "temple";
    // 庙没有逐轮放宽的余地：一开始就按单列削填 12 格量。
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

    /**
     * 命帖指的庙：复用半径内登记过的庙由近到远逐座认。区块没载上的先同步载上再认，免得玩家站在一座卸了区块的庙附近一直拿不到去处；
     * 香案确实不在了（被拆）的注销登记，接着认下一座。一座都认不出就另起一座（{@link #placeTemple}）。
     */
    static Optional<BlockPos> temple(ServerPlayer player) {
        var level = player.level();
        var markets = TempleMarkets.get(level);
        for (var altar : markets.around(player.blockPosition())) {
            // 香案前那格和它北邻的香案（烛在香案上）可能跨区块，两处都载。
            level.getChunkAt(altar);
            level.getChunkAt(altar.north());
            if (TempleMarkets.intact(level, markets.site(altar))) {
                return Optional.of(altar);
            }
            markets.forget(altar);
        }
        return placeTemple(player);
    }

    /**
     * 附近没有庙时，在玩家视距外的新地上起一座（{@link PropSites#commission}），落成后登记；这一次先给空，
     * 命帖回「纸上的去处还没辨清」，过一阵再问就有了。
     */
    static Optional<BlockPos> placeTemple(ServerPlayer player) {
        var level = player.level();
        PropSites.commission(player, TEMPLE, CLAIM, GRADE_LIMIT,
                origin -> TempleMarkets.get(level).register(origin.offset(ALTAR), TempleMarkets.VERSION));
        return Optional.empty();
    }

    static boolean naturalGround(net.minecraft.world.level.block.state.BlockState ground) {
        return ground.is(Blocks.GRASS_BLOCK) || ground.is(BlockTags.DIRT) || ground.is(BlockTags.SAND)
                || ground.is(BlockTags.BASE_STONE_OVERWORLD);
    }
}
