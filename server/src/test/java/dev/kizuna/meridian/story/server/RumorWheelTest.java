package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.server.RumorRules.Renown;
import dev.kizuna.meridian.story.server.RumorRules.Side;
import dev.kizuna.meridian.story.server.RumorRules.Word;
import dev.kizuna.meridian.story.server.RumorWheel.Layout;
import dev.kizuna.meridian.story.server.RumorWheel.Weight;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public final class RumorWheelTest {
    /** 江湖窗缺省大小里留给轮盘的地方，和拉大以后的。 */
    private static final int SMALL_W = 200;
    private static final int SMALL_H = 84;
    private static final int LARGE_W = 250;
    private static final int LARGE_H = 150;
    private static final int LINE = 9;
    private static final int HAN = 9;
    private static final int SEEDS = 200;

    private static Layout small(List<Word> words) {
        return RumorWheel.lay(words, SMALL_W, SMALL_H, 38, 2.0, word -> 2 * HAN, LINE);
    }

    private static Layout large(List<Word> words) {
        return RumorWheel.lay(words, LARGE_W, LARGE_H, 56, 1.55, word -> 2 * HAN, LINE);
    }

    private static List<Word> words(int praise, int blame, Band band, long seed) {
        return RumorRules.words(new Renown(true, praise, blame, band), seed);
    }

    private static void sound(Layout layout, int width, int height) {
        for (var spoke : layout.spokes()) {
            assertTrue("词出了边 " + spoke, spoke.x() >= 0 && spoke.y() >= 0 && spoke.x() + spoke.width() <= width
                    && spoke.y() + spoke.height() <= height);
            double nearX = Math.clamp(layout.centerX(), spoke.x(), spoke.x() + spoke.width());
            double nearY = Math.clamp(layout.centerY(), spoke.y(), spoke.y() + spoke.height());
            assertTrue("词压在画上 " + spoke, Math.hypot(nearX - layout.centerX(), nearY - layout.centerY())
                    >= layout.disc() / 2.0);
            for (var other : layout.spokes()) {
                assertTrue("两个词叠在一起 " + spoke + other, spoke == other || !spoke.overlaps(other));
            }
        }
    }

    @Test
    public void wordsNeverOverlapLeaveTheBoxOrCoverThePicture() {
        for (long seed = 0; seed < SEEDS; seed++) {
            for (int praise = 0; praise <= 120; praise += 20) {
                for (int blame = 0; blame <= 120; blame += 20) {
                    var words = words(praise, blame, Band.NEUTRAL, seed);
                    var small = small(words);
                    sound(small, SMALL_W, SMALL_H);
                    assertEquals(words.size(), small.spokes().size() + small.dropped().size());
                    sound(large(words), LARGE_W, LARGE_H);
                }
            }
        }
    }

    @Test
    public void oneSidedFameFitsTheSmallWindowAndBothSidesFitTheLargeOne() {
        assertEquals("只有好名声时小窗该摆得下六个词", List.of(), small(words(120, 0, Band.CHIVALROUS, 5)).dropped());
        assertEquals("只有恶名时小窗该摆得下六个词", List.of(), small(words(0, 120, Band.RUTHLESS, 5)).dropped());
        assertEquals("拉大以后十二个词都该摆得下", List.of(), large(words(120, 120, Band.NEUTRAL, 5)).dropped());
    }

    @Test
    public void praiseGoesUpBlameGoesDownAndNeutralToTheSides() {
        var mixed = large(words(120, 120, Band.NEUTRAL, 9));
        for (var spoke : mixed.spokes()) {
            boolean above = spoke.centerY() < mixed.centerY();
            assertEquals(spoke.toString(), spoke.word().side() == Side.PRAISE, above);
        }
        var quiet = small(words(8, 6, Band.NEUTRAL, 9));
        assertEquals(2, quiet.spokes().size());
        for (var spoke : quiet.spokes()) {
            assertEquals(Weight.FAINT, spoke.weight());
            assertTrue("中性词该在左右两侧", Math.abs(spoke.centerX() - quiet.centerX()) > quiet.disc() / 2.0);
        }
    }

    @Test
    public void heavyWordsAreBiggerAndCloserAndTheLastOfManyIsFaint() {
        var layout = large(words(120, 0, Band.CHIVALROUS, 3));
        assertEquals(2, layout.spokes().stream().filter(spoke -> spoke.weight() == Weight.HEAVY).count());
        assertEquals(1, layout.spokes().stream().filter(spoke -> spoke.weight() == Weight.FAINT).count());
        assertEquals("重词先摆，抢靠里的位置", Weight.HEAVY, layout.spokes().getFirst().weight());
        assertEquals(LINE * RumorWheel.HEAVY_SCALE, layout.spokes().getFirst().height(), 1e-6);
        assertTrue(large(words(40, 0, Band.UPRIGHT, 3)).spokes().stream()
                .allMatch(spoke -> spoke.weight() == Weight.PLAIN));
    }

    @Test
    public void aWindowTooSmallDropsWordsInsteadOfCrowding() {
        var words = words(120, 120, Band.NEUTRAL, 1);
        var tiny = RumorWheel.lay(words, 80, 40, 38, 2.0, word -> 2 * HAN, LINE);
        sound(tiny, 80, 40);
        assertFalse(tiny.dropped().isEmpty());
    }
}
