package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameRecord;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 苦主：被你害过的人家里来讨说法。直接照品德账上那一案推，不另记事由，老档里的旧案也认。
 * 一案一辈子只来一次；案发三到五个在线日后动身，不看名气。眼下只认抢了路边伤者的书这一种。只做计算。
 */
public final class GrievanceRules {
    /** 会有人上门的几种案子：账上的缘由键。 */
    public static final Set<String> REASONS = Set.of("fallen.wrested", "fallen.marked");
    /** 案发几个在线日后上门：最少、最多。 */
    public static final int MIN_DAYS = 3;
    public static final int MAX_DAYS = 5;
    /** 两案之间、上回半路没来成以后，至少隔这么久。 */
    public static final long GAP = FameRules.DAY;
    /** 苦主那一案入账用的案号前缀。 */
    public static final String KIND = "aggrieved";

    /** 怎么了结的：入账的分、他会不会去请人。 */
    public enum Ending {
        RETURNED("returned", 6, false),
        PAID("paid", 6, false),
        ADMITTED("admitted", 2, false),
        DRIVEN("driven", -4, true),
        SLAIN("slain", -15, true),
        /** 不理他，他自己走了：不入账。 */
        IGNORED("ignored", 0, false),
        /** 不理他，他回去请了人。 */
        SPURNED("spurned", 0, true);

        public final String act;
        public final int delta;
        public final boolean hires;

        Ending(String act, int delta, boolean hires) {
            this.act = act;
            this.delta = delta;
            this.hires = hires;
        }
    }

    private GrievanceRules() { }

    /** 账上这一笔的案号：账键是「案号/行为」。 */
    static String caseOf(String ledgerKey) {
        return ledgerKey.substring(0, ledgerKey.lastIndexOf('/'));
    }

    /** 还没了结的案子里最早的一案，不看日子。 */
    public static Optional<String> open(WuxiaJourney journey, FameRecord record) {
        return first(journey, record, Long.MAX_VALUE, 0);
    }

    /** 到了日子、可以上门的一案；案子有几件时先来最早那件。 */
    public static Optional<String> due(WuxiaJourney journey, FameRecord record, long now, long seed) {
        return now < record.getGrievanceAt() ? Optional.empty() : first(journey, record, now, seed);
    }

    private static Optional<String> first(WuxiaJourney journey, FameRecord record, long now, long seed) {
        return journey.getLedgerMap().entrySet().stream()
                .filter(entry -> REASONS.contains(entry.getValue().getReason()))
                .filter(entry -> !record.getGrievancesList().contains(caseOf(entry.getKey())))
                .filter(entry -> now - entry.getValue().getAt() >= delay(caseOf(entry.getKey()), seed))
                .min(Comparator.comparingLong((Map.Entry<String, WuxiaEntry> entry) -> entry.getValue().getAt())
                        .thenComparing(Map.Entry::getKey))
                .map(entry -> caseOf(entry.getKey()));
    }

    static long delay(String caseId, long seed) {
        return (MIN_DAYS + FameRules.random(seed, caseId.hashCode()).nextInt(MAX_DAYS - MIN_DAYS + 1)) * FameRules.DAY;
    }

    /** 他动身了：没了结以前，隔一阵才会再来。 */
    public static FameRecord sent(FameRecord record, long now) {
        return record.toBuilder().setGrievanceAt(now + GAP).build();
    }

    /** 不理他时他走不走得甘心：同一案结果不变，一半机会回去请人。 */
    public static Ending unanswered(String caseId, long seed) {
        return FameRules.random(~seed, caseId.hashCode()).nextBoolean() ? Ending.SPURNED : Ending.IGNORED;
    }

    /** 这一案了结：划掉，照收场决定请不请人。 */
    public static FameRecord settle(FameRecord record, String caseId, Ending ending, long now, long seed) {
        var next = record;
        if (!record.getGrievancesList().contains(caseId)) {
            next = record.toBuilder().addGrievances(caseId).setGrievanceAt(now + GAP).build();
        }
        return ending.hires ? FameRules.hire(next, caseId, now, seed) : next;
    }

    /** 入品德账的一笔；没有分的收场为空。 */
    public static Optional<WuxiaRules.Deed> deed(String caseId, Ending ending) {
        if (ending.delta == 0) {
            return Optional.empty();
        }
        return Optional.of(new WuxiaRules.Deed(KIND + "/" + caseId, ending.act, ending.delta,
                KIND + "." + ending.act, "", true /* quiet */));
    }
}
