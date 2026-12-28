package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.fabric.MeridianCommands;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 江湖布局简版：起点村和六处武侠据点的位置、直线连法、路亭和土地庙，定下就记进存档、不再变。
 * 新世界有人在线时先在后台定布局（{@link JianghuPlan}，只问生成器），定好以后：
 * 清江渡的位置交给 {@link QingjiangFerry} 自己铺；其余据点、路亭、土地庙按区块载入逐块铺（{@link JianghuBuild}），
 * 铺设每刻按时间限（见 {@link Paving}），不为铺设生成区块；起点村钟边和每处据点门口各立一块路标，写相邻几处的方向和大约步数；
 * 路亭里的告示牌改写成两头去哪、多远（原字挪到背面）。超平坦世界不布局。不铺路、不搭桥。
 */
final class JianghuLayout extends SavedData {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    /** 清江渡落地前在预定处四周多远以内对岸线。 */
    static final int SETTLE_REACH = 32;
    static final int SITE_APRON = 6;
    static final int SMALL_APRON = 3;
    /** 路标离据点占地边几格。 */
    static final int POST_GAP = 3;
    private static final int POST_SEARCH = 4;
    private static final int BELL_SEARCH = 48;
    private static final int START_AREA = 2;
    private static final int SLOW = 20;
    private static final int RETRY = 6000;
    private static final int VERSION = 1;
    private static final int LINES = 4;

    /** 一件要放的建筑和它还没铺的区块。 */
    static final class Piece {
        private static final Codec<Piece> CODEC = RecordCodecBuilder.create(builder -> builder.group(
                Codec.STRING.fieldOf("kind").forGetter(piece -> piece.plan.kind()),
                Codec.STRING.fieldOf("variant").forGetter(piece -> piece.plan.variant()),
                BlockPos.CODEC.fieldOf("origin").forGetter(piece -> piece.plan.origin()),
                Rotation.CODEC.fieldOf("rotation").forGetter(piece -> piece.plan.rotation()),
                Codec.INT.fieldOf("node").forGetter(piece -> piece.plan.node()),
                Codec.INT.fieldOf("edge").forGetter(piece -> piece.plan.edge()),
                Codec.LONG.listOf().fieldOf("pending").forGetter(piece -> piece.pending),
                Codec.BOOL.fieldOf("swept").forGetter(piece -> piece.swept),
                Codec.LONG.optionalFieldOf("nanos", 0L).forGetter(piece -> piece.nanos),
                Codec.BOOL.optionalFieldOf("abandoned", false).forGetter(piece -> piece.abandoned)
        ).apply(builder, (kind, variant, origin, rotation, node, edge, pending, swept, nanos, abandoned) -> {
            var piece = new Piece(new JianghuPlan.Piece(kind, variant, origin, rotation, node, edge), pending, swept,
                    nanos);
            piece.abandoned = abandoned;
            return piece;
        }));
        final JianghuPlan.Piece plan;
        final List<Long> pending;
        boolean swept;
        long nanos;
        /** 地不是新地、又挪不开，这一件不放了（路亭、土地庙；据点挪不开时也记在这里）。 */
        boolean abandoned;
        /** 这次开服以来：最慢一刻、动过工的刻数、后台读模板用了多久（只记在内存里，量耗时用）。 */
        long slowest;
        int ticks;
        long prepared;

        Piece(JianghuPlan.Piece plan, List<Long> pending, boolean swept, long nanos) {
            this.plan = plan;
            this.pending = new ArrayList<>(pending);
            this.swept = swept;
            this.nanos = nanos;
        }

        boolean done() {
            return pending.isEmpty();
        }

        int ground() {
            return JianghuPlan.spec(plan.variant()).map(JianghuPlan.Spec::ground)
                    .or(() -> JianghuPlan.variant(plan.variant()).map(JianghuPlan.Variant::ground)).orElse(0);
        }

        net.minecraft.core.Vec3i size() {
            return JianghuPlan.spec(plan.variant()).map(JianghuPlan.Spec::size)
                    .or(() -> JianghuPlan.variant(plan.variant()).map(JianghuPlan.Variant::size)).orElseThrow();
        }

        int apron() {
            return plan.kind().equals(JianghuPlan.Piece.SITE) ? SITE_APRON : SMALL_APRON;
        }

        BoundingBox box() {
            return JianghuPlan.box(size(), plan.rotation(), plan.origin());
        }

        /** 占地中心、模板地面那一格。 */
        BlockPos centre() {
            return JianghuPlan.centre(box()).above(ground());
        }

        /** 新地登记用：占地连整地外沿。 */
        BoundingBox reach() {
            var box = box();
            return box.inflatedBy(apron(), 0, apron());
        }

        /** 新地登记的键：按原点，不按件号（件号随布局变）。 */
        String claim() {
            return CLAIM + "/" + plan.origin().asLong();
        }

        /** 已经动过工：铺过至少一块区块。 */
        boolean started() {
            return pending.size() < tiles(box(), apron()).size();
        }
    }

    static final String CLAIM = "jianghu";
    static final String FERRY_CLAIM = "ferry";
    /** 据点原处不是新地时，往四周挪的步长和最远格数。 */
    private static final int SHIFT_STEP = 48;
    private static final int SHIFT_REACH = 480;
    private static final int STEEP = 48;
    private static final double WET_SHARE = 0.25;
    /** 清江渡原处不是新地时，往四周找岸的步长和最远格数。 */
    private static final int SHORE_STEP = 64;
    private static final int SHORE_REACH = 1024;

    private static final Codec<JianghuPlan.Node> NODE = RecordCodecBuilder.create(builder -> builder.group(
            Codec.STRING.fieldOf("key").forGetter(JianghuPlan.Node::key),
            BlockPos.CODEC.fieldOf("anchor").forGetter(JianghuPlan.Node::anchor)
    ).apply(builder, JianghuPlan.Node::new));
    private static final Codec<JianghuPlan.Edge> EDGE = RecordCodecBuilder.create(builder -> builder.group(
            Codec.INT.fieldOf("a").forGetter(JianghuPlan.Edge::a),
            Codec.INT.fieldOf("b").forGetter(JianghuPlan.Edge::b)
    ).apply(builder, JianghuPlan.Edge::new));
    /** 一处的路标立在哪里；还没立时为空。 */
    record Post(int node, Optional<BlockPos> at) {
        private static final Codec<Post> CODEC = RecordCodecBuilder.create(builder -> builder.group(
                Codec.INT.fieldOf("node").forGetter(Post::node),
                BlockPos.CODEC.optionalFieldOf("at").forGetter(Post::at)
        ).apply(builder, Post::new));
    }

    static final Codec<JianghuLayout> CODEC = RecordCodecBuilder.create(builder -> builder.group(
            NODE.listOf().fieldOf("nodes").forGetter(layout -> layout.nodes),
            EDGE.listOf().fieldOf("edges").forGetter(layout -> layout.edges),
            Piece.CODEC.listOf().fieldOf("pieces").forGetter(layout -> layout.pieces),
            Post.CODEC.listOf().fieldOf("posts").forGetter(layout -> layout.posts),
            BlockPos.CODEC.optionalFieldOf("ferry_origin").forGetter(layout -> layout.ferry.map(
                    QingjiangFerry.Site::origin)),
            Rotation.CODEC.optionalFieldOf("ferry_rotation", Rotation.NONE).forGetter(layout -> layout.ferry.map(
                    QingjiangFerry.Site::rotation).orElse(Rotation.NONE)),
            Codec.intRange(VERSION, VERSION).fieldOf("template_version").forGetter(layout -> VERSION)
    ).apply(builder, JianghuLayout::new));
    static final SavedDataType<JianghuLayout> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:jianghu_layout"), JianghuLayout::new, CODEC, null);

    private final List<JianghuPlan.Node> nodes;
    private final List<JianghuPlan.Edge> edges;
    private final List<Piece> pieces;
    private final List<Post> posts;
    private Optional<QingjiangFerry.Site> ferry;
    private CompletableFuture<JianghuPlan.Result> planning;
    /** 清江渡对岸线前问别的附属占了哪些地；登记的一方可能要现算，放后台。 */
    private CompletableFuture<List<BoundingBox>> asking;
    private long retryAt;
    private final Map<Integer, JianghuBuild> builders = new HashMap<>();
    private final Map<Integer, CompletableFuture<JianghuBuild>> preparing = new HashMap<>();
    private final java.util.Set<Integer> broken = new java.util.HashSet<>();
    /** 布局定下以后还没查过新地的：件号，清江渡排最后（{@link #FERRY_TURN}）。只记在内存里，重开世界时没登记的重新排。 */
    private final java.util.ArrayDeque<Integer> unvetted = new java.util.ArrayDeque<>();
    private static final int FERRY_TURN = -1;
    private boolean resumed;
    private final Map<Integer, FreshGround.Check> checks = new HashMap<>();
    private final Map<Integer, Shift<Piece>> shifts = new HashMap<>();
    /** 挪地方的那几件，原处为什么不行。 */
    private final Map<Integer, String> reasons = new HashMap<>();
    private FreshGround.Check ferryCheck;
    private Shift<QingjiangFerry.Site> ferryShift;
    /** 清江渡挪了位置以后，还没载入、没来得及改写的路标（节点号）和路亭（件号）。 */
    private final java.util.Set<Integer> stalePosts = new java.util.HashSet<>();
    private final java.util.Set<Integer> stalePavilions = new java.util.HashSet<>();
    private int working = -1;
    private long workingTile;
    private int workingFrom;
    /** 这块区块动工前先整棵砍掉占地和外沿里的树（{@link JianghuBuild#trees}）；砍完才整地落格。 */
    private Groundwork.TreeSweep workingTrees;
    private boolean workingSwept;
    private long sweepAt;

    JianghuLayout() {
        this(List.of(), List.of(), List.of(), List.of(), Optional.empty(), Rotation.NONE, VERSION);
    }

    private JianghuLayout(List<JianghuPlan.Node> nodes, List<JianghuPlan.Edge> edges, List<Piece> pieces,
                          List<Post> posts, Optional<BlockPos> ferryOrigin, Rotation ferryRotation, int version) {
        this.nodes = new ArrayList<>(nodes);
        this.edges = new ArrayList<>(edges);
        this.pieces = new ArrayList<>(pieces);
        this.posts = new ArrayList<>(posts);
        this.ferry = ferryOrigin.map(origin -> new QingjiangFerry.Site(origin, ferryRotation));
    }

    static JianghuLayout get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    static void register() {
        // 清江渡的位置由布局定：布局没定好之前不选，定好以后交出布局里的那一处。已经定下的旧位置不受影响。
        QingjiangFerry.chooseWith((level, attempt) -> get(level).settleFerry(level));
        QingjiangFerry.relocateWith((level, planned, lease) -> get(level).relocateFerry(level, planned, lease));
        registerCommand();
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!server.getPlayerList().getPlayers().isEmpty()) {
                get(server.overworld()).advance(server.overworld());
            }
        });
    }

    List<JianghuPlan.Node> nodes() {
        return nodes;
    }

    List<JianghuPlan.Edge> edges() {
        return edges;
    }

    List<Piece> pieces() {
        return pieces;
    }

    List<Post> posts() {
        return posts;
    }

    Optional<QingjiangFerry.Site> ferry() {
        return ferry;
    }

    boolean planned() {
        return !nodes.isEmpty();
    }

    /**
     * 这一处据点在布局里的中心（占地中心、地面那一格）；没布局或没这一处为空。有建筑的按建筑的高度给：
     * 早先挪地方时坐标表只改了横向，老档里记的还是原处的高度。
     */
    Optional<BlockPos> anchor(String key) {
        for (int i = 0; i < nodes.size(); i++) {
            int node = i;
            if (nodes.get(i).key().equals(key)) {
                var at = nodes.get(i).anchor();
                return Optional.of(pieces.stream().filter(piece -> piece.plan.node() == node
                                && piece.plan.kind().equals(JianghuPlan.Piece.SITE)).findFirst()
                        .map(piece -> at.atY(piece.centre().getY())).orElse(at));
            }
        }
        return Optional.empty();
    }

    /** 这一处据点的建筑已经铺完。 */
    boolean built(String key) {
        for (int i = 0; i < nodes.size(); i++) {
            int node = i;
            if (nodes.get(i).key().equals(key)) {
                return pieces.stream().anyMatch(piece -> piece.plan.node() == node && piece.done() && !piece.abandoned);
            }
        }
        return false;
    }

    /** 这一处据点四周都没有新地，不放了。 */
    boolean dropped(String key) {
        return pieces.stream().anyMatch(piece -> piece.abandoned && piece.plan.kind().equals(JianghuPlan.Piece.SITE)
                && nodes.get(piece.plan.node()).key().equals(key));
    }

    /**
     * 清江渡交给第四段之前：等码头一带区块载入，照第四段的找岸法在预定处附近对准载入世界里的岸线；
     * 挪了位置就改坐标表里清江渡那一处，已经写好的路标、路亭牌子跟着改。区块没载入时为空，下一刻再问。
     */
    Optional<QingjiangFerry.Site> settleFerry(ServerLevel level) {
        if (ferry.isEmpty() || !unvetted.isEmpty() || !QingjiangFerry.loadedAround(level, ferry.get(), SETTLE_REACH)) {
            return Optional.empty();
        }
        if (asking == null) {
            asking = CompletableFuture.supplyAsync(() -> JianghuSitesReader.taken(level));
        }
        if (!asking.isDone()) {
            return Optional.empty();
        }
        var taken = asking.join();
        asking = null;
        var planned = ferry.get();
        var settled = QingjiangFerry.settle(level, planned, SETTLE_REACH, site -> {
            var bounds = site.bounds();
            var centre = bounds.getCenter();
            return !JianghuPlan.taken(taken, centre.getX(), centre.getZ(), Math.max(bounds.getXSpan(), bounds.getZSpan()) / 2);
        });
        if (settled.isEmpty()) {
            LOGGER.warn("江湖布局：清江渡预定处 {} 四周 {} 格内没对上岸线，照原处放", planned.origin().toShortString(),
                    SETTLE_REACH);
        } else if (!settled.get().equals(planned)) {
            moveFerry(level, settled.get());
        }
        return ferry;
    }

    void moveFerry(ServerLevel level, QingjiangFerry.Site site) {
        LOGGER.info("江湖布局：清江渡从 {} 挪到 {}，对准岸线", ferry.map(QingjiangFerry.Site::origin)
                .map(BlockPos::toShortString).orElse("?"), site.origin().toShortString());
        ferry = Optional.of(site);
        var centre = JianghuPlan.centre(site.bounds());
        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i).key().equals(JianghuPlan.FERRY)) {
                moveNode(level, i, centre.atY(nodes.get(i).anchor().getY()));
            }
        }
    }

    /** 一处挪了位置：改坐标表，连到它的路标、路亭牌子记成过时，载入了就改写。 */
    private void moveNode(ServerLevel level, int i, BlockPos centre) {
        var node = nodes.get(i);
        nodes.set(i, new JianghuPlan.Node(node.key(), centre));
        for (int e = 0; e < edges.size(); e++) {
            var edge = edges.get(e);
            if (edge.a() == i || edge.b() == i) {
                stalePosts.add(edge.a() == i ? edge.b() : edge.a());
                for (int p = 0; p < pieces.size(); p++) {
                    if (pieces.get(p).plan.edge() == e) {
                        stalePavilions.add(p);
                    }
                }
            }
        }
        if (!node.key().equals(JianghuPlan.START) && i < posts.size() && posts.get(i).at().isPresent()) {
            // 自己门口的路标留在旧处不动；到新门口再立一块。
            posts.set(i, new Post(i, Optional.empty()));
        }
        refresh(level);
        setDirty();
    }

    /** 改写清江渡挪位以后过时的牌子：只改已经立好、所在区块载入了的；路亭只改正面（背面是用户原字）。 */
    private void refresh(ServerLevel level) {
        stalePosts.removeIf(node -> {
            var at = posts.get(node).at();
            if (at.isEmpty()) {
                return true;
            }
            if (level.getChunkSource().getChunkNow(at.get().getX() >> 4, at.get().getZ() >> 4) == null) {
                return false;
            }
            route(level, at.get(), neighbours(node), false /* keepOriginal */);
            return true;
        });
        stalePavilions.removeIf(index -> {
            var piece = pieces.get(index);
            var sign = JianghuPlan.variant(piece.plan.variant()).flatMap(JianghuPlan.Variant::sign);
            if (!piece.done() || sign.isEmpty()) {
                // 还没铺完的，铺完时按新坐标写。
                return true;
            }
            var at = signAt(piece, sign.get());
            if (level.getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4) == null) {
                return false;
            }
            var edge = edges.get(piece.plan.edge());
            front(level, at, List.of(nodes.get(edge.a()), nodes.get(edge.b())));
            return true;
        });
    }

    private static BlockPos signAt(Piece piece, BlockPos sign) {
        return piece.plan.origin().offset(net.minecraft.world.level.levelgen.structure.templatesystem
                .StructureTemplate.transform(sign, net.minecraft.world.level.block.Mirror.NONE,
                        piece.plan.rotation(), BlockPos.ZERO));
    }

    /** 已经放完的路亭里告示牌的位置。 */
    List<BlockPos> pavilionSigns() {
        return pieces.stream().filter(piece -> piece.done() && !piece.abandoned
                        && piece.plan.kind().equals(JianghuPlan.Piece.PAVILION))
                .flatMap(piece -> JianghuPlan.variant(piece.plan.variant()).flatMap(JianghuPlan.Variant::sign)
                        .map(sign -> signAt(piece, sign)).stream()).toList();
    }

    /** 已经立好的路标的位置。 */
    List<BlockPos> waymarks() {
        return posts.stream().flatMap(post -> post.at().stream()).toList();
    }

    void advance(ServerLevel level) {
        if (!planned()) {
            plan(level);
            return;
        }
        if (!resumed) {
            resumed = true;
            resumeVetting(level);
        }
        build(level);
        long now = level.getGameTime();
        if (now % SLOW == 0) {
            sweep(level, now);
            posts(level);
        }
    }

    private void plan(ServerLevel level) {
        long now = level.getGameTime();
        if (planning == null) {
            if (now < retryAt || level.getChunkSource().getGenerator() instanceof FlatLevelSource) {
                return;
            }
            var terrain = JianghuPlan.Terrain.of(level);
            var villages = JianghuPlan.Villages.of(level, terrain);
            var placed = QingjiangFerry.get(level).planned();
            long seed = level.getSeed();
            planning = CompletableFuture.supplyAsync(() -> {
                long began = System.nanoTime();
                var start = villages.nearest();
                LOGGER.info("江湖布局：起点村 {}（后台找村子用了 {} ms），接着定位置", start.toShortString(),
                        (System.nanoTime() - began) / 1_000_000);
                return JianghuPlan.plan(terrain, start, seed, placed);
            });
            return;
        }
        if (!planning.isDone()) {
            return;
        }
        try {
            adopt(planning.join());
            queueVetting();
        } catch (RuntimeException failure) {
            LOGGER.error("江湖布局没定下来，过一阵再试", failure);
            retryAt = now + RETRY;
        } finally {
            planning = null;
        }
    }

    /** 收下定好的布局，记进存档。 */
    void adopt(JianghuPlan.Result result) {
        nodes.clear();
        nodes.addAll(result.nodes());
        edges.clear();
        edges.addAll(result.edges());
        pieces.clear();
        for (var plan : result.pieces()) {
            var piece = new Piece(plan, List.of(), false /* swept */, 0);
            piece.pending.addAll(tiles(piece.box(), piece.apron()));
            pieces.add(piece);
        }
        posts.clear();
        for (int i = 0; i < nodes.size(); i++) {
            posts.add(new Post(i, Optional.empty()));
        }
        ferry = result.ferry();
        resumed = true;
        unvetted.clear();
        checks.clear();
        shifts.clear();
        reasons.clear();
        ferryCheck = null;
        ferryShift = null;
        setDirty();
        LOGGER.info("江湖布局定好了，用了 {} ms：\n{}", result.nanos() / 1_000_000, String.join("\n", table()));
    }

    private void queueVetting() {
        for (int i = 0; i < pieces.size(); i++) {
            unvetted.add(i);
        }
        if (ferry.isPresent()) {
            unvetted.add(FERRY_TURN);
        }
    }

    /** 上次关服时还没查完的：没动工、又没登记过的几件，接着查。 */
    private void resumeVetting(ServerLevel level) {
        var fresh = FreshGround.get(level);
        for (int i = 0; i < pieces.size(); i++) {
            var piece = pieces.get(i);
            if (!piece.abandoned && !piece.started() && fresh.claim(piece.claim()).isEmpty()) {
                unvetted.add(i);
            }
        }
        if (ferry.isPresent() && fresh.claim(FERRY_CLAIM).isEmpty() && QingjiangFerry.get(level).planned().isEmpty()) {
            unvetted.add(FERRY_TURN);
        }
    }

    /**
     * 布局定好以后在主线程逐件查是不是新地（{@link FreshGround}）：过了就登记成已定址、把这些区块记成剧情的；
     * 路亭、土地庙不过就不放；据点、清江渡不过就往四周挪到新地上。这里一口气查完（测试用），平时在 {@link #build} 里按租期分刻查。
     */
    void vet(ServerLevel level) {
        queueVetting();
        while (!unvetted.isEmpty()) {
            vetNext(level, null);
        }
    }

    /** 查排在最前的一件；查完返回真，租期用完或在等后台返回假。 */
    private boolean vetNext(ServerLevel level, Paving.Lease lease) {
        int index = unvetted.peek();
        if (index == FERRY_TURN) {
            if (!vetFerry(level, lease)) {
                return false;
            }
        } else {
            var piece = pieces.get(index);
            if (!piece.abandoned && !piece.done() && !piece.started()) {
                var verdict = inspect(level, index, lease);
                if (verdict == Verdict.PENDING) {
                    return false;
                }
                if (verdict == Verdict.FRESH) {
                    FreshGround.get(level).reserve(piece.claim(), piece.reach());
                }
            }
        }
        unvetted.remove();
        setDirty();
        return true;
    }

    private boolean vetFerry(ServerLevel level, Paving.Lease lease) {
        if (ferryShift != null) {
            return relocateFerry(level, ferry.orElseThrow(), lease) != null;
        }
        var site = ferry.orElseThrow();
        if (ferryCheck == null) {
            ferryCheck = new FreshGround.Check(site.bounds(), FERRY_CLAIM);
        }
        if (!ferryCheck.step(level, lease)) {
            return false;
        }
        var check = ferryCheck;
        ferryCheck = null;
        if (check.unfit().isEmpty()) {
            var fresh = FreshGround.get(level);
            fresh.reserve(FERRY_CLAIM, site.bounds());
            fresh.surveyed(check);
            return true;
        }
        LOGGER.info("江湖布局：清江渡 {} 不是新地（{}），往外找岸", site.origin().toShortString(), check.unfit().get());
        return relocateFerry(level, site, lease) != null;
    }

    private enum Verdict { PENDING, FRESH, MOVED, GONE }

    /**
     * 查一件是不是新地，据点不是就给它挪地方；按租期一步步来，没查完给 PENDING。
     * FRESH：是新地，区块已记成剧情的，登记由调用的地方做。MOVED：已挪到新地上、登记好。GONE：不放了。
     */
    private Verdict inspect(ServerLevel level, int index, Paving.Lease lease) {
        var piece = pieces.get(index);
        var shift = shifts.get(index);
        if (shift == null) {
            var check = checks.get(index);
            if (check == null) {
                check = new FreshGround.Check(piece.reach(), piece.claim());
                checks.put(index, check);
            }
            if (!check.step(level, lease)) {
                return Verdict.PENDING;
            }
            checks.remove(index);
            if (check.unfit().isEmpty()) {
                FreshGround.get(level).surveyed(check);
                return Verdict.FRESH;
            }
            if (!piece.plan.kind().equals(JianghuPlan.Piece.SITE)) {
                abandon(level, index, check.unfit().get());
                return Verdict.GONE;
            }
            shift = new SiteShift(piece, nodes.get(piece.plan.node()).anchor(), JianghuPlan.Terrain.of(level));
            shifts.put(index, shift);
            reasons.put(index, check.unfit().get());
        }
        if (!shift.step(level, lease)) {
            return Verdict.PENDING;
        }
        shifts.remove(index);
        var reason = reasons.remove(index);
        if (shift.found().isEmpty()) {
            abandon(level, index, reason);
            return Verdict.GONE;
        }
        relocate(level, index, shift.found().get(), shift.check());
        return Verdict.MOVED;
    }

    private void abandon(ServerLevel level, int index, String reason) {
        var piece = pieces.get(index);
        LOGGER.info("江湖布局：{} {} 不是新地（{}），不放了", piece.plan.variant(), piece.plan.origin().toShortString(), reason);
        piece.abandoned = true;
        piece.pending.clear();
        piece.swept = true;
        FreshGround.get(level).release(piece.claim());
        builders.remove(index);
        if (working == index) {
            working = -1;
        }
        setDirty();
    }

    /**
     * 往四周挪：一圈圈往外，每圈先在后台问生成器挑出地形过得去的几处，再回主线程按租期逐处查新地，头一处新地就是。
     * 地形这一问每处要估几十列地面、问群系，整圈问下来一两秒，不能压在主线程上（12-11 普查：鸣汀会挪一次，一刻 1.7 秒）。
     */
    private abstract static class Shift<T> {
        private final String claim;
        private final int stride;
        private final int limit;
        private int radius;
        private CompletableFuture<List<T>> ring;
        private List<T> spots = List.of();
        private int next;
        private FreshGround.Check check;
        private T found;

        Shift(String claim, int stride, int limit) {
            this.claim = claim;
            this.stride = stride;
            this.limit = limit;
        }

        /** 这个方向、这么远处地形过得去的一处；后台跑。 */
        abstract Optional<T> at(double angle, int radius);

        abstract BoundingBox box(T spot);

        private List<T> around(int radius) {
            var spots = new ArrayList<T>();
            for (int k = 0; k < 8 * radius / stride; k++) {
                at(Math.TAU * k / (8.0 * radius / stride), radius).ifPresent(spots::add);
            }
            return spots;
        }

        /** 找到一处、或推到头返回真；租期用完或在等后台返回假。lease 为 null 时等到找完（测试用）。 */
        boolean step(ServerLevel level, Paving.Lease lease) {
            while (true) {
                if (lease != null && lease.expired()) {
                    return false;
                }
                if (ring != null) {
                    if (lease != null && !ring.isDone()) {
                        return false;
                    }
                    try {
                        spots = ring.join();
                    } catch (RuntimeException failure) {
                        LOGGER.error("江湖布局：{} 往外 {} 格这一圈没找成", claim, radius, failure);
                        spots = List.of();
                    }
                    next = 0;
                    ring = null;
                } else if (check != null) {
                    if (!check.step(level, lease)) {
                        return false;
                    }
                    if (check.unfit().isEmpty()) {
                        found = spots.get(next);
                        return true;
                    }
                    check = null;
                    next++;
                } else if (next < spots.size()) {
                    check = new FreshGround.Check(box(spots.get(next)), claim);
                } else if (radius >= limit) {
                    return true;
                } else {
                    radius += stride;
                    int reach = radius;
                    ring = CompletableFuture.supplyAsync(() -> around(reach));
                }
            }
        }

        String progress() {
            return "半径 " + radius + "/" + limit + "，这圈 " + next + "/" + spots.size()
                    + (ring == null ? "" : ring.isDone() ? "，圈已算好" : "，圈还在算")
                    + (check == null ? "" : "，查 " + check.progress());
        }

        Optional<T> found() {
            return Optional.ofNullable(found);
        }

        /** 找到的那一处的新地查验。 */
        FreshGround.Check check() {
            return check;
        }
    }

    /** 据点挪地方：地形过得去（不近岩浆、水不多、不太陡）。 */
    private static final class SiteShift extends Shift<Piece> {
        private final Piece piece;
        private final BlockPos anchor;
        private final JianghuPlan.Terrain terrain;

        SiteShift(Piece piece, BlockPos anchor, JianghuPlan.Terrain terrain) {
            super(piece.claim(), SHIFT_STEP, SHIFT_REACH);
            this.piece = piece;
            this.anchor = anchor;
            this.terrain = terrain;
        }

        @Override
        Optional<Piece> at(double angle, int radius) {
            var size = piece.size();
            int half = Math.max(size.getX(), size.getZ()) / 2;
            int x = anchor.getX() + (int) Math.round(Math.cos(angle) * radius);
            int z = anchor.getZ() + (int) Math.round(Math.sin(angle) * radius);
            var survey = JianghuPlan.survey(terrain, x, z, half);
            if (terrain.taken(x, z, half) || survey.lava() || (double) survey.wet() / survey.samples() > WET_SHARE || survey.range() > STEEP) {
                return Optional.empty();
            }
            var moved = new JianghuPlan.Piece(piece.plan.kind(), piece.plan.variant(),
                    JianghuPlan.origin(size, piece.ground(), piece.plan.rotation(), new BlockPos(x, survey.median(), z)),
                    piece.plan.rotation(), piece.plan.node(), piece.plan.edge());
            var candidate = new Piece(moved, List.of(), false /* swept */, 0);
            candidate.pending.addAll(tiles(candidate.box(), candidate.apron()));
            return Optional.of(candidate);
        }

        @Override
        BoundingBox box(Piece spot) {
            return spot.reach();
        }
    }

    /** 清江渡挪地方：照布局的找岸法问生成器。 */
    private static final class FerryShift extends Shift<QingjiangFerry.Site> {
        private final BlockPos centre;
        private final JianghuPlan.Terrain terrain;

        FerryShift(BlockPos centre, JianghuPlan.Terrain terrain) {
            super(FERRY_CLAIM, SHORE_STEP, SHORE_REACH);
            this.centre = centre;
            this.terrain = terrain;
        }

        @Override
        Optional<QingjiangFerry.Site> at(double angle, int radius) {
            var probe = new BlockPos(centre.getX() + (int) Math.round(Math.cos(angle) * radius), centre.getY(),
                    centre.getZ() + (int) Math.round(Math.sin(angle) * radius));
            return QingjiangFerry.search(terrain, probe, false /* shoreOnly */);
        }

        @Override
        BoundingBox box(QingjiangFerry.Site spot) {
            return spot.bounds();
        }
    }

    /** 据点挪到找好的新地上：登记跟着换，坐标表、路标跟着改。 */
    private void relocate(ServerLevel level, int index, Piece candidate, FreshGround.Check check) {
        var piece = pieces.get(index);
        var fresh = FreshGround.get(level);
        fresh.release(piece.claim());
        pieces.set(index, candidate);
        builders.remove(index);
        preparing.remove(index);
        fresh.reserve(candidate.claim(), candidate.reach());
        fresh.surveyed(check);
        moveNode(level, piece.plan.node(), candidate.centre());
        setDirty();
        LOGGER.info("江湖布局：{} 原处不是新地，挪到 {}", piece.plan.variant(), candidate.plan.origin().toShortString());
    }

    /** 清江渡往四周找岸，找到落在新地上的一处就挪过去；四周都没有为空，还没找完给 null，下一刻再问。 */
    Optional<QingjiangFerry.Site> relocateFerry(ServerLevel level, QingjiangFerry.Site planned, Paving.Lease lease) {
        if (ferryShift == null) {
            ferryShift = new FerryShift(JianghuPlan.centre(planned.bounds()), JianghuPlan.Terrain.of(level));
        }
        if (!ferryShift.step(level, lease)) {
            return null;
        }
        var shift = ferryShift;
        ferryShift = null;
        if (shift.found().isEmpty()) {
            LOGGER.warn("江湖布局：清江渡 {} 四周 {} 格内没找到新地上的岸", planned.origin().toShortString(), SHORE_REACH);
            return Optional.empty();
        }
        var fresh = FreshGround.get(level);
        fresh.reserve(FERRY_CLAIM, shift.found().get().bounds());
        fresh.surveyed(shift.check());
        moveFerry(level, shift.found().get());
        return shift.found();
    }

    /** 老档迁移：布局里各件、清江渡报给新地登记。 */
    void footprints(Footprints.Sink sink) {
        for (var piece : pieces) {
            if (!piece.abandoned) {
                sink.accept(piece.claim(), piece.reach(), piece.done() ? FreshGround.State.BUILT
                        : piece.started() ? FreshGround.State.BUILDING : FreshGround.State.RESERVED);
            }
        }
    }

    static List<Long> tiles(BoundingBox box, int apron) {
        var tiles = new ArrayList<Long>();
        for (int x = (box.minX() - apron) >> 4; x <= (box.maxX() + apron) >> 4; x++) {
            for (int z = (box.minZ() - apron) >> 4; z <= (box.maxZ() + apron) >> 4; z++) {
                tiles.add(ChunkPos.pack(x, z));
            }
        }
        return tiles;
    }

    /** 查新地、挪地方走到哪了（测试报错用）。 */
    String progress() {
        var out = new StringBuilder("待查 ").append(unvetted).append("，在铺 ").append(working);
        checks.forEach((index, check) -> out.append("，查 ").append(index).append(' ').append(check.progress()));
        shifts.forEach((index, shift) -> out.append("，挪 ").append(index).append(' ').append(shift.progress()));
        if (ferryCheck != null) {
            out.append("，渡口查 ").append(ferryCheck.progress());
        }
        if (ferryShift != null) {
            out.append("，渡口挪 ").append(ferryShift.progress());
        }
        return out.toString();
    }

    /** 坐标表：每处在哪、每条连线多长、每件铺到哪了。 */
    List<String> table() {
        var lines = new ArrayList<String>();
        for (var node : nodes) {
            lines.add(JianghuPlan.name(node.key()) + " " + node.anchor().toShortString());
        }
        for (var edge : edges) {
            var a = nodes.get(edge.a());
            var b = nodes.get(edge.b());
            lines.add(JianghuPlan.name(a.key()) + " — " + JianghuPlan.name(b.key()) + " "
                    + Math.round(Math.hypot(a.anchor().getX() - b.anchor().getX(),
                    a.anchor().getZ() - b.anchor().getZ())) + " 格");
        }
        for (var piece : pieces) {
            var box = piece.box();
            lines.add(piece.plan.variant() + " " + new BlockPos((box.minX() + box.maxX()) / 2, box.minY(),
                    (box.minZ() + box.maxZ()) / 2).toShortString() + (piece.abandoned ? " 不是新地，不放了"
                    : piece.done() ? " 已放完 "
                    + piece.nanos / 1_000_000 + " ms" : " 还有 " + piece.pending.size() + " 块区块没铺"));
        }
        return lines;
    }

    private JianghuBuild builder(ServerLevel level, int index) {
        return builders.computeIfAbsent(index, i -> {
            var piece = pieces.get(i);
            return JianghuBuild.of(level, JianghuPlan.template(piece.plan.variant()), piece.plan.origin(),
                    piece.plan.rotation(), piece.ground(), piece.apron());
        });
    }

    /** 读好、分好活的模板；还在后台读就为空。大据点的模板有几兆，头一回读放到后台，不卡主线程。 */
    private Optional<JianghuBuild> ready(ServerLevel level, int index) {
        var built = builders.get(index);
        if (built != null) {
            return Optional.of(built);
        }
        if (broken.contains(index)) {
            return Optional.empty();
        }
        var future = preparing.get(index);
        if (future == null) {
            var piece = pieces.get(index);
            var manager = level.getStructureManager();
            var id = JianghuPlan.template(piece.plan.variant());
            var origin = piece.plan.origin();
            var rotation = piece.plan.rotation();
            int ground = piece.ground();
            int apron = piece.apron();
            // 用具名的匿名类而不是 lambda：lambda 头一回走到要在主线程现连（12-08 复测单刻 8.9 ms）；
            // 匿名类是本模组的普通类，开服时 ClassWarmup 已在后台定义好。
            future = CompletableFuture.supplyAsync(new java.util.function.Supplier<JianghuBuild>() {
                @Override
                public JianghuBuild get() {
                    long began = System.nanoTime();
                    var build = JianghuBuild.of(manager, id, origin, rotation, ground, apron);
                    piece.prepared = System.nanoTime() - began;
                    return build;
                }
            });
            preparing.put(index, future);
        }
        if (!future.isDone()) {
            return Optional.empty();
        }
        preparing.remove(index);
        try {
            built = future.join();
        } catch (RuntimeException failure) {
            LOGGER.error("江湖布局：{} 的模板读不出来，这次开服不再铺它", pieces.get(index).plan.variant(), failure);
            broken.add(index);
            return Optional.empty();
        }
        builders.put(index, built);
        return Optional.of(built);
    }

    /** 挑下一块要铺的：已经载入、模板也读好了的区块；模板还在读的先跳过，看别的。 */
    private boolean pick(ServerLevel level, Paving.Lease lease) {
        for (int i = 0; i < pieces.size(); i++) {
            for (long tile : pieces.get(i).pending) {
                if (level.getChunkSource().getChunkNow(ChunkPos.getX(tile), ChunkPos.getZ(tile)) != null) {
                    if (!pieces.get(i).started() && !startable(level, i, lease)) {
                        break;
                    }
                    if (ready(level, i).isEmpty()) {
                        break;
                    }
                    var felling = builders.get(i).trees(tile);
                    if (felling.isPresent() && !Groundwork.ready(level, felling.get())) {
                        continue; // 隔壁区块还没载入：砍到边界会留半边树冠，先做别的。
                    }
                    working = i;
                    workingTile = tile;
                    workingFrom = 0;
                    workingTrees = null;
                    workingSwept = false;
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 一件动工前再查一次是不是新地：区块要么还没生成，要么是布局定下以后才生成、有人待过的时间没超过
     * {@link GroundSettings#visitTicks()} 的。
     * 过了就登记成施工中；不过（老档、或者铺得慢有人先走到了）就照定址未动土处理：据点挪地方，路亭、土地庙不放。
     */
    private boolean startable(ServerLevel level, int index, Paving.Lease lease) {
        var piece = pieces.get(index);
        if (inspect(level, index, lease) != Verdict.FRESH) {
            return false;
        }
        FreshGround.get(level).begin(piece.claim(), piece.reach());
        return true;
    }

    /** 每刻按时间限铺（{@link Paving}）；一块区块铺完还有余量就接着铺下一块，到时就留到下一刻。 */
    private void build(ServerLevel level) {
        var lease = Paving.lease(level.getServer());
        var spent = new HashMap<Integer, Long>();
        try {
            while (!lease.expired()) {
                if (!unvetted.isEmpty()) {
                    if (!vetNext(level, lease)) {
                        break;
                    }
                    continue;
                }
                if (working < 0 && !pick(level, lease)) {
                    break;
                }
                if (level.getChunkSource().getChunkNow(ChunkPos.getX(workingTile), ChunkPos.getZ(workingTile)) == null) {
                    // 铺到一半区块卸了：这一块下次载入时从头再铺，已经落好的格子不会再改。
                    working = -1;
                    continue;
                }
                var piece = pieces.get(working);
                var builder = builders.get(working);
                long sliceBegan = System.nanoTime();
                builder.clearPlayers(level, workingTile);
                if (!workingSwept) {
                    var area = builder.trees(workingTile);
                    if (area.isPresent() && !Groundwork.ready(level, area.get())) {
                        working = -1; // 砍到一半隔壁卸载了：等它回来，这一块从头再做。
                        continue;
                    }
                    if (workingTrees == null) {
                        workingTrees = area.isPresent() ? new Groundwork.TreeSweep(area.get(), 0, builder.own()) : null;
                    }
                    boolean felled = workingTrees == null || workingTrees.step(level, lease);
                    piece.nanos += System.nanoTime() - sliceBegan;
                    spent.merge(working, System.nanoTime() - sliceBegan, Long::sum);
                    if (!felled) {
                        continue;
                    }
                    workingTrees = null;
                    workingSwept = true;
                    sliceBegan = System.nanoTime();
                }
                int total = builder.work(workingTile);
                int next = builder.step(level, workingTile, workingFrom, total, lease);
                long spentNow = System.nanoTime() - sliceBegan;
                piece.nanos += spentNow;
                spent.merge(working, spentNow, Long::sum);
                if (next < total) {
                    workingFrom = next;
                    continue;
                }
                piece.pending.remove(Long.valueOf(workingTile));
                int finished = working;
                working = -1;
                setDirty();
                if (piece.done()) {
                    finish(level, finished);
                }
            }
        } finally {
            lease.close();
        }
        spent.forEach((index, nanos) -> {
            var piece = pieces.get(index);
            piece.slowest = Math.max(piece.slowest, nanos);
            piece.ticks++;
        });
    }

    private void finish(ServerLevel level, int index) {
        var piece = pieces.get(index);
        FreshGround.get(level).built(piece.claim(), piece.reach());
        LOGGER.info("江湖布局：{} 放完，{} 块区块，铺设共用 {} ms、动工 {} 刻、最慢一刻 {} ms，后台读模板 {} ms",
                piece.plan.variant(), tiles(piece.box(), piece.apron()).size(), piece.nanos / 1_000_000, piece.ticks,
                String.format("%.1f", piece.slowest / 1e6), piece.prepared / 1_000_000);
        sweepAt = level.getGameTime() + 2;
        if (piece.plan.kind().equals(JianghuPlan.Piece.PAVILION)) {
            var sign = JianghuPlan.variant(piece.plan.variant()).flatMap(JianghuPlan.Variant::sign);
            if (sign.isPresent()) {
                var at = builder(level, index).at(sign.get());
                var edge = edges.get(piece.plan.edge());
                route(level, at, List.of(nodes.get(edge.a()), nodes.get(edge.b())), true /* keepOriginal */);
            }
        }
    }

    /** 正铺到一块区块的半中间：这一刻的租期用完了，这块还没落完（测试用）。 */
    boolean midTile() {
        return working >= 0 && (workingFrom > 0 || workingSwept || workingTrees != null);
    }

    /** 立刻铺完第 index 件，缺的区块当场载入（测试和调试用）。 */
    void placeNow(ServerLevel level, int index) {
        var piece = pieces.get(index);
        var builder = builder(level, index);
        long began = System.nanoTime();
        for (long tile : List.copyOf(piece.pending)) {
            level.getChunk(ChunkPos.getX(tile), ChunkPos.getZ(tile));
            var trees = builder.trees(tile);
            if (trees.isPresent()) {
                new Groundwork.TreeSweep(trees.get(), 0, builder.own()).finish(level);
            }
            builder.step(level, tile, 0, builder.work(tile));
            piece.pending.remove(Long.valueOf(tile));
        }
        piece.nanos += System.nanoTime() - began;
        piece.slowest = piece.nanos;
        finish(level, index);
        setDirty();
    }

    /** 放完的建筑隔一刻撤掉村庄兴趣点；所在区块没全载入的下次再撤。 */
    void sweep(ServerLevel level, long now) {
        if (now < sweepAt) {
            return;
        }
        for (int i = 0; i < pieces.size(); i++) {
            var piece = pieces.get(i);
            if (!piece.done() || piece.swept) {
                continue;
            }
            var centre = JianghuPlan.centre(piece.box());
            if (level.getChunkSource().getChunkNow(centre.getX() >> 4, centre.getZ() >> 4) == null) {
                continue;
            }
            var builder = ready(level, i);
            if (builder.isPresent() && builder.get().sweep(level)) {
                piece.swept = true;
                builders.remove(i);
                setDirty();
            }
        }
    }

    /** 立路标：起点村立在钟边，据点立在占地朝来路那一边的门口；据点要先放完。 */
    void posts(ServerLevel level) {
        refresh(level);
        for (int i = 0; i < posts.size(); i++) {
            if (posts.get(i).at().isPresent()) {
                continue;
            }
            var node = nodes.get(i);
            Optional<BlockPos> spot;
            Optional<BlockPos> reader;
            if (node.key().equals(JianghuPlan.START)) {
                var bell = bell(level, node.anchor());
                if (bell.isEmpty()) {
                    continue;
                }
                spot = standable(level, bell.get().getX() + POST_GAP, bell.get().getZ());
                reader = bell;
            } else {
                var box = box(level, i);
                if (box.isEmpty()) {
                    continue;
                }
                var door = door(box.get(), parent(i));
                spot = standable(level, door.getX(), door.getZ());
                reader = Optional.of(door.offset(door.getX() - JianghuPlan.centre(box.get()).getX(), 0,
                        door.getZ() - JianghuPlan.centre(box.get()).getZ()));
            }
            if (spot.isEmpty()) {
                continue;
            }
            post(level, spot.get(), reader.get(), neighbours(i));
            posts.set(i, new Post(i, spot));
            setDirty();
        }
    }

    /** 起点村的钟：起点四周几块区块都载入了才找；没有钟就立在起点上。 */
    private static Optional<BlockPos> bell(ServerLevel level, BlockPos anchor) {
        int cx = anchor.getX() >> 4;
        int cz = anchor.getZ() >> 4;
        for (int x = cx - START_AREA; x <= cx + START_AREA; x++) {
            for (int z = cz - START_AREA; z <= cz + START_AREA; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) {
                    return Optional.empty();
                }
            }
        }
        var bell = level.getPoiManager().findClosest(type -> type.is(PoiTypes.MEETING), level::isLoaded, anchor,
                BELL_SEARCH, PoiManager.Occupancy.ANY);
        return Optional.of(bell.orElse(anchor));
    }

    /** 据点放完以后的占地；清江渡由它自己铺，铺完才有。 */
    private Optional<BoundingBox> box(ServerLevel level, int node) {
        if (nodes.get(node).key().equals(JianghuPlan.FERRY)) {
            return QingjiangFerry.get(level).site().map(QingjiangFerry.Site::bounds);
        }
        return pieces.stream().filter(piece -> piece.plan.node() == node && piece.done() && !piece.abandoned).findFirst()
                .map(Piece::box);
    }

    /** 挂在哪一处后面：连到它的第一条边的另一头。 */
    private int parent(int node) {
        for (var edge : edges) {
            if (edge.b() == node) {
                return edge.a();
            }
        }
        return 0;
    }

    /** 门口：占地朝 toward 那一边的正中，往外 {@link #POST_GAP} 格。 */
    BlockPos door(BoundingBox box, int toward) {
        var centre = JianghuPlan.centre(box);
        var target = nodes.get(toward).anchor();
        int dx = target.getX() - centre.getX();
        int dz = target.getZ() - centre.getZ();
        if (Math.abs(dx) >= Math.abs(dz)) {
            return new BlockPos(dx > 0 ? box.maxX() + POST_GAP : box.minX() - POST_GAP, centre.getY(), centre.getZ());
        }
        return new BlockPos(centre.getX(), centre.getY(), dz > 0 ? box.maxZ() + POST_GAP : box.minZ() - POST_GAP);
    }

    /** 相邻几处，近的在前。 */
    List<JianghuPlan.Node> neighbours(int node) {
        var found = new ArrayList<JianghuPlan.Node>();
        for (var edge : edges) {
            if (edge.a() == node) {
                found.add(nodes.get(edge.b()));
            } else if (edge.b() == node) {
                found.add(nodes.get(edge.a()));
            }
        }
        var here = nodes.get(node).anchor();
        found.sort(Comparator.comparingDouble(other -> other.anchor().distSqr(here)));
        return found;
    }

    /**
     * (x, z) 附近能立牌子的一格：脚下实心不是水，本格空着；附近区块没全载入为空。
     * 先找脚下是天然地面（草、土、路、沙、砾、石）的，免得立到村屋屋顶上；附近都是房子才退一步，哪里能立立哪里。
     */
    static Optional<BlockPos> standable(ServerLevel level, int x, int z) {
        for (int cx = (x - POST_SEARCH) >> 4; cx <= (x + POST_SEARCH) >> 4; cx++) {
            for (int cz = (z - POST_SEARCH) >> 4; cz <= (z + POST_SEARCH) >> 4; cz++) {
                if (level.getChunkSource().getChunkNow(cx, cz) == null) {
                    return Optional.empty();
                }
            }
        }
        return spot(level, x, z, true /* natural */).or(() -> spot(level, x, z, false /* natural */));
    }

    private static Optional<BlockPos> spot(ServerLevel level, int x, int z, boolean natural) {
        for (int r = 0; r <= POST_SEARCH; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;
                    }
                    var pos = new BlockPos(x + dx, JianghuBuild.ground(level, x + dx, z + dz) + 1, z + dz);
                    var below = level.getBlockState(pos.below());
                    var here = level.getBlockState(pos);
                    if (below.isSolid() && below.getFluidState().isEmpty() && here.canBeReplaced()
                            && here.getFluidState().isEmpty() && (!natural || natural(below))) {
                        return Optional.of(pos);
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static boolean natural(net.minecraft.world.level.block.state.BlockState ground) {
        return ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.DIRT_PATH) || ground.is(Blocks.GRAVEL)
                || ground.is(net.minecraft.tags.BlockTags.DIRT) || ground.is(net.minecraft.tags.BlockTags.SAND)
                || ground.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD);
    }

    /** 立一块路标，正面朝 reader 那一侧，写上 to 里各处的方向和步数（正面两处，背面两处）。 */
    static void post(ServerLevel level, BlockPos at, BlockPos reader, List<JianghuPlan.Node> to) {
        double yaw = Math.toDegrees(Math.atan2(reader.getX() - at.getX(), at.getZ() - reader.getZ()));
        int rotation = Math.floorMod((int) Math.floor((yaw + 180) / 22.5 + 0.5), 16);
        level.setBlock(at, Blocks.OAK_SIGN.defaultBlockState().setValue(StandingSignBlock.ROTATION, rotation),
                Block.UPDATE_ALL);
        route(level, at, to, false /* keepOriginal */);
    }

    /** 路标上的字：每处两行，「东南 清江渡」「约一千步」。 */
    static List<String> lines(BlockPos from, List<JianghuPlan.Node> to) {
        var lines = new ArrayList<String>();
        for (var node : to) {
            lines.add(JianghuPlan.bearing(from, node.anchor()) + " " + JianghuPlan.name(node.key()));
            lines.add(JianghuPlan.paces(from, node.anchor()));
        }
        while (lines.size() < 2 * LINES) {
            lines.add("");
        }
        return lines;
    }

    /** 改写 at 处告示牌：正面写前两处；keepOriginal 时把原来正面的字挪到背面，否则背面写后两处。上蜡，玩家改不了。 */
    static void route(ServerLevel level, BlockPos at, List<JianghuPlan.Node> to, boolean keepOriginal) {
        if (!(level.getBlockEntity(at) instanceof SignBlockEntity sign)) {
            LOGGER.warn("江湖布局：{} 没有告示牌，路标没写上", at.toShortString());
            return;
        }
        var lines = lines(at, to);
        var original = sign.getFrontText();
        var front = original;
        var back = sign.getBackText();
        for (int i = 0; i < LINES; i++) {
            front = front.setMessage(i, Component.literal(lines.get(i)));
            back = back.setMessage(i, keepOriginal ? original.getMessage(i, false)
                    : Component.literal(lines.get(LINES + i)));
        }
        sign.setText(front, true /* front */);
        sign.setText(back, false /* front */);
        sign.setWaxed(true);
        sign.setChanged();
        var state = level.getBlockState(at);
        level.sendBlockUpdated(at, state, state, Block.UPDATE_CLIENTS);
    }

    /** 只改正面：写 to 里两处的方向和步数，背面不动。 */
    static void front(ServerLevel level, BlockPos at, List<JianghuPlan.Node> to) {
        if (!(level.getBlockEntity(at) instanceof SignBlockEntity sign)) {
            return;
        }
        var lines = lines(at, to);
        var front = sign.getFrontText();
        for (int i = 0; i < LINES; i++) {
            front = front.setMessage(i, Component.literal(lines.get(i)));
        }
        sign.setText(front, true /* front */);
        sign.setChanged();
        var state = level.getBlockState(at);
        level.sendBlockUpdated(at, state, state, Block.UPDATE_CLIENTS);
    }

    static void registerCommand() {
        MeridianCommands.register(MeridianCommands.Branch.DEBUG, "jianghu", MeridianCommands.GAMEMASTER,
                (node, registry) -> node.executes(context -> status(context.getSource())));
    }

    /** 调试：打印坐标表和铺设进度。 */
    private static int status(CommandSourceStack source) {
        var layout = get(source.getLevel());
        if (!layout.planned()) {
            source.sendFailure(Component.literal(layout.planning != null ? "江湖布局还在定" : "江湖布局还没定（超平坦世界不布局）"));
            return 0;
        }
        for (var line : layout.table()) {
            source.sendSuccess(() -> Component.literal(line), false /* broadcastToOps */);
        }
        var ferry = QingjiangFerry.get(source.getLevel());
        source.sendSuccess(() -> Component.literal("清江渡 " + (ferry.site().isPresent() ? "已放完" : "还没铺完")),
                false /* broadcastToOps */);
        return 1;
    }
}
