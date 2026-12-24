package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.fabric.MeridianCommands;
import dev.kizuna.meridian.story.fabric.LeitaiPlot.Fit;
import dev.kizuna.meridian.story.fabric.LeitaiPlot.Unfit;
import dev.kizuna.meridian.story.fabric.LeitaiPlot.Unloaded;
import dev.kizuna.meridian.story.server.LeitaiRules;
import dev.kizuna.meridian.story.server.LeitaiRules.Chance;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 论剑观武台的世界登记：哪座村子落过签、台址在哪、建到哪一步。一座村子只落一次签，最多一座台，都记在存档里。
 * 村子第一次有人走近时落签；抽中的在村子外框四边之外量地，取最省工又不太远的一块，门楼朝村子，
 * 整地和落模板分几刻做完。量地一次只看一块：已经载入的先量；没载入的，有人在村子附近时给它申请临时加载票，
 * 等原版在后台把区块备好再量，主线程不同步加载。
 */
final class LeitaiSites extends SavedData {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    /** 占地近边离村子外框的格数，由近到远。 */
    // 近处多半已生成过（有人走近才落签），不是新地就往外推，最远 256 格；再远就不算这座村子的台了。
    private static final List<Integer> GAPS = List.of(16, 24, 32, 40, 48, 64, 96, 128, 160, 192, 224, 256);
    static final String CLAIM = "leitai";
    /** 一刻最多给几块候选查是不是新地（查一块要读几十块区块的状态）。 */
    private static final int FRESH_CHECKS = 4;
    /** 门楼相对村子中线的横移；村子这一边不够宽的横移不取。 */
    private static final List<Integer> SLIDES = List.of(0, -16, 16, -32, 32, -48, 48);
    /** 门楼在模板西边正中。 */
    private static final BlockPos GATE = new BlockPos(0, 0, 25);
    /** 每远一格折成这么多格土方：远 20 格的地要省下 200 格改动才会被选中。 */
    private static final int GAP_WEIGHT = 10;
    /** 已有可用的地、附近又没人、剩下的候选连续这么多刻都没载入，就不再等。 */
    private static final int PATIENCE = 100;
    /** 改动不超过这么多格的地算平地，量到就定，不再比下去。 */
    private static final int EASY_EARTHWORK = 600;
    /** 一刻里最多看这么多块候选地有没有载入。 */
    private static final int LOADED_CHECKS = 8;
    /** 给一块候选地申请了加载票、这么多刻还没备好，就先放下它。 */
    private static final int LOAD_TIMEOUT = 600;
    /** 有人在村子外框外这么多格以内，才为量地申请加载票。 */
    private static final int ATTENDED = 160;
    /** 每秒看一次玩家附近有没有没见过的村子。 */
    private static final int DISCOVER_INTERVAL = 20;
    /** 找村子时看玩家所在区块和四周隔一个区块的八处。 */
    private static final int DISCOVER_STEP = 2;
    /** 视距外再看几圈区块。 */
    private static final int HORIZON = 4;
    /** 整地碰到方块实体停下后，隔十秒再试。 */
    private static final int RETRY_DELAY = 200;
    /** 落完模板等两刻，让原版把钟和砂轮的兴趣点登记完，再去摘。 */
    private static final int SETTLE_TICKS = 2;
    /** 钟在村子外框外这么多格以内，仍算这座村子的钟。 */
    private static final int VILLAGE_MARGIN = 12;
    /** 人和台心的高差在这以内才算走进了这座台，地底下路过的不算。 */
    private static final int NEARBY_HEIGHT = 12;
    private static final double NANOS_PER_MILLI = 1_000_000.0;
    private static Chance villageChance = LeitaiRules.DEFAULT;

    /** 没抽中、量地中、整地中、落模板中、已建成、四边都不宜。 */
    enum Phase { SKIPPED, SCOUTING, GRADING, PLACING, BUILT, UNFIT }

    /** 一块候选地：外框西北角、朝向、离村子多远。 */
    private record Candidate(int west, int north, Rotation rotation, int gap) { }

    /** 施工耗时：用了多少刻、累计多久、最重的一刻多久。 */
    record Clock(int ticks, double totalMillis, double worstMillis) { }

    /** 一座村子的记录。量地和施工的进度只在内存，重开世界后从这一步的头上重来。 */
    static final class Site {
        private static final Codec<Site> CODEC = RecordCodecBuilder.create(builder -> builder.group(
                Codec.LONG.fieldOf("village").forGetter(site -> site.village),
                BoundingBox.CODEC.fieldOf("bounds").forGetter(site -> site.bounds),
                Codec.STRING.xmap(Phase::valueOf, Phase::name).fieldOf("phase").forGetter(site -> site.phase),
                BlockPos.CODEC.optionalFieldOf("north_west").forGetter(site -> site.plot.map(LeitaiPlot::origin)),
                Rotation.CODEC.optionalFieldOf("rotation").forGetter(site -> site.plot.map(LeitaiPlot::rotation))
        ).apply(builder, Site::new));
        private final long village;
        private final BoundingBox bounds;
        private Phase phase;
        private Optional<LeitaiPlot> plot;
        private List<Candidate> pending;
        private Fit best;
        private int bestScore;
        private int turn;
        private int idle;
        private int waited;
        private final Map<String, Integer> tally = new LinkedHashMap<>();
        /** 查过是新地的候选（量之前还会再查一次）。 */
        private final java.util.Set<Candidate> fresh = new java.util.HashSet<>();
        private String rejected = "";
        private int earthwork;
        private int cursor;
        /** 摘村庄兴趣点这一段摘掉了几个（只记日志用，不存档）。 */
        private int detached;
        private long resumeAt;
        private int workedTicks;
        private long workedNanos;
        private long worstNanos;

        private Site(long village, BoundingBox bounds, Phase phase, Optional<BlockPos> origin,
                     Optional<Rotation> rotation) {
            this.village = village;
            this.bounds = bounds;
            this.phase = phase;
            this.plot = origin.map(corner -> new LeitaiPlot(corner, rotation.orElse(Rotation.NONE)));
        }

        Phase phase() {
            return phase;
        }

        Optional<LeitaiPlot> plot() {
            return plot;
        }

        BoundingBox bounds() {
            return bounds;
        }

        /** 定址时估的整地改动格数；重开世界后不再留着。 */
        int earthwork() {
            return earthwork;
        }

        /** 最后一块不宜的地是哪一条不过。 */
        String rejected() {
            return rejected;
        }

        /** 量地到现在的结果：各种原因各几块、还有几块没量。 */
        String tally() {
            int left = 0;
            if (pending != null) {
                left = pending.size();
            }
            return tally + "，没量的 " + left + " 块";
        }

        private void count(String outcome) {
            tally.merge(outcome, 1, Integer::sum);
        }

        Clock clock() {
            return new Clock(workedTicks, workedNanos / NANOS_PER_MILLI, worstNanos / NANOS_PER_MILLI);
        }

        private void worked(long nanos) {
            workedTicks++;
            workedNanos += nanos;
            worstNanos = Math.max(worstNanos, nanos);
        }

        private String describe() {
            String where = plot.map(found -> found.origin().toShortString() + " " + found.rotation().getSerializedName())
                    .orElse("—");
            return "村 " + new ChunkPos(ChunkPos.getX(village), ChunkPos.getZ(village)) + "：" + phase + " " + where;
        }
    }

    static final Codec<LeitaiSites> CODEC = Site.CODEC.listOf()
            .xmap(LeitaiSites::new, data -> List.copyOf(data.sites.values()));
    static final SavedDataType<LeitaiSites> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:leitai_sites"), () -> new LeitaiSites(List.of()), CODEC, null);
    private final Map<Long, Site> sites = new LinkedHashMap<>();
    private final Map<Long, LeitaiStage> stages = new HashMap<>();
    /** 有村子的起点区块还在后台备着，下一刻接着问。 */
    private boolean waiting;

    private LeitaiSites(List<Site> saved) {
        for (Site site : saved) {
            sites.put(site.village, site);
            if (site.phase == Phase.BUILT) {
                index(site);
            }
        }
    }

    static LeitaiSites get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    /** 随包配置读到的几率；数据包重载后换成新的，已经落过签的村子不重抽。 */
    static void configure(Chance chance) {
        villageChance = chance;
    }

    private void index(Site site) {
        var stage = LeitaiStage.of(site.plot.orElseThrow());
        stages.put(stage.center().asLong(), stage);
    }

    Optional<Site> site(long village) {
        return Optional.ofNullable(sites.get(village));
    }

    /** center 正是某座建成的台的台心。 */
    Optional<LeitaiStage> stageAt(BlockPos center) {
        return Optional.ofNullable(stages.get(center.asLong()));
    }

    /** pos 所在的村子旁边那座建成的台。 */
    Optional<LeitaiStage> stageOfVillage(BlockPos pos) {
        for (Site site : sites.values()) {
            var bounds = site.bounds;
            boolean inVillage = pos.getX() >= bounds.minX() - VILLAGE_MARGIN && pos.getX() <= bounds.maxX() + VILLAGE_MARGIN
                    && pos.getZ() >= bounds.minZ() - VILLAGE_MARGIN && pos.getZ() <= bounds.maxZ() + VILLAGE_MARGIN;
            if (site.phase == Phase.BUILT && inVillage) {
                return Optional.of(LeitaiStage.of(site.plot.orElseThrow()));
            }
        }
        return Optional.empty();
    }

    /** 人已经走进哪座建成的台。 */
    Optional<LeitaiStage> stageAround(BlockPos pos) {
        return stages.values().stream()
                .filter(stage -> stage.within(pos) && Math.abs(pos.getY() - stage.center().getY()) <= NEARBY_HEIGHT)
                .findFirst();
    }

    /** 签桌摆在 pos 的那座台。 */
    Optional<LeitaiStage> stageWithTable(BlockPos pos) {
        return stages.values().stream().filter(stage -> stage.table().equals(pos)).findFirst();
    }

    /** pos 落在某座论剑观武台的外框里：建筑里的钟不是村钟。 */
    boolean covers(BlockPos pos) {
        return sites.values().stream().anyMatch(site -> site.plot.filter(plot -> plot.box().isInside(pos)).isPresent());
    }

    /** 给一座村子落签；落过的照旧。village 是村子的固定编号，bounds 是村子的外框。 */
    Phase consider(ServerLevel level, long village, BoundingBox bounds, Chance chance) {
        var known = sites.get(village);
        if (known != null) {
            return known.phase;
        }
        var phase = Phase.SKIPPED;
        if (LeitaiRules.chosen(level.getSeed(), village, chance)) {
            phase = Phase.SCOUTING;
        }
        var site = new Site(village, bounds, phase, Optional.empty(), Optional.empty());
        sites.put(village, site);
        setDirty();
        LOGGER.info("论剑观武台落签 {}，村子外框 {}", site.describe(), bounds);
        return phase;
    }

    /** 指定一块地直接开工，不落签、不比较；这座村子已有记录或地面不宜时不动。 */
    LeitaiPlot.Survey reserve(ServerLevel level, long village, BoundingBox bounds, BlockPos northWest,
                              Rotation rotation) {
        if (sites.containsKey(village)) {
            return new Unfit("这座村子已有记录：" + sites.get(village).describe());
        }
        var survey = LeitaiPlot.survey(level, northWest.getX(), northWest.getZ(), rotation);
        if (survey instanceof Fit fit) {
            var site = new Site(village, bounds, Phase.GRADING, Optional.of(fit.plot().origin()), Optional.of(rotation));
            site.earthwork = fit.earthwork();
            // 调试指令指定的地：不查新地，直接开工。
            FreshGround.get(level).begin(claim(site), fit.plot().reach());
            sites.put(village, site);
            setDirty();
        }
        return survey;
    }

    void tick(ServerLevel level) {
        if (waiting || level.getGameTime() % DISCOVER_INTERVAL == 0) {
            waiting = false;
            discover(level);
        }
        for (Site site : sites.values()) {
            switch (site.phase) {
                case SCOUTING -> scout(level, site);
                case GRADING, PLACING -> build(level, site);
                default -> { }
            }
        }
    }

    private void discover(ServerLevel level) {
        // 玩家脚下和四周的区块里登记着哪些村庄的起点；没见过的才去读起点、落签。
        var structures = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        var found = new ArrayList<Map.Entry<Structure, Long>>();
        for (var player : level.players()) {
            if (player.isSpectator()) {
                continue;
            }
            var here = player.chunkPosition();
            for (int dx = -DISCOVER_STEP; dx <= DISCOVER_STEP; dx += DISCOVER_STEP) {
                for (int dz = -DISCOVER_STEP; dz <= DISCOVER_STEP; dz += DISCOVER_STEP) {
                    int x = here.x() + dx;
                    int z = here.z() + dz;
                    if (!Paving.loaded(level, x, z)) {
                        continue;
                    }
                    for (var reference : level.getChunk(x, z).getAllReferences().entrySet()) {
                        if (!structures.wrapAsHolder(reference.getKey()).is(StructureTags.VILLAGE)) {
                            continue;
                        }
                        for (long start : reference.getValue()) {
                            found.add(Map.entry(reference.getKey(), start));
                        }
                    }
                }
            }
        }
        horizon(level, structures, found);
        for (var entry : found) {
            if (!sites.containsKey(entry.getValue())) {
                villageBounds(level, entry.getKey(), entry.getValue())
                        .ifPresent(bounds -> consider(level, entry.getValue(), bounds, villageChance));
            }
        }
    }

    /**
     * 视距外一圈：生成器给邻块备着的半成品区块（结构起点已定、还没到 FULL）里也看村庄起点。
     * 这样村子四周还没生成的时候就落签，台多半还能建在村旁的新地上。只看已在内存里的，不为此载入区块。
     */
    private static void horizon(ServerLevel level, net.minecraft.core.Registry<Structure> structures,
                                List<Map.Entry<Structure, Long>> found) {
        int view = level.getServer().getPlayerList().getViewDistance();
        for (var player : level.players()) {
            if (player.isSpectator()) {
                continue;
            }
            var here = player.chunkPosition();
            for (int ring = view + 1; ring <= view + HORIZON; ring++) {
                for (int step = -ring; step <= ring; step += DISCOVER_STEP) {
                    for (var at : new int[][] {{step, -ring}, {step, ring}, {-ring, step}, {ring, step}}) {
                        var chunk = ChunkPeek.at(level, here.x() + at[0], here.z() + at[1], ChunkStatus.STRUCTURE_STARTS);
                        if (chunk == null) {
                            continue;
                        }
                        for (var start : chunk.getAllStarts().entrySet()) {
                            if (structures.wrapAsHolder(start.getKey()).is(StructureTags.VILLAGE)
                                    && start.getValue().isValid()) {
                                found.add(Map.entry(start.getKey(), start.getValue().getChunkPos().pack()));
                            }
                        }
                    }
                }
            }
        }
    }

    private Optional<BoundingBox> villageBounds(ServerLevel level, Structure structure, long startChunk) {
        // 村子的外框取各部件外框的并集；结构起点自带的外框为了地形过渡多放了一圈，不用它。
        var chunk = ChunkPeek.request(level, ChunkPos.getX(startChunk), ChunkPos.getZ(startChunk),
                ChunkStatus.STRUCTURE_STARTS);
        if (chunk == null) {
            waiting = true;
            return Optional.empty();
        }
        var start = chunk.getStartForStructure(structure);
        if (start == null || !start.isValid()) {
            return Optional.empty();
        }
        return BoundingBox.encapsulatingBoxes(start.getPieces().stream().map(StructurePiece::getBoundingBox).toList());
    }

    private static List<Candidate> candidates(BoundingBox bounds) {
        var center = bounds.getCenter();
        var list = new ArrayList<Candidate>();
        for (int gap : GAPS) {
            for (var side : Direction.Plane.HORIZONTAL) {
                var rotation = facing(side.getOpposite());
                var probe = new LeitaiPlot(BlockPos.ZERO, rotation);
                var gate = probe.world(GATE);
                boolean alongZ = side.getAxis() == Direction.Axis.X;
                int halfSide = bounds.getXSpan() / 2;
                if (alongZ) {
                    halfSide = bounds.getZSpan() / 2;
                }
                for (int slide : SLIDES) {
                    if (Math.abs(slide) > halfSide) {
                        continue;
                    }
                    int west = center.getX() + slide - gate.getX();
                    int north = center.getZ() + slide - gate.getZ();
                    switch (side) {
                        case EAST -> west = bounds.maxX() + 1 + gap;
                        case WEST -> west = bounds.minX() - gap - probe.spanX();
                        case SOUTH -> north = bounds.maxZ() + 1 + gap;
                        default -> north = bounds.minZ() - gap - probe.spanZ();
                    }
                    list.add(new Candidate(west, north, rotation, gap));
                }
            }
        }
        return list;
    }

    /** 模板的门楼朝西；转到门楼朝 toward 的那个转法。 */
    static Rotation facing(Direction toward) {
        for (Rotation rotation : Rotation.values()) {
            if (rotation.rotate(Direction.WEST) == toward) {
                return rotation;
            }
        }
        throw new IllegalArgumentException("门楼只能朝水平四向：" + toward);
    }

    private void scout(ServerLevel level, Site site) {
        // 一刻量一块：先挑已经载入的；都没载入而村子附近有人，就给排在最前的一块申请加载票，等它备好。
        // 量到平地当场就定；全量完取最省工的；附近没人、剩下的又迟迟不载入时，有可用的地就不再等。
        if (site.pending == null) {
            site.pending = candidates(site.bounds);
        }
        prune(level, site);
        var ready = loadedCandidate(level, site);
        if (ready.isPresent()) {
            measure(level, site, ready.get());
        } else if (!site.pending.isEmpty() && attended(level, site)) {
            var next = site.pending.getFirst();
            var flat = new LeitaiPlot(new BlockPos(next.west(), 0, next.north()), next.rotation());
            // 申请加载票之前把要生成的区块记成剧情生成（见 FreshGround）。
            FreshGround.get(level).surveying(level, flat.reach());
            flat.request(level);
            if (++site.waited >= LOAD_TIMEOUT) {
                site.pending.remove(next);
                site.count("区块没备好");
                site.waited = 0;
            }
        } else {
            site.idle++;
        }
        boolean measured = site.pending.isEmpty();
        boolean easy = site.best != null && site.best.earthwork() <= EASY_EARTHWORK;
        if (site.best != null && (measured || easy || site.idle >= PATIENCE)) {
            site.plot = Optional.of(site.best.plot());
            site.earthwork = site.best.earthwork();
            site.phase = Phase.GRADING;
            FreshGround.get(level).begin(claim(site), site.best.plot().reach());
            site.cursor = 0;
            setDirty();
            LOGGER.info("论剑观武台定址 {}，整地改动约 {} 格；量地 {}", site.describe(), site.earthwork, site.tally());
        } else if (measured) {
            site.phase = Phase.UNFIT;
            setDirty();
            LOGGER.info("论剑观武台 {}：四边都没有合适的地，量地 {}；最后一块：{}", site.describe(), site.tally(),
                    site.rejected);
        }
    }

    /** 摸底和测试读：这座村子的台记录。 */
    Optional<Site> siteOf(long village) {
        return Optional.ofNullable(sites.get(village));
    }

    private static String claim(Site site) {
        return CLAIM + "/" + site.village;
    }

    /** 排在前面、还没查过的候选先查是不是新地，不是就拿掉（不生成区块）。 */
    private static void prune(ServerLevel level, Site site) {
        var fresh = FreshGround.get(level);
        int checked = 0;
        for (var iterator = site.pending.iterator(); iterator.hasNext() && checked < FRESH_CHECKS; ) {
            var candidate = iterator.next();
            if (site.fresh.contains(candidate)) {
                continue;
            }
            checked++;
            var flat = new LeitaiPlot(new BlockPos(candidate.west(), 0, candidate.north()), candidate.rotation());
            var unfit = flat.withinBorder(level) ? fresh.unfit(level, flat.reach(), claim(site)) : Optional.<String>empty();
            if (unfit.isPresent()) {
                site.rejected = unfit.get();
                site.count(unfit.get().split("：")[0]);
                iterator.remove();
            } else {
                site.fresh.add(candidate);
            }
        }
    }

    private static Optional<Candidate> loadedCandidate(ServerLevel level, Site site) {
        int size = site.pending.size();
        for (int checked = 0; checked < Math.min(LOADED_CHECKS, size); checked++) {
            var candidate = site.pending.get((site.turn + checked) % size);
            if (!site.fresh.contains(candidate)) {
                continue;
            }
            var flat = new LeitaiPlot(new BlockPos(candidate.west(), 0, candidate.north()), candidate.rotation());
            // 出了世界边界的不用等区块，量一下就记成不宜。
            if (!flat.withinBorder(level) || LeitaiPlot.loaded(level, flat.reach())) {
                return Optional.of(candidate);
            }
        }
        site.turn += LOADED_CHECKS;
        return Optional.empty();
    }

    private static void measure(ServerLevel level, Site site, Candidate candidate) {
        site.idle = 0;
        site.waited = 0;
        var flat = new LeitaiPlot(new BlockPos(candidate.west(), 0, candidate.north()), candidate.rotation());
        // 出了世界边界的交给量地记成不宜，不去读边界外的区块。
        var near = !flat.withinBorder(level) ? Optional.<String>empty()
                : FreshGround.structuresNow(level, flat.reach());
        if (near == null) {
            // 外扩边的结构引用还在后台备：这块先留着，下一刻再量。
            site.count("区块没备好");
            return;
        }
        var stale = !flat.withinBorder(level) ? Optional.<String>empty()
                : FreshGround.get(level).unfit(level, flat.reach(), claim(site)).or(() -> near);
        if (stale.isPresent()) {
            site.rejected = stale.get();
            site.count(stale.get().split("：")[0]);
            site.pending.remove(candidate);
            return;
        }
        switch (LeitaiPlot.survey(level, candidate.west(), candidate.north(), candidate.rotation())) {
            case Unloaded waiting -> site.count("区块没备好");
            case Unfit unfit -> {
                site.rejected = unfit.reason();
                // 原因里冒号前面是哪一条，后面是具体坐标；统计只按哪一条分。
                site.count(unfit.reason().split("：")[0]);
                LOGGER.debug("论剑观武台 {} 候选 {} {}：{}", site.describe(), candidate.west(), candidate.north(),
                        unfit.reason());
            }
            case Fit fit -> {
                site.count("可用");
                int score = fit.earthwork() + candidate.gap() * GAP_WEIGHT;
                if (site.best == null || score < site.bestScore) {
                    site.best = fit;
                    site.bestScore = score;
                }
            }
        }
        site.pending.remove(candidate);
    }

    private static boolean attended(ServerLevel level, Site site) {
        // 村子多在视距外刚露出结构起点时就落签（见 discover），有人在视距外这一圈以内就为量地申请加载票。
        int attended = ATTENDED + PropSites.frontier(level);
        var bounds = site.bounds;
        for (var player : level.players()) {
            var at = player.blockPosition();
            boolean near = at.getX() >= bounds.minX() - attended && at.getX() <= bounds.maxX() + attended
                    && at.getZ() >= bounds.minZ() - attended && at.getZ() <= bounds.maxZ() + attended;
            if (near && !player.isSpectator()) {
                return true;
            }
        }
        return false;
    }

    private void build(ServerLevel level, Site site) {
        // 先整地，一刻按时间限整一批列；再按层落模板格，同样按时间限；最后摘掉村庄兴趣点、登记台面。
        // 施工期间每刻给这块地续上加载票，人走开了也把它做完；区块还没备好的那几刻先等着。
        var plot = site.plot.orElseThrow();
        long tick = level.getGameTime();
        plot.request(level);
        if (tick < site.resumeAt || !LeitaiPlot.loaded(level, plot.reach()) || !StoryTemplates.ready(LeitaiPlot.TEMPLATE)) {
            return;
        }
        long started = System.nanoTime();
        var lease = Paving.lease(level.getServer());
        try {
            if (site.phase == Phase.GRADING) {
                while (site.cursor < plot.columns() && !lease.expired()) {
                    boolean graded = plot.grade(level, site.cursor);
                    Paving.mark("擂台整地");
                    if (!graded) {
                        site.resumeAt = tick + RETRY_DELAY;
                        break;
                    }
                    site.cursor++;
                }
                if (site.cursor == plot.columns()) {
                    site.phase = Phase.PLACING;
                    site.cursor = 0;
                    setDirty();
                }
                return;
            }
            var cells = plot.cells(level);
            Paving.mark("擂台取格");
            if (site.cursor < cells.size()) {
                while (site.cursor < cells.size() && (!lease.expired()
                        || site.cursor > 0 && Paving.holds(cells.get(site.cursor - 1), cells.get(site.cursor)))) {
                    plot.placeCell(level, cells.get(site.cursor));
                    site.cursor++;
                }
                Paving.mark("擂台落格");
            } else if (site.cursor < cells.size() + SETTLE_TICKS) {
                site.cursor++;
            } else {
                // 摘村庄兴趣点也按租期分刻：一口气扫全模板一刻要 5 ms CPU（12-06 丘陵 GameTest）。
                int from = site.cursor - cells.size() - SETTLE_TICKS;
                int at = from;
                while (at < cells.size() && !lease.expired()) {
                    if (plot.detachFromVillage(level, cells.get(at))) {
                        site.detached++;
                    }
                    at++;
                }
                site.cursor = cells.size() + SETTLE_TICKS + at;
                Paving.mark("擂台摘兴趣点");
                if (at < cells.size() || at > from) {
                    // 全摘完了也先停一刻，登记单独占下一刻，不叠在摘兴趣点后面。
                    return;
                }
                site.phase = Phase.BUILT;
                FreshGround.get(level).built(claim(site), plot.reach());
                index(site);
                setDirty();
            }
        } finally {
            lease.close();
            site.worked(System.nanoTime() - started);
        }
        if (site.phase == Phase.BUILT) {
            // 收了账才写日志：log4j 隔一阵要现拼一次时间格式，写在租期里那一刻多出 2 ms 多（12-10 整仓 3.48 ms、12-11 客户端前置 2.99 ms，采样都停在这一行）。
            var clock = site.clock();
            LOGGER.info("论剑观武台建成 {}，摘掉村庄兴趣点 {} 个；施工 {} 刻，累计 {} 毫秒，最重一刻 {} 毫秒",
                    site.describe(), site.detached, clock.ticks(), Math.round(clock.totalMillis()),
                    Math.round(clock.worstMillis()));
        }
    }

    /** 老档迁移：已定址的台报给新地登记（建成的、施工中的）。 */
    void footprints(Footprints.Sink sink) {
        for (Site site : sites.values()) {
            site.plot.ifPresent(plot -> sink.accept(claim(site), plot.reach(),
                    site.phase == Phase.BUILT ? FreshGround.State.BUILT : FreshGround.State.BUILDING));
        }
    }

    static void registerCommand() {
        MeridianCommands.register(MeridianCommands.Branch.DEBUG, "leitai", MeridianCommands.GAMEMASTER,
                (node, registry) -> node
                        .then(Commands.literal("list").executes(context -> list(context.getSource())))
                        .then(Commands.literal("here").executes(context -> here(context.getSource())))
                        .then(Commands.literal("reserve")
                                .then(Commands.argument("north_west", BlockPosArgument.blockPos())
                                        .executes(context -> reserveAt(context.getSource(),
                                                BlockPosArgument.getLoadedBlockPos(context, "north_west"))))));
    }

    private static int list(CommandSourceStack source) {
        var sites = get(source.getLevel()).sites.values();
        if (sites.isEmpty()) {
            source.sendSuccess(() -> Component.literal("还没有村子落过论剑观武台的签"), false /* broadcastToOps */);
        }
        for (Site site : sites) {
            source.sendSuccess(() -> Component.literal(site.describe()), false /* broadcastToOps */);
        }
        return sites.size();
    }

    private static int here(CommandSourceStack source) {
        // 脚下这座村子不看几率直接抽中：没落过签的现在落，没抽中的改成量地。
        var level = source.getLevel();
        var pos = BlockPos.containing(source.getPosition());
        var start = level.structureManager().getStructureWithPieceAt(pos, StructureTags.VILLAGE);
        if (level != level.getServer().overworld() || !start.isValid()) {
            source.sendFailure(Component.literal("脚下不是主世界的原版村庄"));
            return 0;
        }
        var sites = get(level);
        long village = start.getChunkPos().pack();
        var bounds = sites.villageBounds(level, start.getStructure(), village);
        if (bounds.isEmpty()) {
            source.sendFailure(Component.literal("这座村子的起点还没载入，过一会儿再试"));
            return 0;
        }
        sites.consider(level, village, bounds.get(), new Chance(1, 1));
        var site = sites.sites.get(village);
        if (site.phase == Phase.SKIPPED) {
            site.phase = Phase.SCOUTING;
            sites.setDirty();
        }
        source.sendSuccess(() -> Component.literal(site.describe()), false /* broadcastToOps */);
        return 1;
    }

    private static int reserveAt(CommandSourceStack source, BlockPos northWest) {
        // 没有原版村庄的世界里试放：门楼朝西，把执行者站的地方当作村子。台基高度由整地取，不看参数里的 y。
        var level = source.getLevel();
        if (level != level.getServer().overworld()) {
            source.sendFailure(Component.literal("只能在主世界放论剑观武台"));
            return 0;
        }
        var bounds = new BoundingBox(BlockPos.containing(source.getPosition()));
        return switch (get(level).reserve(level, northWest.asLong(), bounds, northWest, Rotation.NONE)) {
            case Unfit unfit -> {
                source.sendFailure(Component.literal("地面不宜：" + unfit.reason()));
                yield 0;
            }
            case Unloaded waiting -> {
                source.sendFailure(Component.literal("这块地所在的区块还没载入"));
                yield 0;
            }
            case Fit fit -> {
                String claimed = "已定址 " + fit.plot().origin().toShortString() + "，整地改动约 " + fit.earthwork() + " 格";
                source.sendSuccess(() -> Component.literal(claimed), false /* broadcastToOps */);
                yield 1;
            }
        };
    }
}
