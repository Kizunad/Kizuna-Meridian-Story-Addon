package dev.kizuna.meridian.story.fabric.client.mixin;

import dev.kizuna.meridian.story.fabric.client.FightVfxRecording;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 格斗特效录像：数本机加的血花粒子（功法库命中粒子里的下界疣块、红石块碎屑，原版打斗不出这两种）。 */
@Mixin(ClientLevel.class)
public abstract class FightVfxBloodMixin {
    @Inject(method = "addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V", at = @At("HEAD"))
    private void countBlood(ParticleOptions options, double x, double y, double z, double xd, double yd, double zd,
                            CallbackInfo info) {
        if (options instanceof BlockParticleOption block
                && (block.getState().getBlock() == Blocks.NETHER_WART_BLOCK
                || block.getState().getBlock() == Blocks.REDSTONE_BLOCK)) {
            FightVfxRecording.BLOOD.incrementAndGet();
        }
    }
}
