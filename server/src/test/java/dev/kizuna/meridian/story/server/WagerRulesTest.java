package dev.kizuna.meridian.story.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaClimb;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import org.junit.Test;

public final class WagerRulesTest {
    private static final long WON_ON = 10;
    private static final long READY = WON_ON + WagerRules.SETTLED_DAYS;

    private static WuxiaJourney top() {
        var second = WuxiaRules.ladder(WuxiaJourney.newBuilder().setIntroduced(true).setSeat(2).build());
        return WuxiaRules.finish(second, Master.FEI_TINGCHAO, Outcome.WON, WON_ON);
    }

    @Test
    public void heWaitsThreeDaysAndAsksOnce() {
        assertFalse("没坐满就能赌", WagerRules.ready(top(), READY - 1));
        assertTrue(WagerRules.raise(top(), READY - 1).isEmpty());
        var raised = WagerRules.raise(top(), READY).orElseThrow();
        assertTrue("提过一回又提", WagerRules.raise(raised, READY + 5).isEmpty());
        assertTrue("提过以后自己找他也不能赌", WagerRules.ready(raised, READY + 5));
    }

    @Test
    public void oldSavesWithoutADateMayWager() {
        var old = WuxiaRules.ladder(WuxiaJourney.newBuilder().setIntroduced(true).setSeat(1).build());
        assertEquals(WuxiaRules.UNKNOWN_DAY, old.getLadder().getClimbs(4).getDay());
        assertTrue("老档查不到日子就赌不了", WagerRules.ready(old, 0));
    }

    @Test
    public void losingOrLeavingGivesTheSeatBack() {
        for (var outcome : new Outcome[]{Outcome.STRUCK, Outcome.LEFT}) {
            var lost = WagerRules.finish(top(), outcome, READY);
            assertEquals(WuxiaRules.SECOND_SEAT, lost.getSeat());
            assertTrue("榜首那一笔还在", lost.getLadder().getClimbsList().stream()
                    .map(WuxiaClimb::getSeat).noneMatch(seat -> seat == WuxiaRules.FIRST_SEAT));
            assertFalse("同日又能约", WuxiaRules.challengeable(lost, Master.FEI_TINGCHAO, READY));
            assertTrue("隔日不能从头约", WuxiaRules.challengeable(lost, Master.FEI_TINGCHAO, READY + 1));
        }
    }

    @Test
    public void winningOrBeingInterruptedKeepsTheSeat() {
        for (var outcome : new Outcome[]{Outcome.WON, Outcome.INTERRUPTED}) {
            var kept = WagerRules.finish(top(), outcome, READY);
            assertEquals(WuxiaRules.FIRST_SEAT, kept.getSeat());
            assertFalse("同日又赌", WagerRules.ready(kept, READY));
            assertTrue("隔日不能再赌", WagerRules.ready(kept, READY + 1));
        }
    }
}
