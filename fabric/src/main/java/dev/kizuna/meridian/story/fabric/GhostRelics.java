package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.technique.fabric.world.TechniqueWeaponReach;
import java.util.List;
import java.util.function.Function;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ToolMaterial;
import net.minecraft.world.item.WrittenBookItem;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.Weapon;
import net.minecraft.world.item.component.WrittenBookContent;

/**
 * 鬼市荒庙独有的兵器、杂物和可读的书，都是脏货：没有合成配方，也不进别处的战利品，只由鬼市标签摆上摊。
 * 兵器数值照原版铁档写死（暂定，交易池的同类兵器做出来后再对齐）；兵器类标签挂在数据里，功法按标签认兵器。
 */
final class GhostRelics {
    /** 刀：铁剑的伤害、攻速、耐久。进 minecraft:swords，剑法、刀法和破门术都认。 */
    static final float SABER_DAMAGE = 3.0F;
    static final float SABER_SPEED = -2.4F;
    /** 斧：原版铁斧。 */
    static final float AXE_DAMAGE = 6.0F;
    static final float AXE_SPEED = -3.1F;
    /** 锤：比铁斧重一档、更慢，满伤 9、攻速 0.8；附魔按原版锤（mace）的标签走。 */
    static final double HAMMER_DAMAGE = 8.0;
    static final double HAMMER_SPEED = -3.2;
    /** 斧和锤握点到头，米；和 meridian_weapon_length 里的一致。 */
    private static final double HEAVY_LENGTH = 0.88;
    /** 弓：原版弓的耐久。 */
    static final int BOW_DURABILITY = 384;

    static final Item SABER = register("notched_blood_saber",
            properties -> new Item(properties.sword(ToolMaterial.IRON, SABER_DAMAGE, SABER_SPEED)
                    .component(DataComponents.ATTACK_RANGE, TechniqueWeaponReach.swing(TownSabers.LENGTH))));
    /** 矛：原版铁矛的全套参数。 */
    static final Item SPEAR = register("rusted_broken_spear", properties -> new Item(properties.spear(
            ToolMaterial.IRON, 0.95F, 0.95F, 0.6F, 2.5F, 11.0F, 6.75F, 5.1F, 11.25F, 4.6F)));
    static final Item HAMMER = register("executioners_hammer", properties -> new Item(properties
            .durability(ToolMaterial.IRON.durability())
            .repairable(ToolMaterial.IRON.repairItems())
            .enchantable(ToolMaterial.IRON.enchantmentValue())
            .attributes(hammerAttributes())
            .component(DataComponents.WEAPON, new Weapon(1))
            .component(DataComponents.ATTACK_RANGE, TechniqueWeaponReach.swing(HEAVY_LENGTH))));
    static final Item AXE = register("ownerless_mountain_axe",
            properties -> new AxeItem(ToolMaterial.IRON, AXE_DAMAGE, AXE_SPEED,
                    properties.component(DataComponents.ATTACK_RANGE, TechniqueWeaponReach.swing(HEAVY_LENGTH))));
    static final Item BOW = register("broken_string_bow",
            properties -> new BowItem(properties.durability(BOW_DURABILITY).enchantable(1)));
    static final List<Item> WEAPONS = List.of(SABER, SPEAR, HAMMER, AXE, BOW);

    static final Item TALLY = register("half_execution_tally", properties -> new Item(properties.stacksTo(1)));
    static final Item PAWN_TICKET = register("dead_mans_pawn_ticket", properties -> new Item(properties.stacksTo(1)));
    static final List<Item> CURIOS = List.of(TALLY, PAWN_TICKET);

    static final Item LEDGER = book("nameless_ledger");
    static final Item DIARY = book("strangers_diary");
    static final Item MAP_PAGE = book("torn_map_page");
    static final Item WANTED = book("wanted_notice");
    static final List<Item> BOOKS = List.of(LEDGER, DIARY, MAP_PAGE, WANTED);

    private GhostRelics() { }

    static void initialize() {
        var combat = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:combat"));
        CreativeModeTabEvents.modifyOutputEvent(combat).register(output -> WEAPONS.forEach(output::accept));
        var tools = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:tools_and_utilities"));
        CreativeModeTabEvents.modifyOutputEvent(tools).register(output -> {
            CURIOS.forEach(output::accept);
            BOOKS.forEach(output::accept);
        });
    }

    private static ItemAttributeModifiers hammerAttributes() {
        return ItemAttributeModifiers.builder()
                .add(Attributes.ATTACK_DAMAGE, new AttributeModifier(Item.BASE_ATTACK_DAMAGE_ID, HAMMER_DAMAGE,
                        AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ATTACK_SPEED, new AttributeModifier(Item.BASE_ATTACK_SPEED_ID, HAMMER_SPEED,
                        AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .build();
    }

    /** 右键翻读的书：正文是一页可翻译的文字。标题留空：原版会拿非空标题当物品名，盖掉可翻译的名字。 */
    private static Item book(String name) {
        return register(name, properties -> {
            Component page = Component.translatable("book.meridian_story." + name + ".page");
            var content = new WrittenBookContent(Filterable.passThrough(""), "", 0,
                    List.of(Filterable.passThrough(page)), true /* resolved */);
            return new WrittenBookItem(properties.stacksTo(1).component(DataComponents.WRITTEN_BOOK_CONTENT, content));
        });
    }

    private static Item register(String name, Function<Item.Properties, Item> factory) {
        var id = Identifier.fromNamespaceAndPath("meridian_story", name);
        var key = ResourceKey.create(Registries.ITEM, id);
        var lore = new ItemLore(List.of(Component.translatable("item.meridian_story." + name + ".lore")));
        var properties = new Item.Properties().setId(key).component(DataComponents.LORE, lore);
        return Registry.register(BuiltInRegistries.ITEM, key, factory.apply(properties));
    }
}
