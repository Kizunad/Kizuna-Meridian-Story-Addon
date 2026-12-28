package dev.kizuna.meridian.story.fabric;

import dev.kizuna.backpack3d.protocol.StackCodec;
import dev.kizuna.backpack3d.protocol.pb.VolumeProtocol.SavedInventory;
import dev.kizuna.backpack3d.server.PlayerStorage;
import dev.kizuna.meridian.story.server.HearsayRules;
import dev.kizuna.meridian.story.server.NicknameRules.Arm;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;

/**
 * 遮没遮脸（G-059）：身上有占蒙面层的穿戴物（面巾、夜行衣的头巾），或物品标签 {@code meridian_story:hides_face}
 * 里的（帷帽）。斗笠遮不住脸，不算。遮着脸时外人当他是生人。
 */
final class Faces {
    static final String LAYER = "face";
    static final TagKey<Item> HIDES = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath("meridian_story", "hides_face"));
    /** 隔这么久看一回是不是把脸露出来了。 */
    private static final int INTERVAL = 10;
    /** 上一回看时遮着脸的人。 */
    private static final Map<UUID, Boolean> COVERED = new HashMap<>();

    private Faces() { }

    static void register(StoryStore store) {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % INTERVAL != 0) {
                return;
            }
            for (var player : server.getPlayerList().getPlayers()) {
                boolean covered = hidden(player);
                if (Boolean.TRUE.equals(COVERED.put(player.getUUID(), covered)) && !covered) {
                    bared(store, player);
                }
            }
            COVERED.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
        });
    }

    /** 看身上穿戴的地方：正式运行读 BS3D 的存档；GameTest 里没有真面巾，换成指定的人。 */
    static Predicate<ServerPlayer> covered = player ->
            covers(((PlayerStorage) player).bs3d$getInventory(), player.registryAccess());

    static boolean hidden(ServerPlayer player) {
        return covered.test(player);
    }

    static boolean covers(SavedInventory inventory, HolderLookup.Provider registries) {
        return inventory.getWornWearablesList().stream()
                .anyMatch(worn -> worn.getSlotsList().stream().anyMatch(slot -> slot.getLayer().equals(LAYER))
                        || StackCodec.decode(worn.getStackNbt(), registries).is(HIDES));
    }

    /** 遮着脸做事有没有被认出来：手里正是让他出名的那样兵器，遮了也白遮。空手谁都一样，不算。 */
    static boolean unrecognised(ServerPlayer player) {
        if (!hidden(player)) {
            return false;
        }
        var arm = Nicknames.arm(player.getMainHandItem()).filter(held -> held != Arm.FIST);
        return arm.isEmpty() || StoryFabric.nicknames.of(player)
                .filter(name -> name.contains("." + arm.get().key + ".")).isEmpty();
    }

    /** 露了脸：四周有刚才看见他动手的，就认出来了。 */
    static void bared(StoryStore store, ServerPlayer player) {
        var onlookers = Hearsay.look(player).witnesses().stream().collect(Collectors.toSet());
        if (onlookers.isEmpty()) {
            return;
        }
        boolean known = store.change(player, view -> {
            var journey = view.progress().getWuxia();
            var next = HearsayRules.unmasked(journey, onlookers, view.facts().ticks());
            return next == journey ? view.progress() : view.progress().toBuilder().setWuxia(next).build();
        });
        if (known) {
            StoryChat.narrate(player, Hearsay.KEY + "bared");
        }
    }
}
