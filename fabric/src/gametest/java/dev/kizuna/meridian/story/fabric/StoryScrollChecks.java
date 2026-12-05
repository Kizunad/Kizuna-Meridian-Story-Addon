package dev.kizuna.meridian.story.fabric;

import net.minecraft.server.level.ServerPlayer;

/** 剧情给卷的用例共用：数本人身上某个来源卷池里的卷有几份。 */
final class StoryScrollChecks {
    private StoryScrollChecks() { }

    static int count(ServerPlayer player, String source) {
        var pool = StoryScrolls.pool(source);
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
