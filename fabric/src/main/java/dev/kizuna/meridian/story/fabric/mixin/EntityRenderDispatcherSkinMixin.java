package dev.kizuna.meridian.story.fabric.mixin;

import dev.kizuna.meridian.story.fabric.client.SkinnedActorRenderer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 记了专属皮肤的剧情人物改用人形模型渲染器。原版按实体类型查一次（取渲染状态时）、按渲染状态再查一次（提交时），
 * 两处都要改，否则取状态和提交用的不是同一个渲染器。
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherSkinMixin {
    @Inject(method = "getRenderer(Lnet/minecraft/world/entity/Entity;)"
            + "Lnet/minecraft/client/renderer/entity/EntityRenderer;", at = @At("HEAD"), cancellable = true)
    private void meridian$skinnedActor(Entity entity, CallbackInfoReturnable<EntityRenderer<?, ?>> callback) {
        SkinnedActorRenderer.forEntity(entity).ifPresent(callback::setReturnValue);
    }

    @Inject(method = "getRenderer(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;)"
            + "Lnet/minecraft/client/renderer/entity/EntityRenderer;", at = @At("HEAD"), cancellable = true)
    private void meridian$skinnedState(EntityRenderState state, CallbackInfoReturnable<EntityRenderer<?, ?>> callback) {
        if (state instanceof SkinnedActorRenderer.State) {
            callback.setReturnValue(SkinnedActorRenderer.instance());
        }
    }
}
