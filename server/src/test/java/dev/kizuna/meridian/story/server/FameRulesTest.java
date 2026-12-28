package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameFollowup;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameRecord;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.FameRules.Moment;
import dev.kizuna.meridian.story.server.FameRules.Reading;
import dev.kizuna.meridian.story.server.FameRules.Tier;
import dev.kizuna.meridian.story.server.FameRules.Venue;
import dev.kizuna.meridian.story.server.FameRules.Visitor;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.util.Optional;
import org.junit.Test;

import static org.junit.Assert.*;

public final class FameRulesTest {
    private static final long SEED = 12345L;
    private static final long NOW = 40 * FameRules.DAY;
    private static final Moment ROAD_DAY = new Moment(Optional.of(Venue.ROAD), true, true);
    private static final Moment TOWN_DAY = new Moment(Optional.of(Venue.TOWN), true, true);
    private static final Moment NOWHERE = new Moment(Optional.empty(), true, true);

    private static WuxiaJourney journey(int morality, int seat, int... deltas) {
        var builder = WuxiaJourney.newBuilder().setMorality(morality).setSeat(seat)
                .putLedger(WuxiaRules.OPENING + "/sword", WuxiaEntry.newBuilder().setDelta(50).build());
        for (int i = 0; i < deltas.length; i++) {
            builder.putLedger("roadside/" + i + "/act", WuxiaEntry.newBuilder().setDelta(deltas[i]).build());
        }
        return builder.build();
    }

    @Test
    public void renownCountsBothSidesButNotTheOpening() {
        Reading reading = FameRules.reading(journey(0, 0, 10, -10, 8));
        assertEquals(18, reading.good());
        assertEquals(10, reading.evil());
        assertEquals(28, reading.renown());
        assertEquals(Tier.HEARD, reading.tier());
        assertEquals(Band.NEUTRAL, reading.band());
    }

    @Test
    public void quietPlayerIsUnknownAndNeverScheduled() {
        Reading reading = FameRules.reading(journey(50, 0, 10));
        assertEquals(Tier.UNKNOWN, reading.tier());
        FameRecord settled = FameRules.settle(FameRecord.getDefaultInstance(), reading, NOW, SEED);
        assertEquals(0, settled.getNextAt());
        assertFalse(FameRules.due(settled, NOW + 100 * FameRules.DAY));
    }

    @Test
    public void tiersOpenGraduallyAndSeatsAddRenown() {
        assertEquals(Tier.KNOWN, FameRules.reading(journey(0, 0, 10, 10, 10, 10, 10)).tier());
        assertEquals(Tier.FAMED, FameRules.reading(journey(0, 0, 10, 10, 10, 10, 10, 10, 10, 10)).tier());
        // 第五席 10 分，加两件事 20 分：到初闻。
        assertEquals(30, FameRules.reading(journey(0, 5, 10, 10)).renown());
        // 榜上前三席不论做过多少事都算名动一方。
        assertEquals(Tier.RENOWNED, FameRules.reading(journey(0, 3)).tier());
    }

    @Test
    public void intervalsShrinkWithTier() {
        for (int wave = 0; wave < 20; wave++) {
            long heard = FameRules.interval(Tier.HEARD, SEED, wave);
            long renowned = FameRules.interval(Tier.RENOWNED, SEED, wave);
            assertTrue(heard >= 5 * FameRules.DAY && heard <= 7 * FameRules.DAY);
            assertTrue(renowned >= 2 * FameRules.DAY && renowned <= 3 * FameRules.DAY);
        }
        assertEquals(FameRules.interval(Tier.KNOWN, SEED, 3), FameRules.interval(Tier.KNOWN, SEED, 3));
    }

    @Test
    public void firstScheduleComesAfterTheTierInterval() {
        Reading reading = FameRules.reading(journey(0, 0, 10, 10));
        FameRecord settled = FameRules.settle(FameRecord.getDefaultInstance(), reading, NOW, SEED);
        assertFalse(FameRules.due(settled, NOW + 4 * FameRules.DAY));
        assertTrue(FameRules.due(settled, NOW + 7 * FameRules.DAY));
    }

    @Test
    public void bountyHunterNeedsFameEvilBandRoadAndNotice() {
        Reading wicked = FameRules.reading(journey(-70, 0, -10, -10, -10, -10, -10, -10, -10, -10));
        var record = FameRecord.getDefaultInstance();
        assertTrue(FameRules.eligible(Visitor.BOUNTY_HUNTER, wicked, record, ROAD_DAY));
        assertFalse(FameRules.eligible(Visitor.BOUNTY_HUNTER, wicked, record, TOWN_DAY));
        assertFalse(FameRules.eligible(Visitor.BOUNTY_HUNTER, wicked, record,
                new Moment(Optional.of(Venue.ROAD), true, false)));
        // 偏邪那一档村里贴的只是告诫：不来。
        Reading crooked = FameRules.reading(journey(-40, 0, -10, -10, -10, -10, -10, -10, -10, -10));
        assertFalse(FameRules.eligible(Visitor.BOUNTY_HUNTER, crooked, record, ROAD_DAY));
        Reading upright = FameRules.reading(journey(70, 0, 10, 10, 10, 10, 10, 10, 10, 10));
        assertFalse(FameRules.eligible(Visitor.BOUNTY_HUNTER, upright, record, ROAD_DAY));
        // 恶名还不够旺（未到声名在外）不来。
        Reading petty = FameRules.reading(journey(-70, 0, -10, -10, -10));
        assertFalse(FameRules.eligible(Visitor.BOUNTY_HUNTER, petty, record, ROAD_DAY));
    }

    @Test
    public void admirerShunsTheCrookedAndNeedsGoodDeeds() {
        Reading upright = FameRules.reading(journey(30, 0, 10, 10));
        assertTrue(FameRules.eligible(Visitor.ADMIRER, upright, FameRecord.getDefaultInstance(), TOWN_DAY));
        Reading crooked = FameRules.reading(journey(-30, 0, 10, 10, -10, -10, -10, -10));
        assertFalse(FameRules.eligible(Visitor.ADMIRER, crooked, FameRecord.getDefaultInstance(), TOWN_DAY));
        assertFalse(FameRules.eligible(Visitor.ADMIRER, upright, FameRecord.getDefaultInstance(),
                new Moment(Optional.of(Venue.TOWN), false, true)));
    }

    @Test
    public void nobodyComesOutsideAKnownVenue() {
        Reading reading = FameRules.reading(journey(30, 0, 10, 10));
        assertTrue(FameRules.pick(reading, FameRecord.getDefaultInstance(), NOWHERE, SEED).isEmpty());
    }

    @Test
    public void sameVisitorWaitsItsGapAndLethalOnesKeepApart() {
        Reading wicked = FameRules.reading(journey(-70, 0, -10, -10, -10, -10, -10, -10, -10, -10));
        var record = FameRules.arrived(FameRecord.getDefaultInstance(), Visitor.BOUNTY_HUNTER, wicked, NOW, SEED);
        assertEquals(1, record.getWave());
        assertEquals(1, record.getLastLethalWave());
        assertFalse(FameRules.eligible(Visitor.BOUNTY_HUNTER, wicked, record, ROAD_DAY));
        record = FameRules.missed(record, wicked, NOW);
        record = FameRules.missed(record, wicked, NOW);
        assertTrue(FameRules.eligible(Visitor.BOUNTY_HUNTER, wicked, record, ROAD_DAY));
        // 给钱了结后再推两拨。
        var paid = FameRules.paidOff(record);
        assertFalse(FameRules.eligible(Visitor.BOUNTY_HUNTER, wicked, paid, ROAD_DAY));
    }

    @Test
    public void busyForAWholeDayAbandonsTheWave() {
        Reading reading = FameRules.reading(journey(30, 0, 10, 10));
        var due = FameRecord.newBuilder().setNextAt(NOW).build();
        var waiting = FameRules.busy(due, reading, NOW);
        assertEquals(NOW, waiting.getDueSince());
        assertEquals(waiting, FameRules.busy(waiting, reading, NOW + FameRules.DAY - 1));
        var abandoned = FameRules.busy(waiting, reading, NOW + FameRules.DAY);
        assertEquals(1, abandoned.getWave());
        assertEquals(0, abandoned.getDueSince());
        assertEquals(NOW + FameRules.DAY + 5 * FameRules.DAY, abandoned.getNextAt());
    }

    @Test
    public void pickIsStableAndFollowupsAreCrossedOff() {
        Reading reading = FameRules.reading(journey(30, 0, 10, 10, 10));
        var record = FameRecord.newBuilder()
                .addFollowups(FameFollowup.newBuilder().setVisitor(Visitor.ADMIRER.key).build())
                .build();
        var first = FameRules.pick(reading, record, TOWN_DAY, SEED);
        assertEquals(first, FameRules.pick(reading, record, TOWN_DAY, SEED));
        assertTrue(first.isPresent());
        var after = FameRules.arrived(record, Visitor.ADMIRER, reading, NOW, SEED);
        assertEquals(0, after.getFollowupsCount());
        assertEquals("TRADE", after.getLastKind());
    }

    @Test
    public void bountyAndFavorsAccumulate() {
        var record = FameRecord.getDefaultInstance();
        assertEquals(40, FameRules.bountyCopper(record));
        record = FameRules.bountyRaised(record, false);
        assertEquals(2, record.getBounty());
        record = FameRules.bountyRaised(record, true);
        assertEquals(4, record.getBounty());
        assertEquals(160, FameRules.bountyCopper(record));
        record = FameRules.owed(FameRules.owed(record, "admirer"), "admirer");
        assertEquals(2, record.getFavorsOrDefault("admirer", 0));
        assertEquals(1, FameRules.challengerRose(record).getChallengerRank());
    }
}
