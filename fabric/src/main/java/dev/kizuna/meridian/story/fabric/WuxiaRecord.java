package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WuxiaRules;
import java.util.Optional;
import java.util.function.BiFunction;
import net.minecraft.server.level.ServerPlayer;

/**
 * 江湖路首段的身体存档入口：读本人进度，按规则算出下一份再经剧情进度写回。
 * 读出来的进度先按已有战绩折算好席次存档（{@link WuxiaRules#ladder}）；老档在下一次写回时一并落档。
 */
final class WuxiaRecord {
    private final StoryStore store;

    WuxiaRecord(StoryStore store) {
        this.store = store;
    }

    /** 本人此刻的江湖进度和在线日序。 */
    record Snapshot(WuxiaJourney journey, long day) { }

    Optional<WuxiaJourney> read(ServerPlayer player) {
        return store.read(player).map(view -> WuxiaRules.ladder(view.progress().getWuxia()));
    }

    /** 取向还没定。keeper 是守墓人：首次祭扫过才算到了该问的时候。进度读不到时答否。 */
    boolean unsettled(ServerPlayer player, boolean keeper) {
        return store.read(player).filter(view -> view.progress().getWuxia().getPath().isEmpty()
                && (!keeper || view.progress().getGrave().getFirstSwept())).isPresent();
    }

    /** 外人眼里的江湖进度：没传开的坏事不在里头。 */
    Optional<WuxiaJourney> known(ServerPlayer player) {
        return store.read(player).map(Hearsay::known);
    }

    /** 身体里存着的原样进度，不经折算：测试据此核席次存档真的写进了存档。 */
    Optional<WuxiaJourney> stored(ServerPlayer player) {
        return store.read(player).map(view -> view.progress().getWuxia());
    }

    Optional<Snapshot> snapshot(ServerPlayer player) {
        return store.read(player).map(view -> new Snapshot(WuxiaRules.ladder(view.progress().getWuxia()), day(view)));
    }

    /** 本人在线日序，擂约的「次日再约」按它算。 */
    static long day(StoryStore.View view) {
        return Math.floorDiv(view.facts().ticks(), MountainEncounters.DAY);
    }

    /** 规则不受理时返回空，进度原样不写；写进身体才算成交。 */
    boolean change(ServerPlayer player, BiFunction<WuxiaJourney, Long, Optional<WuxiaJourney>> step) {
        return store.change(player, view -> {
            var progress = view.progress();
            return step.apply(WuxiaRules.ladder(progress.getWuxia()), day(view))
                    .map(next -> progress.toBuilder().setWuxia(next).build())
                    .orElse(progress);
        });
    }
}
