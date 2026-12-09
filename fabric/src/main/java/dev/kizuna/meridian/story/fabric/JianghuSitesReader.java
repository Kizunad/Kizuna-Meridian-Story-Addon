package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.api.JianghuSites;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** {@link JianghuSites} 的实现：把存档里的江湖布局抄成只读的记录，不改布局。 */
public final class JianghuSitesReader {
    private static final Set<String> TRUNK = Set.of(JianghuPlan.START, "hui_zhan");

    private JianghuSitesReader() { }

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
