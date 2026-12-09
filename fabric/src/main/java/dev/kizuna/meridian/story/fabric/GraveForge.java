package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.GraveKeeper;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

final class GraveForge {
    static final Identifier ACTION = Identifier.parse("meridian_story:grave_forge");
    private static final int LIFETIME = 600;
    private static final int RADIUS = 5;
    private static final String PREFIX = "story.meridian_story.tomb.";
    private final Map<UUID, Offer> offers = new HashMap<>();
    private final StoryStore store;

    /**
     * 碑前只剩两样（用户 12-06：修补改用磨石，碑前不再修）：手持同号断剑用一枚旧剑碎片重铸（剑号不变）；
     * 剑彻底丢了，手持路引用一枚碎片补发（换新剑号，旧剑作废）。另一条重铸路是锻造台上的下界合金锭，见数据包配方。
     */
    private enum Work {
        REFORGE("reforge_broken", "reforged_broken"), REISSUE("reforge", "reforged");
        final String offer;
        final String done;
        Work(String offer, String done) {
            this.offer = offer;
            this.done = done;
        }
    }

    private record Offer(String nonce, Work work, String serial, long until) { }

    GraveForge(StoryStore store) {
        this.store = store;
        UseBlockCallback.EVENT.register((reader, level, hand, hit) -> {
            if (reader instanceof ServerPlayer player && hand == InteractionHand.MAIN_HAND
                    && player.isShiftKeyDown() && offer(player, hit.getBlockPos())) {
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });
    }

    void leave(ServerPlayer player) {
        offers.remove(player.getUUID());
    }

    private boolean offer(ServerPlayer player, BlockPos target) {
        var view = store.read(player);
        if (view.isEmpty() || !GraveVisits.ORIGIN.equals(view.get().facts().origin()) || !near(player, target)) {
            return false;
        }
        var grave = view.get().progress().getGrave();
        Work work = Work.REFORGE;
        if (player.getMainHandItem().is(GraveItems.GUIDE)) {
            work = Work.REISSUE;
        }
        if (!materials(player, grave, work)) {
            return false;
        }
        String nonce = UUID.randomUUID().toString();
        long until = player.level().getGameTime() + LIFETIME;
        offers.put(player.getUUID(), new Offer(nonce, work, grave.getSwordSerial(), until));
        var cost = Component.translatable(PREFIX + work.offer + "_cost");
        var selection = new StoryChat.Selection(nonce, 1, 0);
        player.sendSystemMessage(StoryChat.button(PREFIX + work.offer, cost, ChatFormatting.GOLD, selection, ACTION));
        return true;
    }

    private static boolean near(ServerPlayer player, BlockPos target) {
        if (player.level().dimension() != Level.OVERWORLD || !player.isAlive() || player.isSpectator()) {
            return false;
        }
        var stone = GraveSite.get(player.level()).anchor();
        return stone.isPresent() && stone.get().equals(target)
                && player.blockPosition().closerThan(target, RADIUS);
    }

    Optional<Component> choose(ServerPlayer player, StoryChat.Selection selection) {
        var offer = offers.get(player.getUUID());
        if (offer == null || !offer.nonce().equals(selection.nonce())) {
            return Optional.empty();
        }
        leave(player);
        var anchor = GraveSite.get(player.level()).anchor();
        if (selection.option() != 0 || selection.revision() != 1 || player.level().getGameTime() >= offer.until()
                || anchor.isEmpty() || !near(player, anchor.get())) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        var view = store.read(player);
        if (view.isEmpty() || !valid(player, view.get(), offer)) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        var fragment = ingredient(player, GraveItems.FRAGMENT);
        if (offer.work() == Work.REFORGE) {
            // 断剑原处换回完好的同号旧剑，「将断」清掉，磨过几次从头算。
            fragment.shrink(1);
            player.setItemInHand(InteractionHand.MAIN_HAND, GraveItems.gift(GraveItems.SWORD, offer.serial()));
            store.change(player, current -> {
                var keeper = current.progress().getGrave().toBuilder().setSwordBreaking(false).build();
                return current.progress().toBuilder().setGrave(keeper).build();
            });
        } else {
            String serial = UUID.randomUUID().toString();
            if (!store.change(player, current -> {
                if (!valid(player, current, offer)) {
                    return current.progress();
                }
                var updated = current.progress().getGrave().toBuilder().setSwordSerial(serial)
                        .setSwordBreaking(false).build();
                return current.progress().toBuilder().setGrave(updated).build();
            })) {
                return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
            }
            // 先收碎片再放剑：包满时碎片那一格正好空出来给剑，不掉在地上。
            fragment.shrink(1);
            player.getInventory().placeItemBackInInventory(GraveItems.gift(GraveItems.SWORD, serial));
        }
        Component label = Component.translatable(PREFIX + offer.work().offer);
        Component consequence = Component.translatable(PREFIX + offer.work().done);
        return Optional.of(StoryChat.accepted(player, selection, label, consequence));
    }

    private static boolean valid(ServerPlayer player, StoryStore.View view, Offer offer) {
        var grave = view.progress().getGrave();
        return GraveVisits.ORIGIN.equals(view.facts().origin()) && grave.getSwordSerial().equals(offer.serial())
                && materials(player, grave, offer.work());
    }

    private static boolean materials(ServerPlayer player, GraveKeeper grave, Work work) {
        if (grave.getDelivered() < GraveItems.GIFTS.size() || ingredient(player, GraveItems.FRAGMENT).isEmpty()) {
            return false;
        }
        var hand = player.getMainHandItem();
        if (work == Work.REFORGE) {
            return GraveItems.bound(hand, GraveItems.BROKEN_SWORD, grave.getSwordSerial());
        }
        return hand.is(GraveItems.GUIDE);
    }

    private static ItemStack ingredient(ServerPlayer player, Item item) {
        return player.getInventory().getNonEquipmentItems().stream()
                .filter(stack -> stack.is(item))
                .findFirst()
                .orElse(ItemStack.EMPTY);
    }
}
