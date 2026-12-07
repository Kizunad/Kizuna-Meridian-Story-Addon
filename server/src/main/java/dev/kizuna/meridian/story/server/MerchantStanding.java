package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * 卖东西的人看声望定价：所有商人共用的一条规则（城镇商人、鬼市各摊、路过的医者、以后的行商）。
 *
 * <p>输入是商人的品性和玩家的声望（本人品德，加上在村里时的村子口碑、对重要人物时的人物好感）；
 * 输出给不给做、价钱倍数（千分比）和该说哪一档话。只算数，不碰世界：玩家看到的是商人的态度，不是这里的数。
 *
 * <p>价钱倍数 = 品德那一项 × 村子口碑 × 人物好感。品德那一项按五段查表：
 * <ul>
 *   <li>正派：品德越高越便宜，侠义段打折最多；偏邪加价，邪极不做；</li>
 *   <li>中立：大多原价，两头极端的加点价；</li>
 *   <li>邪派：正派反过来，品德越低越便宜；偏正加价，侠义不做。</li>
 * </ul>
 */
public final class MerchantStanding {
    /** 原价的千分比。 */
    public static final int PAR = 1000;
    /** 三项乘完以后夹在这个区间里：再好的声望也不白给，再差的（肯做的）也不漫天要价。 */
    public static final int FLOOR = 600;
    public static final int CEILING = 1600;
    /** 原版村民口碑（{@code Villager#getPlayerReputation}）按这个范围截断；每一点口碑折千分之一点五。 */
    public static final int GOSSIP_LIMIT = 100;
    private static final int GOSSIP_STEP_TENTHS = 15;
    /** 人物好感 −100 到 +100；每一点折千分之二。 */
    public static final int AFFINITY_LIMIT = 100;
    private static final int AFFINITY_STEP = 2;
    private static final int TENTHS = 10;

    private MerchantStanding() { }

    /** 商人的品性：玩家从说话和打扮看出来，不贴标签。键用于数据登记。 */
    public enum Leaning {
        UPRIGHT("upright"), NEUTRAL("neutral"), CROOKED("crooked");

        public final String key;

        Leaning(String key) {
            this.key = key;
        }

        public static Optional<Leaning> of(String key) {
            return Arrays.stream(values()).filter(leaning -> leaning.key.equals(key)).findFirst();
        }
    }

    /**
     * 该说哪一档话，从亲到疏：
     * 引为同道（打折最多那一段）、客气（小有优待）、照常、提防（加价）、不做。
     */
    public enum Tone {
        KINDRED("kindred"), WARM("warm"), PLAIN("plain"), WARY("wary"), REFUSE("refuse");

        public final String key;

        Tone(String key) {
            this.key = key;
        }
    }

    /** 玩家的声望。口碑只在村里时有，好感只对重要人物有，其余时候留空、不计。 */
    public record Reputation(int morality, OptionalInt gossip, OptionalInt affinity) {
        public static Reputation of(int morality) {
            return new Reputation(morality, OptionalInt.empty(), OptionalInt.empty());
        }
    }

    /** 品德五段在一类商人那里的一格：倍数和话档。倍数为空就是不做。 */
    private record Cell(int permille, Tone tone) { }

    /**
     * 裁定：serves 为假时 permille 无意义，调用方只说拒绝的话。band 是玩家此刻的品德段，给台词挑「看在你在渡口那件事上」一类的话头。
     */
    public record Verdict(boolean serves, int permille, Tone tone, Band band) {
        /** 商人卖给玩家：底价乘倍数，向上取整，至少一文。 */
        public long ask(long base) {
            requireServes();
            return Math.max(1, Math.ceilDiv(Math.multiplyExact(base, permille), PAR));
        }

        /** 商人收玩家的货：倍数反过来用（越受待见收价越高），向下取整，至少一文。 */
        public long bid(long base) {
            requireServes();
            return Math.max(1, Math.multiplyExact(base, PAR) / permille);
        }

        private void requireServes() {
            if (!serves) {
                throw new IllegalStateException("商人不做这笔生意，没有价钱");
            }
        }
    }

    private static final Map<Leaning, Map<Band, Cell>> TABLE = new EnumMap<>(Leaning.class);

    static {
        put(Leaning.UPRIGHT, Band.CHIVALROUS, 800, Tone.KINDRED);
        put(Leaning.UPRIGHT, Band.UPRIGHT, 900, Tone.WARM);
        put(Leaning.UPRIGHT, Band.NEUTRAL, PAR, Tone.PLAIN);
        put(Leaning.UPRIGHT, Band.CROOKED, 1300, Tone.WARY);
        put(Leaning.UPRIGHT, Band.RUTHLESS, 0, Tone.REFUSE);

        put(Leaning.NEUTRAL, Band.CHIVALROUS, 1100, Tone.WARY);
        put(Leaning.NEUTRAL, Band.UPRIGHT, PAR, Tone.PLAIN);
        put(Leaning.NEUTRAL, Band.NEUTRAL, PAR, Tone.PLAIN);
        put(Leaning.NEUTRAL, Band.CROOKED, PAR, Tone.PLAIN);
        put(Leaning.NEUTRAL, Band.RUTHLESS, 1100, Tone.WARY);

        put(Leaning.CROOKED, Band.CHIVALROUS, 0, Tone.REFUSE);
        put(Leaning.CROOKED, Band.UPRIGHT, 1300, Tone.WARY);
        put(Leaning.CROOKED, Band.NEUTRAL, PAR, Tone.PLAIN);
        put(Leaning.CROOKED, Band.CROOKED, 900, Tone.WARM);
        put(Leaning.CROOKED, Band.RUTHLESS, 800, Tone.KINDRED);
    }

    private static void put(Leaning leaning, Band band, int permille, Tone tone) {
        TABLE.computeIfAbsent(leaning, ignored -> new EnumMap<>(Band.class)).put(band, new Cell(permille, tone));
    }

    /** 品德那一项单独的倍数与话档；拒绝的格倍数为 0。给测试和配置核对用。 */
    public static int moralityPermille(Leaning leaning, Band band) {
        return TABLE.get(leaning).get(band).permille();
    }

    public static Verdict judge(Leaning leaning, Reputation reputation) {
        var band = Band.of(Math.clamp(reputation.morality(), WuxiaRules.MORALITY_MIN, WuxiaRules.MORALITY_MAX));
        var cell = TABLE.get(leaning).get(band);
        if (cell.tone() == Tone.REFUSE) {
            return new Verdict(false /* serves */, 0, Tone.REFUSE, band);
        }
        long permille = cell.permille();
        permille = permille * gossipPermille(reputation.gossip()) / PAR;
        permille = permille * affinityPermille(reputation.affinity()) / PAR;
        int clamped = Math.clamp(permille, FLOOR, CEILING);
        return new Verdict(true /* serves */, clamped, cell.tone(), band);
    }

    /** 村子口碑：好口碑便宜，坏口碑贵。不在村里时不计。 */
    static int gossipPermille(OptionalInt gossip) {
        if (gossip.isEmpty()) {
            return PAR;
        }
        int clamped = Math.clamp(gossip.getAsInt(), -GOSSIP_LIMIT, GOSSIP_LIMIT);
        return PAR - clamped * GOSSIP_STEP_TENTHS / TENTHS;
    }

    /** 人物好感：对重要人物才有。 */
    static int affinityPermille(OptionalInt affinity) {
        if (affinity.isEmpty()) {
            return PAR;
        }
        int clamped = Math.clamp(affinity.getAsInt(), -AFFINITY_LIMIT, AFFINITY_LIMIT);
        return PAR - clamped * AFFINITY_STEP;
    }
}
