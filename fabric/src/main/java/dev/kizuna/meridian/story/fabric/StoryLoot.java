package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;

/** 会再来的剧情来客死前清空随身物：背囊里的钱财和装备都不掉，免得杀了再来能刷（用户 12-02：周前辈死了掉铜钱）。 */
final class StoryLoot {
    private StoryLoot() { }

    static void strip(Mob mob) {
        // 掉落表也不出东西（技法卷轴之类）；剧情另放的玉佩、断刃不走掉落表，照旧掉。
        mob.addTag(StoryKillings.NO_LOOT);
        if (MobInventories.supports(mob)) {
            var pack = MobInventories.open(mob);
            for (int slot = 0; slot < MobInventory.SIZE; slot++) {
                pack.extract(slot, Integer.MAX_VALUE);
            }
        }
        for (var slot : EquipmentSlot.values()) {
            mob.setItemSlot(slot, ItemStack.EMPTY);
        }
    }
}
