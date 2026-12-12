package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaClimb;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaDeed;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaLadder;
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
    public static final int FOURTH_SEAT = 4;
    public static final int THIRD_SEAT = 3;
    public static final int SECOND_SEAT = 2;
    public static final int FIRST_SEAT = 1;
    /** 席次存档的版本：0 是还没按已有战绩折算过的老档。 */
    public static final int LADDER_VERSION = 1;
    /** 老档折算时查不到胜场日子。 */
    public static final long UNKNOWN_DAY = -1;
    public static final int UNRANKED = 0;
    /** 不在榜上约战的当事人：要求的前一席取这个值，永远约不到。 */
    private static final int NO_BOUT = -1;
    /** 开局取向入账用的案号；行为是取向键。 */
    public static final String OPENING = "opening";
    /** 渡口旧案里账房多付的那笔证钱：退还或扣下，两者只能择一。 */
    public static final String FERRY_FARE = "ferry_fare";
    public static final int FARE = 8;
    /** 重生归来的前世旧账：案号和行为；缘由键是「reborn_past.early_years」。 */
    public static final String REBORN_PAST = "reborn_past";
    public static final String EARLY_YEARS = "early_years";
    /** 用户 12-05 勾定：重生开局品德 −20，偏邪段的顶。 */
    public static final int REBORN_MORALITY = -20;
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

    /** 同在村口的三位当事人；键是存档与实体身份，改名不改键。胜了谁占哪一席、约他之前要先坐到哪一席。 */
    public enum Contact {
        FIGHTER("he_dengcao", FIFTH_SEAT, UNRANKED),
        WITNESS("ye_tingjiang", FOURTH_SEAT, FIFTH_SEAT),
        CLERK("ferry_clerk", UNRANKED, NO_BOUT);

        public final String key;
        public final int seat;
        public final int requires;

        Contact(String key, int seat, int requires) {
            this.key = key;
            this.seat = seat;
            this.requires = requires;
        }
    }

    /**
     * 江湖榜五席的初始坐席人：人物键（与 {@link Contact} 的键一致）、席次、坐镇的据点键（江湖布局的据点键；第五席在村外擂台）。
     * 约他之前要先坐在紧邻的下一席；未入榜的人只能约第五席。五席都已有人到场应约。
     */
    public enum Master {
        HE_DENGCAO("he_dengcao", FIFTH_SEAT, "village_ring", true),
        YE_TINGJIANG("ye_tingjiang", FOURTH_SEAT, "qingjiang_ferry", true),
        GUAN_BOSHENG("guan_bosheng", THIRD_SEAT, "baiwei_guan", true),
        JIANG_ZHAOYAN("jiang_zhaoyan", SECOND_SEAT, "cave_terrace", true),
        FEI_TINGCHAO("fei_tingchao", FIRST_SEAT, "river_training", true);

        public final String key;
        public final int seat;
        public final String site;
        /** 已经有人到场应约；没有的只在榜文和设计里。 */
        public final boolean receiving;

        Master(String key, int seat, String site, boolean receiving) {
            this.key = key;
            this.seat = seat;
            this.site = site;
            this.receiving = receiving;
        }

        /** 约他之前要坐哪一席：第五席要求未入榜，其余是紧邻的下一席。 */
        public int requires() {
            return seat == FIFTH_SEAT ? UNRANKED : seat + 1;
        }

        public static Optional<Master> of(int seat) {
            return Arrays.stream(values()).filter(master -> master.seat == seat).findFirst();
        }

        public static Optional<Master> of(String key) {
            return Arrays.stream(values()).filter(master -> master.key.equals(key)).findFirst();
        }
    }

    /**
     * 渡口旧案里能确认的几件事；两条查法查到同一件，只记一次。rests 为真的三件是第 4 项的收口：都对上了就（未完待续）；
     * 往后的几件（谁改的那一行、押单上的署名）接着往下查，不改收口。
     */
    public enum Fact {
        /** 谁替假口供认的押：左手缺指的人扶着贺灯草的伤手画的押。 */
        SIGNER_HAND("signer_hand", true),
        /** 船在离岸前就已进水。 */
        LEAK("leak_before_launch", true),
        /** 抄件里被改过的那一行。 */
        ALTERED_LINE("altered_line", true),
        /** 那一行是关泊声亲手改的：胜过他的人出示抄件，他认了字。 */
        ALTERED_BY("altered_by_guan", false),
        /** 押单上的署名：姜照砚认押单时说出。押单要讨债线发，眼下只留这个键，没有地方记。 */
        PLEDGE_SIGNER("pledge_signer", false);

        public final String key;
        /** 第 4 项收口要对上的一件。 */
        public final boolean rests;

        Fact(String key, boolean rests) {
            this.key = key;
            this.rests = rests;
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

    /**
     * 重生归来开局取向入账之后紧跟的一笔「早年缺德事」（用户 12-04「草草一笔带过……声望低开局」）：
     * 本来不低于 0 的压到 {@link #REBORN_MORALITY}，本来就是负的（讨债）再扣同样多。
     * 问剑 0 → −20，寻亲 +20 → −20，讨债 −20 → −40，都在偏邪段。还没选取向、或已记过这一笔时不受理。
     */
    public static Optional<WuxiaJourney> rebornPast(WuxiaJourney journey) {
        if (journey.getPath().isEmpty()) {
            return Optional.empty();
        }
        int delta = REBORN_MORALITY - Math.max(0, journey.getMorality());
        return book(journey, REBORN_PAST, EARLY_YEARS, delta);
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

    /** 能不能约这位：见过首站、正坐在他下面一席，且本在线日没和他打过一场。只能约紧邻的上一席。 */
    public static boolean challengeable(WuxiaJourney journey, Contact opponent, long day) {
        // 账房不在榜上，谁也约不到。
        return Master.of(opponent.key).filter(master -> challengeable(journey, master, day)).isPresent();
    }

    /** 能不能约这一席：见过首站、正坐在紧邻的下一席，且本在线日没和他打过一场。越级的一律不受理。 */
    public static boolean challengeable(WuxiaJourney journey, Master opponent, long day) {
        if (!journey.getIntroduced() || journey.getSeat() != opponent.requires()) {
            return false;
        }
        var last = Optional.ofNullable(journey.getMatchesMap().get(opponent.key));
        return last.filter(match -> match.getDay() >= day).isEmpty();
    }

    /** 一场收场：胜者占他那一席；不论胜负都记下日子与缘由，下次见面他照这一场说话。 */
    public static WuxiaJourney finish(WuxiaJourney journey, Contact opponent, Outcome outcome, long day) {
        return finish(journey, master(opponent), outcome, day);
    }

    /** 一场收场：胜了紧邻的上一席才往上记一席，席次存档同时记下这一席是哪天胜了谁；越级的胜场不挪席。 */
    public static WuxiaJourney finish(WuxiaJourney journey, Master opponent, Outcome outcome, long day) {
        var current = ladder(journey);
        var match = WuxiaMatch.newBuilder()
                .setDay(day)
                .setOutcome(outcome.key)
                .build();
        var next = current.toBuilder().putMatches(opponent.key, match);
        if (outcome == Outcome.WON && current.getSeat() == opponent.requires()) {
            next.setSeat(opponent.seat);
            next.getLadderBuilder().addClimbs(WuxiaClimb.newBuilder()
                    .setSeat(opponent.seat)
                    .setHolder(opponent.key)
                    .setDay(day));
        }
        return next.build();
    }

    private static Master master(Contact contact) {
        return Master.of(contact.key).orElseThrow(() -> new IllegalArgumentException("不在榜上：" + contact.key));
    }

    /** 本人眼下该约的那一席：未入榜约第五席，坐第一席的人已经到顶。 */
    public static Optional<Master> nextSeat(WuxiaJourney journey) {
        int seat = journey.getSeat();
        if (seat == FIRST_SEAT) {
            return Optional.empty();
        }
        return Master.of(seat == UNRANKED ? FIFTH_SEAT : seat - 1);
    }

    /**
     * 席次存档：老档按已有战绩折算一次。只有 seat 和逐人最近一场的老档，从第五席往上到当前席次逐席补记，
     * 胜场日子取那位高手名下记着的胜场，查不到记 {@link #UNKNOWN_DAY}，都标成折算。已折算过的、新档原样返回（新档只记版本）。
     */
    public static WuxiaJourney ladder(WuxiaJourney journey) {
        if (journey.getLadder().getVersion() >= LADDER_VERSION) {
            return journey;
        }
        var ladder = WuxiaLadder.newBuilder().setVersion(LADDER_VERSION);
        int seat = journey.getSeat();
        for (int at = FIFTH_SEAT; seat != UNRANKED && at >= seat; at--) {
            var master = Master.of(at).orElseThrow();
            long day = Optional.ofNullable(journey.getMatchesMap().get(master.key))
                    .filter(match -> match.getOutcome().equals(Outcome.WON.key))
                    .map(WuxiaMatch::getDay)
                    .orElse(UNKNOWN_DAY);
            ladder.addClimbs(WuxiaClimb.newBuilder()
                    .setSeat(at)
                    .setHolder(master.key)
                    .setDay(day)
                    .setReckoned(true /* reckoned */));
        }
        return journey.toBuilder().setLadder(ladder).build();
    }

    // ---- 渡口旧案：一份抄件，两条查法 ----

    public static boolean knows(WuxiaJourney journey, Fact fact) {
        return journey.getFerry().getFactsList().contains(fact.key);
    }

    /** 第 4 项查得到的案情都对上了：指印、离岸前就漏、抄件改过的那一行。谁做的手脚往后接着查，不算在收口里。 */
    public static boolean caseRested(WuxiaJourney journey) {
        for (Fact fact : Fact.values()) {
            if (fact.rests && !knows(journey, fact)) {
                return false;
            }
        }
        return true;
    }

    /** 确认一件案情：已经知道的不再推进，擂台和村口各听一遍也只记一次。 */
    public static Optional<WuxiaJourney> learn(WuxiaJourney journey, Fact fact) {
        if (knows(journey, fact)) {
            return Optional.empty();
        }
        var ferry = journey.getFerry().toBuilder().addFacts(fact.key);
        return Optional.of(journey.toBuilder().setFerry(ferry).build());
    }

    /** 在旧渡问船娘：只问一次，问过以后她肯引见贺灯草一回，并交出抄件。 */
    public static Optional<WuxiaJourney> askFerry(WuxiaJourney journey) {
        if (journey.getFerry().getAsked()) {
            return Optional.empty();
        }
        var ferry = journey.getFerry().toBuilder().setAsked(true /* asked */);
        return Optional.of(journey.toBuilder().setFerry(ferry).build());
    }

    /** 事件 8 的少年提过父亲曾向船娘问案：船娘多引见贺灯草一回。只记一次。 */
    public static Optional<WuxiaJourney> referDebt(WuxiaJourney journey) {
        if (journey.getFerry().getDebtReferral()) {
            return Optional.empty();
        }
        var ferry = journey.getFerry().toBuilder().setDebtReferral(true /* referred */);
        return Optional.of(journey.toBuilder().setFerry(ferry).build());
    }

    /** 船娘还肯引见几回：问渡一回，事件 8 的提及再一回，减去已经引见过的。 */
    public static int introductionsLeft(WuxiaJourney journey) {
        var ferry = journey.getFerry();
        int granted = (ferry.getAsked() ? 1 : 0) + (ferry.getDebtReferral() ? 1 : 0);
        return Math.max(0, granted - ferry.getIntroduced());
    }

    /**
     * 用掉一回船娘的引见：贺灯草当面指给你看那只伤手，确认是谁扶着他替假口供画的押；擂上听过的不再推进。
     * 有事件 8 的提及时，这一回他顺带说起那少年的父亲，只说一次。
     */
    public static Optional<WuxiaJourney> introduceFighter(WuxiaJourney journey) {
        if (introductionsLeft(journey) == 0) {
            return Optional.empty();
        }
        var ferry = journey.getFerry().toBuilder().setIntroduced(journey.getFerry().getIntroduced() + 1);
        if (ferry.getDebtReferral()) {
            ferry.setFatherHeard(true /* heard */);
        }
        var used = journey.toBuilder().setFerry(ferry).build();
        return Optional.of(learn(used, Fact.SIGNER_HAND).orElse(used));
    }

    /** 发一份新抄件：抄件在船娘手里，问过渡才给；丢了凭原案补认时再给，旧序号的作废。 */
    public static Optional<WuxiaJourney> issueCopy(WuxiaJourney journey) {
        if (!journey.getFerry().getAsked()) {
            return Optional.empty();
        }
        var ferry = journey.getFerry().toBuilder().setCopySerial(journey.getFerry().getCopySerial() + 1);
        return Optional.of(journey.toBuilder().setFerry(ferry).build());
    }

    /** 手里这份抄件还算不算数：只认最近补认的那一份。 */
    public static boolean validCopy(WuxiaJourney journey, int serial) {
        return serial > 0 && serial == journey.getFerry().getCopySerial();
    }

    /**
     * 向关泊声出示抄件：胜过他（坐第三席或更高）、手里是最近补认的那份，他认出那一行是自己改的。认过一次不再推进；
     * 还没自己看出是哪一行的，这一回由他指出来，和翻抄件看出的是同一件事，只记一次。
     */
    public static Optional<WuxiaJourney> recognizeCopy(WuxiaJourney journey, int serial) {
        int seat = journey.getSeat();
        if (seat == UNRANKED || seat > THIRD_SEAT || !validCopy(journey, serial) || knows(journey, Fact.ALTERED_BY)) {
            return Optional.empty();
        }
        var admitted = learn(journey, Fact.ALTERED_BY).orElseThrow();
        return Optional.of(learn(admitted, Fact.ALTERED_LINE).orElse(admitted));
    }

    /** 对着抄件核那一行：先确认过船在离岸前就进水，才看得出哪一行被改过。 */
    public static Optional<WuxiaJourney> readCopy(WuxiaJourney journey, int serial) {
        if (!validCopy(journey, serial) || !knows(journey, Fact.LEAK)) {
            return Optional.empty();
        }
        return learn(journey, Fact.ALTERED_LINE);
    }

    /** 胜过他（坐着他那一席或更高）、他的赠卷还没给过。 */
    public static boolean giftOwed(WuxiaJourney journey, Master master) {
        int seat = journey.getSeat();
        return seat != UNRANKED && seat <= master.seat && !journey.getGiftsList().contains(master.key);
    }

    /** 记下他的赠卷已经给过；不该给（没胜过他、给过了）时不受理。 */
    public static Optional<WuxiaJourney> gift(WuxiaJourney journey, Master master) {
        if (!giftOwed(journey, master)) {
            return Optional.empty();
        }
        return Optional.of(journey.toBuilder().addGifts(master.key).build());
    }
}
