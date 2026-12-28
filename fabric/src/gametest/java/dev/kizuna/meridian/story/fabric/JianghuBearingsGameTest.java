package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.fabric.JianghuBearings.Bearings;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

/**
 * 「江湖」窗里从脚下算的几行：遗落之物指得回去、走到就消；去向没定时一直能重新问，先前没点的那一排照样能点，
 * 选完才不再问；村外落脚处先挑朝着原出生点的一面。
 */
public final class JianghuBearingsGameTest {
    private static final int LIMIT = 1300;
    private static final int ASKING = 600;
    private static final int APTITUDE_50 = 2;
    private static final int FAR = 60;
    /** 抬到别的场地上空：横着挪会落进邻近场地的墙里、怪堆里。 */
    private static final int ABOVE = 40;
    private static final float LOOK_UP = -90;

    @GameTest(maxTicks = LIMIT)
    public void droppedThingsPointBackUntilReached(GameTestHelper test) {
        var person = StoryPlayer.join(test, UUID.randomUUID());
        var player = person.player();
        var revived = new ServerPlayer[1];
        var fell = test.absolutePos(new BlockPos(3, 2, 3));
        // 测试连接没有网络轮询，不补这一下，复活后的红心一直停在零，人就一直算死着。
        test.onEachTick(() -> {
            if (revived[0] != null) {
                revived[0].doTick();
            }
        });
        test.startSequence().thenWaitUntil(() -> test.assertTrue(new StoryBodies().read(player).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    BooksOnDeathGameTest.pack(test, player);
                    revived[0] = BooksOnDeathGameTest.dieAndRespawn(test, player);
                    test.assertTrue(LeftBelongings.spots(revived[0]).size() == 1
                            && LeftBelongings.spots(revived[0]).getFirst().pos().equals(fell),
                            "没记下掉在哪：" + LeftBelongings.spots(revived[0]));
                    // 刚复活只剩一口气，等的这几秒别让旁的场地伤着；脸朝天，不当别的用例的旁观者。
                    revived[0].setInvulnerable(true);
                    revived[0].snapTo(fell.getX() + 0.5, fell.getY() + ABOVE, fell.getZ() + FAR + 0.5, 0, LOOK_UP);
                })
                .thenWaitUntil(() -> test.assertTrue(revived[0].isAlive(), "复活后红心没有回来"))
                .thenWaitUntil(() -> test.assertTrue(latest(person).left().equals(java.util.List.of(
                        JianghuBearings.way(revived[0].blockPosition(), fell))), "发来的方向 " + latest(person)))
                .thenExecute(() -> {
                    test.assertTrue(latest(person).left().getFirst().startsWith("北"), "该往北：" + latest(person));
                    revived[0].snapTo(fell.getX() + 2.5, fell.getY(), fell.getZ() + 0.5);
                })
                .thenWaitUntil(() -> test.assertTrue(latest(person).left().isEmpty()
                        && LeftBelongings.spots(revived[0]).isEmpty(), "走到了还留着：" + latest(person)
                        + "，活着 " + revived[0].isAlive() + "，人在 " + revived[0].blockPosition() + "，掉在 " + fell))
                .thenExecute(() -> {
                    revived[0] = null;
                    person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void nothingDroppedLeavesNoLine(GameTestHelper test) {
        var person = StoryPlayer.join(test, UUID.randomUUID());
        test.startSequence().thenWaitUntil(() -> test.assertTrue(new StoryBodies().read(person.player()).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    BooksOnDeathGameTest.pack(test, person.player());
                    person.player().getInventory().setItem(0, net.minecraft.world.item.ItemStack.EMPTY);
                    var revived = BooksOnDeathGameTest.dieAndRespawn(test, person.player());
                    test.assertTrue(LeftBelongings.spots(revived).isEmpty(), "只带着两本书，什么都没掉，却记了一处");
                    person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void learnedFormsNameTheWeaponYouLack(GameTestHelper test) {
        // 开局抽到枪法、手里没有枪（孤星走查 L3）：窗里写去哪弄，拿到枪就没有这一行。
        var person = StoryPlayer.join(test, UUID.randomUUID());
        var player = person.player();
        test.startSequence().thenWaitUntil(() -> test.assertTrue(new StoryBodies().read(player).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    test.assertTrue(LackedArms.of(player).isEmpty(), "什么都没学就说缺兵器：" + LackedArms.of(player));
                    TechniqueFabric.service().learn(player.getUUID(), "meridian_story:line_one");
                })
                .thenWaitUntil(() -> test.assertTrue(latest(person).arms().equals(java.util.List.of("minecraft:spears")),
                        "学了枪法没说要枪：" + latest(person)))
                .thenExecute(() -> player.getInventory().add(new ItemStack(Items.IRON_SPEAR)))
                .thenWaitUntil(() -> test.assertTrue(latest(person).arms().isEmpty(), "有枪了还说缺：" + latest(person)))
                .thenExecute(person::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void pathStaysOpenUntilChosen(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var player = person.player();
        PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(person.offers(WuxiaRoad.ACTION).size() == 1, "等待问去向"))
                .thenExecute(() -> {
                    // 测试玩家进来是创造模式，窗里的「去向未定」只对生存的人开。
                    player.setGameMode(GameType.SURVIVAL);
                    test.assertTrue(StoryEncounters.asking(player), "问着却说没在问");
                    test.assertTrue(opened(person) == 1, "没让客户端打开聊天框");
                    var first = person.offers(WuxiaRoad.ACTION).getFirst();
                    person.choose(first, first.buttons().size() - 1);
                    test.assertTrue(!StoryEncounters.asking(player), "改日再谈以后还说在问");
                    test.assertTrue(closed(person) == 1, "改日再谈以后没让客户端合上聊天框");
                    // 聊天里往上翻还能看见点过的那一排，再点要有回话。
                    person.choose(first);
                    test.assertTrue(person.heard("screen.meridian_story.choice_repeated"), "再点选过的一排没有回话");
                })
                .thenWaitUntil(() -> test.assertTrue(latest(person).askable(), "没定去向，窗里却点不开"))
                .thenExecute(() -> player.connection.handleCustomPayload(
                        new ServerboundCustomPayloadPacket(new JianghuBearings.AskPath())))
                .thenWaitUntil(() -> test.assertTrue(person.offers(WuxiaRoad.ACTION).size() == 2 && opened(person) == 2,
                        "在窗里点了没有重新列出来"))
                .thenIdle(WuxiaRoad.ASK_AGAIN)
                .thenExecute(() -> player.connection.handleCustomPayload(
                        new ServerboundCustomPayloadPacket(new JianghuBearings.AskPath())))
                .thenWaitUntil(() -> test.assertTrue(person.offers(WuxiaRoad.ACTION).size() == 3, "没有再列一遍"))
                .thenExecute(() -> {
                    test.assertTrue(StoryEncounters.asking(player), "重新列出来却说没在问");
                }).thenIdle(ASKING)
                .thenExecute(() -> {
                    // 抽签界面只等三十秒；去向的按钮过后照样能点，重列以前的那一排也算数。
                    test.assertTrue(!StoryEncounters.asking(player), "过了三十秒还拦着别的界面");
                    person.choose(person.offers(WuxiaRoad.ACTION).get(1));
                    test.assertTrue(StoryEncounters.asking(player), "正挑资质却说没在问");
                    test.assertTrue(closed(person) == 1, "资质还没挑就合上了聊天框");
                    person.choose(person.offers(WuxiaRoad.ACTION).getLast(), APTITUDE_50);
                    test.assertTrue(!StoryEncounters.asking(player) && !StoryChat.wuxia.askable(player), "选完还在问");
                    test.assertTrue(closed(person) == 2, "选完没让客户端合上聊天框");
                })
                .thenWaitUntil(() -> test.assertTrue(!latest(person).askable(), "选完窗里还点得开"))
                .thenExecute(person::close).thenSucceed();
    }

    @GameTest
    public void outskirtsFaceTheOldSpawnFirst(GameTestHelper test) {
        var village = new BlockPos(1000, 70, 0);
        var near = HomeVillage.outskirts(village, BlockPos.ZERO, 0);
        test.assertTrue(near.getX() == 880 && near.getZ() == 0, "先挑的不是朝着原出生点的一面：" + near);
        for (int side = 1; side < 8; side++) {
            var spot = HomeVillage.outskirts(village, BlockPos.ZERO, side);
            double away = Math.hypot(spot.getX() - village.getX(), spot.getZ());
            test.assertTrue(Math.abs(away - 120) < 1.5 && !spot.equals(near), "第 " + side + " 面 " + spot);
        }
        test.succeed();
    }

    @GameTest
    public void landingRefusesPitsAndPillars(GameTestHelper test) {
        var feet = new BlockPos(100, 70, 100);
        test.assertTrue(HomeVillage.even(feet, (x, z) -> 70 + (x > 100 ? 1 : 0)), "平地上不让落脚");
        // 露天的深坑：头顶见天，四壁高出一截（实拍 12-27 就落进这样一处）。
        test.assertTrue(!HomeVillage.even(feet, (x, z) -> x == 100 && z == 100 ? 70 : 78), "落进了坑底");
        test.assertTrue(!HomeVillage.even(feet, (x, z) -> Math.abs(x - 100) < 4 && Math.abs(z - 100) < 4 ? 70 : 78),
                "落进了宽些的坑底");
        test.assertTrue(!HomeVillage.even(feet, (x, z) -> Math.abs(x - 100) < 4 ? 70 : 78), "落进了沟底");
        test.assertTrue(!HomeVillage.even(feet, (x, z) -> x == 100 && z == 100 ? 70 : 60), "站到了孤柱上");
        test.succeed();
    }

    private static Bearings latest(StoryPlayer person) {
        return person.packets().filter(Bearings.class::isInstance).map(Bearings.class::cast)
                .reduce((before, after) -> after).orElse(Bearings.NONE);
    }

    private static long closed(StoryPlayer person) {
        return person.packets().filter(JianghuBearings.CloseChoices.class::isInstance).count();
    }

    private static long opened(StoryPlayer person) {
        return person.packets().filter(JianghuBearings.OpenChoices.class::isInstance).count();
    }
}
