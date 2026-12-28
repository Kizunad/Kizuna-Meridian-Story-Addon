package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameRecord;

/** 破境怎么传开（G-081）：记下哪一刻破的境，隔一个在线日有人说起，说上七个在线日。只算数，不碰世界。 */
public final class RealmTalk {
    static final long HEARD = FameRules.DAY;
    static final long STALE = 8 * FameRules.DAY;

    private RealmTalk() { }

    /** 看见本人此刻的境界：头一回只记底，升了记下这一刻，跌了只改底。没有变化时原样返回。 */
    public static FameRecord seen(FameRecord record, int realm, long now) {
        if (realm <= 0 || record.getRealm() == realm) {
            return record;
        }
        var next = record.toBuilder().setRealm(realm);
        if (record.getRealm() > 0 && realm > record.getRealm()) {
            next.setRealmAt(Math.max(1, now));
        }
        return next.build();
    }

    /** 这一回看是不是刚破了境。 */
    public static boolean broke(FameRecord before, FameRecord after) {
        return after.getRealmAt() != before.getRealmAt();
    }

    /** 这几日外头是不是正说起他破了境。 */
    public static boolean talked(FameRecord record, long now) {
        long since = now - record.getRealmAt();
        return record.getRealmAt() > 0 && since >= HEARD && since < STALE;
    }
}
