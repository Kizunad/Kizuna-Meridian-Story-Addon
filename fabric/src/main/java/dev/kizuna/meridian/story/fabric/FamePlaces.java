package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.FameRules.Venue;
import java.util.Optional;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * 玩家此刻在哪种地方：住处附近、城镇里、路上野外。访客调度、传言纸、榜文都读这一处，不各写一份。
 * <ul>
 *   <li>城镇：原版认作村子的地方（{@code ServerLevel#isVillage}，传言纸用的就是它），或 64 格内有村庄聚会点（钟）。</li>
 *   <li>住处附近：重生点在同一世界、48 格内。</li>
 *   <li>路上：Roads 附属铺的路面。Roads 依赖剧情，所以由它开服时经 {@link #roadProbe} 登记查询；
 *       没登记时只回答「不在路面上」。</li>
 * </ul>
 */
public final class FamePlaces {
    /** 离聚会点几格内算城镇里。 */
    public static final int TOWN_RADIUS = 64;
    /** 离重生点几格内算住处附近。 */
    public static final int HOME_RADIUS = 48;
    /** 比地表低这么多格以上算在地下。 */
    private static final int UNDERGROUND = 8;
    private static BiPredicate<ServerLevel, BlockPos> roadSurface = (level, pos) -> false;

    private FamePlaces() { }

    /** Roads 附属开服时登记「这一格是不是路面」；后登记的覆盖先登记的。 */
    public static void roadProbe(BiPredicate<ServerLevel, BlockPos> probe) {
        roadSurface = probe;
    }

    /** 这一处是不是在城镇里：原版认作村子，或 64 格内有已加载的村庄聚会点。 */
    public static boolean inTown(ServerLevel level, BlockPos pos) {
        return level.isVillage(pos) || level.getPoiManager().findClosest(type -> type.is(PoiTypes.MEETING),
                level::isLoaded, pos, TOWN_RADIUS, PoiManager.Occupancy.ANY).isPresent();
    }

    /** 玩家脚下或脚下一格是不是路面。 */
    public static boolean onRoad(ServerLevel level, BlockPos pos) {
        return roadSurface.test(level, pos) || roadSurface.test(level, pos.below());
    }

    /** 玩家是不是在自己住处附近：重生点和他在同一世界、48 格内。 */
    public static boolean nearHome(ServerPlayer player) {
        ServerPlayer.RespawnConfig respawn = player.getRespawnConfig();
        if (respawn == null || respawn.respawnData().dimension() != player.level().dimension()) {
            return false;
        }
        return respawn.respawnData().pos().closerThan(player.blockPosition(), HOME_RADIUS);
    }

    /** 玩家在不在地表：露天，或离地表不到 8 格。 */
    public static boolean outdoors(ServerPlayer player) {
        ServerLevel level = player.level();
        BlockPos feet = player.blockPosition();
        if (level.canSeeSky(feet.above())) {
            return true;
        }
        int surface = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, feet.getX(), feet.getZ());
        return surface - feet.getY() < UNDERGROUND;
    }

    /**
     * 访客能来的场合：主世界、地表、不在水里、不在骑乘。住处附近优先，其次城镇，再其次路上野外。
     * 不合适（地下、水里、别的世界）为空。
     */
    public static Optional<Venue> venue(ServerPlayer player) {
        ServerLevel level = player.level();
        if (level.dimension() != Level.OVERWORLD || player.isInWater() || player.isPassenger() || !outdoors(player)) {
            return Optional.empty();
        }
        if (nearHome(player)) {
            return Optional.of(Venue.HOME);
        }
        if (inTown(level, player.blockPosition())) {
            return Optional.of(Venue.TOWN);
        }
        return Optional.of(Venue.ROAD);
    }
}
