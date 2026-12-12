package dev.kizuna.meridian.story.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import dev.kizuna.meridian.story.server.BoardRules.Kind;
import dev.kizuna.meridian.story.server.RumorRules.Renown;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import org.junit.Test;

public class BoardRulesTest {
    private static final long SEED = 20261211L;

    private static Kind kind(int praise, int blame, Band band) {
        return BoardRules.notice(new Renown(true, praise, blame, band), SEED).orElseThrow().kind();
    }

    @Test
    public void nobodyWithoutFameIsPosted() {
        assertTrue(BoardRules.notice(new Renown(false, 0, 0, Band.NEUTRAL), SEED).isEmpty());
        assertTrue(BoardRules.notice(new Renown(true, 10, 0, Band.NEUTRAL), SEED).isEmpty());
        assertTrue(BoardRules.notice(new Renown(true, 40, 0, Band.NEUTRAL), SEED).isEmpty());
    }

    @Test
    public void everyBandHasItsOwnKind() {
        assertEquals(Kind.INVITE, kind(80, 0, Band.CHIVALROUS));
        assertEquals(Kind.COMMEND, kind(30, 0, Band.UPRIGHT));
        assertEquals(Kind.DISPUTED, kind(60, 60, Band.NEUTRAL));
        assertEquals(Kind.WARNING, kind(0, 30, Band.CROOKED));
        assertEquals(Kind.BOUNTY, kind(0, 90, Band.RUTHLESS));
    }

    @Test
    public void wordsAreTheOnesTheJianghuReallySays() {
        for (long seed = 0; seed < 50; seed++) {
            var bad = BoardRules.notice(new Renown(true, 20, 120, Band.RUTHLESS), seed).orElseThrow();
            assertEquals(2, bad.words().size());
            assertTrue(bad.toString(), RumorRules.BLAME.containsAll(bad.words()));
            var mixed = BoardRules.notice(new Renown(true, 60, 60, Band.NEUTRAL), seed).orElseThrow();
            assertTrue(mixed.toString(), RumorRules.PRAISE.contains(mixed.words().getFirst()));
            assertTrue(mixed.toString(), RumorRules.BLAME.contains(mixed.words().getLast()));
            assertTrue(bad.variant() >= 1 && bad.variant() <= BoardRules.VARIANTS);
            assertEquals(bad, BoardRules.notice(new Renown(true, 20, 120, Band.RUTHLESS), seed).orElseThrow());
        }
        assertEquals(1, BoardRules.notice(new Renown(true, 20, 0, Band.UPRIGHT), SEED).orElseThrow().words().size());
    }
}
