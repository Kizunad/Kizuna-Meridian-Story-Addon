package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.core.Qi;
import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.story.fabric.YunxiGameTest.ObservedCow;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastPhase;
import dev.kizuna.meridian.technique.server.TechniqueService.Stagger;
import dev.kizuna.meridian.technique.server.TechniqueService.StaggerKind;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import static dev.kizuna.meridian.story.fabric.YunxiForms.*;

/**
 * 真炁功法·锤类第一套「崩岳四锤」：读卷前置；钩沿把人拽近，四锤都落在身前那人身上，旋锤带金行附伤；
 * 身后那人只挨旋锤，没有金行真元就照常砸下；钩沿把举着的盾磕开，下一锤照样砸到人；
 * 举锤起势里挨打整套断，钩沿那段挨打不断；真元接不上断在崩地那一段。
 */
public final class HammerZhenqiGameTest {
    private static final String PREFIX = "meridian_story:";
    private static final String CHAIN = PREFIX + "hammer_zhenqi_chain";
    private static final String METAL = PREFIX + "zhenqi_metal";
    private static final String PLAIN_FINALE = PREFIX + "hammer_finale_main_hand";
    private static final List<String> VOLUMES = List.of("hammer_upper", "hammer_lower", "hammer_zhenqi");
    private static final int TIMEOUT = 170;
    /** 整套 4.4 秒，多给几刻收势。 */
    private static final int RUN_TICKS = 94;
    /** 起手站位：身前那人在 2 米，点胸 2.5 米够得着，拽近 1 米也还隔着一步。 */
    private static final double FRONT = 2;
    private static final double REAR = 2;
    /** 钩沿第 29 刻到位，拽的那一滑几刻内走完，崩地（第 49 刻）还没出。 */
    private static final int AFTER_HOOK = 38;
    /** 点胸、钩沿、崩地、旋锤。 */
    private static final int FRONT_HITS = 4;
    /** 拽近至少要比原地少这么些，才算站位真结算了。 */
    private static final double PULLED = 0.2;
    /** 第三段举锤的起势 [1800, 2450) 毫秒里。 */
    private static final int IN_CLEAVE_WINDUP = 42;
    /** 第二段搭钩的起势 [950, 1450) 毫秒里；这段不可断。 */
    private static final int IN_HOOK_WINDUP = 23;
    /** 第二段 950 毫秒已付、第三段 1800 毫秒还没到。 */
    private static final int AFTER_SECOND_PAID = 23;
    private static final long STAGGER_MILLIS = 300;
    /** 点胸第 12 刻落下，过两刻对手才举盾：盾只拦后面的钩沿。 */
    private static final int SHIELD_UP_TICK = 14;
    /** 原版举盾过 5 刻才算格挡；钩沿第 29 刻到位，前两刻盾早已举稳。 */
    private static final int BEFORE_HOOK = 27;
    /** 钩沿到位后两刻，盾已经磕开。 */
    private static final int HOOKED = 31;
    /** 崩地第 49 刻到位后两刻，旋锤（第 74 刻）还没出。 */
    private static final int AFTER_CLEAVE = 51;
    private static final int FACE_ATTACKER = 180;
    private static final float TOUGH_HEALTH = 1000;
    private static final int FLOOR_RADIUS = 5;

    @GameTest(maxTicks = TIMEOUT)
    public void hammerChapterNeedsBothVolumes(GameTestHelper test) {
        // 只读过叩关时真炁篇读不成，卷不消耗；读完崩阵再读就学会整套。
        try (var actor = StoryPlayer.join(test, UUID.randomUUID())) {
            var player = actor.player();
            YunxiGameTest.prepare(test, player);
            YunxiPracticeBody.practitioner(player);
            test.assertTrue(read(player, "hammer_upper"), "读不了叩关");
            test.assertFalse(read(player, "hammer_zhenqi"), "没读崩阵就学成了锤的真炁篇");
            test.assertTrue(read(player, "hammer_lower"), "读不了崩阵");
            test.assertTrue(read(player, "hammer_zhenqi"), "前置齐了仍读不成锤的真炁篇");
            test.assertTrue(known(player).contains(CHAIN), "读卷后没学会崩岳四锤");
            test.succeed();
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void hammerRunHooksTheTargetInAndEndsWithMetal(GameTestHelper test) {
        // 两手经脉的真元都是金行：钩沿把身前那人拽近，他吃满四锤和旋锤的金行；整套正常收势。
        var actor = adept(test);
        var player = actor.player();
        YunxiPracticeBody.attune(player, YunxiPracticeBody.HANDS, Qi.QiAttribute.METAL);
        var front = enemy(test, player, 0, FRONT);
        double start = flat(front.position(), player.position());
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(AFTER_HOOK, () -> {
                    TechniqueFabric.service().tick();
                    double now = flat(front.position(), player.position());
                    test.assertTrue(front.hits == 2, "点胸、钩沿应中两下，实际 " + front.hits);
                    test.assertTrue(now < start - PULLED, "钩沿没把人拽近 " + start + " → " + now);
                })
                .thenExecuteAfter(RUN_TICKS - AFTER_HOOK, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(front.hits == FRONT_HITS + 1, "身前应中四锤加金行，实际 " + front.hits);
                        test.assertTrue(METAL.equals(front.damageType), "旋锤没带金行 " + front.damageType);
                        test.assertTrue(ending(player) == CastPhase.FINISHED, "整套没有正常收势 " + ending(player));
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void hammerSpinReachesBehindPlainWithoutMetal(GameTestHelper test) {
        // 身上只有无属性真元，身后站一人：只挨旋锤一下，不带金行。
        var actor = adept(test);
        var player = actor.player();
        var rear = enemy(test, player, 0, -REAR);
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(RUN_TICKS, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(rear.hits == 1, "身后应只中旋锤一下，实际 " + rear.hits);
                        test.assertTrue(PLAIN_FINALE.equals(rear.damageType), "旋锤伤害类型不对 " + rear.damageType);
                        test.assertTrue(ending(player) == CastPhase.FINISHED, "整套没有正常收势 " + ending(player));
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void hammerHookKnocksTheShieldAside(GameTestHelper test) {
        // 点胸落下后对手才正面举盾：钩沿被盾接住、不伤人，但盾被磕开；下一锤崩地照样砸到人。
        var actor = adept(test);
        var player = actor.player();
        var front = enemy(test, player, 0, FRONT);
        front.setYRot(FACE_ATTACKER);
        front.setYBodyRot(FACE_ATTACKER);
        front.setYHeadRot(FACE_ATTACKER);
        accepted(test, player);
        float[] before = new float[1];
        test.startSequence()
                .thenExecuteAfter(SHIELD_UP_TICK, () -> {
                    front.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
                    front.startUsingItem(InteractionHand.OFF_HAND);
                })
                .thenExecuteAfter(BEFORE_HOOK - SHIELD_UP_TICK, () -> {
                    test.assertTrue(front.isBlocking(), "钩沿到位前盾还没举稳");
                    before[0] = front.getHealth();
                })
                .thenExecuteAfter(HOOKED - BEFORE_HOOK, () -> {
                    TechniqueFabric.service().tick();
                    test.assertFalse(front.isBlocking(), "钩沿之后盾还举着，没磕开");
                    test.assertTrue(front.getHealth() == before[0], "钩沿被盾接住，不该伤到人");
                })
                .thenExecuteAfter(AFTER_CLEAVE - HOOKED, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(front.getHealth() < before[0], "盾磕开以后崩地应砸到人");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void hammerHitWhileRaisingTheHammerBreaksTheRun(GameTestHelper test) {
        // 崩地前举锤那一下挨打：崩地和旋锤都不出，只落了点胸和钩沿。
        staggered(test, IN_CLEAVE_WINDUP, 2, CastPhase.INTERRUPTED);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void hammerHitDuringTheHookDoesNotBreak(GameTestHelper test) {
        // 锤头没收回、翻腕就搭上去，这段挨打不断：四锤照常落下。
        staggered(test, IN_HOOK_WINDUP, FRONT_HITS, CastPhase.FINISHED);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void hammerRunningOutOfQiStopsBeforeTheSlam(GameTestHelper test) {
        // 第二段付过之后把真元抽空：崩地那一段付不起，整套断在那里，只落了前两下。
        var actor = adept(test);
        var player = actor.player();
        var front = enemy(test, player, 0, FRONT);
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(AFTER_SECOND_PAID, () -> {
                    TechniqueFabric.service().tick();
                    YunxiPracticeBody.empty(player);
                })
                .thenExecuteAfter(RUN_TICKS - AFTER_SECOND_PAID, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(front.hits == 2, "真元断后仍在出锤，身前中了 " + front.hits);
                        test.assertTrue(ending(player) == CastPhase.INTERRUPTED, "没按断开收场 " + ending(player));
                    }
                }).thenSucceed();
    }

    private static void staggered(GameTestHelper test, int atTick, int frontHits, CastPhase expected) {
        // 在给定刻数给施放者一次受击僵直，跑完整套时长后核身前命中数和收场方式。
        var actor = adept(test);
        var player = actor.player();
        var front = enemy(test, player, 0, FRONT);
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(atTick, () -> {
                    TechniqueFabric.service().tick();
                    var stagger = new Stagger(STAGGER_MILLIS, 1, StaggerKind.HIT);
                    TechniqueFabric.service().stagger(player.getUUID(), stagger);
                })
                .thenExecuteAfter(RUN_TICKS - atTick, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(front.hits == frontHits, "身前应中 " + frontHits + "，实际 " + front.hits);
                        test.assertTrue(ending(player) == expected, "收场应为 " + expected + "，实际 " + ending(player));
                    }
                }).thenSucceed();
    }

    private static StoryPlayer adept(GameTestHelper test) {
        // 真炁境、开好两手一足，读齐叩关、崩阵和真炁篇，主手持重锤，脚下铺石地。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        YunxiPracticeBody.practitioner(player);
        for (String volume : VOLUMES) {
            test.assertTrue(read(player, volume), "真炁境读不了 " + volume);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MACE));
        floor(test, player);
        return actor;
    }

    private static void floor(GameTestHelper test, ServerPlayer player) {
        // 脚下铺一片石地：被推的人要站在地上才滑得开（悬空的夹具推不动）。
        var below = player.blockPosition().below();
        for (int x = -FLOOR_RADIUS; x <= FLOOR_RADIUS; x++) {
            for (int z = -FLOOR_RADIUS; z <= FLOOR_RADIUS; z++) {
                test.getLevel().setBlockAndUpdate(below.offset(x, 0, z), Blocks.STONE.defaultBlockState());
            }
        }
        player.setOnGround(true);
    }

    private static void accepted(GameTestHelper test, ServerPlayer player) {
        // 起手被受理才有后面的段。
        var result = cast(player, CHAIN);
        test.assertTrue(result.hasBinding(), "整套没起手 " + result);
    }

    private static CastPhase ending(ServerPlayer player) {
        // 上一次施放是怎么收场的。
        return progress(player).getLastCast().getEnding();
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

    private static List<String> known(ServerPlayer player) {
        // 已学会的式 ID。
        return TechniqueFabric.service().known(player.getUUID()).stream()
                .map(entry -> entry.technique().getId()).toList();
    }

    private static double flat(Vec3 a, Vec3 b) {
        // 水平距离。
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    /** 试锤目标：side 是玩家右侧多远（负为左侧），forward 是身前多远；玩家朝向 0，面向 +Z，右侧是 -X。 */
    private static ObservedCow enemy(GameTestHelper test, ServerPlayer player, double side, double forward) {
        // 有物理、没有自主行动的牛站在石地上：推得动，自己不走。
        var cow = new ObservedCow(test.getLevel());
        var position = player.position().add(-side, 0, forward);
        cow.setPos(position.x, position.y, position.z);
        test.assertTrue(test.getLevel().addFreshEntity(cow), "试锤目标未生成");
        cow.removeFreeWill();
        // 血量放大到打不死，才数得清每一锤。
        cow.getAttribute(Attributes.MAX_HEALTH).setBaseValue(TOUGH_HEALTH);
        cow.setHealth(TOUGH_HEALTH);
        return cow;
    }
}
