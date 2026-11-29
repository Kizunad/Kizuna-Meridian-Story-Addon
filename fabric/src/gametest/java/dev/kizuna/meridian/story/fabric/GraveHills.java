package dev.kizuna.meridian.story.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** 剑冢选址用的丘陵林地夹具：正弦起伏的草坡，每隔几格一棵树，树间长矮干草、高干草、灌木和雪层。 */
final class GraveHills {
    static final int RADIUS = 56;
    private static final int RISE = 4;
    private static final double AMPLITUDE = 2;
    private static final int WAVE_X = 40;
    private static final int WAVE_Z = 34;
    private static final int GROVE = 7;
    private static final int TRUNK = 5;
    private static final int CROWN = 2;
    private static final int UNDERGROWTH = 9;

    private final BlockPos center;
    private final int flat;

    private GraveHills(BlockPos center, int flat) {
        this.center = center;
        this.flat = flat;
    }

    /** 在超平坦地上以 center 为中心堆出丘陵林地，返回夹具。 */
    static GraveHills raise(ServerLevel level, BlockPos center) {
        level.getChunkAt(center);
        int flat = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, center).getY() - 1;
        var hills = new GraveHills(center, flat);
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                hills.slope(level, center.getX() + dx, center.getZ() + dz);
            }
        }
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                hills.grow(level, center.getX() + dx, center.getZ() + dz);
            }
        }
        return hills;
    }

    int height(int x, int z) {
        double wave = AMPLITUDE * Math.sin(Math.TAU * (x - center.getX()) / WAVE_X)
                + AMPLITUDE * Math.cos(Math.TAU * (z - center.getZ()) / WAVE_Z);
        return flat + RISE + (int) Math.round(wave);
    }

    boolean contains(BlockPos pos) {
        return Math.abs(pos.getX() - center.getX()) <= RADIUS && Math.abs(pos.getZ() - center.getZ()) <= RADIUS;
    }

    private void slope(ServerLevel level, int x, int z) {
        int top = height(x, z);
        for (int y = flat; y < top; y++) {
            level.setBlock(new BlockPos(x, y, z), Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        level.setBlock(new BlockPos(x, top, z), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    private void grow(ServerLevel level, int x, int z) {
        var feet = new BlockPos(x, height(x, z) + 1, z);
        int dx = x - center.getX();
        int dz = z - center.getZ();
        if (Math.floorMod(dx, GROVE) == 0 && Math.floorMod(dz, GROVE) == 0) {
            boolean acacia = Math.floorMod(Math.floorDiv(dx, GROVE) + Math.floorDiv(dz, GROVE), 2) == 0;
            tree(level, feet, acacia);
            return;
        }
        var plant = switch (Math.floorMod(dx * 3 + dz * 5, UNDERGROWTH)) {
            case 0 -> Blocks.SHORT_DRY_GRASS;
            case 1 -> Blocks.TALL_DRY_GRASS;
            case 2 -> Blocks.BUSH;
            case 3 -> Blocks.SNOW;
            case 4 -> Blocks.SHORT_GRASS;
            default -> Blocks.AIR;
        };
        if (level.getBlockState(feet).isAir()) {
            level.setBlock(feet, plant.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void tree(ServerLevel level, BlockPos feet, boolean acacia) {
        var log = (acacia ? Blocks.ACACIA_LOG : Blocks.OAK_LOG).defaultBlockState();
        var leaves = (acacia ? Blocks.ACACIA_LEAVES : Blocks.OAK_LEAVES).defaultBlockState()
                .setValue(LeavesBlock.PERSISTENT, true /* persistent */);
        for (int y = 0; y < TRUNK; y++) {
            level.setBlock(feet.above(y), log, Block.UPDATE_CLIENTS);
        }
        crown(level, feet.above(TRUNK - 1), CROWN, leaves);
        crown(level, feet.above(TRUNK), CROWN, leaves);
        crown(level, feet.above(TRUNK + 1), CROWN - 1, leaves);
    }

    private static void crown(ServerLevel level, BlockPos middle, int radius, BlockState leaves) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                var pos = middle.offset(dx, 0, dz);
                if (level.getBlockState(pos).isAir()) {
                    level.setBlock(pos, leaves, Block.UPDATE_CLIENTS);
                }
            }
        }
    }
}
