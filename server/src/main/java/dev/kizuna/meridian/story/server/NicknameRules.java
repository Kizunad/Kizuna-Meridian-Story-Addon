package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameRecord;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.FameRules.Tier;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * 江湖上给人起的外号（G-023）：小有名气以后才有。做过的事集中在一类的照事起，不集中的照常用的兵器起，
 * 兵器也看不出来的给个泛称；好名声、坏名声、说不准的各是一套词。只算数、只给词键，字走语言键。
 */
public final class NicknameRules {
    /** 同一类里备几个词；同一人同一类拿到的总是同一个。 */
    public static final int VARIANTS = 2;
    /** 照事起外号：这一类至少几件，并且占那一边总分的百分之几。 */
    static final int DEEDS = 2;
    static final int SHARE_PERCENT = 60;
    /** 照兵器起外号：最常用的那一样至少出过这么多招。 */
    static final int CASTS = 30;
    /** 出招数攒到这么多就整体减半：换了兵器用一阵，外号就跟着换。 */
    static final int FADE = 200;
    private static final int PERCENT = 100;
    private static final String OPENING_CASE = WuxiaRules.OPENING + "/";

    private NicknameRules() { }

    /** 哪一套词。 */
    public enum Side {
        GOOD("good"), EVIL("evil"), MIXED("mixed");

        final String key;

        Side(String key) {
            this.key = key;
        }

        static Side of(Band band) {
            return switch (band) {
                case CHIVALROUS, UPRIGHT -> GOOD;
                case NEUTRAL -> MIXED;
                case CROOKED, RUTHLESS -> EVIL;
            };
        }
    }

    /** 常用的兵器。 */
    public enum Arm {
        SABER("saber"), SWORD("sword"), SPEAR("spear"), STAFF("staff"), HAMMER("hammer"), AXE("axe"), BOW("bow"),
        FIST("fist");

        public final String key;

        Arm(String key) {
            this.key = key;
        }
    }

    /** 外号照着起的那类事。 */
    enum Theme {
        RESCUE("rescue", true), FAITH("faith", true), KILL("kill", false), ROB("rob", false);

        final String key;
        final boolean good;

        Theme(String key, boolean good) {
            this.key = key;
            this.good = good;
        }

        static Optional<Theme> of(String reason) {
            String act = reason.substring(reason.lastIndexOf('.') + 1);
            return Optional.ofNullable(switch (reason) {
                case "fallen.rescued", "fallen.escorted" -> RESCUE;
                case "escort_cart.returned", "bequest.delivered", "debt.spared", "ferry_fare.refund",
                        "aggrieved.returned", "aggrieved.paid" -> FAITH;
                case "fallen.wrested", "fallen.marked", "ferry_fare.keep" -> ROB;
                default -> act.startsWith("slain") || act.equals("killed") ? KILL : null;
            });
        }
    }

    /** 出了 casts 招：记到常用兵器里，攒多了整体减半。 */
    public static FameRecord practised(FameRecord record, Map<Arm, Integer> casts) {
        var next = record.toBuilder();
        casts.forEach((arm, count) -> next.putArms(arm.key, next.getArmsOrDefault(arm.key, 0) + count));
        while (next.getArmsMap().values().stream().mapToInt(Integer::intValue).sum() > FADE) {
            Map.copyOf(next.getArmsMap()).forEach((arm, count) -> next.putArms(arm, count / 2));
        }
        return next.build();
    }

    /** 眼下江湖上叫他什么：词键（good.saber.1 这样），名气不到就没有。 */
    public static Optional<String> nickname(WuxiaJourney journey, FameRecord record, long seed) {
        var reading = FameRules.reading(journey);
        if (reading.tier().compareTo(Tier.KNOWN) < 0) {
            return Optional.empty();
        }
        var side = Side.of(reading.band());
        String subject = theme(journey, side).map(theme -> theme.key)
                .or(() -> arm(record).map(arm -> arm.key)).orElse("plain");
        int variant = 1 + (int) Math.floorMod(seed ^ subject.hashCode(), (long) VARIANTS);
        return Optional.of(side.key + "." + subject + "." + variant);
    }

    private static Optional<Theme> theme(WuxiaJourney journey, Side side) {
        if (side == Side.MIXED) {
            return Optional.empty();
        }
        boolean good = side == Side.GOOD;
        int total = 0;
        var points = new EnumMap<Theme, Integer>(Theme.class);
        var deeds = new EnumMap<Theme, Integer>(Theme.class);
        for (Map.Entry<String, WuxiaEntry> booked : journey.getLedgerMap().entrySet()) {
            int delta = booked.getValue().getDelta();
            if (booked.getKey().startsWith(OPENING_CASE) || delta == 0 || delta > 0 != good) {
                continue;
            }
            int worth = Math.abs(delta);
            total += worth;
            Theme.of(booked.getValue().getReason()).filter(theme -> theme.good == good).ifPresent(theme -> {
                points.merge(theme, worth, Integer::sum);
                deeds.merge(theme, 1, Integer::sum);
            });
        }
        int least = total * SHARE_PERCENT;
        return points.entrySet().stream()
                .filter(theme -> deeds.get(theme.getKey()) >= DEEDS && theme.getValue() * PERCENT >= least)
                .map(Map.Entry::getKey).findFirst();
    }

    /** 最常用的那一样；并列时取排在前面的，免得来回跳。 */
    static Optional<Arm> arm(FameRecord record) {
        Arm found = null;
        for (Arm arm : Arm.values()) {
            int count = record.getArmsOrDefault(arm.key, 0);
            if (count >= CASTS && (found == null || count > record.getArmsOrDefault(found.key, 0))) {
                found = arm;
            }
        }
        return Optional.ofNullable(found);
    }
}
