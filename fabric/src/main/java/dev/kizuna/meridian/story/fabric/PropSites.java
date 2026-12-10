package dev.kizuna.meridian.story.fabric;

import java.util.Comparator;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * 常驻的用户建筑（药崖、传功山洞、玄阴古庙）：嵌进地形，只落在没生成过的新地上（{@link FreshGround}）。
 * 从玩家视距外往外找，每刻推一步：候选先预查、过了才申请加载票，等区块备好再量；量够几块取整地改动最少的，
 * 当刻整地落成、登记。另有落脚、寻路的检查，地毯、矮草、花这类不挡人。
 */
final class PropSites {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    /** 一步最多上一格；往下最多跳三格。 */
    private static final int STEP_UP = 1;
    private static final int DROP = 3;
    /** 地毯、雪层这种薄片算能站进去的格。 */
    private static final double THIN = 2.0 / 16;

    private PropSites() { }

    /** 选址圈每轮的候选数。 */
    private static final int PER_ROUND = 12;
    /** 量到这么多块能用的地，取整地改动最少的一块。 */
    private static final int PICK = 3;
    /** 选址圈从视距外几个区块起。 */
    private static final int BEYOND_VIEW = 2;
    private static final int BAND = 96;
    /** 选址圈从哪里起：玩家视距外两个区块（视距里的地都已生成，不是新地）。 */
    static int frontier(ServerLevel level) {
        return (level.getServer().getPlayerList().getViewDistance() + BEYOND_VIEW) * 16;
    }

    /** 从 player 朝向那一半起，往外找新地；找到就当刻整地落成、登记，再调 built。已在选时返回假。 */
    static boolean commission(ServerPlayer player, Identifier id, String prefix, int limit, Consumer<BlockPos> built) {
        var level = player.level();
        if (FreshGround.working(level, prefix) || Paving.busyPrefix(level, prefix)) {
            return false;
        }
        var shape = EmbeddedTemplate.of(level, id);
        int near = frontier(level) + Math.max(shape.width, shape.depth) / 2 + FreshGround.MARGIN;
        var rings = new FreshGround.Rings(player.blockPosition(), near, near + BAND, PER_ROUND, heading(player));
        var scout = new FreshGround.Scout<EmbeddedTemplate.Plot>(rings, level.getSeed() ^ id.hashCode(),
                center -> footprint(shape, corner(shape, center)),
                center -> {
                    var corner = corner(shape, center);
                    return shape.survey(level, corner.getX(), corner.getZ(), limit) instanceof EmbeddedTemplate.Plot plot
                            ? Optional.of(plot) : Optional.empty();
                }, EmbeddedTemplate.Plot::earthwork, PICK);
        return FreshGround.start(level, prefix, scout, plot -> stage(level, id, prefix, plot.origin(), built));
    }

    /**
     * 定了址：登记成施工中，排进铺设队按时间限一刻一刻铺，铺完登记成已建成、调 built。
     * 重开世界时没铺完的由 {@link #resume} 接着铺（整地、落格都能重做）。
     */
    static void stage(ServerLevel level, Identifier id, String prefix, BlockPos origin, Consumer<BlockPos> built) {
        var shape = EmbeddedTemplate.of(level, id);
        var box = footprint(shape, origin);
        String claim = prefix + "/" + origin.asLong();
        var fresh = FreshGround.get(level);
        fresh.begin(claim, box);
        var job = new Build(shape, origin, box);
        Paving.submit(level, claim, job, () -> {
            if (job.failed()) {
                fresh.release(claim);
                LOGGER.info("{} 在 {} 整地时碰到方块实体，没落成", id, origin.toShortString());
            } else {
                fresh.built(claim, box);
                built.accept(origin);
            }
        });
    }

    /** 分刻落成的活：先整地（一列查一次表）再落模板格；碰到方块实体就停下，算没落成。 */
    static final class Build implements Paving.Job {
        private final EmbeddedTemplate shape;
        private final BlockPos origin;
        private int cursor;
        private boolean failed;

        private final Groundwork.TreeSweep sweep;
        private Paving.Job apron;
        /** 落格时顺手记下的占格（世界坐标）和门。 */
        private final it.unimi.dsi.fastutil.longs.LongOpenHashSet own = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        private final java.util.ArrayList<Groundwork.Door> doors = new java.util.ArrayList<>();

        Build(EmbeddedTemplate shape, BlockPos origin, net.minecraft.world.level.levelgen.structure.BoundingBox box) {
            this.shape = shape;
            this.origin = origin;
            this.sweep = new Groundwork.TreeSweep(box, GroundSettings.current().treeMargin());
            this.area = box.inflatedBy(GroundSettings.current().treeMargin() + GroundSettings.current().apronDepth()
                    + GroundSettings.current().edgeBlend() + 1, 0, GroundSettings.current().treeMargin()
                    + GroundSettings.current().apronDepth() + GroundSettings.current().edgeBlend() + 1);
        }

        private final net.minecraft.world.level.levelgen.structure.BoundingBox area;

        boolean failed() {
            return failed;
        }

        @Override
        public boolean step(ServerLevel level, Paving.Lease lease) {
            if (!Paving.ready(level, area)) {
                return false;
            }
            if (!sweep.step(level, lease)) {
                return false;
            }
            var columns = shape.columns();
            var cells = shape.cells();
            int total = columns.size() + cells.size();
            while (cursor < total) {
                if (lease.expired() && (cursor <= columns.size()
                        || !Paving.holds(cells.get(cursor - columns.size() - 1), cells.get(cursor - columns.size())))) {
                    return false;
                }
                boolean done = cursor < columns.size() ? shape.grade(level, origin, columns.get(cursor))
                        : EmbeddedTemplate.place(level, origin, cells.get(cursor - columns.size()));
                if (!done) {
                    failed = true;
                    return true;
                }
                if (cursor >= columns.size()) {
                    // 边落边记占格、认门，落完不再整份扫一遍（同客栈，12-09 终测那一遍 6.6 ms）。
                    var cell = cells.get(cursor - columns.size());
                    var at = origin.offset(cell.pos());
                    own.add(at.asLong());
                    var door = Groundwork.door(at, cell.state(), origin.offset(shape.width / 2, 0, shape.depth / 2));
                    if (door != null) {
                        doors.add(door);
                    }
                }
                cursor++;
            }
            if (apron == null) {
                apron = new Groundwork.Aprons(doors, own);
            }
            return apron.step(level, lease);
        }
    }

    /** 重开世界后施工中的登记：键的前缀对得上的，接着铺。 */
    private static final java.util.Map<String, Resumer> RESUMERS = new java.util.HashMap<>();

    private record Resumer(Identifier id, BiConsumer<ServerLevel, BlockPos> built) { }

    /** 登记一类一次落成的建筑怎么接着铺：前缀、模板、铺完以后登记进各自存档。 */
    static void resumeWith(String prefix, Identifier id, BiConsumer<ServerLevel, BlockPos> built) {
        RESUMERS.put(prefix, new Resumer(id, built));
    }

    static void resume(MinecraftServer server) {
        var level = server.overworld();
        var fresh = FreshGround.get(level);
        for (var entry : fresh.building()) {
            int slash = entry.getKey().indexOf('/');
            var resumer = slash < 0 ? null : RESUMERS.get(entry.getKey().substring(0, slash));
            if (resumer == null || Paving.busy(level, entry.getKey())) {
                continue;
            }
            var origin = BlockPos.of(Long.parseLong(entry.getKey().substring(slash + 1)));
            LOGGER.info("{} 上次没铺完，接着铺", entry.getKey());
            stage(level, resumer.id(), entry.getKey().substring(0, slash), origin, at -> resumer.built().accept(level, at));
        }
    }

    /** 玩家朝向（弧度，按 cos/sin 对 x/z）：原版偏航南 0、西 90。 */
    static double heading(ServerPlayer player) {
        double yaw = Math.toRadians(player.getYRot());
        return Math.atan2(Math.cos(yaw), -Math.sin(yaw));
    }

    /** 候选点当占地中心，模板西北角。 */
    private static BlockPos corner(EmbeddedTemplate shape, BlockPos center) {
        return new BlockPos(center.getX() - shape.width / 2, center.getY(), center.getZ() - shape.depth / 2);
    }

    /** 西北角在 corner 的模板连坡脚的占地（高度不看）。 */
    static BoundingBox footprint(EmbeddedTemplate shape, BlockPos corner) {
        int skirt = EmbeddedTemplate.SKIRT;
        return new BoundingBox(corner.getX() - skirt, 0, corner.getZ() - skirt, corner.getX() + shape.width + skirt - 1,
                0, corner.getZ() + shape.depth + skirt - 1);
    }

    static BoundingBox footprint(ServerLevel level, Identifier id, BlockPos corner) {
        return footprint(EmbeddedTemplate.of(level, id), corner);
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
