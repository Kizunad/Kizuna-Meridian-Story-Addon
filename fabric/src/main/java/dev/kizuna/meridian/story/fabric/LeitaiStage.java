package dev.kizuna.meridian.story.fabric;

import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

/**
 * 论剑观武台中间那座八角石台。center 是台面正中那块鎏金黑石，人站在它上面一格；
 * 擂台事件和擂约都把它当作擂台的场地坐标，台下的站位按建筑朝向转过去。
 */
record LeitaiStage(BlockPos center, Rotation rotation) {
    /** 台心在模板里的位置。 */
    static final BlockPos CENTER = new BlockPos(24, 3, 25);
    /** 台面是切角的方形：东西、南北各到台心外 10 格，四角切到两向相加不超过 14 格。 */
    private static final int HALF_WIDTH = 10;
    private static final int CORNER_REACH = 14;
    /** 人在建筑范围内才算走到了台前：台心到门楼外沿 24 格，再让出两步。 */
    static final int PRECINCT = 26;
    /** 台下地面比台面低两格：站位写成相对台心的偏移，门楼在西。 */
    private static final int GROUND = -2;
    /** 庄家的签桌摆在南边看台前的空地上，开场时摆出，散场后收走。 */
    private static final BlockPos TABLE = new BlockPos(6, GROUND, 13);
    /** 擂台事件各人的站位：发赏人和候场的拳手在西边门楼内，庄家、下注人和高手在看台前，两名拳手在台上。 */
    private static final Map<String, BlockPos> RING_CAST = Map.of(
            "patron", new BlockPos(-15, GROUND, 2),
            "third", new BlockPos(-15, GROUND, -2),
            "house", new BlockPos(7, GROUND, 13),
            "bettor", new BlockPos(5, GROUND, 13),
            "master", new BlockPos(9, GROUND, 13),
            "white", new BlockPos(-5, 1, 4),
            "second", new BlockPos(4, 1, -5));

    static LeitaiStage of(LeitaiPlot plot) {
        return new LeitaiStage(plot.world(CENTER), plot.rotation());
    }

    private BlockPos turned(BlockPos offset) {
        return center.offset(StructureTemplate.transform(offset, Mirror.NONE, rotation, BlockPos.ZERO));
    }

    /** 站在台面上：脚在台面以上，水平落在八角台面之内。 */
    boolean holds(Entity entity) {
        var feet = entity.blockPosition();
        int dx = Math.abs(feet.getX() - center.getX());
        int dz = Math.abs(feet.getZ() - center.getZ());
        return feet.getY() > center.getY() && dx <= HALF_WIDTH && dz <= HALF_WIDTH && dx + dz <= CORNER_REACH;
    }

    /** 人在建筑范围内：按到台心的水平距离算，走到这里开场不会因为离场地太远又散掉。 */
    boolean within(BlockPos pos) {
        long dx = pos.getX() - center.getX();
        long dz = pos.getZ() - center.getZ();
        return dx * dx + dz * dz <= PRECINCT * PRECINCT;
    }

    Optional<BlockPos> ringSpot(String role) {
        return Optional.ofNullable(RING_CAST.get(role)).map(this::turned);
    }

    BlockPos table() {
        return turned(TABLE);
    }

    /** 台心还在、台心上方和东西两个开场站位都站得下人，这座台才借得出去。 */
    boolean usable(ServerLevel level) {
        if (!level.isLoaded(center) || !level.getBlockState(center).isSolid()) {
            return false;
        }
        for (var feet : new BlockPos[] {center.above(), center.above().west(), center.above().east()}) {
            if (!level.getBlockState(feet).isAir() || !level.getBlockState(feet.above()).isAir()) {
                return false;
            }
        }
        return true;
    }

    /** 摆出签桌；那一格被别的东西占着时不动它，返回假。 */
    boolean setTable(ServerLevel level) {
        var pos = table();
        if (!level.getBlockState(pos).isAir() || !level.getBlockState(pos.below()).isSolid()) {
            return false;
        }
        return level.setBlock(pos, Blocks.BARREL.defaultBlockState(), Block.UPDATE_ALL);
    }

    /** 收走自己摆出的签桌，桌里剩的签纸一并收走，不掉在地上。 */
    void clearTable(ServerLevel level) {
        var pos = table();
        if (level.getBlockState(pos).is(Blocks.BARREL) && level.getBlockEntity(pos) instanceof Container box) {
            box.clearContent();
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
    }
}
