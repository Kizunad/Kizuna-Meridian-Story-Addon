package dev.kizuna.meridian.story.fabric;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;

/** 剧情给卷的用例共用：数本人身上某个来源卷池里的卷有几份。 */
final class StoryScrollChecks {
    private StoryScrollChecks() { }

    static int count(ServerPlayer player, String source) {
        return count(player, StoryScrolls.pool(source));
    }

    /** 添头给的对不对：按本场该抽到就恰好一份，没抽到就一份都没有。 */
    static boolean extraMatches(ServerPlayer player, String source, String scene) {
        int due = StoryScrolls.extra(source, scene).isPresent() ? 1 : 0;
        return count(player, StoryScrolls.extraPool(source)) == due;
    }

    private static int count(ServerPlayer player, TagKey<Item> pool) {
        var inventory = player.getInventory();
        int total = 0;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            var stack = inventory.getItem(slot);
            if (stack.is(pool)) {
                total += stack.getCount();
            }
        }
        return total;
    }
}
