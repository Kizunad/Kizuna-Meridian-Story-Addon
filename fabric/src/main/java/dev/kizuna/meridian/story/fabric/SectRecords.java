package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.SectRecord;
import dev.kizuna.meridian.story.server.SectRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import net.minecraft.server.level.ServerPlayer;

/** 师门记录在身体存档里的入口：读本人这一份，按 {@link SectRules} 算出下一份再写回；写进身体才算成。 */
final class SectRecords {
    /** 外传以后，执事最早一个、最晚两个在线日以后来问。 */
    static final long STEWARD_EARLIEST = MountainEncounters.DAY;
    private final StoryStore store;

    SectRecords(StoryStore store) {
        this.store = store;
    }

    /** 此刻算规则要用的几样：师门记录、品德、资质、在线刻和在线日。 */
    record Now(SectRecord record, int morality, int aptitude, long ticks, long day) { }

    Optional<Now> read(ServerPlayer player) {
        return store.read(player).map(SectRecords::now);
    }

    private static Now now(StoryStore.View view) {
        var journey = WuxiaRules.ladder(view.progress().getWuxia());
        return new Now(view.progress().getSect(), journey.getMorality(), journey.getAptitude(),
                view.facts().ticks(), WuxiaRecord.day(view));
    }

    /** 规则不受理时返回假，进度原样不写。 */
    boolean change(ServerPlayer player, BiFunction<SectRecord, Now, Optional<SectRecord>> step) {
        return store.change(player, view -> step.apply(view.progress().getSect(), now(view))
                .map(next -> view.progress().toBuilder().setSect(next).build())
                .orElse(view.progress()));
    }

    /** 亲授的传了出去：排执事来问。时候按这个人和这一天定，同一回重算不变。 */
    boolean leaked(ServerPlayer player) {
        return change(player, (record, now) -> {
            long spread = Math.floorMod(player.getUUID().getLeastSignificantBits() ^ now.day(), MountainEncounters.DAY);
            return SectRules.leaked(record, now.ticks() + STEWARD_EARLIEST + spread);
        });
    }

    /**
     * 把一式教给别人（指点上门的后辈）：是师父亲授的就算外传。给教人的那一处调，返回这一下有没有算上。
     */
    boolean passedOn(ServerPlayer player, String form) {
        return read(player).filter(now -> SectRules.taught(now.record(), form)).isPresent() && leaked(player);
    }

    /** 抄本的主人在线就当场排上，不在线先记进世界存档，等他上线再排。 */
    void copyLeaked(net.minecraft.server.MinecraftServer server, UUID owner) {
        var player = server.getPlayerList().getPlayer(owner);
        if (player == null || read(player).isEmpty()) {
            SectLeaks.get(server).add(owner);
        } else {
            leaked(player);
        }
    }
}
