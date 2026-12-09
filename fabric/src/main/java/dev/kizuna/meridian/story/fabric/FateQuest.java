package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.story.server.OriginGoals;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;

/**
 * 孤星的长线：当年是谁给自己批下孤星命（候选一「身世」，暂定，等用户挑）。
 *
 * <p>透露：付了卦钱听完批命，盲眼算命人伸手摸到你衣领里缝着的旧布角，手一抖，认出那针脚。
 * 当时没付钱就走、或者冲他动了手的，等打赢破幡庙那人、拿到手札时，夹页里掉出一张旧纸再透露。
 * 透露那一刻开起村里那桩旧闻（{@code fate_rumor}）。后面老驿卒、外乡大宅、老车夫都还没做，见后续任务书。</p>
 */
final class FateQuest {
    static final String RUMOR_LINE = OriginGoals.FATE_RUMOR_LINE;
    static final String RUMOR_CHAPTER = "asking";
    private static final String PREFIX = "story.meridian_story.fate_quest.";

    private final StoryStore store;

    FateQuest(StoryStore store) {
        this.store = store;
    }

    /** 付钱听完批命以后，他还在跟前：摸到布角、认出针脚。 */
    void afterReading(ServerPlayer player, Mob teller) {
        if (reveal(player)) {
            StoryChat.narrate(player, PREFIX + "collar");
            StoryPoses.talk(teller);
            HumanoidSpeech.SPOKE.invoker().spoke(teller, player, Component.translatable(PREFIX + "stitch"));
        }
    }

    /** 拿到破幡庙的手札时：火边没听完批命的人，从夹页里那张旧纸上知道这件事。 */
    void afterNotebook(ServerPlayer player) {
        if (reveal(player)) {
            StoryChat.narrate(player, PREFIX + "loose_page");
        }
    }

    private boolean reveal(ServerPlayer player) {
        return store.change(player, view -> {
            var progress = view.progress();
            if (!OriginGoals.LONE_STAR.equals(view.facts().origin()) || progress.getQuest().getRevealed()) {
                return progress;
            }
            return OriginQuests.reveal(progress.toBuilder(), view.facts().ticks(), RUMOR_LINE, RUMOR_CHAPTER)
                    .build();
        });
    }
}
