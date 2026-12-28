package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RiverTread;
import java.util.Optional;
import java.util.Set;
import org.junit.Test;

import static org.junit.Assert.*;

/** 踏江残页：浪随腿力变大变小、越走越弱；残页缺哪页出哪页、不重复出。 */
public final class RiverTreadRulesTest {
    private static final String ONE = RiverPageRules.PAGES.getFirst();
    private static final String TWO = RiverPageRules.PAGES.getLast();
    private static final double EPSILON = 1e-9;

    @Test
    public void strongerLegsPushTheWaveFartherAndHarder() {
        assertTrue(RiverWaveRules.reach(9, 1.5) > RiverWaveRules.reach(9, 0.6));
        assertTrue(RiverWaveRules.boat(1.5, 1, 0) > RiverWaveRules.boat(0.6, 1, 0));
        assertTrue("坐了人的船该更难推", RiverWaveRules.boat(1, 1, 2) < RiverWaveRules.boat(1, 1, 0));
    }

    @Test
    public void theWaveWeakensButNeverStrengthens() {
        assertEquals(1, RiverWaveRules.strength(0, 9), EPSILON);
        assertTrue(RiverWaveRules.strength(9, 9) < RiverWaveRules.strength(4, 9));
        assertEquals(RiverWaveRules.strength(9, 9), RiverWaveRules.strength(20, 9), EPSILON);
        assertTrue(RiverWaveRules.topples(2, 9));
        assertFalse(RiverWaveRules.topples(6, 9));
    }

    @Test
    public void missingPagesComeInOrderAndNeverTwice() {
        var fresh = RiverTread.getDefaultInstance();
        assertEquals(Optional.of(ONE), RiverPageRules.next(fresh, Set.of(), 0));
        var gave = RiverPageRules.given(fresh, ONE, 100);
        assertEquals("第一页在身上，该出第二页", Optional.of(TWO), RiverPageRules.next(gave, Set.of(ONE), 100));
        assertEquals("刚给过的一页不该马上再出", Optional.of(TWO), RiverPageRules.next(gave, Set.of(), 100));
        assertEquals(Optional.empty(), RiverPageRules.next(gave, Set.of(ONE, TWO), 100));
        assertEquals("先捡到第二页的人缺第一页", Optional.of(ONE), RiverPageRules.next(fresh, Set.of(TWO), 0));
    }

    @Test
    public void aPageLostLongEnoughComesBack() {
        var gave = RiverPageRules.given(RiverTread.getDefaultInstance(), ONE, 100);
        long later = 100 + RiverPageRules.LOST_AFTER;
        assertEquals(Optional.of(TWO), RiverPageRules.next(gave, Set.of(), later - 1));
        assertEquals(Optional.of(ONE), RiverPageRules.next(gave, Set.of(), later));
    }
}
