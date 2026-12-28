package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.origin.fabric.Origins;
import io.netty.buffer.ByteBuf;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

/**
 * 「江湖」窗里要从玩家脚下算的几样：村子在哪边、遗落的东西在哪边、去向还能不能在窗里补选。
 * 每秒算一次，和上次发的不一样才发；步数取整到百，走路时不会每秒都发。
 */
public final class JianghuBearings {
    public static final CustomPacketPayload.Type<Bearings> BEARINGS = new CustomPacketPayload.Type<>(
            Identifier.fromNamespaceAndPath("meridian_story", "bearings"));
    public static final CustomPacketPayload.Type<AskPath> ASK_PATH = new CustomPacketPayload.Type<>(
            Identifier.fromNamespaceAndPath("meridian_story", "ask_path"));
    public static final CustomPacketPayload.Type<OpenChoices> OPEN_CHOICES = new CustomPacketPayload.Type<>(
            Identifier.fromNamespaceAndPath("meridian_story", "open_choices"));
    public static final CustomPacketPayload.Type<CloseChoices> CLOSE_CHOICES = new CustomPacketPayload.Type<>(
            Identifier.fromNamespaceAndPath("meridian_story", "close_choices"));
    private static final Map<UUID, Bearings> SENT = new HashMap<>();

    private JianghuBearings() { }

    static void initialize() {
        PayloadTypeRegistry.clientboundPlay().register(BEARINGS, Bearings.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(OPEN_CHOICES, OpenChoices.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(CLOSE_CHOICES, CloseChoices.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ASK_PATH, AskPath.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ASK_PATH, (ask, context) ->
                StoryChat.wuxia.askAgain(context.player()));
    }

    static void tick(ServerPlayer player) {
        var now = new Bearings(village(player).orElse(""), LeftBelongings.outstanding(player).stream()
                .map(spot -> spot.dimension() == player.level().dimension() ? way(player.blockPosition(), spot.pos()) : "")
                .toList(), StoryChat.wuxia.askable(player), tomb(player), LackedArms.of(player));
        if (!now.equals(SENT.get(player.getUUID())) && ServerPlayNetworking.canSend(player, BEARINGS)) {
            SENT.put(player.getUUID(), now);
            ServerPlayNetworking.send(player, now);
        }
    }

    static void leave(ServerPlayer player) {
        SENT.remove(player.getUUID());
    }

    static void clear() {
        SENT.clear();
    }

    /** 江湖布局定下的起点村（离世界出生点最近的村子）在哪边；布局没定好、附近没有村子或人不在主世界时为空。 */
    static Optional<String> village(ServerPlayer player) {
        if (player.level().dimension() != Level.OVERWORLD) {
            return Optional.empty();
        }
        return HomeVillage.of(player.level()).map(village -> way(player.blockPosition(), village));
    }

    /** 守墓人的剑冢在哪边；冢址还没定时是空串，不是守墓人或人不在主世界时为空。 */
    static Optional<String> tomb(ServerPlayer player) {
        if (player.level().dimension() != Level.OVERWORLD || Origins.chosen(player)
                .filter(origin -> origin.id().toString().equals(GraveVisits.ORIGIN)).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(GraveSite.get(player.level()).located()
                .map(stone -> way(player.blockPosition(), stone)).orElse(""));
    }

    /** 「东南，约一千五百步」。 */
    static String way(BlockPos from, BlockPos to) {
        return JianghuPlan.bearing(from, to) + "，" + JianghuPlan.paces(from, to);
    }

    /**
     * @param village  村子的方向步数；不知道时是空串
     * @param left     遗落的东西各在哪边，早的在前；在别的维度时是空串
     * @param askable  去向还没定、现在可以在窗里点开选
     * @param tomb     守墓人的剑冢在哪边；还没定下来时是空串，别的出身没有
     * @param arms     学会的功法要拿、身上却没有的兵器（{@link LackedArms}）
     */
    public record Bearings(String village, List<String> left, boolean askable, Optional<String> tomb,
                           List<String> arms)
            implements CustomPacketPayload {
        public static final Bearings NONE = new Bearings("", List.of(), false, Optional.empty(), List.of());
        static final StreamCodec<ByteBuf, Bearings> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Bearings::village,
                ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list(LeftBelongings.MOST)), Bearings::left,
                ByteBufCodecs.BOOL, Bearings::askable,
                ByteBufCodecs.optional(ByteBufCodecs.STRING_UTF8), Bearings::tomb,
                ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list(LackedArms.KINDS.size())), Bearings::arms,
                Bearings::new);

        @Override
        public Type<Bearings> type() {
            return BEARINGS;
        }
    }

    /** 客户端 → 服务端：在「江湖」窗里点了「去向未定」。给不给选由服务端核。 */
    public record AskPath() implements CustomPacketPayload {
        static final StreamCodec<ByteBuf, AskPath> CODEC = StreamCodec.unit(new AskPath());

        @Override
        public Type<AskPath> type() {
            return ASK_PATH;
        }
    }

    /** 服务端 → 客户端：聊天里刚列出要点的去向，替他打开聊天框。 */
    public record OpenChoices() implements CustomPacketPayload {
        static final StreamCodec<ByteBuf, OpenChoices> CODEC = StreamCodec.unit(new OpenChoices());

        @Override
        public Type<OpenChoices> type() {
            return OPEN_CHOICES;
        }
    }

    /** 服务端 → 客户端：去向答完了，刚才替他打开的聊天框可以合上，等着的界面（抽签）才好接着摆。 */
    public record CloseChoices() implements CustomPacketPayload {
        static final StreamCodec<ByteBuf, CloseChoices> CODEC = StreamCodec.unit(new CloseChoices());

        @Override
        public Type<CloseChoices> type() {
            return CLOSE_CHOICES;
        }
    }
}
