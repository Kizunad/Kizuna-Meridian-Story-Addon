package dev.kizuna.meridian.story.fabric.mixin;

import com.mojang.math.Transformation;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** 慕名行商的货担落地时，按动作表摆展示实体的变换（原版没有公开的设置口）。 */
@Mixin(Display.class)
public interface FameDisplayInvoker {
    @Invoker("setTransformation")
    void meridianStory$setTransformation(Transformation transformation);
}
