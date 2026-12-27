package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

final class BequestGoods {
    static final String FORM = "meridian_story:side_step";
    enum Gift {
        JADE(() -> GraveItems.OLD_JADE, "jade"), NOTES(() -> Items.PAPER, "notes"),
        BUNDLE(() -> Items.BUNDLE, "bundle");
        final java.util.function.Supplier<Item> item;
        final String name;

        Gift(java.util.function.Supplier<Item> item, String name) {
            this.item = item;
            this.name = name;
        }

        ItemStack stack(RoadsideCase c) {
            var stack = new ItemStack(item.get());
            if (this == BUNDLE) {
                var supplies = java.util.List.of(new ItemStackTemplate(Items.BREAD),
                        new ItemStackTemplate(Items.STRING));
                stack.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(supplies));
            }
            stack.set(DataComponents.CUSTOM_NAME, LastRequest.text(name));
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
                tag.putString("bequest", c.getActor());
                if (this == JADE) {
                    tag.putInt("serial", c.getBequest().getSerial());
                }
            });
            return StoryIcons.apply(stack);
        }
    }

    static boolean stock(Mob actor, RoadsideCase c) {
        return stock(actor, c, true /* jade */);
    }

    /** 老人随身的东西；玉佩已经放进榻边展示框时不再另给一枚。 */
    static boolean stock(Mob actor, RoadsideCase c, boolean jade) {
        var bag = MobInventories.open(actor);
        for (var gift : Gift.values()) {
            if (gift == Gift.JADE && !jade) {
                continue;
            }
            if (bag.insert(gift.stack(c)) != 1) {
                return false;
            }
        }
        return true;
    }

    /**
     * 是不是同一件：物品和组件都一样。老档里的旧绳玉佩是改名的绿宝石，带同一案号、同一序号的也认作这一枚。
     */
    static boolean same(ItemStack held, ItemStack sample) {
        if (ItemStack.isSameItemSameComponents(sample, held)) {
            return true;
        }
        return sample.is(GraveItems.OLD_JADE) && legacyJade(held)
                && java.util.Objects.equals(held.get(DataComponents.CUSTOM_DATA), sample.get(DataComponents.CUSTOM_DATA));
    }

    /** 老档发出去的绿宝石玉佩：绿宝石，自定义数据里带 bequest 和 serial。 */
    static boolean legacyJade(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return stack.is(Items.EMERALD) && data != null && data.copyTag().contains("bequest")
                && data.copyTag().contains("serial");
    }

    /** 老档的绿宝石玉佩换成青玉佩，案号、序号、名字照旧；不是旧玉佩的原样返回。 */
    static ItemStack upgrade(ItemStack stack) {
        if (!legacyJade(stack)) {
            return stack;
        }
        var jade = new ItemStack(GraveItems.OLD_JADE);
        jade.set(DataComponents.CUSTOM_DATA, stack.get(DataComponents.CUSTOM_DATA));
        jade.set(DataComponents.CUSTOM_NAME, stack.get(DataComponents.CUSTOM_NAME));
        return jade;
    }

    /** 玩家行囊里找这一件；找到的若是老档的绿宝石玉佩，当场换成青玉佩。 */
    static int slot(ServerPlayer player, ItemStack sample) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            var held = inventory.getItem(slot);
            if (same(held, sample)) {
                if (!held.is(sample.getItem())) {
                    inventory.setItem(slot, upgrade(held));
                }
                return slot;
            }
        }
        return -1;
    }

    static boolean carries(Mob actor, ItemStack sample) {
        return MobInventories.open(actor).snapshot().stream().anyMatch(stack -> same(stack, sample));
    }

    static ItemStack take(Mob actor, ItemStack sample) {
        var bag = MobInventories.open(actor);
        for (int slot = 0; slot < MobInventory.SIZE; slot++) {
            if (same(bag.peek(slot), sample)) {
                return bag.extract(slot, 1);
            }
        }
        return ItemStack.EMPTY;
    }

    static boolean give(ServerPlayer player, Mob elder, ItemStack sample) {
        if (slot(player, sample) >= 0) {
            return true;
        }
        var inventory = player.getInventory();
        int vacant = inventory.getFreeSlot();
        if (vacant < 0) {
            return false;
        }
        var real = take(elder, sample);
        if (real.isEmpty()) {
            return false;
        }
        inventory.setItem(vacant, upgrade(real));
        return true;
    }

    private BequestGoods() { }
}
