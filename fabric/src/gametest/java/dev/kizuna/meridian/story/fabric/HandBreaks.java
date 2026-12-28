package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.healing.fabric.InjuryFabric;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import java.util.ArrayList;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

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

    /** 照存盘再读盘的样子做出同一个人，还没放进世界。 */
    static Mob saved(ServerLevel level, Mob mob) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        mob.saveWithoutId(output);
        var input = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult());
        return (Mob) EntityType.create(mob.getType(), input, level, EntitySpawnReason.LOAD).orElseThrow();
    }

    /** 他那一处卸载又载入：眼下的撤掉，照存下的样子放回来。 */
    static Mob reload(ServerLevel level, Mob mob) {
        var back = saved(level, mob);
        mob.discard();
        if (!level.addFreshEntity(back)) {
            throw new IllegalStateException("存下的人放不回来 " + back);
        }
        return back;
    }

    /** 世上这一样东西有几件：地上的、人和生物手里身上的、玩家背包里的。 */
    static int census(ServerLevel level, Item item) {
        int count = 0;
        for (var entity : level.getAllEntities()) {
            if (entity instanceof ItemEntity lying && lying.getItem().is(item)) {
                count += lying.getItem().getCount();
            } else if (entity instanceof Mob mob) {
                for (var slot : EquipmentSlot.values()) {
                    count += mob.getItemBySlot(slot).is(item) ? mob.getItemBySlot(slot).getCount() : 0;
                }
            }
        }
        return count + level.players().stream().mapToInt(player -> player.getInventory().countItem(item)).sum();
    }

    /** 从此刻起每刻数一遍：世上不许多出第二件。先清掉前面的用例留下的：没过的用例来不及收尾，人和东西都还在。 */
    static void onlyOne(GameTestHelper test, ServerLevel level, Item item) {
        var left = new ArrayList<Entity>();
        for (var entity : level.getAllEntities()) {
            if (entity instanceof ItemEntity lying && lying.getItem().is(item) || entity instanceof Mob mob
                    && EquipmentSlot.VALUES.stream().anyMatch(slot -> mob.getItemBySlot(slot).is(item))) {
                left.add(entity);
            }
        }
        left.forEach(Entity::discard);
        level.players().forEach(player -> player.getInventory()
                .clearOrCountMatchingItems(stack -> stack.is(item), -1 /* 全拿走 */, player.inventoryMenu.getCraftSlots()));
        int before = census(level, item);
        test.assertTrue(before == 0, "开头没清干净，还有 " + before + " 把 " + item);
        test.onEachTick(() -> {
            int count = census(level, item);
            test.assertTrue(count <= 1, "世上有 " + count + " 把 " + item);
        });
    }

    static long dropped(Mob mob) {
        return mob.level().getEntitiesOfClass(ItemEntity.class, mob.getBoundingBox().inflate(AROUND)).size();
    }
}
