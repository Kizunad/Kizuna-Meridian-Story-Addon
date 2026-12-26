package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.core.Qi;
import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.story.fabric.YunxiGameTest.ObservedCow;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import dev.kizuna.meridian.technique.fabric.world.TechniqueExploitScope;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastPhase;
import dev.kizuna.meridian.technique.server.TechniqueService.Stagger;
import dev.kizuna.meridian.technique.server.TechniqueService.StaggerKind;
import dev.kizuna.meridian.vanilla.fabric.VanillaAfflictions;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import static dev.kizuna.meridian.story.fabric.YunxiForms.*;

/**
 * 真炁功法·拳掌类第一套「透腑四掌」：读卷前置；前几手不把人推开，六下都落在同一人身上，横抡带火行附伤和灼伤，
 * 没有火行真元就照常；横抡扫到单掌够不着的旁边一人；横抡接上前面留的内伤；沉膝起势里挨打整套断，拍肋那段挨打不断；
 * 真元接不上断在双按那一段。
 */
public final class ThroughZhenqiGameTest {
    private static final String PREFIX = "meridian_story:";
    private static final String CHAIN = PREFIX + "through_zhenqi_chain";
    private static final String FIRE = PREFIX + "zhenqi_fire";
    private static final String PLAIN_FINALE = PREFIX + "through_stake_finale";
    private static final List<String> VOLUMES = List.of("through_upper", "through_lower", "through_zhenqi");
    private static final int TIMEOUT = 160;
    /** 整套 3.85 秒，多给几刻收势。 */
    private static final int RUN_TICKS = 83;
    /** 起手站位：贴身，1.2 米。 */
    private static final double FRONT = 1.2;
    /** 旁边那人偏开身前 34 度：在横抡 90 度扇面里，在单掌 60 度后备锥外。 */
    private static final double ASIDE = 0.8;
    /** 双按第 39 刻到位后几刻，连拍（第 52 刻）还没出。 */
    private static final int AFTER_PRESS = 45;
    /** 横抡第 65 刻到位后两刻，灼伤还在身上。 */
    private static final int AFTER_SWEEP = 67;
    /** 暗吐、拍肋、双按、连拍两掌、横抡。 */
    private static final int FRONT_HITS = 6;
    /** 没推开：双按之后和起手时的距离相差不到这么多。 */
    private static final double HELD = 0.1;
    /** 第三段沉膝的起势 [1450, 1950) 毫秒里。 */
    private static final int IN_PRESS_WINDUP = 33;
    /** 第二段拍肋的起势 [850, 1150) 毫秒里；这段不可断。 */
    private static final int IN_SLAP_WINDUP = 20;
    /** 第二段 850 毫秒已付、第三段 1450 毫秒还没到。 */
    private static final int AFTER_SECOND_PAID = 20;
    private static final long STAGGER_MILLIS = 300;
    private static final float TOUGH_HEALTH = 1000;
    private static final int FLOOR_RADIUS = 5;

    @GameTest(maxTicks = TIMEOUT)
    public void throughChapterNeedsBothVolumes(GameTestHelper test) {
        // 只读过试桩时真炁篇读不成，卷不消耗；读完入腑再读就学会整套。
        try (var actor = StoryPlayer.join(test, UUID.randomUUID())) {
            var player = actor.player();
            YunxiGameTest.prepare(test, player);
            YunxiPracticeBody.practitioner(player);
            test.assertTrue(read(player, "through_upper"), "读不了试桩");
            test.assertFalse(read(player, "through_zhenqi"), "没读入腑就学成了掌的真炁篇");
            test.assertTrue(read(player, "through_lower"), "读不了入腑");
            test.assertTrue(read(player, "through_zhenqi"), "前置齐了仍读不成掌的真炁篇");
            test.assertTrue(known(player).contains(CHAIN), "读卷后没学会透腑四掌");
            test.succeed();
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void throughRunKeepsTheTargetCloseAndEndsWithFire(GameTestHelper test) {
        // 两手经脉的真元都是火行：前三手之后人还在原处，六下全中，横抡带火行附伤并挂上灼伤；整套正常收势。
        var actor = adept(test);
        var player = actor.player();
        YunxiPracticeBody.attune(player, YunxiPracticeBody.HANDS, Qi.QiAttribute.FIRE);
        var front = enemy(test, player, 0, FRONT);
        double start = flat(front.position(), player.position());
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(AFTER_PRESS, () -> {
                    TechniqueFabric.service().tick();
                    double now = flat(front.position(), player.position());
                    test.assertTrue(front.hits == 3, "暗吐、拍肋、双按应中三下，实际 " + front.hits);
                    test.assertTrue(Math.abs(now - start) < HELD, "前三手把人推开了 " + start + " → " + now);
                })
                .thenExecuteAfter(AFTER_SWEEP - AFTER_PRESS, () -> {
                    TechniqueFabric.service().tick();
                    // 灼伤每 10 刻掉一次血、用同一个伤害类型，可能已经掉过一次，所以只核下限。
                    test.assertTrue(front.hits > FRONT_HITS, "身前应中六下加火行，实际 " + front.hits);
                    test.assertTrue(FIRE.equals(front.damageType), "横抡没带火行 " + front.damageType);
                    test.assertTrue(front.hasEffect(VanillaAfflictions.burnEffect()), "横抡没给人挂上灼伤");
                })
                .thenExecuteAfter(RUN_TICKS - AFTER_SWEEP, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(ending(player) == CastPhase.FINISHED, "整套没有正常收势 " + ending(player));
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void throughSweepReachesTheOneBeside(GameTestHelper test) {
        // 身上只有无属性真元：身前那人中六下、不带火行；旁边那人只被横抡扫到一下。
        var actor = adept(test);
        var player = actor.player();
        var front = enemy(test, player, 0, FRONT);
        var beside = enemy(test, player, ASIDE, FRONT);
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(RUN_TICKS, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(front.hits == FRONT_HITS, "身前应中六下，实际 " + front.hits);
                        test.assertTrue(PLAIN_FINALE.equals(front.damageType), "横抡伤害类型不对 " + front.damageType);
                        test.assertFalse(front.hasEffect(VanillaAfflictions.burnEffect()), "没有火行却挂了灼伤");
                        test.assertTrue(beside.hits == 1, "旁边那人应只被横抡扫到，实际 " + beside.hits);
                        test.assertTrue(ending(player) == CastPhase.FINISHED, "整套没有正常收势 " + ending(player));
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void throughSweepBuildsOnTheInnerInjury(GameTestHelper test) {
        // 前几手留了内伤，横抡的接续就成立（岔气）；旁边那人没有内伤，只挨横抡，不成立。
        var actor = adept(test);
        var player = actor.player();
        var front = enemy(test, player, 0, FRONT);
        var beside = enemy(test, player, ASIDE, FRONT);
        var held = ConcurrentHashMap.<UUID>newKeySet();
        var listening = TechniqueExploitScope.listen((entity, written) -> held.add(entity.getUUID()));
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(RUN_TICKS, () -> {
                    try (actor; listening) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(held.contains(front.getUUID()), "带着内伤的人挨横抡，接续没成立");
                        test.assertFalse(held.contains(beside.getUUID()), "没有内伤的人接续也成立了");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void throughHitWhileSinkingBreaksTheRun(GameTestHelper test) {
        // 双按前沉膝那一下挨打：双按和连拍都不出，只落了暗吐和拍肋。
        staggered(test, IN_PRESS_WINDUP, 2, CastPhase.INTERRUPTED);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void throughHitDuringTheSlapDoesNotBreak(GameTestHelper test) {
        // 拍肋那段左掌已经提起，挨打不断：六下照常落下。
        staggered(test, IN_SLAP_WINDUP, FRONT_HITS, CastPhase.FINISHED);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void throughRunningOutOfQiStopsBeforeThePress(GameTestHelper test) {
        // 第二段付过之后把真元抽空：双按那一段付不起，整套断在那里，只落了前两下。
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
                        test.assertTrue(front.hits == 2, "真元断后仍在出掌，身前中了 " + front.hits);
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
        // 真炁境、开好两手一足，读齐试桩、入腑和真炁篇，两手空着，脚下铺石地。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        YunxiPracticeBody.practitioner(player);
        for (String volume : VOLUMES) {
            test.assertTrue(read(player, volume), "真炁境读不了 " + volume);
        }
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

    /** 试掌目标：side 是玩家右侧多远（负为左侧），forward 是身前多远；玩家朝向 0，面向 +Z，右侧是 -X。 */
    private static ObservedCow enemy(GameTestHelper test, ServerPlayer player, double side, double forward) {
        // 有物理、没有自主行动的牛站在石地上：推得动，自己不走。
        var cow = new ObservedCow(test.getLevel());
        var position = player.position().add(-side, 0, forward);
        cow.setPos(position.x, position.y, position.z);
        test.assertTrue(test.getLevel().addFreshEntity(cow), "试掌目标未生成");
        cow.removeFreeWill();
        // 血量放大到打不死，才数得清每一掌。
        cow.getAttribute(Attributes.MAX_HEALTH).setBaseValue(TOUGH_HEALTH);
        cow.setHealth(TOUGH_HEALTH);
        return cow;
    }
}
