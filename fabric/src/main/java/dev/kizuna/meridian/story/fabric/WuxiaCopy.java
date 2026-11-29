package dev.kizuna.meridian.story.fabric;

import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.WrittenBookContent;

/**
 * 渡口口供的抄件：当年摊赔时发给船户的那份，一本可以翻读的成书，第三页中间那一行被人改过。
 * 抄件认本人和序号，补认以后旧的那份作废。页面文字走语言键，翻读时按读者的语言显示。
 */
final class WuxiaCopy {
    static final int ALTERED_PAGE = 3;
    /** 改过那一行的墨色：比原抄的墨偏青。 */
    static final int NEW_INK = 0x2F4A78;
    private static final String KEY = "meridian_story_ferry_copy";
    private static final String OWNER = "owner";
    private static final String SERIAL = "serial";
    private static final String PREFIX = WuxiaRoad.PREFIX + "copy.";
    private static final int ORIGINAL = 0;

    private WuxiaCopy() { }

    static ItemStack create(ServerPlayer player, int serial) {
        var pages = new ArrayList<Filterable<Component>>();
        for (int page = 1; page < ALTERED_PAGE; page++) {
            pages.add(Filterable.passThrough(Component.translatable(PREFIX + "page." + page)));
        }
        // 第三页中间那一行墨色新些、笔锋往左收：后来被人添改过。
        var altered = Component.translatable(PREFIX + "page." + ALTERED_PAGE + ".head").append("\n")
                .append(Component.translatable(PREFIX + "page." + ALTERED_PAGE + ".altered").withColor(NEW_INK))
                .append("\n").append(Component.translatable(PREFIX + "page." + ALTERED_PAGE + ".tail"));
        pages.add(Filterable.passThrough(altered));
        var title = Component.translatable(PREFIX + "title").getString();
        var author = Component.translatable(PREFIX + "author").getString();
        var stack = new ItemStack(Items.WRITTEN_BOOK);
        stack.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(Filterable.passThrough(title), author,
                ORIGINAL, pages, true /* resolved */));
        stack.set(DataComponents.CUSTOM_NAME, Component.translatable(PREFIX + "title"));
        var data = new CompoundTag();
        var copy = new CompoundTag();
        copy.putString(OWNER, player.getStringUUID());
        copy.putInt(SERIAL, serial);
        data.put(KEY, copy);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        return stack;
    }

    /** 这本是不是本人的抄件；是就给序号，不是给 0。 */
    static int serial(ItemStack stack, UUID owner) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (!stack.is(Items.WRITTEN_BOOK) || data == null) {
            return 0;
        }
        var copy = data.copyTag().getCompoundOrEmpty(KEY);
        if (!copy.getStringOr(OWNER, "").equals(owner.toString())) {
            return 0;
        }
        return copy.getIntOr(SERIAL, 0);
    }

    /** 本人身上带着的、序号还有效的那份；没有给 0。 */
    static int carried(ServerPlayer player, int valid) {
        for (var stack : player.getInventory().getNonEquipmentItems()) {
            if (valid > 0 && serial(stack, player.getUUID()) == valid) {
                return valid;
            }
        }
        return 0;
    }
}
