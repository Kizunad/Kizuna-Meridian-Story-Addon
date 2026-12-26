package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.meridian.sounds.MeridianSounds;
import dev.kizuna.meridian.story.fabric.OriginGoalNotices;
import dev.kizuna.meridian.story.fabric.OriginGoalNotices.Goals;
import dev.kizuna.meridian.story.server.OriginGoals;
import dev.kizuna.meridian.technique.fabric.client.ScreenBanner;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.network.chat.Component;

/**
 * 客户端手里本人最近一份出身长线进展：「江湖」窗的目标一节和小窗读它；刚透露时弹一条记下总目标的横幅，
 * 包里带新做成的阶段时按先后各弹一条。
 * 断线清空，下一条连接由服务端重新发一份基线。
 */
public final class StoryGoals {
    private static final String BANNER_TITLE = "screen.meridian_story.goal.banner";
    /** 一声钟的余韵：和研习横幅的翻书声分开，取「定了一件事」的意思。 */
    private static final float BELL_VOLUME = 0.6F;
    private static final float BELL_PITCH = 1.0F;
    private static final List<ScreenBanner.Cue> CUES = List.of(
            new ScreenBanner.Cue(MeridianSounds.get("ui.goal.done"), BELL_VOLUME, BELL_PITCH));
    /** 刚透露：低低两声清音，像一件事落进心里；和阶段的钟声、研习的翻书声都分开。 */
    private static final float RESONATE_VOLUME = 0.7F;
    private static final float RESONATE_PITCH = 1.0F;
    private static final List<ScreenBanner.Cue> REVEAL_CUES = List.of(
            new ScreenBanner.Cue(MeridianSounds.get("ui.goal.revealed"), RESONATE_VOLUME, RESONATE_PITCH));
    private static final String REVEALED_TITLE = "screen.meridian_story.goal.revealed";
    private static final String CURRENT = "screen.meridian_story.goal.current";
    private static final String IDLE = "screen.meridian_story.goal.idle";
    private static final Goals NONE = new Goals("", false, List.of(), "", false, List.of(), List.of());
    private static final List<Consumer<Goals>> LISTENERS = new ArrayList<>();
    private static Goals current = NONE;

    private StoryGoals() { }

    static void initialize() {
        // 26.2 的收包回调已在客户端主线程上。
        ClientPlayNetworking.registerGlobalReceiver(OriginGoalNotices.GOALS, (goals, context) -> receive(goals));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> receive(NONE)));
        JianghuSections.register(GoalSection.ORDER, new GoalSection());
    }

    /** 本人此刻的目标进展；没有目标时 present() 为假。 */
    public static Goals current() {
        return current;
    }

    /** 进展变了就通知；「江湖」窗开着时目标那一节用它刷新。返回撤销登记的动作。 */
    static Runnable listen(Consumer<Goals> listener) {
        LISTENERS.add(listener);
        return () -> LISTENERS.remove(listener);
    }

    static void receive(Goals goals) {
        current = goals;
        if (goals.unveiled()) {
            // 透露那一幕在世界里已经演过了；横幅只把总目标记一笔，不另作说明。
            var headline = Component.translatable(OriginGoals.goalKey(goals.origin()));
            ScreenBanner.show(new ScreenBanner.Entry(Component.translatable(REVEALED_TITLE), headline,
                    Component.empty(), REVEAL_CUES));
        }
        for (String stage : goals.fresh()) {
            var headline = Component.translatable(OriginGoals.stageKey(goals.origin(), stage));
            var line = Component.translatable(OriginGoals.bannerKey(goals.origin(), stage));
            ScreenBanner.show(new ScreenBanner.Entry(Component.translatable(BANNER_TITLE), headline, line, CUES));
        }
        List.copyOf(LISTENERS).forEach(listener -> listener.accept(goals));
    }

    /** 收起时那一行：透露以前有还没做成的起步，就写最前面那一步，不写来历；其余同 {@link #now}。 */
    static Component summary(Goals goals) {
        if (!goals.revealed() && !goals.opening().isEmpty()) {
            return Component.translatable(OriginGoals.openingKey(goals.origin(), goals.opening().getFirst()));
        }
        return now(goals);
    }

    /**
     * 「江湖」窗目标那一节的「当前」一行：透露以前是出身卡上那句来历；透露以后是当前阶段，
     * 这一版能走的都走完了就写暂无新线索。
     */
    static Component now(Goals goals) {
        if (!goals.revealed()) {
            return Component.translatable(OriginGoals.hookKey(goals.origin()));
        }
        if (goals.current().isEmpty()) {
            return Component.translatable(IDLE);
        }
        var stage = Component.translatable(OriginGoals.stageKey(goals.origin(), goals.current()));
        return Component.translatable(CURRENT, stage);
    }
}
