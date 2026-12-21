package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.PoiTypeTags;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.storage.TagValueInput;

/**
 * 江湖布局里一件建筑的落地：模板按区块分好，哪一块区块已经载入就铺哪一块，每刻只做有限的活。
 * 先整地再落模板：占地里模板最低的实心格以下用泥土垫实（最多垫 {@link #FILL} 格），模板顶以上的山石树木削平；
 * 模板整列都空的地方不动原地形。占地外留一圈缓坡，从模板地面那一层渐渐接回原地形。
 * 方块按搭好时的形状落下，不按邻格重算（不牵出邻区块）；方块实体的内容照模板装上。
 * 模板里的钟、床、工作方块放下以后要撤掉它们的村庄兴趣点（{@link #sweep}），免得据点被剧情当成村子、钟被当成村钟。
 */
final class JianghuBuild {
    static final int FILL = 32;
    private static final int COLUMNS = 256;
    private static final int NONE = Integer.MIN_VALUE;
    // 不调方块自己的 onPlace（UPDATE_SKIP_ON_PLACE）：模板里的状态已经是成品，用不着它再算；
    // 12-08 江湖复测里一格书架的 onPlace 顺着书架链读邻格、当场生成隔壁区块，单刻 4 s CPU、31 s 墙钟。
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS;
    private final StructureTemplate template;
    private final List<StructureTemplate.StructureBlockInfo> blocks;
    private final BlockPos origin;
    private final Rotation rotation;
    private final BoundingBox box;
    private final int surface;
    private final int apron;
    private final Long2ObjectOpenHashMap<IntArrayList> byChunk = new Long2ObjectOpenHashMap<>();
    private final Long2IntOpenHashMap lowest = new Long2IntOpenHashMap();
    private final List<BlockPos> villagers = new ArrayList<>();
    /** 模板实心格的世界坐标：砍树时不许顺着原木砍进模板里的木柱、木梁。 */
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet own = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    private final Mode mode;
    private final int columns;

    /** 怎么落：据点（先整地、整列空的不落空气）；整块照模板落（不整地，空气也落）；叠上去（只落实心，空气和水不落）。 */
    enum Mode { SITE, WHOLE, OVERLAY }

    private JianghuBuild(StructureTemplate template, BlockPos origin, Rotation rotation, int ground, int apron) {
        this(template, origin, rotation, ground, apron, Mode.SITE);
    }

    private JianghuBuild(StructureTemplate template, BlockPos origin, Rotation rotation, int ground, int apron,
                         Mode mode) {
        this.mode = mode;
        this.columns = mode == Mode.SITE ? COLUMNS : 0;
        this.template = template;
        this.blocks = ((GraveTemplateAccessor) template).meridianStory$palettes().getFirst().blocks();
        this.origin = origin;
        this.rotation = rotation;
        this.box = JianghuPlan.box(template.getSize(), rotation, origin);
        this.surface = origin.getY() + ground;
        this.apron = apron;
        lowest.defaultReturnValue(NONE);
        for (var info : blocks) {
            if (info.state().isAir() || info.state().is(Blocks.STRUCTURE_VOID)) {
                continue;
            }
            var pos = at(info.pos());
            own.add(pos.asLong());
            lowest.mergeInt(column(pos.getX(), pos.getZ()), pos.getY(), Math::min);
            if (PoiTypes.forState(info.state()).filter(type -> type.is(PoiTypeTags.VILLAGE)).isPresent()) {
                villagers.add(pos);
            }
        }
        for (int i = 0; i < blocks.size(); i++) {
            var state = blocks.get(i).state();
            var pos = at(blocks.get(i).pos());
            // 结构空位不落；据点整列都空的地方，模板里的空气也不落，原地形留着；叠上去的空气和水都不落。
            boolean skip = switch (mode) {
                case SITE -> state.isAir() && !lowest.containsKey(column(pos.getX(), pos.getZ()));
                case WHOLE -> false;
                case OVERLAY -> state.isAir() || state.is(Blocks.WATER);
            };
            if (state.is(Blocks.STRUCTURE_VOID) || skip) {
                continue;
            }
            byChunk.computeIfAbsent(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4), key -> new IntArrayList()).add(i);
        }
        // 每块区块里会长的植物挪到最后，按竖列挨着；一列同一刻落完（见 Paving.holds）。
        for (var list : byChunk.values()) {
            var plain = new IntArrayList();
            var growing = new IntArrayList();
            for (int k = 0; k < list.size(); k++) {
                int index = list.getInt(k);
                (Paving.grows(blocks.get(index).state()) ? growing : plain).add(index);
            }
            // 插入排序：植物格少；不用 lambda，免得头一回在主线程上现生成类。
            for (int k = 1; k < growing.size(); k++) {
                int index = growing.getInt(k);
                int j = k - 1;
                while (j >= 0 && Paving.LAYING.compare(blocks.get(growing.getInt(j)), blocks.get(index)) > 0) {
                    growing.set(j + 1, growing.getInt(j));
                    j--;
                }
                growing.set(j + 1, index);
            }
            list.clear();
            list.addAll(plain);
            list.addAll(growing);
        }
    }

    static JianghuBuild of(ServerLevel level, Identifier id, BlockPos origin, Rotation rotation, int ground, int apron) {
        return of(level.getStructureManager(), id, origin, rotation, ground, apron);
    }

    /** 不整地、只按区块落模板格（清江渡用）。 */
    static JianghuBuild cells(StructureTemplateManager manager, Identifier id, BlockPos origin, Rotation rotation,
                              Mode mode) {
        return new JianghuBuild(manager.get(id).orElseThrow(), origin, rotation, 0, 0, mode);
    }

    /** 读模板、按区块分好活。原版生成结构时也在生成线程里读模板，可以丢到后台做，免得大据点头一刻卡一下。 */
    static JianghuBuild of(StructureTemplateManager manager, Identifier id, BlockPos origin, Rotation rotation,
                           int ground, int apron) {
        return new JianghuBuild(manager.get(id).orElseThrow(), origin, rotation, ground, apron);
    }

    /** 模板里每一格落在世界里的位置和（转好的）方块；结构空位不算。摸底审计用。 */
    List<java.util.Map.Entry<BlockPos, BlockState>> placedCells() {
        var list = new ArrayList<java.util.Map.Entry<BlockPos, BlockState>>();
        for (var info : blocks) {
            if (!info.state().is(Blocks.STRUCTURE_VOID)) {
                list.add(java.util.Map.entry(at(info.pos()), info.state().mirror(Mirror.NONE).rotate(rotation)));
            }
        }
        return list;
    }

    Vec3i size() {
        return template.getSize();
    }

    BoundingBox box() {
        return box;
    }

    BlockPos at(BlockPos local) {
        return origin.offset(StructureTemplate.transform(local, Mirror.NONE, rotation, BlockPos.ZERO));
    }

    /** 模板实心格（世界坐标），只读。 */
    it.unimi.dsi.fastutil.longs.LongOpenHashSet own() {
        return own;
    }

    /**
     * 这一块区块里要先砍树的范围：占地连整地外沿和这块区块的交集；只有据点（先整地的）有，别的给空。
     * 整地会把占地和外沿各列削到地面，不先整棵砍掉，削剩的树干、树冠就成了半截树、浮叶（12-09 江湖审计每处 16–27 棵）。
     */
    java.util.Optional<BoundingBox> trees(long chunk) {
        if (mode != Mode.SITE) {
            return java.util.Optional.empty();
        }
        var pos = new ChunkPos(ChunkPos.getX(chunk), ChunkPos.getZ(chunk));
        int minX = Math.max(pos.getMinBlockX(), box.minX() - apron);
        int maxX = Math.min(pos.getMaxBlockX(), box.maxX() + apron);
        int minZ = Math.max(pos.getMinBlockZ(), box.minZ() - apron);
        int maxZ = Math.min(pos.getMaxBlockZ(), box.maxZ() + apron);
        if (minX > maxX || minZ > maxZ) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new BoundingBox(minX, box.minY(), minZ, maxX, box.maxY(), maxZ));
    }

    /** 这一块区块里会动到的那一片（占地连整地外沿）；有人站在里面就先请到场外。 */
    void clearPlayers(ServerLevel level, long chunk) {
        trees(chunk).ifPresent(area -> StandAside.clear(level, area, box.inflatedBy(apron, 0, apron)));
    }

    /** 每块区块开头整地的那几件（每列一件）；叠上去、整块落的没有。 */
    int columns() {
        return columns;
    }

    /** 这一块区块的活：先整 256 列地，再落模板格。 */
    int work(long chunk) {
        var cells = byChunk.get(chunk);
        return columns + (cells == null ? 0 : cells.size());
    }

    /** 在这一块区块里从第 from 件活做起，做到 to（不含）为止。区块要已经载入。 */
    void step(ServerLevel level, long chunk, int from, int to) {
        var pos = new ChunkPos(ChunkPos.getX(chunk), ChunkPos.getZ(chunk));
        var cells = byChunk.get(chunk);
        for (int i = from; i < to; i++) {
            if (i < columns) {
                grade(level, pos.getMinBlockX() + (i & 15), pos.getMinBlockZ() + (i >> 4));
            } else {
                place(level, blocks.get(cells.getInt(i - columns)));
            }
        }
    }

    /**
     * 同 {@link #step(ServerLevel, long, int, int)}，但按时间限：每做完一件查一次租期，到时就停，返回下一件从哪接着做。
     * 做到 to 返回 to。
     */
    int step(ServerLevel level, long chunk, int from, int to, Paving.Lease lease) {
        var pos = new ChunkPos(ChunkPos.getX(chunk), ChunkPos.getZ(chunk));
        var cells = byChunk.get(chunk);
        for (int i = from; i < to; i++) {
            if (lease.expired() && (i <= columns
                    || !Paving.holds(blocks.get(cells.getInt(i - columns - 1)), blocks.get(cells.getInt(i - columns))))) {
                return i;
            }
            if (i < columns) {
                grade(level, pos.getMinBlockX() + (i & 15), pos.getMinBlockZ() + (i >> 4));
            } else {
                place(level, blocks.get(cells.getInt(i - columns)));
            }
        }
        return to;
    }

    private static long column(int x, int z) {
        return (long) x << 32 | z & 0xFFFFFFFFL;
    }

    private void grade(ServerLevel level, int x, int z) {
        int low = lowest.get(column(x, z));
        if (low != NONE) {
            cut(level, x, z, box.maxY());
            fill(level, x, z, low - 1, low - 1 - FILL);
            return;
        }
        // 占地框里整列没有模板格的地方（院子、缺角）按地面高整平（outside 记 0），不留原地形的土包和坑：
        // 12-09 江湖审计 mingting_hui 边缘高出 8 格、陡边 143/480，外沿 6 圈按比例接坡出不来这么陡。
        int outside = Math.max(0, Math.max(Math.max(box.minX() - x, x - box.maxX()), Math.max(box.minZ() - z, z - box.maxZ())));
        if (outside > apron) {
            return;
        }
        int natural = ground(level, x, z);
        int target = surface + Math.round((natural - surface) * (float) outside / (apron + 1));
        if (natural > target) {
            cut(level, x, z, target);
            var top = new BlockPos(x, target, z);
            if (level.getBlockState(top).is(Blocks.DIRT)) {
                Paving.place(level, top, Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
            }
        } else if (natural < target) {
            fill(level, x, z, target - 1, natural);
            var top = new BlockPos(x, target, z);
            if (cover(level.getBlockState(top))) {
                Paving.place(level, top, Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
            }
        }
    }

    /** 这一列 above 以上的东西清空。 */
    private static void cut(ServerLevel level, int x, int z, int above) {
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        var pos = new BlockPos.MutableBlockPos();
        for (int y = top; y > above; y--) {
            pos.set(x, y, z);
            if (!level.getBlockState(pos).isAir()) {
                Paving.place(level, pos, Blocks.AIR.defaultBlockState(), FLAGS);
            }
        }
    }

    /** 从 from 往下到 to（不含）用泥土垫实，碰到实心原地形就停。 */
    private static void fill(ServerLevel level, int x, int z, int from, int to) {
        var pos = new BlockPos.MutableBlockPos();
        for (int y = from; y > to && y > level.getMinY(); y--) {
            pos.set(x, y, z);
            if (!cover(level.getBlockState(pos))) {
                return;
            }
            Paving.place(level, pos, Blocks.DIRT.defaultBlockState(), FLAGS);
        }
    }

    /** 原地形的地面：从最高处往下，跳过空气、水、草木树叶原木，第一格实心的。 */
    static int ground(ServerLevel level, int x, int z) {
        var pos = new BlockPos.MutableBlockPos(x, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z), z);
        while (pos.getY() > level.getMinY() && cover(level.getBlockState(pos))) {
            pos.move(0, -1, 0);
        }
        return pos.getY();
    }

    static boolean cover(BlockState state) {
        return GraveSite.cover(state) || state.canBeReplaced() || !state.getFluidState().isEmpty();
    }

    private void place(ServerLevel level, StructureTemplate.StructureBlockInfo info) {
        var pos = at(info.pos());
        var state = info.state().mirror(Mirror.NONE).rotate(rotation);
        if (info.nbt() == null && level.getBlockState(pos).equals(state)) {
            return;
        }
        // 照原版落模板：落到水源里的、能含水的方块含上水（据点一向不管这个，只清江渡这样落）。
        // 直接改含水的属性一次落下，不走 placeLiquid 那套邻格更新，免得区块边上去载入隔壁区块。
        var waterlogged = net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED;
        if (mode != Mode.SITE && state.hasProperty(waterlogged) && !state.getValue(waterlogged)) {
            var fluid = level.getFluidState(pos);
            if (fluid.is(net.minecraft.tags.FluidTags.WATER) && fluid.isSource()) {
                state = state.setValue(waterlogged, true);
            }
        }
        Paving.place(level, pos, state, FLAGS);
        // 只有带方块实体的方块才去取：原地若残留着世界生成留下的 DUMMY 待建实体，取一下会在主线程当场打两行警告（实测一刻 3 ms）。
        if (info.nbt() != null && state.hasBlockEntity()) {
            var entity = level.getBlockEntity(pos);
            if (entity != null) {
                entity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(),
                        info.nbt()));
                // 不调 setChanged：它读相邻格去通知比较器，邻区块没载入就当场生成、卡住整座服务器（实测单刻 25 秒）；
                // setBlock 已把区块标成待存，数据同刻载入，存盘时一并带走。
                level.sendBlockUpdated(pos, state, state, Block.UPDATE_CLIENTS);
            }
        }
    }

    /**
     * 撤掉模板带进来的村庄兴趣点（钟、床、工作方块）。方块落下时兴趣点是排到下一刻才登记的，所以放完以后隔一刻再撤；
     * 撤过的存档里就没有了，重进世界不会再长出来。所在区块都已载入、都撤完了返回 true。
     */
    boolean sweep(ServerLevel level) {
        boolean all = true;
        for (var pos : villagers) {
            if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) {
                all = false;
                continue;
            }
            var type = level.getPoiManager().getType(pos);
            if (type.isPresent() && type.get().is(PoiTypeTags.VILLAGE)) {
                level.getPoiManager().remove(pos);
            }
        }
        return all;
    }

    List<BlockPos> villagers() {
        return villagers;
    }
}
