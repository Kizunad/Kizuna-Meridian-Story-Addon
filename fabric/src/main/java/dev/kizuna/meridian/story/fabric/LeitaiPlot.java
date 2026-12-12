package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.PoiTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

/**
 * 论剑观武台的一块地：外框西北角落在哪、地面层在哪个高度、模板转了多少。
 * 模板最底一层是建筑自己的铺地，落在整平后的地面那一格上；量地、整地、落模板都按这块地算。
 */
record LeitaiPlot(BlockPos origin, Rotation rotation) {
    static final Identifier TEMPLATE = Identifier.parse("meridian_story:leitai");
    /** 模板外框：东西 49、高 23、南北 50。门楼在西边正中。 */
    static final int WIDTH = 49;
    static final int HEIGHT = 23;
    static final int DEPTH = 50;
    /** 占地外的收坡圈：离占地每远一格，地面可以比台基高或低一格。 */
    static final int SKIRT = 8;
    /** 占地内单列最多削去或填起的格数，超过就算这块地高差太大。 */
    static final int GRADE_LIMIT = 12;
    /** 收坡圈内单列最多削填的格数：圈外留下的陡坎不超过这么高。 */
    static final int SKIRT_LIMIT = 4;
    /** 占地连收坡圈里最多这么多列有水：小水塘、窄溪可以填掉，湖和大河不行。 */
    static final int WET_LIMIT = 200;
    private static final int STRUCTURE_MARGIN = 3;
    /** 外框连收坡圈最宽 66 格，从中心区块往外三个区块盖得住。 */
    private static final int TICKET_RADIUS = 3;
    private static final int NO_WATER = Integer.MIN_VALUE;
    /** 落模板按层分段：底下几层方块多，各占一刻；越往上越稀，合成一刻。 */
    static final List<Layers> SLABS = List.of(new Layers(0, 0), new Layers(1, 1), new Layers(2, 3),
            new Layers(4, 8), new Layers(9, 12), new Layers(13, HEIGHT - 1));
    // 量地面时跳过、整地时清掉的天然覆盖物：草、花、灌木、雪层、树叶、原木和农作物以外的野生植物。
    private static final List<TagKey<Block>> COVER_TAGS = List.of(BlockTags.REPLACEABLE,
            BlockTags.REPLACEABLE_BY_TREES, BlockTags.REPLACEABLE_BY_MUSHROOMS, BlockTags.LOGS, BlockTags.FLOWERS);
    private static final Set<Block> COVER_BLOCKS = Set.of(Blocks.CACTUS, Blocks.SUGAR_CANE, Blocks.BAMBOO,
            Blocks.BAMBOO_SAPLING, Blocks.SWEET_BERRY_BUSH, Blocks.PUMPKIN, Blocks.MELON, Blocks.COCOA,
            Blocks.MOSS_CARPET, Blocks.PALE_HANGING_MOSS, Blocks.MUSHROOM_STEM);
    // 地表是这些就算有人盖过东西，不在上面动土：木板、台阶、楼梯、墙、栅栏、门、羊毛、石砖、玻璃、作物、床、铁轨、
    // 告示牌、篝火、蜡烛，以及耕地、土径、圆石、砖块、平滑石头、干草块和火把。
    // 沙砾、砂土、苔石、缠根泥土不在里面：道路附属在候选地软地带里只铺这几种（Roads 依赖，LeitaiGameTest 有用例看着）。
    private static final List<TagKey<Block>> BUILT_TAGS = List.of(BlockTags.PLANKS, BlockTags.STAIRS, BlockTags.SLABS,
            BlockTags.WALLS, BlockTags.FENCES, BlockTags.FENCE_GATES, BlockTags.DOORS, BlockTags.TRAPDOORS,
            BlockTags.WOOL, BlockTags.WOOL_CARPETS, BlockTags.STONE_BRICKS, BlockTags.IMPERMEABLE, BlockTags.CROPS,
            BlockTags.BEDS, BlockTags.RAILS, BlockTags.ALL_SIGNS, BlockTags.CAMPFIRES, BlockTags.CANDLES);
    private static final Set<Block> BUILT_BLOCKS = Set.of(Blocks.FARMLAND, Blocks.DIRT_PATH, Blocks.COBBLESTONE,
            Blocks.BRICKS, Blocks.SMOOTH_STONE, Blocks.HAY_BLOCK, Blocks.TORCH, Blocks.WALL_TORCH);
    // 填方时垫在这些地表下面的是泥土，其余地表照原样往下垫。
    private static final Set<Block> TURF = Set.of(Blocks.GRASS_BLOCK, Blocks.PODZOL, Blocks.MYCELIUM,
            Blocks.MOSS_BLOCK, Blocks.PALE_MOSS_BLOCK, Blocks.MUD);
    private static final int CLEAR_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS;
    // 不调方块自己的 onPlace（UPDATE_SKIP_ON_PLACE）：模板里的状态已经是成品，用不着它再算；
    // 12-08 江湖复测里一格书架的 onPlace 顺着书架链读邻格、当场生成隔壁区块，单刻 4 s CPU、31 s 墙钟。
    private static final int PLACE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS;

    /** 模板里连续的几层，含两头。 */
    record Layers(int from, int to) { }

    /** 量地结果：一块可整的地、不宜的原因，或者这块地所在的区块还没载入。 */
    sealed interface Survey { }

    /** 可整的地；改动格数越少越好。 */
    record Fit(LeitaiPlot plot, int earthwork) implements Survey { }

    record Unfit(String reason) implements Survey { }

    record Unloaded() implements Survey { }

    int spanX() {
        return span(rotation, WIDTH, DEPTH);
    }

    int spanZ() {
        return span(rotation, DEPTH, WIDTH);
    }

    private static int span(Rotation rotation, int straight, int turned) {
        if (rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90) {
            return turned;
        }
        return straight;
    }

    /** 建筑外框。 */
    BoundingBox box() {
        return new BoundingBox(origin.getX(), origin.getY(), origin.getZ(),
                origin.getX() + spanX() - 1, origin.getY() + HEIGHT - 1, origin.getZ() + spanZ() - 1);
    }

    /** 外框连收坡圈，上下带出整地够得着的范围。 */
    BoundingBox reach() {
        return new BoundingBox(origin.getX() - SKIRT, origin.getY() - GRADE_LIMIT - SKIRT, origin.getZ() - SKIRT,
                origin.getX() + spanX() - 1 + SKIRT, origin.getY() + HEIGHT + GRADE_LIMIT + SKIRT,
                origin.getZ() + spanZ() - 1 + SKIRT);
    }

    /** 外框连收坡圈都在世界边界以内。 */
    boolean withinBorder(ServerLevel level) {
        var border = level.getWorldBorder();
        var reach = reach();
        return border.isWithinBounds(reach.minX(), reach.minZ()) && border.isWithinBounds(reach.maxX(), reach.maxZ());
    }

    private BlockPos anchor() {
        return StructureTemplate.getZeroPositionWithTransform(origin, Mirror.NONE, rotation, WIDTH, DEPTH);
    }

    /** 模板内坐标在世界里的位置。 */
    BlockPos world(BlockPos local) {
        return StructureTemplate.transform(local, Mirror.NONE, rotation, BlockPos.ZERO).offset(anchor());
    }

    int columns() {
        return (spanX() + SKIRT * 2) * (spanZ() + SKIRT * 2);
    }

    /**
     * 给这块地申请临时加载票：以占地中心为准、半径三个区块，共 49 个，盖得住外框连收坡圈。
     * 区块由原版在后台载入或生成，不卡主线程；票过一秒自己失效，要接着用就每刻续上，不进存档。
     */
    void request(ServerLevel level) {
        var center = ChunkPos.containing(box().getCenter());
        level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_SPAWN, center, TICKET_RADIUS);
    }

    /** 占地连收坡圈所压的区块是否都已载入；量地和施工都只在载入的区块上做，不在主线程上同步加载。 */
    static boolean loaded(ServerLevel level, BoundingBox area) {
        for (int x = SectionPos.blockToSectionCoord(area.minX()); x <= SectionPos.blockToSectionCoord(area.maxX());
             x++) {
            for (int z = SectionPos.blockToSectionCoord(area.minZ());
                 z <= SectionPos.blockToSectionCoord(area.maxZ()); z++) {
                if (!Paving.loaded(level, x, z)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 一列从上往下看到的：列顶、最上面那格水（没有水是 NO_WATER）、水底或地面那一格和它的方块、沿途有没有岩浆。 */
    private record Column(int crown, int water, int ground, BlockState skin, boolean lava) { }

    private static Column probe(ServerLevel level, int x, int z) {
        // 从列顶往下跳过树、草、雪层和水，第一格实地就是这一列的地面。
        int crown = top(level, x, z);
        var pos = new BlockPos.MutableBlockPos(x, crown, z);
        var state = level.getBlockState(pos);
        int water = NO_WATER;
        boolean lava = false;
        while (pos.getY() > level.getMinY() && (cover(state) || !state.getFluidState().isEmpty())) {
            lava |= state.getFluidState().is(FluidTags.LAVA);
            if (water == NO_WATER && !state.getFluidState().isEmpty()) {
                water = pos.getY();
            }
            pos.move(0, -1, 0);
            state = level.getBlockState(pos);
        }
        return new Column(crown, water, pos.getY(), state, lava);
    }

    /**
     * 量一块地。台基取占地各列地面的中位高。岩浆、冰、有人盖过的地面、方块实体、原版结构、高差过大、
     * 水面高过台基或者水面太大都直接排除；台基以下的小水塘和窄溪算作要填的凹处。
     * 其余按要削填的格数加上占地里要清的树木比较。
     */
    static Survey survey(ServerLevel level, int west, int north, Rotation rotation) {
        var flat = new LeitaiPlot(new BlockPos(west, 0, north), rotation);
        int spanX = flat.spanX() + SKIRT * 2;
        int spanZ = flat.spanZ() + SKIRT * 2;
        int minX = west - SKIRT;
        int minZ = north - SKIRT;
        if (!flat.withinBorder(level)) {
            return new Unfit("超出世界边界");
        }
        if (!loaded(level, flat.reach())) {
            return new Unloaded();
        }
        var columns = new Column[spanX * spanZ];
        int[] inside = new int[flat.spanX() * flat.spanZ()];
        int counted = 0;
        int wetColumns = 0;
        for (int index = 0; index < columns.length; index++) {
            int x = minX + index % spanX;
            int z = minZ + index / spanX;
            var column = probe(level, x, z);
            String where = x + ", " + column.ground() + ", " + z;
            if (column.lava() || column.skin().is(BlockTags.ICE)) {
                return new Unfit("有岩浆或冰：" + where);
            }
            if (built(column.skin())) {
                return new Unfit("地面有人盖过东西：" + where + " " + column.skin().getBlock().getName().getString());
            }
            if (column.water() != NO_WATER) {
                wetColumns++;
            }
            columns[index] = column;
            if (flat.distance(x, z) == 0) {
                inside[counted++] = column.ground();
            }
        }
        if (wetColumns > WET_LIMIT) {
            return new Unfit("水面太大：" + wetColumns + " 列有水");
        }
        Arrays.sort(inside);
        int floor = inside[inside.length / 2];
        // 台基下面至少还要有一格地：铺地不去替换世界最底下那一层。
        if (level.isOutsideBuildHeight(floor - 1) || level.isOutsideBuildHeight(floor + HEIGHT)) {
            return new Unfit("台基 y=" + floor + " 超出建筑高度");
        }
        var plot = new LeitaiPlot(new BlockPos(west, floor, north), rotation);
        var pos = new BlockPos.MutableBlockPos();
        int earthwork = 0;
        for (int index = 0; index < columns.length; index++) {
            int x = minX + index % spanX;
            int z = minZ + index / spanX;
            var column = columns[index];
            int distance = plot.distance(x, z);
            int limit = SKIRT_LIMIT;
            // 占地里的水要整个填掉，水面不能高过台基；收坡圈里的水留在原处，水面要低于台基，免得漫进来。
            int waterline = floor - 1;
            if (distance == 0) {
                limit = GRADE_LIMIT;
                waterline = floor;
                earthwork += column.crown() - column.ground();
            }
            if (column.water() > waterline) {
                return new Unfit("水面高过台基：" + x + ", " + column.water() + ", " + z);
            }
            int cut = column.ground() - (floor + distance);
            int fill = floor - distance - column.ground();
            if (cut > limit) {
                return new Unfit("凸起过高：" + x + ", " + column.ground() + ", " + z);
            }
            if (fill > limit) {
                return new Unfit("凹处过深：" + x + ", " + column.ground() + ", " + z);
            }
            for (int y = column.ground(); y > floor + distance; y--) {
                if (!level.getBlockState(pos.set(x, y, z)).getFluidState().isEmpty()) {
                    return new Unfit("削开的土里有水或岩浆：" + pos.toShortString());
                }
            }
            earthwork += Math.max(cut, 0) + Math.max(fill, 0);
        }
        var occupant = plot.occupant(level);
        if (occupant.isPresent()) {
            return new Unfit(occupant.get());
        }
        return new Fit(plot, earthwork);
    }

    /** 这一列离占地有几格远；占地里是零。 */
    int distance(int x, int z) {
        int east = origin.getX() + spanX() - 1;
        int south = origin.getZ() + spanZ() - 1;
        int dx = Math.max(Math.max(origin.getX() - x, x - east), 0);
        int dz = Math.max(Math.max(origin.getZ() - z, z - south), 0);
        return Math.max(dx, dz);
    }

    private Optional<String> occupant(ServerLevel level) {
        // 整地够得着的范围里不能有方块实体；原版结构的部件连留边都不能碰到，深处的矿井不算。
        var reach = reach();
        var margin = reach.inflatedBy(STRUCTURE_MARGIN);
        var structures = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        for (int x = SectionPos.blockToSectionCoord(reach.minX()); x <= SectionPos.blockToSectionCoord(reach.maxX());
             x++) {
            for (int z = SectionPos.blockToSectionCoord(reach.minZ());
                 z <= SectionPos.blockToSectionCoord(reach.maxZ()); z++) {
                for (var held : level.getChunk(x, z).getBlockEntitiesPos()) {
                    if (reach.isInside(held)) {
                        var name = level.getBlockState(held).getBlock().getName().getString();
                        return Optional.of("有方块实体：" + held.toShortString() + " " + name);
                    }
                }
                for (var start : level.structureManager().startsForStructure(new ChunkPos(x, z), any -> true)) {
                    boolean touched = start.getPieces().stream()
                            .anyMatch(piece -> piece.getBoundingBox().intersects(margin));
                    if (touched) {
                        return Optional.of("压到原版结构：" + structures.getKey(start.getStructure()));
                    }
                }
            }
        }
        return Optional.empty();
    }

    /**
     * 整平一列。占地里：台基以上清空，以下连水带坑填实。收坡圈里：高出坡线的连同上面的草木削到坡线，
     * 低于坡线的填到坡线，树清掉，草、花和浅水留着。新地表沿用这一列原来的地表方块。
     * 碰到方块实体就停下，返回假，等它移走再来。
     */
    boolean grade(ServerLevel level, int index) {
        int spanX = spanX() + SKIRT * 2;
        int x = origin.getX() - SKIRT + index % spanX;
        int z = origin.getZ() - SKIRT + index / spanX;
        int distance = distance(x, z);
        int floor = origin.getY();
        var column = probe(level, x, z);
        int crown = column.crown();
        int ground = column.ground();
        var skin = column.skin().getBlock().defaultBlockState();
        int target = Math.clamp(ground, floor - distance, floor + distance);
        var pos = new BlockPos.MutableBlockPos();
        // 占地里和收坡圈里削土的列，上面全部清空。收坡圈里不动土和填土的列只清树：
        // 占地里的树砍掉以后，圈里不留半截树干和悬着的树冠；草、花和水原样留着。
        boolean everything = distance == 0 || ground > target;
        for (int y = crown; y > target; y--) {
            pos.set(x, y, z);
            var state = level.getBlockState(pos);
            boolean tree = state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES);
            if (state.isAir() || !everything && !tree) {
                continue;
            }
            if (level.getBlockEntity(pos) != null) {
                return false;
            }
            Paving.place(level, pos, Blocks.AIR.defaultBlockState(), CLEAR_FLAGS);
        }
        var soil = skin;
        if (TURF.contains(skin.getBlock())) {
            soil = Blocks.DIRT.defaultBlockState();
        }
        for (int y = ground + 1; y < target; y++) {
            pos.set(x, y, z);
            if (level.getBlockEntity(pos) != null) {
                return false;
            }
            Paving.place(level, pos, soil, CLEAR_FLAGS);
        }
        if (target != ground) {
            pos.set(x, target, z);
            if (level.getBlockEntity(pos) != null) {
                return false;
            }
            Paving.place(level, pos, skin, CLEAR_FLAGS);
        }
        return true;
    }

    private static final java.util.Map<StructureTemplate, List<StructureTemplate.StructureBlockInfo>> SORTED =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** 开服预读时在后台把模板格子按层排好，铺设那一刻不再排。 */
    static void warm(Identifier id, StructureTemplate template) {
        if (id.equals(TEMPLATE)) {
            sorted(template);
        }
    }

    private static List<StructureTemplate.StructureBlockInfo> sorted(StructureTemplate template) {
        synchronized (SORTED) {
            return SORTED.computeIfAbsent(template, key -> ((GraveTemplateAccessor) key).meridianStory$palettes()
                    .getFirst().blocks().stream().filter(cell -> !cell.state().is(Blocks.STRUCTURE_VOID))
                    .sorted(Paving.LAYING).toList());
        }
    }

    /** 模板的全部格子，按 y 由低到高、会长的植物排最后；分刻落模板按这个顺序一格一格落。 */
    List<StructureTemplate.StructureBlockInfo> cells(ServerLevel level) {
        return sorted(level.getStructureManager().get(TEMPLATE).orElseThrow());
    }

    /** 落一格：状态照模板转好原样放，不让邻格重算连接形状；方块实体的数据一并带上。 */
    void placeCell(ServerLevel level, StructureTemplate.StructureBlockInfo cell) {
        var pos = world(cell.pos());
        var state = cell.state().rotate(rotation);
        Paving.place(level, pos, state, PLACE_FLAGS);
        if (cell.nbt() != null && state.hasBlockEntity()) {
            var entity = level.getBlockEntity(pos);
            if (entity != null) {
                entity.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(
                        net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), cell.nbt()));
                // 不调 setChanged：它读相邻格去通知比较器，邻区块没载入就当场生成、卡住整座服务器（实测单刻 25 秒）；
                // setBlock 已把区块标成待存，数据同刻载入，存盘时一并带走。
            }
        }
    }

    /** 落下模板的几层（测试和调试用，一次落完）。方块状态照模板原样放，不让邻格重算连接形状；方块实体的数据一并带上。 */
    void place(ServerLevel level, Layers layers) {
        var template = level.getStructureManager().get(TEMPLATE).orElseThrow();
        var box = box();
        var slab = new BoundingBox(box.minX(), origin.getY() + layers.from(), box.minZ(),
                box.maxX(), origin.getY() + layers.to(), box.maxZ());
        var settings = new StructurePlaceSettings()
                .setRotation(rotation)
                .setBoundingBox(slab)
                .setKnownShape(true /* knownShape */)
                .setIgnoreEntities(true /* ignoreEntities */)
                .setLiquidSettings(LiquidSettings.IGNORE_WATERLOGGING);
        template.placeInWorld(level, anchor(), anchor(), settings, level.getRandom(), PLACE_FLAGS);
    }

    /**
     * 摘掉建筑里村庄类的兴趣点（钟是集会点，砂轮是武器匠的工作台）：论剑观武台不算村子的一部分，
     * 村民不来认钟认岗，钟所在的地方也不会被当成村庄。一次看一格，这一格摘掉了返回真。
     */
    boolean detachFromVillage(ServerLevel level, StructureTemplate.StructureBlockInfo cell) {
        boolean village = PoiTypes.forState(cell.state()).filter(type -> type.is(PoiTypeTags.VILLAGE)).isPresent();
        var pos = world(cell.pos());
        var points = level.getPoiManager();
        if (village && points.getType(pos).isPresent()) {
            points.remove(pos);
            return true;
        }
        return false;
    }

    private static int top(ServerLevel level, int x, int z) {
        return level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))
                .getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
    }

    static boolean cover(BlockState state) {
        return state.isAir() || COVER_BLOCKS.contains(state.getBlock()) || COVER_TAGS.stream().anyMatch(state::is);
    }

    private static boolean built(BlockState state) {
        return BUILT_BLOCKS.contains(state.getBlock()) || BUILT_TAGS.stream().anyMatch(state::is);
    }
}
