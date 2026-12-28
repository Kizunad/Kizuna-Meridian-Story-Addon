package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.api.JianghuSites;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** {@link JianghuSites} 的实现：把存档里的江湖布局抄成只读的记录，不改布局。 */
public final class JianghuSitesReader {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    private static final Set<String> TRUNK = Set.of(JianghuPlan.START, "hui_zhan");

    /** 快照多少刻抄一次。 */
    private static final int SNAPSHOT_TICKS = 20;
    private static volatile Optional<JianghuSites.Layout> snapshot = Optional.empty();

    private static final List<Function<ServerLevel, List<BoundingBox>>> TAKEN = new CopyOnWriteArrayList<>();
    /** 问的时候出过错的登记方，日志只记头一回。 */
    private static final Set<Function<ServerLevel, List<BoundingBox>>> FAILED = ConcurrentHashMap.newKeySet();

    private JianghuSitesReader() { }

    public static void keepClear(Function<ServerLevel, List<BoundingBox>> boxes) {
        TAKEN.add(boxes);
    }

    /** 别的附属占下的地，全部问一遍；登记的一方可能要现算，别在主线程上问。 */
    static List<BoundingBox> taken(ServerLevel level) {
        return taken(level, TAKEN);
    }

    /** 逐个问：哪一方抛了异常就当它没占地，别让一家出错把整个世界的江湖布局卡住。 */
    static List<BoundingBox> taken(ServerLevel level, List<Function<ServerLevel, List<BoundingBox>>> sources) {
        List<BoundingBox> all = new ArrayList<>();
        for (var source : sources) {
            try {
                all.addAll(List.copyOf(source.apply(level)));
            } catch (RuntimeException | LinkageError failure) {
                if (FAILED.add(source)) {
                    LOGGER.error("江湖布局：一方登记的占地问不出来，当作没占", failure);
                }
            }
        }
        return List.copyOf(all);
    }

    /** 开服后每秒在主线程抄一份快照；关服清掉，免得下一个世界读到上一个的。 */
    public static void register() {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % SNAPSHOT_TICKS == 0) {
                publish(server.overworld());
            }
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(server -> publish(server.overworld()));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(server -> snapshot = Optional.empty());
    }

    /** 立刻抄一份（主线程）。 */
    public static void publish(ServerLevel level) {
        snapshot = read(level);
    }

    public static Optional<JianghuSites.Layout> snapshot() {
        return snapshot;
    }

    public static Optional<JianghuSites.Layout> read(ServerLevel level) {
        return read(JianghuLayout.get(level));
    }

    static Optional<JianghuSites.Layout> read(JianghuLayout layout) {
        if (!layout.planned()) {
            return Optional.empty();
        }
        var nodes = layout.nodes();
        List<JianghuSites.Site> sites = new ArrayList<>();
        for (int i = 0; i < nodes.size(); i++) {
            var node = nodes.get(i);
            sites.add(new JianghuSites.Site(node.key(), JianghuPlan.name(node.key()), node.anchor(), bounds(layout, i),
                    layout.built(node.key())));
        }
        List<JianghuSites.Link> links = new ArrayList<>();
        for (var edge : layout.edges()) {
            boolean trunk = Set.of(nodes.get(edge.a()).key(), nodes.get(edge.b()).key()).equals(TRUNK);
            links.add(new JianghuSites.Link(edge.a(), edge.b(), trunk));
        }
        List<JianghuSites.Wayside> waysides = new ArrayList<>();
        for (var piece : layout.pieces()) {
            if (!piece.plan.kind().equals(JianghuPlan.Piece.SITE)) {
                waysides.add(new JianghuSites.Wayside(piece.plan.kind(), piece.plan.variant(), piece.plan.edge(),
                        piece.box(), piece.plan.rotation(), piece.abandoned));
            }
        }
        List<JianghuSites.Post> posts = new ArrayList<>();
        for (var post : layout.posts()) {
            post.at().ifPresent(at -> posts.add(new JianghuSites.Post(post.node(), at)));
        }
        return Optional.of(new JianghuSites.Layout(sites, links, waysides, posts));
    }

    /** 一处据点占的范围（连整地外沿）；清江渡取三块拼起来的范围，起点村没有。 */
    private static Optional<BoundingBox> bounds(JianghuLayout layout, int node) {
        if (layout.nodes().get(node).key().equals(JianghuPlan.FERRY)) {
            return layout.ferry().map(QingjiangFerry.Site::bounds);
        }
        return layout.pieces().stream()
                .filter(piece -> piece.plan.kind().equals(JianghuPlan.Piece.SITE) && piece.plan.node() == node)
                .findFirst()
                .map(JianghuLayout.Piece::reach);
    }
}
