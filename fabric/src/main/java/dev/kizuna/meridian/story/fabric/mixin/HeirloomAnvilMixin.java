package dev.kizuna.meridian.story.fabric.mixin;

import dev.kizuna.meridian.story.fabric.GraveHeirloom;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.ItemCombinerMenu;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 旧剑放在铁砧左格、右格放了任何东西（铁锭、另一把剑、附魔书）都不出结果：不能修、不能合并、不能附魔。
 * 右格空着只改名照原版。旧剑放右格去修别的剑同样不行。
 */
@Mixin(AnvilMenu.class)
abstract class HeirloomAnvilMixin {
    private static final int LEFT = 0;
    private static final int RIGHT = 1;
    private static final int RESULT = 2;

    @Shadow @Final private DataSlot cost;

    @Inject(method = "createResult", at = @At("HEAD"), cancellable = true)
    private void meridianStory$sealed(CallbackInfo callback) {
        var menu = (ItemCombinerMenu) (Object) this;
        ItemStack left = menu.getSlot(LEFT).getItem();
        ItemStack right = menu.getSlot(RIGHT).getItem();
        boolean touched = GraveHeirloom.sealed(left) && !right.isEmpty() || GraveHeirloom.sealed(right);
        if (touched) {
            menu.getSlot(RESULT).set(ItemStack.EMPTY);
            cost.set(0);
            callback.cancel();
        }
    }
}
