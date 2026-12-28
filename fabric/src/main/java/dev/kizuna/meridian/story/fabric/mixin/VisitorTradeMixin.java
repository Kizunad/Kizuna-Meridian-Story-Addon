package dev.kizuna.meridian.story.fabric.mixin;

import dev.kizuna.meridian.story.fabric.StoryFabric;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 剧情来客借的是村民的身子：没人接的右键落到村民自己手里时，不开原版的绿宝石买卖。
 * 拦在这里而不拦在右键事件上：各仓的搭话（江湖往来那个「搭话」也在内）、命名牌、拴绳都在它前面，一个也不会吃掉。
 */
@Mixin(Villager.class)
abstract class VisitorTradeMixin {
    @Inject(method = "mobInteract", at = @At("HEAD"), cancellable = true)
    private void meridianStory$noTrade(Player player, InteractionHand hand,
                                       CallbackInfoReturnable<InteractionResult> callback) {
        var self = (Villager) (Object) this;
        if (!self.level().isClientSide() && StoryFabric.borrowed(self)) {
            callback.setReturnValue(InteractionResult.SUCCESS);
        }
    }
}
