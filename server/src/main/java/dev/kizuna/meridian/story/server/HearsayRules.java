package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 坏事怎么传出去（G-026）：杀人、抢人那几笔当场照记品德，外人要等传开了才知道。有活口看见的隔一两天传开；
 * 没人看见、但出在村镇里的，过几天尸首被人发现也会传开；荒野里没人看见的一直没人知道。
 * 传开以前看见的人都死了，就当没人看见。遮着脸做的（G-059），传出去的只是「一个蒙面人」，不落到本人头上。别的账、老账一律当场就算传开。只算数，不碰世界。
 */
public final class HearsayRules {
    static final int TOLD_MIN_DAYS = 1;
    static final int TOLD_MAX_DAYS = 2;
    static final int FOUND_MIN_DAYS = 3;
    static final int FOUND_MAX_DAYS = 4;
    /** 卷抢到手、没人追查的那一种收场；被人看见的那种（fallen.marked）门人已经在追查，一定传开。 */
    private static final Set<String> ROBBED = Set.of("fallen.wrested");
    private static final String MARKED = "fallen.marked";

    private HearsayRules() { }

    /** 动手那一刻的旁人：看见的都有谁（UUID），是不是在村镇里，本人是不是遮着脸又没让人认出来。 */
    public record Sight(List<String> witnesses, boolean settled, boolean masked) {
        public Sight {
            witnesses = List.copyOf(witnesses);
        }

        public Sight(List<String> witnesses, boolean settled) {
            this(witnesses, settled, false);
        }
    }

    /** 这一笔要看有没有人看见：杀人，抢伤者。 */
    static boolean covert(String reason) {
        String act = reason.substring(reason.lastIndexOf('.') + 1);
        return act.startsWith("slain") || act.equals("killed") || ROBBED.contains(reason) || reason.equals(MARKED);
    }

    /** 有没有新记上、要看旁人的账；没有就不用去看四周。 */
    public static boolean pending(WuxiaJourney before, WuxiaJourney after) {
        return after.getLedgerCount() > before.getLedgerCount() && after.getLedgerMap().entrySet().stream()
                .anyMatch(entry -> fresh(before, entry));
    }

    private static boolean fresh(WuxiaJourney before, Map.Entry<String, WuxiaEntry> entry) {
        return entry.getValue().getDelta() < 0 && covert(entry.getValue().getReason())
                && !before.containsLedger(entry.getKey());
    }

    /** 给新记上的那几笔定下：什么时候传开，还是没人知道。 */
    public static WuxiaJourney judged(WuxiaJourney before, WuxiaJourney after, Sight sight, long now, long seed) {
        var next = after.toBuilder();
        for (var entry : after.getLedgerMap().entrySet()) {
            if (fresh(before, entry)) {
                next.putLedger(entry.getKey(), judged(entry.getKey(), entry.getValue(), sight, now, seed));
            }
        }
        return next.build();
    }

    private static WuxiaEntry judged(String key, WuxiaEntry entry, Sight sight, long now, long seed) {
        var random = FameRules.random(seed, key.hashCode());
        long told = now + days(TOLD_MIN_DAYS + random.nextInt(TOLD_MAX_DAYS - TOLD_MIN_DAYS + 1));
        long found = now + days(FOUND_MIN_DAYS + random.nextInt(FOUND_MAX_DAYS - FOUND_MIN_DAYS + 1));
        if (entry.getReason().equals(MARKED)) {
            return entry.toBuilder().setSpreadAt(told).build();
        }
        // 遮着脸的，尸首被发现了也说不出是谁。
        var next = entry.toBuilder().addAllWitnesses(sight.witnesses()).setMasked(sight.masked())
                .setFoundAt(sight.settled() && !sight.masked() ? found : 0);
        return sight.witnesses().isEmpty() ? unseen(next) : next.setSpreadAt(told).build();
    }

    private static WuxiaEntry unseen(WuxiaEntry.Builder entry) {
        return entry.setSpreadAt(entry.getFoundAt()).setSecret(entry.getFoundAt() == 0).build();
    }

    /** 有人死了：还没传开的那几笔里，看见的人都没了就当没人看见。没有变化时原样返回。 */
    public static WuxiaJourney silenced(WuxiaJourney journey, String dead, long now) {
        var changed = new HashMap<String, WuxiaEntry>();
        journey.getLedgerMap().forEach((key, entry) -> {
            if (entry.getSpreadAt() > now && entry.getWitnessesList().contains(dead)) {
                var left = entry.getWitnessesList().stream().filter(witness -> !witness.equals(dead)).toList();
                var next = entry.toBuilder().clearWitnesses().addAllWitnesses(left);
                changed.put(key, left.isEmpty() ? unseen(next) : next.build());
            }
        });
        return changed.isEmpty() ? journey : journey.toBuilder().putAllLedger(changed).build();
    }

    /** 遮着脸做下的事还没传开，当着看见的人露了脸：认出来了，照常传开。没有变化时原样返回。 */
    public static WuxiaJourney unmasked(WuxiaJourney journey, Set<String> onlookers, long now) {
        var changed = new HashMap<String, WuxiaEntry>();
        journey.getLedgerMap().forEach((key, entry) -> {
            if (entry.getMasked() && entry.getSpreadAt() > now) {
                var knowing = entry.getWitnessesList().stream().filter(onlookers::contains).toList();
                if (!knowing.isEmpty()) {
                    changed.put(key, entry.toBuilder().clearMasked().clearWitnesses().addAllWitnesses(knowing).build());
                }
            }
        });
        return changed.isEmpty() ? journey : journey.toBuilder().putAllLedger(changed).build();
    }

    /** 外头正说起的「一个蒙面人」做的最近一件事，缘由键；说的人不知道是他。没有为空。 */
    public static Optional<String> maskedTale(WuxiaJourney journey, long now) {
        return journey.getLedgerMap().values().stream()
                .filter(entry -> entry.getMasked() && !entry.getSecret() && entry.getSpreadAt() <= now)
                .max(Comparator.comparingLong(WuxiaEntry::getAt).thenComparing(WuxiaEntry::getReason))
                .map(WuxiaEntry::getReason);
    }

    /** 到了日子的几笔传开：以后当老账看。没有变化时原样返回。 */
    public static WuxiaJourney spread(WuxiaJourney journey, long now) {
        var changed = new HashMap<String, WuxiaEntry>();
        journey.getLedgerMap().forEach((key, entry) -> {
            if (entry.getSpreadAt() > 0 && entry.getSpreadAt() <= now) {
                changed.put(key, entry.toBuilder().clearSpreadAt().clearWitnesses().clearFoundAt().build());
            }
        });
        return changed.isEmpty() ? journey : journey.toBuilder().putAllLedger(changed).build();
    }

    /** 不知道此刻是哪一刻时用（客户端）：还没划成老账的都当没传开。 */
    public static WuxiaJourney known(WuxiaJourney journey) {
        return known(journey, 0);
    }

    /** 记这一笔时该告诉本人的话：没有要说的为空。 */
    public static Optional<String> notice(WuxiaJourney before, WuxiaJourney after) {
        return after.getLedgerMap().entrySet().stream().filter(entry -> fresh(before, entry))
                .map(Map.Entry::getValue).map(entry -> {
                    if (entry.getSecret()) {
                        return "unseen";
                    }
                    if (entry.getMasked()) {
                        return "masked";
                    }
                    return entry.getWitnessesCount() > 0 || entry.getFoundAt() == 0 ? "seen" : "body";
                }).findFirst();
    }

    /** 这一笔已经当老账看、外人都知道是他：不瞒着、不遮脸、也不等日子。 */
    public static boolean out(WuxiaEntry entry) {
        return known(entry, 0);
    }

    static boolean known(WuxiaEntry entry, long now) {
        return !entry.getSecret() && !entry.getMasked() && entry.getSpreadAt() <= now;
    }

    /** 外人眼里的这本账：没传开的几笔去掉，品德也按去掉以后算。本人自己看的不走这里。 */
    public static WuxiaJourney known(WuxiaJourney journey, long now) {
        if (journey.getLedgerMap().values().stream().allMatch(entry -> known(entry, now))) {
            return journey;
        }
        var next = journey.toBuilder();
        int hidden = 0;
        for (var entry : journey.getLedgerMap().entrySet()) {
            if (!known(entry.getValue(), now)) {
                hidden += entry.getValue().getDelta();
                next.removeLedger(entry.getKey());
            }
        }
        return next.setMorality(Math.clamp((long) journey.getMorality() - hidden, WuxiaRules.MORALITY_MIN,
                WuxiaRules.MORALITY_MAX)).build();
    }

    private static long days(int days) {
        return days * FameRules.DAY;
    }
}
