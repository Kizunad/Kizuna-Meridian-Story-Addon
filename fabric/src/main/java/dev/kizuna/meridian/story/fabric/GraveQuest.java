package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.GraveKeeper;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import dev.kizuna.meridian.story.server.OriginGoals;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * 守墓人的长线：养父真是病死的吗（用户 12-04 举的例子，候选一「死因」）。
 *
 * <p>透露：头一回从周前辈手里接过断刃时，豁口里卡着一点发绿的陈垢；他走前含糊说了一句那盏陈茶。
 * 透露那一刻开起村里那桩旧闻（{@code grave_rumor}）：去有钟的村子向村民打听，能听到当年
 * 山脚下歇过脚的那位客人。后面陈恪讲那一晚、旧药方、山外铁匠铺都还没做，见后续任务书。</p>
 */
final class GraveQuest {
    static final String RUMOR_LINE = OriginGoals.GRAVE_RUMOR_LINE;
    static final String RUMOR_CHAPTER = "asking";
    private static final String PREFIX = "story.meridian_story.grave_quest.";

    private GraveQuest() { }

    /**
     * 交断刃那一次改动：断刃记下、长线记成已透露、村里那桩旧闻开起来。
     * 冢里的记录在这之间变过（别的回调先交了断刃）就不动，等下一刻重来。
     */
    static Progress reveal(StoryStore.View view, GraveKeeper before, GraveKeeper handed) {
        var progress = view.progress();
        if (!GraveVisits.ORIGIN.equals(view.facts().origin()) || !progress.getGrave().equals(before)
                || progress.getQuest().getRevealed()) {
            return progress;
        }
        var update = progress.toBuilder().setGrave(handed);
        OriginQuests.reveal(update, view.facts().ticks(), RUMOR_LINE, RUMOR_CHAPTER);
        return update.build();
    }

    /** 透露那一幕：先是指腹蹭到陈垢的旁白，再是周前辈那句话。他已经不在跟前时，那句话照样落在旁白里。 */
    static void unveil(ServerPlayer player, Entity friend) {
        StoryChat.narrate(player, PREFIX + "residue");
        var hint = Component.translatable(PREFIX + "hint");
        if (friend instanceof LivingEntity speaker && speaker.isAlive()) {
            StoryPoses.talk(speaker);
            HumanoidSpeech.SPOKE.invoker().spoke(speaker, player, hint);
        } else {
            StoryChat.narrate(player, PREFIX + "hint_recalled");
        }
    }

    /** 周前辈死在玩家手里、断刃从他身上掉出来：陈垢那句旁白照旧，他那句话再也听不到，换一句已故的旁白（待 Gemini）。 */
    static void unveilSlain(ServerPlayer player) {
        StoryChat.narrate(player, PREFIX + "residue_slain");
        StoryChat.narrate(player, PREFIX + "hint_slain");
    }
}
