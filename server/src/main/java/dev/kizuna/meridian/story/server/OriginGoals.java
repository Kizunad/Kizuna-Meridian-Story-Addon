package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.LineState;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 三个发布出身各自的长线：一桩悬着的事（用户 12-04「那几个开局需要有一个长期任务，比如找到养父的死因」）。
 *
 * <p>开局不久由世界里的人或物透露出来，透露以前「江湖」窗的目标一节只显示出身卡上那句来历钩子，透露以后换成总目标和阶段。
 * 透露记在 {@code Progress.quest}；阶段只读各线已有的进度，这些字段做成以后不会倒回去，所以已成阶段只增不减。
 * 「当前」是按先后排第一个还没做成的阶段；玩家跳着做也照样打勾。不追也不卡任何东西。</p>
 */
public final class OriginGoals {
    public static final String ORDINARY = "meridian_story:ordinary";
    public static final String LONE_STAR = "meridian_story:lone_star";
    public static final String GRAVE_KEEPER = "meridian_story:grave_keeper";
    /** 重生归来的出身包在 Humanoid-Threatening，长线照样记在这里。 */
    public static final String REBORN = "meridian_humanoid:reborn";
    /** 孤星的批命一线：火边批命、同镖师走路、破幡庙、读手札定收煞或镇煞。 */
    static final String FATE_LINE = "meridian_story:lone_star_fate";
    /** 守墓人长线的头一段新内容：村钟边打听来的那桩旧闻，由透露那一幕开起。 */
    public static final String GRAVE_RUMOR_LINE = "meridian_story:grave_rumor";
    /** 孤星长线的头一段新内容：村钟边打听来的那个找孩子的人，由透露那一幕开起。 */
    public static final String FATE_RUMOR_LINE = "meridian_story:fate_rumor";
    /** 陈恪口授的《寻隙剑谱》式数，按卷内顺序每式一位。 */
    static final int RIVAL_FORMS = 3;
    static final int ALL_TAUGHT = (1 << RIVAL_FORMS) - 1;
    private static final String HOOK_SUFFIX = ".hook";

    /** 一个阶段：稳定的英文 ID（也是语言键的末段），和按进度判断做没做成。 */
    public record Stage(String id, Predicate<Progress> done) { }

    public record Goal(String origin, List<Stage> stages) { }

    /**
     * 某人此刻的长线进展。没透露时 done 为空、current 为空串，「江湖」窗的目标一节只显示来历钩子。
     * 透露以后 done 按阶段先后排；current 为空串表示这一版能走的阶段都做成了。
     */
    public record Standing(String origin, boolean revealed, List<String> done, String current) {
        public boolean finished() {
            return revealed && current.isEmpty();
        }
    }

    /** 从上一份到这一份的变化：刚透露，和新做成的阶段（按先后）。 */
    public record Change(boolean revealed, List<String> stages) {
        public static final Change NONE = new Change(false, List.of());
    }

    /** 起步：跟村里拳师学会一卷拳。 */
    public static final String FIST = "fist";
    /** 起步：带着路引去剑冢，头一回替养父祭扫。 */
    public static final String SWEEP = "sweep";
    /** 起步：照前世的法子吐纳，开出头一条经脉。 */
    public static final String BREATHE = "breathe";
    /** 每个出身都要有起步，漏写了 OriginGoalsTest 会报。 */
    private static final Map<String, List<String>> OPENINGS = Map.of(
            ORDINARY, List.of(FIST),
            LONE_STAR, List.of(FIST),
            GRAVE_KEEPER, List.of(SWEEP),
            REBORN, List.of(BREATHE));

    // 平常出身暂按「老汤淡了」、重生暂按「溯息经残方」，透露那一幕都要等新人物，阶段先空着；孤星按候选一「身世」暂定，
    // 头一段是新做的旧闻，后三段挂批命一线的已有节点；守墓人按候选一「死因」，头一段是新做的旧闻，后两段挂陈恪。
    private static final Map<String, Goal> GOALS = Map.of(
            ORDINARY, new Goal(ORDINARY, List.of()),
            REBORN, new Goal(REBORN, List.of()),
            LONE_STAR, new Goal(LONE_STAR, List.of(
                    new Stage("rumor", progress -> ended(progress, FATE_RUMOR_LINE)),
                    new Stage("walking", progress -> passed(progress, FATE_LINE, "walking")),
                    new Stage("temple", progress -> passed(progress, FATE_LINE, "temple")),
                    new Stage("decision", progress -> ended(progress, FATE_LINE)))),
            GRAVE_KEEPER, new Goal(GRAVE_KEEPER, List.of(
                    new Stage("rumor", progress -> ended(progress, GRAVE_RUMOR_LINE)),
                    new Stage("duel", progress -> progress.getGrave().getRivalWon()),
                    new Stage("taught", progress -> progress.getGrave().getRivalTaught() == ALL_TAUGHT))));

    private OriginGoals() { }

    /** 有长线的全部出身。 */
    static Set<String> origins() {
        return GOALS.keySet();
    }

    public static Optional<Goal> of(String origin) {
        return Optional.ofNullable(GOALS.get(origin));
    }

    public static Optional<Standing> standing(String origin, Progress progress) {
        // 没透露时什么阶段都不露；透露以后逐个阶段对进度，做成的按先后收进 done，第一个没做成的是当前。
        var goal = GOALS.get(origin);
        if (goal == null) {
            return Optional.empty();
        }
        if (!progress.getQuest().getRevealed()) {
            return Optional.of(new Standing(origin, false, List.of(), ""));
        }
        var done = new ArrayList<String>();
        String current = "";
        for (var stage : goal.stages()) {
            if (stage.done().test(progress)) {
                done.add(stage.id());
            } else if (current.isEmpty()) {
                current = stage.id();
            }
        }
        return Optional.of(new Standing(origin, true, List.copyOf(done), current));
    }

    /**
     * 从 before 到 after 的变化。换了出身或没有 before（进服头一份是基线）时不算变化。
     * 刚透露的那一份只报透露，不把透露前已经做成的阶段当成新做成的。
     */
    public static Change change(Optional<Standing> before, Standing after) {
        if (before.isEmpty() || !before.get().origin().equals(after.origin())) {
            return Change.NONE;
        }
        if (!before.get().revealed()) {
            return new Change(after.revealed(), List.of());
        }
        var known = before.get().done();
        return new Change(false, after.done().stream().filter(stage -> !known.contains(stage)).toList());
    }

    /** 出身卡上、透露以前「江湖」窗的目标一节里那句来历钩子：origin.命名空间.路径.hook。 */
    public static String hookKey(String origin) {
        return prefix("origin", origin) + HOOK_SUFFIX;
    }

    /** 透露以后的总目标：goal.命名空间.路径。 */
    public static String goalKey(String origin) {
        return prefix("goal", origin);
    }

    /** 阶段的语言键：goal.命名空间.路径.阶段。 */
    public static String stageKey(String origin, String stage) {
        return goalKey(origin) + "." + stage;
    }

    /** 阶段达成时横幅上那句话：阶段键后加 .done。 */
    public static String bannerKey(String origin, String stage) {
        return stageKey(origin, stage) + ".done";
    }

    /**
     * 「起步」那几行，按先后：透露前后都显示，做成就收起，不弹横幅。它们是开局的去处，不算长线的阶段；
     * 判定放在 fabric 侧。平常出身和孤星开局不给功法，指向村里拳师（orch 12-04 定）；守墓人先去剑冢，重生先吐纳。
     */
    public static List<String> openings(String origin) {
        return OPENINGS.getOrDefault(origin, List.of());
    }

    /** 「起步」一行的文字键：{@code opening.<命名空间>.<名字>.<一步>}，每个出身各写各的。 */
    public static String openingKey(String origin, String step) {
        return prefix("opening", origin) + "." + step;
    }

    private static String prefix(String kind, String origin) {
        int colon = origin.indexOf(':');
        return kind + "." + origin.substring(0, colon) + "." + origin.substring(colon + 1);
    }

    private static boolean passed(Progress progress, String line, String chapter) {
        // 这一章走出过任一分支（outcomes 按章记下选的哪一支）。
        var state = progress.getLinesMap().get(line);
        return state != null && state.getOutcomesMap().containsKey(chapter);
    }

    private static boolean ended(Progress progress, String line) {
        LineState state = progress.getLinesMap().get(line);
        return state != null && !state.getEnding().isEmpty();
    }
}
