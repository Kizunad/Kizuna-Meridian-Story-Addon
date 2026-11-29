package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaDeed;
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
    private static final String SEPARATOR = "/";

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

    /** 按「案号/行为」入账一笔：同一键只入一次，品德夹在上下限内，缘由只留最近三笔。 */
    public static Optional<WuxiaJourney> book(WuxiaJourney journey, String caseId, String act, int delta) {
        String deed = caseId + SEPARATOR + act;
        if (journey.getBookedList().contains(deed)) {
            return Optional.empty();
        }
        int morality = Math.clamp((long) journey.getMorality() + delta, MORALITY_MIN, MORALITY_MAX);
        var recent = journey.getRecentList();
        int keep = Math.max(0, recent.size() - (RECENT - 1));
        var entry = WuxiaDeed.newBuilder()
                .setDeed(deed)
                .setDelta(delta)
                .build();
        return Optional.of(journey.toBuilder()
                .setMorality(morality)
                .addBooked(deed)
                .clearRecent()
                .addAllRecent(recent.subList(keep, recent.size()))
                .addRecent(entry)
                .build());
    }

    /** 一案多择一：该案已有任一行为入账，就不再受理同案的其他选择。 */
    public static boolean decided(WuxiaJourney journey, String caseId) {
        String prefix = caseId + SEPARATOR;
        return journey.getBookedList().stream().anyMatch(deed -> deed.startsWith(prefix));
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
