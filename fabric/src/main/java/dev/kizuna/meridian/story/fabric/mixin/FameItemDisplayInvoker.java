package dev.kizuna.meridian.story.fabric.mixin;

import net.minecraft.world.entity.Display;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** 货担展示实体不套任何物品 display（模型按 0–16 像素居中摆），见 WIRING.md 第 3 节。 */
@Mixin(Display.ItemDisplay.class)
public interface FameItemDisplayInvoker {
    @Invoker("setItemTransform")
    void meridianStory$setItemTransform(ItemDisplayContext context);
}
