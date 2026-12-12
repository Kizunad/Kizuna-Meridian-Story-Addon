package dev.kizuna.meridian.story.fabric;

import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/**
 * 剧情赃物的记号：鬼市收货人凭这个认货。黑店藏货处、地窖包袱里取出的实货记「黑店」；剧情里的仇家、追兵、打手手上的兵器记「仇家」。
 * 记号只在物品的自定义数据里，不显示。认不出来历的东西收货人不当赃物收。
 */
final class StolenGoods {
    static final String INN = "meridian_story_inn_loot";
    static final String FOE = "meridian_story_foe_weapon";

    private StolenGoods() { }

    static ItemStack inn(ItemStack stack, String origin) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(INN, origin));
        return stack;
    }

    static List<ItemStack> inn(List<ItemStack> stacks, String origin) {
        return stacks.stream().map(stack -> inn(stack, origin)).toList();
    }

    static ItemStack foe(ItemStack stack, String who) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(FOE, who));
        return stack;
    }

    static boolean inn(ItemStack stack) {
        return has(stack, INN);
    }

    static boolean foe(ItemStack stack) {
        return has(stack, FOE);
    }

    private static boolean has(ItemStack stack, String key) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().contains(key);
    }
}
