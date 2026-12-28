package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.HearsayRules;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Place;
import dev.kizuna.meridian.timeline.server.Report;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * 品德账和时间线的接头：新入品德账的每一笔抄进事迹账，由它改掉后面要发生的事；品德和名气仍只在剧情里算。
 * 每名玩家头一次读到剧情进度时，把账上已有的抄成老账，老账没有后果。
 */
final class StoryTimeline {
    private static final String TYPE = "meridian_story:";
    /** 别的仓记了品德、这里还没有单独登记的缘由。 */
    private static final String OTHER_GOOD = TYPE + "other_good";
    private static final String OTHER_BAD = TYPE + "other_bad";
    private static final String REASON = "reason";
    private static final int LOOK_TICKS = 100;

    private StoryTimeline() { }

    static void register(StoryStore store) {
        // 冲着人的日子和访客、路上来人用同一个钟。
        Timeline.onlineClock(StoryEncounters::online);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % LOOK_TICKS == 0) {
                server.getPlayerList().getPlayers().forEach(player -> store.read(player)
                        .ifPresent(view -> copyOld(player, view.progress().getWuxia())));
            }
        });
    }

    /** 写档成功以后调：新入账的几笔抄过去，早先瞒着的传开了也说一声。头一笔之前先把老账抄了，免得老账被当成新事。 */
    static void booked(ServerPlayer player, WuxiaJourney before, WuxiaJourney after) {
        if (before == after) {
            return;
        }
        told(player, before, after);
        if (after.getLedgerCount() <= before.getLedgerCount()) {
            return;
        }
        copyOld(player, before);
        MinecraftServer server = player.level().getServer();
        Place here = Timeline.place(player.level(), player.blockPosition(), "");
        after.getLedgerMap().forEach((key, entry) -> {
            if (before.containsLedger(key)) {
                return;
            }
            if (before.getBookedList().contains(key)) {
                // 首段旧档这时才迁进正式账，也算老账。不能看时刻是不是 0：刚进服头一刻做的事也是 0。
                Timeline.remember(server, report(player, key, entry, Place.getDefaultInstance()));
            } else {
                // 没人看见的、遮着脸做的、还没传开的，外人先不知道。
                var report = report(player, key, entry, here).beside(Timeline.companions(player));
                Timeline.record(server, HearsayRules.out(entry) ? report : report.unseen());
            }
        });
    }

    /** 早先记下时外人不知道、这回传开了的几笔。 */
    private static void told(ServerPlayer player, WuxiaJourney before, WuxiaJourney after) {
        before.getLedgerMap().forEach((key, entry) -> {
            var now = after.getLedgerMap().get(key);
            if (!HearsayRules.out(entry) && now != null && HearsayRules.out(now)) {
                Timeline.told(player.level().getServer(), deedKey(player, key));
            }
        });
    }

    private static void copyOld(ServerPlayer player, WuxiaJourney journey) {
        MinecraftServer server = player.level().getServer();
        if (Timeline.once(server, "story/old/" + player.getStringUUID())) {
            journey.getLedgerMap().forEach((key, entry) ->
                    Timeline.remember(server, report(player, key, entry, Place.getDefaultInstance())));
        }
    }

    private static Report report(ServerPlayer player, String key, WuxiaEntry entry, Place place) {
        String type = TYPE + entry.getReason();
        if (!Timeline.knows(player.level().getServer(), type)) {
            type = entry.getNominal() < 0 ? OTHER_BAD : OTHER_GOOD;
        }
        return Report.of(deedKey(player, key), type, player.getStringUUID(), target(key), place)
                .with(Map.of(REASON, entry.getReason()));
    }

    /** 品德账的案号只在一名玩家里不重，事迹账全世界共用，带上他的 UUID。 */
    static String deedKey(ServerPlayer player, String key) {
        return "story/" + player.getStringUUID() + "/" + key;
    }

    /** 案号写成「类别/对方 UUID/行为」的认得出是对谁；路遇用的是场次号，认不出，留空。 */
    private static String target(String key) {
        String[] parts = key.split("/");
        if (parts.length < 2) {
            return "";
        }
        try {
            return UUID.fromString(parts[1]).toString();
        } catch (IllegalArgumentException numbered) {
            return "";
        }
    }
}
