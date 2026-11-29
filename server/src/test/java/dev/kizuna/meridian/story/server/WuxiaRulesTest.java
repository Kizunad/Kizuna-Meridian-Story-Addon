package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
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
        assertEquals("账键少了", WuxiaRules.RECENT + 2, journey.getBookedCount());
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
}
