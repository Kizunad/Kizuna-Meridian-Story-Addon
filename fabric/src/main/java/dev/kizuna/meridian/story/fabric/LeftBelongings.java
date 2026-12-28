package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.backpack3d.api.WornAccessories;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;

/**
 * 死后留在原地的东西。剧情要用、丢了没处再拿的（标签 {@link #KEPT}：炁脉札记、功法谱，守墓人的路引、旧札、旧剑和《云溪剑谱》两卷）
 * 不掉，跟着重生，收在身上挂件里的（鞘里的旧剑）也一样；别的照原版掉，
 * 掉在哪记在玩家身上，「江湖」窗里写一行方向步数（{@link JianghuBearings}），走到就消掉。
 */
public final class LeftBelongings {
    /** 死后不掉的物品。 */
    public static final TagKey<Item> KEPT = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath("meridian_story", "kept_on_death"));
    /** 最多记几处，超过的丢最早的。 */
    static final int MOST = 3;
    /** 走到这么近就算找着了。 */
    static final double ARRIVED = 8;

    /** 一处掉落：在哪个维度、哪一格。 */
    record Spot(ResourceKey<Level> dimension, BlockPos pos) {
        static final Codec<Spot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(Spot::dimension),
                BlockPos.CODEC.fieldOf("pos").forGetter(Spot::pos)).apply(instance, Spot::new));
    }

    /** 记在玩家身上的几处，早的在前。存档，死后保留。 */
    static final AttachmentType<List<Spot>> SPOTS = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath("meridian_story", "left_belongings"),
            builder -> builder.persistent(Spot.CODEC.listOf()).copyOnDeath());

    /**
     * 取出来的不掉的东西。
     *
     * @param packed 物品栏里的，按原来的格子
     * @param sheathed 身上挂件里的；挂件本身照掉，这些回到物品栏的空格
     */
    public record Kept(Map<Integer, ItemStack> packed, List<ItemStack> sheathed) {
        static final Kept NONE = new Kept(Map.of(), List.of());
    }

    private LeftBelongings() { }

    static void register() {
        if (SPOTS == null) {
            throw new IllegalStateException("遗落之物的记录没有登记");
        }
        ServerPlayerEvents.COPY_FROM.register((old, fresh, alive) -> {
            // 留下的东西还在旧身体的物品栏里（停在死亡界面时退出也随档存着），重生时搬到新身体上。
            if (!alive && !keepsAll(old)) {
                hold(old).forEach((slot, stack) -> give(fresh, slot, stack));
            }
        });
    }

    /** 原版本来就整份留下物品栏的时候，这里什么都不做。 */
    private static boolean keepsAll(ServerPlayer player) {
        return player.level().getGameRules().get(GameRules.KEEP_INVENTORY) || player.isSpectator();
    }

    /** 掉落之前：先把不掉的取出来，剩下还有东西要掉就记下这一处。返回取出来的，掉完交给 {@link #restore}。 */
    public static Kept before(ServerPlayer player) {
        if (keepsAll(player)) {
            return Kept.NONE;
        }
        var kept = new Kept(hold(player), unsheathe(player));
        if (!player.getInventory().isEmpty() || !WornAccessories.slots(player).isEmpty()) {
            record(player);
        }
        return kept;
    }

    /** 掉落之后：不掉的放回原格，挂件里取出来的放进空格。 */
    public static void restore(ServerPlayer player, Kept kept) {
        var pack = player.getInventory();
        kept.packed().forEach(pack::setItem);
        for (var stack : kept.sheathed()) {
            int slot = pack.getFreeSlot();
            if (slot >= 0) {
                pack.setItem(slot, stack);
            } else {
                player.drop(stack, true /* randomly */, false /* thrownFromHand */);
            }
        }
    }

    private static List<ItemStack> unsheathe(ServerPlayer player) {
        // 鞘是照掉的，剑得先抽出来，不然跟着鞘一起掉。
        var kept = new ArrayList<ItemStack>();
        for (var slot : WornAccessories.slots(player)) {
            if (slot.stack().is(KEPT) && WornAccessories.replace(player, slot.accessoryId(), slot.index(),
                    slot.stack(), ItemStack.EMPTY)) {
                kept.add(slot.stack());
            }
        }
        return kept;
    }

    private static Map<Integer, ItemStack> hold(ServerPlayer player) {
        var pack = player.getInventory();
        var kept = new LinkedHashMap<Integer, ItemStack>();
        for (int slot = 0; slot < pack.getContainerSize(); slot++) {
            if (pack.getItem(slot).is(KEPT)) {
                kept.put(slot, pack.removeItemNoUpdate(slot));
            }
        }
        return kept;
    }

    private static void give(ServerPlayer player, int slot, ItemStack stack) {
        var pack = player.getInventory();
        if (pack.getItem(slot).isEmpty()) {
            pack.setItem(slot, stack);
        } else {
            pack.placeItemBackInInventory(stack);
        }
    }

    private static void record(ServerPlayer player) {
        // 同一处接连倒下只记一次。
        var here = new Spot(player.level().dimension(), player.blockPosition());
        var spots = new ArrayList<>(spots(player));
        spots.removeIf(spot -> reached(here, spot));
        spots.add(here);
        while (spots.size() > MOST) {
            spots.removeFirst();
        }
        player.setAttached(SPOTS, List.copyOf(spots));
    }

    /** 还没走到的几处；活着走到的当场消掉。每秒问一次。 */
    static List<Spot> outstanding(ServerPlayer player) {
        var spots = spots(player);
        if (spots.isEmpty() || !player.isAlive()) {
            return spots;
        }
        var here = new Spot(player.level().dimension(), player.blockPosition());
        var left = spots.stream().filter(spot -> !reached(here, spot)).toList();
        if (left.size() < spots.size()) {
            player.setAttached(SPOTS, left);
        }
        return left;
    }

    static List<Spot> spots(ServerPlayer player) {
        return player.getAttachedOrElse(SPOTS, List.of());
    }

    private static boolean reached(Spot here, Spot spot) {
        return here.dimension() == spot.dimension() && here.pos().closerThan(spot.pos(), ARRIVED);
    }
}
