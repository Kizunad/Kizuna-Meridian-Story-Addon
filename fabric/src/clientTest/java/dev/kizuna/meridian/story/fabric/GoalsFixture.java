package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.OriginGoals;
import dev.kizuna.meridian.story.server.StoryProgress;
import net.minecraft.server.level.ServerPlayer;

/** 目标实拍用：在服务端线程上直接改守墓人的进度，省掉等周前辈来访、陈恪比剑的那几趟。 */
public final class GoalsFixture {
    private GoalsFixture() { }

    /** 像头一回接过断刃那样记成已透露、开起村里那桩旧闻，再记一笔破过陈恪的守架。 */
    public static boolean reveal(ServerPlayer player) {
        var bodies = new StoryBodies();
        var body = bodies.read(player).orElseThrow();
        var progress = StoryProgress.read(body).toBuilder();
        progress.setGrave(progress.getGrave().toBuilder().setRivalWon(true));
        OriginQuests.reveal(progress, 1, GraveQuest.RUMOR_LINE, GraveQuest.RUMOR_CHAPTER);
        return bodies.write(player, body, progress.build());
    }

    /** 村里那桩旧闻听过了。 */
    public static boolean hearRumor(ServerPlayer player) {
        var bodies = new StoryBodies();
        var body = bodies.read(player).orElseThrow();
        var progress = StoryProgress.read(body);
        var heard = progress.getLinesOrThrow(OriginGoals.GRAVE_RUMOR_LINE).toBuilder().setEnding("heard").build();
        return bodies.write(player, body, progress.toBuilder().putLines(OriginGoals.GRAVE_RUMOR_LINE, heard).build());
    }
}
