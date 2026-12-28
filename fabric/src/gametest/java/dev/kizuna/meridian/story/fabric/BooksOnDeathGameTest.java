package dev.kizuna.meridian.story.fabric;

import dev.kizuna.backpack3d.item.AccessoryItems;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;

/**
 * 死后身上的东西：炁脉札记、功法谱，守墓人的路引、旧札、旧剑和《云溪剑谱》两卷留着，铜钱和剑鞘照原版掉在原地
 * （走查 12-25：全掉了，捡不回来就再没有）。
 */
public final class BooksOnDeathGameTest {
    private static final int LIMIT = 400;
    private static final float LETHAL = 1000;
    private static final int NOTES_SLOT = 3;
    private static final int CODEX_SLOT = 20;
    private static final int COINS = 7;
    private static final int TOKEN_SLOT = 10;
    private static final int WORN = 5;

    @GameTest(maxTicks = LIMIT)
    public void booksStayAndCoinsDrop(GameTestHelper test) {
        var person = StoryPlayer.join(test, UUID.randomUUID());
        var player = person.player();
        test.startSequence().thenWaitUntil(() -> test.assertTrue(new StoryBodies().read(player).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    pack(test, player);
                    var revived = dieAndRespawn(test, player);
                    var pack = revived.getInventory();
                    test.assertTrue(pack.getItem(NOTES_SLOT).is(item("meridian_progression:fragment_scroll")),
                            "炁脉札记没留在原来那一格：" + pack.getItem(NOTES_SLOT));
                    test.assertTrue(pack.getItem(CODEX_SLOT).is(item("meridian_technique:technique_codex")),
                            "功法谱没留在原来那一格：" + pack.getItem(CODEX_SLOT));
                    test.assertTrue(pack.countItem(coin()) == 0, "铜钱也留下了");
                    int books = dropped(test, item("meridian_progression:fragment_scroll"))
                            + dropped(test, item("meridian_technique:technique_codex"));
                    test.assertTrue(books == 0, "地上还掉了 " + books + " 本");
                    test.assertTrue(dropped(test, coin()) == COINS, "地上的铜钱 " + dropped(test, coin()));
                    person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void graveTokensStay(GameTestHelper test) {
        // 路引、旧札、断剑各在一格；剑号要跟着留下，断剑重铸时认它。
        var person = StoryPlayer.join(test, UUID.randomUUID());
        var player = person.player();
        test.startSequence().thenWaitUntil(() -> test.assertTrue(new StoryBodies().read(player).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    pack(test, player);
                    String serial = UUID.randomUUID().toString();
                    var tokens = List.of(GraveItems.GUIDE, GraveItems.NOTES, GraveItems.SWORD, GraveItems.BROKEN_SWORD);
                    for (int i = 0; i < tokens.size(); i++) {
                        player.getInventory().setItem(TOKEN_SLOT + i, GraveItems.gift(tokens.get(i), serial));
                    }
                    var revived = dieAndRespawn(test, player);
                    for (int i = 0; i < tokens.size(); i++) {
                        var stack = revived.getInventory().getItem(TOKEN_SLOT + i);
                        test.assertTrue(GraveItems.bound(stack, tokens.get(i), serial),
                                "没留在原来那一格：" + tokens.get(i) + "，那里是 " + stack);
                        test.assertTrue(dropped(test, tokens.get(i)) == 0, "地上还掉了 " + tokens.get(i));
                    }
                    person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void yunxiScrollsStay(GameTestHelper test) {
        // 两卷只在开局发一次，没读就死了也不能丢。
        var person = StoryPlayer.join(test, UUID.randomUUID());
        var player = person.player();
        test.startSequence().thenWaitUntil(() -> test.assertTrue(new StoryBodies().read(player).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    pack(test, player);
                    var volumes = List.of(YunxiScrolls.UPPER, YunxiScrolls.LOWER);
                    for (int i = 0; i < volumes.size(); i++) {
                        player.getInventory().setItem(TOKEN_SLOT + i, YunxiScrolls.scroll(volumes.get(i)));
                    }
                    var revived = dieAndRespawn(test, player);
                    for (int i = 0; i < volumes.size(); i++) {
                        var scroll = YunxiScrolls.scroll(volumes.get(i)).getItem();
                        var stack = revived.getInventory().getItem(TOKEN_SLOT + i);
                        test.assertTrue(stack.is(scroll) && stack.getCount() == 1,
                                "没留在原来那一格：" + volumes.get(i) + "，那里是 " + stack);
                        test.assertTrue(YunxiScrolls.count(revived, volumes.get(i)) == 1, "多出一卷 " + volumes.get(i));
                        test.assertTrue(dropped(test, scroll) == 0, "地上还掉了 " + volumes.get(i));
                    }
                    test.assertTrue(dropped(test, coin()) == COINS, "地上的铜钱 " + dropped(test, coin()));
                    person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void sheathedSwordStaysWhileTheScabbardDrops(GameTestHelper test) {
        var person = StoryPlayer.join(test, UUID.randomUUID());
        var player = person.player();
        test.startSequence().thenWaitUntil(() -> test.assertTrue(new StoryBodies().read(player).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    pack(test, player);
                    String serial = UUID.randomUUID().toString();
                    var sword = GraveItems.gift(GraveItems.SWORD, serial);
                    sword.setDamageValue(WORN);
                    GraveScabbardGameTest.wear(player, sword);
                    var revived = dieAndRespawn(test, player);
                    test.assertTrue(revived.getInventory().countItem(GraveItems.SWORD) == 1,
                            "鞘里的旧剑没留下来：" + revived.getInventory().countItem(GraveItems.SWORD));
                    test.assertTrue(revived.getInventory().contains(stack ->
                            GraveItems.bound(stack, GraveItems.SWORD, serial) && stack.getDamageValue() == WORN),
                            "留下的旧剑换了剑号或磨损");
                    var scabbards = fallen(test).filter(stack -> AccessoryItems.definition(stack) != null).toList();
                    test.assertTrue(scabbards.size() == 1, "地上的剑鞘 " + scabbards.size());
                    test.assertTrue(AccessoryItems.contents(scabbards.getFirst(), revived.registryAccess()).stream()
                            .allMatch(ItemStack::isEmpty), "掉下的鞘里还有一把剑");
                    person.close();
                }).thenSucceed();
    }

    /** 清空身上，放两本书和几枚铜钱，站到测试场地里。 */
    static void pack(GameTestHelper test, ServerPlayer player) {
        player.setGameMode(GameType.SURVIVAL);
        player.setNoGravity(true);
        var feet = test.absolutePos(new BlockPos(3, 2, 3));
        player.snapTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
        var pack = player.getInventory();
        pack.clearContent();
        pack.setItem(NOTES_SLOT, new ItemStack(item("meridian_progression:fragment_scroll")));
        pack.setItem(CODEX_SLOT, new ItemStack(item("meridian_technique:technique_codex")));
        pack.setItem(0, new ItemStack(coin(), COINS));
    }

    static ServerPlayer dieAndRespawn(GameTestHelper test, ServerPlayer player) {
        var hit = new VanillaDamageFabric.DirectDamage(player, player.damageSources().genericKill(), "head", LETHAL);
        test.assertTrue(VanillaDamageFabric.damageDirect(hit).isPresent() && !player.isAlive(), "没有倒下");
        player.connection.handleClientCommand(new ServerboundClientCommandPacket(
                ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
        var revived = player.level().getServer().getPlayerList().getPlayer(player.getUUID());
        test.assertTrue(revived != null && revived != player, "没有换出新身体");
        revived.setNoGravity(true);
        revived.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        return revived;
    }

    private static int dropped(GameTestHelper test, Item item) {
        return fallen(test).filter(stack -> stack.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static Stream<ItemStack> fallen(GameTestHelper test) {
        var around = new AABB(test.absolutePos(new BlockPos(3, 2, 3))).inflate(6);
        return test.getLevel().getEntitiesOfClass(ItemEntity.class, around).stream().map(ItemEntity::getItem);
    }

    private static Item coin() {
        return item("meridian_currency:copper_cash");
    }

    private static Item item(String id) {
        return BuiltInRegistries.ITEM.getValue(Identifier.parse(id));
    }
}
