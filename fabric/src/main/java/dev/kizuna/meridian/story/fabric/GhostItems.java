package dev.kizuna.meridian.story.fabric;

import java.util.List;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.ItemLore;

/** 鬼市旧物摊上才有的两件货，都是脏货：带血的镖局令牌、随葬的玉蝉。没有合成配方，也不进别处的战利品。 */
final class GhostItems {
    /** 带血的令牌：带在身上，镖局的追兵更容易认出你。 */
    static final Item TOKEN = register("bloody_escort_token");
    /** 陪葬玉：随葬的玉蝉。夜行时招来亡灵的几率比别的脏货高。 */
    static final Item CICADA = register("burial_jade_cicada");

    private GhostItems() { }

    static void initialize() {
        var tab = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:tools_and_utilities"));
        CreativeModeTabEvents.modifyOutputEvent(tab).register(output -> {
            output.accept(TOKEN);
            output.accept(CICADA);
        });
    }

    private static Item register(String name) {
        var id = Identifier.fromNamespaceAndPath("meridian_story", name);
        var key = ResourceKey.create(Registries.ITEM, id);
        var lore = new ItemLore(List.of(Component.translatable("item.meridian_story." + name + ".lore")));
        var properties = new Item.Properties().setId(key).stacksTo(1).component(DataComponents.LORE, lore);
        return Registry.register(BuiltInRegistries.ITEM, key, new Item(properties));
    }

    /** 身上（背包、快捷栏、副手）有没有带血的令牌。 */
    static boolean carriesToken(ServerPlayer player) {
        var bag = player.getInventory();
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            if (bag.getItem(slot).is(TOKEN)) {
                return true;
            }
        }
        return player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND).is(TOKEN);
    }
}
