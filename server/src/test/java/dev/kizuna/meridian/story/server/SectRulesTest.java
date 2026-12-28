package dev.kizuna.meridian.story.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.SectRecord;
import dev.kizuna.meridian.story.server.SectRules.Answer;
import dev.kizuna.meridian.story.server.SectRules.Refusal;
import java.util.List;
import java.util.Optional;
import org.junit.Test;

public class SectRulesTest {
    private static final String HALL = SectRules.BAIWEI;
    private static final List<String> FORMS = List.of("s:a", "s:b", "s:c");
    private static final SectRecord NONE = SectRecord.getDefaultInstance();
    private static final int GOOD = SectRules.MORALITY;

    private static SectRecord member() {
        return SectRules.join(NONE, HALL, GOOD, false, 0).orElseThrow();
    }

    private static SectRecord begin(SectRecord record, boolean known, long day) {
        return SectRules.begin(record, HALL, FORMS, GOOD, false, known, day).orElseThrow();
    }

    private static Optional<Refusal> lesson(SectRecord record, int morality, long day) {
        return SectRules.lesson(record, HALL, FORMS, morality, false, day);
    }

    /** 把手上这一式练到过关，返回用了几遍。 */
    private static int finish(SectRecord[] slot, int aptitude, long day) {
        int times = 0;
        String form = slot[0].getLesson();
        while (!slot[0].getLesson().isEmpty()) {
            slot[0] = SectRules.practise(slot[0], HALL, form, aptitude, true, day).orElseThrow();
            times++;
        }
        return times;
    }

    @Test
    public void oldSavesHaveNoSect() {
        assertFalse(Progress.getDefaultInstance().hasSect());
        assertFalse(SectRules.member(NONE, HALL));
        assertEquals(Optional.of(Refusal.OUTSIDER), lesson(NONE, GOOD, 0));
    }

    @Test
    public void admissionAsksForMoralityNoGrudgeAndNoOtherSect() {
        assertEquals(Optional.of(Refusal.MORALITY), SectRules.admission(NONE, GOOD - 1, false, 0));
        assertEquals(Optional.of(Refusal.GRUDGE), SectRules.admission(NONE, GOOD, true, 0));
        assertEquals(Optional.of(Refusal.TAKEN), SectRules.admission(member(), GOOD, false, 0));
        assertTrue(SectRules.join(member(), "s:other", GOOD, false, 0).isEmpty());
        assertTrue(SectRules.admission(NONE, GOOD, false, 0).isEmpty());
    }

    @Test
    public void leavingKeepsWhatWasLearnedAndWaitsBeforeRejoining() {
        var slot = new SectRecord[] {begin(member(), false, 0)};
        finish(slot, 50, 0);
        var left = SectRules.leave(slot[0], HALL, 0).orElseThrow();
        assertFalse(SectRules.member(left, HALL));
        assertTrue(SectRules.taught(left, "s:a"));
        assertEquals(Optional.of(Refusal.RECENT),
                SectRules.admission(left, GOOD, false, SectRules.REJOIN_DAYS - 1));
        var back = SectRules.join(left, HALL, GOOD, false, SectRules.REJOIN_DAYS).orElseThrow();
        assertEquals(Optional.of("s:b"), SectRules.next(back, FORMS));
    }

    @Test
    public void lowerAptitudeNeedsOneMoreRound() {
        for (int aptitude : WuxiaRules.APTITUDES) {
            var slot = new SectRecord[] {begin(member(), false, 0)};
            assertEquals("资质 " + aptitude, aptitude < 50 ? 4 : 3, finish(slot, aptitude, 0));
        }
    }

    @Test
    public void lastRoundMustReachTheMaster() {
        var record = begin(member(), false, 0);
        record = SectRules.practise(record, HALL, "s:a", 60, false, 0).orElseThrow();
        record = SectRules.practise(record, HALL, "s:a", 60, false, 0).orElseThrow();
        assertTrue(SectRules.last(record, 60));
        assertTrue(SectRules.practise(record, HALL, "s:a", 60, false, 0).isEmpty());
        assertTrue(SectRules.practise(record, HALL, "s:b", 60, true, 0).isEmpty());
        assertEquals(List.of("s:a"),
                SectRules.practise(record, HALL, "s:a", 60, true, 0).orElseThrow().getPassedList());
    }

    @Test
    public void twoNewFormsADayInOrder() {
        var slot = new SectRecord[] {begin(member(), false, 5)};
        assertEquals("s:a", slot[0].getLesson());
        assertEquals(Optional.of(Refusal.UNFINISHED), lesson(slot[0], GOOD, 5));
        finish(slot, 60, 5);
        slot[0] = begin(slot[0], false, 5);
        assertEquals("s:b", slot[0].getLesson());
        finish(slot, 60, 5);
        assertEquals(Optional.of(Refusal.TODAY), lesson(slot[0], GOOD, 5));
        slot[0] = begin(slot[0], false, 6);
        finish(slot, 60, 6);
        assertEquals(Optional.of(Refusal.COMPLETE), lesson(slot[0], GOOD, 6));
    }

    @Test
    public void formsKnownBeforehandPassOnceAndAreNotSectTaught() {
        var slot = new SectRecord[] {begin(member(), true, 0)};
        assertEquals(1, finish(slot, 40, 0));
        assertFalse(SectRules.taught(slot[0], "s:a"));
        assertEquals(0, slot[0].getLessonsToday());
    }

    @Test
    public void lowMoralityStopsNewFormsButNotTheOneInHand() {
        assertEquals(Optional.of(Refusal.MORALITY), lesson(member(), GOOD - 1, 0));
        var slot = new SectRecord[] {begin(member(), false, 0)};
        assertEquals(3, finish(slot, 60, 0));
    }

    @Test
    public void copyIsGivenOnceWhenTheVolumeIsDone() {
        var slot = new SectRecord[] {begin(member(), false, 0)};
        assertTrue(SectRules.copy(slot[0], HALL, "s:v", List.of("s:a")).isEmpty());
        finish(slot, 60, 0);
        var given = SectRules.copy(slot[0], HALL, "s:v", List.of("s:a")).orElseThrow();
        assertTrue(SectRules.copy(given, HALL, "s:v", List.of("s:a")).isEmpty());
    }

    @Test
    public void admittingSuspendsThreeDaysAndTheSecondTimeBarsNewForms() {
        var leaked = SectRules.leaked(member(), 100).orElseThrow();
        assertTrue(SectRules.leaked(leaked, 50).isEmpty());
        var first = SectRules.answer(leaked, Answer.ADMIT, 10).orElseThrow();
        assertEquals(Optional.of(Refusal.SUSPENDED), lesson(first, GOOD, 12));
        assertTrue(lesson(first, GOOD, 13).isEmpty());
        var again = SectRules.answer(SectRules.leaked(first, 200).orElseThrow(), Answer.ADMIT, 20).orElseThrow();
        assertEquals(Optional.of(Refusal.BARRED), lesson(again, GOOD, 30));
        var left = SectRules.leave(again, HALL, 30).orElseThrow();
        assertEquals(Optional.of(Refusal.BARRED), SectRules.admission(left, GOOD, false, 100));
    }

    @Test
    public void lostWorksOnceAndDenyingMustBeAnsweredInPerson() {
        var once = SectRules.answer(SectRules.leaked(member(), 1).orElseThrow(), Answer.LOST, 0).orElseThrow();
        assertEquals(0, once.getLeaks());
        assertTrue(lesson(once, GOOD, 0).isEmpty());
        var twice = SectRules.answer(SectRules.leaked(once, 1).orElseThrow(), Answer.LOST, 5).orElseThrow();
        assertEquals(1, twice.getLeaks());
        assertEquals(Optional.of(Refusal.MUST_ANSWER), lesson(twice, GOOD, 50));
        var owned = SectRules.own(twice, 50).orElseThrow();
        assertEquals(Optional.of(Refusal.SUSPENDED), lesson(owned, GOOD, 52));
        assertTrue(lesson(owned, GOOD, 53).isEmpty());
        assertTrue(SectRules.answer(owned, Answer.ADMIT, 53).isEmpty());
    }
}
