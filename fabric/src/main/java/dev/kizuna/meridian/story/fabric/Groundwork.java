package dev.kizuna.meridian.story.fabric;

import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * 剧情建筑落地前后的整地小活：占地四周的树整棵清掉、门前清出能走的地面（用户 12-03）。
 * 都是 {@link Paving.Job}，一列一查表，按时间限分刻做；范围、圈数在 {@link GroundSettings}。
 */
final class Groundwork {
    /** 往下找树根最多看这么多格：树冠加树干不会比这高。 */
    private static final int TREE_DEPTH = 48;
    /** 一棵树最多清这么多格，防止连成一片的林子一次清掉一座山。 */
    private static final int TREE_CAP = 4096;
    /** 清树外圈边上的树，树冠、枝干再往外最多伸这么多格：备区块时把这一圈也备上，免得砍一半。 */
    private static final int TREE_SPAN = 8;
    /**
     * 不做邻格形状更新（UPDATE_KNOWN_SHAPE）：砍树顺着树能走出已备好的范围，边上那一格的邻格可能在没载入的区块里，
     * 形状更新去读它就会当场生成区块，卡住这一刻。
     */
    private static final int CLEAR_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_KNOWN_SHAPE
            | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS;

    private Groundwork() { }

    /** 一座建筑连清树带门前整地要备好区块的范围：占地外扩清树圈，再加上树伸出去的几格或门前、接坡那几格，取远的。 */
    static BoundingBox hold(BoundingBox footprint) {
        var settings = GroundSettings.current();
        int reach = settings.treeMargin() + Math.max(TREE_SPAN, settings.apronDepth() + settings.edgeBlend() + 1);
        return footprint.inflatedBy(reach, 0, reach);
    }

    /** 砍 area 里的树以前，连树冠能伸到的那一圈也备好了没有；没备好就申请，等它载入。少了这一圈，跨区块的树会留下半边树冠。 */
    static boolean ready(ServerLevel level, BoundingBox area) {
        return Paving.ready(level, area.inflatedBy(TREE_SPAN, 0, TREE_SPAN));
    }

    /**
     * 占地外扩 margin 格以内碰到的树整棵砍掉，一棵也不留半截。
     * 从每列最上面往下找树：原木连着的树干和枝（26 邻）加上砍完就连不到别的原木的天然树叶，一并清；
     * 树叶只清不持久的（自然长的），玩家放的和模板自带的都不动；冠上的雪、挂着的藤蔓这类没了着落的一起清。树伸进没载入的区块的那部分不算；
     * 找全以后才卸载的，申请载回、这一刻停手等着，不在主线程上同步载回。
     */
    static final class TreeSweep implements Paving.Job {
        private final BoundingBox area;
        private final int width;
        private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        private int cursor;
        /** 找到的一整棵树还没清完的格子：一格一查租期，一棵大树也分刻清（12-05 实测客栈一刻 145 ms CPU）。 */
        private final it.unimi.dsi.fastutil.longs.LongArrayList pending = new it.unimi.dsi.fastutil.longs.LongArrayList();
        /** 正在找全的那棵树。 */
        private Feller feller;
        /** 不许动的格子（已经落好的模板格）：砍树顺着原木走到这里就停，不把模板里的木柱当树砍。 */
        private final LongOpenHashSet keep;

        TreeSweep(BoundingBox footprint, int margin) {
            this(footprint, margin, new LongOpenHashSet());
        }

        /** keep 里的格子不动；不用 lambda：这里在主线程上构造，头一回连 lambda 就是几毫秒（12-07 实测 8.9 ms）。 */
        TreeSweep(BoundingBox footprint, int margin, LongOpenHashSet keep) {
            this.keep = keep;
            this.area = new BoundingBox(footprint.minX() - margin, footprint.minY(), footprint.minZ() - margin,
                    footprint.maxX() + margin, footprint.maxY(), footprint.maxZ() + margin);
            this.width = area.getXSpan();
        }

        @Override
        public boolean step(ServerLevel level, Paving.Lease lease) {
            while (!done()) {
                if (lease.expired() || !advance(level)) {
                    return false;
                }
            }
            return true;
        }

        /** 不限时一口气砍完（调试和测试里当场放完一件时用）；卸载了的区块当场载回。 */
        void finish(ServerLevel level) {
            while (!done()) {
                if (!advance(level)) {
                    level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
                }
            }
        }

        boolean done() {
            return cursor >= width * area.getZSpan() && pending.isEmpty() && feller == null;
        }

        /** 做一小件；下一格的区块卸载了、得等它载回来时返回假，pos 停在那一格上。 */
        boolean advance(ServerLevel level) {
            if (!pending.isEmpty()) {
                long at = pending.getLong(pending.size() - 1);
                pos.set(at);
                if (!Paving.loaded(level, pos.getX() >> 4, pos.getZ() >> 4)) {
                    FreshGround.request(level, new BoundingBox(pos));
                    return false;
                }
                pending.removeLong(pending.size() - 1);
                var state = level.getBlockState(pos);
                boolean tree = state.is(BlockTags.LOGS) || natural(state);
                if (!keep.contains(at) && (tree && level.getBlockEntity(pos) == null || !tree && loose(level, pos, state))) {
                    Paving.place(level, pos, Blocks.AIR.defaultBlockState(), CLEAR_FLAGS);
                    // 靠着这一格的东西再看一遍：冠上的雪、枝上的藤蔓、树干上的蜂巢，最后一处着落没了就跟着清。
                    for (var side : Direction.values()) {
                        long next = BlockPos.offset(at, side);
                        if (!keep.contains(next) && Paving.loaded(level, BlockPos.getX(next) >> 4, BlockPos.getZ(next) >> 4)
                                && hangs(level.getBlockState(pos.set(next)))) {
                            pending.add(next);
                        }
                    }
                }
                return true;
            }
            if (feller != null) {
                if (feller.advance(level)) {
                    pending.addAll(feller.removed());
                    feller = null;
                }
                return true;
            }
            var tree = findTree(level, area.minX() + cursor % width, area.minZ() + cursor / width, keep);
            if (tree == null) {
                cursor++;
            } else {
                // 这一列清完再看一遍：底下可能还压着别的树。
                feller = new Feller(level, tree, keep);
            }
            return true;
        }
    }

    /** 树以外、可能挂在树上的东西；土石、水和空气不算。 */
    private static boolean hangs(BlockState state) {
        return !state.isAir() && state.getFluidState().isEmpty() && !state.is(BlockTags.LOGS) && !natural(state)
                && (state.is(Blocks.BEE_NEST) || !state.isSolidRender());
    }

    /** 没了着落：雪底下空了、藤蔓四面没得攀、蜂巢不再贴着原木。四邻有没载入的就当它还有。 */
    private static boolean loose(ServerLevel level, BlockPos at, BlockState state) {
        if (!hangs(state)) {
            return false;
        }
        boolean nest = state.is(Blocks.BEE_NEST);
        for (var side : Direction.values()) {
            var near = at.relative(side);
            if (!Paving.loaded(level, near.getX() >> 4, near.getZ() >> 4)
                    || nest && level.getBlockState(near).is(BlockTags.LOGS)) {
                return false;
            }
        }
        return nest || level.getBlockEntity(at) == null && !state.canSurvive(level, at);
    }

    /** 这一列从上往下第一格树（原木或天然树叶）；雪层、藤蔓这类盖在树上的跳过去，先碰到别的实心或水就没有。 */
    private static BlockPos findTree(ServerLevel level, int x, int z, LongOpenHashSet keep) {
        if (!Paving.loaded(level, x >> 4, z >> 4)) {
            return null;
        }
        var pos = new BlockPos.MutableBlockPos();
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        for (int y = top; y > Math.max(level.getMinY(), top - TREE_DEPTH); y--) {
            var state = level.getBlockState(pos.set(x, y, z));
            if (keep.contains(pos.asLong())) {
                return null;
            }
            if (state.is(BlockTags.LOGS) || natural(state)) {
                return pos.immutable();
            } else if (!state.isAir() && !(state.canBeReplaced() && state.getFluidState().isEmpty())) {
                return null;
            }
        }
        return null;
    }

    /** 自然长的树叶：不持久。 */
    static boolean natural(BlockState state) {
        return state.is(BlockTags.LEAVES) && state.hasProperty(LeavesBlock.PERSISTENT) && !state.getValue(LeavesBlock.PERSISTENT);
    }

    /**
     * 一棵树分步找全，不动世界：每推一步只看一格的邻格。连成片的林子一次找全要一刻几十毫秒
     * （12-06 实测客栈一步 89 ms CPU），所以和清格子一样一步一查租期。
     * 从树叶起：顺 distance 往小走到原木；原木 26 邻连成树干和枝；再往外把连不到别的原木的树叶一并算上。
     * 找不到原木的一团树叶只清走过的那些；起点读出来什么都不是时也把它算进去，防死循环。
     */
    static final class Feller {
        private final long start;
        private final LongOpenHashSet removed = new LongOpenHashSet();
        private final LongOpenHashSet seen = new LongOpenHashSet();
        private final LongArrayFIFOQueue loose = new LongArrayFIFOQueue();
        private final LongArrayFIFOQueue logs = new LongArrayFIFOQueue();
        private final LongArrayFIFOQueue crown = new LongArrayFIFOQueue();
        /** 树干已经找全，砍掉的格子都进了 crown。 */
        private boolean trunkDone;
        private final LongOpenHashSet keep;

        Feller(ServerLevel level, BlockPos at, LongOpenHashSet keep) {
            this.keep = keep;
            start = at.asLong();
            var first = level.getBlockState(at);
            if (first.is(BlockTags.LOGS)) {
                removed.add(start);
                logs.enqueue(start);
            } else if (natural(first)) {
                seen.add(start);
                loose.enqueue(start);
            }
        }

        /** 推一小步；找全了返回真。 */
        boolean advance(ServerLevel level) {
            if (removed.size() >= TREE_CAP) {
                return true;
            }
            if (!loose.isEmpty() && seen.size() < TREE_CAP) {
                long at = loose.dequeueLong();
                removed.add(at);
                int distance = distanceOf(level, at);
                for (var side : Direction.values()) {
                    long next = BlockPos.offset(at, side);
                    if (seen.contains(next) || keep.contains(next) || !loaded(level, next)) {
                        continue;
                    }
                    var state = level.getBlockState(BlockPos.of(next));
                    if (state.is(BlockTags.LOGS)) {
                        if (removed.add(next)) {
                            logs.enqueue(next);
                        }
                    } else if (natural(state) && state.getValue(LeavesBlock.DISTANCE) <= distance) {
                        seen.add(next);
                        loose.enqueue(next);
                    }
                }
                return false;
            }
            loose.clear();
            if (!logs.isEmpty()) {
                long at = logs.dequeueLong();
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            long next = BlockPos.offset(at, dx, dy, dz);
                            if (!removed.contains(next) && !keep.contains(next) && loaded(level, next)
                                    && level.getBlockState(BlockPos.of(next)).is(BlockTags.LOGS)) {
                                removed.add(next);
                                logs.enqueue(next);
                            }
                        }
                    }
                }
                return false;
            }
            if (!trunkDone) {
                // 树干找全了：砍掉的原木和上面走过的树叶，每一格的六个邻格都要查还连不连得住。
                trunkDone = true;
                for (long at : removed) {
                    crown.enqueue(at);
                }
                return false;
            }
            if (!crown.isEmpty()) {
                long at = crown.dequeueLong();
                for (var side : Direction.values()) {
                    long next = BlockPos.offset(at, side);
                    if (removed.contains(next) || keep.contains(next) || !loaded(level, next)) {
                        continue;
                    }
                    var state = level.getBlockState(BlockPos.of(next));
                    if (natural(state) && !held(level, next, state.getValue(LeavesBlock.DISTANCE))) {
                        removed.add(next);
                        crown.enqueue(next);
                    }
                }
                return false;
            }
            if (removed.isEmpty()) {
                removed.add(start);
            }
            return true;
        }

        /**
         * 这格树叶还连得住：有一格留下的邻格 distance 比它小（原木算 0）。每格都往小走，走得到头就一定到了留下的原木。
         * 不按「比砍掉的那格正好大一」认：两棵树冠叠着时，distance 只在各自生成那会儿算，邻格能差两级，那样认会漏下几格浮叶。
         * 没载入的邻格当它连得住。
         */
        private boolean held(ServerLevel level, long leaf, int distance) {
            for (var side : Direction.values()) {
                long next = BlockPos.offset(leaf, side);
                if (removed.contains(next) || keep.contains(next)) {
                    continue;
                }
                if (!loaded(level, next)) {
                    return true;
                }
                var state = level.getBlockState(BlockPos.of(next));
                if (state.is(BlockTags.LOGS) || natural(state) && state.getValue(LeavesBlock.DISTANCE) < distance) {
                    return true;
                }
            }
            return false;
        }

        LongOpenHashSet removed() {
            return removed;
        }

        private static boolean loaded(ServerLevel level, long at) {
            return Paving.loaded(level, BlockPos.getX(at) >> 4, BlockPos.getZ(at) >> 4);
        }
    }

    /** 原木算 0，树叶读它的 distance。 */
    private static int distanceOf(ServerLevel level, long at) {
        var state = level.getBlockState(BlockPos.of(at));
        return natural(state) ? state.getValue(LeavesBlock.DISTANCE) : 0;
    }

    // ---- 门前 ----

    /** 一处入口：脚站的那一格（门的下半格）和朝外的方向。 */
    record Door(BlockPos feet, Direction out) { }

    /**
     * 模板里的门（下半格）：朝外取门板前后两侧里背离建筑中心的那一侧。cells 是已换成世界坐标、转好方向的格子，
     * center 是建筑占地中心。
     */
    static List<Door> doors(Iterable<? extends Map.Entry<BlockPos, BlockState>> cells, BlockPos center) {
        var found = new ArrayList<Door>();
        for (var cell : cells) {
            var door = door(cell.getKey(), cell.getValue(), center);
            if (door != null) {
                found.add(door);
            }
        }
        return found;
    }

    /** 单格版的 {@link #doors}：这一格是门的下半格就给出入口，不是给 null。分刻落格时边落边认门用。 */
    static Door door(BlockPos at, BlockState state, BlockPos center) {
        if (!(state.getBlock() instanceof DoorBlock) || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER) {
            return null;
        }
        var facing = state.getValue(DoorBlock.FACING);
        int away = (at.getX() - center.getX()) * facing.getStepX() + (at.getZ() - center.getZ()) * facing.getStepZ();
        return new Door(at.immutable(), away >= 0 ? facing : facing.getOpposite());
    }

    /**
     * 门前清出能走的地面：门外 apron_depth 格、两侧各 apron_half_width 格，脚底和头上两格清空，
     * 地面削平或垫平到门槛那一层，再往外 edge_blend 格渐渐接回原地面。模板自己的格子（门廊、台阶）不动。
     * own 是模板占的格子（世界坐标），doors 是各处入口。
     */
    static final class Aprons implements Paving.Job {
        private final List<Door> doors;
        private final LongOpenHashSet own;
        private int index;
        /**
         * 门前那条地上的树先整棵砍掉：门前削地一直削到门外 apron_depth + edge_blend 格，比清树的外圈远，
         * 不先砍就会把那几格里的树干或树冠削掉一截，剩下半截树、浮着的树叶（12-07 客栈审计半截树 19）。
         */
        private final List<TreeSweep> sweeps = new ArrayList<>();

        Aprons(List<Door> doors, LongOpenHashSet own) {
            this.doors = doors;
            this.own = own;
            var settings = GroundSettings.current();
            int reach = settings.apronDepth() + settings.edgeBlend();
            for (var door : doors) {
                var side = door.out().getClockWise();
                var near = door.feet().relative(door.out(), 1).relative(side, -settings.apronHalfWidth());
                var far = door.feet().relative(door.out(), reach).relative(side, settings.apronHalfWidth());
                sweeps.add(new TreeSweep(BoundingBox.fromCorners(near, far), 0, own));
            }
        }

        @Override
        public boolean step(ServerLevel level, Paving.Lease lease) {
            while (!sweeps.isEmpty()) {
                if (!sweeps.getFirst().step(level, lease)) {
                    return false;
                }
                sweeps.removeFirst();
            }
            var settings = GroundSettings.current();
            int reach = settings.apronDepth() + settings.edgeBlend();
            int width = 2 * settings.apronHalfWidth() + 1;
            int per = reach * width;
            while (index < doors.size() * per) {
                if (lease.expired()) {
                    return false;
                }
                var door = doors.get(index / per);
                int cell = index % per;
                int along = 1 + cell / width;
                int across = cell % width - settings.apronHalfWidth();
                var spot = door.feet().relative(door.out(), along).relative(door.out().getClockWise(), across);
                int floor = door.feet().getY() - 1;
                if (along <= settings.apronDepth()) {
                    shape(level, spot.getX(), spot.getZ(), floor, own, true);
                } else {
                    // 接坡：往外每远一格，向原地面靠近 1/(blend + 1)。
                    int natural = EmbeddedTemplate.ground(level, spot.getX(), spot.getZ());
                    int step = along - settings.apronDepth();
                    int target = floor + Math.round((natural - floor) * (float) step / (settings.edgeBlend() + 1));
                    shape(level, spot.getX(), spot.getZ(), target, own, false);
                }
                index++;
            }
            return true;
        }
    }

    /**
     * 把一列整到地面高度 floor（地面那一格的 y）：高了的削到 floor（连上面的树、草一起），低了的垫到 floor；
     * 新地面沿用这一列原来的地皮，原来露石头的不换。headroom 为真时再把头上两格清空（门前要能走进去）。
     * 模板自己的格子和带方块实体的格子不动。
     */
    static void shape(ServerLevel level, int x, int z, int floor, LongOpenHashSet own, boolean headroom) {
        if (!Paving.loaded(level, x >> 4, z >> 4)) {
            return;
        }
        var pos = new BlockPos.MutableBlockPos();
        int natural = EmbeddedTemplate.ground(level, x, z);
        var skin = level.getBlockState(pos.set(x, natural, z));
        if (own.contains(pos.asLong()) || !skin.isCollisionShapeFullBlock(level, pos)) {
            return;
        }
        if (natural > floor) {
            int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
            for (int y = top; y > floor; y--) {
                remove(level, pos.set(x, y, z), own);
            }
        } else if (headroom) {
            for (int y = floor + 1; y <= floor + 2; y++) {
                remove(level, pos.set(x, y, z), own);
            }
        }
        var soil = skin.is(Blocks.GRASS_BLOCK) || skin.is(Blocks.PODZOL) || skin.is(Blocks.MYCELIUM)
                ? Blocks.DIRT.defaultBlockState() : skin;
        for (int y = natural + 1; y < floor; y++) {
            put(level, pos.set(x, y, z), soil, own);
        }
        if (floor != natural && !skin.is(BlockTags.BASE_STONE_OVERWORLD)) {
            put(level, pos.set(x, floor, z), skin, own);
        }
    }

    private static void remove(ServerLevel level, BlockPos pos, LongOpenHashSet own) {
        if (!own.contains(pos.asLong()) && !level.getBlockState(pos).isAir() && level.getBlockEntity(pos) == null) {
            Paving.place(level, pos, Blocks.AIR.defaultBlockState(), CLEAR_FLAGS);
        }
    }

    private static void put(ServerLevel level, BlockPos pos, BlockState state, LongOpenHashSet own) {
        if (!own.contains(pos.asLong()) && level.getBlockEntity(pos) == null) {
            Paving.place(level, pos, state, CLEAR_FLAGS);
        }
    }
}
