package dev.kizuna.meridian.story.fabric;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * 已经列给玩家、还没选的选项：每名玩家、每个说话的人各留一份，互不顶掉。
 * 选项跟着事走，没有钟点：选中被认下、同一个人换了新一轮、人没了、玩家下线，才收走；太远、一时做不了都不收。
 */
final class PendingChoices<T> {
    private static final List<PendingChoices<?>> ALL = new ArrayList<>();
    private final Map<UUID, Map<String, Round<T>>> rounds = new HashMap<>();

    /** 一轮选项：按钮上的票据、说话的人叫什么（人不在眼前时回话要用）、这一轮的内容。 */
    record Round<T>(String nonce, Component name, T offer) { }

    PendingChoices() {
        ALL.add(this);
    }

    /** 说话的人用实体编号作键的，人死了或被清走时收掉他名下的选项；区块卸载、换维度的人还在，不收。 */
    PendingChoices<T> followSpeakers() {
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
            var reason = entity.getRemovalReason();
            if (reason != null && reason.shouldDestroy()) {
                gone(entity.getStringUUID());
            }
        });
        return this;
    }

    /** 列出一轮选项，返回按钮用的票据。内容没变就沿用原票据，新旧两行按钮都能点；变了，旧的一轮让位。 */
    String put(ServerPlayer player, String speaker, Component name, T offer) {
        var own = rounds.computeIfAbsent(player.getUUID(), ignored -> new LinkedHashMap<>());
        var before = own.get(speaker);
        if (before != null && before.offer().equals(offer)) {
            return before.nonce();
        }
        if (before != null) {
            StoryChat.retire(player.getUUID(), before.nonce(), StoryChat.replaced());
        }
        var fresh = new Round<>(UUID.randomUUID().toString(), name, offer);
        own.put(speaker, fresh);
        return fresh.nonce();
    }

    Optional<Round<T>> find(ServerPlayer player, StoryChat.Selection selection) {
        return rounds.getOrDefault(player.getUUID(), Map.of()).values().stream()
                .filter(round -> round.nonce().equals(selection.nonce())).findFirst();
    }

    Optional<T> current(ServerPlayer player, String speaker) {
        return Optional.ofNullable(rounds.getOrDefault(player.getUUID(), Map.of()).get(speaker)).map(Round::offer);
    }

    /** 选中的一项已被认下：这一轮用掉了。 */
    static void taken(ServerPlayer player, String nonce) {
        for (var pending : ALL) {
            var own = pending.rounds.get(player.getUUID());
            if (own != null) {
                own.values().removeIf(round -> round.nonce().equals(nonce));
            }
        }
    }

    private void gone(String speaker) {
        rounds.forEach((owner, own) -> {
            var round = own.remove(speaker);
            if (round != null) {
                StoryChat.retire(owner, round.nonce(), StoryChat.gone(round.name()));
            }
        });
    }

    void leave(ServerPlayer player) {
        rounds.remove(player.getUUID());
    }

    /** 剧情定义重载：列过的都不算数了，点到时说清是有了变化。 */
    void reset() {
        rounds.forEach((owner, own) -> own.values().forEach(round ->
                StoryChat.retire(owner, round.nonce(), StoryChat.changed())));
        rounds.clear();
    }

    void clear() {
        rounds.clear();
    }
}
