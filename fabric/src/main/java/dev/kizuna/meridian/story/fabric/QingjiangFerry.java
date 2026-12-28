package dev.kizuna.meridian.story.fabric;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.fabric.MeridianCommands;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;

/**
 * 清江渡：规划里的旧渡。一个世界一处，石阶码头、清江渡行（蒲守砚的铺面）和船户棚屋三块拼在一起，船娘的渔家小舢板泊在石阶西头。
 * 「放在哪」和「放下」分开：位置由 {@link Chooser} 给出，定下就记进存档、不再变；江湖布局（{@link JianghuLayout}）
 * 在模组初始化时换上自己的选位：离起点村约千格的一段水岸，选位时问生成器定下。原先临时的选位是 {@link #NEARBY_SHORE}：出生点附近找一段水岸，
 * 码头的江面一侧落在真水面上、岸上一侧落在干地上，按水岸朝向转好；找不到水岸时退一步落在平整的干地上，码头自带的江面成了水塘；
 * 超平坦世界没有水岸，不选。放下按区块来：哪一块已经载入就铺哪一块，每刻一块 16×16，岸上自由平整，方块实体和告示牌随模板落下，
 * 不为铺设生成区块。调试指令可以立刻放一座。
 */
final class QingjiangFerry extends SavedData {
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("meridian_story");
    static final Identifier PIER = Identifier.parse("meridian_story:qingjiang/dock_piers");
    static final Identifier DUXING = Identifier.parse("meridian_story:qingjiang/duxing");
    static final Identifier SHACKS = Identifier.parse("meridian_story:qingjiang/chuanhu_shacks");
    static final Identifier SAMPAN = Identifier.parse("meridian_story:qingjiang/fishing_sampan");
    // 以下锚点都在码头模板的坐标里：西北下角为原点，-z 是江面、+z 是岸上；转向以后按同一转法换算。
    /** 岸上码头平台，约战时应约人从这里走下石阶。 */
    static final BlockPos TOP = new BlockPos(22, 25, 30);
    /** 码头平台靠石阶那一格：离她头一级正好在逼近距离以内。 */
    static final BlockPos BRINK = new BlockPos(22, 25, 28);
    /** 她沿阶退步的三处站位：亭下平台、中间一级、水边最低一级。 */
    static final List<BlockPos> STEPS = List.of(new BlockPos(22, 25, 26), new BlockPos(22, 24, 23),
            new BlockPos(22, 23, 21));
    /** 小舢板甲板上她等人的地方。 */
    static final BlockPos DECK = new BlockPos(6, 22, 21);
    /** 小舢板上的木桶：她留着的船钉收在里面。 */
    static final BlockPos NAILS = new BlockPos(5, 22, 21);
    /** 小舢板甲板靠船头的一格，伸手够得着木桶。 */
    static final BlockPos ABOARD = new BlockPos(9, 22, 21);
    private static final BlockPos BOAT = new BlockPos(2, 21, 20);
    private static final BlockPos DUXING_AT = new BlockPos(14, 23, 34);
    private static final BlockPos SHACKS_AT = new BlockPos(-12, 23, 34);
    /** 石阶入水的那一行：选址时对准水岸线。 */
    private static final BlockPos SHORE = new BlockPos(22, 0, 20);
    private static final int WATER_LINE = 21;
    /** 码头模板东西宽 45 格。 */
    static final int PIER_WIDTH = 45;
    static final int GROUND = 24;
    private static final BoundingBox STAIR = new BoundingBox(12, 22, 20, 32, 30, 31);
    private static final BoundingBox PIER_AREA = new BoundingBox(0, 0, 0, 44, 31, 31);
    private static final BoundingBox LAND = new BoundingBox(-14, 0, 26, 46, 0, 57);
    private static final int PIER_TOP = 32;
    private static final int FILL = 6;
    private static final int CLEAR = 21;
    private static final int[] FRONT_X = {4, 12, 20, 28, 36, 42};
    private static final int[] FRONT_Z = {2, 8, 14};
    private static final int[] BACK_X = {-10, 0, 10, 20, 30, 40};
    private static final int[] BACK_Z = {30, 38, 46, 54};
    private static final int LAND_LOW = 4;
    private static final int LAND_HIGH = 10;
    private static final int SHORE_WALK = 24;
    private static final int SETTLE_STEP = 8;
    private static final int FIRST_RADIUS = 32;
    private static final int LAST_RADIUS = 128;
    private static final int OUTER_RADIUS = 256;
    private static final int SITES = 80;
    private static final int PASSES = 3;
    private static final int RETRY_DELAY = 200;
    private static final int VERSION = 1;
    private static final int QUARTER = 4;
    private static final int SHARE = 3;

    private record Piece(Identifier id, BlockPos at, boolean overlay) { }

    /** 清江渡放在哪：试一次，定不下来就给空，下一刻再问；attempt 从 0 起逐次加一。 */
    @FunctionalInterface
    interface Chooser {
        Optional<Site> choose(ServerLevel level, int attempt);
    }

    /** 临时的就近选位：出生点附近找水岸，见 {@link #search}。 */
    static final Chooser NEARBY_SHORE = QingjiangFerry::nearbyShore;
    private static Chooser chooser = NEARBY_SHORE;

    /** 换掉选位（以后的江湖布局在模组初始化时调用）；已经定下位置的世界不受影响。 */
    static void chooseWith(Chooser next) {
        chooser = next;
    }

    /** 已定址、还没动土的渡口不是新地时，往哪挪（江湖布局给）；没有就为空，还在找就给 null，下一刻再问。 */
    @FunctionalInterface
    interface Relocator {
        Optional<Site> relocate(ServerLevel level, Site planned, Paving.Lease lease);
    }

    private static Relocator relocator = (level, planned, lease) -> Optional.empty();

    static void relocateWith(Relocator next) {
        relocator = next;
    }

    private static final List<Piece> PIECES = List.of(new Piece(PIER, BlockPos.ZERO, false),
            new Piece(DUXING, DUXING_AT, false), new Piece(SHACKS, SHACKS_AT, false), new Piece(SAMPAN, BOAT, true));

    private static final Codec<QingjiangFerry> CODEC = RecordCodecBuilder.create(builder -> builder.group(
            BlockPos.CODEC.optionalFieldOf("origin").forGetter(ferry -> ferry.origin),
            Rotation.CODEC.optionalFieldOf("rotation", Rotation.NONE).forGetter(ferry -> ferry.rotation),
            Codec.BOOL.fieldOf("complete").forGetter(ferry -> ferry.complete),
            Codec.INT.optionalFieldOf("tile", 0).forGetter(ferry -> ferry.tile),
            // 老档没有这一项：tile 为 0 的按还没动土处理，开工前查一次新地（见 FreshGround）。
            Codec.BOOL.optionalFieldOf("began", false).forGetter(ferry -> ferry.began),
            Codec.intRange(VERSION, VERSION).fieldOf("template_version").forGetter(ferry -> VERSION)
    ).apply(builder, QingjiangFerry::new));
    private static final SavedDataType<QingjiangFerry> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:qingjiang_ferry"), QingjiangFerry::new, CODEC, null);
    private Optional<BlockPos> origin;
    private Rotation rotation;
    private boolean complete;
    private int tile;
    /** 已动工（开工前的新地检查过了）。 */
    private boolean began;
    private int attempt;
    private long nextTick;
    /** 这次开服以来铺设的耗时：共用、最慢一刻（每刻铺一块区块）。只记在内存里，量耗时用。 */
    long nanos;
    long slowest;
    /** 各件（0 平整，k 第 k 块模板）最慢的一小步，量耗时用。 */
    final long[] slowestSteps = new long[PIECES.size() + 1];
    /** 当前这块区块铺到哪：前 {@link #SLABS} 步分层平整，之后逐块模板、每块从第 from 格接着落。不进存档，重开服从这块的平整重来。 */
    private int phase;
    private int from;
    /** 正在砍的这块区块里的树；砍完才平整。 */
    private Groundwork.TreeSweep trees;
    private boolean felled;
    private List<JianghuBuild> builds;
    private CompletableFuture<List<JianghuBuild>> preparing;
    /** 动工前正在查的新地；查出不是新地、正在等布局给新地方（只记在内存里）。 */
    private FreshGround.Check check;
    private boolean moving;
    /** 从原点往上分几层、每层几格：码头、渡口亭、船户、岸上平整都在原点往上 48 格以内。一层一整块区块，两格高约一千格方块。 */
    private static final int SLAB = 2;
    private static final int SLABS = 24;

    QingjiangFerry() {
        this(Optional.empty(), Rotation.NONE, false /* complete */, 0, false /* began */, VERSION);
    }

    private QingjiangFerry(Optional<BlockPos> origin, Rotation rotation, boolean complete, int tile, boolean began,
                           int version) {
        this.origin = origin;
        this.rotation = rotation;
        this.complete = complete;
        this.tile = tile;
        this.began = began || tile > 0;
    }

    static QingjiangFerry get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    /** 一处清江渡：原点和转向，模板坐标按同一转法换到世界里。 */
    record Site(BlockPos origin, Rotation rotation) {
        BlockPos at(BlockPos local) {
            return origin.offset(StructureTemplate.transform(local, Mirror.NONE, rotation, BlockPos.ZERO));
        }

        Vec3 center(BlockPos local) {
            return Vec3.atCenterOf(at(local));
        }

        BoundingBox box(BoundingBox local) {
            var low = new BlockPos(local.minX(), local.minY(), local.minZ());
            var high = new BlockPos(local.maxX(), local.maxY(), local.maxZ());
            return BoundingBox.fromCorners(at(low), at(high));
        }

        /** 人在石阶这一段上：从岸上码头平台到水边最低一级，踩着台阶跳起来也算；下了水就不算。 */
        boolean onStair(Entity entity) {
            return entity.isAlive() && box(STAIR).isInside(entity.blockPosition());
        }

        /** 三块拼在一起、连同岸上平整的地，在世界里占的范围。 */
        BoundingBox bounds() {
            var all = box(LAND);
            for (var piece : PIECES) {
                all = BoundingBox.encapsulating(all, box(piece.at, piece.id));
            }
            return all;
        }

        private BoundingBox box(BlockPos at, Identifier id) {
            var size = switch (id.getPath()) {
                case "qingjiang/dock_piers" -> new BlockPos(45, 32, 32);
                case "qingjiang/duxing" -> new BlockPos(25, 15, 22);
                case "qingjiang/chuanhu_shacks" -> new BlockPos(25, 10, 20);
                default -> new BlockPos(11, 3, 3);
            };
            return box(BoundingBox.fromCorners(at, at.offset(size).offset(-1, -1, -1)));
        }
    }

    /** 已经铺完的清江渡；还没定位置或还没铺完时为空。 */
    Optional<Site> site() {
        return origin.filter(ignored -> complete).map(pos -> new Site(pos, rotation));
    }

    /** 已经定下的位置，不论铺没铺完；江湖布局接管时先读这里，已有的就沿用。 */
    Optional<Site> planned() {
        return origin.map(pos -> new Site(pos, rotation));
    }

    /** 新地查完、已经动土。 */
    boolean began() {
        return began;
    }

    /** 有人在线时每刻推进一步：没定位置就问一次选位，定了就铺一块已载入的。 */
    void advance(ServerLevel level) {
        advance(level, chooser);
    }

    void advance(ServerLevel level, Chooser choose) {
        long now = level.getGameTime();
        if (complete || now < nextTick) {
            return;
        }
        nextTick = now + 1;
        if (origin.isEmpty()) {
            var chosen = choose.choose(level, attempt++);
            chosen.ifPresent(this::assign);
            if (chosen.isEmpty() && attempt % (SITES * PASSES) == 0) {
                nextTick = now + RETRY_DELAY;
            }
            return;
        }
        var site = new Site(origin.get(), rotation);
        if (!began && !started(level, site)) {
            return;
        }
        var tiles = tiles(site);
        // 一块区块分许多小步：先分层平整，再把四块模板落在这块区块里的格子一份一份落下；每刻按时间限做（见 Paving）。
        var ready = ready(level, site);
        if (ready.isEmpty()) {
            return;
        }
        var builds = ready.get();
        long began = System.nanoTime();
        var lease = Paving.lease(level.getServer());
        while (tile < tiles.size() && !lease.expired()) {
            var next = tiles.get(tile);
            if (level.getChunkSource().getChunkNow(next.x(), next.z()) == null) {
                break;
            }
            StandAside.clear(level, overlap(site, next), site.bounds());
            if (!felled) {
                // 平整会削掉树干、留下浮着的树冠，先把这块区块里的树整棵砍掉；隔壁没载入就等，免得留半边。
                var area = overlap(site, next);
                if (!Groundwork.ready(level, area)) {
                    break;
                }
                if (trees == null) {
                    trees = new Groundwork.TreeSweep(area, 0, builds.getFirst().own());
                }
                if (!trees.step(level, lease)) {
                    break;
                }
                trees = null;
                felled = true;
            }
            long stepBegan = System.nanoTime();
            int part = phase < SLABS ? 0 : phase - SLABS + 1;
            if (phase < SLABS) {
                // 一层四格高、一整块区块，最多上千格：按柱切，租期到了停在下一柱，下刻接着平。
                int reached = level(level, site, slab(level, site, next, phase), from, lease);
                from = reached < 0 ? 0 : reached;
                phase += reached < 0 ? 1 : 0;
            } else {
                var build = builds.get(phase - SLABS);
                long chunk = ChunkPos.pack(next.x(), next.z());
                int total = build.work(chunk);
                int reached = build.step(level, chunk, from, total, lease);
                from = reached < total ? reached : 0;
                phase += reached < total ? 0 : 1;
            }
            slowestSteps[part] = Math.max(slowestSteps[part], System.nanoTime() - stepBegan);
            if (phase >= SLABS + builds.size()) {
                phase = 0;
                felled = false;
                tile++;
            }
        }
        lease.close();
        long spent = System.nanoTime() - began;
        nanos += spent;
        slowest = Math.max(slowest, spent);
        if (tile >= tiles.size()) {
            complete = true;
            FreshGround.get(level).built(JianghuLayout.FERRY_CLAIM, site.bounds());
        }
        setDirty();
    }

    /**
     * 动工前查是不是新地（{@link FreshGround}）：码头一带的区块要么还没生成，要么是定址以后才生成、有人待过的时间没超过
     * {@link GroundSettings#visitTicks()} 的。不过就照定址未动土处理，挪到新地上的岸；挪不开就隔一阵再看。过了登记成施工中。
     */
    private boolean started(ServerLevel level, Site site) {
        var lease = Paving.lease(level.getServer());
        try {
            return started(level, site, lease);
        } finally {
            lease.close();
        }
    }

    private boolean started(ServerLevel level, Site site, Paving.Lease lease) {
        if (!moving) {
            if (check == null) {
                check = new FreshGround.Check(site.bounds(), JianghuLayout.FERRY_CLAIM);
            }
            if (!check.step(level, lease)) {
                return false;
            }
            var checked = check;
            check = null;
            if (checked.unfit().isEmpty()) {
                var fresh = FreshGround.get(level);
                fresh.surveyed(checked);
                fresh.begin(JianghuLayout.FERRY_CLAIM, site.bounds());
                began = true;
                setDirty();
                return true;
            }
            LOGGER.info("清江渡 {} 还没动土，地不是新地（{}），换地方", site.origin().toShortString(), checked.unfit().get());
            moving = true;
        }
        var moved = relocator.relocate(level, site, lease);
        if (moved == null) {
            return false;
        }
        moving = false;
        if (moved.isPresent()) {
            assign(moved.get());
        } else {
            nextTick = level.getGameTime() + RETRY_DELAY * 30L;
        }
        return false;
    }

    /** 老档迁移：已定址的渡口报给新地登记。 */
    void footprints(Footprints.Sink sink) {
        origin.ifPresent(pos -> sink.accept(JianghuLayout.FERRY_CLAIM, new Site(pos, rotation).bounds(),
                complete ? FreshGround.State.BUILT : began ? FreshGround.State.BUILDING
                        : FreshGround.State.RESERVED));
    }

    /**
     * 定下位置：由选位或江湖布局给出，记进存档，之后按区块载入逐块铺；还没铺的那几块等载入了再铺。
     * 原先登记的那一处若已铺过，留在原地，不再算数。
     */
    void assign(Site site) {
        origin = Optional.of(site.origin());
        rotation = site.rotation();
        tile = 0;
        began = false;
        check = null;
        moving = false;
        phase = 0;
        from = 0;
        trees = null;
        felled = false;
        builds = null;
        preparing = null;
        complete = false;
        setDirty();
    }

    /** 立刻在指定处铺完一整座（调试指令与测试用），缺的区块当场载入。 */
    void placeNow(ServerLevel level, Site site) {
        assign(site);
        builds = builds(level.getStructureManager(), site);
        for (var chunk : tiles(site)) {
            level.getChunk(chunk.x(), chunk.z());
            new Groundwork.TreeSweep(overlap(site, chunk), 0, builds.getFirst().own()).finish(level);
            for (int slab = 0; slab < SLABS; slab++) {
                level(level, site, slab(level, site, chunk, slab), 0, null);
            }
            long packed = ChunkPos.pack(chunk.x(), chunk.z());
            for (var build : builds) {
                build.step(level, packed, 0, build.work(packed));
            }
        }
        tile = tiles(site).size();
        complete = true;
        // 调试指令和测试指定的地：不查新地，直接落成、登记。
        FreshGround.get(level).built(JianghuLayout.FERRY_CLAIM, site.bounds());
        setDirty();
    }

    private static List<ChunkPos> tiles(Site site) {
        var bounds = site.bounds();
        var tiles = new ArrayList<ChunkPos>();
        for (int x = bounds.minX() >> 4; x <= bounds.maxX() >> 4; x++) {
            for (int z = bounds.minZ() >> 4; z <= bounds.maxZ() >> 4; z++) {
                tiles.add(new ChunkPos(x, z));
            }
        }
        return tiles;
    }

    /**
     * 四块模板按区块分好格子（只读一次模板、分一次）：码头、渡口亭、船户整块照模板落；小舢板只落船身，
     * 模板里船身周围的空气和水不覆盖码头。方块按搭好时的形状落，不按邻格重算（不牵出隔壁区块）；落到水里能含水的含上水。
     */
    static List<JianghuBuild> builds(StructureTemplateManager manager, Site site) {
        var list = new ArrayList<JianghuBuild>();
        for (var piece : PIECES) {
            list.add(JianghuBuild.cells(manager, piece.id(), site.at(piece.at()), site.rotation(),
                    piece.overlay() ? JianghuBuild.Mode.OVERLAY : JianghuBuild.Mode.WHOLE));
        }
        // 四块的占格并到头一块上：砍树时哪一块的木头都不许动。在后台并好，主线程只查。
        for (int i = 1; i < list.size(); i++) {
            list.getFirst().own().addAll(list.get(i).own());
        }
        return List.copyOf(list);
    }

    /** 分好的格子；头一回读模板、分格子丢到后台（四块模板一起一百多毫秒），读好以前不铺。 */
    private Optional<List<JianghuBuild>> ready(ServerLevel level, Site site) {
        if (builds != null) {
            return Optional.of(builds);
        }
        if (preparing == null) {
            var manager = level.getStructureManager();
            preparing = CompletableFuture.supplyAsync(() -> builds(manager, site));
        }
        if (!preparing.isDone()) {
            return Optional.empty();
        }
        try {
            builds = preparing.join();
        } finally {
            preparing = null;
        }
        return Optional.of(builds);
    }

    /** 整座渡口落在这块区块里的那一片。 */
    private static BoundingBox overlap(Site site, ChunkPos chunk) {
        var bounds = site.bounds();
        return new BoundingBox(Math.max(bounds.minX(), chunk.getMinBlockX()), bounds.minY(), Math.max(bounds.minZ(), chunk.getMinBlockZ()),
                Math.min(bounds.maxX(), chunk.getMaxBlockX()), bounds.maxY(), Math.min(bounds.maxZ(), chunk.getMaxBlockZ()));
    }

    /** 这块区块里第 slab 层（四格高；最底一层往下、最顶一层往上都算进去）。 */
    private static BoundingBox slab(ServerLevel level, Site site, ChunkPos chunk, int slab) {
        int low = slab == 0 ? level.getMinY() : site.origin().getY() + slab * SLAB;
        int high = slab == SLABS - 1 ? level.getMaxY() : site.origin().getY() + (slab + 1) * SLAB - 1;
        return new BoundingBox(chunk.getMinBlockX(), low, chunk.getMinBlockZ(), chunk.getMaxBlockX(), high,
                chunk.getMaxBlockZ());
    }

    /** 从第 start 柱平起；平完返回 -1，租期到了返回下一柱的序号。lease 为 null 时一口气平完（调试指令与测试）。 */
    private static int level(ServerLevel level, Site site, BoundingBox box, int start, Paving.Lease lease) {
        // 岸上自由平整：垫土到码头平台的高度，铺草，上面清空；码头范围内只清模板顶上压着的土石。
        int ground = site.origin().getY() + GROUND;
        int depth = LAND.maxZ() - LAND.minZ() + 1;
        for (int x = LAND.minX(); x <= LAND.maxX(); x++) {
            for (int z = LAND.minZ(); z <= LAND.maxZ(); z++) {
                int index = (x - LAND.minX()) * depth + (z - LAND.minZ());
                if (index < start) {
                    continue;
                }
                var column = site.at(new BlockPos(x, 0, z));
                if (column.getX() < box.minX() || column.getX() > box.maxX() || column.getZ() < box.minZ()
                        || column.getZ() > box.maxZ()) {
                    continue;
                }
                boolean pier = PIER_AREA.isInside(new BlockPos(x, 0, z));
                int from = pier ? site.origin().getY() + PIER_TOP : ground - FILL;
                for (int y = Math.max(from, box.minY()); y <= Math.min(ground + CLEAR, box.maxY()); y++) {
                    var state = y < ground ? Blocks.DIRT.defaultBlockState()
                            : y == ground ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.AIR.defaultBlockState();
                    var pos = new BlockPos(column.getX(), y, column.getZ());
                    if (!level.getBlockState(pos).equals(state)) {
                        // 不按邻格重算形状：区块边上的格子不去读、不去载入隔壁区块。
                        Paving.place(level, pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
                    }
                }
                if (lease != null && lease.expired()) {
                    return index + 1;
                }
            }
        }
        return -1;
    }

    private static Optional<Site> nearbyShore(ServerLevel level, int attempt) {
        if (level.getChunkSource().getGenerator() instanceof FlatLevelSource) {
            return Optional.empty();
        }
        int sequence = attempt % (SITES * PASSES);
        var spawn = level.getRespawnData().globalPos().pos();
        var random = RandomSource.create(level.getSeed() ^ Integer.toUnsignedLong(sequence) * 0x9E3779B9L);
        int pass = sequence / SITES;
        int lo = pass == 1 ? LAST_RADIUS : FIRST_RADIUS;
        int hi = pass == 1 ? OUTER_RADIUS : LAST_RADIUS;
        double angle = random.nextDouble() * Math.TAU;
        int radius = random.nextIntBetweenInclusive(lo + 1, hi - 1);
        int x = spawn.getX() + (int) Math.round(Math.cos(angle) * radius);
        int z = spawn.getZ() + (int) Math.round(Math.sin(angle) * radius);
        return search(level, new BlockPos(x, spawn.getY(), z), pass < 2);
    }

    /** 地表一列：最高的不透水方块或水面在哪一格、是不是水、是不是岩浆；区块没载入时为空，选址不为此生成区块。 */
    record Column(int y, boolean wet, boolean lava) { }

    /** 地表从哪里读：平时读已载入的区块；江湖布局选位时问生成器，不建区块（见 {@link JianghuPlan.Terrain}）。 */
    interface Surface {
        Optional<Column> at(int x, int z);

        /** 这片占地能不能放：不出建筑高度和世界边界。 */
        boolean allows(BoundingBox bounds);

        /** 这一格是不是压着原版结构。 */
        default boolean occupied(BlockPos pos) {
            return false;
        }
    }

    private static Surface loaded(ServerLevel level) {
        return new Surface() {
            @Override
            public Optional<Column> at(int x, int z) {
                return surface(level, x, z);
            }

            @Override
            public boolean allows(BoundingBox bounds) {
                return !level.isOutsideBuildHeight(bounds.minY()) && !level.isOutsideBuildHeight(bounds.maxY() + CLEAR)
                        && level.getWorldBorder().isWithinBounds(new BlockPos(bounds.minX(), 0, bounds.minZ()))
                        && level.getWorldBorder().isWithinBounds(new BlockPos(bounds.maxX(), 0, bounds.maxZ()));
            }

            @Override
            public boolean occupied(BlockPos pos) {
                return level.structureManager().getStructureWithPieceAt(pos, structure -> true).isValid();
            }
        };
    }

    private static Optional<Column> surface(ServerLevel level, int x, int z) {
        if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) {
            return Optional.empty();
        }
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        var fluid = level.getFluidState(new BlockPos(x, top, z));
        return Optional.of(new Column(top, fluid.is(FluidTags.WATER), fluid.is(FluidTags.LAVA)));
    }

    /**
     * 从一处出发找水岸：沿四个方向走，遇到水陆交界就把石阶入水那一行对准交界，码头的岸上一侧朝向干地。
     * 码头江面那一侧四分之三以上要落在同一水面上，岸上一侧四分之三以上要是不太高的干地，不压原版结构、不碰岩浆。
     * 允许退一步时，出发处是干地也行：码头直接落在这块平地上。
     */
    static Optional<Site> search(ServerLevel level, BlockPos probe, boolean shoreOnly) {
        return search(loaded(level), probe, shoreOnly);
    }

    static Optional<Site> search(Surface level, BlockPos probe, boolean shoreOnly) {
        var start = level.at(probe.getX(), probe.getZ());
        if (start.isEmpty() || start.get().lava()) {
            return Optional.empty();
        }
        for (var side : Direction.Plane.HORIZONTAL) {
            for (int step = 1; step <= SHORE_WALK; step++) {
                var next = level.at(probe.getX() + side.getStepX() * step, probe.getZ() + side.getStepZ() * step);
                if (next.isEmpty()) {
                    break;
                }
                if (next.get().wet() == start.get().wet()) {
                    continue;
                }
                var wet = start.get().wet() ? start.get() : next.get();
                var line = start.get().wet() ? probe.relative(side, step - 1) : probe.relative(side, step);
                var land = start.get().wet() ? side : side.getOpposite();
                var site = aligned(line, wet.y(), facing(land));
                if (fits(level, site, wet.y(), true /* shore */)) {
                    return Optional.of(site);
                }
                break;
            }
        }
        if (shoreOnly || start.get().wet()) {
            return Optional.empty();
        }
        int water = start.get().y() - (GROUND - WATER_LINE);
        var site = aligned(probe, water, Rotation.NONE);
        return fits(level, site, water, false /* shore */) ? Optional.of(site) : Optional.empty();
    }

    /** 码头江面那一侧真在水上、岸上一侧是干地：按 {@link #fits} 核这一处。 */
    static boolean shore(Surface level, Site site) {
        return fits(level, site, site.origin().getY() + WATER_LINE, true /* shore */);
    }

    /** 码头江面一侧取样的几处里，江面那一格是水的有几处（铺完以后也能数：码头木桩之间还是水）；共几处见 {@link #frontSamples}。 */
    static int frontWater(ServerLevel level, Site site) {
        int wet = 0;
        for (int x : FRONT_X) {
            for (int z : FRONT_Z) {
                var at = site.at(new BlockPos(x, WATER_LINE, z));
                wet += level.getFluidState(at).is(FluidTags.WATER) ? 1 : 0;
            }
        }
        return wet;
    }

    static int frontSamples() {
        return FRONT_X.length * FRONT_Z.length;
    }

    /**
     * 码头一带外扩 reach 格的区块都载入了没有。找岸时往外走出这一圈的几格读不到就当没岸（见 {@link #search}），
     * 不再多等一圈：视距小的时候那一圈凑不齐，清江渡就一直不开铺。
     */
    static boolean loadedAround(ServerLevel level, Site site, int reach) {
        var area = site.bounds().inflatedBy(reach);
        for (int x = area.minX() >> 4; x <= area.maxX() >> 4; x++) {
            for (int z = area.minZ() >> 4; z <= area.maxZ() >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 落地前对准载入世界里的岸线：预定处本身合适就不动；否则从石阶入水那一行四周 reach 格以内每隔几格出发，
     * 照 {@link #search} 再找，取离预定处最近、free 也认的一处；都找不到为空。区块要先载入（见 {@link #loadedAround}）。
     */
    static Optional<Site> settle(ServerLevel level, Site planned, int reach, Predicate<Site> free) {
        var surface = loaded(level);
        if (shore(surface, planned)) {
            return Optional.of(planned);
        }
        var line = planned.at(SHORE);
        Site best = null;
        for (int dx = -reach; dx <= reach; dx += SETTLE_STEP) {
            for (int dz = -reach; dz <= reach; dz += SETTLE_STEP) {
                var found = search(surface, line.offset(dx, 0, dz), true /* shoreOnly */);
                if (found.filter(free).isPresent() && (best == null || found.get().origin().distSqr(planned.origin())
                        < best.origin().distSqr(planned.origin()))) {
                    best = found.get();
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /** 石阶入水那一行落在 line，江面在 water 那一格。 */
    static Site aligned(BlockPos line, int water, Rotation rotation) {
        var shore = StructureTemplate.transform(SHORE, Mirror.NONE, rotation, BlockPos.ZERO);
        return new Site(new BlockPos(line.getX() - shore.getX(), water - WATER_LINE, line.getZ() - shore.getZ()),
                rotation);
    }

    /** 码头的 +z（岸上）朝 land 时的转法。 */
    static Rotation facing(Direction land) {
        return switch (land) {
            case WEST -> Rotation.CLOCKWISE_90;
            case NORTH -> Rotation.CLOCKWISE_180;
            case EAST -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    private static boolean fits(Surface level, Site site, int water, boolean shore) {
        if (!level.allows(site.bounds())) {
            return false;
        }
        int ground = water + (GROUND - WATER_LINE);
        int front = 0;
        int total = 0;
        for (int x : FRONT_X) {
            for (int z : FRONT_Z) {
                var at = site.at(new BlockPos(x, 0, z));
                var column = level.at(at.getX(), at.getZ());
                if (column.isEmpty() || column.get().lava()) {
                    return false;
                }
                total++;
                boolean good = shore ? column.get().wet() && Math.abs(column.get().y() - water) <= 1
                        : !column.get().wet() && Math.abs(column.get().y() - ground) <= LAND_LOW;
                front += good ? 1 : 0;
            }
        }
        if (front * QUARTER < total * SHARE) {
            return false;
        }
        int back = 0;
        total = 0;
        for (int x : BACK_X) {
            for (int z : BACK_Z) {
                var at = site.at(new BlockPos(x, 0, z));
                var column = level.at(at.getX(), at.getZ());
                if (column.isEmpty() || column.get().lava()) {
                    return false;
                }
                var top = new BlockPos(at.getX(), column.get().y(), at.getZ());
                if (level.occupied(top)) {
                    return false;
                }
                total++;
                int y = column.get().y();
                back += !column.get().wet() && y >= ground - LAND_LOW && y <= ground + LAND_HIGH ? 1 : 0;
            }
        }
        return back * QUARTER >= total * SHARE;
    }

    static void registerCommand() {
        MeridianCommands.register(MeridianCommands.Branch.DEBUG, "qingjiang", MeridianCommands.GAMEMASTER,
                (node, registry) -> node.then(Commands.literal("place")
                        .then(Commands.argument("shore", BlockPosArgument.blockPos())
                                .executes(context -> placeAt(context.getSource(),
                                        BlockPosArgument.getLoadedBlockPos(context, "shore"), 0))
                                .then(Commands.argument("quarter_turns", IntegerArgumentType.integer(0, QUARTER - 1))
                                        .executes(context -> placeAt(context.getSource(),
                                                BlockPosArgument.getLoadedBlockPos(context, "shore"),
                                                IntegerArgumentType.getInteger(context, "quarter_turns")))))));
    }

    /** 调试：石阶入水那一行对准 shore（其高度为江面），顺时针转若干个直角，立刻铺完并登记。 */
    private static int placeAt(CommandSourceStack source, BlockPos shore, int turns) {
        var level = source.getLevel();
        if (level != level.getServer().overworld()) {
            source.sendFailure(Component.literal("清江渡只放在主世界"));
            return 0;
        }
        var rotation = Rotation.values()[turns];
        get(level).placeNow(level, aligned(shore, shore.getY(), rotation));
        source.sendSuccess(() -> Component.literal("已放下清江渡"), false /* broadcastToOps */);
        return 1;
    }
}
