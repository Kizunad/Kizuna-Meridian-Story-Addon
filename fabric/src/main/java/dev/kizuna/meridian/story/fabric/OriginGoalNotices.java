package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.OriginGoals;
import dev.kizuna.meridian.story.server.OriginGoals.Standing;
import io.netty.buffer.ByteBuf;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/**
 * 出身长线的进展发给本人：「江湖」窗的目标一节读最近一份；刚透露或 fresh 里有阶段时客户端弹横幅。
 *
 * <p>每人记着这次进服以来最后发出的进展，只在内存。进服后第一次算出来的是基线，不弹横幅；
 * 之后进展有变才再发，刚透露记进 unveiled，新做成的阶段放进 fresh。</p>
 *
 * <p>「起步」几行读功法，隔一秒重算一次；做成就从 opening 里拿掉，不弹横幅。</p>
 */
public final class OriginGoalNotices {
    public static final CustomPacketPayload.Type<Goals> GOALS = new CustomPacketPayload.Type<>(
            Identifier.fromNamespaceAndPath("meridian_story", "goals"));
    /** 每次发出进展后通知一声，验收用它核对发了什么。 */
    public static final Event<Sent> SENT = EventFactory.createArrayBacked(Sent.class, listeners -> (player, goals) -> {
        for (Sent listener : listeners) {
            listener.sent(player, goals);
        }
    });
    private static final Goals NONE = new Goals("", false, List.of(), "", false, List.of(), List.of());
    private final Map<UUID, Last> sent = new HashMap<>();

    static void initialize() {
        // 只有服务端发往客户端一个方向；在公共初始化里登记，两端才都能编解码。
        PayloadTypeRegistry.clientboundPlay().register(GOALS, Goals.CODEC);
    }

    void tick(ServerPlayer player, StoryStore.View view) {
        // 出身没有目标（未选、别家出身）时撤掉客户端那一份；有目标时进展变了才发。
        UUID id = player.getUUID();
        var standing = OriginGoals.standing(view.facts().origin(), view.progress());
        if (standing.isEmpty()) {
            if (sent.remove(id) != null) {
                send(player, NONE);
            }
            return;
        }
        var last = Optional.ofNullable(sent.get(id));
        var after = standing.get();
        // StoryFabric 每秒才调一次，这里每次都重算起步。
        var opening = OriginOpenings.open(player, after.origin());
        var now = new Last(after, opening);
        if (last.filter(now::equals).isPresent()) {
            return;
        }
        sent.put(id, now);
        var change = OriginGoals.change(last.map(Last::standing), after);
        send(player, new Goals(after.origin(), after.revealed(), after.done(), after.current(),
                change.revealed(), change.stages(), opening));
    }

    void leave(ServerPlayer player) {
        sent.remove(player.getUUID());
    }

    void clear() {
        sent.clear();
    }

    private static void send(ServerPlayer player, Goals goals) {
        if (ServerPlayNetworking.canSend(player, GOALS)) {
            ServerPlayNetworking.send(player, goals);
        }
        SENT.invoker().sent(player, goals);
    }

    /**
     * 一份长线进展。origin 为空串表示此人没有长线；revealed 为假时只该显示来历钩子；
     * done 按阶段先后；current 为空串表示能走的都做成了；unveiled 是这一份刚透露；
     * fresh 是这一份比上一份新做成的阶段；opening 是还没做成的起步，透露前后都显示。
     */
    public record Goals(String origin, boolean revealed, List<String> done, String current, boolean unveiled,
                        List<String> fresh, List<String> opening)
            implements CustomPacketPayload {
        private static final StreamCodec<ByteBuf, List<String>> IDS =
                ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list());
        static final StreamCodec<ByteBuf, Goals> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Goals::origin,
                ByteBufCodecs.BOOL, Goals::revealed,
                IDS, Goals::done,
                ByteBufCodecs.STRING_UTF8, Goals::current,
                ByteBufCodecs.BOOL, Goals::unveiled,
                IDS, Goals::fresh,
                IDS, Goals::opening,
                Goals::new);

        public boolean present() {
            return !origin.isEmpty();
        }

        @Override
        public Type<Goals> type() {
            return GOALS;
        }
    }

    private record Last(Standing standing, List<String> opening) { }

    @FunctionalInterface
    public interface Sent {
        void sent(ServerPlayer player, Goals goals);
    }
}
