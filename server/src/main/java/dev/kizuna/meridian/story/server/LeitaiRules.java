package dev.kizuna.meridian.story.server;

import java.util.SplittableRandom;

/** 论剑观武台的落签：哪座村子旁边有台。同一世界种子、同一座村子总得同一结果，重进与重载都不重抽。 */
public final class LeitaiRules {
    /** 随包默认：三座村子里一座有台。 */
    public static final Chance DEFAULT = new Chance(1, 3);
    private static final long VILLAGE_SALT = 0xD6E8FEB86659FD93L;

    /** 几率写成分数；分子为零就是关掉，分子等于分母就是村村都有。 */
    public record Chance(int numerator, int denominator) {
        public Chance {
            if (denominator < 1 || numerator < 0 || numerator > denominator) {
                throw new IllegalArgumentException("论剑观武台几率须在 0 与 1 之间：" + numerator + "/" + denominator);
            }
        }
    }

    private LeitaiRules() { }

    /** village 是村子的固定编号（原版村庄取结构起点所在区块）。 */
    public static boolean chosen(long seed, long village, Chance chance) {
        return new SplittableRandom(seed ^ village * VILLAGE_SALT).nextInt(chance.denominator()) < chance.numerator();
    }
}
