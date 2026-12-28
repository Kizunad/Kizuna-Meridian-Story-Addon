package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import dev.kizuna.meridian.forge.divine.DivineArm;
import dev.kizuna.meridian.timeline.fabric.Finds;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * 剧情里有主的两把神兵：坠星、流火。世上各只有一把，归头一个拿到手的人；物品上带编号，换了人拿就记一笔易主。
 * 出世和易主都由这里报给时间线，别处不再报。神兵账定过放铸造附属，那边的入口出来以后，这里只换里面，外面几个方法不变。
 */
final class StoryDivine {
    static final String FALLING_STAR = "falling_star";
    static final String FLOWING_EMBER = "flowing_ember_yi";
    private static final String FORGE = "meridian_forge";
    private static final String SERIAL = "story/";
    private static final int LOOK_TICKS = 100;

    /** 哪一把 → 眼下在谁名下。 */
    private static final class Ledger extends SavedData {
        private static final Codec<Ledger> CODEC = Codec.unboundedMap(Codec.STRING, UUIDUtil.STRING_CODEC)
                .xmap(Ledger::new, ledger -> ledger.arms);
        private static final SavedDataType<Ledger> TYPE = new SavedDataType<>(
                Identifier.parse("meridian_story:divine_arms"), () -> new Ledger(Map.of()), CODEC, null);
        private final Map<String, UUID> arms;

        private Ledger(Map<String, UUID> arms) {
            this.arms = new HashMap<>(arms);
        }
    }

    private StoryDivine() { }

    static void register() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Mob mob) {
                relieve(mob, level.getServer());
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % LOOK_TICKS == 0) {
                server.getPlayerList().getPlayers().forEach(StoryDivine::look);
            }
        });
    }

    private static Ledger ledger(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(Ledger.TYPE);
    }

    private static Identifier id(String model) {
        return Identifier.fromNamespaceAndPath(FORGE, model);
    }

    private static Item item(String model) {
        return BuiltInRegistries.ITEM.getValue(id(model));
    }

    /** 拿在人物手里的那一把：没有编号，不算出世；手断了也不掉，要得到只有照正路赢。 */
    static ItemStack carried(String model) {
        return StoryHandover.tied(new ItemStack(item(model)));
    }

    /** 这一把交出去以后他换用的寻常兵器；他可能正断着手，所以也不掉，免得一次次打断手来拿。 */
    static ItemStack spare(String model) {
        return StoryHandover.tied(new ItemStack(model.equals(FALLING_STAR) ? Items.IRON_SWORD
                : TownSabers.STEEL_SABER));
    }

    /** 递到一半那一处就卸载了的：存下的人手里还是那一把，它却已经归了别人。载入时换掉。 */
    private static void relieve(Mob mob, MinecraftServer server) {
        var held = mob.getMainHandItem();
        for (String model : List.of(FALLING_STAR, FLOWING_EMBER)) {
            if (held.is(item(model)) && serial(held).isEmpty() && taken(server, model)) {
                mob.setItemSlot(EquipmentSlot.MAINHAND, spare(model));
            }
        }
    }

    /** 已经有人拿到手了。 */
    static boolean taken(MinecraftServer server, String model) {
        return ledger(server).arms.containsKey(model);
    }

    /** 眼下记在谁名下；还没出世为空。 */
    static Optional<UUID> holder(MinecraftServer server, String model) {
        return Optional.ofNullable(ledger(server).arms.get(model));
    }

    /** 他领走这一把：头一个人拿到带编号的物品并记进时间线，后来的为空。from 是交出它的人物键。 */
    static Optional<ItemStack> claim(ServerPlayer player, String model, String from) {
        var server = player.level().getServer();
        var ledger = ledger(server);
        if (ledger.arms.containsKey(model)) {
            return Optional.empty();
        }
        ledger.arms.put(model, player.getUUID());
        ledger.setDirty();
        Finds.emerged(player, id(model), player.blockPosition(), from);
        var stack = new ItemStack(item(model));
        stack.set(DivineArm.TYPE, new DivineArm(SERIAL + model, model));
        return Optional.of(stack);
    }

    /** 这一把带着编号的正身在不在他身上。 */
    static boolean bears(ServerPlayer player, String model) {
        return player.getInventory().contains(stack -> serial(stack).equals(SERIAL + model));
    }

    private static String serial(ItemStack stack) {
        var arm = stack.get(DivineArm.TYPE);
        return arm == null ? "" : arm.serial();
    }

    /** 不管是捡的、买的还是夺的，到了别人身上就算易主。 */
    private static void look(ServerPlayer player) {
        var ledger = ledger(player.level().getServer());
        for (var held : Map.copyOf(ledger.arms).entrySet()) {
            UUID before = held.getValue();
            if (before.equals(player.getUUID()) || !bears(player, held.getKey())) {
                continue;
            }
            ledger.arms.put(held.getKey(), player.getUUID());
            ledger.setDirty();
            Finds.passed(player, id(held.getKey()), player.blockPosition(), before.toString());
        }
    }

    /** 只给测试用：当这一把还没出世。 */
    static void forget(MinecraftServer server, String model) {
        ledger(server).arms.remove(model);
        ledger(server).setDirty();
    }
}
