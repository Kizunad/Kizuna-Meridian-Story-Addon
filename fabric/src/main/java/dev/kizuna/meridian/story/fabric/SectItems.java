package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.SectRules;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

/** 拜师用的拜帖，和师父亲手抄给弟子的抄本：抄本就是那一卷的卷轴，另写着给谁、哪家，名字和图标各是各的。 */
final class SectItems {
    static final Item CARD = GraveItems.register("visiting_card", properties -> new Item(properties.stacksTo(16)));
    private static final String SECT = "sect";
    private static final String OWNER = "sect_pupil";
    /** 白苇馆亲授的三卷 → 抄本的名字和图标用的那一段。 */
    static final Map<String, String> COPIES = Map.of(
            "meridian_story:weijian_upper", "baiwei_copy_upper",
            "meridian_story:weijian_middle", "baiwei_copy_middle",
            "meridian_story:weijian_lower", "baiwei_copy_lower");

    private SectItems() { }

    static void initialize() {
        var tab = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:tools_and_utilities"));
        CreativeModeTabEvents.modifyOutputEvent(tab).register(output -> output.accept(CARD));
    }

    /** 师父抄给这名弟子的一卷；目录里没有这一卷的卷轴时为空。 */
    static Optional<ItemStack> copy(ServerPlayer pupil, String volume) {
        var name = COPIES.get(volume);
        if (name == null) {
            return Optional.empty();
        }
        return TechniqueScrollItems.scrolls().values().stream()
                .filter(item -> item.scroll().volume().getId().equals(volume)).findFirst().map(item -> {
                    var stack = new ItemStack(item);
                    var tag = new CompoundTag();
                    tag.putString(SECT, SectRules.BAIWEI);
                    tag.putString(OWNER, pupil.getStringUUID());
                    stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
                    stack.set(DataComponents.ITEM_NAME, Component.translatable("item.meridian_story." + name));
                    stack.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("meridian_story", name));
                    stack.set(DataComponents.LORE, new ItemLore(List.of(
                            Component.translatable("item.meridian_story.baiwei_copy.lore", pupil.getName()))));
                    return stack;
                });
    }

    /** 这一叠是不是亲授的抄本；是的话给了谁。 */
    static Optional<UUID> pupil(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return Optional.empty();
        }
        var tag = data.copyTag();
        if (!tag.getStringOr(SECT, "").equals(SectRules.BAIWEI)) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(tag.getStringOr(OWNER, "")));
        } catch (IllegalArgumentException broken) {
            return Optional.empty();
        }
    }
}
