package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.story.fabric.YunxiGameTest.ObservedCow;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import static dev.kizuna.meridian.story.fabric.YunxiForms.cast;

/**
 * 写了破盾的十一式，对着正面举盾的人各打一下：盾都要被打下来。
 * 说明里写「连盾带人」的重手（裂盾、冲撞、拍门）先破盾、这一下照样打到人；
 * 其余挑开、撩开、绞开、托开、磕开的，这一下被盾接住，盾随后放下进冷却。
 */
public final class ShieldBreakGameTest {
    private static final String PREFIX = "meridian_story:";
    private static final int TIMEOUT = 120;
    /** 原版举盾要过 5 刻才算格挡，多等一刻。 */
    private static final int SHIELD_READY_TICKS = 6;
    private static final int FACE_ATTACKER = 180;
    private static final double REACH = 1.4;
    private static final int MILLIS_PER_TICK = 50;
    /** 到位刻之后再等两刻，结算和放盾都落定。 */
    private static final int SETTLE_TICKS = 2;
    private static final float TOUGH_HEALTH = 200;

    private static final List<String> FERRY = List.of("ferry_upper", "ferry_lower");
    private static final List<String> FLOWER = List.of("flower_upper", "flower_lower");
    private static final List<String> GATE = List.of("gate_upper", "gate_lower");
    private static final List<String> HAMMER = List.of("hammer_upper", "hammer_lower");
    private static final List<String> SABER = List.of("saber_upper", "saber_lower");
    private static final List<String> TAIJI = List.of("taiji_qishi", "taiji_chaoshui", "taiji_zhanchi",
            "taiji_chuansuo", "taiji_guiyuan");

    /** 怎么破：先破盾再打到人，还是被盾接住后让盾进冷却。 */
    private enum Mode { THROUGH, AFTER_BLOCK }

    /** 一式：式名、要读的卷、手里的兵器、到位毫秒、破法。 */
    private record Form(String id, List<String> volumes, Item weapon, int strikeMillis, Mode mode) {
        int strikeTick() {
            // 到位毫秒折成刻。
            return strikeMillis / MILLIS_PER_TICK;
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void ferryShieldLiftBreaksShield(GameTestHelper test) {
        // 挑盾起锋：挑开举起的盾。
        run(test, new Form("ferry_shield_lift", FERRY, Items.IRON_SPEAR, 400, Mode.AFTER_BLOCK));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void flowerPolePushBreaksShield(GameTestHelper test) {
        // 撑篙顶胸：震退对手并破开盾牌。
        run(test, new Form("flower_pole_push", FLOWER, Items.IRON_SWORD, 700, Mode.AFTER_BLOCK));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void flowerWaterSplitBreaksShield(GameTestHelper test) {
        // 拨水上挑：挑打下颌同时破开盾牌。
        run(test, new Form("flower_water_split", FLOWER, Items.IRON_SWORD, 800, Mode.AFTER_BLOCK));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void gateDoorSlamBreaksThroughShield(GameTestHelper test) {
        // 抡棍拍门：重手，破盾的同时这一下照样拍到人。
        run(test, new Form("gate_door_slam", GATE, Items.IRON_SWORD, 750, Mode.THROUGH));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void hammerHookBreaksShield(GameTestHelper test) {
        // 钩沿磕盾：钩住盾沿把盾磕开。
        run(test, new Form("hammer_hook", HAMMER, Items.MACE, 600, Mode.AFTER_BLOCK));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void hammerRamBreaksThroughShield(GameTestHelper test) {
        // 横锤冲撞：连人带盾一齐撞开。
        run(test, new Form("hammer_ram", HAMMER, Items.MACE, 600, Mode.THROUGH));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void saberSplitBreaksThroughShield(GameTestHelper test) {
        // 悬刃裂盾：连盾带人劈开。
        run(test, new Form("saber_split", SABER, Items.IRON_SWORD, 550, Mode.THROUGH));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiSmallStarBreaksShield(GameTestHelper test) {
        // 小魁星：挑开所持的盾牌。
        run(test, new Form("taiji_small_star", TAIJI, Items.IRON_SWORD, 600, Mode.AFTER_BLOCK));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiLotusWindBreaksShield(GameTestHelper test) {
        // 探步上撩：撩开盾牌与架势。
        run(test, new Form("taiji_lotus_wind", TAIJI, Items.IRON_SWORD, 700, Mode.AFTER_BLOCK));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiTigerTailBreaksShield(GameTestHelper test) {
        // 搅剑带回：绞开所持盾牌。
        run(test, new Form("taiji_tiger_tail", TAIJI, Items.IRON_SWORD, 550, Mode.AFTER_BLOCK));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiLiftWayBreaksShield(GameTestHelper test) {
        // 横剑托顶：托开压来的兵器与盾牌。
        run(test, new Form("taiji_lift_way", TAIJI, Items.IRON_SWORD, 650, Mode.AFTER_BLOCK));
    }

    private static void run(GameTestHelper test, Form form) {
        // 练家子读齐这本书的卷、握好兵器；身前一人举盾正对着他，盾举稳后出这一式，到位后看盾和血。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        try {
            var player = actor.player();
            adept(test, player, form);
            var defender = shieldBearer(test, player);
            test.startSequence()
                    .thenExecuteAfter(SHIELD_READY_TICKS, () -> {
                        test.assertTrue(defender.isBlocking(), "盾还没举稳");
                        var result = cast(player, PREFIX + form.id());
                        test.assertTrue(result.hasBinding(), "施放未受理 " + form.id() + " " + result);
                    })
                    .thenExecuteAfter(form.strikeTick() + SETTLE_TICKS, () -> {
                        try (actor) {
                            TechniqueFabric.service().tick();
                            check(test, form, defender);
                        }
                    }).thenSucceed();
        } catch (Throwable failure) {
            actor.close();
            throw failure;
        }
    }

    private static void check(GameTestHelper test, Form form, ObservedCow defender) {
        // 打中过一次；盾不再举着；照破法看这一下有没有打到人。
        test.assertTrue(defender.hits >= 1, form.id() + " 没打到举盾的人");
        test.assertFalse(defender.isBlocking(), form.id() + " 打完盾还举着，没破盾");
        boolean hurt = defender.getHealth() < defender.getMaxHealth();
        if (form.mode() == Mode.THROUGH) {
            test.assertTrue(hurt, form.id() + " 是连盾带人的重手，这一下应打到人");
        } else {
            test.assertFalse(hurt, form.id() + " 这一下应被盾接住，盾随后放下");
        }
    }

    private static void adept(GameTestHelper test, ServerPlayer player, Form form) {
        // 真炁境、开好经脉，依次读完这本书的卷，主手握兵器、副手空着。
        YunxiGameTest.prepare(test, player);
        YunxiPracticeBody.practitioner(player);
        for (String volume : form.volumes()) {
            test.assertTrue(read(player, volume), "读不了 " + volume);
        }
        player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(form.weapon()));
    }

    private static ObservedCow shieldBearer(GameTestHelper test, ServerPlayer player) {
        // 玩家朝向 0、面向 +Z；举盾的人站在正前方，转身正对玩家，副手举盾。血量放大，打几下也不死。
        var level = test.getLevel();
        var cow = new ObservedCow(level);
        var position = player.position().add(0, 0, REACH);
        cow.setPos(position.x, position.y, position.z);
        cow.setNoAi(true /* noAi */);
        cow.setNoGravity(true /* noGravity */);
        cow.getAttribute(Attributes.MAX_HEALTH).setBaseValue(TOUGH_HEALTH);
        cow.setHealth(TOUGH_HEALTH);
        cow.setYRot(FACE_ATTACKER);
        cow.setYBodyRot(FACE_ATTACKER);
        cow.setYHeadRot(FACE_ATTACKER);
        test.assertTrue(level.addFreshEntity(cow), "举盾的人未生成");
        var off = InteractionHand.OFF_HAND;
        cow.setItemInHand(off, new ItemStack(Items.SHIELD));
        cow.startUsingItem(off);
        return cow;
    }

    /** 主手拿卷读一次；读成返回真（卷被消耗）。 */
    private static boolean read(ServerPlayer player, String volume) {
        var hand = InteractionHand.MAIN_HAND;
        var scroll = new ItemStack(TechniqueScrollItems.scrolls().get(Identifier.parse(PREFIX + volume + "_scroll")));
        player.setItemInHand(hand, scroll);
        player.gameMode.useItem(player, player.level(), scroll, hand);
        boolean consumed = scroll.isEmpty();
        player.setItemInHand(hand, ItemStack.EMPTY);
        return consumed;
    }
}
