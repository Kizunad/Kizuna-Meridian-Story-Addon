package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Bequest;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Roadside;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import org.junit.Test;
import static org.junit.Assert.*;

public final class RoadsideRulesTest {
    private static final long SEED = 20261126L;
    private static final int CASES = 3000;
    private static final long DAY = 24_000;

    @Test
    public void fixedSeedCoversBothSidesNearTwoThirds() {
        int good = 0;
        for (long number = 1; number <= CASES; number++) {
            int roll = RoadsideRules.roll(SEED, number);
            assertEquals("同一场次重算换了签", roll, RoadsideRules.roll(SEED, number));
            if (RoadsideRules.good(roll)) {
                good++;
            }
        }
        assertTrue("好签偏离三分之二：" + good, Math.abs(good - CASES * 2 / 3) < CASES / 20);
        assertTrue(RoadsideRules.good(RoadsideRules.GOOD - 1) && !RoadsideRules.good(RoadsideRules.GOOD));
    }

    @Test
    public void inheritanceHappensOnceInALife() {
        // 受过功、送过佩、卖了佩、杀了老人都算了过；推辞和错过的还能再遇；别的案子不算。
        assertFalse(RoadsideRules.inherited(Roadside.getDefaultInstance()));
        assertFalse(RoadsideRules.inherited(ended(Bequest.newBuilder().setGate(1).setSerial(1))));
        assertFalse(RoadsideRules.inherited(Roadside.newBuilder()
                .putMountainHistory("x", RoadsideCase.newBuilder().setKind("other").build()).build()));
        assertTrue(RoadsideRules.inherited(ended(Bequest.newBuilder().setCreditedQi(1))));
        assertTrue(RoadsideRules.inherited(ended(Bequest.newBuilder().setDelivered(true))));
        assertTrue(RoadsideRules.inherited(ended(Bequest.newBuilder().setSold(true))));
        assertTrue(RoadsideRules.inherited(ended(Bequest.newBuilder().setElderSlain(true))));
    }

    private static Roadside ended(Bequest.Builder terms) {
        return Roadside.newBuilder().putMountainHistory("elder",
                RoadsideCase.newBuilder().setKind("bequest").setBequest(terms).build()).build();
    }

    @Test
    public void openingDrawIsStablePerTileAndInquiryWaitsThreeToFiveDays() {
        int opened = 0;
        for (long tile = 0; tile < CASES; tile++) {
            assertEquals(RoadsideRules.opens(SEED, tile), RoadsideRules.opens(SEED, tile));
            if (RoadsideRules.opens(SEED, tile)) {
                opened++;
            }
        }
        assertTrue("开场率偏离两成：" + opened, Math.abs(opened - CASES / 5) < CASES / 20);
        for (int roll = 0; roll < RoadsideRules.PERCENT; roll++) {
            long delay = RoadsideRules.inquiryDelay(roll, DAY);
            assertTrue(delay >= 3 * DAY && delay <= 5 * DAY);
        }
    }
}
