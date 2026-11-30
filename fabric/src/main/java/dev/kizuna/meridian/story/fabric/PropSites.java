package dev.kizuna.meridian.story.fabric;

import java.util.Comparator;
import java.util.HashSet;
import java.util.Optional;
import java.util.PriorityQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;

/**
 * 常驻的用户建筑（药崖、传功山洞）：照玄阴古庙的放法嵌进地形，在玩家四周一圈已载入的地里量，
 * 取整地改动最少的一块，当刻整地落成；另有落脚、寻路的检查，地毯、矮草、花这类不挡人。
 */
final class PropSites {
    /** 一步最多上一格；往下最多跳三格。 */
    private static final int STEP_UP = 1;
    private static final int DROP = 3;
    /** 地毯、雪层这种薄片算能站进去的格。 */
    private static final double THIN = 2.0 / 16;

    private PropSites() { }

    /** 在玩家四周 distance 格一圈 candidates 个候选里，按单列削填 limit 格量，取改动最少的一块落成；返回模板原点。 */
    static Optional<BlockPos> embed(ServerPlayer player, Identifier id, int distance, int candidates, int limit) {
        var level = player.level();
        var shape = EmbeddedTemplate.of(level, id);
        EmbeddedTemplate.Plot best = null;
        for (int i = 0; i < candidates; i++) {
            double angle = Math.TAU * i / candidates;
            var center = player.blockPosition().offset((int) (Math.cos(angle) * distance), 0,
                    (int) (Math.sin(angle) * distance));
            int west = center.getX() - shape.width / 2;
            int north = center.getZ() - shape.depth / 2;
            if (!shape.loaded(level, west, north) || protectedArea(player, shape, west, north, center.getY())) {
                continue;
            }
            if (shape.survey(level, west, north, limit) instanceof EmbeddedTemplate.Plot plot
                    && (best == null || plot.earthwork() < best.earthwork())) {
                best = plot;
            }
        }
        if (best == null || !build(level, shape, best.origin())) {
            return Optional.empty();
        }
        return Optional.of(best.origin());
    }

    /** 在西北角 (west, north) 量一块地、整地落成；量不过就不动。测试和调试用。 */
    static Optional<BlockPos> raiseAt(ServerLevel level, Identifier id, int west, int north, int limit) {
        var shape = EmbeddedTemplate.of(level, id);
        if (shape.survey(level, west, north, limit) instanceof EmbeddedTemplate.Plot plot
                && build(level, shape, plot.origin())) {
            return Optional.of(plot.origin());
        }
        return Optional.empty();
    }

    /** 量西北角 (west, north) 那块地：能整就给出模板原点（山脚那一层的高度按天然地面定），不动地。 */
    static Optional<BlockPos> survey(ServerLevel level, Identifier id, int west, int north, int limit) {
        if (EmbeddedTemplate.of(level, id).survey(level, west, north, limit) instanceof EmbeddedTemplate.Plot plot) {
            return Optional.of(plot.origin());
        }
        return Optional.empty();
    }

    /** 在给定原点整地落成。 */
    static boolean build(ServerLevel level, Identifier id, BlockPos origin) {
        return build(level, EmbeddedTemplate.of(level, id), origin);
    }

    /** 模板外沿的标记格（比如崖脚）落在整过的天然地上，上下差一两格：就近找一格站得住的。 */
    static BlockPos settle(ServerLevel level, BlockPos marked) {
        for (int dy : new int[] {0, 1, -1, 2, -2}) {
            if (stands(level, marked.above(dy))) {
                return marked.above(dy);
            }
        }
        return marked;
    }

    private static boolean build(ServerLevel level, EmbeddedTemplate shape, BlockPos origin) {
        for (var column : shape.columns()) {
            if (!shape.grade(level, origin, column)) {
                return false;
            }
        }
        for (var cell : shape.cells()) {
            if (!EmbeddedTemplate.place(level, origin, cell)) {
                return false;
            }
        }
        return true;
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

    /** 人能不能进这一格：没有碰撞，或者只是地毯、雪层这种薄片；水和岩浆不算。 */
    static boolean passable(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (!state.getFluidState().isEmpty()) {
            return false;
        }
        var shape = state.getCollisionShape(level, pos);
        return shape.isEmpty() || shape.max(Direction.Axis.Y) <= THIN;
    }

    /** 能在这一格站住：脚下踩得住（不是栅栏、墙这种跳不上去的），脚和头两格进得去。 */
    static boolean stands(ServerLevel level, BlockPos feet) {
        if (!level.isLoaded(feet) || !passable(level, feet) || !passable(level, feet.above())) {
            return false;
        }
        var below = level.getBlockState(feet.below());
        if (below.is(BlockTags.FENCES) || below.is(BlockTags.WALLS) || below.is(BlockTags.FENCE_GATES)) {
            return false;
        }
        var floor = below.getCollisionShape(level, feet.below());
        var here = level.getBlockState(feet).getCollisionShape(level, feet);
        return !floor.isEmpty() || !here.isEmpty();
    }

    /** 走得到：一步上一格（头顶要空）、往下最多跳三格，budget 是最多看多少格。 */
    static boolean reachable(ServerLevel level, BlockPos start, BlockPos goal, int budget) {
        var seen = new HashSet<BlockPos>();
        var queue = new PriorityQueue<BlockPos>(Comparator.comparingDouble(goal::distSqr));
        queue.add(start);
        seen.add(start);
        while (!queue.isEmpty() && seen.size() < budget) {
            var pos = queue.remove();
            if (pos.equals(goal)) {
                return true;
            }
            for (var direction : Direction.Plane.HORIZONTAL) {
                var adjacent = pos.relative(direction);
                for (int dy = STEP_UP; dy >= -DROP; dy--) {
                    var next = adjacent.above(dy);
                    if (!stands(level, next)) {
                        continue;
                    }
                    if (dy > 0 && !passable(level, pos.above(2))) {
                        break;
                    }
                    boolean clear = true;
                    for (int y = dy + 1; y <= 1 && clear; y++) {
                        clear = passable(level, adjacent.above(y));
                    }
                    if (clear && seen.add(next)) {
                        queue.add(next);
                    }
                    break;
                }
            }
        }
        return false;
    }
}
