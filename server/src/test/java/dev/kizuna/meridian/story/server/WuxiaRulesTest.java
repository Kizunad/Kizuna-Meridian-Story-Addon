package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaDeed;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WuxiaRules.Deed;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Fare;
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
}
