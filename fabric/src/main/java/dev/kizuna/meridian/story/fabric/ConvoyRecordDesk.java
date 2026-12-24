package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.api.ConvoyRecord.Pursuit;
import dev.kizuna.meridian.story.api.ConvoyRecord.Standing;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Roadside;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import java.util.Optional;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.SignBlockEntity;

/** {@link dev.kizuna.meridian.story.api.ConvoyRecord} 的实现：只读写镖车那几案的旧档，不另存东西。 */
public final class ConvoyRecordDesk {
    /** 销过案的记在 followup_outcome 里：牌子还没摘、已经摘了（或早就不在了）。 */
    static final String PARDONED = "pardoned";
    static final String CLEARED = "pardoned_cleared";
    static final String NOTICE = MountainEncounters.PREFIX + EscortCart.KIND + ".notice";
    private static final String AWARD = "award";
    private static final String OWNER = "owner";
    /** 隔这么多刻看一眼有没有牌子要摘。 */
    private static final int SWEEP = 100;
    private static StoryStore store;

    private ConvoyRecordDesk() { }

    static void register(StoryStore progress) {
        store = progress;
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % SWEEP == 0) {
                server.getPlayerList().getPlayers().forEach(ConvoyRecordDesk::takeDown);
            }
        });
    }

    private static Optional<Roadside> road(ServerPlayer player) {
        return store == null ? Optional.empty() : store.read(player).map(view -> view.progress().getRoadside());
    }

    public static Optional<Standing> of(ServerPlayer player) {
        return road(player).map(road -> {
            var cases = road.getMountainHistoryMap().values().stream()
                    .filter(c -> c.getKind().equals(EscortCart.KIND)).toList();
            var pursuits = cases.stream().filter(c -> c.getWarrants() > 0)
                    .map(c -> new Pursuit(c.getActor(), c.getWarrants(), c.getTicket() != 0)).toList();
            return new Standing(pursuits, cases.stream()
                    .anyMatch(c -> c.getPayment().equals(AWARD) || c.getCrateHolder().equals(OWNER)));
        });
    }

    public static boolean pardon(ServerPlayer player, String caseId) {
        boolean pardoned = change(player, caseId, c -> c.getWarrants() > 0 && c.getTicket() == 0,
                c -> c.toBuilder().clearWarrants().clearReturnParty().clearReturnAt()
                        .setFollowupOutcome(PARDONED).build());
        if (pardoned) {
            takeDown(player);
        }
        return pardoned;
    }

    private static boolean change(ServerPlayer player, String caseId, java.util.function.Predicate<RoadsideCase> when,
                                  java.util.function.UnaryOperator<RoadsideCase> edit) {
        // change 在内容没变时返回 false：不合条件的原样交回去就行。
        return store != null && store.change(player, view -> {
            var road = view.progress().getRoadside();
            var c = road.getMountainHistoryMap().get(caseId);
            if (c == null || !c.getKind().equals(EscortCart.KIND) || !when.test(c)) {
                return view.progress();
            }
            return view.progress().toBuilder()
                    .setRoadside(road.toBuilder().putMountainHistory(caseId, edit.apply(c))).build();
        });
    }

    /** 销了案的牌子：那一片载入着就摘掉，记下摘过了；没载入就留到下回。 */
    static void takeDown(ServerPlayer player) {
        var road = road(player);
        if (road.isEmpty()) {
            return;
        }
        var level = player.level().getServer().overworld();
        for (var c : road.get().getMountainHistoryMap().values()) {
            if (c.getFollowupOutcome().equals(PARDONED) && c.getKind().equals(EscortCart.KIND)
                    && removeNotice(level, BlockPos.of(c.getSite()))) {
                change(player, c.getActor(), old -> old.getFollowupOutcome().equals(PARDONED),
                        old -> old.toBuilder().setFollowupOutcome(CLEARED).build());
            }
        }
    }

    /** 场地归还以后不再记着当时怎么转的向，四个转向的路口都看；只摘写着赏格的那块。四处都载入才算看过。 */
    private static boolean removeNotice(ServerLevel level, BlockPos center) {
        for (Rotation turn : Rotation.values()) {
            if (!level.isLoaded(center.offset(RoadVenue.FORK.rotate(turn)))) {
                return false;
            }
        }
        for (Rotation turn : Rotation.values()) {
            BlockPos at = center.offset(RoadVenue.FORK.rotate(turn));
            if (level.getBlockEntity(at) instanceof SignBlockEntity sign
                    && sign.getFrontText().getMessage(0, false /* filtered */).getContents()
                    instanceof TranslatableContents line && line.getKey().equals(NOTICE)) {
                level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
            }
        }
        return true;
    }
}
