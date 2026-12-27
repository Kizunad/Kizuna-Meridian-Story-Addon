package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.technique.fabric.world.TechniqueWeaponReach;
import java.util.List;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ToolMaterial;
import net.minecraft.world.item.component.ItemLore;

/**
 * 兵器铺里寻常能买到的棍。只进 meridian:staves，剑法、刀法都不认；附魔只挂通用近战那几样，没有横扫。
 * 修补材料是木板，学了棍法的生人出生就能配上（BirthWeapon 按修补材料分档）。
 */
final class TownStaves {
    /** 木石档，数值照货单，同石剑。 */
    private static final ToolMaterial WHITE_WAX = new ToolMaterial(BlockTags.INCORRECT_FOR_WOODEN_TOOL,
            ToolMaterial.STONE.durability(), ToolMaterial.WOOD.speed(), ToolMaterial.STONE.attackDamageBonus(),
            ToolMaterial.WOOD.enchantmentValue(), ItemTags.WOODEN_TOOL_MATERIALS);

    /** 全长两米、握在中段，出手时把往后滑，从离尾两成处算到棍梢；和 meridian_weapon_length 里的一致。 */
    private static final double LENGTH = 1.61;

    static final Item WHITE_WAX_STAFF = register("white_wax_staff", WHITE_WAX);
    static final List<Item> ALL = List.of(WHITE_WAX_STAFF);

    private TownStaves() { }

    static void initialize() {
        var combat = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:combat"));
        CreativeModeTabEvents.modifyOutputEvent(combat).register(output -> ALL.forEach(output::accept));
    }

    private static Item register(String name, ToolMaterial material) {
        var key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("meridian_story", name));
        var lore = new ItemLore(List.of(Component.translatable("item.meridian_story." + name + ".lore")));
        var properties = new Item.Properties().setId(key).component(DataComponents.LORE, lore);
        return Registry.register(BuiltInRegistries.ITEM, key,
                new Item(properties.sword(material, TownSabers.DAMAGE, TownSabers.SPEED)
                        .component(DataComponents.ATTACK_RANGE, TechniqueWeaponReach.swing(LENGTH))));
    }
}
