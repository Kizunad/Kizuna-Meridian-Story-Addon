package dev.kizuna.meridian.story.fabric;

import com.google.common.base.Suppliers;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

/**
 * 江湖布局简版的选位：以起点村为原点，给六处武侠据点各定一个位置，相邻两处相隔约千格（允许 ±200），按地形挑。
 * 据点之间只算直线连法：每处挂在先定下的某一处后面，再补相对邻域图里不太远的边，不铺路；每条连线半道定一座路边亭，
 * 地势起伏的连线上再定一座土地庙。纯计算：只问生成器的噪声、群系和结构候选区块，不读也不生成区块，可以放到后台线程里跑；
 * 同一个种子、同一个起点，定出来的一样。
 */
final class JianghuPlan {
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("meridian_story");
    static final String START = "start";
    static final String FERRY = "qingjiang";
    static final String START_NAME = "村子";
    static final int SPACING = 1000;
    static final int NEAR = 800;
    static final int FAR = 1200;
    /** 路亭沿连线前后挪动的最远距离，和每一步。 */
    static final int SLIDE = 150;
    private static final int SLIDE_STEP = 15;
    private static final int ANGLES = 16;
    private static final int[] RADII = {850, 1000, 1150};
    private static final int GRID = 5;
    private static final int RING = 12;
    private static final int RING_MARGIN = 24;
    /** 村子从起点区块往外最多伸几个区块：据点占地外再留这么多，不压可能出村的区块。 */
    private static final int VILLAGE_REACH = 4;
    /** 离别的附属占下的地至少空这么多格：据点四周垫土接坡要用。 */
    private static final int TAKEN_GAP = 48;
    /** 兜底往外找时每圈多远、最多几圈。 */
    private static final int OUTWARD_STEP = 200;
    private static final int OUTWARD_RINGS = 40;
    private static final int STEEP = 48;
    private static final int PAVILION_RANGE = 3;
    private static final int SHRINE_RANGE = 4;
    /** 连线上高低差到这么多才算「地势起伏」，放一座土地庙。 */
    private static final int RELIEF = 20;
    /** 庙址比两头都高出这么多算山口。 */
    private static final int PASS = 12;
    private static final int SHRINE_GAP = 120;
    private static final int SHORE_TRIES = 16;
    private static final int PROBE = 16;
    private static final int VILLAGE_SEARCH = 64;
    /** 一处候选最多试挂在几处后面。 */
    private static final int MAX_PARENTS = 3;
    private static final int EXACT_TRIES = 16;
    /** 实地取样：占地四边往外这么多格各一圈实算列，每边取几列（离占地边 28 格以内见水算贴水）。 */
    private static final int[] SHORE_RINGS = {4, 16, 28};
    private static final int SIDE_SAMPLES = 5;
    /** 两圈实算列里至少这么多列是水，才算真贴着水；占地里头九列至多这么多列是水。 */
    static final int WET_MIN = 3;
    private static final int INNER_WET_MAX = 2;
    /** 要贴水的据点，实地取样最多核几处候选。 */
    private static final int VERIFY = 16;
    /** 找清江渡岸线时在候选四周实算取样的格子：每隔几格一列，往外几圈。 */
    private static final int FIELD_STEP = 16;
    private static final int FIELD_REACH = 3;
    private static final int PROBES_EACH = 4;
    private static final int ROAD_RISE = 24;
    private static final long SALT = 0x6A69616E67687531L;

    private JianghuPlan() { }

    enum Need { ROAD, SHORE, WATER, WETLAND, MOUNTAIN }

    /** 一处据点：键、路标上的名字、模板尺寸、模板里地面那一层、要什么地形、先挂在哪几处后面（空表示随便哪处）。 */
    record Spec(String key, String name, Vec3i size, int ground, Need need, List<String> parents) {
        Identifier template() {
            return JianghuPlan.template(key);
        }
    }

    static final List<Spec> SITES = List.of(
            new Spec("hui_zhan", "灰栈", new Vec3i(66, 23, 45), 0, Need.ROAD, List.of(START)),
            new Spec(FERRY, "清江渡", new Vec3i(61, 32, 58), 0, Need.SHORE, List.of("hui_zhan", START)),
            new Spec("mingting_hui", "鸣汀会", new Vec3i(129, 41, 113), 5, Need.WATER, List.of(FERRY)),
            new Spec("river_training", "河湾练武场", new Vec3i(112, 18, 101), 3, Need.WATER,
                    List.of(FERRY, "mingting_hui")),
            new Spec("baiwei_guan", "白苇馆", new Vec3i(77, 18, 77), 2, Need.WETLAND,
                    List.of(START, "mingting_hui", "river_training", FERRY)),
            new Spec("cave_terrace", "山洞外石坪", new Vec3i(81, 38, 84), 4, Need.MOUNTAIN, List.of()));
    /** 两家师门不挨着：白苇馆和灰栈之间不连线。 */
    private static final Set<Set<String>> APART = Set.of(Set.of("hui_zhan", "baiwei_guan"));

    /**
     * 一种变体：模板、尺寸、模板里地面那一层、当路标用的告示牌在模板里的位置，以及它合适的场合。
     * 同一类建筑都从一张变体表里挑；用户再搭一种，往表里加一行、把 NBT 放进 structure/jianghu/ 就行。
     */
    record Variant(String key, Vec3i size, int ground, Optional<BlockPos> sign, Set<String> fits) {
        Identifier template() {
            return JianghuPlan.template(key);
        }
    }

    /** 路边歇脚亭：青石亭放官道主干（起点村到灰栈那条），茶棚和歇马亭放一般连线。 */
    static final List<Variant> PAVILIONS = List.of(
            new Variant("pavilion_stone_pavilion", new Vec3i(17, 12, 15), 0, Optional.of(new BlockPos(3, 2, 10)),
                    Set.of("trunk")),
            new Variant("pavilion_tea_stall", new Vec3i(17, 9, 15), 0, Optional.of(new BlockPos(3, 1, 9)),
                    Set.of("path")),
            new Variant("pavilion_horse_waystation", new Vec3i(19, 9, 15), 0, Optional.of(new BlockPos(10, 1, 9)),
                    Set.of("path")));
    /** 土地庙和路神龛：山口放镇风神龛，林边放竹影亭龛，别处放青石岔土地庙。牌子上的字是用户的原字，不改。 */
    static final List<Variant> SHRINES = List.of(
            new Variant("shrine_qingxi", new Vec3i(9, 10, 9), 3, Optional.empty(), Set.of("plain")),
            new Variant("shrine_shankou", new Vec3i(9, 11, 9), 3, Optional.empty(), Set.of("pass")),
            new Variant("shrine_zhuying", new Vec3i(9, 11, 9), 3, Optional.empty(), Set.of("forest")));

    static Identifier template(String key) {
        return Identifier.parse("meridian_story:jianghu/" + key);
    }

    static Optional<Spec> spec(String key) {
        return SITES.stream().filter(spec -> spec.key().equals(key)).findFirst();
    }

    static Optional<Variant> variant(String key) {
        return java.util.stream.Stream.concat(PAVILIONS.stream(), SHRINES.stream())
                .filter(variant -> variant.key().equals(key)).findFirst();
    }

    static String name(String key) {
        return key.equals(START) ? START_NAME : spec(key).map(Spec::name).orElse(key);
    }

    /** 布局里的一处：起点村或据点；anchor 是占地中心、地面那一格。 */
    record Node(String key, BlockPos anchor) { }

    /** 两处之间的一条直线连法，a、b 是节点下标。 */
    record Edge(int a, int b) { }

    /** 要放下的一件：据点（node 是它的节点）、路亭或土地庙（edge 是它所在的连线），按模板、原点、转向落地。 */
    record Piece(String kind, String variant, BlockPos origin, Rotation rotation, int node, int edge) {
        static final String SITE = "site";
        static final String PAVILION = "pavilion";
        static final String SHRINE = "shrine";
    }

    record Result(List<Node> nodes, List<Edge> edges, List<Piece> pieces, Optional<QingjiangFerry.Site> ferry,
                  long nanos) { }

    /** 生成器眼里的一列：最高实心方块在哪、上面有没有水（水面在哪）、有没有岩浆。 */
    record Ground(int floor, int top, boolean wet, boolean lava) { }

    /** 选位用的地形：只问生成器，线程安全。 */
    record Terrain(ChunkGenerator generator, RandomState random, ChunkGeneratorStructureState structures,
                   LevelHeightAccessor heights, Optional<Holder<StructureSet>> villages, Map<Long, Ground> cache,
                   Supplier<List<BoundingBox>> taken)
            implements QingjiangFerry.Surface {

        static Terrain of(ServerLevel level) {
            var source = level.getChunkSource();
            return new Terrain(source.getGenerator(), source.randomState(), source.getGeneratorState(), level,
                    villages(level), new HashMap<>(), Suppliers.memoize(() -> JianghuSitesReader.taken(level)));
        }

        /** 不建世界，按种子单算一份原版主世界的地形（测试用）。 */
        static Terrain overworld(ServerLevel level, long seed) {
            return overworld(level, seed, List.of());
        }

        /** 同上，另给几片已经有主的地。 */
        static Terrain overworld(ServerLevel level, long seed, List<BoundingBox> taken) {
            var registries = level.registryAccess();
            var biomes = MultiNoiseBiomeSource.createFromPreset(registries
                    .lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                    .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD));
            var generator = new NoiseBasedChunkGenerator(biomes,
                    registries.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD));
            var random = RandomState.create(registries, NoiseGeneratorSettings.OVERWORLD, seed);
            var structures = generator.createState(registries.lookupOrThrow(Registries.STRUCTURE_SET), random, seed);
            return new Terrain(generator, random, structures, level, villages(level), new HashMap<>(), () -> taken);
        }

        private static Optional<Holder<StructureSet>> villages(ServerLevel level) {
            var key = ResourceKey.create(Registries.STRUCTURE_SET, Identifier.withDefaultNamespace("villages"));
            return level.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET).get(key).map(holder -> (Holder<StructureSet>) holder);
        }

        /** 实算一列：准，但每列要建一次噪声块，约两毫秒；只用在最后定下的几处。同一列只算一次。 */
        Ground ground(int x, int z) {
            return cache.computeIfAbsent((long) x << 32 | z & 0xFFFFFFFFL, key -> exact(x, z));
        }

        /** 估计的地面：初始密度里的预估地表，快得多，误差几格；低于海平面算水。选位打分都用它。 */
        Ground estimate(int x, int z) {
            if (!(generator instanceof NoiseBasedChunkGenerator)) {
                return ground(x, z);
            }
            int y = (int) Math.floor(random.router().preliminarySurfaceLevel()
                    .compute(new DensityFunction.SinglePointContext(x, 0, z)));
            int sea = generator.getSeaLevel() - 1;
            return new Ground(y, Math.max(y, sea), y < sea, false /* lava */);
        }

        /** 用估计地面找水岸的那一份（见 {@link QingjiangFerry#search}）。 */
        QingjiangFerry.Surface rough() {
            var terrain = this;
            return new QingjiangFerry.Surface() {
                @Override
                public Optional<QingjiangFerry.Column> at(int x, int z) {
                    var ground = terrain.estimate(x, z);
                    return Optional.of(new QingjiangFerry.Column(ground.top(), ground.wet(), ground.lava()));
                }

                @Override
                public boolean allows(BoundingBox bounds) {
                    return terrain.allows(bounds);
                }
            };
        }

        private Ground exact(int x, int z) {
            var column = generator.getBaseColumn(x, z, heights, random);
            int top = Integer.MIN_VALUE;
            boolean wet = false;
            boolean lava = false;
            for (int y = heights.getMaxY(); y >= heights.getMinY(); y--) {
                var state = column.getBlock(y);
                if (state.isAir()) {
                    continue;
                }
                var fluid = state.getFluidState();
                if (!fluid.isEmpty()) {
                    top = Math.max(top, y);
                    wet |= fluid.is(FluidTags.WATER);
                    lava |= fluid.is(FluidTags.LAVA);
                    continue;
                }
                return new Ground(y, Math.max(top, y), wet, lava);
            }
            return new Ground(heights.getMinY(), heights.getMinY(), wet, lava);
        }

        /** 群系看像不像水边：河、海、海滩、沼泽、红树林。高处的湖认不出，要靠实地取样。 */
        boolean watery(int x, int z) {
            var biome = biome(x, generator.getSeaLevel(), z);
            return biome.is(BiomeTags.IS_RIVER) || biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_BEACH)
                    || biome.is(Biomes.SWAMP) || biome.is(Biomes.MANGROVE_SWAMP);
        }

        Holder<Biome> biome(int x, int y, int z) {
            return generator.getBiomeSource().getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y),
                    QuartPos.fromBlock(z), random.sampler());
        }

        /** 以 (x, z) 为中心、半径 reach 格以内放东西，会不会压着别人的地：可能出村的区块，或别的附属占下的一片。 */
        boolean occupied(int x, int z, int reach) {
            return taken(x, z, reach) || village(x, z, reach);
        }

        /** 半径 reach 格以内，再往外留 {@link #TAKEN_GAP} 格（垫土坡的宽），有没有别的附属占下的地（{@link JianghuSites#keepClear}）。 */
        boolean taken(int x, int z, int reach) {
            return JianghuPlan.taken(taken.get(), x, z, reach);
        }

        /** 以 (x, z) 为中心、半径 reach 格以内，再往外留 {@link #VILLAGE_REACH} 个区块，有没有可能出村的区块（不核群系，从严）。 */
        boolean village(int x, int z, int reach) {
            return villages.isPresent() && structures.hasStructureChunkInRange(villages.get(), x >> 4, z >> 4,
                    (reach >> 4) + 1 + VILLAGE_REACH);
        }

        @Override
        public Optional<QingjiangFerry.Column> at(int x, int z) {
            var ground = ground(x, z);
            return Optional.of(new QingjiangFerry.Column(ground.top(), ground.wet(), ground.lava()));
        }

        @Override
        public boolean allows(BoundingBox bounds) {
            var centre = bounds.getCenter();
            return !heights.isOutsideBuildHeight(bounds.minY()) && !heights.isOutsideBuildHeight(bounds.maxY())
                    && !taken(centre.getX(), centre.getZ(), Math.max(bounds.getXSpan(), bounds.getZSpan()) / 2);
        }
    }

    /**
     * 找起点村：出生点附近最近的村子；找不到就用出生点。{@link #of} 在主线程里备好要问的东西，{@link #nearest} 放后台跑。
     * 找法同原版 {@code findNearestMapStructure}（一圈圈问村子可能落的区块，那一圈里取最近的），
     * 只是「那一块出不出村」直接问生成器，不把区块载进来核——原版那样找全在主线程上，新世界头一回有人进来就卡 0.7–5 秒（12-11 普查）。
     */
    record Villages(Terrain terrain, BlockPos spawn, Map<RandomSpreadStructurePlacement, Set<Structure>> sets,
                    RegistryAccess registries, StructureTemplateManager templates) {
        static Villages of(ServerLevel level, Terrain terrain) {
            var sets = new java.util.LinkedHashMap<RandomSpreadStructurePlacement, Set<Structure>>();
            var villages = level.registryAccess().lookupOrThrow(Registries.STRUCTURE)
                    .get(net.minecraft.tags.StructureTags.VILLAGE);
            if (villages.isPresent() && level.getServer().getWorldGenSettings().options().generateStructures()) {
                for (var village : villages.get()) {
                    for (var placement : terrain.structures().getPlacementsForStructure(village)) {
                        if (placement instanceof RandomSpreadStructurePlacement spread) {
                            sets.computeIfAbsent(spread, ignored -> new java.util.LinkedHashSet<>()).add(village.value());
                        }
                    }
                }
            }
            return new Villages(terrain, level.getRespawnData().globalPos().pos(), sets, level.registryAccess(),
                    level.getStructureManager());
        }

        BlockPos nearest() {
            for (int ring = 0; ring <= VILLAGE_SEARCH; ring++) {
                BlockPos best = null;
                for (var entry : sets.entrySet()) {
                    var found = ring(entry.getKey(), entry.getValue(), ring);
                    if (found != null && (best == null || spawn.distSqr(found) < spawn.distSqr(best))) {
                        best = found;
                    }
                }
                if (best != null) {
                    return best;
                }
            }
            return spawn;
        }

        /** 一种布点法的第 ring 圈里头一处出村的。 */
        private BlockPos ring(RandomSpreadStructurePlacement placement, Set<Structure> structures, int ring) {
            long seed = terrain.structures().getLevelSeed();
            for (int i = -ring; i <= ring; i++) {
                for (int j = -ring; j <= ring; j++) {
                    if (Math.max(Math.abs(i), Math.abs(j)) != ring) {
                        continue;
                    }
                    var chunk = placement.getPotentialStructureChunk(seed, (spawn.getX() >> 4) + placement.spacing() * i,
                            (spawn.getZ() >> 4) + placement.spacing() * j);
                    if (placement.isStructureChunk(terrain.structures(), chunk.x(), chunk.z())
                            && structures.stream().anyMatch(structure -> grows(structure, chunk, seed))) {
                        return placement.getLocatePos(chunk);
                    }
                }
            }
            return null;
        }

        /** 这种村子落在这一块过不过得了群系那一关：和原版判断「要不要载入区块细看」是同一问。 */
        private boolean grows(Structure structure, ChunkPos chunk, long seed) {
            return structure.findValidGenerationPoint(new Structure.GenerationContext(registries, terrain.generator(),
                    terrain.generator().getBiomeSource(), terrain.random(), templates, seed, chunk, terrain.heights(),
                    structure.biomes()::contains)).isPresent();
        }
    }

    /** 半径 reach 格以内，再往外留 {@link #TAKEN_GAP} 格，压不压着 boxes 里的哪一片；高低不论。 */
    static boolean taken(List<BoundingBox> boxes, int x, int z, int reach) {
        int wide = reach + TAKEN_GAP;
        return boxes.stream().anyMatch(box -> box.minX() <= x + wide && box.maxX() >= x - wide
                && box.minZ() <= z + wide && box.maxZ() >= z - wide);
    }

    /** 定布局。ferry 是已经定下的清江渡（第四段先放的），有就沿用，不再另找。 */
    static Result plan(Terrain terrain, BlockPos start, long seed, Optional<QingjiangFerry.Site> ferry) {
        long began = System.nanoTime();
        var random = RandomSource.create(seed ^ SALT);
        var nodes = new ArrayList<Node>();
        var edges = new ArrayList<Edge>();
        var pieces = new ArrayList<Piece>();
        nodes.add(new Node(START, at(terrain, start.getX(), start.getZ())));
        Optional<QingjiangFerry.Site> ferrySite = ferry;
        for (var spec : SITES) {
            if (spec.key().equals(FERRY)) {
                var site = ferry.orElseGet(() -> shore(terrain, spec, nodes, random));
                var centre = centre(site.bounds());
                int parent = nearest(nodes, centre, spec.parents());
                nodes.add(new Node(FERRY, at(terrain, centre.getX(), centre.getZ())));
                edges.add(new Edge(parent, nodes.size() - 1));
                ferrySite = Optional.of(site);
                continue;
            }
            var pick = choose(terrain, spec, nodes, random);
            var rotation = Rotation.values()[random.nextInt(Rotation.values().length)];
            nodes.add(new Node(spec.key(), pick.anchor()));
            edges.add(new Edge(pick.parent(), nodes.size() - 1));
            pieces.add(new Piece(Piece.SITE, spec.key(), origin(spec.size(), spec.ground(), rotation, pick.anchor()),
                    rotation, nodes.size() - 1, -1));
        }
        shortcuts(nodes, edges);
        var pavilions = new ArrayList<Optional<Variant>>();
        for (int i = 0; i < edges.size(); i++) {
            pavilions.add(Optional.empty());
        }
        var shrines = new ArrayList<>(pavilions);
        for (int i = 0; i < edges.size(); i++) {
            var edge = edges.get(i);
            var a = nodes.get(edge.a()).anchor();
            var b = nodes.get(edge.b()).anchor();
            boolean trunk = Set.of(nodes.get(edge.a()).key(), nodes.get(edge.b()).key())
                    .equals(Set.of(START, "hui_zhan"));
            var variant = pick(PAVILIONS, trunk ? "trunk" : "path", used(edges, pavilions, i), random);
            var spot = pavilion(terrain, a, b, variant);
            if (spot.isPresent()) {
                pavilions.set(i, Optional.of(variant));
                pieces.add(new Piece(Piece.PAVILION, variant.key(), spot.get().origin(), spot.get().rotation(), -1, i));
                var shrine = shrine(terrain, a, b, spot.get().along(), edges, shrines, i, random);
                if (shrine.isPresent()) {
                    shrines.set(i, variant(shrine.get().variant()));
                    pieces.add(shrine.get());
                }
            }
        }
        return new Result(List.copyOf(nodes), List.copyOf(edges), List.copyOf(pieces), ferrySite,
                System.nanoTime() - began);
    }

    private static BlockPos at(Terrain terrain, int x, int z) {
        return new BlockPos(x, terrain.ground(x, z).floor(), z);
    }

    static BlockPos centre(BoundingBox box) {
        return new BlockPos((box.minX() + box.maxX()) / 2, box.minY(), (box.minZ() + box.maxZ()) / 2);
    }

    /** 模板转好以后，占地中心落在 anchor、模板地面那一层落在 anchor 的高度时，模板原点在哪。 */
    static BlockPos origin(Vec3i size, int ground, Rotation rotation, BlockPos anchor) {
        var centre = StructureTemplate.transform(new BlockPos((size.getX() - 1) / 2, 0, (size.getZ() - 1) / 2),
                Mirror.NONE, rotation, BlockPos.ZERO);
        return new BlockPos(anchor.getX() - centre.getX(), anchor.getY() - ground, anchor.getZ() - centre.getZ());
    }

    /** 模板转好以后在世界里占的范围。 */
    static BoundingBox box(Vec3i size, Rotation rotation, BlockPos origin) {
        var far = StructureTemplate.transform(new BlockPos(size.getX() - 1, size.getY() - 1, size.getZ() - 1),
                Mirror.NONE, rotation, BlockPos.ZERO);
        return BoundingBox.fromCorners(origin, origin.offset(far));
    }

    private static double distance(BlockPos a, BlockPos b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    private static int nearest(List<Node> nodes, BlockPos pos, List<String> preferred) {
        int best = 0;
        for (int i = 1; i < nodes.size(); i++) {
            boolean better = preferred.contains(nodes.get(i).key()) && !preferred.contains(nodes.get(best).key())
                    || preferred.contains(nodes.get(i).key()) == preferred.contains(nodes.get(best).key())
                    && distance(nodes.get(i).anchor(), pos) < distance(nodes.get(best).anchor(), pos);
            best = better ? i : best;
        }
        return best;
    }

    /** 一处地方的概况：占地里干地的中位高度和高低差、水格数，外圈的水格数和最高处。 */
    record Survey(int median, int range, int wet, int samples, int ringWet, int ringHigh, boolean lava, int watery,
                  int ringWatery) {
        /** 外圈像水的点：估计地面在水下的，加上群系像水边的。 */
        int near() {
            return ringWet + ringWatery;
        }
    }

    static Survey survey(Terrain terrain, int x, int z, int half) {
        var dry = new ArrayList<Integer>();
        int wet = 0;
        int watery = 0;
        boolean lava = false;
        for (int i = 0; i < GRID; i++) {
            for (int j = 0; j < GRID; j++) {
                int sx = x - half + 2 * half * i / (GRID - 1);
                int sz = z - half + 2 * half * j / (GRID - 1);
                var ground = terrain.estimate(sx, sz);
                watery += !ground.wet() && terrain.watery(sx, sz) ? 1 : 0;
                lava |= ground.lava();
                if (ground.wet()) {
                    wet++;
                } else {
                    dry.add(ground.floor());
                }
            }
        }
        int ringWet = 0;
        int ringWatery = 0;
        int ringHigh = Integer.MIN_VALUE;
        for (int k = 0; k < RING; k++) {
            double angle = Math.TAU * k / RING;
            int radius = half + RING_MARGIN;
            int sx = x + (int) Math.round(Math.cos(angle) * radius);
            int sz = z + (int) Math.round(Math.sin(angle) * radius);
            var ground = terrain.estimate(sx, sz);
            ringWet += ground.wet() ? 1 : 0;
            ringWatery += !ground.wet() && terrain.watery(sx, sz) ? 1 : 0;
            ringHigh = Math.max(ringHigh, ground.floor());
        }
        dry.sort(Comparator.naturalOrder());
        int median = dry.isEmpty() ? terrain.estimate(x, z).floor() : dry.get(dry.size() / 2);
        int range = dry.isEmpty() ? 0 : dry.getLast() - dry.getFirst();
        return new Survey(median, range, wet, GRID * GRID, ringWet, ringHigh, lava, watery, ringWatery);
    }

    private record Pick(BlockPos anchor, int parent, double score) { }

    /** 按地形给一处候选打分；不合适时给 NaN。 */
    private static double score(Terrain terrain, Spec spec, int x, int z, Survey survey) {
        if (survey.lava()) {
            return Double.NaN;
        }
        double wet = (double) survey.wet() / survey.samples();
        double score = -survey.range();
        if (spec.need() == Need.SHORE) {
            if (wet >= 0.12 && wet <= 0.6) {
                return score / 2 + 40 + survey.ringWet();
            }
            if (wet > 0.6) {
                // 占地多半在水上：岸可能就在旁边，交给实地取样。
                return score / 2 + 10 + survey.ringWet();
            }
            // 估计地面只认海平面以下的水：群系像水边的也留作候选，交给实地取样找岸。
            int watery = survey.watery() + survey.ringWatery();
            return watery >= 2 ? score / 2 + 20 + watery : Double.NaN;
        }
        if (wet > 0.25 || survey.range() > STEEP) {
            return Double.NaN;
        }
        int sea = terrain.generator().getSeaLevel();
        switch (spec.need()) {
            case WATER -> score += survey.near() >= 2 ? 30 : survey.near() == 1 ? 12 : -10;
            case WETLAND -> {
                var biome = terrain.biome(x, survey.median(), z);
                boolean marsh = biome.is(Biomes.SWAMP) || biome.is(Biomes.MANGROVE_SWAMP)
                        || biome.is(BiomeTags.IS_RIVER);
                score += (marsh ? 30 : 0) + (survey.near() >= 2 ? 20 : 0);
            }
            case MOUNTAIN -> score += survey.range() / 2.0 + Math.min(survey.ringHigh() - survey.median(), 40)
                    + Math.clamp((survey.median() - sea) / 2.0, 0, 20);
            // 官道边的客栈：要平，也别爬到山上。
            default -> score -= survey.range() + Math.max(0, survey.median() - sea - ROAD_RISE) / 2.0;
        }
        return survey.median() < sea ? Double.NaN : score;
    }

    private static Pick choose(Terrain terrain, Spec spec, List<Node> nodes, RandomSource random) {
        int half = Math.max(spec.size().getX(), spec.size().getZ()) / 2;
        Pick fallback = null;
        Pick unverified = null;
        boolean wet = spec.need() == Need.WATER || spec.need() == Need.WETLAND;
        for (boolean relaxed : new boolean[] {false, true}) {
            var picks = new ArrayList<Pick>();
            var parents = new ArrayList<Integer>();
            for (var key : spec.parents()) {
                for (int i = 0; i < nodes.size(); i++) {
                    if (nodes.get(i).key().equals(key) && parents.size() < MAX_PARENTS) {
                        parents.add(i);
                    }
                }
            }
            // 没指定挂在哪的，试最近定下的几处；放宽时哪处都试。
            for (int i = nodes.size() - 1; i >= 0 && (relaxed || spec.parents().isEmpty()); i--) {
                if (!parents.contains(i) && (relaxed || parents.size() < MAX_PARENTS)) {
                    parents.add(i);
                }
            }
            for (int parent : parents) {
                if (APART.contains(Set.of(spec.key(), nodes.get(parent).key()))) {
                    continue;
                }
                var from = nodes.get(parent).anchor();
                double turn = random.nextDouble() * Math.TAU;
                int rank = spec.parents().indexOf(nodes.get(parent).key());
                double bonus = rank < 0 ? 0 : 10.0 / (rank + 1);
                for (int i = 0; i < ANGLES; i++) {
                    double angle = turn + Math.TAU * i / ANGLES;
                    for (int radius : RADII) {
                        int x = from.getX() + (int) Math.round(Math.cos(angle) * radius);
                        int z = from.getZ() + (int) Math.round(Math.sin(angle) * radius);
                        if (crowded(nodes, x, z) || terrain.taken(x, z, half)) {
                            continue;
                        }
                        if (fallback == null) {
                            fallback = new Pick(at(terrain, x, z), parent, 0);
                        }
                        if (terrain.village(x, z, half)) {
                            continue;
                        }
                        var survey = survey(terrain, x, z, half);
                        double score = score(terrain, spec, x, z, survey) + bonus - Math.abs(radius - SPACING) / 20.0;
                        if (!Double.isNaN(score)) {
                            picks.add(new Pick(new BlockPos(x, survey.median(), z), parent, score));
                        }
                    }
                }
            }
            picks.sort(Comparator.comparingDouble(Pick::score).reversed());
            // 要贴水的：估计和群系只是线索，按名次实地取样核几处，水列够数的才算。
            for (int k = 0; k < picks.size() && (!wet || k < VERIFY); k++) {
                var pick = picks.get(k);
                if (!wet || touchesWater(terrain, pick.anchor().getX(), pick.anchor().getZ(), half)) {
                    return settle(terrain, pick, half);
                }
            }
            if (unverified == null && !picks.isEmpty()) {
                unverified = picks.getFirst();
            }
        }
        if (unverified != null) {
            if (wet) {
                LOGGER.warn("江湖布局：{} 核了 {} 处候选都不贴水，落在打分最高的一处 {}", spec.name(), VERIFY,
                        unverified.anchor().toShortString());
            }
            return settle(terrain, unverified, half);
        }
        return fallback != null ? fallback : outward(terrain, nodes, half);
    }

    /** 各处四周都放不下时的兜底：不挑地形，从起点一圈圈往外，取头一处不挤别的据点、不压别人占地的。 */
    private static Pick outward(Terrain terrain, List<Node> nodes, int half) {
        var from = nodes.getFirst().anchor();
        for (int ring = 0; ring < OUTWARD_RINGS; ring++) {
            int radius = SPACING + ring * OUTWARD_STEP;
            for (int i = 0; i < ANGLES; i++) {
                double angle = Math.TAU * i / ANGLES;
                int x = from.getX() + (int) Math.round(Math.cos(angle) * radius);
                int z = from.getZ() + (int) Math.round(Math.sin(angle) * radius);
                if (!crowded(nodes, x, z) && !terrain.taken(x, z, half)) {
                    return new Pick(at(terrain, x, z), 0, 0);
                }
            }
        }
        LOGGER.warn("江湖布局：起点四周 {} 格内都有主，照旧落在起点东边", SPACING + OUTWARD_RINGS * OUTWARD_STEP);
        return new Pick(at(terrain, from.getX() + SPACING, from.getZ()), 0, 0);
    }

    private static Pick settle(Terrain terrain, Pick pick, int half) {
        int x = pick.anchor().getX();
        int z = pick.anchor().getZ();
        return new Pick(new BlockPos(x, level(terrain, x, z, half), z), pick.parent(), pick.score());
    }

    /** 实地取样：占地四边往外几格的实算列里够数是水，占地里头又不多半是水，才算真贴着水。 */
    static boolean touchesWater(Terrain terrain, int x, int z, int half) {
        if (shoreWet(terrain, x, z, half) < WET_MIN) {
            return false;
        }
        int inner = 0;
        for (int i = -1; i <= 1; i++) {
            for (int j = -1; j <= 1; j++) {
                inner += terrain.ground(x + i * half / 2, z + j * half / 2).wet() ? 1 : 0;
            }
        }
        return inner <= INNER_WET_MAX;
    }

    /** 占地四边往外 {@link #SHORE_RINGS} 格各一圈、每边 {@link #SIDE_SAMPLES} 列实算地表，有几列是水。 */
    static int shoreWet(Terrain terrain, int x, int z, int half) {
        int wet = 0;
        for (int gap : SHORE_RINGS) {
            int r = half + gap;
            for (int k = 0; k < SIDE_SAMPLES; k++) {
                int t = -r + 2 * r * k / SIDE_SAMPLES;
                wet += terrain.ground(x + t, z - r).wet() ? 1 : 0;
                wet += terrain.ground(x + r, z + t).wet() ? 1 : 0;
                wet += terrain.ground(x - t, z + r).wet() ? 1 : 0;
                wet += terrain.ground(x - r, z - t).wet() ? 1 : 0;
            }
        }
        return wet;
    }

    /** 实算占地里九列干地的中位高度：定下的地方要准，建筑就落在这一层。 */
    private static int level(Terrain terrain, int x, int z, int half) {
        var heights = new ArrayList<Integer>();
        for (int i = -1; i <= 1; i++) {
            for (int j = -1; j <= 1; j++) {
                var ground = terrain.ground(x + i * half / 2, z + j * half / 2);
                if (!ground.wet()) {
                    heights.add(ground.floor());
                }
            }
        }
        if (heights.isEmpty()) {
            return terrain.ground(x, z).floor();
        }
        heights.sort(Comparator.naturalOrder());
        return heights.get(heights.size() / 2);
    }

    private static boolean crowded(List<Node> nodes, int x, int z) {
        for (var node : nodes) {
            if (Math.hypot(node.anchor().getX() - x, node.anchor().getZ() - z) < NEAR) {
                return true;
            }
        }
        return false;
    }

    /** 清江渡：先按占地里有水有岸挑几处候选，再在候选附近照第四段的对岸法找石阶入水的那一行；都找不到就落在干地上。 */
    private static QingjiangFerry.Site shore(Terrain terrain, Spec spec, List<Node> nodes, RandomSource random) {
        int half = Math.max(spec.size().getX(), spec.size().getZ()) / 2;
        var candidates = new ArrayList<Pick>();
        for (int i = 0; i < nodes.size(); i++) {
            if (!spec.parents().contains(nodes.get(i).key())) {
                continue;
            }
            var from = nodes.get(i).anchor();
            double turn = random.nextDouble() * Math.TAU;
            for (int k = 0; k < ANGLES; k++) {
                double angle = turn + Math.TAU * k / ANGLES;
                for (int radius : RADII) {
                    int x = from.getX() + (int) Math.round(Math.cos(angle) * radius);
                    int z = from.getZ() + (int) Math.round(Math.sin(angle) * radius);
                    if (crowded(nodes, x, z) || terrain.occupied(x, z, half)) {
                        continue;
                    }
                    var survey = survey(terrain, x, z, half);
                    double score = score(terrain, spec, x, z, survey) - Math.abs(radius - SPACING) / 20.0;
                    candidates.add(new Pick(new BlockPos(x, survey.median(), z), i, Double.isNaN(score) ? -1e9 : score));
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(Pick::score).reversed());
        // 每处候选：先用估计地面找海平面上的水岸，再实地取样找高处的水陆交界；起点都实算核一遍（最多核几处）。
        int exact = 0;
        var rough = terrain.rough();
        for (int k = 0; k < Math.min(SHORE_TRIES, candidates.size()) && exact < EXACT_TRIES; k++) {
            var probes = probes(terrain, rough, nodes, candidates.get(k).anchor());
            for (var probe : probes.subList(0, Math.min(PROBES_EACH, probes.size()))) {
                if (exact++ >= EXACT_TRIES) {
                    break;
                }
                var found = QingjiangFerry.search(terrain, probe, true /* shoreOnly */);
                if (found.isPresent() && fair(nodes, found.get())) {
                    LOGGER.info("江湖布局：清江渡找岸，第 {} 处候选、第 {} 次实算对上水岸", k + 1, exact);
                    return found.get();
                }
            }
        }
        LOGGER.warn("江湖布局：清江渡前 {} 处候选、{} 次实算都没对上水岸，落在干地上", Math.min(SHORE_TRIES,
                candidates.size()), exact);
        for (int k = 0; k < Math.min(2, candidates.size()); k++) {
            var found = QingjiangFerry.search(terrain, candidates.get(k).anchor(), false /* shoreOnly */);
            if (found.isPresent() && fair(nodes, found.get())) {
                return found.get();
            }
        }
        var pick = choose(terrain, new Spec(FERRY, spec.name(), spec.size(), 0, Need.ROAD, spec.parents()), nodes,
                random);
        var ground = pick.anchor();
        return QingjiangFerry.aligned(ground.north(half), ground.getY() - 3, Rotation.NONE);
    }

    /** 候选附近找岸的起点：估计地面上找得到岸的几处，加上实算取样里挨着干地的水列。 */
    private static List<BlockPos> probes(Terrain terrain, QingjiangFerry.Surface rough, List<Node> nodes,
                                         BlockPos centre) {
        var probes = new ArrayList<BlockPos>();
        for (int dx = -PROBE; dx <= PROBE; dx += PROBE) {
            for (int dz = -PROBE; dz <= PROBE; dz += PROBE) {
                var probe = centre.offset(dx, 0, dz);
                var guess = QingjiangFerry.search(rough, probe, true /* shoreOnly */);
                if (guess.isPresent() && fair(nodes, guess.get())) {
                    probes.add(probe);
                }
            }
        }
        int size = 2 * FIELD_REACH + 1;
        var wet = new boolean[size][size];
        for (int i = 0; i < size; i++) {
            for (int j = 0; j < size; j++) {
                wet[i][j] = terrain.ground(centre.getX() + (i - FIELD_REACH) * FIELD_STEP,
                        centre.getZ() + (j - FIELD_REACH) * FIELD_STEP).wet();
            }
        }
        var field = new ArrayList<BlockPos>();
        for (int i = 0; i < size; i++) {
            for (int j = 0; j < size; j++) {
                // 挨着干地、对面一格还是水：水面够宽（码头江面一侧要伸出十几格），窄河沟不试。
                boolean shore = wet[i][j] && (i > 0 && i < size - 1 && wet[i - 1][j] != wet[i + 1][j]
                        || j > 0 && j < size - 1 && wet[i][j - 1] != wet[i][j + 1]);
                if (shore) {
                    field.add(centre.offset((i - FIELD_REACH) * FIELD_STEP, 0, (j - FIELD_REACH) * FIELD_STEP));
                }
            }
        }
        field.sort(Comparator.comparingDouble(probe -> probe.distSqr(centre)));
        probes.addAll(field);
        return probes;
    }

    private static boolean fair(List<Node> nodes, QingjiangFerry.Site site) {
        var centre = centre(site.bounds());
        return !crowded(nodes, centre.getX(), centre.getZ());
    }

    /** 相对邻域图里不太远的边补上：两处之间没有第三处比它们彼此更近，且不超过千二百格；两家师门之间不补。 */
    private static void shortcuts(List<Node> nodes, List<Edge> edges) {
        for (int a = 0; a < nodes.size(); a++) {
            for (int b = a + 1; b < nodes.size(); b++) {
                int u = a;
                int v = b;
                if (edges.stream().anyMatch(e -> e.a() == u && e.b() == v || e.a() == v && e.b() == u)
                        || APART.contains(Set.of(nodes.get(a).key(), nodes.get(b).key()))) {
                    continue;
                }
                double d = distance(nodes.get(a).anchor(), nodes.get(b).anchor());
                if (d > FAR) {
                    continue;
                }
                boolean relative = true;
                for (int w = 0; w < nodes.size(); w++) {
                    if (w != a && w != b && Math.max(distance(nodes.get(a).anchor(), nodes.get(w).anchor()),
                            distance(nodes.get(b).anchor(), nodes.get(w).anchor())) < d) {
                        relative = false;
                    }
                }
                if (relative) {
                    edges.add(new Edge(a, b));
                }
            }
        }
    }

    /** 和第 i 条连线共一个端点的连线上已经挑了哪些变体：相邻两处不重样。 */
    private static Set<String> used(List<Edge> edges, List<Optional<Variant>> chosen, int i) {
        var used = new HashSet<String>();
        var edge = edges.get(i);
        for (int j = 0; j < edges.size(); j++) {
            var other = edges.get(j);
            if (j != i && (other.a() == edge.a() || other.a() == edge.b() || other.b() == edge.a()
                    || other.b() == edge.b())) {
                chosen.get(j).ifPresent(variant -> used.add(variant.key()));
            }
        }
        return used;
    }

    /** 从变体表里挑一种：合这个场合的先挑，相邻用过的不挑；都用过了就照合不合场合挑第一种。顺序由种子定。 */
    static Variant pick(List<Variant> table, String fit, Set<String> avoid, RandomSource random) {
        var order = new ArrayList<>(table);
        for (int i = order.size() - 1; i > 0; i--) {
            java.util.Collections.swap(order, i, random.nextInt(i + 1));
        }
        order.sort(Comparator.comparing(variant -> !variant.fits().contains(fit)));
        return order.stream().filter(variant -> !avoid.contains(variant.key())).findFirst().orElse(order.getFirst());
    }

    record Spot(BlockPos origin, Rotation rotation, double along) { }

    /**
     * 路亭：连线半道，平地、不压水、不压村子；不合适就沿连线前后挪，最多挪 {@link #SLIDE} 格。
     * 挪遍了还没有（半道是一片水或陡坡），再在连线中间那一半里找；还没有就不放。
     */
    static Optional<Spot> pavilion(Terrain terrain, BlockPos a, BlockPos b, Variant variant) {
        double length = distance(a, b);
        int half = Math.max(variant.size().getX(), variant.size().getZ()) / 2;
        // 先找平地；挪遍了没有，再放宽到坡度三倍的地方，交给整地；还没有，就在连线中间那一半里找。
        int[][] passes = {{PAVILION_RANGE, SLIDE}, {3 * PAVILION_RANGE, SLIDE}, {3 * PAVILION_RANGE, (int) length / 4}};
        for (int[] pass : passes) {
            int range = pass[0];
            for (int k = 0; k <= 2 * pass[1] / SLIDE_STEP; k++) {
                int offset = (k + 1) / 2 * SLIDE_STEP * (k % 2 == 0 ? -1 : 1);
                var spot = flat(terrain, a, b, length / 2 + offset, variant, half, range);
                if (spot.isPresent()) {
                    return spot;
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<Spot> flat(Terrain terrain, BlockPos a, BlockPos b, double along, Variant variant, int half,
                                       int range) {
        double length = distance(a, b);
        double dx = (b.getX() - a.getX()) / length;
        double dz = (b.getZ() - a.getZ()) / length;
        int x = a.getX() + (int) Math.round(dx * along);
        int z = a.getZ() + (int) Math.round(dz * along);
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        for (int[] corner : new int[][] {{0, 0}, {-half, -half}, {half, -half}, {-half, half}, {half, half}}) {
            var ground = terrain.estimate(x + corner[0], z + corner[1]);
            if (ground.wet() || ground.lava()) {
                return Optional.empty();
            }
            low = Math.min(low, ground.floor());
            high = Math.max(high, ground.floor());
        }
        if (high - low > range || terrain.occupied(x, z, half) || terrain.ground(x, z).wet()) {
            return Optional.empty();
        }
        // 亭子的长边顺着连线。
        boolean eastWest = Math.abs(dx) >= Math.abs(dz);
        var rotation = eastWest ? Rotation.NONE : Rotation.CLOCKWISE_90;
        var anchor = new BlockPos(x, level(terrain, x, z, half), z);
        return Optional.of(new Spot(origin(variant.size(), variant.ground(), rotation, anchor), rotation, along));
    }

    /** 土地庙：连线上高低差够大才放，放在最高的那一处（离路亭远一点），每条连线最多一座。 */
    private static Optional<Piece> shrine(Terrain terrain, BlockPos a, BlockPos b, double pavilion, List<Edge> edges,
                                          List<Optional<Variant>> shrines, int edge, RandomSource random) {
        double length = distance(a, b);
        int low = Math.min(a.getY(), b.getY());
        int high = Math.max(a.getY(), b.getY());
        double ridge = -1;
        int top = Integer.MIN_VALUE;
        for (int k = 4; k <= 16; k++) {
            double along = length * k / 20;
            var x = a.getX() + (int) Math.round((b.getX() - a.getX()) * along / length);
            var z = a.getZ() + (int) Math.round((b.getZ() - a.getZ()) * along / length);
            var ground = terrain.estimate(x, z);
            if (ground.wet()) {
                continue;
            }
            low = Math.min(low, ground.floor());
            high = Math.max(high, ground.floor());
            if (Math.abs(along - pavilion) >= SHRINE_GAP && ground.floor() > top) {
                top = ground.floor();
                ridge = along;
            }
        }
        if (high - low < RELIEF || ridge < 0) {
            return Optional.empty();
        }
        int x = a.getX() + (int) Math.round((b.getX() - a.getX()) * ridge / length);
        int z = a.getZ() + (int) Math.round((b.getZ() - a.getZ()) * ridge / length);
        boolean pass = top >= Math.max(a.getY(), b.getY()) + PASS;
        boolean forest = terrain.biome(x, top, z).is(BiomeTags.IS_FOREST)
                || terrain.biome(x, top, z).is(BiomeTags.IS_JUNGLE);
        var variant = pick(SHRINES, pass ? "pass" : forest ? "forest" : "plain", used(edges, shrines, edge), random);
        for (int nudge : new int[] {0, 10, -10, 20, -20}) {
            var spot = flat(terrain, a, b, ridge + nudge, variant, variant.size().getX() / 2, SHRINE_RANGE);
            if (spot.isPresent()) {
                return Optional.of(new Piece(Piece.SHRINE, variant.key(), spot.get().origin(), spot.get().rotation(),
                        -1, edge));
            }
        }
        return Optional.empty();
    }

    /** 从 from 看 to 在哪个方向：八方。 */
    static String bearing(BlockPos from, BlockPos to) {
        double angle = Math.toDegrees(Math.atan2(to.getX() - from.getX(), from.getZ() - to.getZ()));
        int sector = Math.floorMod((int) Math.round(angle / 45), 8);
        return List.of("北", "东北", "东", "东南", "南", "西南", "西", "西北").get(sector);
    }

    /** 大约多少步：一格算一步，取整到百，「约一千二百步」；不到百步说「不足百步」。 */
    static String paces(BlockPos from, BlockPos to) {
        int hundreds = (int) Math.round(distance(from, to) / 100);
        if (hundreds <= 0) {
            return "不足百步";
        }
        var digits = List.of("", "一", "二", "三", "四", "五", "六", "七", "八", "九");
        int thousands = hundreds / 10;
        int rest = hundreds % 10;
        var text = new StringBuilder("约");
        if (thousands > 0) {
            text.append(thousands == 2 ? "两" : digits.get(Math.min(thousands, 9))).append("千");
        }
        if (rest > 0) {
            text.append(digits.get(rest)).append("百");
        }
        return text.append("步").toString();
    }
}
