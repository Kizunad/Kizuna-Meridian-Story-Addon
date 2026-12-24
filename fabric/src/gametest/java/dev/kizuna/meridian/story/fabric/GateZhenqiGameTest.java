package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.core.Qi;
import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.story.fabric.YunxiGameTest.ObservedCow;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastPhase;
import dev.kizuna.meridian.technique.server.TechniqueService.Stagger;
import dev.kizuna.meridian.technique.server.TechniqueService.StaggerKind;
import dev.kizuna.meridian.vanilla.fabric.VanillaAfflictions;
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
 * 真炁功法·棍类第一套「守院四棍」：读卷前置；横推把身前的人推开、人仍在重杵和封拍的圈里，末段带火行附伤和灼伤，
 * 没有火行真元就照常拍下；旁拨只打右侧、左侧只挨重杵，左手持棍也一样；封拍砸开举着的盾并照样拍到人；
 * 提棍起势里挨打整套断，旁拨那段挨打不断；真元接不上断在重杵那一段。
 */
public final class GateZhenqiGameTest {
    private static final String PREFIX = "meridian_story:";
    private static final String CHAIN = PREFIX + "gate_zhenqi_chain";
    private static final String FIRE = PREFIX + "zhenqi_fire";
    private static final String PLAIN_FINALE = PREFIX + "gate_door_slam_main_hand";
    private static final List<String> VOLUMES = List.of("gate_upper", "gate_lower", "gate_zhenqi");
    private static final int TIMEOUT = 160;
    /** 整套 3.95 秒，多给几刻收势。 */
    private static final int RUN_TICKS = 85;
    /** 起手站位：身前那人在 1.6 米，横推 2.5 米够得着。 */
    private static final double FRONT = 1.6;
    private static final double SIDE = 1.5;
    /** 横推第 11 刻到位，推开的那一滑几刻内走完，旁拨（第 25 刻）还没出。 */
    private static final int AFTER_PUSH = 18;
    /** 旁拨第 25 刻到位、重杵第 42 刻到位，中间这一刻只有右侧的人挨过旁拨。 */
    private static final int AFTER_PARRY = 28;
    /** 封拍第 65 刻到位后两刻，灼伤还在身上。 */
    private static final int AFTER_SLAM = 67;
    /** 横推、重杵、封拍三棍打在身前。 */
    private static final int FRONT_HITS = 3;
    /** 推开至少要比原地多出这么些，才算站位真结算了。 */
    private static final double PUSHED = 0.1;
    /** 第三段提棍的起势 [1600, 2100) 毫秒里。 */
    private static final int IN_STAMP_WINDUP = 36;
    /** 第二段转竖棍的起势 [900, 1250) 毫秒里；这段不可断。 */
    private static final int IN_PARRY_WINDUP = 21;
    /** 第二段 900 毫秒已付、第三段 1600 毫秒还没到。 */
    private static final int AFTER_SECOND_PAID = 21;
    private static final long STAGGER_MILLIS = 300;
    /** 重杵第 42 刻落下，过几刻对手才举盾：盾只拦封拍。 */
    private static final int SHIELD_UP_TICK = 46;
    /** 原版举盾过 5 刻才算格挡；封拍第 65 刻到位，前两刻盾早已举稳。 */
    private static final int BEFORE_SLAM = 63;
    private static final int FACE_ATTACKER = 180;
    private static final float TOUGH_HEALTH = 1000;
    private static final int FLOOR_RADIUS = 5;

    @GameTest(maxTicks = TIMEOUT)
    public void gateChapterNeedsBothVolumes(GameTestHelper test) {
        // 只读过守院时真炁篇读不成，卷不消耗；读完落栓再读就学会整套。
        try (var actor = StoryPlayer.join(test, UUID.randomUUID())) {
            var player = actor.player();
            YunxiGameTest.prepare(test, player);
            YunxiPracticeBody.practitioner(player);
            test.assertTrue(read(player, "gate_upper"), "读不了守院");
            test.assertFalse(read(player, "gate_zhenqi"), "没读落栓就学成了棍的真炁篇");
            test.assertTrue(read(player, "gate_lower"), "读不了落栓");
            test.assertTrue(read(player, "gate_zhenqi"), "前置齐了仍读不成棍的真炁篇");
            test.assertTrue(known(player).contains(CHAIN), "读卷后没学会守院四棍");
            test.succeed();
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void gateRunPushesTheTargetAndEndsWithFire(GameTestHelper test) {
        // 两手经脉的真元都是火行：横推把身前那人推开，他仍吃满重杵和封拍，封拍带火行附伤并挂上灼伤；整套正常收势。
        var actor = adept(test);
        var player = actor.player();
        YunxiPracticeBody.attune(player, YunxiPracticeBody.HANDS, Qi.QiAttribute.FIRE);
        var front = enemy(test, player, 0, FRONT);
        double start = flat(front.position(), player.position());
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(AFTER_PUSH, () -> {
                    TechniqueFabric.service().tick();
                    double now = flat(front.position(), player.position());
                    test.assertTrue(front.hits == 1, "横推没中，身前中了 " + front.hits);
                    test.assertTrue(now > start + PUSHED, "横推没把人推开 " + start + " → " + now);
                })
                .thenExecuteAfter(AFTER_SLAM - AFTER_PUSH, () -> {
                    TechniqueFabric.service().tick();
                    // 灼伤每 10 刻掉一次血、用同一个伤害类型，可能已经掉过一次，所以只核下限。
                    test.assertTrue(front.hits > FRONT_HITS, "身前应中三棍加火行，实际 " + front.hits);
                    test.assertTrue(FIRE.equals(front.damageType), "封拍没带火行 " + front.damageType);
                    test.assertTrue(front.hasEffect(VanillaAfflictions.burnEffect()), "封拍没给人挂上灼伤");
                })
                .thenExecuteAfter(RUN_TICKS - AFTER_SLAM, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(ending(player) == CastPhase.FINISHED, "整套没有正常收势 " + ending(player));
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void gateSlamLandsPlainWithoutFire(GameTestHelper test) {
        // 身上只有无属性真元：封拍照常落下，不带火行，也不挂灼伤。
        var actor = adept(test);
        var player = actor.player();
        var front = enemy(test, player, 0, FRONT);
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(RUN_TICKS, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(front.hits == FRONT_HITS, "身前应中三棍，实际 " + front.hits);
                        test.assertTrue(PLAIN_FINALE.equals(front.damageType), "封拍伤害类型不对 " + front.damageType);
                        test.assertFalse(front.hasEffect(VanillaAfflictions.burnEffect()), "没有火行却挂了灼伤");
                        test.assertTrue(ending(player) == CastPhase.FINISHED, "整套没有正常收势 " + ending(player));
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void gateParryOnlyReachesTheRight(GameTestHelper test) {
        // 右手持棍：旁拨打右侧，左侧那人只挨到重杵。
        flanks(test, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void gateParryStaysOnTheRightInTheOffHand(GameTestHelper test) {
        // 左手持棍：旁拨仍打右侧，和 _off 版剪辑往右拨对得上。
        flanks(test, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void gateSlamBreaksARaisedShield(GameTestHelper test) {
        // 重杵落下后对手才正面举盾：封拍先把盾打下来，这一棍照样拍到人。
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
                .thenExecuteAfter(BEFORE_SLAM - SHIELD_UP_TICK, () -> {
                    test.assertTrue(front.isBlocking(), "封拍到位前盾还没举稳");
                    before[0] = front.getHealth();
                })
                .thenExecuteAfter(AFTER_SLAM - BEFORE_SLAM, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertFalse(front.isBlocking(), "封拍之后盾还举着，没破盾");
                        test.assertTrue(front.getHealth() < before[0], "破盾以后这一棍应拍到人");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void gateHitWhileRaisingTheStaffBreaksTheRun(GameTestHelper test) {
        // 重杵前提棍那一下挨打：重杵和封拍都不出，身前只挨过横推。
        staggered(test, IN_STAMP_WINDUP, 1, CastPhase.INTERRUPTED);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void gateHitDuringTheParryDoesNotBreak(GameTestHelper test) {
        // 横棍转竖那段手上没停，挨打不断：身前三棍照常落下。
        staggered(test, IN_PARRY_WINDUP, FRONT_HITS, CastPhase.FINISHED);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void gateRunningOutOfQiStopsBeforeTheStamp(GameTestHelper test) {
        // 第二段付过之后把真元抽空：重杵那一段付不起，整套断在那里，身前只挨过横推。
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
                        test.assertTrue(front.hits == 1, "真元断后仍在出棍，身前中了 " + front.hits);
                        test.assertTrue(ending(player) == CastPhase.INTERRUPTED, "没按断开收场 " + ending(player));
                    }
                }).thenSucceed();
    }

    private static void flanks(GameTestHelper test, InteractionHand hand) {
        // 左右各站一人：旁拨落下后只有右侧挨过一下，重杵之后左右各多一下，封拍的扇面扫不到两侧。
        var actor = adept(test);
        var player = actor.player();
        var staff = player.getMainHandItem();
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.setItemInHand(hand, staff);
        var right = enemy(test, player, SIDE, 0);
        var left = enemy(test, player, -SIDE, 0);
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(AFTER_PARRY, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(right.hits == 1, "旁拨应打中右侧一下，实际 " + right.hits);
                    test.assertTrue(left.hits == 0, "旁拨不该打到左侧，实际 " + left.hits);
                })
                .thenExecuteAfter(RUN_TICKS - AFTER_PARRY, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(right.hits == 2 && left.hits == 1,
                                "重杵应两侧各中一下，实际右 " + right.hits + " 左 " + left.hits);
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
        // 真炁境、开好两手一足，读齐守院、落栓和真炁篇，主手持白蜡棍，脚下铺石地。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        YunxiPracticeBody.practitioner(player);
        for (String volume : VOLUMES) {
            test.assertTrue(read(player, volume), "真炁境读不了 " + volume);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(TownStaves.WHITE_WAX_STAFF));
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

    /** 试棍目标：side 是玩家右侧多远（负为左侧），forward 是身前多远；玩家朝向 0，面向 +Z，右侧是 -X。 */
    private static ObservedCow enemy(GameTestHelper test, ServerPlayer player, double side, double forward) {
        // 有物理、没有自主行动的牛站在石地上：推得动，自己不走。
        var cow = new ObservedCow(test.getLevel());
        var position = player.position().add(-side, 0, forward);
        cow.setPos(position.x, position.y, position.z);
        test.assertTrue(test.getLevel().addFreshEntity(cow), "试棍目标未生成");
        cow.removeFreeWill();
        // 血量放大到打不死，才数得清每一棍。
        cow.getAttribute(Attributes.MAX_HEALTH).setBaseValue(TOUGH_HEALTH);
        cow.setHealth(TOUGH_HEALTH);
        return cow;
    }
}
