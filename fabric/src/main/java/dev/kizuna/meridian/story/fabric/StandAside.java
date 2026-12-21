package dev.kizuna.meridian.story.fabric;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * 铺到哪一片，先把站在那一片里的人挪到整座场地外面，免得墙和土落在人身上、或脚下的山被削掉摔下去。
 * 场地大、外面还没载入的，先挪到这一片旁边。
 * 每刻动手前看一次，所以挪出去又走回来的，轮到他脚下那一片时照样挪；已经铺好的那几片随便进。旁观的人不管。
 * 挪一次在动作栏说一句，免得人以为是卡了、被传送了。
 */
final class StandAside {
    /** 落脚处离场地外沿：先看这么远的一圈，没有再往外看下一圈。 */
    private static final int GAP = 3;
    private static final int RINGS = 6;
    private static final int RING_STEP = 6;
    /** 一圈上隔几格看一列。 */
    private static final int STRIDE = 2;
    private static final int HEAD = 2;
    /** 挪开以后动作栏上一句短提示（字待 Gemini）。 */
    static final String MOVED = "story.meridian_story.site.stand_aside";

    private StandAside() { }

    /** area 是马上要动的那一片，site 是整座场地（连整地外沿）。 */
    static void clear(ServerLevel level, BoundingBox area, BoundingBox site) {
        List<ServerPlayer> players = level.players();
        for (int i = players.size() - 1; i >= 0; i--) {
            var player = players.get(i);
            if (!player.isSpectator() && player.isAlive() && within(level, player.blockPosition(), area)) {
                var spot = outside(level, player.blockPosition(), site);
                if (spot.isEmpty()) {
                    // 刚传送过来，场地外那一圈还没载入：先站到这一片旁边（动手前要求那一圈已载入），轮到那里再挪。
                    spot = outside(level, player.blockPosition(), area);
                }
                if (spot.isPresent()) {
                    move(player, spot.get());
                }
            }
        }
    }

    /** 人在这一片里，而且在会动到的高度：地底下洞里的、飞在高处的不算。 */
    private static boolean within(ServerLevel level, BlockPos at, BoundingBox area) {
        if (at.getX() < area.minX() || at.getX() > area.maxX() || at.getZ() < area.minZ() || at.getZ() > area.maxZ()) {
            return false;
        }
        int low = Math.min(area.minY(), JianghuBuild.ground(level, at.getX(), at.getZ()));
        int high = Math.max(area.maxY(), level.getHeight(Heightmap.Types.WORLD_SURFACE, at.getX(), at.getZ()));
        return at.getY() + HEAD > low && at.getY() <= high + HEAD;
    }

    private static void move(ServerPlayer player, BlockPos spot) {
        var mount = player.getRootVehicle();
        player.stopRiding();
        if (mount != player) {
            mount.teleportTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
        }
        player.teleportTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
        player.resetFallDistance();
        player.sendOverlayMessage(net.minecraft.network.chat.Component.translatable(MOVED));
    }

    /** 场地外离 from 最近的落脚处；四周都是水就落在水面上；附近一块区块都没载入才为空。 */
    static Optional<BlockPos> outside(ServerLevel level, BlockPos from, BoundingBox site) {
        BlockPos afloat = null;
        for (int ring = 0; ring < RINGS; ring++) {
            var edge = site.inflatedBy(GAP + ring * RING_STEP, 0, GAP + ring * RING_STEP);
            BlockPos dry = null;
            for (int x = edge.minX(); x <= edge.maxX(); x++) {
                boolean side = x == edge.minX() || x == edge.maxX();
                for (int z = edge.minZ(); z <= edge.maxZ(); z += side ? STRIDE : edge.maxZ() - edge.minZ()) {
                    if (!side && (x - edge.minX()) % STRIDE != 0
                            || level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) {
                        continue;
                    }
                    if (closer(x, z, from, dry)) {
                        var spot = new BlockPos(x, JianghuBuild.ground(level, x, z) + 1, z);
                        if (footing(level, spot)) {
                            dry = spot;
                        } else if (closer(x, z, from, afloat)) {
                            var top = new BlockPos(x, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z), z);
                            afloat = level.getBlockState(top.below()).is(Blocks.LAVA) ? afloat : top;
                        }
                    }
                }
            }
            if (dry != null) {
                return Optional.of(dry);
            }
        }
        return Optional.ofNullable(afloat);
    }

    private static boolean closer(int x, int z, BlockPos from, BlockPos than) {
        return than == null || distance(x, z, from) < distance(than.getX(), than.getZ(), from);
    }

    private static long distance(int x, int z, BlockPos from) {
        long dx = x - from.getX();
        long dz = z - from.getZ();
        return dx * dx + dz * dz;
    }

    /** 脚下实心，身子和头两格都空着、没有水。 */
    private static boolean footing(ServerLevel level, BlockPos spot) {
        return level.getBlockState(spot.below()).isFaceSturdy(level, spot.below(), net.minecraft.core.Direction.UP)
                && open(level, spot) && open(level, spot.above());
    }

    private static boolean open(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.getFluidState().isEmpty() && state.getCollisionShape(level, pos).isEmpty()
                && !state.is(net.minecraft.tags.BlockTags.FIRE);
    }
}
