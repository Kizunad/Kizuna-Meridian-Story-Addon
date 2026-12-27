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
 * 真炁功法·枪类第一套「渡舷五枪」：读卷前置；点膝、挑盾两枪把人推开，人仍在后面几枪够得着的地方，
 * 五枪都落下、末段带金行；回刺只戳身后，绕劈一整圈连身后也扫到；挑盾把举着的盾挑开，下一枪锁喉照样刺到人；
 * 锁喉前沉身蓄力里挨打整套断，挑盾那段起势里挨打不断；真元接不上断在锁喉那一段。
 */
public final class FerryZhenqiGameTest {
    private static final String PREFIX = "meridian_story:";
    private static final String CHAIN = PREFIX + "ferry_zhenqi_chain";
    private static final String METAL = PREFIX + "zhenqi_metal";
    private static final String CHAIN_FINALE = PREFIX + "ferry_zhenqi_sweep_main_hand";
    private static final List<String> VOLUMES = List.of("ferry_upper", "ferry_lower", "ferry_zhenqi");
    private static final int TIMEOUT = 160;
    /** 整套 4.3 秒，多给几刻收势。 */
    private static final int RUN_TICKS = 92;
    /** 起手站位：身前那人在 1.8 米，点膝 3.5 米、挑盾 3 米都够得着。 */
    private static final double FRONT = 1.8;
    private static final double REAR = 1.6;
    /** 点膝第 9 刻到位，推开的那一滑几刻内走完。 */
    private static final int AFTER_KNEE_PUSH = 16;
    /** 点膝、挑盾、锁喉、绕劈四枪打在身前，加绕劈的金行附伤。 */
    private static final int FRONT_HITS_WITH_METAL = 5;
    private static final int FRONT_HITS_PLAIN = 4;
    /** 拧胯回刺第 51 刻到位、绕劈第 70 刻到位，中间这一刻身后只挨过回刺。 */
    private static final int AFTER_RETURN = 55;
    /** 绕劈到位前一刻：回刺推开的那一滑早就停了。 */
    private static final int BEFORE_SWEEP = 69;
    /** 站着没被推动的余量。 */
    private static final double STILL = 0.02;
    /** 推开至少要比原地多出这么些，才算站位真结算了。 */
    private static final double PUSHED = 0.1;
    /** 第三段沉身蓄力的起势 [1500, 1850) 毫秒里。 */
    private static final int IN_THROAT_WINDUP = 32;
    /** 第二段挑盾的起势 [800, 1150) 毫秒里；这段不可断。 */
    private static final int IN_LIFT_WINDUP = 20;
    /** 第二段 800 毫秒已付、第三段 1500 毫秒还没到。 */
    private static final int AFTER_SECOND_PAID = 20;
    private static final long STAGGER_MILLIS = 300;
    /** 点膝第 9 刻落下，过两刻对手才举盾：盾只拦后面的挑盾。 */
    private static final int SHIELD_UP_TICK = 11;
    /** 原版举盾过 5 刻才算格挡；挑盾第 23 刻到位，第 21 刻盾早已举稳。 */
    private static final int BEFORE_LIFT = 21;
    /** 挑盾到位后两刻，锁喉（第 37 刻）还没出。 */
    private static final int AFTER_LIFT = 25;
    /** 锁喉到位后两刻，回刺（第 51 刻）还没出。 */
    private static final int AFTER_THROAT = 39;
    private static final int FACE_ATTACKER = 180;
    private static final float TOUGH_HEALTH = 1000;
    private static final int FLOOR_RADIUS = 5;

    @GameTest(maxTicks = TIMEOUT)
    public void ferryChapterNeedsBothVolumes(GameTestHelper test) {
        // 只读过舷前时真炁篇读不成，卷不消耗；读完回舵再读就学会整套。
        try (var actor = StoryPlayer.join(test, UUID.randomUUID())) {
            var player = actor.player();
            YunxiGameTest.prepare(test, player);
            YunxiPracticeBody.practitioner(player);
            test.assertTrue(read(player, "ferry_upper"), "读不了舷前");
            test.assertFalse(read(player, "ferry_zhenqi"), "没读回舵就学成了枪的真炁篇");
            test.assertTrue(read(player, "ferry_lower"), "读不了回舵");
            test.assertTrue(read(player, "ferry_zhenqi"), "前置齐了仍读不成枪的真炁篇");
            test.assertTrue(known(player).contains(CHAIN), "读卷后没学会渡舷五枪");
            test.succeed();
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void ferryRunPushesTheTargetAndEndsWithMetal(GameTestHelper test) {
        // 两手经脉的真元都是金行：点膝把身前那人推开，他仍吃满身前四枪和绕劈的金行；整套正常收势。
        var actor = adept(test);
        var player = actor.player();
        YunxiPracticeBody.attune(player, YunxiPracticeBody.HANDS, Qi.QiAttribute.METAL);
        var front = enemy(test, player, FRONT);
        double start = flat(front.position(), player.position());
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(AFTER_KNEE_PUSH, () -> {
                    TechniqueFabric.service().tick();
                    double now = flat(front.position(), player.position());
                    test.assertTrue(front.hits == 1, "点膝没中，身前中了 " + front.hits);
                    test.assertTrue(now > start + PUSHED, "点膝没把人推开 " + start + " → " + now);
                })
                .thenExecuteAfter(RUN_TICKS - AFTER_KNEE_PUSH, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        double end = flat(front.position(), player.position());
                        test.assertTrue(front.hits == FRONT_HITS_WITH_METAL,
                                "身前应中四枪加金行，实际 " + front.hits + "，收势时相距 " + end);
                        test.assertTrue(METAL.equals(front.damageType), "绕劈没带金行 " + front.damageType);
                        test.assertTrue(ending(player) == CastPhase.FINISHED, "整套没有正常收势 " + ending(player));
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void ferryReturnThrustAndSweepReachBehind(GameTestHelper test) {
        // 身上只有无属性真元，身后正中站一人：先挨拧胯回刺，再被绕劈扫到，不带金行；绕劈不推人。
        var actor = adept(test);
        var player = actor.player();
        var rear = enemy(test, player, -REAR);
        Vec3[] standing = new Vec3[1];
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(AFTER_RETURN, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(rear.hits == 1, "绕劈之前身后应只中回刺一枪，实际 " + rear.hits);
                })
                .thenExecuteAfter(BEFORE_SWEEP - AFTER_RETURN, () -> standing[0] = rear.position())
                .thenExecuteAfter(RUN_TICKS - BEFORE_SWEEP, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        double moved = flat(rear.position(), standing[0]);
                        test.assertTrue(moved < STILL, "绕劈把人推开了 " + moved);
                        test.assertTrue(rear.hits == 2, "身后应中回刺和绕劈两枪，实际 " + rear.hits);
                        test.assertTrue(CHAIN_FINALE.equals(rear.damageType), "绕劈伤害类型不对 " + rear.damageType);
                        test.assertTrue(ending(player) == CastPhase.FINISHED, "整套没有正常收势 " + ending(player));
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void ferryShieldLiftKnocksTheShieldAside(GameTestHelper test) {
        // 点膝落下后对手才正面举盾：挑盾被盾接住、不伤人，但盾被挑开；下一枪锁喉照样刺到人。
        var actor = adept(test);
        var player = actor.player();
        var front = enemy(test, player, FRONT);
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
                .thenExecuteAfter(BEFORE_LIFT - SHIELD_UP_TICK, () -> {
                    test.assertTrue(front.isBlocking(), "挑盾到位前盾还没举稳");
                    before[0] = front.getHealth();
                })
                .thenExecuteAfter(AFTER_LIFT - BEFORE_LIFT, () -> {
                    TechniqueFabric.service().tick();
                    test.assertFalse(front.isBlocking(), "挑盾之后盾还举着，没挑开");
                    test.assertTrue(front.getHealth() == before[0], "挑盾被盾接住，不该伤到人");
                })
                .thenExecuteAfter(AFTER_THROAT - AFTER_LIFT, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(front.getHealth() < before[0], "盾挑开以后锁喉应刺到人");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void ferryHitWhileGatheringForTheThroatBreaksTheRun(GameTestHelper test) {
        // 锁喉前沉身蓄力那一下挨打：锁喉及其后都不出，只落了点膝和挑盾两枪。
        staggered(test, IN_THROAT_WINDUP, 2, CastPhase.INTERRUPTED);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void ferryHitDuringTheLiftDoesNotBreak(GameTestHelper test) {
        // 挑盾那段枪尖贴着往上走，不收枪，这段起势挨打不断：身前四枪照常落下。
        staggered(test, IN_LIFT_WINDUP, FRONT_HITS_PLAIN, CastPhase.FINISHED);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void ferryRunningOutOfQiStopsBeforeTheThroat(GameTestHelper test) {
        // 第二段付过之后把真元抽空：锁喉那一段付不起，整套断在那里，只落了前两枪。
        var actor = adept(test);
        var player = actor.player();
        var front = enemy(test, player, FRONT);
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(AFTER_SECOND_PAID, () -> {
                    TechniqueFabric.service().tick();
                    YunxiPracticeBody.empty(player);
                })
                .thenExecuteAfter(RUN_TICKS - AFTER_SECOND_PAID, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(front.hits == 2, "真元断后仍在出枪，身前中了 " + front.hits);
                        test.assertTrue(ending(player) == CastPhase.INTERRUPTED, "没按断开收场 " + ending(player));
                    }
                }).thenSucceed();
    }

    private static void staggered(GameTestHelper test, int atTick, int frontHits, CastPhase expected) {
        // 在给定刻数给施放者一次受击僵直，跑完整套时长后核身前命中数和收场方式。
        var actor = adept(test);
        var player = actor.player();
        var front = enemy(test, player, FRONT);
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
        // 真炁境、开好两手一足，读齐舷前、回舵和真炁篇，主手持铁矛，脚下铺石地。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        YunxiPracticeBody.practitioner(player);
        for (String volume : VOLUMES) {
            test.assertTrue(read(player, volume), "真炁境读不了 " + volume);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SPEAR));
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

    /** 试枪目标站在玩家正前方（forward 为负则在身后）；玩家朝向 0，面向 +Z。 */
    private static ObservedCow enemy(GameTestHelper test, ServerPlayer player, double forward) {
        // 有物理、没有自主行动的牛站在石地上：推得动，自己不走。
        var cow = new ObservedCow(test.getLevel());
        var position = player.position().add(0, 0, forward);
        cow.setPos(position.x, position.y, position.z);
        test.assertTrue(test.getLevel().addFreshEntity(cow), "试枪目标未生成");
        cow.removeFreeWill();
        // 一头牛挨不住五枪，血量放大到打不死，才数得清每一枪。
        cow.getAttribute(Attributes.MAX_HEALTH).setBaseValue(TOUGH_HEALTH);
        cow.setHealth(TOUGH_HEALTH);
        return cow;
    }
}
