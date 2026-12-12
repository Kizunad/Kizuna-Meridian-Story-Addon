package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.random.RandomGenerator;

/**
 * 江湖上的传言：按品德账里正、负两边各自攒了多少，从褒、贬两个词池挑词。词不和做过的事一一对上，是旁人添的；
 * 挑哪几个按本人的种子和品德段定，同一段里稳定不跳，跨段才换一批。「江湖」窗的风评词和城镇地上的传言纸读同一份。
 * 只算本人的进度消息，不碰世界；词只给键，玩家看到的字走语言键。
 */
public final class RumorRules {
    /** 每攒这么多分，那一边多一个词。 */
    public static final int POINTS_PER_WORD = 20;
    public static final int MAX_WORDS_PER_SIDE = 6;
    /** 毁誉参半的默认门槛：褒、贬两边各至少攒出几个词（净值另须落在中立段）。 */
    public static final int MIXED_MIN_WORDS_EACH = 1;
    /** 一边有这么多词时，排头的那个是重词；再多到第二个门槛，前两个都是。 */
    public static final int ONE_HEAVY = 3;
    public static final int TWO_HEAVY = 5;
    /** 两边都没攒够一个词时出的中性词：没做过什么一个，做过一点两个。 */
    public static final int NEUTRAL_QUIET = 1;
    public static final int NEUTRAL_STIRRED = 2;

    /** 褒词池（事实稿，字待 Gemini 定稿；键不随定稿改）。 */
    public static final List<String> PRAISE = List.of("loyal", "benevolent", "trustworthy", "brave", "forthright",
            "wise", "gallant", "upright", "magnanimous", "modest", "resolute", "heroic");
    /** 贬词池。 */
    public static final List<String> BLAME = List.of("treacherous", "cunning", "sinister", "ruthless", "greedy",
            "faithless", "savage", "mean", "venomous", "fickle", "arrogant", "despicable");
    /** 中性词池：名气还没起来时的说法。 */
    public static final List<String> NEUTRAL = List.of("taciturn", "lone", "unfamiliar", "unknown_origin", "elusive");

    /** 传言纸每张说几个词。 */
    public static final int CLAIM_MIN = 2;
    public static final int CLAIM_MAX = 3;
    /** 每种口吻的开头套话、添油加醋各备几句（语言键序号从 1 起）。 */
    public static final int OPENERS = 3;
    public static final int EMBELLISHMENTS = 3;
    /** 百分比：一张纸说得不准的机会；不准的里一半张冠李戴、一半说大一档。添油加醋的机会。 */
    public static final int INACCURATE_PERCENT = 35;
    public static final int EMBELLISH_PERCENT = 50;
    private static final int PERCENT = 100;
    private static final long SIDE_SALT = 0x9E3779B97F4A7C15L;

    private RumorRules() { }

    public enum Side {
        PRAISE("praise"), BLAME("blame"), NEUTRAL("neutral");

        public final String key;

        Side(String key) {
            this.key = key;
        }

        List<String> pool() {
            return switch (this) {
                case PRAISE -> RumorRules.PRAISE;
                case BLAME -> RumorRules.BLAME;
                case NEUTRAL -> RumorRules.NEUTRAL;
            };
        }

        Side opposite() {
            return switch (this) {
                case PRAISE -> BLAME;
                case BLAME -> PRAISE;
                case NEUTRAL -> NEUTRAL;
            };
        }
    }

    /** 一个风评词：词键、哪一边、是不是重词（大一号、靠内）。中性词一律淡。 */
    public record Word(String id, Side side, boolean heavy) { }

    /**
     * 江湖上记得的你：账里正分合计、负分合计（取绝对值），开局取向那一笔不算名气。
     * known 为假是取向都还没选、账上也没有一笔。
     */
    public record Renown(boolean known, int praise, int blame, Band band) {
        public int praiseWords() {
            return Math.min(MAX_WORDS_PER_SIDE, praise / POINTS_PER_WORD);
        }

        public int blameWords() {
            return Math.min(MAX_WORDS_PER_SIDE, blame / POINTS_PER_WORD);
        }

        /** 毁誉参半：按默认门槛 {@link #MIXED_MIN_WORDS_EACH}。 */
        public boolean mixed() {
            return mixed(MIXED_MIN_WORDS_EACH);
        }

        /** 褒、贬两边各至少 minWordsEach 个词，净值又落在中立段：毁誉参半。门槛小于 1 按 1 算。 */
        public boolean mixed(int minWordsEach) {
            int least = Math.max(1, minWordsEach);
            return praiseWords() >= least && blameWords() >= least && band == Band.NEUTRAL;
        }

        /**
         * 名气档：0 没名气（江湖上没词可传），1 小有名气，2 名满江湖。按品德绝对值分：中立段只有毁誉参半算 1，
         * 偏正偏邪算 1，侠义邪极算 2。没攒出一个褒贬词的一律 0。
         */
        public int fame() {
            if (praiseWords() + blameWords() == 0) {
                return 0;
            }
            return switch (band) {
                case CHIVALROUS, RUTHLESS -> 2;
                case UPRIGHT, CROOKED -> 1;
                case NEUTRAL -> mixed() ? 1 : 0;
            };
        }
    }

    public static Renown renown(WuxiaJourney journey) {
        var migrated = WuxiaRules.migrate(journey);
        int praise = 0;
        int blame = 0;
        for (var entry : migrated.getLedgerMap().entrySet()) {
            if (entry.getKey().startsWith(WuxiaRules.OPENING + "/")) {
                continue;
            }
            WuxiaEntry booked = entry.getValue();
            if (booked.getDelta() > 0) {
                praise += booked.getDelta();
            } else {
                blame -= booked.getDelta();
            }
        }
        boolean known = !migrated.getPath().isEmpty() || migrated.getLedgerCount() > 0;
        return new Renown(known, praise, blame, Band.of(migrated.getMorality()));
    }

    /**
     * 现在江湖上传你的几个词：褒在前、贬在后，各自重的排头；两边都没词时一两个中性词；没选路也没账时空表。
     * seed 是本人的稳定种子（UUID 两半异或）；挑词按种子加品德段打乱词池再取前几个，同段里只会多添，不会换。
     */
    public static List<Word> words(Renown renown, long seed) {
        var words = new ArrayList<Word>();
        if (!renown.known()) {
            return words;
        }
        words.addAll(pick(Side.PRAISE, renown.praiseWords(), seed, renown.band()));
        words.addAll(pick(Side.BLAME, renown.blameWords(), seed, renown.band()));
        if (words.isEmpty()) {
            int quiet = renown.praise() + renown.blame() > 0 ? NEUTRAL_STIRRED : NEUTRAL_QUIET;
            words.addAll(pick(Side.NEUTRAL, quiet, seed, renown.band()));
        }
        return words;
    }

    public static List<Word> words(WuxiaJourney journey, long seed) {
        return words(renown(journey), seed);
    }

    /** UUID 两半异或成一个种子；两端各自用玩家 UUID 算，不加协议字段。 */
    public static long seed(long mostSignificant, long leastSignificant) {
        return mostSignificant ^ leastSignificant;
    }

    private static List<Word> pick(Side side, int count, long seed, Band band) {
        var order = shuffled(side.pool(), seed, band, side);
        var picked = new ArrayList<Word>();
        for (int i = 0; i < count; i++) {
            boolean heavy = side != Side.NEUTRAL && (i == 0 && count >= ONE_HEAVY || i == 1 && count >= TWO_HEAVY);
            picked.add(new Word(order.get(i), side, heavy));
        }
        return picked;
    }

    private static List<String> shuffled(List<String> pool, long seed, Band band, Side side) {
        var order = new ArrayList<>(pool);
        // 每边每段各自一条稳定的打乱：同段多添词时只是往后多取，不会把已有的换掉。
        Collections.shuffle(order, new Random(seed ^ (band.ordinal() + 1L) * SIDE_SALT ^ side.ordinal()));
        return order;
    }

    /** 写传言纸的人：说书人、对头、受过恩的人。 */
    public enum Voice {
        STORYTELLER("storyteller"), RIVAL("rival"), BENEFICIARY("beneficiary");

        public final String key;

        Voice(String key) {
            this.key = key;
        }

        public static Optional<Voice> of(String key) {
            return Arrays.stream(values()).filter(voice -> voice.key.equals(key)).findFirst();
        }
    }

    /** 纸上说得准不准：照实、张冠李戴（末一个词换成对面词池的）、说大一档。 */
    public enum Twist {
        NONE("none"), CROSSED("crossed"), INFLATED("inflated");

        public final String key;

        Twist(String key) {
            this.key = key;
        }

        public static Optional<Twist> of(String key) {
            return Arrays.stream(values()).filter(twist -> twist.key.equals(key)).findFirst();
        }
    }

    /**
     * 一张传言纸的内容：口吻、第几句开头套话（1 起）、说的几个词键、准不准、第几句添油加醋（0 是没有）。
     * 纸上只存这些，读的时候按读者的语言拼字。
     */
    public record Paper(Voice voice, int opener, List<String> words, Twist twist, int embellishment) {
        public Paper {
            words = List.copyOf(words);
        }
    }

    /**
     * 照现在的风评写一张纸；只有中性词（没名气）时不写。说的词从褒贬词里挑两三个，重词先挑；
     * 不准的纸按比例把末一个词换成对面池里的词，或整句说大一档。
     */
    public static Optional<Paper> compose(List<Word> words, RandomGenerator random) {
        var pool = words.stream().filter(word -> word.side() != Side.NEUTRAL).toList();
        if (pool.isEmpty()) {
            return Optional.empty();
        }
        boolean praised = pool.stream().anyMatch(word -> word.side() == Side.PRAISE);
        boolean blamed = pool.stream().anyMatch(word -> word.side() == Side.BLAME);
        Voice voice = voice(praised, blamed, random);
        var claim = claim(pool, random);
        Twist twist = Twist.NONE;
        if (random.nextInt(PERCENT) < INACCURATE_PERCENT) {
            twist = random.nextBoolean() ? Twist.CROSSED : Twist.INFLATED;
        }
        if (twist == Twist.CROSSED) {
            Side last = side(claim.getLast());
            var others = new ArrayList<>(last.opposite().pool());
            others.removeAll(claim);
            claim.set(claim.size() - 1, others.get(random.nextInt(others.size())));
        }
        int opener = 1 + random.nextInt(OPENERS);
        int embellishment = random.nextInt(PERCENT) < EMBELLISH_PERCENT ? 1 + random.nextInt(EMBELLISHMENTS) : 0;
        return Optional.of(new Paper(voice, opener, claim, twist, embellishment));
    }

    private static Voice voice(boolean praised, boolean blamed, RandomGenerator random) {
        // 只有好名声时不会是对头写的，只有恶名时不会是受过恩的人写的；毁誉参半三种都有。
        if (praised && blamed) {
            return Voice.values()[random.nextInt(Voice.values().length)];
        }
        Voice other = praised ? Voice.BENEFICIARY : Voice.RIVAL;
        return random.nextBoolean() ? Voice.STORYTELLER : other;
    }

    private static List<String> claim(List<Word> pool, RandomGenerator random) {
        int size = Math.min(pool.size(), CLAIM_MIN + random.nextInt(CLAIM_MAX - CLAIM_MIN + 1));
        var heavy = new ArrayList<>(pool.stream().filter(Word::heavy).map(Word::id).toList());
        var light = new ArrayList<>(pool.stream().filter(word -> !word.heavy()).map(Word::id).toList());
        Collections.shuffle(heavy, Random.from(random));
        Collections.shuffle(light, Random.from(random));
        var claim = new ArrayList<String>();
        heavy.stream().limit(size).forEach(claim::add);
        light.stream().limit(size - claim.size()).forEach(claim::add);
        return claim;
    }

    /** 词键属于哪个池；不在任何池里的当中性。 */
    public static Side side(String word) {
        if (PRAISE.contains(word)) {
            return Side.PRAISE;
        }
        return BLAME.contains(word) ? Side.BLAME : Side.NEUTRAL;
    }

    /**
     * 城镇地上刷传言纸的节奏（推荐值，列给用户定）：每档的检查间隔、同一城镇同时最多几张、本人两张之间的冷却。
     * 名气越大越常见；0 档不刷。
     */
    public enum Cadence {
        QUIET(0, 0, 0, 0), KNOWN(1, 1, 2 * WuxiaRules.DAY, 15), FAMOUS(2, 2, WuxiaRules.DAY, 30);

        public final int fame;
        /** 同一城镇（同一片村子范围）同时躺着的传言纸上限。 */
        public final int perTown;
        /** 本人上一张刷出来以后，至少隔多少刻才刷下一张。 */
        public final long cooldown;
        /** 冷却过了以后，每次检查刷出的百分比。 */
        public final int chance;

        Cadence(int fame, int perTown, long cooldown, int chance) {
            this.fame = fame;
            this.perTown = perTown;
            this.cooldown = cooldown;
            this.chance = chance;
        }

        public static Cadence of(int fame) {
            return Arrays.stream(values()).filter(cadence -> cadence.fame == fame).findFirst().orElse(FAMOUS);
        }

        /**
         * 这一次检查能不能给本人刷一张：有名气、冷却过了、这片城镇没满、掷中。last 是本人上一张刷出的游戏刻，
         * 从没刷过时传负数。
         */
        public boolean due(long now, long last, int lying, int roll) {
            if (this == QUIET || lying >= perTown) {
                return false;
            }
            if (last >= 0 && now - last < cooldown) {
                return false;
            }
            return roll < chance;
        }
    }
}
