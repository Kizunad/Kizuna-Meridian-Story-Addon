package dev.kizuna.meridian.story.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 断手刷物品（12-14 用户实测：陈恪脚边一圈铁剑）：治伤附属每刻让断手里的东西脱手，剧情这边要是每刻再发一把就成了刷。
 * 陈恪的剑只在到场时发一次、戏服不掉；每刻补道具的行商担子、鬼市摊主靠「不掉」才不刷，这里一并钉住。
 */
public final class HandbreakDupeGameTest {
    /** 用户那一回打了这么久，脚边是一圈剑。 */
    private static final int WATCH = 600;
    /** 被打掉以后再看这么久，确认不补。 */
    private static final int AFTER_DISARM = 100;
    private static final BlockPos STAND = new BlockPos(1, 1, 1);

    @GameTest(maxTicks = 7000, environment = "meridian_story_test:rival_handbreak")
    public void rivalWithBrokenSwordHandDropsNothing(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, GraveVisits.ORIGIN));
        RivalVisitTest.returned(test, owner)
                .thenWaitUntil(() -> test.assertTrue(RivalVisitTest.rival(owner) instanceof RivalSwordsman,
                        "陈恪未到场 " + RivalVisitTest.diagnose(owner)))
                .thenExecute(() -> test.assertTrue(rival(owner).getMainHandItem().is(Items.IRON_SWORD), "到场时手里没剑"))
                .thenWaitUntil(() -> test.assertTrue(HandBreaks.strike(test, rival(owner)), "陈恪持剑的手还没断"))
                .thenIdle(WATCH)
                .thenExecute(() -> {
                    var rival = rival(owner);
                    test.assertTrue(rival != null && rival.isAlive(), "陈恪断手后不在场");
                    test.assertTrue(HandBreaks.broken(rival), "看的这段时间里手好了，测不到");
                    long ground = HandBreaks.dropped(rival);
                    test.assertTrue(ground == 0, "陈恪断手 " + WATCH + " 刻脚边掉了 " + ground + " 件");
                    test.assertTrue(rival.getMainHandItem().is(Items.IRON_SWORD), "陈恪的剑没了：" + rival.getMainHandItem());
                    // 被缴械、被打掉也一样不补。
                    rival.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
                })
                .thenIdle(AFTER_DISARM)
                .thenExecute(() -> {
                    var rival = rival(owner);
                    test.assertTrue(rival.getMainHandItem().isEmpty(), "打掉的剑又补回来了：" + rival.getMainHandItem());
                    test.assertTrue(HandBreaks.dropped(rival) == 0, "打掉以后脚边多了东西");
                    // 冢的席位全世界一处，冢主不下线就一直占着，后面各批的旧识、陈恪都来不了。
                    owner.close();
                })
                .thenSucceed();
    }

    @GameTest(maxTicks = WATCH + 400)
    public void carriedPackWithBrokenHandDropsNothing(GameTestHelper test) {
        Mob peddler = test.spawn(EntityTypes.VILLAGER, STAND);
        FamePack.carry(peddler);
        watch(test, peddler, FamePack.PACK.getDefaultInstance(), "行商");
    }

    @GameTest(maxTicks = WATCH + 400)
    public void stallKeeperWithBrokenHandDropsNothing(GameTestHelper test) {
        Mob keeper = test.spawn(EntityTypes.VILLAGER, STAND);
        StoryPoses.keeper(keeper, TempleMarkets.Stall.WARES);
        watch(test, keeper, new ItemStack(Items.LANTERN), "鬼市摊主");
    }

    private static void watch(GameTestHelper test, Mob mob, ItemStack held, String who) {
        test.assertTrue(ItemStack.isSameItem(mob.getMainHandItem(), held), who + "手里没拿道具");
        test.startSequence()
                .thenWaitUntil(() -> test.assertTrue(HandBreaks.strike(test, mob), who + "的手还没断"))
                .thenIdle(WATCH)
                .thenExecute(() -> {
                    test.assertTrue(mob.isAlive(), who + "断手后死了");
                    test.assertTrue(HandBreaks.broken(mob), "看的这段时间里手好了，测不到");
                    long ground = HandBreaks.dropped(mob);
                    test.assertTrue(ground == 0, who + "断手 " + WATCH + " 刻脚边掉了 " + ground + " 件");
                })
                .thenSucceed();
    }

    private static Mob rival(StoryPlayer owner) {
        return (Mob) RivalVisitTest.rival(owner);
    }
}
