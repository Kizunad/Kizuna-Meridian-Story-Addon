package dev.kizuna.meridian.story.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameRecord;
import org.junit.Test;

public final class RealmTalkTest {
    private static final long DAY = FameRules.DAY;
    private static final long NOW = 5 * DAY;

    @Test
    public void onlyARiseIsTalkedAbout() {
        var none = FameRecord.getDefaultInstance();
        assertSame("读不到境界不记", none, RealmTalk.seen(none, 0, NOW));
        var first = RealmTalk.seen(none, 1, NOW);
        assertFalse("头一回只记底", RealmTalk.broke(none, first));
        assertSame(first, RealmTalk.seen(first, 1, NOW + 1));
        var risen = RealmTalk.seen(first, 2, NOW);
        assertTrue(RealmTalk.broke(first, risen));
        var fallen = RealmTalk.seen(risen, 1, NOW + DAY);
        assertFalse("跌了不算破境", RealmTalk.broke(risen, fallen));
        assertEquals(1, fallen.getRealm());
    }

    @Test
    public void talkStartsNextDayAndDiesDown() {
        assertFalse(RealmTalk.talked(FameRecord.getDefaultInstance(), 3 * DAY));
        var risen = RealmTalk.seen(FameRecord.newBuilder().setRealm(1).build(), 2, NOW);
        assertFalse(RealmTalk.talked(risen, NOW + DAY - 1));
        assertTrue(RealmTalk.talked(risen, NOW + DAY));
        assertTrue(RealmTalk.talked(risen, NOW + 8 * DAY - 1));
        assertFalse(RealmTalk.talked(risen, NOW + 8 * DAY));
    }
}
