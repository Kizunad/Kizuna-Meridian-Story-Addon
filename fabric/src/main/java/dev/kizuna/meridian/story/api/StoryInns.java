package dev.kizuna.meridian.story.api;

import dev.kizuna.meridian.story.fabric.StoryInnsDesk;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** 荒路客栈的只读入口：给坐店的新店家用。只在服务端主线程调；登记那一样在模组初始化时调。 */
public final class StoryInns {
    private StoryInns() { }

    /**
     * 一家建好的店。各处都是人站的那一格，按这家店是哪一栋换算过。
     *
     * @param origin 模板西北下角；时间线里这家店的事都记在这一点上
     * @param door 前门
     * @param counter 掌柜站的地方
     * @param seat 桌边客人的位子
     * @param bed 里间的床
     * @param shed 柴房门
     */
    public record Inn(BlockPos origin, BlockPos door, BlockPos counter, BlockPos seat, BlockPos bed, BlockPos shed) { }

    /** 离这里最近、在 range 格以内的一家；没有为空。 */
    public static Optional<Inn> nearest(ServerLevel level, BlockPos from, int range) {
        return StoryInnsDesk.nearest(level, from, range);
    }

    /** 登记「换了掌柜的店由我派人坐店」。没人登记时，换掌柜以后的店照关着的样子，不会空着店又开起黑店来。 */
    public static void tend() {
        StoryInnsDesk.tend();
    }
}
