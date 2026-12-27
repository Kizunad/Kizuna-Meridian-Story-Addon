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
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ToolMaterial;
import net.minecraft.world.item.component.ItemLore;

/**
 * 兵器铺里寻常能买到的刀。只进 meridian:sabers，不进 minecraft:swords：刀法认刀，剑法不认；
 * 附魔另挂原版的可附魔标签。修补材料用常见料，学了刀法的生人出生就能配上（BirthWeapon 按修补材料分档）。
 */
final class TownSabers {
    /** 刀在材质加成之外的伤害、攻速，同原版剑。 */
    static final float DAMAGE = 3.0F;
    static final float SPEED = -2.4F;
    /** 握点到刀尖，米；和 meridian_weapon_length 里的一致。 */
    static final double LENGTH = 1.0;

    /** 木背练刀的修补料：木板或原版石器那一组。 */
    private static final TagKey<Item> WOODEN_REPAIR = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath("meridian_story", "wooden_saber_repair"));
    /** 精钢档：伤害、耐久在铁和钻石之间，铁锭就能修；挖掘等级、附魔能力同铁。 */
    private static final ToolMaterial STEEL = new ToolMaterial(BlockTags.INCORRECT_FOR_IRON_TOOL, 600,
            ToolMaterial.IRON.speed(), 2.5F, ToolMaterial.IRON.enchantmentValue(), ItemTags.IRON_TOOL_MATERIALS);
    /** 木石档：伤害、耐久同石器。 */
    private static final ToolMaterial HARDWOOD = new ToolMaterial(BlockTags.INCORRECT_FOR_STONE_TOOL,
            ToolMaterial.STONE.durability(), ToolMaterial.STONE.speed(), ToolMaterial.STONE.attackDamageBonus(),
            ToolMaterial.STONE.enchantmentValue(), WOODEN_REPAIR);

    static final Item STEEL_SABER = register("broad_tipped_steel_saber", STEEL);
    static final Item TRAINING_SABER = register("wooden_training_saber", HARDWOOD);
    static final List<Item> ALL = List.of(TRAINING_SABER, STEEL_SABER);

    private TownSabers() { }

    static void initialize() {
        var combat = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:combat"));
        CreativeModeTabEvents.modifyOutputEvent(combat).register(output -> ALL.forEach(output::accept));
    }

    private static Item register(String name, ToolMaterial material) {
        var key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("meridian_story", name));
        var lore = new ItemLore(List.of(Component.translatable("item.meridian_story." + name + ".lore")));
        var properties = new Item.Properties().setId(key).component(DataComponents.LORE, lore);
        return Registry.register(BuiltInRegistries.ITEM, key, new Item(properties.sword(material, DAMAGE, SPEED)
                .component(DataComponents.ATTACK_RANGE, TechniqueWeaponReach.swing(LENGTH))));
    }
}
