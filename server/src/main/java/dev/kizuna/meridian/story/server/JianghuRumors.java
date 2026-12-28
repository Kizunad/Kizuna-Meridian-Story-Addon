package dev.kizuna.meridian.story.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/**
 * 村钟边听来的传闻：从江湖人物账本近一段日子记下的事里挑几条。
 *
 * <p>挑哪几条、用哪一种说法都只看世界种子、人物、这件事的种类和今天是哪一日：同一天在同一个世界点多少次钟，
 * 听到的是同样的话；换一天换一批。这里不碰世界，账本里的事由调用方取来。</p>
 */
public final class JianghuRumors {
    /** 多少个世界日以内的事还有人说（含今天）。 */
    public static final int FRESH_DAYS = 30;
    /** 点一次钟至多听到几条。 */
    public static final int LIMIT = 2;

    private JianghuRumors() {
        // 纯静态。
    }

    /**
     * 养伤的人还要养 left 日（含今天）时，旁人看得出的大概：今天是最后一日说「明日就行」，再有两三日说「还得几日」，
     * 更久说「得多等些日子」。语言文件里的键是 resting.wait.<档>。
     */
    public static String wait(int left) {
        if (left <= 1) {
            return "soon";
        }
        return left <= 3 ? "days" : "long";
    }

    /** 哪一类事会传开，各有几种说法。结交是两个人之间的事，不传。 */
    public enum Kind {
        LEVEL_UP(2), LEARNED(2), DEFEATED(2), PREVAILED(2), SLAIN(1), DISRUPTED(1);

        /** 这一类事有几种说法；语言文件里的键是 rumor.<种类小写>.<从 1 起的序号>。 */
        public final int variants;
        public final String key;

        Kind(int variants) {
            this.variants = variants;
            this.key = name().toLowerCase(Locale.ROOT);
        }
    }

    /** 账本里的一件事：哪位人物（人物键）、哪一类、哪一日、另一头是谁（玩家 UUID，和玩家无关的为空串）。 */
    public record Item(String character, Kind kind, long day, String other) {
        public Item(String character, Kind kind, long day) {
            this(character, kind, day, "");
        }
    }

    /** 挑中的一条传闻：说的是哪件事，用第几种说法（从 1 起）。 */
    public record Rumor(Item item, int variant) {
        /** 语言文件里这条说法的键尾。 */
        public String key() {
            return "rumor." + item.kind().key + "." + variant;
        }

        /** 点得出名的说法的键尾：只有赢了他的那一类点名（G-029），输了的留面子，动手伤人、搅场的不点。 */
        public String namedKey() {
            return "rumor." + item.kind().key + ".named." + variant;
        }

        public boolean names() {
            return item.kind() == Kind.DEFEATED && !item.other().isEmpty();
        }
    }

    /**
     * 从这些事里挑今天的传闻。只认近 {@link #FRESH_DAYS} 日（含今天）的；同一位人物的同一类事只算最近的一件，
     * 每位人物至多占一条，免得两条都在说同一个人。
     */
    public static List<Rumor> pick(List<Item> items, long seed, long today) {
        var latest = new LinkedHashMap<String, Item>();
        for (Item item : items) {
            if (item.day() > today || item.day() <= today - FRESH_DAYS) {
                continue;
            }
            latest.merge(item.character() + "/" + item.kind(), item, (old, fresh) -> fresh.day() > old.day() ? fresh : old);
        }
        var ranked = new ArrayList<>(latest.values());
        ranked.sort(Comparator.comparingLong((Item item) -> score(item, seed, today) ^ Long.MIN_VALUE)
                .thenComparing(Item::character).thenComparing(Item::kind));
        var rumors = new ArrayList<Rumor>();
        var told = new ArrayList<String>();
        for (Item item : ranked) {
            if (rumors.size() == LIMIT) {
                break;
            }
            if (told.contains(item.character())) {
                continue;
            }
            told.add(item.character());
            int variant = (int) Long.remainderUnsigned(score(item, seed, today) >>> 32, item.kind().variants) + 1;
            rumors.add(new Rumor(item, variant));
        }
        return rumors;
    }

    private static long score(Item item, long seed, long today) {
        // 世界种子、人物键、世界日，再掺进事情的种类，免得同一位人物的两类事总是并排。
        return mix(seed ^ item.character().hashCode() ^ today ^ ((long) (item.kind().ordinal() + 1) << 40));
    }

    /** SplitMix64 的一步。 */
    static long mix(long value) {
        long z = value + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
