package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.currency.CurrencyCatalog;
import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.currency.ParcelEscrow;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.MarketVisit;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

final class MarketOrders {
    static final int OPEN = 2;
    static final int REISSUE = 3;
    static final Identifier FRAGMENT = Identifier.parse("meridian_currency:silver_fragment");
    private final ServerPlayer player;
    private final String key;
    private final MarketVisit record;
    private final CurrencyService money;

    MarketOrders(ServerPlayer player, String key, MarketVisit record) {
        this.player = player;
        this.key = key;
        this.record = record;
        money = CurrencyService.get(player.level().getServer());
    }

    private UUID order(String branch) {
        return TempleMarkets.id(key + "/" + branch);
    }

    UUID ticket() {
        return order("relic");
    }

    /** 收货人收这件货付的封银包：包上写的碎银数和真假都按本案记下的来。 */
    ParcelEscrow.Offer parcel(ItemStack goods) {
        var wrapper = new ItemStack(Items.RABBIT_HIDE);
        wrapper.set(DataComponents.CUSTOM_NAME, text("parcel"));
        StoryIcons.apply(wrapper);
        var contents = record.getPaper() ? ParcelEscrow.Contents.PAPER : ParcelEscrow.Contents.SILVER;
        var payment = new CurrencyCatalog.Bundle(FRAGMENT, record.getSilverFragments());
        var seal = new ParcelEscrow.Seal(wrapper, payment, contents, record.getDawn());
        return new ParcelEscrow.Offer(order("parcel"), goods, seal);
    }

    private boolean hasMark(String name, String value, String serial, String item) {
        var bag = player.getInventory();
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            var stack = bag.getItem(slot);
            var data = stack.get(DataComponents.CUSTOM_DATA);
            if (data != null && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(item)) {
                var tag = data.copyTag();
                if (value.equals(tag.getStringOr(name, "")) && (serial.isEmpty()
                        || serial.equals(tag.getStringOr("meridian_currency_seal", "")))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 身上带着本夜买下的脏货。老档一夜一件时的旧货按旧签和货名认。 */
    boolean carriesRelic() {
        var tag = TempleMarkets.id(record.getAltar() + "/" + record.getDawn());
        if (!record.getRelicItem().isEmpty()) {
            return hasMark(GhostGoods.TICKET, tag.toString(), "", record.getRelicItem());
        }
        var bag = player.getInventory();
        var carried = new java.util.ArrayList<ItemStack>();
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            carried.add(bag.getItem(slot));
        }
        return GhostGoods.haunting(carried, tag.toString()).isPresent();
    }

    boolean carriesParcel() {
        return hasMark("meridian_currency_order", order("parcel").toString(), Integer.toString(record.getSerial()),
                "minecraft:rabbit_hide");
    }

    boolean sold() {
        return money.receipt(order("parcel")).isPresent();
    }

    void remind(int action) {
        String label = action == OPEN ? "open" : "reissue";
        button(label, action, text(label + ".cost"), record.getSerial());
    }

    private void button(String label, int action, Component cost, long revision) {
        var selection = new StoryChat.Selection(key, revision, action);
        var button = StoryChat.button(MidnightMarket.KEY + label, cost, ChatFormatting.GOLD, selection,
                MidnightMarket.ACTION);
        player.sendSystemMessage(Component.empty().append(button).append(" ").append(cost));
    }

    void sell(Mob buyer, ItemStack goods) {
        money.parcels().sell(player, buyer, parcel(goods));
    }

    void preview(Mob buyer, ItemStack goods) {
        money.parcels().preview(player, buyer, parcel(goods));
    }

    void open() {
        money.parcels().open(player, order("parcel"), record.getSerial());
    }

    void reissue() {
        money.parcels().reissue(player, order("parcel"), Math.incrementExact(record.getSerial()));
    }

    static MutableComponent text(String suffix, Object... args) {
        return Component.translatable(MidnightMarket.KEY + suffix, args);
    }
}
