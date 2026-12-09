package dev.kizuna.meridian.story.fabric;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;

/**
 * 鞘中旧剑残血触发的那一阵：只作状态栏里看得见的标记（自己的图标、名字），真正的爆发与恢复倍率挂在身体上，
 * 由 {@link GraveScabbard} 按同一时长提交，到期由身体自己撤。
 */
final class GraveResolve extends MobEffect {
    private static final int COLOR = 0x8C6A3F;
    static final Holder<MobEffect> EFFECT = Registry.registerForHolder(BuiltInRegistries.MOB_EFFECT,
            Identifier.parse("meridian_story:scabbard_resolve"), new GraveResolve());

    static void initialize() {
        // 触发静态注册；原版在模组初始化结束后冻结注册表。
    }

    private GraveResolve() {
        super(MobEffectCategory.BENEFICIAL, COLOR);
    }
}
