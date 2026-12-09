package dev.kizuna.meridian.story.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class GraveScabbardRulesTest {
    /** 旧剑最大耐久：铁剑的四分之三。 */
    private static final int SWORD_MAX = 187;
    private static final GraveScabbardRules RULES = GraveScabbardRules.defaults();

    @Test
    public void shippedConfigMatchesUserDecision() throws IOException {
        // 用户 12-07 定的数：三成血触发、15 秒、爆发 +25%、恢复 +50%、回三成耐力、一个在线日冷却、每次五分之一耐久。
        try (InputStream in = GraveScabbardRules.class.getResourceAsStream("/" + GraveScabbardRules.FILE_NAME)) {
            var shipped = GraveScabbardRules.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            assertEquals(300, shipped.durationTicks());
            assertEquals(15_000, shipped.durationMillis());
            assertEquals(1.25, shipped.burstPeak(), 1e-9);
            assertEquals(1.5, shipped.recoveryPeak(), 1e-9);
            assertEquals(0.30, shipped.staminaRestoreRatio(), 1e-9);
            assertEquals(0.25, shipped.sharpenBase(), 1e-9);
            assertTrue(shipped.lowHealth(6, 20));
            assertFalse(shipped.lowHealth(6.5f, 20));
            assertEquals(38, shipped.durabilityCost(SWORD_MAX));
        }
    }

    @Test
    public void triggerNeedsLowHealthAndRecentExchange() {
        assertFalse(RULES.lowHealth(0, 20));
        assertTrue(RULES.lowHealth(1, 20));
        assertFalse(RULES.lowHealth(10, 20));
        assertTrue(RULES.inCombat(100, 300));
        assertFalse(RULES.inCombat(100, 301));
        assertFalse(RULES.inCombat(-1, 0));
    }

    @Test
    public void cooldownIsOneOnlineDay() {
        assertTrue(RULES.cooled(-1, 0));
        assertFalse(RULES.cooled(1000, 1000 + GraveScabbardRules.DAY_TICKS - 1));
        assertTrue(RULES.cooled(1000, 1000 + GraveScabbardRules.DAY_TICKS));
    }

    @Test
    public void fifthTriggerStopsOnePointShortOfBreaking() {
        // 满耐久的剑每次扣五分之一：前四次照扣，第五次停在剩 1 点（将断），不在触发那一刻断。
        int damage = 0;
        for (int trigger = 1; trigger <= 4; trigger++) {
            damage = RULES.damageAfterTrigger(damage, SWORD_MAX);
            assertEquals(trigger * 38, damage);
        }
        damage = RULES.damageAfterTrigger(damage, SWORD_MAX);
        assertEquals(SWORD_MAX - 1, damage);
        assertEquals(SWORD_MAX - 1, RULES.damageAfterTrigger(SWORD_MAX - 1, SWORD_MAX));
    }

    @Test
    public void crackShowsBelowOneFifthLeft() {
        // 187 × 0.2 = 37.4：剩 38 点不算，剩 37 点出裂口；第四次触发后剩 35 点，第五次之前就看得到。
        assertFalse(RULES.cracked(SWORD_MAX - 38, SWORD_MAX));
        assertTrue(RULES.cracked(SWORD_MAX - 37, SWORD_MAX));
        assertTrue(RULES.cracked(4 * 38, SWORD_MAX));
        assertFalse(RULES.cracked(0, 0));
    }

    @Test
    public void reliefIsCapacityShareCappedByCurrentFatigue() {
        assertEquals(30, RULES.fatigueRelief(80, 100), 1e-9);
        assertEquals(12, RULES.fatigueRelief(12, 100), 1e-9);
        assertEquals(0, RULES.fatigueRelief(-3, 100), 1e-9);
    }

    @Test
    public void rejectsMissingOrOutOfRangeValues() {
        assertThrows(IllegalArgumentException.class, () -> GraveScabbardRules.parse("trigger_health_ratio = 0.3\n"));
        String bad = """
                trigger_health_ratio = 0.3
                combat_window_seconds = 10
                duration_seconds = 15
                burst_peak = 0.5
                recovery_peak = 1.5
                stamina_restore_ratio = 0.3
                cooldown_days = 1
                durability_cost_ratio = 0.2
                crack_ratio = 0.2
                sharpen_base = 0.25
                """;
        assertThrows(IllegalArgumentException.class, () -> GraveScabbardRules.parse(bad));
    }
}
