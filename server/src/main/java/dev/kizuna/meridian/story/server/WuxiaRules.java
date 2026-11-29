package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaDeed;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaMatch;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 江湖路首段的开局、品德账与擂约规则。只算本人的进度消息，不碰世界；
 * 每个入口不受理时返回空，调用方据此判断这一下有没有真的入档。
 */
public final class WuxiaRules {
    public static final int MORALITY_MIN = -100;
    public static final int MORALITY_MAX = 100;
    public static final int RECENT = 3;
    public static final List<Integer> APTITUDES = List.of(40, 45, 50, 55, 60);
    public static final int FIFTH_SEAT = 5;
    /** 开局取向入账用的案号；行为是取向键。 */
    public static final String OPENING = "opening";
    /** 渡口旧案里账房多付的那笔证钱：退还或扣下，两者只能择一。 */
    public static final String FERRY_FARE = "ferry_fare";
    public static final int FARE = 8;
    /** 同类路遇的善行、恶行三个本人在线日内只计一案。 */
    public static final long DAY = 24_000L;
    public static final long STREAK_WINDOW = 3 * DAY;
    private static final String SEPARATOR = "/";
    private static final String REASON_SEPARATOR = ".";
    private static final String GOOD = "+";
    private static final String EVIL = "-";

    /**
     * 一笔要入账的行为：案号、行为、分值和缘由键。streak 非空时是可重复抽到的路遇类别，
     * 同类善行或恶行三个本人在线日内只计一案；主线一次性的选择留空。
     * quiet 为真时是路遇收场：按表无分的不入账；主线一次性的选择记 0 也照样入账、列出。
     */
    public record Deed(String caseId, String act, int delta, String reason, String streak, boolean quiet) {
        public String key() {
            return caseId + SEPARATOR + act;
        }
    }

    private WuxiaRules() { }

    /** 三种开局取向：起始品德、默认资质与先接到谁。 */
    public enum Path {
        SWORD("sword", 0, 55, Contact.FIGHTER),
        KIN("kin", 20, 45, Contact.WITNESS),
        DEBT("debt", -20, 60, Contact.CLERK);

        public final String key;
        public final int morality;
        public final int aptitude;
        public final Contact first;

        Path(String key, int morality, int aptitude, Contact first) {
            this.key = key;
            this.morality = morality;
            this.aptitude = aptitude;
            this.first = first;
        }

        public static Optional<Path> of(String key) {
            return Arrays.stream(values()).filter(path -> path.key.equals(key)).findFirst();
        }
    }

    /** 同在村口的三位当事人；键是存档与实体身份，改名不改键。 */
    public enum Contact {
        FIGHTER("he_dengcao"), WITNESS("ye_tingjiang"), CLERK("ferry_clerk");

        public final String key;

        Contact(String key) {
            this.key = key;
        }
    }

    /** 品德五段，按下限从高到低排。 */
    public enum Band {
        CHIVALROUS("chivalrous", 60), UPRIGHT("upright", 20), NEUTRAL("neutral", -19),
        CROOKED("crooked", -59), RUTHLESS("ruthless", MORALITY_MIN);

        public final String key;
        public final int floor;

        Band(String key, int floor) {
            this.key = key;
            this.floor = floor;
        }

        public static Band of(int morality) {
            for (Band band : values()) {
                if (morality >= band.floor) {
                    return band;
                }
            }
            return RUTHLESS;
        }
    }

    /** 擂约收场：只有胜场占席，其余三种都记下日子，下一个在线日可再约。 */
    public enum Outcome {
        WON("won"), STRUCK("struck"), LEFT("left"), INTERRUPTED("interrupted");

        public final String key;

        Outcome(String key) {
            this.key = key;
        }

        public static Optional<Outcome> of(String key) {
            return Arrays.stream(values()).filter(outcome -> outcome.key.equals(key)).findFirst();
        }
    }

    /** 渡口旧案的首次选择。 */
    public enum Fare {
        REFUND("refund", FARE), KEEP("keep", -FARE);

        public final String act;
        public final int delta;

        Fare(String act, int delta) {
            this.act = act;
            this.delta = delta;
        }
    }

    /** 品德带正负号：正数写加号，负数用全角减号，零不带号。聊天和人物页共用。 */
    public static String signed(int value) {
        if (value > 0) {
            return "+" + value;
        }
        if (value < 0) {
            return "−" + -value;
        }
        return "0";
    }

    public static Optional<Path> path(WuxiaJourney journey) {
        return Path.of(journey.getPath());
    }

    /** 开局只受理一次：还没选过取向，资质是五档之一。起始品德作为第一笔缘由入账。 */
    public static Optional<WuxiaJourney> start(WuxiaJourney journey, Path path, int aptitude) {
        if (!journey.getPath().isEmpty() || !APTITUDES.contains(aptitude)) {
            return Optional.empty();
        }
        var chosen = journey.toBuilder()
                .setPath(path.key)
                .setAptitude(aptitude)
                .setMorality(0)
                .build();
        return book(chosen, OPENING, path.key, path.morality);
    }

    /** 本取向的首站当事人接待过一次后，其余两位才肯开口。 */
    public static Optional<WuxiaJourney> introduce(WuxiaJourney journey) {
        if (journey.getPath().isEmpty() || journey.getIntroduced()) {
            return Optional.empty();
        }
        return Optional.of(journey.toBuilder().setIntroduced(true /* introduced */).build());
    }

    /** 村口首段的入账：缘由键就是「案号.行为」，不受同类三日限制。 */
    public static Optional<WuxiaJourney> book(WuxiaJourney journey, String caseId, String act, int delta) {
        var deed = new Deed(caseId, act, delta, caseId + REASON_SEPARATOR + act, "", false /* quiet */);
        return record(journey, deed, 0);
    }

    /**
     * 按「案号/行为」入账一笔：同一键只入一次，品德夹在上下限内。只记有分的：路遇里按表无分的收场不入账，
     * 账本不随路遇次数无限变长。同类路遇三日内已计过同号的一案时，这一笔照样入账备查，分值记 0、原值留在 nominal。
     */
    public static Optional<WuxiaJourney> record(WuxiaJourney journey, Deed deed, long now) {
        var current = migrate(journey);
        if (current.containsLedger(deed.key()) || deed.quiet() && deed.delta() == 0) {
            return Optional.empty();
        }
        int delta = deed.delta();
        String streak = deed.streak().isEmpty() || delta == 0 ? "" : deed.streak() + (delta > 0 ? GOOD : EVIL);
        if (!streak.isEmpty() && current.getStreaksOrDefault(streak, Long.MIN_VALUE) > now - STREAK_WINDOW) {
            delta = 0;
        }
        var entry = WuxiaEntry.newBuilder()
                .setDelta(delta)
                .setNominal(deed.delta())
                .setReason(deed.reason())
                .setAt(now)
                .build();
        var next = current.toBuilder().putLedger(deed.key(), entry);
        if (delta == 0 && deed.quiet()) {
            return Optional.of(next.build());
        }
        var recent = current.getRecentList();
        int keep = Math.max(0, recent.size() - (RECENT - 1));
        var shown = WuxiaDeed.newBuilder()
                .setDeed(deed.key())
                .setDelta(delta)
                .setReason(deed.reason())
                .setAt(now)
                .build();
        next.clearRecent()
                .addAllRecent(recent.subList(keep, recent.size()))
                .addRecent(shown);
        if (delta != 0) {
            next.setMorality(Math.clamp((long) current.getMorality() + delta, MORALITY_MIN, MORALITY_MAX));
        }
        if (delta != 0 && !streak.isEmpty()) {
            next.putStreaks(streak, now);
        }
        return Optional.of(next.build());
    }

    /**
     * 首段旧档一次性迁入正式账：booked 的每个「案号/行为」照原分值进 ledger，最近三笔补上缘由键。
     * 品德值本身已含这些分值，不再重加；新档和已迁过的原样返回。
     */
    public static WuxiaJourney migrate(WuxiaJourney journey) {
        boolean legacy = journey.getBookedCount() > 0
                || journey.getRecentList().stream().anyMatch(deed -> deed.getReason().isEmpty());
        if (!legacy) {
            return journey;
        }
        var next = journey.toBuilder().clearBooked().clearRecent();
        for (String deed : journey.getBookedList()) {
            if (!journey.containsLedger(deed)) {
                int delta = legacyDelta(journey, deed);
                next.putLedger(deed, WuxiaEntry.newBuilder()
                        .setDelta(delta)
                        .setNominal(delta)
                        .setReason(deed.replace(SEPARATOR, REASON_SEPARATOR))
                        .build());
            }
        }
        for (var deed : journey.getRecentList()) {
            if (deed.getReason().isEmpty()) {
                next.addRecent(deed.toBuilder().setReason(deed.getDeed().replace(SEPARATOR, REASON_SEPARATOR)).build());
            } else {
                next.addRecent(deed);
            }
        }
        return next.build();
    }

    private static int legacyDelta(WuxiaJourney journey, String deed) {
        // 首段只有开局取向和渡口证钱两类；最近三笔里还在的照原值，滚出去的按规则表补。
        for (var shown : journey.getRecentList()) {
            if (shown.getDeed().equals(deed)) {
                return shown.getDelta();
            }
        }
        for (var path : Path.values()) {
            if (deed.equals(OPENING + SEPARATOR + path.key)) {
                return path.morality;
            }
        }
        for (var fare : Fare.values()) {
            if (deed.equals(FERRY_FARE + SEPARATOR + fare.act)) {
                return fare.delta;
            }
        }
        return 0;
    }

    /** 一案多择一：该案已有任一行为入账，就不再受理同案的其他选择。旧档未迁时也认 booked。 */
    public static boolean decided(WuxiaJourney journey, String caseId) {
        String prefix = caseId + SEPARATOR;
        return journey.getLedgerMap().keySet().stream().anyMatch(deed -> deed.startsWith(prefix))
                || journey.getBookedList().stream().anyMatch(deed -> deed.startsWith(prefix));
    }

    /** 退误款或扣证钱：见过首站当事人后才受理，此案一次。 */
    public static Optional<WuxiaJourney> settle(WuxiaJourney journey, Fare fare) {
        if (!journey.getIntroduced() || decided(journey, FERRY_FARE)) {
            return Optional.empty();
        }
        return book(journey, FERRY_FARE, fare.act, fare.delta);
    }

    public static Optional<WuxiaMatch> lastMatch(WuxiaJourney journey, Contact opponent) {
        return Optional.ofNullable(journey.getMatchesMap().get(opponent.key));
    }

    /** 能不能约这位：见过首站、还没占到他的席位，且本在线日没和他打过一场。 */
    public static boolean challengeable(WuxiaJourney journey, Contact opponent, long day) {
        if (!journey.getIntroduced() || journey.getSeat() != 0) {
            return false;
        }
        return lastMatch(journey, opponent).filter(match -> match.getDay() >= day).isEmpty();
    }

    /** 一场收场：胜者占第五席；不论胜负都记下日子与缘由，下次见面他照这一场说话。 */
    public static WuxiaJourney finish(WuxiaJourney journey, Contact opponent, Outcome outcome, long day) {
        var match = WuxiaMatch.newBuilder()
                .setDay(day)
                .setOutcome(outcome.key)
                .build();
        var next = journey.toBuilder().putMatches(opponent.key, match);
        if (outcome == Outcome.WON && journey.getSeat() == 0) {
            next.setSeat(FIFTH_SEAT);
        }
        return next.build();
    }
}
