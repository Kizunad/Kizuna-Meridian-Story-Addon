package dev.kizuna.meridian.story.fabric.mixin;

import dev.kizuna.meridian.story.fabric.GraveScabbard;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 拿在手上的旧剑用到断时不消失：原处换成同号的断剑（挥砍、挖掘的原版损耗都走这里）。 */
@Mixin(ItemStack.class)
abstract class HeirloomBreakMixin {
    @Inject(method = "hurtAndBreak(ILnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;)V",
            at = @At("HEAD"), cancellable = true)
    private void meridianStory$snap(int amount, LivingEntity owner, EquipmentSlot slot, CallbackInfo callback) {
        if (GraveScabbard.snap((ItemStack) (Object) this, owner, slot, amount)) {
            callback.cancel();
        }
    }
}
