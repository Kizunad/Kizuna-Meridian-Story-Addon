package dev.kizuna.meridian.story.fabric.mixin;

import dev.kizuna.meridian.story.fabric.GraveHeirloom;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 任何附魔都不适用于旧剑：附魔台选附魔、铁砧附魔书、战利品与交易的随机附魔都经过这三处判断。 */
@Mixin(Enchantment.class)
abstract class HeirloomEnchantmentMixin {
    @Inject(method = {"canEnchant", "isSupportedItem", "isPrimaryItem"}, at = @At("HEAD"), cancellable = true)
    private void meridianStory$sealed(ItemStack stack, CallbackInfoReturnable<Boolean> callback) {
        if (GraveHeirloom.sealed(stack)) {
            callback.setReturnValue(false);
        }
    }
}
