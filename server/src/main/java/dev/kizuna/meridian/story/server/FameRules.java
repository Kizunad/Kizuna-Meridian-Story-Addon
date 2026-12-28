package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameFollowup;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameRecord;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.random.RandomGeneratorFactory;

/**
 * 名声招来的访客：名气从品德账上算（各案分值的绝对值合计，加江湖榜席次），好坏看正分、负分各自合计和品德五段。
 * 名气分档逐档放开可来名单、缩短两拨的间隔；到期时按场合、门槛、冷却、权重抽一位。只做计算，不碰实体和存档。
 * 设计见会话仓 handoff/i5-c4-c8-work/fame-visitors/DESIGN.md。
 */
public final class FameRules {
    /** 一个在线日。 */
    public static final long DAY = WuxiaRules.DAY;
    /** 江湖榜每高一席多算的名气：第五席 10，第一席 50。 */
    public static final int SEAT_STEP = 10;
    /** 到期后忙满这么久还没来成，这一拨作废。 */
    public static final long GIVE_UP = DAY;
    /** 拿命来的访客（赏金客）两次之间至少隔几拨。 */
    public static final int LETHAL_GAP = 2;
    /** 给钱了结后，下一位拿命来的访客再多推后几拨。 */
    public static final int PAID_OFF_GAP = 2;
    /** 赏金客的赏格：一档多少铜。 */
    public static final int BOUNTY_COPPER_PER_LEVEL = 40;
    /** 好名声的人，挑战者来得多一倍。 */
    private static final int UPRIGHT_CHALLENGER_WEIGHT = 2;
    /** 后续来人的权重倍数。 */
    private static final int FOLLOWUP_WEIGHT = 3;
    /** 待来名单里这样开头的上下文：别人私下出钱请来的，不看榜文、名气和品德段，后面跟着是哪一案。 */
    public static final String HIRED = "hired/";
    /** 私下请来的那位开的价：几档赏格。 */
    public static final int HIRED_LEVEL = 2;
    /** 苦主请的人几个在线日以后到：最少、最多。 */
    private static final int HIRED_MIN_DAYS = 2;
    private static final int HIRED_MAX_DAYS = 3;
    private static final String OPENING_CASE = WuxiaRules.OPENING + "/";

    /** 名气档：下限和两拨之间的在线日（最少、最多）。 */
    public enum Tier {
        UNKNOWN("unknown", 0, 0, 0),
        HEARD("heard", 20, 5, 7),
        KNOWN("known", 45, 4, 5),
        FAMED("famed", 80, 3, 4),
        RENOWNED("renowned", 130, 2, 3);

        public final String key;
        public final int floor;
        public final int minDays;
        public final int maxDays;

        Tier(String key, int floor, int minDays, int maxDays) {
            this.key = key;
            this.floor = floor;
            this.minDays = minDays;
            this.maxDays = maxDays;
        }

        static Tier of(int renown, int seat) {
            Tier found = UNKNOWN;
            for (Tier tier : values()) {
                if (renown >= tier.floor) {
                    found = tier;
                }
            }
            // 榜上前三席的人，不论账上做过多少事，都算名动一方。
            if (seat > 0 && seat <= WuxiaRules.THIRD_SEAT) {
                return RENOWNED;
            }
            return found;
        }
    }

    /** 访客的大类：寻仇拿赏、求助、交易。 */
    public enum Kind { HOSTILE, HELP, TRADE }

    /** 玩家此刻所在的场合。 */
    public enum Venue { HOME, TOWN, ROAD }

    /** 第一批进 0.1.1 的访客；其余见设计稿第二节。 */
    public enum Visitor {
        /** 侠·挑战者：想踩着你扬名的后辈，点到为止。不看好坏，好名声来得多一倍。 */
        CHALLENGER("challenger", Kind.HOSTILE, false, Tier.HEARD, 0, 0,
                EnumSet.allOf(Band.class), EnumSet.of(Venue.TOWN, Venue.ROAD), 3, true),
        /** 侠·慕名的行商：给好价、带稀罕货。 */
        ADMIRER("admirer", Kind.TRADE, false, Tier.HEARD, 15, 0,
                EnumSet.of(Band.CHIVALROUS, Band.UPRIGHT, Band.NEUTRAL), EnumSet.allOf(Venue.class), 3, true),
        /** 恶·赏金客：只在榜上贴的是悬赏（邪极）时来，照悬赏拿人，先喊话再动手，可给钱了结。 */
        BOUNTY_HUNTER("bounty_hunter", Kind.HOSTILE, true, Tier.FAMED, 0, 30,
                EnumSet.of(Band.RUTHLESS), EnumSet.of(Venue.ROAD), 3, false),
        /** 恶·苦主：被你害过的人家里来讨说法。冲着那一案来，不进抽签，见 {@link GrievanceRules}。 */
        AGGRIEVED("aggrieved", Kind.HOSTILE, false, Tier.UNKNOWN, 0, 0,
                EnumSet.allOf(Band.class), EnumSet.of(Venue.HOME, Venue.TOWN), 0, true);

        public final String key;
        public final Kind kind;
        /** 拿命来的：和来犯共用场位，两次之间隔 {@link #LETHAL_GAP} 拨以上。 */
        public final boolean lethal;
        public final Tier minTier;
        public final int minGood;
        public final int minEvil;
        public final Set<Band> bands;
        public final Set<Venue> venues;
        /** 同一位再来至少隔几拨。 */
        public final int gap;
        /** 只在白天来。 */
        public final boolean daytime;

        Visitor(String key, Kind kind, boolean lethal, Tier minTier, int minGood, int minEvil, Set<Band> bands,
                Set<Venue> venues, int gap, boolean daytime) {
            this.key = key;
            this.kind = kind;
            this.lethal = lethal;
            this.minTier = minTier;
            this.minGood = minGood;
            this.minEvil = minEvil;
            this.bands = bands;
            this.venues = venues;
            this.gap = gap;
            this.daytime = daytime;
        }

        /** 只为某一案上门的，平时抽不到、别的仓也请不来。 */
        public boolean personal() {
            return this == AGGRIEVED;
        }

        /** 这个场合、这个时辰能不能露面。 */
        public boolean suits(Moment moment) {
            return moment.venue().filter(venues::contains).isPresent() && (!daytime || moment.daytime());
        }

        public static Optional<Visitor> of(String key) {
            for (Visitor visitor : values()) {
                if (visitor.key.equals(key)) {
                    return Optional.of(visitor);
                }
            }
            return Optional.empty();
        }
    }

    /**
     * 一次读数。
     *
     * @param renown 名气
     * @param good 账上正分合计
     * @param evil 账上负分合计（取正数）
     */
    public record Reading(int renown, int good, int evil, Tier tier, Band band) { }

    /** 这一刻能不能来人的外部条件：场合、是不是白天、赏金客要的悬赏榜文贴出来没有。 */
    public record Moment(Optional<Venue> venue, boolean daytime, boolean bountyPosted) { }

    private FameRules() { }

    /** 从品德账、品德数和榜席读名气和好坏；开局取向那一笔不算名气。 */
    public static Reading reading(WuxiaJourney journey) {
        int good = 0;
        int evil = 0;
        for (Map.Entry<String, WuxiaEntry> entry : journey.getLedgerMap().entrySet()) {
            if (entry.getKey().startsWith(OPENING_CASE)) {
                continue;
            }
            int delta = entry.getValue().getDelta();
            if (delta > 0) {
                good += delta;
            } else {
                evil -= delta;
            }
        }
        int seat = journey.getSeat();
        int seatBonus = seat > 0 ? (WuxiaRules.FIFTH_SEAT + 1 - seat) * SEAT_STEP : 0;
        int renown = good + evil + seatBonus;
        return new Reading(renown, good, evil, Tier.of(renown, seat), Band.of(journey.getMorality()));
    }

    /** 这位访客此刻够不够格来：名气档、好坏门槛、品德段、场合、时辰、冷却、拿命来的间隔、悬赏。 */
    public static boolean eligible(Visitor visitor, Reading reading, FameRecord record, Moment moment) {
        if (visitor.personal() || reading.tier().compareTo(visitor.minTier) < 0 || reading.good() < visitor.minGood
                || reading.evil() < visitor.minEvil || !visitor.bands.contains(reading.band())) {
            return false;
        }
        if (!visitor.suits(moment)) {
            return false;
        }
        int wave = record.getWave() + 1;
        Integer last = record.getLastWaveMap().get(visitor.key);
        if (last != null && wave - last < visitor.gap) {
            return false;
        }
        if (visitor.lethal) {
            boolean rested = record.getLastLethalWave() == 0 || wave - record.getLastLethalWave() >= LETHAL_GAP;
            return rested && moment.bountyPosted();
        }
        return true;
    }

    /** 到期时抽一位；没有够格的为空（这一刻不来，等下一次检查）。同一拨重试结果不变。 */
    public static Optional<Visitor> pick(Reading reading, FameRecord record, Moment moment, long seed) {
        List<Visitor> pool = new ArrayList<>();
        List<Integer> weights = new ArrayList<>();
        for (Visitor visitor : Visitor.values()) {
            if (!eligible(visitor, reading, record, moment)) {
                continue;
            }
            int weight = 2;
            if (visitor == Visitor.CHALLENGER && reading.good() > reading.evil()) {
                weight *= UPRIGHT_CHALLENGER_WEIGHT;
            }
            if (record.getFollowupsList().stream().anyMatch(next -> next.getVisitor().equals(visitor.key)
                    && !hired(next))) {
                weight *= FOLLOWUP_WEIGHT;
            }
            if (visitor.kind.name().equals(record.getLastKind())) {
                weight /= 2;
            }
            pool.add(visitor);
            weights.add(Math.max(1, weight));
        }
        if (pool.isEmpty()) {
            return Optional.empty();
        }
        int total = weights.stream().mapToInt(Integer::intValue).sum();
        int roll = random(seed, record.getWave()).nextInt(total);
        for (int i = 0; i < pool.size(); i++) {
            roll -= weights.get(i);
            if (roll < 0) {
                return Optional.of(pool.get(i));
            }
        }
        return Optional.of(pool.getLast());
    }

    /** 接上记录或名气变了时：没名气不排；有名气还没排的从此刻起按档位排下一拨。 */
    public static FameRecord settle(FameRecord record, Reading reading, long now, long seed) {
        if (reading.tier() == Tier.UNKNOWN) {
            return record.getNextAt() == 0 ? record : record.toBuilder().setNextAt(0).setDueSince(0).build();
        }
        if (record.getNextAt() != 0) {
            return record;
        }
        return record.toBuilder().setNextAt(now + interval(reading.tier(), seed, record.getWave())).build();
    }

    /** 到期了没有。 */
    public static boolean due(FameRecord record, long now) {
        return record.getNextAt() != 0 && now >= record.getNextAt();
    }

    /** 到期了却忙着：记下从哪一刻开始等；等满一个在线日，这一拨作废，下一拨按下限排。 */
    public static FameRecord busy(FameRecord record, Reading reading, long now) {
        if (record.getDueSince() == 0) {
            return record.toBuilder().setDueSince(now).build();
        }
        if (now - record.getDueSince() < GIVE_UP) {
            return record;
        }
        return record.toBuilder()
                .setWave(record.getWave() + 1)
                .setDueSince(0)
                .setNextAt(now + reading.tier().minDays * DAY)
                .build();
    }

    /** 来了一位：拨次 +1，记下这位和它的类别，按档位排下一拨；它若是待来名单里的，划掉。 */
    public static FameRecord arrived(FameRecord record, Visitor visitor, Reading reading, long now, long seed) {
        int wave = record.getWave() + 1;
        var next = record.toBuilder()
                .setWave(wave)
                .putLastWave(visitor.key, wave)
                .setLastKind(visitor.kind.name())
                .setDueSince(0)
                .setNextAt(now + interval(reading.tier(), seed, wave));
        if (visitor.lethal) {
            next.setLastLethalWave(wave);
        }
        next.clearFollowups();
        record.getFollowupsList().stream()
                .filter(followup -> hired(followup) || !followup.getVisitor().equals(visitor.key))
                .forEach(next::addFollowups);
        return next.build();
    }

    /** 没来成（找不到落脚点以外的原因：玩家下线、半路走开）：这一拨不算，下一拨按下限排。 */
    public static FameRecord missed(FameRecord record, Reading reading, long now) {
        return record.toBuilder()
                .setWave(record.getWave() + 1)
                .setDueSince(0)
                .setNextAt(now + Math.max(1, reading.tier().minDays) * DAY)
                .build();
    }

    /** 两拨之间的在线刻：档位里最少到最多天之间，按种子和拨次取整天。 */
    public static long interval(Tier tier, long seed, int wave) {
        if (tier == Tier.UNKNOWN) {
            return 0;
        }
        int span = tier.maxDays - tier.minDays + 1;
        return (tier.minDays + random(seed, wave).nextInt(span)) * DAY;
    }

    /** 赏金客给钱了结的价：赏格每档 {@link #BOUNTY_COPPER_PER_LEVEL} 铜，至少一档。 */
    public static int bountyCopper(FameRecord record) {
        return Math.max(1, record.getBounty()) * BOUNTY_COPPER_PER_LEVEL;
    }

    /** 给钱了结：拿命来的下一位再多推后几拨。 */
    public static FameRecord paidOff(FameRecord record) {
        return record.toBuilder().setLastLethalWave(record.getLastLethalWave() + PAID_OFF_GAP).build();
    }

    /** 打退了赏金客：赏格涨一档；打死涨两档。 */
    public static FameRecord bountyRaised(FameRecord record, boolean killed) {
        int raise = killed ? 2 : 1;
        return record.toBuilder().setBounty(Math.max(1, record.getBounty()) + raise).build();
    }

    // ---- 私下请来的赏金客 ----

    /** 待来名单里的这一条是不是别人私下请的。 */
    public static boolean hired(FameFollowup followup) {
        return followup.getContext().startsWith(HIRED);
    }

    /** 为这一案请一位赏金客，两三个在线日后到；同一案只请一次。 */
    public static FameRecord hire(FameRecord record, String caseId, long now, long seed) {
        String context = HIRED + caseId;
        if (record.getFollowupsList().stream().anyMatch(next -> next.getContext().equals(context))) {
            return record;
        }
        int days = HIRED_MIN_DAYS + random(seed, caseId.hashCode()).nextInt(HIRED_MAX_DAYS - HIRED_MIN_DAYS + 1);
        return record.toBuilder().addFollowups(FameFollowup.newBuilder()
                .setVisitor(Visitor.BOUNTY_HUNTER.key).setEarliest(now + days * DAY).setContext(context)).build();
    }

    /** 私下请来的人里头一位到了日子的，给出他的上下文。 */
    public static Optional<String> hiredDue(FameRecord record, long now) {
        return record.getFollowupsList().stream().filter(next -> hired(next) && next.getEarliest() <= now)
                .map(FameFollowup::getContext).findFirst();
    }

    /** 他动身了：半路没来成的话隔一个在线日再来。 */
    public static FameRecord hiredSent(FameRecord record, String context, long now) {
        var next = record.toBuilder().clearFollowups();
        for (var followup : record.getFollowupsList()) {
            next.addFollowups(followup.getContext().equals(context)
                    ? followup.toBuilder().setEarliest(now + DAY).build() : followup);
        }
        return next.build();
    }

    /** 他到了跟前：从名单里划掉；和照榜来的那位一样算拿命来的，两拨之间照样隔开。 */
    public static FameRecord hiredCame(FameRecord record, String context) {
        var next = record.toBuilder().clearFollowups().setLastLethalWave(
                Math.max(record.getLastLethalWave(), record.getWave()));
        record.getFollowupsList().stream().filter(followup -> !followup.getContext().equals(context))
                .forEach(next::addFollowups);
        return next.build();
    }

    /** 记一份人情：谁欠你一份。 */
    public static FameRecord owed(FameRecord record, String by) {
        return record.toBuilder().putFavors(by, record.getFavorsOrDefault(by, 0) + 1).build();
    }

    /** 输给挑战者一次：他下次来强一档。 */
    public static FameRecord challengerRose(FameRecord record) {
        return record.toBuilder().setChallengerRank(record.getChallengerRank() + 1).build();
    }

    static RandomGenerator random(long seed, int wave) {
        return RandomGeneratorFactory.of("L64X128MixRandom").create(seed * 31 + wave);
    }
}
