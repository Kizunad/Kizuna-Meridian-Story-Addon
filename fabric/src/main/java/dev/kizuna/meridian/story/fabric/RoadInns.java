package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 荒路客栈与路边藏货处的世界登记：模板、原点、版本和占用的案号。就近整块放置，不走世界生成。 */
final class RoadInns extends SavedData {
    static final Identifier INN = Identifier.parse("meridian_story:road_inn");
    static final Identifier CACHE = Identifier.parse("meridian_story:road_cache");
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    static final int VERSION = 1;
    /** Gemini 搭的三栋。新店从 {@link #FRESH} 里挑；老档里已经建好的店（Site 上没有 variant）一直是旧灰模。 */
    static final List<Layout> VARIANTS;
    // road_inn 锚点：模板西北下角为原点，前厅朝 +Z。与 handoff 的 grey_models.py 同步。
    // 这些常量是旧灰模里的坐标，同时也是锚点的名字：Site.at(常量) 按这座店的变体查到它自己的坐标。
    static final int INN_WIDTH = 23;
    static final int INN_HEIGHT = 13;
    static final int INN_DEPTH = 19;
    static final int GROUND = 4;
    static final BlockPos ENTRANCE_STEP = new BlockPos(7, 4, 18);
    static final BlockPos FRONT_DOOR = new BlockPos(7, 5, 17);
    static final BlockPos TABLE = new BlockPos(7, 5, 13);
    static final BlockPos BOWL = new BlockPos(7, 6, 13);
    static final BlockPos KEEPER = new BlockPos(7, 5, 12);
    static final BlockPos SEAT = new BlockPos(7, 5, 14);
    static final BlockPos WITNESS = new BlockPos(12, 5, 15);
    static final BlockPos STAFF_A = new BlockPos(3, 5, 14);
    static final BlockPos STAFF_B = new BlockPos(4, 5, 15);
    static final BlockPos BED = new BlockPos(19, 5, 13);
    static final BlockPos BACK_DOOR = new BlockPos(7, 5, 10);
    static final BlockPos YARD = new BlockPos(7, 5, 8);
    static final BlockPos SHED_DOOR = new BlockPos(16, 5, 5);
    static final BlockPos CAPTIVE = new BlockPos(19, 5, 4);
    static final BlockPos HATCH = new BlockPos(4, 4, 7);
    static final List<BlockPos> PACKS = List.of(new BlockPos(3, 1, 3), new BlockPos(6, 1, 3), new BlockPos(9, 1, 3));
    static final BlockPos RUT_START = new BlockPos(11, 4, 0);
    // 前厅：西半边屋内，人站的那一层。
    private static final BoundingBox FRONT_ROOM = new BoundingBox(1, 5, 11, 14, 8, 16);
    /** 旧灰模：老档里 variant 为空的店。 */
    static final Layout GREY = new Layout("", INN, INN_WIDTH, INN_HEIGHT, INN_DEPTH, GROUND, FRONT_ROOM, Map.of());
    /** 新店随机挑的几栋。三栋的外观还在整修，先照旧放灰模；新模板换进来以后改成 {@link #VARIANTS}。 */
    private static final List<Layout> FRESH = List.of(GREY);
    // road_cache 锚点：前缘（+Z）朝来路。
    static final int CACHE_SIZE = 7;
    static final int CACHE_HEIGHT = 4;
    static final BlockPos BUNDLE = new BlockPos(3, 1, 1);
    static final BlockPos STAND = new BlockPos(3, 1, 2);
    static final BlockPos RUT_END = new BlockPos(3, 0, 3);
    static final BlockPos APPROACH = new BlockPos(3, 1, 6);
    static final BlockPos BARREL = new BlockPos(5, 1, 3);
    /** 这么远以内有客栈就复用。新客栈只落在视距外的新地上，复用半径要盖得住（见 {@link HerbLedge}）。 */
    private static final int REUSE = 768;
    private static final int PER_ROUND = 8;
    private static final int BAND = 64;
    static final String INN_CLAIM = "inn";
    static final String CACHE_CLAIM = "cache";
    private static final int LEVEL_LIMIT = 3;
    private static final int CACHE_NEAR = 12;
    private static final int CACHE_FAR = 60;
    private static final int CACHE_STEP = 4;
    private static final int CACHE_SWAY = 6;

    static {
        // 坐标取自各栋 handoff/road-inn-gemini-20261202 的 transcript.txt（助手报的），对着 NBT 核过；几处手标见任务书。
        // 三栋的模板第 6 层是草方块地面，对应灰模的 GROUND。
        VARIANTS = List.of(
                variant("a", 25, 16, 30, new BoundingBox(3, 8, 10, 15, 11, 17), new int[][] {
                        {9, 7, 19}, {9, 8, 18}, {12, 8, 14}, {12, 9, 14}, {12, 8, 13}, {12, 8, 15}, {13, 8, 17},
                        {5, 8, 11}, {9, 8, 13}, {21, 8, 10}, {9, 8, 9}, {9, 7, 6}, {16, 7, 6}, {19, 7, 5},
                        {5, 6, 5}, {6, 2, 5}, {7, 2, 5}, {8, 2, 5}, {9, 6, 0}}),
                variant("b", 26, 17, 28, new BoundingBox(6, 7, 11, 15, 10, 15), new int[][] {
                        {10, 6, 17}, {10, 7, 16}, {10, 7, 13}, {10, 8, 13}, {10, 7, 12}, {10, 7, 14}, {13, 7, 15},
                        {7, 7, 14}, {12, 7, 12}, {19, 7, 12}, {10, 7, 10}, {9, 7, 5}, {16, 7, 5}, {19, 7, 4},
                        {7, 6, 6}, {8, 2, 5}, {8, 2, 4}, {6, 2, 4}, {9, 6, 0}}),
                variant("c", 21, 16, 29, new BoundingBox(3, 7, 11, 9, 10, 16), new int[][] {
                        {6, 6, 18}, {6, 7, 17}, {5, 7, 14}, {5, 8, 14}, {5, 7, 13}, {5, 7, 15}, {4, 7, 14},
                        {7, 7, 13}, {4, 7, 12}, {16, 7, 12}, {6, 7, 10}, {6, 7, 6}, {14, 7, 8}, {17, 7, 3},
                        {4, 6, 6}, {4, 2, 3}, {5, 2, 3}, {3, 2, 5}, {6, 6, 0}}));
    }

    /** 灰模锚点的次序，和 {@link #variant} 里坐标表一一对应。 */
    private static List<BlockPos> anchorOrder() {
        var order = new java.util.ArrayList<>(List.of(ENTRANCE_STEP, FRONT_DOOR, TABLE, BOWL, KEEPER, SEAT, WITNESS,
                STAFF_A, STAFF_B, BED, BACK_DOOR, YARD, SHED_DOOR, CAPTIVE, HATCH));
        order.addAll(PACKS);
        order.add(RUT_START);
        return order;
    }

    private static Layout variant(String name, int width, int height, int depth, BoundingBox frontRoom, int[][] at) {
        var order = anchorOrder();
        if (order.size() != at.length) {
            throw new IllegalStateException("客栈 " + name + " 的锚点表有 " + at.length + " 项，应有 " + order.size());
        }
        var anchors = new HashMap<BlockPos, BlockPos>();
        for (int index = 0; index < at.length; index++) {
            anchors.put(order.get(index), new BlockPos(at[index][0], at[index][1], at[index][2]));
        }
        return new Layout(name, Identifier.parse("meridian_story:road_inn_" + name), width, height, depth, 6, frontRoom,
                Map.copyOf(anchors));
    }

    /**
     * 一栋客栈的模板和锚点。anchors 把灰模锚点（常量）映射到这栋自己的坐标；不在表里的原样用（灰模的表是空的）。
     * ground 是模板里地面那一层：放店时这一层对齐量出来的地面。
     */
    record Layout(String variant, Identifier template, int width, int height, int depth, int ground,
                  BoundingBox frontRoom, Map<BlockPos, BlockPos> anchors) {
        BlockPos local(BlockPos grey) {
            return anchors.getOrDefault(grey, grey);
        }

        static Layout of(String variant) {
            return VARIANTS.stream().filter(layout -> layout.variant().equals(variant)).findFirst().orElse(GREY);
        }
    }

    /** variant 是哪一栋（{@link #VARIANTS}）；老档没有这个字段，读出来是空，按旧灰模走。藏货处的 variant 也是空。 */
    record Site(BlockPos origin, int version, String caseId, String variant) {
        static final Codec<Site> CODEC = RecordCodecBuilder.create(b -> b.group(
                BlockPos.CODEC.fieldOf("origin").forGetter(Site::origin),
                Codec.INT.fieldOf("template_version").forGetter(Site::version),
                Codec.STRING.fieldOf("case").forGetter(Site::caseId),
                Codec.STRING.optionalFieldOf("variant", "").forGetter(Site::variant)
        ).apply(b, Site::new));

        Site(BlockPos origin, int version, String caseId) {
            this(origin, version, caseId, "");
        }

        Layout layout() {
            return Layout.of(variant);
        }

        /** 锚点在世界里的位置：local 给灰模的锚点常量，换成这一栋自己的坐标。 */
        BlockPos at(BlockPos local) {
            return origin.offset(layout().local(local));
        }

        boolean inFrontRoom(BlockPos feet) {
            return layout().frontRoom().isInside(feet.subtract(origin));
        }

        Site withCase(String caseId) {
            return new Site(origin, version, caseId, variant);
        }
    }

    static final Codec<RoadInns> CODEC = RecordCodecBuilder.create(b -> b.group(
            Site.CODEC.listOf().fieldOf("inns").forGetter(data -> List.copyOf(data.inns.values())),
            Site.CODEC.listOf().optionalFieldOf("caches", List.of()).forGetter(data -> List.copyOf(data.caches.values())),
            Site.CODEC.listOf().optionalFieldOf("paving", List.of()).forGetter(data -> List.copyOf(data.paving.values()))
    ).apply(b, RoadInns::new));
    private static final SavedDataType<RoadInns> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:road_inns"), () -> new RoadInns(List.of(), List.of(), List.of()), CODEC, null);
    private final Map<BlockPos, Site> inns = new HashMap<>();
    private final Map<BlockPos, Site> caches = new HashMap<>();
    /** 还在铺的客栈是哪一栋：重开世界接着铺时要认得。老档没铺完的不在这里，是灰模。 */
    private final Map<BlockPos, Site> paving = new HashMap<>();

    private RoadInns(List<Site> inns, List<Site> caches, List<Site> paving) {
        paving.forEach(site -> this.paving.put(site.origin(), site));
        inns.forEach(site -> this.inns.put(site.origin(), site));
        caches.forEach(site -> this.caches.put(site.origin(), site));
    }

    static RoadInns get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    Optional<Site> nearby(BlockPos feet) {
        return inns.values().stream().filter(site -> site.origin().closerThan(feet, REUSE))
                .min(Comparator.comparingDouble(site -> feet.distSqr(site.origin())));
    }

    Optional<Site> inn(long origin) {
        return Optional.ofNullable(inns.get(BlockPos.of(origin)));
    }

    /** 摸底和测试用：这座客栈车辙外最近的一处藏货处。 */
    Optional<BlockPos> cacheNear(BlockPos innOrigin) {
        var start = inn(innOrigin.asLong()).map(site -> site.at(RUT_START)).orElse(innOrigin.offset(RUT_START));
        return caches.keySet().stream().filter(origin -> origin.closerThan(start, CACHE_FAR + CACHE_SIZE * 2))
                .min(Comparator.comparingDouble(origin -> origin.distSqr(start)));
    }

    Optional<Site> cache(long origin) {
        return Optional.ofNullable(caches.get(BlockPos.of(origin)));
    }

    /** 还在铺的这一处是哪一栋；没记的是老档，按灰模。 */
    Layout paving(BlockPos origin) {
        var half = paving.get(origin);
        return half == null ? GREY : half.layout();
    }

    /** 测试用：存一遍再读回来的一份。 */
    RoadInns reloaded() {
        var ops = net.minecraft.nbt.NbtOps.INSTANCE;
        return CODEC.parse(ops, CODEC.encodeStart(ops, this).getOrThrow()).getOrThrow();
    }

    void assign(Site site, String caseId) {
        inns.put(site.origin(), site.withCase(caseId));
        setDirty();
    }

    void release(long origin, String caseId) {
        inn(origin).filter(site -> site.caseId().equals(caseId)).ifPresent(site -> assign(site, ""));
    }

    void releaseCache(long origin, String caseId) {
        var site = caches.get(BlockPos.of(origin));
        if (site != null && site.caseId().equals(caseId)) {
            caches.put(site.origin(), new Site(site.origin(), site.version(), ""));
            setDirty();
        }
    }

    /** 这一格是别的案（或已收场的案）登记的藏货包或地窖包袱。 */
    boolean claimedBySomeoneElse(BlockPos pos, String caseId) {
        boolean cache = caches.values().stream()
                .anyMatch(site -> site.at(BUNDLE).equals(pos) && !site.caseId().equals(caseId));
        boolean cellar = inns.values().stream()
                .anyMatch(site -> !site.caseId().equals(caseId) && PACKS.stream().anyMatch(pack -> site.at(pack).equals(pos)));
        return cache || cellar;
    }

    /**
     * 玩家前方往外找一块没生成过的缓坡干地（{@link FreshGround}），整平放一座客栈并登记；顺带在后院车辙外落一处藏货处，
     * 留给以后的案子用（案子开在人进了前厅以后，那时客栈四周已有人待过，不再是新地）。
     * 选址要几刻：这一次先给空，人以后走进前厅才开场。
     */
    Optional<Site> search(ServerLevel level, BlockPos feet) {
        return search(level, feet, Double.NaN);
    }

    Optional<Site> search(ServerLevel level, BlockPos feet, double heading) {
        if (Paving.busyPrefix(level, INN_CLAIM)) {
            return Optional.empty();
        }
        // 先定这次放哪一栋：占地框要按它的大小量。
        var layout = FRESH.get(level.getRandom().nextInt(FRESH.size()));
        int near = PropSites.frontier(level) + layout.width();
        var rings = new FreshGround.Rings(feet, near, near + BAND, PER_ROUND, heading);
        var scout = new FreshGround.Scout<BlockPos>(rings, level.getSeed() ^ INN.hashCode(),
                center -> innBox(innCorner(center, layout), layout),
                center -> {
                    var corner = innCorner(center, layout);
                    var floor = survey(level, corner.getX(), corner.getZ(), layout.width(), layout.depth(),
                            layout.ground(), layout.height(), false);
                    return floor.isPresent() ? Optional.of(new BlockPos(corner.getX(),
                            floor.getAsInt() - layout.ground(), corner.getZ())) : Optional.empty();
                }, origin -> 0, 1);
        FreshGround.start(level, INN_CLAIM, scout, origin -> raise(level, origin, layout));
        return Optional.empty();
    }

    private static BlockPos innCorner(BlockPos center, Layout layout) {
        return new BlockPos(center.getX() - layout.width() / 2, center.getY(), center.getZ() - layout.depth() / 2);
    }

    private static BoundingBox innBox(BlockPos origin, Layout layout) {
        return new BoundingBox(origin.getX(), 0, origin.getZ(), origin.getX() + layout.width() - 1, 0,
                origin.getZ() + layout.depth() - 1);
    }

    private static BoundingBox cacheBox(BlockPos origin) {
        return new BoundingBox(origin.getX(), 0, origin.getZ(), origin.getX() + CACHE_SIZE - 1, 0,
                origin.getZ() + CACHE_SIZE - 1);
    }

    /**
     * 测试和调试用：在 feet 附近已载入的地上量一块放客栈和藏货处，不查新地（剧情选址走 {@link #search}）。
     */
    Optional<Site> placeAt(ServerLevel level, BlockPos feet, Layout layout) {
        for (int probe = 0; probe < 8; probe++) {
            double angle = Math.TAU * probe / 8;
            int x = feet.getX() + (int) Math.round(36 * Math.cos(angle)) - layout.width() / 2;
            int z = feet.getZ() + (int) Math.round(36 * Math.sin(angle)) - layout.depth() / 2;
            var floor = survey(level, x, z, layout.width(), layout.depth(), layout.ground(), layout.height(),
                    true);
            if (floor.isPresent()) {
                var origin = new BlockPos(x, floor.getAsInt() - layout.ground(), z);
                build(level, layout.template(), origin, layout.height());
                var site = new Site(origin, VERSION, "", layout.variant());
                inns.put(origin, site);
                setDirty();
                layAnywhere(level, site);
                return Optional.of(site);
            }
        }
        return Optional.empty();
    }

    private void layAnywhere(ServerLevel level, Site inn) {
        var start = inn.at(RUT_START);
        for (int distance = CACHE_NEAR; distance <= CACHE_FAR; distance += CACHE_STEP) {
            for (int sway : new int[] {0, -CACHE_SWAY, CACHE_SWAY}) {
                int x = start.getX() + sway - APPROACH.getX();
                int z = start.getZ() - distance - APPROACH.getZ();
                var floor = survey(level, x, z, CACHE_SIZE, CACHE_SIZE);
                if (floor.isPresent()) {
                    var origin = new BlockPos(x, floor.getAsInt(), z);
                    build(level, CACHE, origin, CACHE_HEIGHT);
                    caches.put(origin, new Site(origin, VERSION, ""));
                    setDirty();
                    return;
                }
            }
        }
    }

    /**
     * 选定的地上落客栈：登记成施工中（连同是哪一栋），排进铺设队按时间限一刻一刻铺（{@link Paving}）；铺完登记、
     * 再在车辙外落一处空着的藏货处（藏货处才两百来格，当刻落成）。重开世界时没铺完的由 {@link #resume} 接着铺。
     */
    void raise(ServerLevel level, BlockPos origin, Layout layout) {
        String claim = INN_CLAIM + "/" + origin.asLong();
        var box = innBox(origin, layout);
        paving.put(origin, new Site(origin, VERSION, "", layout.variant()));
        setDirty();
        FreshGround.get(level).begin(claim, box);
        Paving.submit(level, claim, new Build(layout.template(), origin, layout.height(), box),
                () -> finish(level, origin, layout));
    }

    private void finish(ServerLevel level, BlockPos origin, Layout layout) {
        paving.remove(origin);
        var site = new Site(origin, VERSION, "", layout.variant());
        inns.put(origin, site);
        FreshGround.get(level).built(INN_CLAIM + "/" + origin.asLong(), innBox(origin, layout));
        setDirty();
        // 藏货处也分刻找地、分刻落：当刻量地会把车辙外没载入的区块当场生成出来（客栈那一刻 3 秒就卡在这类读取上）。
        Paving.submit(level, CACHE_CLAIM + "-lay/" + origin.asLong(), new CacheLay(site), () -> { });
    }

    /** 藏货处落成：登记成空着的（先留着给以后的案子）。 */
    private void cacheBuilt(ServerLevel level, BlockPos origin) {
        caches.put(origin, new Site(origin, VERSION, ""));
        FreshGround.get(level).built(CACHE_CLAIM + "/" + origin.asLong(), cacheBox(origin));
        setDirty();
    }

    /**
     * 顺着后院车辙往外逐个看候选：先只查登记（不生成区块），过了再申请区块、等后台备好才量；量中了就把这块登记成施工中，
     * 交给 {@link Build} 分刻落。整件活一刻不超过铺设限时。
     */
    private final class CacheLay implements Paving.Job {
        private static final int LOAD_TIMEOUT = 600;
        private final Site inn;
        private int index;
        private BlockPos waiting;
        private int waited;

        CacheLay(Site inn) {
            this.inn = inn;
        }

        private BlockPos candidate(int at) {
            var start = inn.at(RUT_START);
            int[] sways = {0, -CACHE_SWAY, CACHE_SWAY};
            int distance = CACHE_NEAR + (at / sways.length) * CACHE_STEP;
            return new BlockPos(start.getX() + sways[at % sways.length] - APPROACH.getX(), 0,
                    start.getZ() - distance - APPROACH.getZ());
        }

        private boolean exhausted() {
            return CACHE_NEAR + (index / 3) * CACHE_STEP > CACHE_FAR;
        }

        @Override
        public boolean step(ServerLevel level, Paving.Lease lease) {
            var fresh = FreshGround.get(level);
            while (!lease.expired()) {
                if (waiting == null) {
                    if (exhausted()) {
                        LOGGER.info("客栈 {} 车辙外没找到放藏货处的地，先不放", inn.origin().toShortString());
                        return true;
                    }
                    var corner = candidate(index++);
                    var box = cacheBox(corner);
                    boolean unfit = fresh.unfit(level, box).isPresent();
                    Paving.mark("藏货处查新地");
                    if (unfit) {
                        continue;
                    }
                    fresh.surveying(level, box);
                    Paving.mark("藏货处登记新地");
                    waiting = corner;
                    waited = 0;
                }
                var box = cacheBox(waiting);
                var near = Paving.ready(level, box.inflatedBy(1, 0, 1)) ? FreshGround.structuresNow(level, box) : null;
                Paving.mark("藏货处备区块");
                if (near == null) {
                    if (++waited >= LOAD_TIMEOUT) {
                        waiting = null;
                    }
                    return false;
                }
                var corner = waiting;
                waiting = null;
                // 不用 Optional.or(lambda)：头一回在主线程上现生成 lambda 类要几毫秒（12-08 客栈复测采样）。
                boolean taken = fresh.unfit(level, box).isPresent() || near.isPresent();
                Paving.mark("藏货处复查新地");
                if (taken) {
                    continue;
                }
                var floor = survey(level, corner.getX(), corner.getZ(), CACHE_SIZE, CACHE_SIZE, false);
                Paving.mark("藏货处量地");
                if (floor.isPresent()) {
                    raiseCache(level, new BlockPos(corner.getX(), floor.getAsInt(), corner.getZ()));
                    return true;
                }
            }
            return false;
        }
    }

    private void raiseCache(ServerLevel level, BlockPos origin) {
        // 键名用 StringBuilder、收尾用具名类：字符串拼接和 lambda 的调用点头一回链接都在主线程上现生成类（12-08 客栈复测采样）。
        String claim = new StringBuilder(CACHE_CLAIM).append('/').append(origin.asLong()).toString();
        FreshGround.get(level).begin(claim, cacheBox(origin));
        Paving.submit(level, claim, new Build(CACHE, origin, CACHE_HEIGHT, cacheBox(origin)), new CacheBuilt(this, level, origin));
    }

    /** 重开世界后施工中的客栈：接着铺。 */
    static void resume(MinecraftServer server) {
        var level = server.overworld();
        for (var entry : FreshGround.get(level).building()) {
            if (entry.getKey().startsWith(INN_CLAIM + "/") && !Paving.busy(level, entry.getKey())) {
                var origin = BlockPos.of(Long.parseLong(entry.getKey().substring(INN_CLAIM.length() + 1)));
                LOGGER.info("{} 上次没铺完，接着铺", entry.getKey());
                var inns = get(level);
                inns.raise(level, origin, inns.paving(origin));
            } else if (entry.getKey().startsWith(CACHE_CLAIM + "/") && !Paving.busy(level, entry.getKey())) {
                var origin = BlockPos.of(Long.parseLong(entry.getKey().substring(CACHE_CLAIM.length() + 1)));
                LOGGER.info("{} 上次没铺完，接着铺", entry.getKey());
                get(level).raiseCache(level, origin);
            }
        }
    }

    /** 分刻落客栈：先清模板顶以上的树冠和土（一列查一次表），再落模板格（空气也落）。 */
    private record CacheBuilt(RoadInns inns, ServerLevel level, BlockPos origin) implements Runnable {
        @Override
        public void run() {
            inns.cacheBuilt(level, origin);
        }
    }

    private static final class Build implements Paving.Job {
        private final Identifier template;
        private final BlockPos origin;
        private final int height;
        private int cursor;
        private List<net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo> cells;
        private int width;
        private int depth;

        private final Groundwork.TreeSweep sweep;
        private Paving.Job apron;
        /** 落格时顺手记下的占格（世界坐标）和门，落完直接交给门前那一步。 */
        private final it.unimi.dsi.fastutil.longs.LongOpenHashSet own = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        private final java.util.ArrayList<Groundwork.Door> doors = new java.util.ArrayList<>();

        Build(Identifier template, BlockPos origin, int height, BoundingBox box) {
            this.template = template;
            this.origin = origin;
            this.height = height;
            this.sweep = new Groundwork.TreeSweep(box, GroundSettings.current().treeMargin());
            this.area = Groundwork.hold(box);
        }

        private final BoundingBox area;

        @Override
        public boolean step(ServerLevel level, Paving.Lease lease) {
            boolean ready = Paving.ready(level, area);
            Paving.mark("客栈备区块");
            if (!ready) {
                return false;
            }
            boolean swept = sweep.step(level, lease);
            Paving.mark("客栈清树");
            if (!swept) {
                return false;
            }
            if (cells == null) {
                if (!StoryTemplates.ready(template)) {
                    return false;
                }
                var structure = level.getStructureManager().get(template).orElseThrow();
                cells = ((GraveTemplateAccessor) structure).meridianStory$palettes().getFirst().blocks();
                width = structure.getSize().getX();
                depth = structure.getSize().getZ();
                Paving.mark("客栈取模板");
            }
            int columns = width * depth;
            while (cursor < columns + cells.size()) {
                if (lease.expired()) {
                    Paving.mark("客栈落格");
                    return false;
                }
                if (cursor < columns) {
                    clearAbove(level, origin, height, cursor % width, cursor / width);
                } else {
                    var cell = cells.get(cursor - columns);
                    var at = origin.offset(cell.pos());
                    Paving.place(level, at, cell.state(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
                    // 边落边记占格、认门：12-09 终测落完再整份扫一遍几千格，一刻 6.6 ms。
                    if (!cell.state().isAir()) {
                        own.add(at.asLong());
                        var door = Groundwork.door(at, cell.state(), origin.offset(width / 2, 0, depth / 2));
                        if (door != null) {
                            doors.add(door);
                        }
                    }
                }
                cursor++;
            }
            if (apron == null) {
                apron = new Groundwork.Aprons(doors, own);
                Paving.mark("客栈落格并找门");
            }
            boolean done = apron.step(level, lease);
            Paving.mark("客栈门前");
            return done;
        }
    }

    /**
     * 给本案一处藏货处：先找这座客栈车辙外空着的旧藏货处，把包袱补回去；没有才顺车辙往外找一块新地放。
     * 案子开着时人就在客栈里，四周的地多半已有人待过，新放往往不成，所以客栈落成时就先落好一处。
     */
    Optional<Site> placeCache(ServerLevel level, Site inn, String caseId) {
        var start = inn.at(RUT_START);
        var free = caches.values().stream().filter(site -> site.caseId().isEmpty()
                        && site.at(APPROACH).closerThan(start, CACHE_FAR + CACHE_SIZE))
                .min(Comparator.comparingDouble(site -> site.at(APPROACH).distSqr(start)));
        if (free.isPresent()) {
            // 只补包袱那一格（上一案被人取走留下的空气）；别的格不动。
            var bundle = free.get().at(BUNDLE);
            var packed = ((GraveTemplateAccessor) level.getStructureManager().get(CACHE).orElseThrow())
                    .meridianStory$palettes().getFirst().blocks().stream()
                    .filter(cell -> cell.pos().equals(BUNDLE)).findFirst().map(cell -> cell.state())
                    .orElse(Blocks.WOOL.brown().defaultBlockState());
            var state = level.getBlockState(bundle);
            if (!level.isLoaded(bundle) || !state.isAir() && !state.equals(packed)) {
                return Optional.empty();
            }
            level.setBlock(bundle, packed, Block.UPDATE_CLIENTS);
            var site = new Site(free.get().origin(), free.get().version(), caseId);
            caches.put(site.origin(), site);
            setDirty();
            return Optional.of(site);
        }
        return lay(level, inn, caseId);
    }

    /** 顺着后院车辙往外找一块新地放藏货处，登记给 caseId（空是先留着）。 */
    private Optional<Site> lay(ServerLevel level, Site inn, String caseId) {
        var start = inn.at(RUT_START);
        var fresh = FreshGround.get(level);
        for (int distance = CACHE_NEAR; distance <= CACHE_FAR; distance += CACHE_STEP) {
            for (int sway : new int[] {0, -CACHE_SWAY, CACHE_SWAY}) {
                int x = start.getX() + sway - APPROACH.getX();
                int z = start.getZ() - distance - APPROACH.getZ();
                var box = cacheBox(new BlockPos(x, 0, z));
                if (fresh.unfit(level, box).isPresent()) {
                    continue;
                }
                // 开案当刻要用：只量已经载入的地，没载入的先申请区块、跳过，不在这一刻里生成。
                if (!FreshGround.loaded(level, box.inflatedBy(1, 0, 1))) {
                    FreshGround.request(level, box.inflatedBy(1, 0, 1));
                    continue;
                }
                fresh.surveying(level, box);
                var near = FreshGround.structuresNow(level, box);
                if (near == null || near.isPresent()) {
                    // 结构引用还没备好的这一块先跳过（已向后台申请），不在开案这一刻同步生成。
                    continue;
                }
                var floor = survey(level, x, z, CACHE_SIZE, CACHE_SIZE, false);
                if (floor.isPresent()) {
                    var origin = new BlockPos(x, floor.getAsInt(), z);
                    build(level, CACHE, origin, CACHE_HEIGHT);
                    var site = new Site(origin, VERSION, caseId);
                    caches.put(origin, site);
                    fresh.built(CACHE_CLAIM + "/" + origin.asLong(), cacheBox(origin));
                    setDirty();
                    return Optional.of(site);
                }
            }
        }
        return Optional.empty();
    }

    /** 老档迁移：登记过的客栈、藏货处报给新地登记。 */
    void footprints(Footprints.Sink sink) {
        inns.values().forEach(site -> sink.accept(INN_CLAIM + "/" + site.origin().asLong(),
                innBox(site.origin(), site.layout()), FreshGround.State.BUILT));
        caches.keySet().forEach(origin -> sink.accept(CACHE_CLAIM + "/" + origin.asLong(), cacheBox(origin),
                FreshGround.State.BUILT));
    }

    /** 这座店模板里锚点那一格原来是什么方块（掀翻的桌子收场时照原样放回去）；模板里没有这一格就是空气。 */
    static BlockState original(ServerLevel level, Site site, BlockPos anchor) {
        var local = site.layout().local(anchor);
        return ((GraveTemplateAccessor) level.getStructureManager().get(site.layout().template()).orElseThrow())
                .meridianStory$palettes().getFirst().blocks().stream().filter(cell -> cell.pos().equals(local))
                .findFirst().map(cell -> cell.state()).orElse(Blocks.AIR.defaultBlockState());
    }

    static void build(ServerLevel level, Identifier template, BlockPos origin, int height) {
        // 模板连空气格整块落下；模板顶以上的树冠和土一并清掉，免得悬在屋顶上。
        var structure = level.getStructureManager().get(template).orElseThrow();
        var cells = ((GraveTemplateAccessor) structure).meridianStory$palettes().getFirst().blocks();
        var size = structure.getSize();
        for (int x = 0; x < size.getX(); x++) {
            for (int z = 0; z < size.getZ(); z++) {
                clearAbove(level, origin, height, x, z);
            }
        }
        for (var cell : cells) {
            Paving.place(level, origin.offset(cell.pos()), cell.state(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
        }
    }

    /** 模板占地里 (x, z) 这一列，模板顶以上的东西清空（方块实体留着）。 */
    private static void clearAbove(ServerLevel level, BlockPos origin, int height, int x, int z) {
        int top = level.getChunkAt(origin.offset(x, 0, z))
                .getHeight(Heightmap.Types.WORLD_SURFACE, origin.getX() + x, origin.getZ() + z);
        for (int y = top; y >= origin.getY() + height; y--) {
            var pos = new BlockPos(origin.getX() + x, y, origin.getZ() + z);
            if (!level.getBlockState(pos).isAir() && level.getBlockEntity(pos) == null) {
                Paving.place(level, pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
            }
        }
    }

    /**
     * 量一块地：地面取各列中位高，单列高差不超过三格；占地内不能有水、岩浆、冰、方块实体，也不碰原版结构。
     * 合格时返回地面高度，模板地面层落在这一层。
     */
    static OptionalInt survey(ServerLevel level, int west, int north, int width, int depth) {
        return survey(level, west, north, width, depth, true);
    }

    /** 灰模的地面层和高度（藏货处也用它）；structures 见下。 */
    static OptionalInt survey(ServerLevel level, int west, int north, int width, int depth, boolean structures) {
        return survey(level, west, north, width, depth, GROUND, INN_HEIGHT, structures);
    }

    /**
     * 同上；groundLayer、height 给模板的地面层和高度，查方块实体和原版结构的范围跟着变。structures 为假时不查原版结构起点：
     * 分刻选址的几处（客栈 Scout、藏货处 CacheLay、开案补藏货处）已先用 {@link FreshGround#structuresNow} 非阻塞查过，
     * 这里再查，原版会当场把引用到的起点区块生成出来（12-06 实测藏货处量地一步 80–130 ms CPU）。
     */
    static OptionalInt survey(ServerLevel level, int west, int north, int width, int depth, int groundLayer,
                              int height, boolean structures) {
        var border = level.getWorldBorder();
        if (!border.isWithinBounds(west, north) || !border.isWithinBounds(west + width, north + depth)) {
            return OptionalInt.empty();
        }
        int[] ground = new int[width * depth];
        for (int index = 0; index < ground.length; index++) {
            int x = west + index % width;
            int z = north + index / width;
            var pos = new BlockPos.MutableBlockPos(x, top(level, x, z), z);
            while (pos.getY() > level.getMinY() && cover(level.getBlockState(pos))) {
                if (!level.getFluidState(pos).isEmpty()) {
                    return OptionalInt.empty();
                }
                pos.move(0, -1, 0);
            }
            var state = level.getBlockState(pos);
            if (!state.getFluidState().isEmpty() || state.is(BlockTags.ICE)) {
                return OptionalInt.empty();
            }
            ground[index] = pos.getY();
        }
        int[] sorted = ground.clone();
        Arrays.sort(sorted);
        int floor = sorted[ground.length / 2];
        if (Arrays.stream(ground).anyMatch(y -> Math.abs(y - floor) > LEVEL_LIMIT)) {
            return OptionalInt.empty();
        }
        var box = new BoundingBox(west, floor - groundLayer, north, west + width - 1, floor + height,
                north + depth - 1);
        for (int x = SectionPos.blockToSectionCoord(west); x <= SectionPos.blockToSectionCoord(west + width); x++) {
            for (int z = SectionPos.blockToSectionCoord(north); z <= SectionPos.blockToSectionCoord(north + depth); z++) {
                var chunk = level.getChunk(x, z);
                if (chunk.getBlockEntitiesPos().stream().anyMatch(box::isInside)
                        || structures && level.structureManager().startsForStructure(chunk.getPos(), structure -> true).stream()
                                .anyMatch(start -> start.getBoundingBox().intersects(box))) {
                    return OptionalInt.empty();
                }
            }
        }
        return OptionalInt.of(floor);
    }

    private static int top(ServerLevel level, int x, int z) {
        return level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))
                .getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
    }

    private static boolean cover(BlockState state) {
        return state.isAir() || state.is(BlockTags.REPLACEABLE) || state.is(BlockTags.REPLACEABLE_BY_TREES)
                || state.is(BlockTags.LOGS) || state.is(BlockTags.FLOWERS);
    }
}
