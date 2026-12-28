package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.NicknameRules;
import dev.kizuna.meridian.story.server.NicknameRules.Arm;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.server.TechniqueCastEnded;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** 外号的游戏侧（G-023）：数玩家出招时手里拿的是什么，隔一阵记进名声记录；换了外号告诉本人一声。 */
final class Nicknames {
    static final String KEY = "story.meridian_story.nickname.";
    /** 出招数先攒在内存里，隔这么久才写一次存档。 */
    static final int FLUSH = 1200;
    /** 从前往后认，先认上的算；刀剑同在原版的剑标签里，刀排前面。 */
    private static final Map<TagKey<Item>, Arm> TAGS = new LinkedHashMap<>();

    static {
        TAGS.put(tag("meridian:sabers"), Arm.SABER);
        TAGS.put(tag("meridian:staves"), Arm.STAFF);
        TAGS.put(tag("meridian:hammers"), Arm.HAMMER);
        TAGS.put(tag("minecraft:spears"), Arm.SPEAR);
        TAGS.put(tag("minecraft:axes"), Arm.AXE);
        TAGS.put(tag("meridian_wayfarer:bows"), Arm.BOW);
        TAGS.put(tag("minecraft:enchantable/bow"), Arm.BOW);
        TAGS.put(tag("minecraft:swords"), Arm.SWORD);
    }

    private final StoryStore store;
    private final Map<UUID, Map<Arm, Integer>> casts = new HashMap<>();
    private MinecraftServer server;

    Nicknames(StoryStore store) {
        this.store = store;
    }

    void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(started -> server = started);
        ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
            server = null;
            casts.clear();
        });
        TechniqueFabric.CAST_ENDED.register(this::practised);
        ServerTickEvents.END_SERVER_TICK.register(ticking -> {
            if (ticking.getTickCount() % FLUSH == 0) {
                ticking.getPlayerList().getPlayers().forEach(player -> {
                    save(player);
                    tell(player);
                });
            }
        });
    }

    private void practised(TechniqueCastEnded event) {
        var player = server == null ? null : server.getPlayerList().getPlayer(event.entityUuid());
        if (player != null) {
            arm(player.getMainHandItem()).ifPresent(arm -> count(player, arm, 1));
        }
    }

    void count(ServerPlayer player, Arm arm, int times) {
        casts.computeIfAbsent(player.getUUID(), id -> new EnumMap<>(Arm.class)).merge(arm, times, Integer::sum);
    }

    static Optional<Arm> arm(ItemStack held) {
        if (held.isEmpty()) {
            return Optional.of(Arm.FIST);
        }
        return TAGS.entrySet().stream().filter(tag -> held.is(tag.getKey())).map(Map.Entry::getValue).findFirst();
    }

    /** 把攒着的出招数写进存档；离线前也写一次。 */
    void save(ServerPlayer player) {
        var practised = casts.remove(player.getUUID());
        if (practised != null) {
            store.change(player, view -> view.progress().toBuilder()
                    .setFame(NicknameRules.practised(view.progress().getFame(), practised)).build());
        }
    }

    /** 外号和上回告诉本人的不一样，就说一声。 */
    void tell(ServerPlayer player) {
        var now = of(player);
        var told = store.read(player).map(view -> view.progress().getFame().getNickname()).orElse("");
        if (now.isPresent() && !now.get().equals(told) && store.change(player, view -> view.progress().toBuilder()
                .setFame(view.progress().getFame().toBuilder().setNickname(now.get())).build())) {
            player.sendSystemMessage(Component.translatable(KEY + (told.isEmpty() ? "given" : "changed"),
                    name(now.get())).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
        }
    }

    /** 眼下江湖上叫他什么，词键；没名气就没有。 */
    Optional<String> of(ServerPlayer player) {
        return store.read(player).flatMap(view -> NicknameRules.nickname(Hearsay.known(view),
                view.progress().getFame(), RumorPapers.seed(player.getUUID())));
    }

    static Component name(String key) {
        return Component.translatable(KEY + key);
    }

    /** 别人写他、提他时用的称呼：有外号的带上外号，没有就是本名。 */
    Component styled(ServerPlayer player) {
        return of(player).<Component>map(key -> Component.translatable(KEY + "styled", name(key), player.getName()))
                .orElse(player.getName());
    }

    private static TagKey<Item> tag(String id) {
        return TagKey.create(Registries.ITEM, Identifier.parse(id));
    }
}
