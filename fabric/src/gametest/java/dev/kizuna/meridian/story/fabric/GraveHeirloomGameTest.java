package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.origin.fabric.OriginNetworking;
import dev.kizuna.meridian.story.server.StoryProgress;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.SmithingRecipe;
import net.minecraft.world.item.crafting.SmithingRecipeInput;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.GameType;

/** 养父的旧剑（用户 12-07）：不能附魔、不能上铁砧修，拿在手上用到断变成同号断剑，断剑能在锻造台上用下界合金锭重铸。 */
public final class GraveHeirloomGameTest {
    private static final int TIMEOUT = 1200;
    private static final String SERIAL = "heirloom-test-serial";

    @GameTest
    public void heirloomRefusesEnchantingAndAnvilRepair(GameTestHelper test) {
        var sword = GraveItems.gift(GraveItems.SWORD, SERIAL);
        sword.setDamageValue(60);
        var sharpness = test.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.SHARPNESS);
        test.assertFalse(sword.isEnchantable(), "旧剑可以放进附魔台");
        test.assertFalse(sharpness.value().canEnchant(sword), "附魔书能附到旧剑上");
        test.assertFalse(sword.isValidRepairItem(new ItemStack(Items.IRON_INGOT)), "铁锭能修旧剑");
        var broken = GraveItems.gift(GraveItems.BROKEN_SWORD, SERIAL);
        test.assertFalse(broken.isEnchantable(), "断剑可以放进附魔台");
        var book = new ItemStack(Items.ENCHANTED_BOOK);
        var enchants = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        enchants.set(sharpness, 1);
        book.set(DataComponents.STORED_ENCHANTMENTS, enchants.toImmutable());
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.experienceLevel = 30;
        for (var right : new ItemStack[] {new ItemStack(Items.IRON_INGOT), sword.copy(), book}) {
            var anvil = new AnvilMenu(0, player.getInventory(), ContainerLevelAccess.NULL);
            anvil.getSlot(AnvilMenu.INPUT_SLOT).set(sword.copy());
            anvil.getSlot(AnvilMenu.ADDITIONAL_SLOT).set(right);
            anvil.createResult();
            test.assertTrue(anvil.getSlot(AnvilMenu.RESULT_SLOT).getItem().isEmpty(),
                    "铁砧给出了结果，右格 " + right.getItem());
        }
        // 反过来把旧剑放右格（拿它当材料给别的剑）也不行。
        var anvil = new AnvilMenu(0, player.getInventory(), ContainerLevelAccess.NULL);
        anvil.getSlot(AnvilMenu.INPUT_SLOT).set(new ItemStack(Items.IRON_SWORD));
        anvil.getSlot(AnvilMenu.ADDITIONAL_SLOT).set(sword.copy());
        anvil.createResult();
        test.assertTrue(anvil.getSlot(AnvilMenu.RESULT_SLOT).getItem().isEmpty(), "旧剑能当铁砧材料");
        test.assertTrue(EnchantmentHelper.getEnchantmentsForCrafting(sword).isEmpty(), "旧剑带着附魔");
        test.succeed();
    }

    @GameTest
    public void netheriteReforgesBrokenSwordKeepingItsNumber(GameTestHelper test) {
        var key = ResourceKey.<Recipe<?>>create(Registries.RECIPE, Identifier.parse("meridian_story:reforge_grave_sword"));
        var holder = test.getLevel().recipeAccess().byKey(key).orElse(null);
        test.assertTrue(holder != null && holder.value() instanceof SmithingRecipe, "缺少断剑的锻造台配方");
        var recipe = (SmithingRecipe) holder.value();
        var input = new SmithingRecipeInput(ItemStack.EMPTY, GraveItems.gift(GraveItems.BROKEN_SWORD, SERIAL),
                new ItemStack(Items.NETHERITE_INGOT));
        test.assertTrue(recipe.matches(input, test.getLevel()), "断剑加下界合金锭不匹配");
        var result = recipe.assemble(input);
        test.assertTrue(GraveItems.bound(result, GraveItems.SWORD, SERIAL), "重铸出来的剑丢了剑号");
        test.assertTrue(result.getDamageValue() == 0, "重铸出来的剑带着损耗");
        test.assertTrue(result.getOrDefault(dev.kizuna.meridian.human.fabric.HumanWhetstone.SHARPENED, 0) == 0,
                "重铸出来的剑带着磨过的次数");
        var plain = new SmithingRecipeInput(ItemStack.EMPTY, new ItemStack(Items.IRON_SWORD),
                new ItemStack(Items.NETHERITE_INGOT));
        test.assertFalse(recipe.matches(plain, test.getLevel()), "普通铁剑也能走断剑配方");
        test.succeed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void heldSwordWornThroughSnapsIntoBrokenSword(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, GraveVisits.ORIGIN));
        var serial = new String[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(owner.packets()
                .anyMatch(packet -> packet.type().equals(OriginNetworking.OFFER.type())), "等待出身卡"))
                .thenExecute(() -> owner.chooseOrigin(GraveVisits.ORIGIN))
                .thenWaitUntil(() -> {
                    serial[0] = StoryProgress.read(new PhysiqueScene(owner.player()).body()).getGrave().getSwordSerial();
                    test.assertTrue(!serial[0].isEmpty(), "等待剑号");
                })
                .thenExecute(() -> {
                    var player = owner.player();
                    player.setGameMode(GameType.SURVIVAL);
                    var sword = GraveItems.gift(GraveItems.SWORD, serial[0]);
                    sword.setDamageValue(sword.getMaxDamage() - 1);
                    player.setItemSlot(EquipmentSlot.MAINHAND, sword);
                    // 砍人掉耐久走的就是这一下；用到断不消失，原处换成断剑。
                    player.getMainHandItem().hurtAndBreak(1, player, EquipmentSlot.MAINHAND);
                    var hand = player.getMainHandItem();
                    test.assertTrue(GraveItems.bound(hand, GraveItems.BROKEN_SWORD, serial[0]),
                            "旧剑断了没留下同号断剑，手上是 " + hand.getItem());
                    test.assertTrue(owner.chat().stream().anyMatch(message -> message.getContents().toString()
                            .contains("story.meridian_story.scabbard.snapped")), "断剑没有旁白");
                    // 别人的剑（不同剑号）也是旧剑物品，一样断成断剑；普通铁剑照原版碎掉。
                    var iron = new ItemStack(Items.IRON_SWORD);
                    iron.setDamageValue(iron.getMaxDamage() - 1);
                    player.setItemSlot(EquipmentSlot.MAINHAND, iron);
                    player.getMainHandItem().hurtAndBreak(1, player, EquipmentSlot.MAINHAND);
                    test.assertTrue(player.getMainHandItem().isEmpty(), "普通铁剑被换成了断剑");
                })
                .thenExecute(owner::close).thenSucceed();
    }
}
