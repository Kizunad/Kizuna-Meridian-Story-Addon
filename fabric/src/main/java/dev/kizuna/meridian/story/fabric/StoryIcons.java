package dev.kizuna.meridian.story.fabric;

import java.util.Map;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

/**
 * 剧情信物和货物的图标：底下仍是原版物品（背包里的认物逻辑一概不动），只在物品上挂一个 item_model，
 * 换成各自单独的贴图。老存档里已发出去的那件没有这个组件，进游戏后每秒扫一遍背包补上。
 */
final class StoryIcons {
    private static final String NAMESPACE = "meridian_story";

    /** 物品名（ITEM_NAME 或 CUSTOM_NAME 里的翻译键）→ 图标 id。 */
    private static final Map<String, String> BY_NAME = Map.ofEntries(
            Map.entry("letter.meridian_story.lone_star_fate.slip", "fate_slip"),
            Map.entry("letter.meridian_story.lone_star_fate.notebook", "fate_notebook"),
            Map.entry("letter.meridian_story.lone_star_fate.cord", "fate_cord"),
            Map.entry("letter.meridian_story.lone_star.waybill", "lone_star_waybill"),
            Map.entry("letter.meridian_story.lone_star.escort_stub", "escort_stub"),
            Map.entry("letter.meridian_story.lone_star.road_token", "road_token"),
            Map.entry("letter.meridian_story.lone_star.safe_stub", "safe_stub"),
            Map.entry("letter.meridian_story.lone_star.loaf", "gratitude_loaf"),
            Map.entry("letter.meridian_story.lone_star.pass", "pass_permit"),
            Map.entry("letter.meridian_story.reborn.fragment", "reborn_fragment"),
            Map.entry("letter.meridian_story.reborn.impression", "reborn_impression"),
            Map.entry("letter.meridian_story.reborn.testimony", "reborn_testimony"),
            Map.entry("letter.meridian_story.reborn.private_letter", "reborn_private_letter"),
            Map.entry("letter.meridian_story.reborn.public_letter", "reborn_public_letter"),
            Map.entry("story.meridian_story.escort_cart.crate", "escort_crate"),
            Map.entry("story.meridian_story.escort_cart.bill", "escort_bill"),
            Map.entry("story.meridian_story.midnight.parcel", "market_parcel"),
            Map.entry("story.meridian_story.bequest.notes", "side_step_notes"),
            Map.entry("story.meridian_story.bequest.bundle", "old_man_bundle"),
            Map.entry("story.meridian_story.village_ring.lots", "ring_lots"),
            Map.entry("story.meridian_story.herb.map", "herb_map"),
            Map.entry("story.meridian_story.herb.flower", "cliff_flower"),
            Map.entry("story.meridian_story.seller.fake", "fake_manual"));

    private StoryIcons() {
    }

    /** 按物品名认出它是哪一件剧情物品，挂上对应图标；认不出就原样返回。 */
    static ItemStack apply(ItemStack stack) {
        var id = iconFor(stack);
        if (id != null) {
            var model = Identifier.fromNamespaceAndPath(NAMESPACE, id);
            if (!model.equals(stack.get(DataComponents.ITEM_MODEL))) {
                stack.set(DataComponents.ITEM_MODEL, model);
            }
        }
        return stack;
    }

    static String iconFor(ItemStack stack) {
        if (stack.isEmpty()) {
            return null;
        }
        var key = nameKey(stack.get(DataComponents.CUSTOM_NAME));
        if (key == null) {
            key = nameKey(stack.get(DataComponents.ITEM_NAME));
        }
        if (key != null && BY_NAME.containsKey(key)) {
            return BY_NAME.get(key);
        }
        // 崖上的花没有自定义名，认它身上的采花标记。
        if (stack.is(Items.WITHER_ROSE)) {
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            if (data != null && data.copyTag().contains("meridian_story:harvest")) {
                return "cliff_flower";
            }
        }
        return null;
    }

    private static String nameKey(Component name) {
        return name != null && name.getContents() instanceof TranslatableContents translatable
                ? translatable.getKey() : null;
    }

    /** 老档补图标：每秒扫一遍背包，只改还没挂图标的。 */
    static void refresh(ServerPlayer player) {
        if (player.tickCount % 20 != 0) {
            return;
        }
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            apply(inventory.getItem(slot));
        }
    }
}
