package dev.kizuna.meridian.story.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.kizuna.meridian.story.fabric.client.FightVfxRecording;
import dev.kizuna.playeranimation.client.SwingTrails;
import java.util.List;
import net.minecraft.client.renderer.SubmitNodeCollector;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 格斗特效录像：数 PA 每次重画交出去几条风痕。 */
@Mixin(value = SwingTrails.class, remap = false)
public abstract class FightVfxCountMixin {
    @Inject(method = "submit", at = @At("HEAD"))
    private static void countRibbons(List<SwingTrails.Ribbon> ribbons, PoseStack matrices,
                                     SubmitNodeCollector collector, CallbackInfo info) {
        FightVfxRecording.RIBBONS.addAndGet(ribbons.size());
    }
}
