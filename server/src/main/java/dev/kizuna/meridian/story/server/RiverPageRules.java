package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RiverTread;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** 踏江残页怎么出：缺哪页出哪页，按页序；给出去的一页在本人学会或弄丢以前不再出第二张。 */
public final class RiverPageRules {
    /** 眼下做得出来的页，按页序。 */
    public static final List<String> PAGES = List.of("meridian_story:river_page_one", "meridian_story:river_page_two");
    /** 给出去这么久还没学会、身上也没有，就当是丢了，可以再出（在线刻，三个在线日）。 */
    public static final long LOST_AFTER = 3 * WuxiaRules.DAY;

    private RiverPageRules() { }

    /** held：已经学会的和身上带着的页。 */
    public static Optional<String> next(RiverTread river, Set<String> held, long now) {
        return PAGES.stream().filter(page -> !held.contains(page))
                .filter(page -> !river.containsPagesGiven(page)
                        || now - river.getPagesGivenOrThrow(page) >= LOST_AFTER)
                .findFirst();
    }

    public static RiverTread given(RiverTread river, String page, long now) {
        return river.toBuilder().putPagesGiven(page, now).build();
    }
}
