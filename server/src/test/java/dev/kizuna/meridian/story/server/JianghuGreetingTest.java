package dev.kizuna.meridian.story.server;

import static org.junit.Assert.assertEquals;

import dev.kizuna.meridian.story.server.JianghuGreeting.Line;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.junit.Test;

public class JianghuGreetingTest {
    private static final Set<Line> ALL = EnumSet.allOf(Line.class);

    @Test
    public void aStrangerOnAnOrdinaryDayHearsNothingExtra() {
        assertEquals(Optional.empty(), JianghuGreeting.pick(false, 0, false, false, false, ALL));
        assertEquals("差一点不算有好感", Optional.empty(), JianghuGreeting.pick(false, 4, false, false, false, ALL));
        assertEquals("差一点不算有疙瘩", Optional.empty(), JianghuGreeting.pick(false, -4, false, false, false, ALL));
    }

    @Test
    public void theAccountWithThisPlayerComesBeforeHisOwnMood() {
        // 结了仇的人不管他在养伤还是新学了一式，听到的都是结仇那句；有疙瘩的同理。
        assertEquals(Optional.of(Line.GRUDGE), JianghuGreeting.pick(true, -40, true, true, true, ALL));
        assertEquals(Optional.of(Line.COLD), JianghuGreeting.pick(false, -5, true, true, true, ALL));
        assertEquals(Optional.of(Line.COLD), JianghuGreeting.pick(false, -20, false, false, false, ALL));
    }

    @Test
    public void moodsComeInOrderAndGoodwillIsSaidOnlyOnAQuietDay() {
        assertEquals(Optional.of(Line.RESTING), JianghuGreeting.pick(false, 5, true, true, true, ALL));
        assertEquals(Optional.of(Line.SPURRED), JianghuGreeting.pick(false, 5, false, true, true, ALL));
        assertEquals(Optional.of(Line.GROWN), JianghuGreeting.pick(false, 5, false, false, true, ALL));
        assertEquals(Optional.of(Line.WARM), JianghuGreeting.pick(false, 5, false, false, false, ALL));
        assertEquals(Optional.of(Line.WARM), JianghuGreeting.pick(false, 13, false, false, false, ALL));
    }

    @Test
    public void aLineThisPersonDoesNotHaveFallsThroughToTheNext() {
        // 账房没有「有疙瘩」和「有长进」两句：轮到时往后找，后面也没有就不说。
        Set<Line> clerk = EnumSet.of(Line.GRUDGE, Line.RESTING, Line.SPURRED, Line.WARM);

        assertEquals(Optional.of(Line.SPURRED), JianghuGreeting.pick(false, -20, false, true, true, clerk));
        assertEquals(Optional.empty(), JianghuGreeting.pick(false, -20, false, false, true, clerk));
        assertEquals(Optional.of(Line.GRUDGE), JianghuGreeting.pick(true, -40, false, false, false, clerk));
    }
}
