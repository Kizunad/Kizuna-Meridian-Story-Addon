package dev.kizuna.meridian.story.fabric;

import com.google.gson.JsonParser;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.api.StoryEncounters.Deed;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;

/** 品德账和时间线的接头：入账的抄一笔、没分的不抄、认得出对谁、老账只抄一回。 */
public final class StoryTimelineGameTest {
    private static final int LIMIT = 1200;
    private static final int TALES = 37;
    private static final String KEEPER = "town_keeper.slain_keeper";

    private static GameTestSequence ready(GameTestHelper test, StoryPlayer person) {
        return PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(StoryEncounters.online(person.player()).isPresent(), "等待剧情进度"));
    }

    @GameTest(maxTicks = LIMIT)
    public void bookedDeedsReachTheTimeline(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person).thenExecute(() -> {
            var player = person.player();
            var server = test.getLevel().getServer();
            StoryEncounters.book(player, new Deed("test/1", "rescued", 4, "test.rescued", ""));
            StoryEncounters.book(player, new Deed("test/2", "passed", 0, "test.passed", ""));
            var deeds = Timeline.deedsOf(server, player.getUUID());
            test.assertTrue(deeds.size() == 1, "该抄一笔，抄了 " + deeds.size());
            var deed = deeds.getFirst();
            test.assertTrue(deed.getType().equals("meridian_story:other_good"), "没登记的缘由归成了 " + deed.getType());
            test.assertTrue(deed.getDetailsOrDefault("reason", "").equals("test.rescued"), "缘由没带上");
            test.assertTrue(deed.getPlace().getX() == player.blockPosition().getX(), "地方不对");
            test.assertFalse(Timeline.once(server, "story/old/" + player.getStringUUID()), "老账没标成抄过");
            person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void aKillingKnowsItsVictim(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person).thenExecute(() -> {
            var player = person.player();
            UUID victim = UUID.randomUUID();
            StoryKillings.record(player, KEEPER, victim, -20);
            StoryKillings.record(player, KEEPER, victim, -20);
            var deeds = Timeline.deedsOf(test.getLevel().getServer(), player.getUUID());
            test.assertTrue(deeds.size() == 1, "同一个人记了 " + deeds.size() + " 笔");
            test.assertTrue(deeds.getFirst().getType().equals("meridian_story:" + KEEPER), "种类不对");
            test.assertTrue(deeds.getFirst().getTarget().equals(victim.toString()), "没认出是对谁");
            person.close();
        }).thenSucceed();
    }

    /** 镇民仓只往品德账里记，这边得认成杀人，不能落进笼统的「别的坏事」。 */
    @GameTest(maxTicks = LIMIT)
    public void aSlainTownspersonIsAKilling(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person).thenExecute(() -> {
            var player = person.player();
            UUID victim = UUID.randomUUID();
            StoryEncounters.book(player, new Deed("townsfolk/" + victim, "slain", -12, "townsfolk.slain", ""));
            var deeds = Timeline.deedsOf(test.getLevel().getServer(), player.getUUID());
            test.assertTrue(deeds.size() == 1, "该抄一笔，抄了 " + deeds.size());
            test.assertTrue(deeds.getFirst().getType().equals("meridian_story:townsfolk.slain"),
                    "镇民的死归成了 " + deeds.getFirst().getType());
            test.assertTrue(deeds.getFirst().getTarget().equals(victim.toString()), "没认出死的是谁");
            person.close();
        }).thenSucceed();
    }

    /** 会有人说起的事，中英文都要有自己的一句，且彼此不同；没人看见的偷抢、杀人不许有人说起。 */
    @GameTest
    public void everyTaleHasItsOwnLine(GameTestHelper test) {
        var mod = FabricLoader.getInstance().getModContainer("meridian_story").orElseThrow();
        var tales = new ArrayList<String>();
        try (var files = Files.list(mod.findPath("data/meridian_story/meridian_timeline/deed").orElseThrow())) {
            for (Path file : files.toList()) {
                var tell = JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("tell");
                if (tell != null) {
                    tales.add(tell.getAsString());
                }
            }
            test.assertTrue(tales.size() == TALES, "该有 " + TALES + " 件事会传开，现有 " + tales.size());
            for (String name : List.of("zh_cn", "en_us")) {
                var lines = JsonParser.parseString(Files.readString(
                        mod.findPath("assets/meridian_story/lang/" + name + ".json").orElseThrow())).getAsJsonObject();
                var said = new HashSet<String>();
                for (String tale : tales) {
                    test.assertTrue(lines.has(tale), name + " 缺一句：" + tale);
                    test.assertTrue(said.add(lines.get(tale).getAsString()), name + " 句子重复：" + tale);
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        for (String quiet : List.of("bequest.slain", "fallen.wrested", "passerby.looted.innocent", "passerby.misled.innocent")) {
            test.assertFalse(tales.contains("timeline.meridian_story.deed." + quiet), "没人看见的事传开了：" + quiet);
        }
        test.succeed();
    }
}
