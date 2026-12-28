package dev.kizuna.meridian.story.fabric.client.mixin;

import dev.kizuna.meridian.story.fabric.NpcReactRecording;
import dev.kizuna.meridian.story.fabric.RiverTreadRecording;
import dev.kizuna.meridian.story.fabric.WagerRecording;
import dev.kizuna.meridian.story.fabric.SectRecording;
import dev.kizuna.meridian.story.fabric.client.BookFormsRecording;
import dev.kizuna.meridian.story.fabric.client.FightVfxRecording;
import dev.kizuna.meridian.story.fabric.client.NpcSwingRecording;
import dev.kizuna.meridian.story.fabric.client.NpcWornRecording;
import dev.kizuna.meridian.story.fabric.client.StanceRecording;
import dev.kizuna.meridian.story.fabric.client.YunxiRecording;
import dev.kizuna.meridian.story.fabric.client.ZhenqiChainRecording;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public abstract class RecordingCameraMixin {
    @Shadow protected abstract void setRotation(float yaw, float pitch);
    @Shadow protected abstract void setPosition(double x, double y, double z);

    @Inject(method = "alignWithEntity", at = @At("TAIL"))
    private void pinSideView(float partialTick, CallbackInfo info) {
        // 固定侧视机位；镜头实体仍是本地玩家，可以走动和施放。
        var view = YunxiRecording.camera() != null ? YunxiRecording.camera()
                : BookFormsRecording.view() != null ? BookFormsRecording.view()
                : NpcSwingRecording.view() != null ? NpcSwingRecording.view()
                : NpcWornRecording.view() != null ? NpcWornRecording.view()
                : StanceRecording.view() != null ? StanceRecording.view()
                : RiverTreadRecording.view() != null ? RiverTreadRecording.view()
                : ZhenqiChainRecording.view() != null ? ZhenqiChainRecording.view() : FightVfxRecording.camera();
        if (view != null) {
            setRotation(view.yaw(), view.pitch());
            setPosition(view.x(), view.y(), view.z());
        }
        var pair = SectRecording.view() != null ? SectRecording.view() : NpcReactRecording.view();
        if (pair != null) {
            setRotation(pair.yaw(), pair.pitch());
            setPosition(pair.x(), pair.y(), pair.z());
        }
        var wager = WagerRecording.view();
        if (wager != null) {
            setRotation(wager.yaw(), wager.pitch());
            setPosition(wager.x(), wager.y(), wager.z());
        }
    }
}
