package dev.kizuna.meridian.story.fabric;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

/**
 * 远处走来的来客要在已加载、实体在跑、谁也看不见的地面生成（HumanoidApproaches）。真玩家身边一圈区块本来就在跑；
 * GameTest 的假玩家不带区块票，结构以外的地面不跑实体，来客就一直找不到起点——从前靠「久等当面站上去」兜着，
 * 那条兜底按用户规矩去掉了（orch 12-16 20:14），测试得自己把四周的地面撑起来，和真玩家所见一致。
 */
final class WalkInGround implements AutoCloseable {
    /** 撑起的半径（区块）：盖住 TO_SPOT 的 48 格和放宽后的 64 格。 */
    static final int CHUNKS = 4;

    private final ServerLevel level;
    private final List<ChunkPos> held = new ArrayList<>();

    private WalkInGround(ServerLevel level) {
        this.level = level;
    }

    /** 给 {@code center} 四周加强制加载票，{@link #close} 放掉本次新加的票（原先就有的不动）。 */
    static WalkInGround hold(ServerLevel level, BlockPos center) {
        var ground = new WalkInGround(level);
        int chunkX = center.getX() >> 4;
        int chunkZ = center.getZ() >> 4;
        for (int dx = -CHUNKS; dx <= CHUNKS; dx++) {
            for (int dz = -CHUNKS; dz <= CHUNKS; dz++) {
                level.getChunk(chunkX + dx, chunkZ + dz);
                if (level.setChunkForced(chunkX + dx, chunkZ + dz, true /* forced */)) {
                    ground.held.add(new ChunkPos(chunkX + dx, chunkZ + dz));
                }
            }
        }
        return ground;
    }

    /** 全测共用的场地（祖冢）：撑起来就不放，后面的用例接着用。 */
    static void keep(ServerLevel level, BlockPos center) {
        hold(level, center);
    }

    /**
     * 垫高的平台四边各接一道一格一级的坡，底下垫实：平台悬在半空时，从外面走来的人上不去，只能走到台底下。
     * {@code floor} 是平台地面那一层的某格，{@code west/east/north/south} 是平台相对它的边。
     */
    static void ramp(ServerLevel level, BlockPos floor, int west, int east, int north, int south, int height) {
        var fill = net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState();
        var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        for (int x = west - height + 1; x <= east + height - 1; x++) {
            for (int z = north - height + 1; z <= south + height - 1; z++) {
                int out = Math.max(Math.max(west - x, x - east), Math.max(north - z, z - south));
                var column = floor.offset(x, 0, z);
                level.getChunkAt(column);
                if (out > 0) {
                    for (int up = 1 - out; up <= height; up++) {
                        level.setBlockAndUpdate(column.above(up), air);
                    }
                }
                for (int down = Math.max(out, 1); down < height; down++) {
                    level.setBlockAndUpdate(column.below(down), fill);
                }
            }
        }
    }

    @Override
    public void close() {
        held.forEach(chunk -> level.setChunkForced(chunk.x(), chunk.z(), false /* forced */));
        held.clear();
    }
}
