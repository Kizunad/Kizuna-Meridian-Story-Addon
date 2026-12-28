package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.HearsayRules.Sight;
import java.util.List;
import java.util.Optional;
import org.junit.Test;

import static org.junit.Assert.*;

public final class HearsayRulesTest {
    private static final long DAY = FameRules.DAY;
    private static final long NOW = 20 * DAY;
    private static final Sight NOBODY = new Sight(List.of(), false);
    private static final Sight SEEN = new Sight(List.of("a", "b"), false);
    private static final Sight VILLAGE = new Sight(List.of(), true);

    private static WuxiaJourney did(String reason, int delta, Sight sight) {
        var before = WuxiaJourney.newBuilder().setMorality(30).build();
        String act = reason.substring(reason.indexOf('.') + 1);
        var after = WuxiaRules.record(before, new WuxiaRules.Deed("case/1", act, delta, reason, "", true), NOW)
                .orElseThrow();
        return HearsayRules.pending(before, after) ? HearsayRules.judged(before, after, sight, NOW, 3L) : after;
    }

    private static int outside(WuxiaJourney journey, long now) {
        return HearsayRules.known(journey, now).getMorality();
    }

    @Test
    public void unseenKillingIsBookedButNeverSpreads() {
        var journey = did("peddler.killed", -20, NOBODY);
        assertEquals(10, journey.getMorality());
        assertEquals(30, outside(journey, NOW + 500 * DAY));
        assertEquals(0, HearsayRules.known(journey, NOW + 500 * DAY).getLedgerCount());
        assertEquals(0, FameRules.reading(HearsayRules.known(journey, NOW)).renown());
        assertSame(journey, HearsayRules.spread(journey, NOW + 500 * DAY));
    }

    @Test
    public void aSurvivorTellsWithinTwoDays() {
        var journey = did("friend.slain", -25, SEEN);
        assertEquals(30, outside(journey, NOW + DAY - 1));
        assertEquals(5, outside(journey, NOW + 2 * DAY));
        assertEquals("客户端没划成老账以前不算传开", 30, HearsayRules.known(journey).getMorality());
        assertEquals(5, HearsayRules.known(HearsayRules.spread(journey, NOW + 2 * DAY)).getMorality());
    }

    @Test
    public void aBodyInAVillageIsFoundLater() {
        var journey = did("town_keeper.slain_keeper", -20, VILLAGE);
        assertEquals(30, outside(journey, NOW + 3 * DAY - 1));
        assertEquals(10, outside(journey, NOW + 4 * DAY));
    }

    @Test
    public void killingEveryWitnessInTimeSilencesIt() {
        var journey = did("peddler.killed", -20, SEEN);
        var one = HearsayRules.silenced(journey, "a", NOW);
        assertEquals("还有一个活口", 10, outside(one, NOW + 2 * DAY));
        assertEquals(30, outside(HearsayRules.silenced(one, "b", NOW), NOW + 500 * DAY));
        // 已经传开了再杀，晚了；不相干的人死了，什么也不变。
        var late = HearsayRules.silenced(HearsayRules.silenced(journey, "a", NOW + 2 * DAY), "b", NOW + 2 * DAY);
        assertEquals(10, outside(late, NOW + 2 * DAY));
        assertSame(journey, HearsayRules.silenced(journey, "c", NOW));
        // 村里灭了口，尸首照样会被发现。
        var village = did("peddler.killed", -20, new Sight(List.of("a"), true));
        assertEquals(10, outside(HearsayRules.silenced(village, "a", NOW), NOW + 4 * DAY));
    }

    @Test
    public void otherDeedsAreKnownAtOnce() {
        assertEquals(38, outside(did("fallen.rescued", 8, NOBODY), NOW));
        assertEquals(15, outside(did("ferry_fare.keep", -15, NOBODY), NOW));
        assertEquals("门人在追查，没有旁人也会传开", 20, outside(did("fallen.marked", -10, NOBODY), NOW + 2 * DAY));
        assertEquals(30, outside(did("fallen.wrested", -10, NOBODY), NOW + 99 * DAY));
    }

    @Test
    public void theVictimsFamilyOnlyComesWhenItIsKnown() {
        var record = dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameRecord.getDefaultInstance();
        long later = NOW + 30 * DAY;
        assertEquals(Optional.empty(), GrievanceRules.due(
                HearsayRules.known(did("fallen.wrested", -10, NOBODY), later), record, later, 3L));
        assertEquals(Optional.of("case/1"), GrievanceRules.due(
                HearsayRules.known(did("fallen.wrested", -10, SEEN), later), record, later, 3L));
    }

    @Test
    public void thePlayerIsToldWhetherAnyoneSaw() {
        var before = WuxiaJourney.newBuilder().setMorality(30).build();
        assertEquals(Optional.of("unseen"), HearsayRules.notice(before, did("peddler.killed", -20, NOBODY)));
        assertEquals(Optional.of("seen"), HearsayRules.notice(before, did("peddler.killed", -20, SEEN)));
        assertEquals(Optional.of("body"), HearsayRules.notice(before, did("peddler.killed", -20, VILLAGE)));
        assertEquals(Optional.empty(), HearsayRules.notice(before, did("fallen.rescued", 8, NOBODY)));
    }

    @Test
    public void aCoveredFaceIsNeverNamed() {
        var masked = did("peddler.killed", -20, new Sight(List.of("a", "b"), true, true));
        long later = NOW + 30 * DAY;
        assertEquals("蒙着脸还是算到了头上", 30, outside(masked, later));
        assertEquals(Optional.empty(), HearsayRules.maskedTale(masked, NOW));
        assertEquals(Optional.of("peddler.killed"), HearsayRules.maskedTale(masked, later));
        assertEquals(Optional.of("peddler.killed"),
                HearsayRules.maskedTale(HearsayRules.spread(masked, later), later));
        assertEquals("划成老账以后仍不是他", 30, HearsayRules.known(HearsayRules.spread(masked, later)).getMorality());
        assertEquals(Optional.of("masked"),
                HearsayRules.notice(WuxiaJourney.newBuilder().setMorality(30).build(), masked));
        // 没有旁人看见，村里的尸首也说不出是谁；看见的人都死了，连蒙面人也没人说。
        var alone = did("peddler.killed", -20, new Sight(List.of(), true, true));
        assertEquals(30, outside(alone, later));
        assertEquals(Optional.empty(), HearsayRules.maskedTale(alone, later));
        var silenced = HearsayRules.silenced(HearsayRules.silenced(masked, "a", NOW), "b", NOW);
        assertEquals(Optional.empty(), HearsayRules.maskedTale(silenced, later));
    }

    @Test
    public void showingTheFaceToAWitnessUndoesTheMask() {
        var masked = did("peddler.killed", -20, new Sight(List.of("a", "b"), false, true));
        assertSame("没看见的人认不出", masked, HearsayRules.unmasked(masked, java.util.Set.of("c"), NOW));
        var bared = HearsayRules.unmasked(masked, java.util.Set.of("a", "c"), NOW);
        assertEquals(30, outside(bared, NOW));
        assertEquals(10, outside(bared, NOW + 2 * DAY));
        // 只有认出来的那一个会说；他死了就又没人知道。
        assertEquals(30, outside(HearsayRules.silenced(bared, "a", NOW), NOW + 30 * DAY));
        long later = NOW + 2 * DAY;
        assertSame("传开以后再露脸，晚了", masked, HearsayRules.unmasked(masked, java.util.Set.of("a"), later));
    }
}
