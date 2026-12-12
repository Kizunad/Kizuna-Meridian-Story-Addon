package dev.kizuna.meridian.story.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** 行商货担的道具规矩：只进管理员物品栏，死了不掉、掉出来的当场清，脚边的随人清。 */
public final class FamePackGameTest {
    private static final BlockPos STAND = new BlockPos(1, 1, 1);
    private static final double AROUND = 8;

    @GameTest
    public void packIsOnlyInTheOperatorTab(GameTestHelper test) {
        var level = test.getLevel();
        var tab = BuiltInRegistries.CREATIVE_MODE_TAB.getValue(Identifier.parse("minecraft:op_blocks"));
        tab.buildContents(new CreativeModeTab.ItemDisplayParameters(level.enabledFeatures(),
                true /* hasPermissions */, level.registryAccess()));
        test.assertTrue(tab.getDisplayItems().stream().anyMatch(stack -> stack.is(FamePack.PACK)),
                "管理员物品栏里没有货担");
        for (var other : BuiltInRegistries.CREATIVE_MODE_TAB) {
            // 搜索栏是全部物品栏的汇总，有权限时本来就列出管理员物品，不算。
            if (other == tab || other.getType() == CreativeModeTab.Type.SEARCH) {
                continue;
            }
            other.buildContents(new CreativeModeTab.ItemDisplayParameters(level.enabledFeatures(),
                    true /* hasPermissions */, level.registryAccess()));
            test.assertTrue(other.getDisplayItems().stream().noneMatch(stack -> stack.is(FamePack.PACK)),
                    "货担进了别的物品栏：" + BuiltInRegistries.CREATIVE_MODE_TAB.getKey(other));
        }
        test.succeed();
    }

    @GameTest
    public void packReturnsToTheHandWhenVanillaClearsIt(GameTestHelper test) {
        Mob peddler = test.spawn(EntityTypes.VILLAGER, STAND);
        FamePack.carry(peddler);
        // 原版村民离玩家近了会「亮货」，没货就清空主手（ShowTradesToPlayer.clearHeldItem）。
        peddler.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        test.runAfterDelay(2, () -> {
            test.assertTrue(peddler.getMainHandItem().is(FamePack.PACK), "挑着的担子被原版清掉后没补回");
            FamePack.putDown(peddler, peddler.getYRot());
            test.runAfterDelay(2, () -> {
                test.assertTrue(peddler.getMainHandItem().isEmpty(), "放下以后又补回手里了");
                test.succeed();
            });
        });
    }

    @GameTest
    public void packGoesDownAndUpAndNeverDrops(GameTestHelper test) {
        Mob peddler = test.spawn(EntityTypes.VILLAGER, STAND);
        FamePack.carry(peddler);
        test.assertTrue(peddler.getMainHandItem().is(FamePack.PACK), "挑着时手里没货担");
        test.assertTrue(peddler.getDropChances().byEquipment(EquipmentSlot.MAINHAND) == 0F, "货担会掉");

        FamePack.putDown(peddler, peddler.getYRot());
        test.assertTrue(peddler.getMainHandItem().isEmpty(), "放下后手里还拿着");
        var shown = FamePack.displayOf(peddler.getUUID())
                .map(id -> test.getLevel().getEntity(id)).orElse(null);
        test.assertTrue(shown instanceof Display.ItemDisplay display
                && display.entityTags().contains(FamePack.DISPLAY_TAG), "脚边没摆货担");

        FamePack.pickUp(peddler);
        test.assertTrue(peddler.getMainHandItem().is(FamePack.PACK), "拿起后手里没货担");
        test.assertTrue(shown.isRemoved(), "拿起后脚边的还在");

        // 放下时他死了：脚边的跟着清，身上也不掉。
        FamePack.putDown(peddler, peddler.getYRot());
        var again = FamePack.displayOf(peddler.getUUID()).map(id -> test.getLevel().getEntity(id)).orElseThrow();
        FamePack.carry(peddler);
        peddler.kill(test.getLevel());
        test.runAfterDelay(2, () -> {
            test.assertTrue(again.isRemoved(), "行商死了脚边的货担还在");
            test.assertTrue(packsAround(test) == 0, "行商死了掉出了货担");
            test.succeed();
        });
    }

    @GameTest
    public void droppedPackIsClearedAtOnce(GameTestHelper test) {
        // 不管从哪儿掉出来（缴械、别的模组打落），落地的货担都不留给玩家。
        var where = test.absoluteVec(Vec3.atCenterOf(STAND));
        test.getLevel().addFreshEntity(new ItemEntity(test.getLevel(), where.x, where.y, where.z,
                new ItemStack(FamePack.PACK)));
        test.runAfterDelay(1, () -> {
            test.assertTrue(packsAround(test) == 0, "落地的货担没清");
            test.succeed();
        });
    }

    @GameTest
    public void orphanDisplayIsClearedOnLoad(GameTestHelper test) {
        // 读档回来没人认领的货担展示实体：当场清。
        var display = EntityTypes.ITEM_DISPLAY.create(test.getLevel(), EntitySpawnReason.TRIGGERED);
        var where = test.absoluteVec(Vec3.atCenterOf(STAND));
        display.snapTo(where.x, where.y, where.z, 0F, 0F);
        display.getSlot(0).set(new ItemStack(FamePack.PACK));
        display.addTag(FamePack.DISPLAY_TAG);
        test.getLevel().addFreshEntity(display);
        test.runAfterDelay(1, () -> {
            test.assertTrue(display.isRemoved(), "没主人的货担展示没清");
            test.succeed();
        });
    }

    private static int packsAround(GameTestHelper test) {
        var box = new AABB(test.absolutePos(STAND)).inflate(AROUND);
        return test.getLevel().getEntitiesOfClass(ItemEntity.class, box, item -> item.getItem().is(FamePack.PACK))
                .size();
    }
}
