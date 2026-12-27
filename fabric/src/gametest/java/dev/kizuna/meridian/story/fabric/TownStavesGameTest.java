package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.technique.fabric.world.TechniqueWeaponLengths;
import dev.kizuna.meridian.technique.fabric.world.TechniqueWeaponReach;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;

/** 兵器铺的白蜡棍：数值照货单、只有棍法认、木板能修，村民兵器匠偶尔卖。 */
public final class TownStavesGameTest {
    private static final double EPSILON = 1.0E-6;
    private static final int ROLLS = 2000;

    @GameTest
    public void statsFollowTheTradePool(GameTestHelper test) {
        // 货单木石档：伤害 5、耐久 131，同石剑。
        stats(test, TownStaves.WHITE_WAX_STAFF, 5.0, 131);
        test.assertTrue(new ItemStack(TownStaves.WHITE_WAX_STAFF).isValidRepairItem(new ItemStack(Items.OAK_PLANKS)), "木板修不了白蜡棍");
        test.succeed();
    }

    @GameTest
    public void clicksReachAsFarAsTheFormsAssume(GameTestHelper test) {
        // 平砍的距离在登记物品时定，招式的长度在数据包里；两处写的是同一个长度。
        var arms = new ArrayList<>(TownStaves.ALL);
        arms.addAll(TownSabers.ALL);
        arms.addAll(List.of(GhostRelics.SABER, GhostRelics.HAMMER, GhostRelics.AXE, GraveItems.SWORD));
        for (var arm : arms) {
            var stack = new ItemStack(arm);
            double length = TechniqueWeaponLengths.of(stack);
            test.assertTrue(length > 0, arm + " 没登记长度，招式按空手算");
            var range = stack.get(DataComponents.ATTACK_RANGE);
            test.assertTrue(range != null && range.equals(TechniqueWeaponReach.swing(length)), arm + " 平砍的距离和长度 " + length + " 对不上：" + range);
        }
        test.succeed();
    }

    @GameTest
    public void onlyStaffTechniquesKnowIt(GameTestHelper test) {
        for (var staff : TownStaves.ALL) {
            test.assertTrue(tagged(staff, "meridian:staves"), staff + " 不在棍标签里");
            for (String other : List.of("minecraft:swords", "minecraft:spears", "meridian:sabers", "minecraft:enchantable/sweeping")) {
                test.assertTrue(!tagged(staff, other), staff + " 进了 " + other);
            }
            for (String enchantable : List.of("weapon", "durability")) {
                test.assertTrue(tagged(staff, "minecraft:enchantable/" + enchantable), staff + " 上不了附魔 " + enchantable);
            }
            test.assertTrue(!tagged(staff, "meridian_humanoid:never_issued_at_birth"), staff + " 被出生配装排除，学棍的生人没棍可配");
        }
        test.succeed();
    }

    @GameTest
    public void weaponsmithsSellItNowAndThen(GameTestHelper test) {
        // 一级兵器匠偶尔有白蜡棍：交易挂在原版等级标签上，按几率摆出。
        trade(test, 1, "white_wax_staff", TownStaves.WHITE_WAX_STAFF);
        test.succeed();
    }

    private static void trade(GameTestHelper test, int level, String name, Item staff) {
        var trades = test.getLevel().registryAccess().lookupOrThrow(Registries.VILLAGER_TRADE);
        var key = ResourceKey.create(Registries.VILLAGER_TRADE, Identifier.fromNamespaceAndPath("meridian_story",
                "weaponsmith/" + level + "/emerald_" + name));
        var trade = trades.getOrThrow(key);
        test.assertTrue(trade.is(TagKey.create(Registries.VILLAGER_TRADE, Identifier.parse("minecraft:weaponsmith/level_" + level))),
                name + " 没挂到兵器匠 " + level + " 级");
        var villager = test.spawn(EntityTypes.VILLAGER, new BlockPos(1, 2, 1));
        var context = new LootContext.Builder(new LootParams.Builder(test.getLevel())
                .withParameter(LootContextParams.ORIGIN, villager.position())
                .withParameter(LootContextParams.THIS_ENTITY, villager)
                .withParameter(LootContextParams.ADDITIONAL_COST_COMPONENT_ALLOWED, net.minecraft.util.Unit.INSTANCE)
                .create(LootContextParamSets.VILLAGER_TRADE)).create(java.util.Optional.empty());
        int offered = 0;
        for (int roll = 0; roll < ROLLS; roll++) {
            var offer = trade.value().getOffer(context);
            if (offer != null) {
                offered++;
                test.assertTrue(offer.getResult().is(staff), "卖的不是这根棍 " + offer.getResult());
            }
        }
        // 数据里写的几率是四分之一，两千次里落在两成到三成之间。
        test.assertTrue(offered > ROLLS / 5 && offered < ROLLS * 3 / 10, name + " 摆出的次数 " + offered);
    }

    private static void stats(GameTestHelper test, Item staff, double damage, int durability) {
        var stack = new ItemStack(staff);
        double total = 1.0;
        for (var entry : stack.getOrDefault(net.minecraft.core.component.DataComponents.ATTRIBUTE_MODIFIERS,
                net.minecraft.world.item.component.ItemAttributeModifiers.EMPTY).modifiers()) {
            if (entry.attribute().value() == Attributes.ATTACK_DAMAGE.value() && entry.slot().test(EquipmentSlot.MAINHAND)) {
                total += entry.modifier().amount();
            }
        }
        test.assertTrue(Math.abs(total - damage) < EPSILON, BuiltInRegistries.ITEM.getKey(staff) + " 的伤害 " + total);
        test.assertTrue(stack.getMaxDamage() == durability, BuiltInRegistries.ITEM.getKey(staff) + " 的耐久 " + stack.getMaxDamage());
    }

    private static boolean tagged(Item item, String tag) {
        return new ItemStack(item).is(TagKey.create(Registries.ITEM, Identifier.parse(tag)));
    }
}
