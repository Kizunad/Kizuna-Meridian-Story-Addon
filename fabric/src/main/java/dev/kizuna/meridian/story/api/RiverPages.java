package dev.kizuna.meridian.story.api;

import dev.kizuna.meridian.story.fabric.RiverPageDesk;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * 踏江残页的出处：野外箱笼这类地方要放一页时问这里，不要自己把残页写进战利品表。
 * 缺哪页给哪页，按页序；已经学会的、身上带着的、刚给过的都不再给。只在服务端主线程调。
 */
public final class RiverPages {
    private RiverPages() { }

    /** 他眼下还有没有缺的页，不记账；都有了、或剧情进度读不到为假。先问再决定这口箱子放不放。 */
    public static boolean missing(ServerPlayer player) {
        return RiverPageDesk.missing(player);
    }

    /** 取出他还缺的那一页并记下给过了，发起方负责放进箱子或交到手上；没有可给的为空。 */
    public static Optional<ItemStack> take(ServerPlayer player) {
        return RiverPageDesk.take(player);
    }
}
