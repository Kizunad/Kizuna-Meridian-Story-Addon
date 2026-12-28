package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameRecord;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.NicknameRules.Arm;
import java.util.Map;
import org.junit.Test;

import static org.junit.Assert.*;

public final class NicknameRulesTest {
    private static final long SEED = 5L;

    /** 每一笔 delta 分，逐条给原因。 */
    private static WuxiaJourney journey(int morality, int delta, String... reasons) {
        var builder = WuxiaJourney.newBuilder().setMorality(morality);
        for (int i = 0; i < reasons.length; i++) {
            builder.putLedger("case/" + i, WuxiaEntry.newBuilder().setDelta(delta).setReason(reasons[i]).build());
        }
        return builder.build();
    }

    private static FameRecord armed(Arm arm, int casts) {
        return NicknameRules.practised(FameRecord.getDefaultInstance(), Map.of(arm, casts));
    }

    private static String subject(WuxiaJourney journey, FameRecord record) {
        String key = NicknameRules.nickname(journey, record, SEED).orElseThrow();
        return key.substring(0, key.lastIndexOf('.'));
    }

    @Test
    public void nobodyNamesAStranger() {
        var record = armed(Arm.SABER, 50);
        assertTrue(NicknameRules.nickname(journey(40, 10, "a.b", "a.b", "a.b", "a.b"), record, SEED).isEmpty());
        assertTrue(NicknameRules.nickname(journey(50, 10, "a.b", "a.b", "a.b", "a.b", "a.b"), record, SEED).isPresent());
    }

    @Test
    public void concentratedDeedsNameHimBeforeHisWeapon() {
        var saber = armed(Arm.SABER, 50);
        assertEquals("good.rescue", subject(journey(50, 25, "fallen.rescued", "fallen.escorted"), saber));
        assertEquals("evil.kill", subject(journey(-50, -25, "friend.slain", "bequest.slain_disciple"), saber));
        assertEquals("evil.rob", subject(journey(-50, -25, "fallen.wrested", "fallen.marked"), saber));
        // 一件大事不算一贯如此；两类各半也不算。
        assertEquals("good.saber", subject(journey(50, 50, "fallen.rescued"), saber));
        assertEquals("good.saber", subject(journey(80, 20, "fallen.rescued", "fallen.escorted", "debt.spared",
                "bequest.delivered"), saber));
    }

    @Test
    public void nameFollowsReputationAndWeapon() {
        var saber = armed(Arm.SABER, 50);
        var plain = new String[] {"a.b", "a.b", "a.b"};
        assertEquals("good.saber", subject(journey(30, 20, plain), saber));
        assertEquals("evil.saber", subject(journey(-30, -20, plain), saber));
        assertEquals("mixed.saber", subject(journey(0, 20, plain), saber));
        assertEquals("good.plain", subject(journey(30, 20, plain), armed(Arm.SABER, NicknameRules.CASTS - 1)));
        // 使了很久的刀，换成枪用一阵就改口，不用把旧账追平。
        var veteran = armed(Arm.SABER, 5000);
        int casts = 0;
        while (NicknameRules.arm(veteran).orElseThrow() == Arm.SABER) {
            veteran = NicknameRules.practised(veteran, Map.of(Arm.SPEAR, 10));
            casts += 10;
        }
        assertEquals(Arm.SPEAR, NicknameRules.arm(veteran).orElseThrow());
        assertTrue("换枪以后要出 " + casts + " 招才改口", casts <= NicknameRules.FADE);
    }

    @Test
    public void nameIsStableForAPerson() {
        var journey = journey(30, 20, "a.b", "a.b", "a.b");
        var record = armed(Arm.STAFF, 60);
        assertEquals(NicknameRules.nickname(journey, record, SEED), NicknameRules.nickname(journey, record, SEED));
        assertNotEquals(NicknameRules.nickname(journey, record, 1), NicknameRules.nickname(journey, record, 2));
    }
}
