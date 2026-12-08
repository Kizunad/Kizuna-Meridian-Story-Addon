package dev.kizuna.meridian.story.server;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 入了江湖人物册的人见到一名玩家，先说哪一句：看他和这名玩家之间的账，再看他自己眼下的心境。
 *
 * <p>一次只说一句，先后是：结了仇的、心里有疙瘩的、正在养伤、输过以后加练、新近有长进、有好感。
 * 有的人没有某一句（比如没法和账房比试，他就没有「有疙瘩」那句），轮到时往后找。这里不碰世界。</p>
 */
public final class JianghuGreeting {
    /** 好感到这个数算有好感：当面退一回证钱、输给他一场都够。 */
    public static final int WARM = 5;
    /** 好感低到这个数算有疙瘩：记仇的人输一场、被搅一回场都到。 */
    public static final int COLD = -5;
    /** 学成或升级以后多少个世界日以内（含当天）还算新近。 */
    public static final int GROWN_DAYS = 10;

    private JianghuGreeting() {
        // 纯静态。
    }

    /** 能说的几句，先后就是声明的先后；语言文件里的键尾是 notable.<人物键>.<小写名>。 */
    public enum Line {
        GRUDGE, COLD, RESTING, SPURRED, GROWN, WARM;

        public final String key = name().toLowerCase(Locale.ROOT);
    }

    /**
     * 这一面先说哪一句；没有该说的为空。
     *
     * @param grudge 这名玩家打死过他
     * @param favor 他对这名玩家的好感
     * @param resting 他正在养伤
     * @param spurred 他输过以后正在加练
     * @param grown 他新近学成或升了一式
     * @param written 这位人物写了哪几句
     */
    public static Optional<Line> pick(boolean grudge, int favor, boolean resting, boolean spurred, boolean grown,
                                      Set<Line> written) {
        for (Line line : Line.values()) {
            boolean applies = switch (line) {
                case GRUDGE -> grudge;
                case COLD -> favor <= COLD;
                case RESTING -> resting;
                case SPURRED -> spurred;
                case GROWN -> grown;
                case WARM -> favor >= WARM;
            };
            if (applies && written.contains(line)) {
                return Optional.of(line);
            }
        }
        return Optional.empty();
    }
}
