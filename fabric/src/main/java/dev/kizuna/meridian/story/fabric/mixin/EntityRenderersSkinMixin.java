package dev.kizuna.meridian.story.fabric.mixin;

import dev.kizuna.meridian.story.fabric.client.SkinnedActorRenderer;
import java.util.Map;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.minecraft.world.entity.EntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 原版重建按类型的渲染器表时，用同一个上下文把人形模型渲染器也建一份。 */
@Mixin(EntityRenderers.class)
public abstract class EntityRenderersSkinMixin {
    @Inject(method = "createEntityRenderers", at = @At("HEAD"))
    private static void meridian$buildSkinnedActor(EntityRendererProvider.Context context,
            CallbackInfoReturnable<Map<EntityType<?>, EntityRenderer<?, ?>>> callback) {
        SkinnedActorRenderer.rebuild(context);
    }
}
