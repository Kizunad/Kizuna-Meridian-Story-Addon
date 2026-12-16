package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.healing.fabric.InjuryFabric;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;

/** 断手刷物品（12-14）的测试工具：一点一点打持械那只手，直到治伤附属认定它拿不住东西为止。 */
final class HandBreaks {
    /** 每刻打一点，不一下打穿、不连带伤到别处。 */
    private static final double STEP_HP = 1;
    /** 数掉落物的范围：人走动、东西弹开都在这里头。 */
    static final double AROUND = 16;

    private HandBreaks() { }

    static String mainHandPart(Mob mob) {
        return mob.getMainArm() == HumanoidArm.LEFT ? "left_hand" : "right_hand";
    }

    static boolean broken(Mob mob) {
        return InjuryFabric.cannotHold(mob, EquipmentSlot.MAINHAND);
    }

    /** 还没断就再打一点；返回打完后断没断。打不上（身体没有这一处）直接判失败。 */
    static boolean strike(GameTestHelper test, Mob mob) {
        if (broken(mob)) {
            return true;
        }
        var hit = new VanillaDamageFabric.DirectDamage(mob, mob.damageSources().generic(), mainHandPart(mob), STEP_HP);
        test.assertTrue(VanillaDamageFabric.damageDirect(hit).isPresent(),
                "打不上 " + mob.getType() + " 的 " + mainHandPart(mob));
        return broken(mob);
    }

    /** 脚边这一种物品的件数（按堆里的个数算）。 */
    static long dropped(Mob mob, Item item) {
        return mob.level().getEntitiesOfClass(ItemEntity.class, mob.getBoundingBox().inflate(AROUND)).stream()
                .filter(entity -> entity.getItem().is(item))
                .mapToLong(entity -> entity.getItem().getCount())
                .sum();
    }

    /** 测完把脚边的掉落物清掉，免得留给同一片场地的下一条测试。 */
    static void clearDrops(Mob mob) {
        mob.level().getEntitiesOfClass(ItemEntity.class, mob.getBoundingBox().inflate(AROUND)).forEach(ItemEntity::discard);
    }

    static long dropped(Mob mob) {
        return mob.level().getEntitiesOfClass(ItemEntity.class, mob.getBoundingBox().inflate(AROUND)).size();
    }
}
