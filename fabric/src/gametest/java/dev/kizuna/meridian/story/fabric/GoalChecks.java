package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.OriginGoalNotices.Goals;
import java.util.List;
import net.minecraft.gametest.framework.GameTestHelper;

/** 出身长线的验收：本人收到的目标包里进展对不对、透露和新做成的阶段有没有、横幅只发了一次。 */
final class GoalChecks {
    private GoalChecks() { }

    static List<Goals> received(StoryPlayer person) {
        return person.packets().filter(Goals.class::isInstance).map(Goals.class::cast).toList();
    }

    /** 已经收到过基线：开局还没透露，只有来历钩子，没有横幅。 */
    static void baseline(GameTestHelper test, StoryPlayer person, String origin) {
        var goals = received(person);
        test.assertTrue(!goals.isEmpty(), "没收到目标基线");
        var first = goals.getFirst();
        test.assertTrue(first.origin().equals(origin), "目标基线出身 " + first.origin());
        test.assertTrue(!first.revealed() && first.done().isEmpty(), "开局就露了长线 " + first);
        test.assertTrue(!first.unveiled() && first.fresh().isEmpty(), "进服的基线弹了横幅 " + first);
    }

    /** 最近一份已透露，当前阶段对；透露的横幅恰好发了一次，而且没有把旧阶段当新的补弹。 */
    static void unveiled(GameTestHelper test, StoryPlayer person, String origin, String current) {
        var goals = received(person);
        test.assertTrue(!goals.isEmpty(), "没收到目标进展");
        var latest = goals.getLast();
        test.assertTrue(latest.origin().equals(origin) && latest.revealed(), "长线没透露 " + latest);
        test.assertTrue(latest.current().equals(current), "当前阶段 " + latest.current() + "，应为 " + current);
        long reveals = goals.stream().filter(Goals::unveiled).count();
        test.assertTrue(reveals == 1, "透露的横幅发了 " + reveals + " 次");
        test.assertTrue(goals.stream().allMatch(sent -> sent.fresh().isEmpty()), "透露时补弹了旧阶段");
    }

    /** 最近一份目标包里还没做成的起步。 */
    static void opening(GameTestHelper test, StoryPlayer person, List<String> steps) {
        var goals = received(person);
        test.assertTrue(!goals.isEmpty(), "没收到目标进展");
        var latest = goals.getLast();
        test.assertTrue(latest.opening().equals(steps), "起步 " + latest.opening() + "，应为 " + steps);
    }

    /** 一直没透露：每一份都只有来历钩子，没有横幅。 */
    static void hidden(GameTestHelper test, StoryPlayer person, String origin) {
        var goals = received(person);
        test.assertTrue(!goals.isEmpty(), "没收到目标进展");
        test.assertTrue(goals.stream().allMatch(sent -> sent.origin().equals(origin) && !sent.revealed()
                && !sent.unveiled() && sent.fresh().isEmpty()), "还没透露就露了长线 " + goals);
    }

    /** 最近一份目标包：做成的阶段、当前阶段都对；这一阶段的横幅恰好发了一次。 */
    static void reached(GameTestHelper test, StoryPlayer person, String origin, List<String> done, String current) {
        var goals = received(person);
        test.assertTrue(!goals.isEmpty(), "没收到目标进展");
        var latest = goals.getLast();
        test.assertTrue(latest.origin().equals(origin), "目标出身 " + latest.origin());
        test.assertTrue(latest.done().equals(done), "做成的阶段 " + latest.done() + "，应为 " + done);
        test.assertTrue(latest.current().equals(current), "当前阶段 " + latest.current() + "，应为 " + current);
        String stage = done.getLast();
        long banners = goals.stream().filter(sent -> sent.fresh().contains(stage)).count();
        test.assertTrue(banners == 1, stage + " 的横幅发了 " + banners + " 次");
    }
}
