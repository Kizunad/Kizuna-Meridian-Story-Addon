package dev.kizuna.meridian.story.fabric.mixin;

import dev.kizuna.meridian.story.fabric.StorySkins;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.UseItemGoal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 原版流浪商人天一黑就喝隐身药水。借这副身子的剧情人物（穿了剧情皮肤的）不喝：夜里走来、逃开的摊主会凭空不见。
 * 没穿剧情皮肤的原版商人照旧；解隐身的牛奶不拦。
 */
@Mixin(UseItemGoal.class)
abstract class TraderPotionMixin {
    @Shadow @Final private Mob mob;
    @Shadow @Final private ItemStack item;

    @Inject(method = "canUse", at = @At("HEAD"), cancellable = true)
    private void meridianStory$staysVisible(CallbackInfoReturnable<Boolean> callback) {
        if (item.is(Items.POTION) && mob.hasAttached(StorySkins.SKIN)) {
            callback.setReturnValue(false);
        }
    }
}
