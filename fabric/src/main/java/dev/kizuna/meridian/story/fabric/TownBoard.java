package dev.kizuna.meridian.story.fabric;

import java.util.List;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.registry.FlammableBlockRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

/** 城镇告示板（方块和它的物品），还有赏金客手里那张悬赏榜文。 */
final class TownBoard {
    private static final float STRENGTH = 2.5F;
    private static final int IGNITE_ODDS = 5;
    private static final int BURN_ODDS = 20;

    static final Block BLOCK = block("town_board");
    static final Item ITEM = Registry.register(BuiltInRegistries.ITEM, id("town_board"),
            new BlockItem(BLOCK, properties("town_board").useBlockDescriptionPrefix()));
    /** 赏金客左手那张：只当道具，创造栏里看得到，别处不掉落。 */
    static final Item POSTER = Registry.register(BuiltInRegistries.ITEM, id("bounty_poster"),
            new Item(properties("bounty_poster").stacksTo(1)));

    private TownBoard() { }

    static void initialize() {
        FlammableBlockRegistry.getDefaultInstance().add(BLOCK, IGNITE_ODDS, BURN_ODDS);
        var blocks = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:functional_blocks"));
        CreativeModeTabEvents.modifyOutputEvent(blocks).register(output -> output.accept(ITEM));
        var tools = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:tools_and_utilities"));
        CreativeModeTabEvents.modifyOutputEvent(tools).register(output -> output.accept(POSTER));
    }

    private static Block block(String name) {
        var key = ResourceKey.create(Registries.BLOCK, id(name));
        return Registry.register(BuiltInRegistries.BLOCK, key, new TownBoardBlock(BlockBehaviour.Properties.of()
                .setId(key).mapColor(MapColor.PODZOL).instrument(NoteBlockInstrument.BASS).strength(STRENGTH)
                .sound(SoundType.WOOD).noOcclusion().ignitedByLava().pushReaction(PushReaction.DESTROY)));
    }

    private static Item.Properties properties(String name) {
        var lore = new ItemLore(List.of(Component.translatable("item.meridian_story." + name + ".lore")));
        return new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id(name)))
                .component(DataComponents.LORE, lore);
    }

    private static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath("meridian_story", name);
    }
}
