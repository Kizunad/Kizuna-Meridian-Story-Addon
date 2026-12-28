package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.protocol.pb.CrisisMessages.CrisisRecord;
import dev.kizuna.meridian.humanoid.server.CrisisRules;
import dev.kizuna.meridian.humanoid.server.CrisisThreat;
import dev.kizuna.meridian.origin.fabric.Origin;
import dev.kizuna.meridian.origin.fabric.Origins;
import dev.kizuna.meridian.story.server.StoryLine.Chapter;
import java.util.Optional;
import java.util.OptionalLong;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * 等仇家上门的那一章，旁白后面补一句还要等多久（重生的仇家要好几天才到，开局没说，走查 R21）。
 * 日子排好了照排好的说，还没排就照出身数据里第一拨最早几天说；天数只往少里说。
 */
final class FeudWait {
    private static final String WAIT = "story.meridian_story.feud.wait";
    private static final String NEAR = "story.meridian_story.feud.near";
    private static final String COUNT = "story.meridian_story.midnight.count.";
    /** 数目的字只备到九；更久的说「少说九天」也不错。 */
    private static final int MOST = 9;

    private FeudWait() { }

    static Optional<Component> of(ServerPlayer player, Chapter chapter, CrisisRecord crisis) {
        return chapter.on().stream().filter(trigger -> trigger.raid() != null && !trigger.raid().feud().isEmpty())
                .map(trigger -> trigger.raid().feud()).findFirst().flatMap(feud -> {
                    var ticks = remaining(crisis, feud);
                    if (ticks.isEmpty()) {
                        ticks = earliest(player, feud);
                    }
                    return ticks.isEmpty() ? Optional.empty() : Optional.of(say(ticks.getAsLong()));
                });
    }

    /** 离这一家下一拨到的刻数；人已经来了按零算，还没开始计日时为空。 */
    static OptionalLong remaining(CrisisRecord crisis, String feud) {
        if (crisis.hasPending() && crisis.getPending().getFeud().equals(feud)) {
            return OptionalLong.of(Math.max(0, crisis.getPending().getStrikeAt() - crisis.getOnlineTicks()));
        }
        return crisis.getFeudsList().stream()
                .filter(entry -> entry.getKey().equals(feud) && entry.getStarted() && !entry.getFinished())
                .mapToLong(entry -> Math.max(0, entry.getDueAt() - crisis.getOnlineTicks())).findFirst();
    }

    /** 出身数据里这一家第一拨最早几天到。仇家的键是「出身 ID#第几条」。 */
    private static OptionalLong earliest(ServerPlayer player, String feud) {
        int mark = feud.lastIndexOf('#');
        return Origins.chosen(player).filter(origin -> mark > 0 && origin.id().toString().equals(feud.substring(0, mark)))
                .stream().flatMap(origin -> origin.threats().stream()).map(Origin.Threat::params)
                .filter(CrisisThreat.class::isInstance).map(CrisisThreat.class::cast)
                .skip(mark < 0 ? 0 : Long.parseLong(feud.substring(mark + 1)))
                .mapToLong(threat -> threat.firstAfterDays().min() * CrisisRules.DAY_TICKS).findFirst();
    }

    static Component say(long ticks) {
        long days = Math.min(MOST, ticks / CrisisRules.DAY_TICKS);
        return days < 2 ? Component.translatable(NEAR)
                : Component.translatable(WAIT, Component.translatable(COUNT + days));
    }
}
