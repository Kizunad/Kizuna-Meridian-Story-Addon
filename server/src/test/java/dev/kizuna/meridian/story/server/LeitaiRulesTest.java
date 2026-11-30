package dev.kizuna.meridian.story.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.kizuna.meridian.story.server.LeitaiRules.Chance;
import org.junit.Test;

public class LeitaiRulesTest {
    private static final long SEED = 20261129L;
    private static final int VILLAGES = 3000;
    private static final int THIRD_LOW = 900;
    private static final int THIRD_HIGH = 1100;

    private static int chosen(long seed, Chance chance) {
        int count = 0;
        for (long village = 0; village < VILLAGES; village++) {
            if (LeitaiRules.chosen(seed, village, chance)) {
                count++;
            }
        }
        return count;
    }

    @Test
    public void zeroNeverAndOneAlways() {
        assertEquals(0, chosen(SEED, new Chance(0, 3)));
        assertEquals(VILLAGES, chosen(SEED, new Chance(1, 1)));
        assertEquals(VILLAGES, chosen(SEED, new Chance(3, 3)));
    }

    @Test
    public void defaultPicksAboutOneVillageInThree() {
        int count = chosen(SEED, LeitaiRules.DEFAULT);
        assertTrue("三千座村子里选中 " + count, count > THIRD_LOW && count < THIRD_HIGH);
    }

    @Test
    public void sameVillageKeepsItsDraw() {
        for (long village = 0; village < VILLAGES; village++) {
            assertEquals(LeitaiRules.chosen(SEED, village, LeitaiRules.DEFAULT),
                    LeitaiRules.chosen(SEED, village, LeitaiRules.DEFAULT));
        }
        assertFalse("换了世界种子，选中的村子应当不同", sameSet(SEED, SEED + 1));
    }

    private static boolean sameSet(long first, long second) {
        for (long village = 0; village < VILLAGES; village++) {
            if (LeitaiRules.chosen(first, village, LeitaiRules.DEFAULT)
                    != LeitaiRules.chosen(second, village, LeitaiRules.DEFAULT)) {
                return false;
            }
        }
        return true;
    }

    @Test
    public void chanceOutsideZeroToOneIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Chance(4, 3));
        assertThrows(IllegalArgumentException.class, () -> new Chance(-1, 3));
        assertThrows(IllegalArgumentException.class, () -> new Chance(1, 0));
    }
}
