package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 城镇告示板：上下两格，贴榜文的一面朝 FACING。模型整个画在下半格里，上半格只有轮廓和碰撞，
 * 这样对着上半截的纸也点得着。拆哪一半都整块拆，只掉一件。
 */
final class TownBoardBlock extends HorizontalDirectionalBlock {
    static final MapCodec<TownBoardBlock> CODEC = simpleCodec(TownBoardBlock::new);
    static final EnumProperty<DoubleBlockHalf> HALF = BlockStateProperties.DOUBLE_BLOCK_HALF;
    /** 正面朝南北时的轮廓（像素）：石础、立柱、板面；上半格是板面和檐。朝东西时 x、z 对调。 */
    private static final double[][] LOWER = {{0.5, 0, 3.4, 3.5, 2, 12.6}, {12.5, 0, 3.4, 15.5, 2, 12.6},
        {1, 2, 7, 3, 16, 9}, {13, 2, 7, 15, 16, 9}, {0, 7.5, 6.8, 16, 16, 9.2}};
    private static final double[][] UPPER = {{0, 0, 6.2, 16, 11.8, 9.4}, {0, 11, 1.2, 16, 14, 14.8},
        {0, 14, 4.5, 16, 16, 11.5}};
    private static final VoxelShape LOWER_Z = shape(LOWER, false);
    private static final VoxelShape LOWER_X = shape(LOWER, true);
    private static final VoxelShape UPPER_Z = shape(UPPER, false);
    private static final VoxelShape UPPER_X = shape(UPPER, true);

    TownBoardBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH)
                .setValue(HALF, DoubleBlockHalf.LOWER));
    }

    private static VoxelShape shape(double[][] boxes, boolean turned) {
        var all = Shapes.empty();
        for (var box : boxes) {
            all = Shapes.or(all, turned ? box(box[2], box[1], box[0], box[5], box[4], box[3])
                    : box(box[0], box[1], box[2], box[3], box[4], box[5]));
        }
        return all;
    }

    /** 整块立起来，正面朝 facing。 */
    static void place(Level level, BlockPos at, Direction facing) {
        var lower = TownBoard.BLOCK.defaultBlockState().setValue(FACING, facing);
        level.setBlock(at, lower, Block.UPDATE_ALL);
        level.setBlock(at.above(), lower.setValue(HALF, DoubleBlockHalf.UPPER), Block.UPDATE_ALL);
    }

    /** 点到哪一半都算下半格的位置。 */
    static BlockPos base(BlockGetter level, BlockPos at) {
        var state = level.getBlockState(at);
        return state.is(TownBoard.BLOCK) && state.getValue(HALF) == DoubleBlockHalf.UPPER ? at.below() : at;
    }

    @Override
    protected MapCodec<TownBoardBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, HALF);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        boolean turned = state.getValue(FACING).getAxis() == Direction.Axis.X;
        return state.getValue(HALF) == DoubleBlockHalf.LOWER ? turned ? LOWER_X : LOWER_Z : turned ? UPPER_X : UPPER_Z;
    }

    @Override
    protected boolean isPathfindable(BlockState state, PathComputationType type) {
        return false;
    }

    /** 贴榜文的一面朝放置的人；上面一格要空着。 */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        var above = context.getClickedPos().above();
        if (!context.getLevel().isInsideBuildHeight(above.getY())
                || !context.getLevel().getBlockState(above).canBeReplaced(context)) {
            return null;
        }
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity by, ItemStack stack) {
        level.setBlock(pos.above(), state.setValue(HALF, DoubleBlockHalf.UPPER), Block.UPDATE_ALL);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        var below = level.getBlockState(pos.below());
        return state.getValue(HALF) == DoubleBlockHalf.LOWER ? below.isFaceSturdy(level, pos.below(), Direction.UP)
                : below.is(this) && below.getValue(HALF) == DoubleBlockHalf.LOWER;
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
            Direction toward, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        var half = state.getValue(HALF);
        if (toward == (half == DoubleBlockHalf.LOWER ? Direction.UP : Direction.DOWN)) {
            return neighbor.is(this) && neighbor.getValue(HALF) != half ? state.setValue(FACING, neighbor.getValue(FACING))
                    : Blocks.AIR.defaultBlockState();
        }
        return toward == Direction.DOWN && !canSurvive(state, level, pos) ? Blocks.AIR.defaultBlockState() : state;
    }

    /** 创造模式拆上半格：下半格跟着没了，不掉东西。 */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide() && player.preventsBlockDrops() && state.getValue(HALF) == DoubleBlockHalf.UPPER
                && level.getBlockState(pos.below()).is(this)) {
            level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }
}
