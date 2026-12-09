package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.inventoryui.theme.ThemeTokens;
import dev.kizuna.meridian.story.fabric.OriginGoalNotices.Goals;
import dev.kizuna.meridian.story.fabric.client.JianghuSections.Row;
import dev.kizuna.meridian.story.server.OriginGoals;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/**
 * 「江湖」窗里出身目标那一节，排在品德上面：透露以前只有出身卡上那句来历；透露以后总目标一行，
 * 做成的阶段各一行打勾，再一行「当前」。还没做成的「起步」透露前后都排在这一节最后，各一行。
 * 没有目标的出身（还没选、别家出身）这一节不占行。
 */
final class GoalSection implements JianghuSections.Section {
    /** 在品德那一节（{@link JianghuSections#SHEET_ORDER}）上面：先看这一生要去做什么。 */
    static final int ORDER = 20;
    private static final String DONE_MARK = "✔ ";

    @Override
    public List<Row> rows() {
        return rows(StoryGoals.current());
    }

    static List<Row> rows(Goals goals) {
        var rows = new ArrayList<Row>();
        if (!goals.present()) {
            return rows;
        }
        if (goals.revealed()) {
            rows.add(new Row(Component.translatable(OriginGoals.goalKey(goals.origin())), ThemeTokens.TEXT));
            for (String stage : goals.done()) {
                var done = Component.literal(DONE_MARK)
                        .append(Component.translatable(OriginGoals.stageKey(goals.origin(), stage)));
                rows.add(new Row(done, ThemeTokens.MUTED_TEXT));
            }
            rows.add(new Row(StoryGoals.now(goals), ThemeTokens.ACCENT));
        } else {
            // 还没透露：只有出身卡上那句来历，不露总目标，也没有阶段。
            rows.add(new Row(StoryGoals.now(goals), ThemeTokens.TEXT));
        }
        for (String step : goals.opening()) {
            rows.add(new Row(Component.translatable(OriginGoals.openingKey(goals.origin(), step)),
                    ThemeTokens.ACCENT));
        }
        return rows;
    }

    @Override
    public Optional<Component> summary() {
        // 收小以后那一行：有目标就写目标这边的一句，没有就让给品德那一节。
        var goals = StoryGoals.current();
        return goals.present() ? Optional.of(StoryGoals.summary(goals)) : Optional.empty();
    }

    @Override
    public Runnable listen(Runnable changed) {
        return StoryGoals.listen(goals -> changed.run());
    }
}
