package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.GraveKeeper;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.LineState;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.OriginQuest;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.Test;
import static org.junit.Assert.*;

public final class OriginGoalsTest {
    private static final Path RESOURCES = Path.of("../fabric/src/main/resources");
    private static final Progress BLANK = Progress.getDefaultInstance();
    private static final OriginQuest REVEALED = OriginQuest.newBuilder().setRevealed(true).setRevealedAt(1).build();

    private static LineState line(String chapter) {
        return LineState.newBuilder().setChapter(chapter).setRevision(1).build();
    }

    private static Progress revealed(Progress progress) {
        return progress.toBuilder().setQuest(REVEALED).build();
    }

    @Test
    public void unrevealedShowsNoStagesEvenWhenTheyAreDone() {
        var grave = GraveKeeper.newBuilder().setRivalWon(true).setRivalTaught(OriginGoals.ALL_TAUGHT);
        var standing = OriginGoals.standing(OriginGoals.GRAVE_KEEPER, BLANK.toBuilder().setGrave(grave).build())
                .orElseThrow();
        assertFalse(standing.revealed());
        assertEquals("没透露时不露阶段", List.of(), standing.done());
        assertEquals("", standing.current());
        assertFalse("没透露不算走完", standing.finished());
    }

    @Test
    public void graveKeeperAsksAroundThenMeetsChenKe() {
        var start = OriginGoals.standing(OriginGoals.GRAVE_KEEPER, revealed(BLANK)).orElseThrow();
        assertEquals(List.of(), start.done());
        assertEquals("透露以后先去村里打听", "rumor", start.current());
        var grave = GraveKeeper.newBuilder().setRivalWon(true).setRivalTaught(OriginGoals.ALL_TAUGHT >> 1);
        var dueled = OriginGoals.standing(OriginGoals.GRAVE_KEEPER,
                revealed(BLANK.toBuilder().setGrave(grave).build())).orElseThrow();
        assertEquals("透露前就破过架的照样打勾", List.of("duel"), dueled.done());
        assertEquals("跳着做时当前仍是最前面没做的", "rumor", dueled.current());
        var heard = line(RumorLines.ASKING).toBuilder().setEnding("heard").build();
        grave.setRivalTaught(OriginGoals.ALL_TAUGHT);
        var all = revealed(BLANK.toBuilder().setGrave(grave).putLines(OriginGoals.GRAVE_RUMOR_LINE, heard).build());
        var standing = OriginGoals.standing(OriginGoals.GRAVE_KEEPER, all).orElseThrow();
        assertEquals(List.of("rumor", "duel", "taught"), standing.done());
        assertTrue(standing.finished());
    }

    @Test
    public void loneStarFollowsTheFateLine() {
        var fate = line("temple").toBuilder().putOutcomes("reading", "pay").putOutcomes("escort", "accompany")
                .putOutcomes("walking", "death");
        var progress = revealed(BLANK.toBuilder().putLines(OriginGoals.FATE_LINE, fate.build()).build());
        var midway = OriginGoals.standing(OriginGoals.LONE_STAR, progress).orElseThrow();
        assertEquals("镖师死在路上也算走完那段路", List.of("walking"), midway.done());
        assertEquals("没去村里打听，当前仍是最前面的那一段", "rumor", midway.current());
        var decided = fate.setChapter("decision").putOutcomes("temple", "win").setEnding("stilled").build();
        var heard = line(RumorLines.ASKING).toBuilder().setEnding("heard").build();
        var finished = progress.toBuilder().putLines(OriginGoals.FATE_LINE, decided)
                .putLines(OriginGoals.FATE_RUMOR_LINE, heard).build();
        var standing = OriginGoals.standing(OriginGoals.LONE_STAR, finished).orElseThrow();
        assertEquals(List.of("rumor", "walking", "temple", "decision"), standing.done());
        assertTrue(standing.finished());
    }

    @Test
    public void ordinaryAndRebornHaveNoStagesYet() {
        for (String origin : List.of(OriginGoals.ORDINARY, OriginGoals.REBORN)) {
            assertFalse(origin + " 没透露以前只有钩子", OriginGoals.standing(origin, BLANK).orElseThrow().revealed());
            var standing = OriginGoals.standing(origin, revealed(BLANK)).orElseThrow();
            assertEquals(List.of(), standing.done());
            assertTrue(origin + " 透露那一幕还没做，透露了也没有可走的阶段", standing.finished());
        }
    }

    @Test
    public void revealingIsItsOwnChangeAndDoesNotReplayOldStages() {
        var grave = BLANK.toBuilder().setGrave(GraveKeeper.newBuilder().setRivalWon(true)).build();
        var hidden = OriginGoals.standing(OriginGoals.GRAVE_KEEPER, grave);
        var shown = OriginGoals.standing(OriginGoals.GRAVE_KEEPER, revealed(grave)).orElseThrow();
        var reveal = OriginGoals.change(hidden, shown);
        assertTrue(reveal.revealed());
        assertEquals("透露前做成的阶段不补弹横幅", List.of(), reveal.stages());
        var taught = revealed(grave.toBuilder()
                .setGrave(grave.getGrave().toBuilder().setRivalTaught(OriginGoals.ALL_TAUGHT)).build());
        var after = OriginGoals.standing(OriginGoals.GRAVE_KEEPER, taught).orElseThrow();
        var step = OriginGoals.change(Optional.of(shown), after);
        assertFalse(step.revealed());
        assertEquals(List.of("taught"), step.stages());
        assertEquals("进服第一次算是基线", OriginGoals.Change.NONE, OriginGoals.change(Optional.empty(), after));
        var other = OriginGoals.standing(OriginGoals.ORDINARY, BLANK);
        assertEquals("换了出身不补发", OriginGoals.Change.NONE, OriginGoals.change(other, after));
        assertEquals("没变化", OriginGoals.Change.NONE, OriginGoals.change(Optional.of(after), after));
    }

    @Test
    public void everyOriginHasAnOpeningWithItsOwnWords() throws IOException {
        // 新出身漏写起步、漏写文字，或根本没登进长线，都在这里报。
        Set<String> origins = new TreeSet<>(OriginGoals.origins());
        try (var shipped = Files.list(RESOURCES.resolve("data/meridian_story/meridian_origin/origin"))) {
            shipped.map(file -> "meridian_story:" + file.getFileName().toString().replace(".json", ""))
                    .forEach(origins::add);
        }
        for (String lang : List.of("zh_cn", "en_us")) {
            String words = Files.readString(RESOURCES.resolve("assets/meridian_story/lang/" + lang + ".json"));
            for (String origin : origins) {
                assertTrue(origin + " 没有长线", OriginGoals.of(origin).isPresent());
                assertFalse(origin + " 没有起步", OriginGoals.openings(origin).isEmpty());
                for (String step : OriginGoals.openings(origin)) {
                    String key = OriginGoals.openingKey(origin, step);
                    assertTrue(lang + " 少了 " + key, words.contains("\"" + key + "\": \""));
                }
            }
        }
    }

    @Test
    public void openingsSuitTheOrigin() {
        assertEquals(List.of(OriginGoals.FIST), OriginGoals.openings(OriginGoals.ORDINARY));
        assertEquals(List.of(OriginGoals.FIST), OriginGoals.openings(OriginGoals.LONE_STAR));
        assertEquals("守墓人先去祭扫", List.of(OriginGoals.SWEEP), OriginGoals.openings(OriginGoals.GRAVE_KEEPER));
        assertEquals("重生先吐纳", List.of(OriginGoals.BREATHE), OriginGoals.openings(OriginGoals.REBORN));
        assertEquals("opening.meridian_story.lone_star.fist",
                OriginGoals.openingKey(OriginGoals.LONE_STAR, OriginGoals.FIST));
    }

    @Test
    public void unknownOriginsHaveNoGoal() {
        assertTrue(OriginGoals.standing("meridian_humanoid:wanderer", BLANK).isEmpty());
        assertTrue(OriginGoals.standing("", BLANK).isEmpty());
    }

    @Test
    public void keysFollowTheOriginCardPrefix() {
        assertEquals("origin.meridian_story.grave_keeper.hook", OriginGoals.hookKey(OriginGoals.GRAVE_KEEPER));
        assertEquals("goal.meridian_story.grave_keeper", OriginGoals.goalKey(OriginGoals.GRAVE_KEEPER));
        assertEquals("origin.meridian_humanoid.reborn.hook", OriginGoals.hookKey(OriginGoals.REBORN));
        assertEquals("goal.meridian_story.lone_star.temple", OriginGoals.stageKey(OriginGoals.LONE_STAR, "temple"));
        assertEquals("goal.meridian_story.grave_keeper.duel.done",
                OriginGoals.bannerKey(OriginGoals.GRAVE_KEEPER, "duel"));
    }

    /** 测试里不依赖 fabric 侧的章名常量。 */
    private static final class RumorLines {
        static final String ASKING = "asking";
    }
}
