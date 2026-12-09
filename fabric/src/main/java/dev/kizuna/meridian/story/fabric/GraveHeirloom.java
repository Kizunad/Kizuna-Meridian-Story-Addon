package dev.kizuna.meridian.story.fabric;

import net.minecraft.world.item.ItemStack;

/**
 * 养父的旧剑（完好的、断裂的）不接受任何附魔，也不能上铁砧修补或合并（用户 12-06「这把剑无法敲上任何附魔」「不能在铁毡上修」）。
 * 拦截点在 mixin 里：附魔本身的适用判断、物品能否附魔、铁砧出结果。只认物品种类，不看编号：别人捡到也一样。
 */
public final class GraveHeirloom {
    private GraveHeirloom() {
        // 只有静态判断。
    }

    /** 这件是不是不许附魔、不许上铁砧的旧剑。 */
    public static boolean sealed(ItemStack stack) {
        return stack.is(GraveItems.SWORD) || stack.is(GraveItems.BROKEN_SWORD);
    }
}
