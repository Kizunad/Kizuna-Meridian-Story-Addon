package dev.kizuna.meridian.story.fabric;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

public final class StoryChat {
    static final int LATER = -1;
    static final Identifier ACTION = Identifier.parse("meridian_story:dialogue");
    private static final int NONCE_LENGTH = 36;
    private static final int RECENT_SELECTION_LIMIT = 32;
    private static final String ECHO_KEY = "screen.meridian_story.choice_echo";
    private static final String REPEATED_KEY = "screen.meridian_story.choice_repeated";
    private static final Map<UUID, Map<String, Component>> recentSelections = new HashMap<>();
    /** 收走的旧按钮和收走的缘由：再点到时照实回话。 */
    private static final Map<UUID, Map<String, Component>> retired = new HashMap<>();
    private static StoryDialogue dialogue;
    private static GraveForge forge;
    private static FallenCultivator roadside;
    private static FateScenes fate;
    private static RivalVisit rival;
    static MidnightMarket market;
    static WuxiaRoad wuxia;
    static FameVisits fame;
    static DivineGuardians guardians;

    private StoryChat() { }

    static void register(StoryDialogue handler, GraveForge smith, FallenCultivator fallen,
                         FateScenes scenes, RivalVisit visit) {
        dialogue = handler;
        forge = smith;
        roadside = fallen;
        fate = scenes;
        rival = visit;
    }

    record Selection(String nonce, long revision, int option) {
        private ClickEvent.Custom click(Identifier action) {
            var tag = new CompoundTag();
            tag.putString("session", nonce);
            tag.putLong("revision", revision);
            tag.putInt("option", option);
            return new ClickEvent.Custom(action, Optional.of(tag));
        }

        private static Optional<Selection> read(Optional<Tag> payload) {
            if (payload.orElse(null) instanceof CompoundTag tag
                    && tag.get("revision") instanceof LongTag revision && tag.get("option") instanceof IntTag option) {
                String nonce = tag.getStringOr("session", "");
                if (nonce.length() == NONCE_LENGTH) {
                    return Optional.of(new Selection(nonce, revision.value(), option.value()));
                }
            }
            return Optional.empty();
        }
    }

    /** 只接管剧情自己的点击，身份取自当前游戏连接。 */
    public static boolean clicked(ServerPlayer player, ServerboundCustomClickActionPacket packet) {
        boolean forgeClick = GraveForge.ACTION.equals(packet.id());
        boolean fateClick = FateScenes.ACTION.equals(packet.id());
        boolean marketClick = MidnightMarket.ACTION.equals(packet.id());
        boolean wuxiaClick = WuxiaRoad.ACTION.equals(packet.id());
        if (!wuxiaClick && !marketClick && !forgeClick && !fateClick && !ACTION.equals(packet.id())) {
            return false;
        }
        Component reply = Selection.read(packet.payload()).map(selection -> {
                    Optional<Component> result;
                    if (wuxiaClick) {
                        result = wuxia.choose(player, selection);
                    } else if (marketClick) {
                        result = market.choose(player, selection);
                    } else if (forgeClick) {
                        result = forge.choose(player, selection);
                    } else if (fateClick) {
                        result = fate.choose(player, selection);
                    } else {
                        result = dialogue.choose(player, selection)
                                .or(() -> roadside.choose(player, selection))
                                .or(() -> rival.choose(player, selection))
                                .or(() -> fame.choose(player, selection))
                                .or(() -> guardians.choose(player, selection))
                                .or(() -> StoryEncounterDesk.choose(player, selection));
                    }
                    return result.or(() -> repeated(player, selection)).or(() -> retired(player, selection))
                            .orElseGet(() -> Component.translatable("screen.meridian_story.expired"));
                })
                .orElseGet(() -> Component.translatable("screen.meridian_story.expired"));
        // 后果要等追兵到场才说话时，accepted 已经先发送了动作回显。
        if (!reply.getString().isEmpty()) {
            player.sendSystemMessage(reply.copy().withStyle(ChatFormatting.GRAY));
        }
        return true;
    }

    static Component accepted(ServerPlayer player, Selection selection, Component label, Component consequence) {
        PendingChoices.taken(player, selection.nonce());
        remember(player, selection, label);
        player.sendSystemMessage(Component.translatable(ECHO_KEY, label)
                .withStyle(ChatFormatting.GOLD));
        return consequence;
    }

    static Optional<Component> repeated(ServerPlayer player, Selection selection) {
        var choices = recentSelections.get(player.getUUID());
        if (choices == null) {
            return Optional.empty();
        }
        var label = choices.get(selection.nonce());
        if (label == null) {
            return Optional.empty();
        }
        return Optional.of(Component.translatable(REPEATED_KEY, label));
    }

    private static void remember(ServerPlayer player, Selection selection, Component label) {
        keep(recentSelections, player.getUUID(), selection.nonce(), label.copy());
    }

    /** 记下这张票据为什么不能点了。 */
    static void retire(UUID player, String nonce, Component reason) {
        keep(retired, player, nonce, reason);
    }

    private static Optional<Component> retired(ServerPlayer player, Selection selection) {
        return Optional.ofNullable(retired.getOrDefault(player.getUUID(), Map.of()).get(selection.nonce()));
    }

    static void leave(ServerPlayer player) {
        recentSelections.remove(player.getUUID());
        retired.remove(player.getUUID());
    }

    static Component unavailable() {
        return Component.translatable("screen.meridian_story.choice_unavailable");
    }

    static Component tooFar(Component name) {
        return Component.translatable("screen.meridian_story.choice_too_far", name);
    }

    static Component gone(Component name) {
        return Component.translatable("screen.meridian_story.choice_gone", name);
    }

    static Component changed() {
        return Component.translatable("screen.meridian_story.choice_changed");
    }

    static Component replaced() {
        return Component.translatable("screen.meridian_story.choice_replaced");
    }

    private static void keep(Map<UUID, Map<String, Component>> notes, UUID player, String nonce, Component note) {
        var choices = notes.computeIfAbsent(player, ignored -> new LinkedHashMap<>(RECENT_SELECTION_LIMIT));
        choices.put(nonce, note);
        while (choices.size() > RECENT_SELECTION_LIMIT) {
            choices.remove(choices.keySet().iterator().next());
        }
    }

    static void narrate(ServerPlayer player, String key) {
        if (!key.isEmpty()) {
            player.sendSystemMessage(Component.translatable(key).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
        }
    }

    /** 一句旁白，后面接着补一句（没有就只说前一句）。 */
    static void narrate(ServerPlayer player, String key, Optional<Component> more) {
        var line = Component.translatable(key);
        more.ifPresent(line::append);
        player.sendSystemMessage(line.withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }

    static Component button(String label, Component cost, ChatFormatting color, Selection selection) {
        return button(label, cost, color, selection, ACTION);
    }

    static Component button(String label, Component cost, ChatFormatting color, Selection selection,
                            Identifier action) {
        return Component.literal("[")
                .append(Component.translatable(label))
                .append("]")
                .withStyle(style -> style
                        .withColor(color)
                        .withClickEvent(selection.click(action))
                        .withHoverEvent(new HoverEvent.ShowText(cost)));
    }
}
