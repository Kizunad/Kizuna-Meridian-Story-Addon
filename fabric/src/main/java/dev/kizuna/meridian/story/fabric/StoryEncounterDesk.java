package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.api.StoryEncounters.Deed;
import dev.kizuna.meridian.story.api.StoryEncounters.Option;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameRecord;
import dev.kizuna.meridian.story.server.FameRules;
import dev.kizuna.meridian.story.server.HearsayRules;
import dev.kizuna.meridian.story.server.RumorRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** {@link dev.kizuna.meridian.story.api.StoryEncounters} 的实现：品德账和人情写进剧情自己的存档，选项走剧情的聊天按钮。 */
public final class StoryEncounterDesk {
    private static final List<Predicate<ServerPlayer>> OCCUPIED = new CopyOnWriteArrayList<>();
    private static final Map<UUID, Offer> OFFERS = new HashMap<>();
    private static StoryStore store;

    private record Offer(String nonce, List<Option> options, IntConsumer taken) { }

    private StoryEncounterDesk() { }

    static void register(StoryStore progress) {
        store = progress;
        ServerPlayerEvents.LEAVE.register(player -> OFFERS.remove(player.getUUID()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> OFFERS.clear());
    }

    private static Optional<StoryStore.View> read(ServerPlayer player) {
        return store == null ? Optional.empty() : store.read(player);
    }

    public static boolean busy(ServerPlayer player) {
        var view = read(player);
        return view.isEmpty() || FameVisits.engaged(player) || CrisisSlot.occupied(view.get().crisis())
                || view.get().progress().getRoadside().hasCurrent() || StoryChat.fame.guest(player).isPresent();
    }

    public static boolean asking(ServerPlayer player) {
        return StoryChat.wuxia.asking(player);
    }

    public static OptionalLong online(ServerPlayer player) {
        return read(player).map(view -> OptionalLong.of(view.facts().ticks())).orElse(OptionalLong.empty());
    }

    public static int morality(ServerPlayer player) {
        return stranger(player) ? 0 : read(player).map(view -> Hearsay.known(view).getMorality()).orElse(0);
    }

    public static Optional<String> talkedOf(ServerPlayer player) {
        return stranger(player) ? Optional.empty()
                : read(player).flatMap(view -> RumorRules.deed(Hearsay.known(view)));
    }

    public static int renown(ServerPlayer player) {
        return stranger(player) ? 0
                : read(player).map(view -> FameRules.reading(Hearsay.known(view)).renown()).orElse(0);
    }

    public static boolean stranger(ServerPlayer player) {
        return Faces.hidden(player);
    }

    public static Optional<String> maskedTale(ServerPlayer player) {
        return read(player).flatMap(view -> HearsayRules.maskedTale(view.progress().getWuxia(), view.facts().ticks()));
    }

    public static void occupying(Predicate<ServerPlayer> taken) {
        OCCUPIED.add(taken);
    }

    /** 别的仓正占着这名玩家没有；剧情自己的访客、路边的事开场前问。 */
    static boolean occupied(ServerPlayer player) {
        return OCCUPIED.stream().anyMatch(taken -> taken.test(player));
    }

    public static boolean book(ServerPlayer player, Deed deed) {
        var entry = new WuxiaRules.Deed(deed.caseId(), deed.act(), deed.delta(), deed.reason(), deed.kind(),
                true /* quiet */);
        return store != null && store.change(player, view -> WuxiaRules.record(view.progress().getWuxia(), entry,
                        view.facts().ticks())
                .map(journey -> view.progress().toBuilder().setWuxia(journey).build()).orElse(view.progress()));
    }

    public static boolean owe(ServerPlayer player, String by) {
        return store != null && store.change(player, view -> view.progress().toBuilder()
                .setFame(FameRules.owed(view.progress().getFame(), by)).build());
    }

    public static int favors(ServerPlayer player, String by) {
        return read(player).map(view -> view.progress().getFame().getFavorsOrDefault(by, 0)).orElse(0);
    }

    public static boolean repay(ServerPlayer player, String by) {
        // change 在内容没变时也算写成，没欠着要先挡掉。
        return store != null && favors(player, by) > 0 && store.change(player, view -> view.progress().toBuilder()
                .setFame(repaid(view.progress().getFame(), by)).build());
    }

    private static FameRecord repaid(FameRecord record, String by) {
        int left = record.getFavorsOrDefault(by, 0) - 1;
        if (left < 0) {
            return record;
        }
        var next = record.toBuilder();
        return (left == 0 ? next.removeFavors(by) : next.putFavors(by, left)).build();
    }

    public static boolean invite(ServerPlayer player, String visitor, long earliest, String context) {
        return StoryChat.fame.enqueue(player, visitor, earliest, context);
    }

    public static void offer(ServerPlayer player, List<Option> options, IntConsumer taken) {
        var offer = new Offer(UUID.randomUUID().toString(), List.copyOf(options), taken);
        OFFERS.put(player.getUUID(), offer);
        var row = Component.empty();
        for (int i = 0; i < offer.options().size(); i++) {
            var option = offer.options().get(i);
            row.append(i == 0 ? "" : " ").append(StoryChat.button(option.label(),
                    Component.translatable(option.hint()), i == 0 ? ChatFormatting.GOLD : ChatFormatting.GRAY,
                    new StoryChat.Selection(offer.nonce(), 0, i)));
        }
        player.sendSystemMessage(row);
    }

    public static void withdraw(ServerPlayer player) {
        OFFERS.remove(player.getUUID());
    }

    /** 测试用：这名玩家眼前那一行里第几个按钮。 */
    static Optional<StoryChat.Selection> selection(ServerPlayer player, int option) {
        return Optional.ofNullable(OFFERS.get(player.getUUID()))
                .map(offer -> new StoryChat.Selection(offer.nonce(), 0, option));
    }

    /** 聊天按钮点回来：只认本人眼前这一行，点一次就作废。 */
    static Optional<Component> choose(ServerPlayer player, StoryChat.Selection selection) {
        var offer = OFFERS.get(player.getUUID());
        if (offer == null || !offer.nonce().equals(selection.nonce()) || selection.option() < 0
                || selection.option() >= offer.options().size()) {
            return Optional.empty();
        }
        OFFERS.remove(player.getUUID());
        var label = Component.translatable(offer.options().get(selection.option()).label());
        var reply = StoryChat.accepted(player, selection, label, Component.empty());
        offer.taken().accept(selection.option());
        return Optional.of(reply);
    }
}
