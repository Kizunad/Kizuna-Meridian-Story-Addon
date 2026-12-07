package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.server.MerchantStanding.Leaning;
import dev.kizuna.meridian.story.server.MerchantStanding.Reputation;
import dev.kizuna.meridian.story.server.MerchantStanding.Tone;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.util.OptionalInt;
import org.junit.Test;
import static org.junit.Assert.*;

public final class MerchantStandingTest {
    /** 五段各取一个代表值：侠义、偏正、中立、偏邪、邪极。 */
    private static final int CHIVALROUS = 80;
    private static final int UPRIGHT = 30;
    private static final int NEUTRAL = 0;
    private static final int CROOKED = -40;
    private static final int RUTHLESS = -90;
    private static final int BASE = 100;

    private static MerchantStanding.Verdict judge(Leaning leaning, int morality) {
        return MerchantStanding.judge(leaning, Reputation.of(morality));
    }

    @Test
    public void uprightShopDiscountsTheChivalrousAndTurnsAwayTheRuthless() {
        var hero = judge(Leaning.UPRIGHT, CHIVALROUS);
        assertTrue(hero.serves());
        assertEquals(Tone.KINDRED, hero.tone());
        assertEquals(80, hero.ask(BASE));
        assertEquals(90, judge(Leaning.UPRIGHT, UPRIGHT).ask(BASE));
        assertEquals(BASE, judge(Leaning.UPRIGHT, NEUTRAL).ask(BASE));
        assertEquals(130, judge(Leaning.UPRIGHT, CROOKED).ask(BASE));
        var villain = judge(Leaning.UPRIGHT, RUTHLESS);
        assertFalse(villain.serves());
        assertEquals(Tone.REFUSE, villain.tone());
        assertThrows(IllegalStateException.class, () -> villain.ask(BASE));
    }

    @Test
    public void crookedShopIsTheMirror() {
        assertFalse(judge(Leaning.CROOKED, CHIVALROUS).serves());
        assertEquals(130, judge(Leaning.CROOKED, UPRIGHT).ask(BASE));
        assertEquals(BASE, judge(Leaning.CROOKED, NEUTRAL).ask(BASE));
        assertEquals(90, judge(Leaning.CROOKED, CROOKED).ask(BASE));
        var kin = judge(Leaning.CROOKED, RUTHLESS);
        assertEquals(Tone.KINDRED, kin.tone());
        assertEquals(80, kin.ask(BASE));
    }

    @Test
    public void neutralShopChargesBothExtremesALittleMore() {
        assertEquals(110, judge(Leaning.NEUTRAL, CHIVALROUS).ask(BASE));
        assertEquals(BASE, judge(Leaning.NEUTRAL, UPRIGHT).ask(BASE));
        assertEquals(BASE, judge(Leaning.NEUTRAL, NEUTRAL).ask(BASE));
        assertEquals(BASE, judge(Leaning.NEUTRAL, CROOKED).ask(BASE));
        assertEquals(110, judge(Leaning.NEUTRAL, RUTHLESS).ask(BASE));
        for (int morality : new int[] {CHIVALROUS, UPRIGHT, NEUTRAL, CROOKED, RUTHLESS}) {
            assertTrue("中立商人不该拒绝任何人", judge(Leaning.NEUTRAL, morality).serves());
        }
    }

    @Test
    public void bandBoundariesFollowTheLedger() {
        assertEquals(Band.CHIVALROUS, judge(Leaning.UPRIGHT, 60).band());
        assertEquals(Band.UPRIGHT, judge(Leaning.UPRIGHT, 59).band());
        assertEquals(Band.CROOKED, judge(Leaning.UPRIGHT, -59).band());
        assertFalse(judge(Leaning.UPRIGHT, -60).serves());
        assertFalse(judge(Leaning.UPRIGHT, -1000).serves());
        assertFalse(judge(Leaning.CROOKED, 1000).serves());
    }

    @Test
    public void gossipAndAffinityMultiplyAndStayClamped() {
        var liked = new Reputation(NEUTRAL, OptionalInt.of(100), OptionalInt.empty());
        assertEquals(850, MerchantStanding.judge(Leaning.NEUTRAL, liked).permille());
        var hated = new Reputation(NEUTRAL, OptionalInt.of(-500), OptionalInt.empty());
        assertEquals(1150, MerchantStanding.judge(Leaning.NEUTRAL, hated).permille());
        var friend = new Reputation(NEUTRAL, OptionalInt.empty(), OptionalInt.of(50));
        assertEquals(900, MerchantStanding.judge(Leaning.NEUTRAL, friend).permille());
        // 侠义 0.8 × 口碑 0.85 × 好感 0.8 = 0.544，夹到下限 0.6。
        var best = new Reputation(CHIVALROUS, OptionalInt.of(100), OptionalInt.of(100));
        assertEquals(MerchantStanding.FLOOR, MerchantStanding.judge(Leaning.UPRIGHT, best).permille());
        // 偏邪 1.3 × 1.15 × 1.2 = 1.794，夹到上限 1.6。
        var worst = new Reputation(CROOKED, OptionalInt.of(-100), OptionalInt.of(-100));
        assertEquals(MerchantStanding.CEILING, MerchantStanding.judge(Leaning.UPRIGHT, worst).permille());
        // 口碑救不回拒绝。
        var refused = new Reputation(RUTHLESS, OptionalInt.of(100), OptionalInt.of(100));
        assertFalse(MerchantStanding.judge(Leaning.UPRIGHT, refused).serves());
    }

    @Test
    public void bidRewardsTheWelcomeSeller() {
        assertEquals(125, judge(Leaning.UPRIGHT, CHIVALROUS).bid(BASE));
        assertEquals(BASE, judge(Leaning.UPRIGHT, NEUTRAL).bid(BASE));
        assertEquals(76, judge(Leaning.UPRIGHT, CROOKED).bid(BASE));
        assertEquals(1, judge(Leaning.UPRIGHT, CROOKED).bid(1));
        assertEquals(1, judge(Leaning.UPRIGHT, CHIVALROUS).ask(1));
    }

    @Test
    public void leaningKeysRoundTrip() {
        for (var leaning : Leaning.values()) {
            assertEquals(leaning, Leaning.of(leaning.key).orElseThrow());
        }
        assertTrue(Leaning.of("saintly").isEmpty());
    }
}
