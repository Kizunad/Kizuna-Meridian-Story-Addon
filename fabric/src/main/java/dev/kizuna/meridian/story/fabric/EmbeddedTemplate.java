package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.storage.TagValueInput;

/**
 * 自带山体的模板（剑冢、玄阴古庙）：只按山体占地落地，占地外的空气格不落。
 * 占地内削到模板地表、模板底下填实；山脚外一圈坡脚削高填低，离山脚每远一格最多高低 SLOPE 格，
 * 把模板边沿接回天然地面，不留方墩和断壁。模板 y=0 是山脚那一层，落在天然地面上。
 */
final class EmbeddedTemplate {
    /** 山脚外整坡的圈数。 */
    static final int SKIRT = 3;
    /** 坡脚离山脚每远一格，地面可比山脚高或低的格数。 */
    static final int SLOPE = 2;
    /** 单列最多削去或填起的格数（默认），超过就算这块地高差太大。选址可以逐轮放宽。 */
    static final int GRADE_LIMIT = 8;
    /** 整地时一列最多填的格数，留得比任何一轮放宽后的上限都大；真正的上限在量地时已经核过。 */
    private static final int FILL_CAP = 32;
    private static final int STRUCTURE_MARGIN = 3;
    private static final int OUTSIDE = -1;
    // 整地时可以清掉、量地面时跳过的天然覆盖物：草、花、灌木、雪层、树叶、原木和农作物以外的野生植物。
    private static final List<TagKey<Block>> COVER_TAGS = List.of(BlockTags.REPLACEABLE,
            BlockTags.REPLACEABLE_BY_TREES, BlockTags.REPLACEABLE_BY_MUSHROOMS, BlockTags.LOGS, BlockTags.FLOWERS);
    private static final Set<Block> COVER_BLOCKS = Set.of(Blocks.CACTUS, Blocks.SUGAR_CANE, Blocks.BAMBOO,
            Blocks.BAMBOO_SAPLING, Blocks.SWEET_BERRY_BUSH, Blocks.PUMPKIN, Blocks.MELON, Blocks.COCOA,
            Blocks.MOSS_CARPET, Blocks.PALE_HANGING_MOSS, Blocks.MUSHROOM_STEM);
    private static final Map<StructureTemplate, EmbeddedTemplate> CACHE = java.util.Collections.synchronizedMap(new WeakHashMap<>());
    /**
     * 立在地上的模板（药崖、传功山洞）：原作是在平地上从地面往上搭的，四边是直上直下的崖壁。
     * 山脚那一层对齐天然地面，坡脚从地面高度往外接（不从崖顶线往下接，否则崖边要填几十格）；
     * 有悬空部分（崖檐、洞顶外挑）的列不往上填土，檐下照原作留空，地面以上、檐底以下当作山体里面的空气落下去。
     * 剑冢、古庙是嵌坡的山体，照旧。
     */
    private static final Set<Identifier> EMBEDDED = Set.of(Identifier.parse("meridian_story:sword_grave"),
            Identifier.parse("meridian_story:deserted_temple"), Identifier.parse("meridian_story:herb_ledge"),
            Identifier.parse("meridian_story:heritage_cave"));
    private static final Set<Identifier> OVERHANGS = Set.of(Identifier.parse("meridian_story:herb_ledge"),
            Identifier.parse("meridian_story:heritage_cave"));

    final int width;
    final int height;
    final int depth;
    private final int[] top;
    private final int[] bottom;
    /** 整列悬在山脚那一层以上的列（药崖的崖檐、崖边的木桶和灯）：模板在山脚那层没有格子，整地时要补上地皮。 */
    private final boolean[] hung;
    private final List<StructureBlockInfo> cells;
    private final List<Column> columns;
    private final boolean standing;

    /** 选址结果：要么是一块可整的地，要么是不宜的原因。 */
    sealed interface Survey permits Plot, Unfit { }

    /** 可整的地：原点是模板西北角落在山脚那一层，改动格数越少越好。 */
    record Plot(BlockPos origin, int earthwork) implements Survey { }

    record Unfit(String reason) implements Survey { }

    /** 要整的一列，坐标相对模板西北角。占地列 distance 为 0；坡脚列 distance 是离山脚的格数，rim 是最近山脚列的模板地表高。 */
    record Column(int x, int z, int distance, int rim) {
        boolean footprint() {
            return distance == 0;
        }
    }

    private EmbeddedTemplate(StructureTemplate template) {
        this(template, false /* overhang */);
    }

    private EmbeddedTemplate(StructureTemplate template, boolean overhang) {
        standing = overhang;
        var size = template.getSize();
        width = size.getX();
        height = size.getY();
        depth = size.getZ();
        top = new int[width * depth];
        bottom = new int[width * depth];
        hung = new boolean[width * depth];
        Arrays.fill(top, OUTSIDE);
        Arrays.fill(bottom, Integer.MAX_VALUE);
        var all = ((GraveTemplateAccessor) template).meridianStory$palettes().getFirst().blocks();
        for (var cell : all) {
            if (!cell.state().isAir()) {
                int index = index(cell.pos().getX(), cell.pos().getZ());
                top[index] = Math.max(top[index], cell.pos().getY());
                bottom[index] = Math.min(bottom[index], cell.pos().getY());
            }
        }
        if (overhang) {
            for (int index = 0; index < bottom.length; index++) {
                if (top[index] != OUTSIDE) {
                    hung[index] = bottom[index] > 0;
                    bottom[index] = 0;
                }
            }
        }
        // 只落实心格和山体里面的空气格（墓室、门洞、殿内），山顶以上和占地外的空气由整地处理。
        cells = all.stream().filter(cell -> !cell.state().isAir() || inner(cell.pos()))
                .sorted(Paving.LAYING).toList();
        columns = layout();
    }

    static EmbeddedTemplate of(ServerLevel level, Identifier id) {
        var template = level.getStructureManager().get(id).orElseThrow();
        return of(id, template);
    }

    private static EmbeddedTemplate of(Identifier id, StructureTemplate template) {
        boolean overhang = OVERHANGS.contains(id);
        synchronized (CACHE) {
            return CACHE.computeIfAbsent(template, key -> new EmbeddedTemplate(key, overhang));
        }
    }

    /** 开服预读时在后台算好山体形状：剑冢、药崖、山洞、古庙这几份要整地的模板。 */
    static void warm(Identifier id, StructureTemplate template) {
        if (EMBEDDED.contains(id)) {
            of(id, template);
        }
    }

    List<StructureBlockInfo> cells() {
        return cells;
    }

    List<Column> columns() {
        return columns;
    }

    /** 这一列的模板地表高（相对山脚），占地外为 -1。 */
    int top(int x, int z) {
        return x < 0 || z < 0 || x >= width || z >= depth ? OUTSIDE : top[index(x, z)];
    }

    int bottom(int x, int z) {
        return top(x, z) == OUTSIDE ? OUTSIDE : bottom[index(x, z)];
    }

    /** 这一列整列悬在山脚那一层以上（只有立在地上的模板有）。 */
    boolean hung(int x, int z) {
        return top(x, z) != OUTSIDE && hung[index(x, z)];
    }

    private int index(int x, int z) {
        return x + z * width;
    }

    private boolean inner(BlockPos pos) {
        int index = index(pos.getX(), pos.getZ());
        return top[index] != OUTSIDE && pos.getY() > bottom[index] && pos.getY() < top[index];
    }

    private List<Column> layout() {
        // 先列占地，再按离山脚由近到远列坡脚；坡脚取切比雪夫距离最近的占地列，同距取地表低的那列当山脚。
        var footprint = new ArrayList<Column>();
        var skirt = new ArrayList<Column>();
        for (int z = -SKIRT; z < depth + SKIRT; z++) {
            for (int x = -SKIRT; x < width + SKIRT; x++) {
                if (top(x, z) != OUTSIDE) {
                    footprint.add(new Column(x, z, 0, top(x, z)));
                    continue;
                }
                int distance = Integer.MAX_VALUE;
                int rim = 0;
                for (int dz = -SKIRT; dz <= SKIRT; dz++) {
                    for (int dx = -SKIRT; dx <= SKIRT; dx++) {
                        int near = top(x + dx, z + dz);
                        int reach = Math.max(Math.abs(dx), Math.abs(dz));
                        if (near != OUTSIDE && (reach < distance || reach == distance && near < rim)) {
                            distance = reach;
                            rim = near;
                        }
                    }
                }
                if (distance <= SKIRT) {
                    skirt.add(new Column(x, z, distance, standing ? 0 : rim));
                }
            }
        }
        skirt.sort(Comparator.comparingInt(Column::distance));
        footprint.addAll(skirt);
        return List.copyOf(footprint);
    }

    /** 坡脚列允许的地面高度：山脚地表上下各 SLOPE × 距离。 */
    private static int highest(int floor, Column column) {
        return floor + column.rim() + SLOPE * column.distance();
    }

    private static int lowest(int floor, Column column) {
        return floor + column.rim() - SLOPE * column.distance();
    }

    /**
     * 量一块地：山脚地面取占地边沿各列「天然地面减模板地表」的中位数。
     * 水、岩浆、冰、方块实体、原版结构、单列削填超限都直接排除，其余按改动格数比。
     */
    Survey survey(ServerLevel level, int west, int north) {
        return survey(level, west, north, GRADE_LIMIT);
    }

    Survey survey(ServerLevel level, int west, int north, int limit) {
        var border = level.getWorldBorder();
        if (!border.isWithinBounds(west - SKIRT - 1, north - SKIRT - 1)
                || !border.isWithinBounds(west + width + SKIRT, north + depth + SKIRT)) {
            return new Unfit("超出世界边界");
        }
        var chunks = chunks(level, west, north);
        var rims = new ArrayList<Integer>();
        for (var column : columns) {
            if (column.footprint() && rim(column)) {
                rims.add(ground(level, west + column.x(), north + column.z()) - (standing ? 0 : column.rim()));
            }
        }
        rims.sort(Integer::compare);
        int floor = rims.get(rims.size() / 2);
        if (level.isOutsideBuildHeight(floor - 1) || level.isOutsideBuildHeight(floor + height)) {
            return new Unfit("山脚 y=" + floor + " 超出建筑高度");
        }
        int earthwork = 0;
        for (var column : columns) {
            int x = west + column.x();
            int z = north + column.z();
            int ground = ground(level, x, z);
            int high;
            int low;
            if (column.footprint()) {
                high = floor + column.rim();
                low = floor + bottom(column.x(), column.z()) - 1;
            } else {
                high = highest(floor, column);
                low = lowest(floor, column);
            }
            var spot = new BlockPos(x, ground, z);
            if (ground - high > limit) {
                return new Unfit("凸起过高：" + spot.toShortString() + " 处地面 y=" + ground);
            }
            if (low - ground > limit) {
                return new Unfit("凹处过深：" + spot.toShortString() + " 以下超过 " + limit + " 格");
            }
            boolean cut = column.footprint() || ground > high;
            earthwork += (cut ? cleared(level, x, z, high) : 0) + Math.max(0, low - ground);
        }
        var wet = soaked(level, west, north, floor, limit);
        if (wet.isPresent()) {
            return new Unfit(wet.get());
        }
        var box = new BoundingBox(west - SKIRT, floor - limit, north - SKIRT,
                west + width + SKIRT - 1, floor + height + limit, north + depth + SKIRT - 1);
        var occupant = occupant(level, chunks, box);
        if (occupant.isPresent()) {
            return new Unfit(occupant.get());
        }
        return new Plot(new BlockPos(west, floor, north), earthwork);
    }

    private boolean rim(Column column) {
        int x = column.x();
        int z = column.z();
        return top(x - 1, z) == OUTSIDE || top(x + 1, z) == OUTSIDE
                || top(x, z - 1) == OUTSIDE || top(x, z + 1) == OUTSIDE;
    }

    /** 占地、坡脚连外面几圈要压到的区块。 */
    private List<LevelChunk> chunks(ServerLevel level, int west, int north) {
        var chunks = new ArrayList<LevelChunk>();
        for (int x = SectionPos.blockToSectionCoord(west - SKIRT);
             x <= SectionPos.blockToSectionCoord(west + width + SKIRT - 1); x++) {
            for (int z = SectionPos.blockToSectionCoord(north - SKIRT);
                 z <= SectionPos.blockToSectionCoord(north + depth + SKIRT - 1); z++) {
                chunks.add(level.getChunk(x, z));
            }
        }
        return chunks;
    }

    /** 占地连坡脚都已载入，不会为量地去生成区块。 */
    boolean loaded(ServerLevel level, int west, int north) {
        for (int x = SectionPos.blockToSectionCoord(west - SKIRT);
             x <= SectionPos.blockToSectionCoord(west + width + SKIRT - 1); x++) {
            for (int z = SectionPos.blockToSectionCoord(north - SKIRT);
                 z <= SectionPos.blockToSectionCoord(north + depth + SKIRT - 1); z++) {
                if (!Paving.loaded(level, x, z)) {
                    return false;
                }
            }
        }
        return true;
    }

    private Optional<String> soaked(ServerLevel level, int west, int north, int floor, int limit) {
        // 占地方框里从列顶查到填方底下垫着的实地；外面一圈坡脚从列顶查到山脚这一层。
        var pos = new BlockPos.MutableBlockPos();
        for (int x = west - SKIRT; x < west + width + SKIRT; x++) {
            for (int z = north - SKIRT; z < north + depth + SKIRT; z++) {
                boolean inside = x >= west && x < west + width && z >= north && z < north + depth;
                int last = inside ? floor - limit - 1 : floor;
                for (int y = top(level, x, z); y >= last; y--) {
                    var state = level.getBlockState(pos.set(x, y, z));
                    if (wet(state)) {
                        return Optional.of((inside ? "有水、岩浆或冰：" : "紧邻占地有水、岩浆或冰：")
                                + pos.toShortString());
                    }
                    if (inside && y < floor && !cover(state)) {
                        break;
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static int cleared(ServerLevel level, int x, int z, int above) {
        // 要削掉的格子：给定高度以上的非空气格，削下的土、树和植被都算。
        var pos = new BlockPos.MutableBlockPos();
        int cells = 0;
        for (int y = top(level, x, z); y > above; y--) {
            if (!level.getBlockState(pos.set(x, y, z)).isAir()) {
                cells++;
            }
        }
        return cells;
    }

    private static Optional<String> occupant(ServerLevel level, List<LevelChunk> chunks, BoundingBox box) {
        // 占地连坡脚、上下整地范围：不压方块实体；原版结构的外框连留边都不能碰到。
        var margin = box.inflatedBy(STRUCTURE_MARGIN);
        var structures = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        for (var chunk : chunks) {
            for (var pos : chunk.getBlockEntitiesPos()) {
                if (box.isInside(pos)) {
                    var name = level.getBlockState(pos).getBlock().getName().getString();
                    return Optional.of("有方块实体：" + pos.toShortString() + " " + name);
                }
            }
            for (var start : level.structureManager().startsForStructure(chunk.getPos(), structure -> true)) {
                if (start.getBoundingBox().intersects(margin)) {
                    return Optional.of("压到原版结构：" + structures.getKey(start.getStructure()));
                }
            }
        }
        return Optional.empty();
    }

    /**
     * 整一列：占地列削到模板地表、模板底下填实；坡脚列削到坡顶线、填到坡底线，新露出的地面换回这一列原来的地皮。
     * 已经整过的列不再改动；碰到方块实体就停下，返回 false 等它移走。
     */
    boolean grade(ServerLevel level, BlockPos origin, Column column) {
        int x = origin.getX() + column.x();
        int z = origin.getZ() + column.z();
        int floor = origin.getY();
        int ground = ground(level, x, z);
        var skin = level.getBlockState(new BlockPos(x, ground, z));
        int high;
        int low;
        if (column.footprint()) {
            high = floor + column.rim();
            low = floor + bottom(column.x(), column.z()) - 1;
        } else {
            high = highest(floor, column);
            low = lowest(floor, column);
        }
        var pos = new BlockPos.MutableBlockPos();
        if (column.footprint() || ground > high) {
            int roof = level.getChunkAt(pos.set(x, floor, z)).getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
            for (int y = roof; y > high; y--) {
                if (!clear(level, pos.set(x, y, z))) {
                    return false;
                }
            }
        }
        if (column.footprint()) {
            // 悬着的列：山脚那一层模板没有格子，原地面低于山脚时不补就在檐下、木桶底下留一格空（药崖审计每处 8 格）。
            if (hung[index(column.x(), column.z())] && cover(level.getBlockState(pos.set(x, floor, z)))
                    && !(fill(level, pos, Blocks.DIRT.defaultBlockState()) && surface(level, pos, skin))) {
                return false;
            }
            for (int y = low; y > low - FILL_CAP && cover(level.getBlockState(pos.set(x, y, z))); y--) {
                if (!fill(level, pos, Blocks.DIRT.defaultBlockState())) {
                    return false;
                }
            }
            return true;
        }
        if (ground > high) {
            return surface(level, pos.set(x, high, z), skin);
        }
        if (ground < low) {
            for (int y = ground + 1; y <= low; y++) {
                if (!fill(level, pos.set(x, y, z), Blocks.DIRT.defaultBlockState())) {
                    return false;
                }
            }
            return surface(level, pos.set(x, low, z), skin);
        }
        return true;
    }

    private static boolean surface(ServerLevel level, BlockPos pos, BlockState skin) {
        // 削开或填起的坡面换回这一列原来的地皮（草方块、沙、灰化土等）；原来露石头的不换，带方块实体的不搬。
        var state = level.getBlockState(pos);
        if (state.equals(skin) || skin.hasBlockEntity() || skin.is(BlockTags.BASE_STONE_OVERWORLD)
                || !skin.isCollisionShapeFullBlock(level, pos)) {
            return true;
        }
        return fill(level, pos, skin);
    }

    private static boolean clear(ServerLevel level, BlockPos pos) {
        if (level.getBlockState(pos).isAir()) {
            return true;
        }
        if (level.getBlockEntity(pos) != null) {
            return false;
        }
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        return true;
    }

    private static boolean fill(ServerLevel level, BlockPos pos, BlockState state) {
        if (level.getBlockEntity(pos) != null) {
            return false;
        }
        level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        return true;
    }

    /** 落一格模板：已一样的跳过；压到别的方块实体就停下。带数据的格（告示牌、书架、箱子）连内容一起落。 */
    static boolean place(ServerLevel level, BlockPos origin, StructureBlockInfo cell) {
        var pos = origin.offset(cell.pos());
        if (cell.state().equals(level.getBlockState(pos))) {
            return true;
        }
        if (level.getBlockEntity(pos) != null) {
            return false;
        }
        // 按原作形状落，不让后落的格回头重算先落的邻格：原作里悬空的蕨、按邻格连好的墙和楼梯都照搬。
        Paving.place(level, pos, cell.state(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
        if (cell.nbt() != null && cell.state().hasBlockEntity()) {
            var entity = level.getBlockEntity(pos);
            if (entity != null) {
                entity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(),
                        cell.nbt()));
                // 不调 setChanged：它读相邻格去通知比较器，邻区块没载入就当场生成、卡住整座服务器（实测单刻 25 秒）；
                // setBlock 已把区块标成待存，数据同刻载入，存盘时一并带走。
            }
        }
        return true;
    }

    static int ground(ServerLevel level, int x, int z) {
        // 从列顶往下跳过树、草、雪层和水，第一格实地就是这一列的地面。
        var pos = new BlockPos.MutableBlockPos(x, top(level, x, z), z);
        while (pos.getY() >= level.getMinY() && cover(level.getBlockState(pos))) {
            pos.move(0, -1, 0);
        }
        return pos.getY();
    }

    private static int top(ServerLevel level, int x, int z) {
        // 区块未载入时高度图只给世界底，这里按区块取，会顺带载入。
        return level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))
                .getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
    }

    static boolean cover(BlockState state) {
        return state.isAir() || COVER_BLOCKS.contains(state.getBlock()) || COVER_TAGS.stream().anyMatch(state::is);
    }

    private static boolean wet(BlockState state) {
        return !state.getFluidState().isEmpty() || state.is(BlockTags.ICE);
    }
}
