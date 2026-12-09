package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.LineState;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.OriginQuest;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;

/**
 * 各出身长线共用的记账：记下已透露，并开起透露后头一段新内容的那条线。
 * 透露那一幕各演各的（人、物、话都不同），见 {@link GraveQuest}、{@link FateQuest}。
 */
final class OriginQuests {
    private OriginQuests() { }

    /** 记成已透露，开起 line 的首章；已经开过的线不重开。 */
    static Progress.Builder reveal(Progress.Builder progress, long now, String line, String chapter) {
        progress.setQuest(OriginQuest.newBuilder().setRevealed(true).setRevealedAt(now));
        if (!progress.containsLines(line)) {
            progress.putLines(line, LineState.newBuilder()
                    .setStartedAt(now)
                    .setEnteredAt(now)
                    .setRevision(1)
                    .setChapter(chapter)
                    .build());
        }
        return progress;
    }
}
