package dev.kizuna.meridian.story.api;

import dev.kizuna.meridian.story.fabric.JianghuSitesReader;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * 给别的仓用的只读查询：江湖布局定下的七处（起点村和六处据点）、它们之间的连线、连线上的路亭和土地庙、各处路标。
 * 只读不写，选位和放置都不经过这里。{@link #of} 只在服务端主线程调用，别的线程用 {@link #snapshot}；布局还没定好时为空。
 */
public final class JianghuSites {
    /** 起点村的键；它没有占地，中心是村钟附近定下的起点。 */
    public static final String START = "start";
    /** 灰栈的键；起点村到灰栈那条连线是官道主干。 */
    public static final String HUI_ZHAN = "hui_zhan";

    private JianghuSites() { }

    /** 主世界里定下的江湖布局；还没定好为空。 */
    public static Optional<Layout> of(ServerLevel level) {
        return JianghuSitesReader.read(level);
    }

    /**
     * 世界生成线程、后台线程上读的快照：主线程每秒抄一份不可变的布局发布出来，任何线程都能读，最多晚一秒。
     * 布局还没定好、服务器没开时为空。结构选址避让剧情场地用它（选址时布局可能还没定，读到空要当作没有）。
     */
    public static Optional<Layout> snapshot() {
        return JianghuSitesReader.snapshot();
    }

    /**
     * 登记已经有主的地：江湖布局定位置、挪据点时让开（四周另留出垫土坡的宽）。模组初始化时登记。
     * 定布局的后台线程上会调，要线程安全，可以现算；定一回布局、清江渡对一回岸线各问一遍，每回要给一样的答案，抛异常就当没占。这时 {@link #snapshot} 还是空的，
     * 自己选址又避让剧情场地的一方要在这里把地方定下来，之后不再改，两边才不会撞上。
     */
    public static void keepClear(Function<ServerLevel, List<BoundingBox>> boxes) {
        JianghuSitesReader.keepClear(boxes);
    }

    /**
     * 一处。
     * @param key    键：start、hui_zhan、qingjiang、mingting_hui、river_training、baiwei_guan、cave_terrace
     * @param name   路标上的名字（「灰栈」「村子」）
     * @param anchor 占地中心、地面那一格
     * @param bounds 建筑连整地外沿占的范围；起点村没有
     * @param built  建筑已经铺完
     */
    public record Site(String key, String name, BlockPos anchor, Optional<BoundingBox> bounds, boolean built) { }

    /**
     * 两处之间的一条连线，a、b 是 {@link Layout#sites()} 的下标。
     * @param trunk 官道主干（起点村到灰栈）
     */
    public record Link(int a, int b, boolean trunk) { }

    /**
     * 连线上的一件小建筑。
     * @param kind      pavilion（路亭）或 shrine（土地庙）
     * @param variant   变体键，如 pavilion_tea_stall
     * @param link      所在连线的下标
     * @param bounds    占的范围
     * @param rotation  转向
     * @param abandoned 地方不合适，这一件不放了
     */
    public record Wayside(String kind, String variant, int link, BoundingBox bounds, Rotation rotation,
                          boolean abandoned) { }

    /** 一处立好的路标，site 是 {@link Layout#sites()} 的下标。 */
    public record Post(int site, BlockPos at) { }

    public record Layout(List<Site> sites, List<Link> links, List<Wayside> waysides, List<Post> posts) {
        public Layout {
            sites = List.copyOf(sites);
            links = List.copyOf(links);
            waysides = List.copyOf(waysides);
            posts = List.copyOf(posts);
        }
    }
}
