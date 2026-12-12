package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaDeed;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaMatch;
import dev.kizuna.meridian.story.server.WuxiaRules.Deed;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Fact;
import dev.kizuna.meridian.story.server.WuxiaRules.Fare;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import org.junit.Test;
import static org.junit.Assert.*;

public final class WuxiaRulesTest {
    private static final int TODAY = 7;
    private static final int OUT_OF_RANGE = 52;
    private static final int LARGE = 90;
    private static final int RESCUE = 8;
    private static final int ROB = -10;
    private static final long NOW = 50 * WuxiaRules.DAY;

    private static WuxiaJourney met(Path path, int aptitude) {
        var started = WuxiaRules.start(WuxiaJourney.getDefaultInstance(), path, aptitude).orElseThrow();
        return WuxiaRules.introduce(started).orElseThrow();
    }

    @Test
    public void openingTakesOnePathAndOneOfFiveAptitudes() {
        var blank = WuxiaJourney.getDefaultInstance();
        assertTrue("五档以外的资质被受理", WuxiaRules.start(blank, Path.SWORD, OUT_OF_RANGE).isEmpty());
        var kin = WuxiaRules.start(blank, Path.KIN, Path.SWORD.aptitude).orElseThrow();
        assertEquals("kin", kin.getPath());
        assertEquals(Path.SWORD.aptitude, kin.getAptitude());
        assertEquals("寻亲起始品德", Path.KIN.morality, kin.getMorality());
        assertEquals("opening/kin", kin.getRecent(0).getDeed());
        assertTrue("选过取向还能再选", WuxiaRules.start(kin, Path.DEBT, Path.DEBT.aptitude).isEmpty());
        for (Path path : Path.values()) {
            assertTrue("默认资质不在五档里 " + path, WuxiaRules.APTITUDES.contains(path.aptitude));
        }
    }

    @Test
    public void rebornPastLandsEveryPathInTheCrookedBand() {
        // 用户 12-05 勾定重生开局品德 −20：问剑、寻亲落在 −20；讨债本来就是 −20，再扣到 −40。都在偏邪段。
        var blank = WuxiaJourney.getDefaultInstance();
        assertTrue("没选取向就记了前世旧账", WuxiaRules.rebornPast(blank).isEmpty());
        for (Path path : Path.values()) {
            var opened = WuxiaRules.start(blank, path, path.aptitude).orElseThrow();
            var reborn = WuxiaRules.rebornPast(opened).orElseThrow();
            int expected = path.morality < 0 ? path.morality + WuxiaRules.REBORN_MORALITY : WuxiaRules.REBORN_MORALITY;
            assertEquals(path + " 的重生开局品德", expected, reborn.getMorality());
            assertEquals(path + " 没落在偏邪段", Band.CROOKED, Band.of(reborn.getMorality()));
            assertEquals("opening/" + path.key, reborn.getRecent(0).getDeed());
            assertEquals("reborn_past/early_years", reborn.getRecent(1).getDeed());
            assertEquals("reborn_past.early_years", reborn.getRecent(1).getReason());
            assertTrue("前世旧账记了两次", WuxiaRules.rebornPast(reborn).isEmpty());
        }
        assertEquals(-40, WuxiaRules.rebornPast(WuxiaRules.start(blank, Path.DEBT, Path.DEBT.aptitude).orElseThrow())
                .orElseThrow().getMorality());
    }

    @Test
    public void fareBooksOnceAndBlocksTheOtherChoice() {
        var blank = WuxiaRules.start(WuxiaJourney.getDefaultInstance(), Path.SWORD, Path.SWORD.aptitude)
                .orElseThrow();
        assertTrue("没见首站就能处置证钱", WuxiaRules.settle(blank, Fare.REFUND).isEmpty());
        var refunded = WuxiaRules.settle(met(Path.SWORD, Path.SWORD.aptitude), Fare.REFUND).orElseThrow();
        assertEquals(WuxiaRules.FARE, refunded.getMorality());
        assertTrue("同一笔入了两次", WuxiaRules.settle(refunded, Fare.REFUND).isEmpty());
        assertTrue("退过以后还能再扣", WuxiaRules.settle(refunded, Fare.KEEP).isEmpty());
        assertTrue(WuxiaRules.book(refunded, WuxiaRules.FERRY_FARE, Fare.REFUND.act, Fare.REFUND.delta).isEmpty());
        var kept = WuxiaRules.settle(met(Path.DEBT, Path.DEBT.aptitude), Fare.KEEP).orElseThrow();
        assertEquals(Path.DEBT.morality - WuxiaRules.FARE, kept.getMorality());
        assertEquals("扣证钱进了偏邪", Band.CROOKED, Band.of(kept.getMorality()));
    }

    @Test
    public void recentKeepsLastThreeAndMoralityStaysInRange() {
        var journey = met(Path.KIN, Path.KIN.aptitude);
        for (int index = 0; index < WuxiaRules.RECENT + 1; index++) {
            journey = WuxiaRules.book(journey, "case" + index, "act", LARGE).orElseThrow();
        }
        assertEquals(WuxiaRules.MORALITY_MAX, journey.getMorality());
        assertEquals(WuxiaRules.RECENT, journey.getRecentCount());
        assertEquals("最旧的一笔没被挤掉", "case1/act", journey.getRecent(0).getDeed());
        assertEquals("case3/act", journey.getRecent(WuxiaRules.RECENT - 1).getDeed());
        assertEquals("账键少了", WuxiaRules.RECENT + 2, journey.getLedgerCount());
    }

    @Test
    public void bandsFollowTheFiveRanges() {
        assertEquals(Band.CHIVALROUS, Band.of(60));
        assertEquals(Band.UPRIGHT, Band.of(59));
        assertEquals(Band.UPRIGHT, Band.of(20));
        assertEquals(Band.NEUTRAL, Band.of(19));
        assertEquals(Band.NEUTRAL, Band.of(-19));
        assertEquals(Band.CROOKED, Band.of(-20));
        assertEquals(Band.CROOKED, Band.of(-59));
        assertEquals(Band.RUTHLESS, Band.of(-60));
        assertEquals(Band.RUTHLESS, Band.of(WuxiaRules.MORALITY_MIN));
    }

    @Test
    public void lossWaitsForNextOnlineDayAndWinTakesFifthSeat() {
        var journey = met(Path.SWORD, Path.SWORD.aptitude);
        assertTrue(WuxiaRules.challengeable(journey, Contact.FIGHTER, TODAY));
        var lost = WuxiaRules.finish(journey, Contact.FIGHTER, Outcome.STRUCK, TODAY);
        assertEquals(0, lost.getSeat());
        assertFalse("同日又能再约", WuxiaRules.challengeable(lost, Contact.FIGHTER, TODAY));
        assertTrue("次日不能再约", WuxiaRules.challengeable(lost, Contact.FIGHTER, TODAY + 1));
        assertEquals(Outcome.STRUCK, Outcome.of(WuxiaRules.lastMatch(lost, Contact.FIGHTER).orElseThrow()
                .getOutcome()).orElseThrow());
        var won = WuxiaRules.finish(lost, Contact.FIGHTER, Outcome.WON, TODAY + 1);
        assertEquals(WuxiaRules.FIFTH_SEAT, won.getSeat());
        assertFalse("占了席还能约同一人", WuxiaRules.challengeable(won, Contact.FIGHTER, TODAY + 2));
        var blank = WuxiaRules.start(WuxiaJourney.getDefaultInstance(), Path.KIN, Path.KIN.aptitude).orElseThrow();
        assertFalse("没见首站就能约擂", WuxiaRules.challengeable(blank, Contact.FIGHTER, TODAY));
    }

    @Test
    public void legacyBookedMovesIntoTheLedgerWithoutCountingTwice() {
        // 首段旧档：开局取向和证钱只在 booked 里，最近三笔还没有缘由键。
        var legacy = WuxiaJourney.newBuilder()
                .setPath(Path.DEBT.key)
                .setAptitude(Path.DEBT.aptitude)
                .setMorality(Path.DEBT.morality - WuxiaRules.FARE)
                .addBooked("opening/debt")
                .addBooked("ferry_fare/keep")
                .addRecent(WuxiaDeed.newBuilder().setDeed("ferry_fare/keep").setDelta(-WuxiaRules.FARE))
                .build();
        var moved = WuxiaRules.migrate(legacy);
        assertEquals("迁移改了品德", legacy.getMorality(), moved.getMorality());
        assertEquals(0, moved.getBookedCount());
        assertEquals("开局分值没按取向补上", Path.DEBT.morality, moved.getLedgerOrThrow("opening/debt").getDelta());
        assertEquals(-WuxiaRules.FARE, moved.getLedgerOrThrow("ferry_fare/keep").getDelta());
        assertEquals("ferry_fare.keep", moved.getRecent(0).getReason());
        assertEquals("迁移不是一次性的", moved, WuxiaRules.migrate(moved));
        assertTrue("迁移后又能扣一次证钱", WuxiaRules.decided(moved, WuxiaRules.FERRY_FARE));
        assertTrue("旧档未迁也该认出已处置", WuxiaRules.decided(legacy, WuxiaRules.FERRY_FARE));
        assertTrue(WuxiaRules.book(legacy, WuxiaRules.FERRY_FARE, Fare.KEEP.act, Fare.KEEP.delta).isEmpty());
    }

    @Test
    public void roadDeedBooksOnceAndSameKindCountsOncePerThreeDays() {
        var journey = met(Path.SWORD, Path.SWORD.aptitude);
        var first = new Deed("roadside/1", "rescued", RESCUE, "fallen.rescued", "fallen", true /* quiet */);
        journey = WuxiaRules.record(journey, first, NOW).orElseThrow();
        assertEquals(RESCUE, journey.getMorality());
        assertTrue("同案重登又入一次", WuxiaRules.record(journey, first, NOW + 1).isEmpty());
        var again = new Deed("roadside/2", "rescued", RESCUE, "fallen.rescued", "fallen", true /* quiet */);
        var capped = WuxiaRules.record(journey, again, NOW + WuxiaRules.DAY).orElseThrow();
        assertEquals("三日内同类善行计了两案", RESCUE, capped.getMorality());
        assertEquals(0, capped.getLedgerOrThrow(again.key()).getDelta());
        assertEquals("备查的原分值丢了", RESCUE, capped.getLedgerOrThrow(again.key()).getNominal());
        var robbed = new Deed("roadside/3", "robbed", ROB, "fallen.robbed", "fallen", true /* quiet */);
        var evil = WuxiaRules.record(capped, robbed, NOW + WuxiaRules.DAY).orElseThrow();
        assertEquals("善行的限额挡住了恶行", RESCUE + ROB, evil.getMorality());
        var later = new Deed("roadside/4", "rescued", RESCUE, "fallen.rescued", "fallen", true /* quiet */);
        var counted = WuxiaRules.record(evil, later, NOW + WuxiaRules.STREAK_WINDOW + 1).orElseThrow();
        assertEquals("过了三日仍不计", RESCUE + ROB + RESCUE, counted.getMorality());
        assertEquals("fallen.rescued", counted.getRecent(WuxiaRules.RECENT - 1).getReason());
    }

    @Test
    public void onlyScoredDeedsEnterTheLedger() {
        var journey = met(Path.SWORD, Path.SWORD.aptitude);
        assertTrue("问剑开局记 0 也是主线选择，该入账", journey.containsLedger("opening/sword"));
        var plain = new Deed("roadside/9", "won", 0, "village_ring.won", "village_ring", true /* quiet */);
        assertTrue("按表无分的路遇收场入了账", WuxiaRules.record(journey, plain, NOW).isEmpty());
    }

    private static WuxiaJourney seated(int seat) {
        return met(Path.SWORD, Path.SWORD.aptitude).toBuilder().setSeat(seat).build();
    }

    @Test
    public void fourthSeatOnlyOpensToTheFifthSeat() {
        assertFalse("没占第五席就能约第四席", WuxiaRules.challengeable(seated(0), Contact.WITNESS, TODAY));
        var fifth = seated(WuxiaRules.FIFTH_SEAT);
        assertTrue("第五席约不到第四席", WuxiaRules.challengeable(fifth, Contact.WITNESS, TODAY));
        assertFalse("占了第五席还能再约贺灯草", WuxiaRules.challengeable(fifth, Contact.FIGHTER, TODAY));
        assertFalse("账房也能约战", WuxiaRules.challengeable(fifth, Contact.CLERK, TODAY));
        var won = WuxiaRules.finish(fifth, Contact.WITNESS, Outcome.WON, TODAY);
        assertEquals(WuxiaRules.FOURTH_SEAT, won.getSeat());
        assertFalse("占了第四席还能再约她", WuxiaRules.challengeable(won, Contact.WITNESS, TODAY + 1));
        var lost = WuxiaRules.finish(fifth, Contact.WITNESS, Outcome.STRUCK, TODAY);
        assertEquals("输了也挪了席", WuxiaRules.FIFTH_SEAT, lost.getSeat());
        assertFalse("同日又能约", WuxiaRules.challengeable(lost, Contact.WITNESS, TODAY));
        assertTrue("次日不能再约", WuxiaRules.challengeable(lost, Contact.WITNESS, TODAY + 1));
        var skipped = WuxiaRules.finish(seated(0), Contact.WITNESS, Outcome.WON, TODAY);
        assertEquals("越级的胜场占了第四席", 0, skipped.getSeat());
    }

    @Test
    public void ferryIntroductionsComeFromAskingAndTheYouth() {
        var journey = met(Path.DEBT, Path.DEBT.aptitude);
        assertEquals(0, WuxiaRules.introductionsLeft(journey));
        assertTrue("没问渡也没提过就能引见", WuxiaRules.introduceFighter(journey).isEmpty());
        var asked = WuxiaRules.askFerry(journey).orElseThrow();
        assertTrue("问了两次渡", WuxiaRules.askFerry(asked).isEmpty());
        assertEquals(1, WuxiaRules.introductionsLeft(asked));
        var referred = WuxiaRules.referDebt(asked).orElseThrow();
        assertTrue("少年的提及记了两次", WuxiaRules.referDebt(referred).isEmpty());
        assertEquals("事件 8 没有多给一回引见", 2, WuxiaRules.introductionsLeft(referred));
        var once = WuxiaRules.introduceFighter(referred).orElseThrow();
        assertTrue(WuxiaRules.knows(once, Fact.SIGNER_HAND));
        assertTrue("有了少年的提及，引见时没提他父亲", once.getFerry().getFatherHeard());
        assertFalse("没有提及也提了父亲", WuxiaRules.introduceFighter(asked).orElseThrow().getFerry().getFatherHeard());
        var twice = WuxiaRules.introduceFighter(once).orElseThrow();
        assertEquals("第二回引见又推进了一次画押的手", 1, twice.getFerry().getFactsCount());
        assertTrue("引见用完还能再用", WuxiaRules.introduceFighter(twice).isEmpty());
        var onlyYouth = WuxiaRules.referDebt(journey).orElseThrow();
        assertEquals("只遇过事件 8 也该有一回引见", 1, WuxiaRules.introductionsLeft(onlyYouth));
    }

    @Test
    public void sameFactFromRingAndVillageAdvancesOnce() {
        var journey = WuxiaRules.askFerry(met(Path.KIN, Path.KIN.aptitude)).orElseThrow();
        var ring = WuxiaRules.learn(journey, Fact.SIGNER_HAND).orElseThrow();
        assertTrue("擂上听过，村口再听又推进", WuxiaRules.learn(ring, Fact.SIGNER_HAND).isEmpty());
        var village = WuxiaRules.introduceFighter(ring).orElseThrow();
        assertEquals(1, village.getFerry().getFactsCount());
        assertEquals("引见没有用掉", 1, village.getFerry().getIntroduced());
        var leak = WuxiaRules.learn(village, Fact.LEAK).orElseThrow();
        assertTrue("认过船钉，石阶上再听又推进", WuxiaRules.learn(leak, Fact.LEAK).isEmpty());
        assertEquals(java.util.List.of(Fact.SIGNER_HAND.key, Fact.LEAK.key), leak.getFerry().getFactsList());
    }

    @Test
    public void caseRestsOnlyWhenAllThreeFactsLineUp() {
        var journey = WuxiaRules.issueCopy(WuxiaRules.askFerry(met(Path.SWORD, Path.SWORD.aptitude)).orElseThrow())
                .orElseThrow();
        var leak = WuxiaRules.learn(journey, Fact.LEAK).orElseThrow();
        var altered = WuxiaRules.readCopy(leak, 1).orElseThrow();
        assertTrue("只对上船何时漏和改过的行就收口", !WuxiaRules.caseRested(altered));
        var hand = WuxiaRules.learn(journey, Fact.SIGNER_HAND).orElseThrow();
        assertTrue("只知道那只手就收口", !WuxiaRules.caseRested(hand));
        assertTrue("三件齐了没收口", WuxiaRules.caseRested(WuxiaRules.learn(altered, Fact.SIGNER_HAND).orElseThrow()));
    }

    @Test
    public void copyLineNeedsTheLeakAndTheCurrentCopy() {
        var journey = met(Path.SWORD, Path.SWORD.aptitude);
        assertTrue("没问渡就发了抄件", WuxiaRules.issueCopy(journey).isEmpty());
        var first = WuxiaRules.issueCopy(WuxiaRules.askFerry(journey).orElseThrow()).orElseThrow();
        assertEquals(1, first.getFerry().getCopySerial());
        assertTrue("不知道船何时漏就看出了改过的行", WuxiaRules.readCopy(first, 1).isEmpty());
        var leak = WuxiaRules.learn(first, Fact.LEAK).orElseThrow();
        assertTrue("别的序号也算数", WuxiaRules.readCopy(leak, 2).isEmpty());
        var reissued = WuxiaRules.issueCopy(leak).orElseThrow();
        assertEquals(2, reissued.getFerry().getCopySerial());
        assertFalse("补认以后旧抄件还算数", WuxiaRules.validCopy(reissued, 1));
        assertTrue("作废的旧抄件推进了案情", WuxiaRules.readCopy(reissued, 1).isEmpty());
        var altered = WuxiaRules.readCopy(reissued, 2).orElseThrow();
        assertTrue(WuxiaRules.knows(altered, Fact.ALTERED_LINE));
        assertTrue("同一行认了两次", WuxiaRules.readCopy(altered, 2).isEmpty());
        assertEquals("补认改了已确认的案情", leak.getFerry().getFactsCount() + 1, altered.getFerry().getFactsCount());
    }

    private static java.util.List<Integer> seats(WuxiaJourney journey) {
        return journey.getLadder().getClimbsList().stream().map(climb -> climb.getSeat()).toList();
    }

    @Test
    public void ladderClimbsOneSeatAtATimeUpToTheThird() {
        var journey = met(Path.KIN, Path.KIN.aptitude);
        assertFalse("未入榜就能约第三席", WuxiaRules.challengeable(journey, Master.GUAN_BOSHENG, TODAY));
        var fifth = WuxiaRules.finish(journey, Master.HE_DENGCAO, Outcome.WON, TODAY);
        assertEquals(java.util.List.of(5), seats(fifth));
        assertFalse("第五席越级约到第三席", WuxiaRules.challengeable(fifth, Master.GUAN_BOSHENG, TODAY));
        var skipped = WuxiaRules.finish(fifth, Master.GUAN_BOSHENG, Outcome.WON, TODAY);
        assertEquals("越级的胜场挪了席", WuxiaRules.FIFTH_SEAT, skipped.getSeat());
        assertEquals("越级的胜场记进了席次存档", java.util.List.of(5), seats(skipped));
        var fourth = WuxiaRules.finish(fifth, Master.YE_TINGJIANG, Outcome.WON, TODAY + 1);
        assertEquals(Master.GUAN_BOSHENG, WuxiaRules.nextSeat(fourth).orElseThrow());
        assertTrue("第四席约不到第三席", WuxiaRules.challengeable(fourth, Master.GUAN_BOSHENG, TODAY + 1));
        var lost = WuxiaRules.finish(fourth, Master.GUAN_BOSHENG, Outcome.STRUCK, TODAY + 1);
        assertEquals("输了也挪了席", WuxiaRules.FOURTH_SEAT, lost.getSeat());
        assertFalse("同日又能约第三席", WuxiaRules.challengeable(lost, Master.GUAN_BOSHENG, TODAY + 1));
        var third = WuxiaRules.finish(lost, Master.GUAN_BOSHENG, Outcome.WON, TODAY + 2);
        assertEquals(WuxiaRules.THIRD_SEAT, third.getSeat());
        assertEquals(java.util.List.of(5, 4, 3), seats(third));
        var climb = third.getLadder().getClimbs(2);
        assertEquals(Master.GUAN_BOSHENG.key, climb.getHolder());
        assertEquals(TODAY + 2, climb.getDay());
        assertFalse("新胜场标成了折算", climb.getReckoned());
        assertFalse("占了第三席还能再约他", WuxiaRules.challengeable(third, Master.GUAN_BOSHENG, TODAY + 3));
        var next = WuxiaRules.nextSeat(third).orElseThrow();
        assertEquals(Master.JIANG_ZHAOYAN, next);
        assertTrue("第二席姜照砚已经到场应约", next.receiving);
        assertFalse("第四席越级约到第二席", WuxiaRules.challengeable(fourth, Master.JIANG_ZHAOYAN, TODAY + 3));
        assertTrue("第三席约不到第二席", WuxiaRules.challengeable(third, Master.JIANG_ZHAOYAN, TODAY + 3));
        var second = WuxiaRules.finish(third, Master.JIANG_ZHAOYAN, Outcome.WON, TODAY + 3);
        assertEquals(java.util.List.of(5, 4, 3, 2), seats(second));
        var top = WuxiaRules.nextSeat(second).orElseThrow();
        assertEquals(Master.FEI_TINGCHAO, top);
        assertTrue("第一席费听潮已经到场应约", top.receiving);
        assertFalse("第三席越级约到第一席", WuxiaRules.challengeable(third, Master.FEI_TINGCHAO, TODAY + 4));
        assertTrue("第二席约不到第一席", WuxiaRules.challengeable(second, Master.FEI_TINGCHAO, TODAY + 4));
        var first = WuxiaRules.finish(second, Master.FEI_TINGCHAO, Outcome.WON, TODAY + 4);
        assertEquals(java.util.List.of(5, 4, 3, 2, 1), seats(first));
        assertTrue("榜首上面还有人", WuxiaRules.nextSeat(first).isEmpty());
        assertEquals("第一席上面还有人", java.util.Optional.empty(),
                WuxiaRules.nextSeat(third.toBuilder().setSeat(WuxiaRules.FIRST_SEAT).build()));
    }

    @Test
    public void twoLaddersNeverTouch() {
        // 两人各一份榜：A 坐上第三席不改 B 的那份，B 仍只能约第五席，也约不到 A 坐着的那一席。
        var a = WuxiaRules.finish(seated(WuxiaRules.FOURTH_SEAT), Master.GUAN_BOSHENG, Outcome.WON, TODAY);
        var b = met(Path.DEBT, Path.DEBT.aptitude);
        assertEquals(WuxiaRules.THIRD_SEAT, a.getSeat());
        assertTrue("A 占了席，B 约不到第五席", WuxiaRules.challengeable(b, Master.HE_DENGCAO, TODAY));
        assertFalse("B 越级约到 A 坐的第三席", WuxiaRules.challengeable(b, Master.GUAN_BOSHENG, TODAY));
        var bFifth = WuxiaRules.finish(b, Master.HE_DENGCAO, Outcome.WON, TODAY);
        assertEquals(java.util.List.of(5), seats(bFifth));
        assertEquals("B 的胜场挪了 A 的席", java.util.List.of(5, 4, 3), seats(a));
    }

    @Test
    public void guanRecognizesHisLineOnceForThoseWhoBeatHim() {
        var journey = WuxiaRules.issueCopy(WuxiaRules.askFerry(met(Path.SWORD, Path.SWORD.aptitude)).orElseThrow())
                .orElseThrow();
        var fourth = journey.toBuilder().setSeat(WuxiaRules.FOURTH_SEAT).build();
        assertTrue("没胜过他就认了字", WuxiaRules.recognizeCopy(fourth, 1).isEmpty());
        var third = journey.toBuilder().setSeat(WuxiaRules.THIRD_SEAT).build();
        assertTrue("作废的抄件也认", WuxiaRules.recognizeCopy(third, 2).isEmpty());
        var admitted = WuxiaRules.recognizeCopy(third, 1).orElseThrow();
        assertTrue("没记下是他改的", WuxiaRules.knows(admitted, Fact.ALTERED_BY));
        assertTrue("他指出的那一行没算看出", WuxiaRules.knows(admitted, Fact.ALTERED_LINE));
        assertTrue("认过一次又推进", WuxiaRules.recognizeCopy(admitted, 1).isEmpty());
        var read = WuxiaRules.readCopy(WuxiaRules.learn(third, Fact.LEAK).orElseThrow(), 1).orElseThrow();
        var both = WuxiaRules.recognizeCopy(read, 1).orElseThrow();
        assertEquals("同一行两条查法记了两次", read.getFerry().getFactsCount() + 1, both.getFerry().getFactsCount());
        var rested = WuxiaRules.learn(both, Fact.SIGNER_HAND).orElseThrow();
        assertTrue("认字改了第 4 项的收口", WuxiaRules.caseRested(rested)
                && WuxiaRules.caseRested(WuxiaRules.learn(read, Fact.SIGNER_HAND).orElseThrow()));
        var lost = WuxiaRules.issueCopy(third).orElseThrow();
        assertTrue("丢了抄件凭原案补认的那份不认", WuxiaRules.recognizeCopy(lost, 2).isPresent());
    }

    @Test
    public void oldSavesAreReckonedFromTheirSeatAndMatches() {
        var won = WuxiaMatch.newBuilder().setOutcome(Outcome.WON.key);
        var legacy = seated(WuxiaRules.FOURTH_SEAT).toBuilder()
                .putMatches(Contact.FIGHTER.key, won.setDay(3).build())
                .putMatches(Contact.WITNESS.key, won.setDay(5).build())
                .build();
        assertEquals("老档已经有了席次存档", 0, legacy.getLadder().getVersion());
        var reckoned = WuxiaRules.ladder(legacy);
        assertEquals(WuxiaRules.LADDER_VERSION, reckoned.getLadder().getVersion());
        assertEquals(java.util.List.of(5, 4), seats(reckoned));
        assertEquals(3, reckoned.getLadder().getClimbs(0).getDay());
        assertEquals(5, reckoned.getLadder().getClimbs(1).getDay());
        assertTrue("老档折算没标出来", reckoned.getLadder().getClimbs(1).getReckoned());
        assertEquals("折算了两遍", reckoned, WuxiaRules.ladder(reckoned));
        var unknown = WuxiaRules.ladder(seated(WuxiaRules.FIFTH_SEAT));
        assertEquals("查不到胜场的日子", WuxiaRules.UNKNOWN_DAY, unknown.getLadder().getClimbs(0).getDay());
        var fresh = WuxiaRules.ladder(met(Path.DEBT, Path.DEBT.aptitude));
        assertEquals("未入榜的新档补了席", 0, fresh.getLadder().getClimbsCount());
        var climbed = WuxiaRules.finish(legacy, Master.GUAN_BOSHENG, Outcome.WON, TODAY);
        assertEquals("老档直接胜第三席时没先折算", java.util.List.of(5, 4, 3), seats(climbed));
    }

    @Test
    public void seatGiftIsOwedOnlyAfterBeatingHimAndOnlyOnce() {
        var fourth = WuxiaJourney.newBuilder().setSeat(WuxiaRules.FOURTH_SEAT).build();
        assertFalse("坐第四席就欠了第三席的卷", WuxiaRules.giftOwed(fourth, Master.GUAN_BOSHENG));
        assertTrue("没胜过他也能记已给", WuxiaRules.gift(fourth, Master.GUAN_BOSHENG).isEmpty());
        assertFalse("未入榜欠了第五席的卷", WuxiaRules.giftOwed(WuxiaJourney.getDefaultInstance(), Master.HE_DENGCAO));
        var second = WuxiaJourney.newBuilder().setSeat(WuxiaRules.SECOND_SEAT).build();
        assertTrue("坐上更高一席不欠他那一卷", WuxiaRules.giftOwed(second, Master.GUAN_BOSHENG));
        var given = WuxiaRules.gift(second, Master.GUAN_BOSHENG).orElseThrow();
        assertEquals(java.util.List.of(Master.GUAN_BOSHENG.key), given.getGiftsList());
        assertFalse("给过了还欠着", WuxiaRules.giftOwed(given, Master.GUAN_BOSHENG));
        assertTrue("给过了还能再记一次", WuxiaRules.gift(given, Master.GUAN_BOSHENG).isEmpty());
        assertTrue("给了关泊声就不欠姜照砚", WuxiaRules.giftOwed(given, Master.JIANG_ZHAOYAN));
    }
}
