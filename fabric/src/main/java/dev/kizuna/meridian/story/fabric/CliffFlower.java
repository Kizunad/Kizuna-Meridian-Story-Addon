package dev.kizuna.meridian.story.fabric;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 崖顶那株并蒂黑花。自己的方块：无碰撞、不扎人，朝向四选一在方块状态文件里随机。
 * 老存档里可能还开着一株凋零玫瑰（旧版种在这格），所以认花一律走 {@link #is}。
 */
final class CliffFlower {
    // SHAPE 必须排在 BLOCK 前：登记时就会算形状缓存，晚了是 null。
    private static final VoxelShape SHAPE = Block.box(4.0, 0.0, 4.0, 12.0, 6.0, 12.0);
    static final Block BLOCK = block();

    private CliffFlower() { }

    static void initialize() {
        // 静态初始化即登记；留这个入口让 StoryFabric 按序触发。
    }

    /** 新方块和老存档里的凋零玫瑰都算崖上的花。 */
    static boolean is(BlockState state) {
        return state.is(BLOCK) || state.is(Blocks.WITHER_ROSE);
    }

    static BlockState state() {
        return BLOCK.defaultBlockState();
    }

    private static Block block() {
        var key = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("meridian_story", "cliff_flower"));
        return Registry.register(BuiltInRegistries.BLOCK, key, new Block(BlockBehaviour.Properties.of()
                .setId(key).mapColor(MapColor.COLOR_BLACK).noCollision().instabreak().sound(SoundType.GRASS)
                .pushReaction(PushReaction.DESTROY)) {
            @Override
            protected VoxelShape getShape(BlockState state, BlockGetter level, net.minecraft.core.BlockPos pos,
                                          CollisionContext context) {
                return SHAPE;
            }
        });
    }
}
