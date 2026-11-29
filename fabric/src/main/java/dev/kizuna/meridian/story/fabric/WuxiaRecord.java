package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import java.util.Optional;
import java.util.function.BiFunction;
import net.minecraft.server.level.ServerPlayer;

/** 江湖路首段的身体存档入口：读本人进度，按规则算出下一份再经剧情进度写回。 */
final class WuxiaRecord {
    private final StoryStore store;

    WuxiaRecord(StoryStore store) {
        this.store = store;
    }

    /** 本人此刻的江湖进度和在线日序。 */
    record Snapshot(WuxiaJourney journey, long day) { }

    Optional<WuxiaJourney> read(ServerPlayer player) {
        return store.read(player).map(view -> view.progress().getWuxia());
    }

    Optional<Snapshot> snapshot(ServerPlayer player) {
        return store.read(player).map(view -> new Snapshot(view.progress().getWuxia(), day(view)));
    }

    /** 本人在线日序，擂约的「次日再约」按它算。 */
    static long day(StoryStore.View view) {
        return Math.floorDiv(view.facts().ticks(), MountainEncounters.DAY);
    }

    /** 规则不受理时返回空，进度原样不写；写进身体才算成交。 */
    boolean change(ServerPlayer player, BiFunction<WuxiaJourney, Long, Optional<WuxiaJourney>> step) {
        return store.change(player, view -> {
            var progress = view.progress();
            return step.apply(progress.getWuxia(), day(view))
                    .map(next -> progress.toBuilder().setWuxia(next).build())
                    .orElse(progress);
        });
    }
}
