package dev.kizuna.meridian.story.fabric.mixin;

import dev.kizuna.meridian.story.fabric.GraveHeirloom;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 原版铁剑的属性带着「可附魔」：旧剑放上附魔台也不亮选项。 */
@Mixin(ItemStack.class)
abstract class HeirloomEnchantableMixin {
    @Inject(method = "isEnchantable", at = @At("HEAD"), cancellable = true)
    private void meridianStory$sealed(CallbackInfoReturnable<Boolean> callback) {
        if (GraveHeirloom.sealed((ItemStack) (Object) this)) {
            callback.setReturnValue(false);
        }
    }

    @Inject(method = "isValidRepairItem", at = @At("HEAD"), cancellable = true)
    private void meridianStory$noRepairItem(ItemStack material, CallbackInfoReturnable<Boolean> callback) {
        // 铁锭不再算旧剑的修补材料。
        if (GraveHeirloom.sealed((ItemStack) (Object) this)) {
            callback.setReturnValue(false);
        }
    }
}
