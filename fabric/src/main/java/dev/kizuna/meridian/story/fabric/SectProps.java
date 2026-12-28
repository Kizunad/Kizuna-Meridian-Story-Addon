package dev.kizuna.meridian.story.fabric;

import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 关泊声和执事做手势时手里那样东西：拜帖、抄本、名牌、册子和笔。只借给手看，不掉落，做完就收。 */
final class SectProps {
    private static final Identifier BOOK = Identifier.fromNamespaceAndPath("meridian_story", "steward_book");
    private static final Identifier BRUSH = Identifier.fromNamespaceAndPath("meridian_story", "steward_brush");
    private static final List<EquipmentSlot> HANDS = List.of(EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND);

    private SectProps() { }

    /** 还没挂上墙的名牌。 */
    static ItemStack plate() {
        return new ItemStack(Items.SPRUCE_SIGN);
    }

    /** 执事翻开册子；要记一笔的，右手再拿笔。 */
    static void ledger(Mob steward, boolean writing) {
        show(steward, EquipmentSlot.OFFHAND, shaped(new ItemStack(Items.BOOK), BOOK));
        if (writing) {
            show(steward, EquipmentSlot.MAINHAND, shaped(new ItemStack(Items.STICK), BRUSH));
        }
    }

    /** 放到手里；那只手已经有东西就不放。 */
    static void show(Mob actor, EquipmentSlot hand, ItemStack prop) {
        if (actor.getItemBySlot(hand).isEmpty()) {
            actor.setItemSlot(hand, prop.copy());
            actor.setDropChance(hand, 0);
        }
    }

    /** 收走手里的道具；手里是别的东西就不动。 */
    static void clear(Mob actor) {
        for (var hand : HANDS) {
            if (prop(actor.getItemBySlot(hand))) {
                actor.setItemSlot(hand, ItemStack.EMPTY);
            }
        }
    }

    private static boolean prop(ItemStack held) {
        var model = held.get(DataComponents.ITEM_MODEL);
        return held.is(SectItems.CARD) || held.is(Items.SPRUCE_SIGN) || SectItems.pupil(held).isPresent()
                || BOOK.equals(model) || BRUSH.equals(model);
    }

    private static ItemStack shaped(ItemStack stack, Identifier model) {
        stack.set(DataComponents.ITEM_MODEL, model);
        return stack;
    }
}
