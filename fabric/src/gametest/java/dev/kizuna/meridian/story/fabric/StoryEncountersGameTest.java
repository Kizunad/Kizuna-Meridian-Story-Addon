package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.api.StoryEncounters.Deed;
import dev.kizuna.meridian.story.api.StoryEncounters.Option;
import dev.kizuna.meridian.story.server.FameRules.Visitor;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;

/** 给别的仓用的遭遇入口：入账照品德账的规矩、人情一份一份记、选项点一次就作废、占着人时剧情的访客让路。 */
public final class StoryEncountersGameTest {
    private static final int LIMIT = 1200;
    private static final String WHO = "test/escort";
    private static final List<Option> ROW = List.of(new Option("test.encounter.help", "test.encounter.help_hint"),
            new Option("test.encounter.leave", "test.encounter.leave_hint"));
    private static final Set<UUID> TAKEN = new HashSet<>();

    static {
        // 登记只增不减，别的用例的玩家不在这张表里，不受影响。
        StoryEncounters.occupying(player -> TAKEN.contains(player.getUUID()));
    }

    private static GameTestSequence ready(GameTestHelper test, StoryPlayer person) {
        return PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(StoryEncounters.online(person.player()).isPresent(), "等待剧情进度"));
    }

    @GameTest(maxTicks = LIMIT)
    public void deedsFollowTheLedgerRules(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person).thenExecute(() -> {
            var player = person.player();
            int before = StoryEncounters.morality(player);
            var first = new Deed("test/1", "rescued", 4, "test.rescued", "test");
            test.assertTrue(StoryEncounters.book(player, first), "头一笔没入账");
            test.assertFalse(StoryEncounters.book(player, first), "同一案入了两次");
            test.assertTrue(StoryEncounters.morality(player) == before + 4, "品德成了 " + StoryEncounters.morality(player));
            test.assertTrue(StoryEncounters.book(player, new Deed("test/2", "rescued", 4, "test.rescued", "test")),
                    "同类第二案该留底");
            test.assertTrue(StoryEncounters.morality(player) == before + 4, "同类三日内又计了分");
            test.assertTrue(StoryEncounters.book(player, new Deed("test/3", "robbed", -6, "test.robbed", "")), "坏事没入账");
            test.assertTrue(StoryEncounters.morality(player) == before - 2, "品德成了 " + StoryEncounters.morality(player));
            test.assertFalse(StoryEncounters.book(player, new Deed("test/4", "passed", 0, "test.passed", "")),
                    "零分的也入了账");
            person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void favorsAreKeptOneByOne(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person).thenExecute(() -> {
            var player = person.player();
            test.assertFalse(StoryEncounters.repay(player, WHO), "没欠过也还掉了一份");
            test.assertTrue(StoryEncounters.owe(player, WHO) && StoryEncounters.owe(player, WHO), "人情没记上");
            test.assertTrue(StoryEncounters.favors(player, WHO) == 2, "欠 " + StoryEncounters.favors(player, WHO));
            test.assertTrue(StoryEncounters.repay(player, WHO) && StoryEncounters.repay(player, WHO), "没还掉");
            test.assertTrue(StoryEncounters.favors(player, WHO) == 0, "还清了还欠着");
            person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void optionCountsOnceAndNewRowReplacesOld(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person).thenExecute(() -> {
            var player = person.player();
            List<Integer> taken = new ArrayList<>();
            StoryEncounters.offer(player, ROW, taken::add);
            var old = person.offers(StoryChat.ACTION).getLast();
            StoryEncounters.offer(player, ROW, option -> taken.add(10 + option));
            person.choose(old, 0);
            test.assertTrue(taken.isEmpty(), "作废的一行还能点 " + taken);
            var row = person.offers(StoryChat.ACTION).getLast();
            person.choose(row, 1);
            person.choose(row, 0);
            test.assertTrue(taken.equals(List.of(11)), "点了一次，收到 " + taken);
            StoryEncounters.offer(player, ROW, taken::add);
            StoryEncounters.withdraw(player);
            person.choose(person.offers(StoryChat.ACTION).getLast(), 0);
            test.assertTrue(taken.equals(List.of(11)), "收回的还能点 " + taken);
            person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void occupiedPlayerGetsNoVisitorAndOutsidersCanInvite(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person).thenExecute(() -> {
            var player = person.player();
            test.assertFalse(StoryEncounterDesk.occupied(player), "没登记也算占着");
            TAKEN.add(player.getUUID());
            test.assertTrue(StoryEncounterDesk.occupied(player), "登记了却不算占着");
            TAKEN.remove(player.getUUID());
            long soon = StoryEncounters.online(player).orElseThrow();
            test.assertTrue(StoryEncounters.invite(player, Visitor.ADMIRER.key, soon, "test"), "送不进待来名单");
            test.assertFalse(StoryEncounters.invite(player, Visitor.ADMIRER.key, soon, "test"), "同一位送进去两次");
            test.assertFalse(StoryEncounters.invite(player, "nobody", soon, "test"), "不认识的访客也收了");
            person.close();
        }).thenSucceed();
    }
}
