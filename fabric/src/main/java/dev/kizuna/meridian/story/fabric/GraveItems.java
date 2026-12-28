package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.human.fabric.HumanWhetstone;
import dev.kizuna.meridian.story.server.GraveScabbardRules;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.GraveKeeper;
import dev.kizuna.meridian.technique.fabric.world.TechniqueWeaponReach;
import java.util.List;
import java.util.function.Function;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ToolMaterial;
import net.minecraft.world.item.WrittenBookItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.WrittenBookContent;
import net.minecraft.world.level.Level;

final class GraveItems {
    // 和原版铁剑同伤（用户 12-04 勾定，走查 W11）：原版铁剑是 sword(IRON, 3, -2.4)。
    private static final float SWORD_DAMAGE = 3;
    private static final float SWORD_SPEED = -2.4F;
    /** 握点到剑尖，米；和 meridian_weapon_length 里的一致。 */
    private static final double SWORD_LENGTH = 1.0;
    private static final int DURABILITY_NUMERATOR = 3;
    private static final int DURABILITY_DENOMINATOR = 4;
    static final Item MARKER = register("grave_marker", Item::new);
    static final Item SWORD = register("grave_sword", properties -> new Item(properties
            .sword(ToolMaterial.IRON, SWORD_DAMAGE, SWORD_SPEED)
            .component(DataComponents.ATTACK_RANGE, TechniqueWeaponReach.swing(SWORD_LENGTH))
            .durability(ToolMaterial.IRON.durability() * DURABILITY_NUMERATOR / DURABILITY_DENOMINATOR)));
    static final Item NOTES = register("yunxi_notes", properties -> {
        Component page = Component.translatable("book.meridian_story.yunxi_notes.page");
        // 标题、作者都只能存死一种语言，留空：名字走翻译键，谁留下的写在物品说明里。
        var book = new WrittenBookContent(Filterable.passThrough(""), "", 0,
                List.of(Filterable.passThrough(page)), true /* resolved */);
        return new WrittenBookItem(properties.stacksTo(1).component(DataComponents.WRITTEN_BOOK_CONTENT, book));
    });
    static final Item FRAGMENT = register("grave_fragment", Item::new);
    /** 旧剑断在交手里留下的半截，仍带本人剑号；不能磨、不能附魔、不能上铁砧，只能重铸。 */
    static final Item BROKEN_SWORD = register("broken_grave_sword", properties -> new Item(properties.stacksTo(1)));
    static final Item GUIDE = register("grave_guide", Guide::new);
    /** 传功山洞老人托付的青玉佩（旧绳玉佩）。原先是改名的绿宝石，会被当钱拿去跟村民换东西，改成剧情自己的物品。 */
    static final Item OLD_JADE = register("old_jade", properties -> new Item(properties.stacksTo(1)));
    static final List<Item> GIFTS = List.of(SWORD, NOTES, GUIDE);

    enum Scroll {
        UPPER("yunxi_upper_scroll"), LOWER("yunxi_lower_scroll");

        private final Identifier id;

        Scroll(String path) {
            id = Identifier.fromNamespaceAndPath("meridian_story", path);
        }

        Item item() {
            return BuiltInRegistries.ITEM.getOptional(id).orElseThrow();
        }

        boolean received(GraveKeeper grave) {
            return switch (this) {
                case UPPER -> grave.getUpperReceived();
                case LOWER -> grave.getLowerReceived();
            };
        }

        GraveKeeper mark(GraveKeeper grave) {
            var next = grave.toBuilder();
            switch (this) {
                case UPPER -> next.setUpperReceived(true /* upperReceived */);
                case LOWER -> next.setLowerReceived(true /* lowerReceived */);
            }
            return next.build();
        }
    }

    private GraveItems() { }

    static void initialize() {
        var tab = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:tools_and_utilities"));
        CreativeModeTabEvents.modifyOutputEvent(tab).register(output -> {
            output.accept(MARKER);
            output.accept(FRAGMENT);
            GIFTS.forEach(output::accept);
            output.accept(BROKEN_SWORD);
        });
        // 磨石补旧剑用剧情自己的基准（用户 12-06：旧剑补四分之一），每次照磨石配置递减。
        HumanWhetstone.registerBase(SWORD, () -> GraveScabbardRules.configured().sharpenBase());
    }

    static Item register(String name, Function<Item.Properties, Item> factory) {
        var id = Identifier.fromNamespaceAndPath("meridian_story", name);
        var key = ResourceKey.create(Registries.ITEM, id);
        var lore = new ItemLore(List.of(Component.translatable("item.meridian_story." + name + ".lore")));
        var properties = new Item.Properties().setId(key).component(DataComponents.LORE, lore);
        return Registry.register(BuiltInRegistries.ITEM, key, factory.apply(properties));
    }

    static ItemStack gift(Item item, String serial) {
        var stack = new ItemStack(item);
        var tag = new CompoundTag();
        tag.putString("inheritance", serial);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    static boolean bound(ItemStack stack, Item item, String serial) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return stack.is(item) && data != null && !serial.isEmpty()
                && serial.equals(data.copyTag().getStringOr("inheritance", ""));
    }

    private static final class Guide extends Item {
        Guide(Properties properties) {
            super(properties.stacksTo(1));
        }

        @Override
        public InteractionResult use(Level level, Player reader, InteractionHand hand) {
            if (reader instanceof ServerPlayer player) {
                player.sendSystemMessage(directions(GraveSite.get(player.level()), player));
            }
            return InteractionResult.SUCCESS;
        }
    }

    /** 冢址定死就指得出来，不等盖完；人在主世界时多说一句方向步数。 */
    static Component directions(GraveSite site, ServerPlayer reader) {
        var stone = site.located();
        if (stone.isEmpty()) {
            return Component.translatable("story.meridian_story.tomb.wait");
        }
        var at = stone.get();
        if (reader.level().dimension() != Level.OVERWORLD) {
            return Component.translatable("story.meridian_story.tomb.directions", at.getX(), at.getY(), at.getZ());
        }
        return Component.translatable("story.meridian_story.tomb.directions.way", at.getX(), at.getY(), at.getZ(),
                JianghuBearings.way(reader.blockPosition(), at));
    }
}
