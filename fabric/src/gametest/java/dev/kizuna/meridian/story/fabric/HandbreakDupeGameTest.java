package dev.kizuna.meridian.story.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

/**
 * 断手刷物品（12-14 用户实测：陈恪脚边一圈铁剑）：治伤附属每刻让断手里的东西脱手，剧情这边要是每刻再发一把就成了刷。
 * 陈恪的剑只在到场时发一次；手断了掉下来正好一把，玩家能缴他的械（用户 12-16 定「掉一次」），之后不补，存档重进也不补。
 * 行商担子、鬼市摊主手里的是道具（不是兵器），断手不掉，这里一并钉住。
 */
public final class HandbreakDupeGameTest {
    /** 用户那一回打了这么久，脚边是一圈剑。 */
    private static final int WATCH = 600;
    /** 被打掉以后再看这么久，确认不补。 */
    private static final int AFTER_DISARM = 100;
    private static final BlockPos STAND = new BlockPos(1, 1, 1);

    @GameTest(maxTicks = 7000, environment = "meridian_story_test:rival_handbreak")
    public void rivalWithBrokenSwordHandDropsItOnce(GameTestHelper test) {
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
                    // 冢主站在近处可能顺手捡走：地上的加上冢主背包里的，合起来正好一把。
                    long swords = HandBreaks.dropped(rival, Items.IRON_SWORD) + carried(owner);
                    long others = HandBreaks.dropped(rival) - HandBreaks.dropped(rival, Items.IRON_SWORD);
                    test.assertTrue(swords == 1 && others == 0,
                            "陈恪断手 " + WATCH + " 刻应当正好掉一把剑，实际剑 " + swords + "、别的 " + others + " 件");
                    test.assertTrue(rival.getMainHandItem().isEmpty(), "剑掉了又补回来：" + rival.getMainHandItem());
                })
                .thenIdle(AFTER_DISARM)
                .thenExecute(() -> {
                    var rival = rival(owner);
                    test.assertTrue(rival.getMainHandItem().isEmpty(), "掉过的剑又补回来了：" + rival.getMainHandItem());
                    test.assertTrue(HandBreaks.dropped(rival, Items.IRON_SWORD) + carried(owner) == 1,
                            "掉过一次以后又多出了剑");
                    // 存档重进：发剑的记号跟着实体存档走，读回来的他手里空着、记号还在，不会再发。
                    var copy = reload(test.getLevel(), rival);
                    test.assertTrue(copy.entityTags().contains(RivalVisit.ARMED), "存档读回来发剑记号丢了，重进会再发一把");
                    test.assertTrue(copy.getMainHandItem().isEmpty(), "存档读回来手里又有了：" + copy.getMainHandItem());
                    HandBreaks.clearDrops(rival);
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

    private static Mob reload(ServerLevel level, Mob mob) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        mob.saveWithoutId(output);
        var input = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult());
        return (Mob) EntityType.create(mob.getType(), input, level, EntitySpawnReason.LOAD).orElseThrow();
    }

    private static long carried(StoryPlayer owner) {
        return owner.player().getInventory().countItem(Items.IRON_SWORD);
    }

    private static Mob rival(StoryPlayer owner) {
        return (Mob) RivalVisitTest.rival(owner);
    }
}
