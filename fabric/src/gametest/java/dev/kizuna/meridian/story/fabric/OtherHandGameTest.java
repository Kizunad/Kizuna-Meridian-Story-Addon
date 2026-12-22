package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.healing.fabric.InjuryFabric;
import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.story.fabric.YunxiGameTest.ObservedCow;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import static dev.kizuna.meridian.story.fabric.YunxiForms.cast;

/** 右手打废了换左手接着打，从头到尾连着走一遍：兵器掉在脚下、捡起来、放进左手、出一式、打中左边的人。 */
public final class OtherHandGameTest {
    private static final int TIMEOUT = 400;
    private static final String FORM = "meridian_story:gate_vertical_block";
    private static final String VOLUME = "gate_upper";
    /** 每刻打一点，不一下打穿、不连带伤到别处。 */
    private static final double STEP_HP = 1;
    private static final double REACH = 1.6;
    private static final double AROUND = 4;
    /** 捡起来先进背包的这一格，不是手里选着的那一格。 */
    private static final int BAG_SLOT = 0;
    private static final int EMPTY_SLOT = 5;
    /** 打完等疼劲过去再出手。 */
    private static final int BREATHER = 60;

    @GameTest(maxTicks = TIMEOUT)
    public void crippledRightHandFightsOnWithTheLeft(GameTestHelper test) {
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        YunxiPracticeBody.practitioner(player);
        test.assertTrue(read(player), "读不了 " + VOLUME);
        player.getInventory().setSelectedSlot(EMPTY_SLOT);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        var cows = new ObservedCow[2];
        test.startSequence()
                .thenWaitUntil(() -> {
                    player.doTick();
                    test.assertTrue(cripple(test, player), "右手还没废");
                })
                .thenWaitUntil(() -> {
                    player.doTick();
                    test.assertTrue(player.getMainHandItem().isEmpty() && swords(player).size() == 1, "剑没掉在脚下");
                })
                .thenWaitUntil(() -> {
                    // 掉下来的头两秒捡不起来；到时候碰着就进背包。
                    player.doTick();
                    swords(player).forEach(sword -> {
                        sword.setPos(player.position());
                        sword.playerTouch(player);
                    });
                    test.assertTrue(player.getInventory().getItem(BAG_SLOT).is(Items.IRON_SWORD), "剑还没捡起来");
                })
                .thenExecute(() -> player.setItemInHand(InteractionHand.OFF_HAND,
                        player.getInventory().removeItemNoUpdate(BAG_SLOT)))
                .thenExecuteFor(BREATHER, player::doTick)
                .thenExecute(() -> {
                    test.assertTrue(InjuryFabric.cannotHold(player, EquipmentSlot.MAINHAND), "右手自己好了，测不到");
                    test.assertTrue(player.getOffhandItem().is(Items.IRON_SWORD), "左手也拿不住剑");
                    cows[0] = cow(test, player, REACH);
                    cows[1] = cow(test, player, -REACH);
                    var result = cast(player, FORM);
                    test.assertTrue(result.hasBinding(), "左手持剑出不了招 " + result);
                })
                .thenWaitUntil(() -> {
                    player.doTick();
                    TechniqueFabric.service().tick();
                    test.assertTrue(cows[0].hits + cows[1].hits > 0, "左手这一式谁也没打中");
                })
                .thenExecute(() -> {
                    try (actor) {
                        test.assertTrue(cows[0].hits == 1 && cows[1].hits == 0,
                                "左手这一拨往左，左边挨了 " + cows[0].hits + " 下，右边 " + cows[1].hits + " 下");
                        test.assertTrue((FORM + "_off_hand").equals(cows[0].damageType), "不是左手打的 " + cows[0].damageType);
                    }
                })
                .thenSucceed();
    }

    private static boolean cripple(GameTestHelper test, ServerPlayer player) {
        if (InjuryFabric.cannotHold(player, EquipmentSlot.MAINHAND)) {
            return true;
        }
        var hit = new VanillaDamageFabric.DirectDamage(player, player.damageSources().generic(), "right_hand", STEP_HP);
        test.assertTrue(VanillaDamageFabric.damageDirect(hit).isPresent(), "打不上右手");
        return InjuryFabric.cannotHold(player, EquipmentSlot.MAINHAND);
    }

    private static List<ItemEntity> swords(ServerPlayer player) {
        return player.level().getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(AROUND)).stream()
                .filter(item -> item.getItem().is(Items.IRON_SWORD)).toList();
    }

    private static ObservedCow cow(GameTestHelper test, ServerPlayer player, double left) {
        // 玩家朝南站着，左手边是 x 正向。
        var cow = new ObservedCow(test.getLevel());
        cow.setPos(player.position().add(left, 0, 0));
        test.assertTrue(test.getLevel().addFreshEntity(cow), "目标没生成");
        cow.setNoAi(true);
        cow.setNoGravity(true);
        return cow;
    }

    private static boolean read(ServerPlayer player) {
        var hand = InteractionHand.MAIN_HAND;
        var scroll = new ItemStack(TechniqueScrollItems.scrolls()
                .get(Identifier.parse("meridian_story:" + VOLUME + "_scroll")));
        player.setItemInHand(hand, scroll);
        player.gameMode.useItem(player, player.level(), scroll, hand);
        boolean consumed = scroll.isEmpty();
        player.setItemInHand(hand, ItemStack.EMPTY);
        return consumed;
    }
}
