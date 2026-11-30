package dev.kizuna.meridian.story.fabric.mixin;

import dev.kizuna.meridian.story.fabric.WuxiaSwings;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class PlayerSwingMixin {
    @Shadow public ServerPlayer player;

    // 原版已切回主线程处理完挥手；功法施放中的挥手包被宿主在开头拦下，到不了这里。只认主手。
    @Inject(method = "handleAnimate", at = @At("TAIL"))
    private void meridianStory$swung(ServerboundSwingPacket packet, CallbackInfo callback) {
        if (packet.getHand() == InteractionHand.MAIN_HAND) {
            WuxiaSwings.swung(player);
        }
    }
}
