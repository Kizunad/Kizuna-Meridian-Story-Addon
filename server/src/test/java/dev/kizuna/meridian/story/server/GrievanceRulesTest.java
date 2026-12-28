package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameRecord;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.FameRules.Moment;
import dev.kizuna.meridian.story.server.FameRules.Venue;
import dev.kizuna.meridian.story.server.FameRules.Visitor;
import dev.kizuna.meridian.story.server.GrievanceRules.Ending;
import java.util.Optional;
import org.junit.Test;

import static org.junit.Assert.*;

public final class GrievanceRulesTest {
    private static final long SEED = 77L;
    private static final long DAY = FameRules.DAY;
    private static final long THEN = 10 * DAY;
    private static final String CASE = "roadside/4";

    private static WuxiaJourney journey(String... reasons) {
        var builder = WuxiaJourney.newBuilder();
        for (int i = 0; i < reasons.length; i++) {
            String act = reasons[i].substring(reasons[i].indexOf('.') + 1);
            builder.putLedger("roadside/" + (4 + i) + "/" + act,
                    WuxiaEntry.newBuilder().setDelta(-10).setReason(reasons[i]).setAt(THEN + i * DAY).build());
        }
        return builder.build();
    }

    @Test
    public void comesThreeToFiveDaysAfterTheRobbery() {
        var journey = journey("fallen.wrested");
        var record = FameRecord.getDefaultInstance();
        assertTrue(GrievanceRules.due(journey, record, THEN + 3 * DAY - 1, SEED).isEmpty());
        assertEquals(Optional.of(CASE), GrievanceRules.due(journey, record, THEN + 5 * DAY, SEED));
        // 对照：别的案子（救人、别处的 marked）没有苦主。
        assertTrue(GrievanceRules.due(journey("fallen.rescued", "bequest.marked"), record, THEN + 50 * DAY, SEED).isEmpty());
    }

    @Test
    public void eachCaseIsAnsweredOnceOldestFirst() {
        var journey = journey("fallen.marked", "fallen.wrested");
        long now = THEN + 30 * DAY;
        var record = FameRecord.getDefaultInstance();
        assertEquals(Optional.of(CASE), GrievanceRules.due(journey, record, now, SEED));
        record = GrievanceRules.settle(record, CASE, Ending.PAID, now, SEED);
        assertEquals(0, record.getFollowupsCount());
        assertTrue("两案之间没隔开", GrievanceRules.due(journey, record, now, SEED).isEmpty());
        assertEquals(Optional.of("roadside/5"), GrievanceRules.due(journey, record, now + GrievanceRules.GAP, SEED));
        record = GrievanceRules.settle(record, "roadside/5", Ending.ADMITTED, now, SEED);
        assertTrue(GrievanceRules.due(journey, record, now + 100 * DAY, SEED).isEmpty());
        assertTrue(GrievanceRules.open(journey, record).isEmpty());
    }

    @Test
    public void aFailedTripIsRetriedADayLater() {
        var journey = journey("fallen.wrested");
        long now = THEN + 5 * DAY;
        var record = GrievanceRules.sent(FameRecord.getDefaultInstance(), now);
        assertTrue(GrievanceRules.due(journey, record, now + DAY - 1, SEED).isEmpty());
        assertEquals(Optional.of(CASE), GrievanceRules.due(journey, record, now + DAY, SEED));
    }

    @Test
    public void drivingHimOffHiresOneHunterWhoNeedsNoNotice() {
        long now = THEN;
        var record = GrievanceRules.settle(FameRecord.getDefaultInstance(), CASE, Ending.DRIVEN, now, SEED);
        // 赶走以后又打死：还是只请一位。
        record = GrievanceRules.settle(record, CASE, Ending.SLAIN, now, SEED);
        assertEquals(1, record.getFollowupsCount());
        assertEquals(1, record.getGrievancesCount());
        String context = FameRules.HIRED + CASE;
        assertTrue(FameRules.hiredDue(record, now + 2 * DAY - 1).isEmpty());
        assertEquals(Optional.of(context), FameRules.hiredDue(record, now + 3 * DAY));
        // 动身以后没到：隔一日再来；到了就划掉。
        var sent = FameRules.hiredSent(record, context, now + 3 * DAY);
        assertTrue(FameRules.hiredDue(sent, now + 3 * DAY).isEmpty());
        assertEquals(Optional.of(context), FameRules.hiredDue(sent, now + 4 * DAY));
        assertEquals(0, FameRules.hiredCame(sent, context).getFollowupsCount());
        // 照榜来的那位先到，不顶掉他。
        var reading = FameRules.reading(journey("fallen.wrested"));
        assertEquals(1, FameRules.arrived(record, Visitor.BOUNTY_HUNTER, reading, now, SEED).getFollowupsCount());
    }

    @Test
    public void silenceEndsTheSameWayEveryTimeForACase() {
        int hired = 0;
        for (int i = 0; i < 200; i++) {
            var ending = GrievanceRules.unanswered("roadside/" + i, SEED);
            assertEquals(ending, GrievanceRules.unanswered("roadside/" + i, SEED));
            hired += ending.hires ? 1 : 0;
        }
        assertTrue("不理他的结果偏得太多：" + hired, hired > 60 && hired < 140);
        assertTrue(GrievanceRules.deed(CASE, Ending.SPURNED).isEmpty());
        assertEquals("aggrieved/roadside/4/driven", GrievanceRules.deed(CASE, Ending.DRIVEN).orElseThrow().key());
    }

    @Test
    public void heOnlyShowsUpAtHomeOrInTownByDayAndNeverByLot() {
        assertTrue(Visitor.AGGRIEVED.suits(new Moment(Optional.of(Venue.HOME), true, false)));
        assertTrue(Visitor.AGGRIEVED.suits(new Moment(Optional.of(Venue.TOWN), true, false)));
        assertFalse(Visitor.AGGRIEVED.suits(new Moment(Optional.of(Venue.ROAD), true, false)));
        assertFalse(Visitor.AGGRIEVED.suits(new Moment(Optional.of(Venue.HOME), false, false)));
        assertFalse(FameRules.eligible(Visitor.AGGRIEVED, FameRules.reading(journey("fallen.wrested")),
                FameRecord.getDefaultInstance(), new Moment(Optional.of(Venue.HOME), true, true)));
    }
}
