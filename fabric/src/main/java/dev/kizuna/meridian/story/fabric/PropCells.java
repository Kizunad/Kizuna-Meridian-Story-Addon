package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.storage.TagValueInput;

/**
 * 用户建筑（镖车、集市摊）现搭现拆的共用格子操作：落格连方块实体内容一起落（告示牌字、旗帜花纹、箱里原有的东西）；
 * 收场时只认「和模板一样」的格：方块一样，容器要么空了、要么还装着模板原来那些东西。
 */
final class PropCells {
    private PropCells() { }

    static List<StructureBlockInfo> cells(ServerLevel level, Identifier id) {
        var template = level.getStructureManager().get(id).orElseThrow();
        return ((GraveTemplateAccessor) template).meridianStory$palettes().getFirst().blocks();
    }

    /** 模板里朝 local 方向的东西，转向以后朝哪边。 */
    static Direction turn(Rotation rotation, Direction local) {
        return rotation.rotate(local);
    }

    /** 让模板的 local 方向转到 world 方向的那一种转法。 */
    static Rotation facing(Direction local, Direction world) {
        for (var rotation : Rotation.values()) {
            if (rotation.rotate(local) == world) {
                return rotation;
            }
        }
        return Rotation.NONE;
    }

    /** 按原作形状落一格，不让后落的格回头重算先落的邻格；带数据的格连内容一起落。 */
    static void put(ServerLevel level, BlockPos pos, BlockState state, CompoundTag nbt) {
        Paving.place(level, pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
        if (nbt != null && state.hasBlockEntity()) {
            var entity = level.getBlockEntity(pos);
            if (entity != null) {
                entity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(),
                        nbt));
                // 不调 setChanged：它读相邻格去通知比较器，邻区块没载入就当场生成、卡住整座服务器（实测单刻 25 秒）；
                // setBlock 已把区块标成待存，数据同刻载入，存盘时一并带走。
            }
        }
    }

    /** 这格还是模板落下时的样子：方块一样；容器空了，或者原样装着模板里的东西（没人动过）。 */
    static boolean pristine(ServerLevel level, BlockPos pos, BlockState state, CompoundTag nbt) {
        if (!level.getBlockState(pos).equals(state)) {
            return false;
        }
        if (!(level.getBlockEntity(pos) instanceof Container box) || box.isEmpty()) {
            return true;
        }
        if (nbt == null) {
            return false;
        }
        var original = BlockEntity.loadStatic(pos, state, nbt, level.registryAccess());
        if (!(original instanceof Container template) || template.getContainerSize() != box.getContainerSize()) {
            return false;
        }
        for (int slot = 0; slot < box.getContainerSize(); slot++) {
            if (!ItemStack.matches(box.getItem(slot), template.getItem(slot))) {
                return false;
            }
        }
        return true;
    }
}
