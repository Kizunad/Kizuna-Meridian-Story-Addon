package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.currency.CurrencyMod;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 黑店的钱物：喝酒前核出的可失栈，以及藏货处和地窖里预置的实货。 */
final class InnGoods {
    static final int MONEY_STACKS = 1;
    static final int SUPPLY_STACKS = 2;
    static final int PACKS = RoadInns.PACKS.size();

    /** 一栈可失物：背包槽位和那一刻的原栈副本。签名记槽位、物品、件数和组件，点击时逐项复核。 */
    record Risk(int slot, ItemStack stack) {
        String signature() {
            var item = BuiltInRegistries.ITEM.getKey(stack.getItem());
            return slot + ":" + item + "x" + stack.getCount() + "#" + ItemStack.hashItemAndComponents(stack);
        }
    }

    private InnGoods() { }

    /** 主背包和快捷栏按槽位顺序：至多一栈铜钱或银两、两栈寻常吃食。穿戴、信物、绑定卷一概不算。 */
    static List<Risk> atRisk(ServerPlayer player) {
        var inventory = player.getInventory();
        var risks = new ArrayList<Risk>();
        int money = 0;
        int supplies = 0;
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
            var stack = inventory.getItem(slot);
            if (guarded(stack)) {
                continue;
            }
            if (money(stack) && money < MONEY_STACKS) {
                money++;
                risks.add(new Risk(slot, stack.copy()));
            } else if (supply(stack) && supplies < SUPPLY_STACKS) {
                supplies++;
                risks.add(new Risk(slot, stack.copy()));
            }
        }
        return risks;
    }

    /**
     * 唯一的保护谓词：空栈、穿戴与兵器（能装备或有耐久）、带剧情或绑定数据的物品（信物、卷轴、封包）都不能被偷。
     * 各分支只调用这一处，不再另写判断。
     */
    static boolean guarded(ItemStack stack) {
        return stack.isEmpty() || stack.has(DataComponents.CUSTOM_DATA) || stack.has(DataComponents.EQUIPPABLE)
                || stack.isDamageableItem() || !(money(stack) || supply(stack));
    }

    private static boolean money(ItemStack stack) {
        return CurrencyMod.catalog().denominations().stream()
                .anyMatch(coin -> BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(coin.item()));
    }

    private static boolean supply(ItemStack stack) {
        return stack.has(DataComponents.FOOD);
    }

    static List<String> signatures(List<Risk> risks) {
        return risks.stream().map(Risk::signature).toList();
    }

    static List<ItemStack> stacks(List<Risk> risks) {
        return risks.stream().map(Risk::stack).toList();
    }

    /** 悬停清单：本次核到的实际名称和件数。 */
    static Component describe(List<Risk> risks) {
        var line = Component.empty();
        for (int index = 0; index < risks.size(); index++) {
            if (index > 0) {
                line.append(Component.translatable("story.meridian_story.road_inn.separator"));
            }
            var stack = risks.get(index).stack();
            line.append(Component.translatable("story.meridian_story.road_inn.stack", stack.getHoverName(),
                    stack.getCount()));
        }
        return line;
    }

    /** 酒桌上说的那包货：藏货处破木架下预置的实货。带黑店赃物的记号，鬼市收货人认得。 */
    static List<ItemStack> cacheGoods() {
        return StolenGoods.inn(List.of(new ItemStack(Items.IRON_INGOT, 4), new ItemStack(Items.LEATHER, 3),
                new ItemStack(Items.COOKED_BEEF, 4)), "cache");
    }

    /** 地窖里各绣着姓的包袱，每包一份预置实货，同样带黑店赃物的记号。 */
    static List<ItemStack> packGoods(int pack) {
        return StolenGoods.inn(switch (pack) {
            case 0 -> List.of(new ItemStack(Items.GOLD_NUGGET, 6), new ItemStack(Items.BREAD, 3));
            case 1 -> List.of(new ItemStack(Items.ARROW, 12), new ItemStack(Items.STRING, 4));
            default -> List.of(new ItemStack(Items.WOOL.white(), 4), new ItemStack(Items.COPPER_INGOT, 5));
        }, "pack_" + pack);
    }
}
