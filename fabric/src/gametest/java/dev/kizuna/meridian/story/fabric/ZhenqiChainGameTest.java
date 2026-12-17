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

import static dev.kizuna.meridian.story.fabric.YunxiForms.*;

/**
 * 真炁功法·剑类第一套「苇间五剑」：读卷前置、五段依次落剑、身上有金行真元末剑才带金行、
 * 黏剑（钉住的人挪开，第二、三剑落空）、真元接不上断在下一段、段起势里挨打整套断、段与段之间挨打照常打完。
 * 刀类第一套「重脊四刀」：读卷前置、四刀依次落下且末段旋斩带金行、没有金行照常收势、举刀过顶那一停里挨打整套断。
 */
public final class ZhenqiChainGameTest {
    private static final String PREFIX = "meridian_story:";
    private static final String CHAIN = PREFIX + "weijian_zhenqi_chain";
    private static final String METAL = PREFIX + "zhenqi_metal";
    private static final String PLAIN_TAIL_CUT = PREFIX + "tail_cut_main_hand";
    private static final int TIMEOUT = 140;
    /** 整套 3.9 秒，多给几刻收势。 */
    private static final int RUN_TICKS = 82;
    /** 第二段已在 900 毫秒付过、第三段 1650 毫秒还没到。 */
    private static final int AFTER_SECOND_PAID = 22;
    /** 第二段起势 [900, 1350) 毫秒里。 */
    private static final int IN_SECOND_WINDUP = 20;
    /** 第二剑 1350 毫秒落下之后、第三段 1650 毫秒起点之前。 */
    private static final int BETWEEN_SEGMENTS = 30;
    private static final long STAGGER_MILLIS = 300;
    private static final double REACH = 1.6;
    /** 第一剑钉住之后、第二剑落下之前。 */
    private static final int AFTER_PIN = 18;
    /** 往前退到 2.3 米：挪开 0.7 米超过黏剑的 0.6 米，仍在分苇、卷叶和回风扫苇够得着的地方。 */
    private static final double STEPPED_BACK = 2.3;
    private static final int THRUST_AND_SWEEP = 2;
    private static final int FRONT_STRIKES = 4;
    private static final int REAR_HITS_WITH_METAL = 2;
    private static final float TOUGH_HEALTH = 1000;
    private static final List<String> WEIJIAN = List.of("weijian_upper", "weijian_middle", "weijian_zhenqi");
    private static final String SABER_CHAIN = PREFIX + "saber_zhenqi_chain";
    private static final List<String> SABER = List.of("saber_upper", "saber_lower", "saber_zhenqi");
    private static final String PLAIN_WHEEL = PREFIX + "saber_wheel_main_hand";
    /** 整套 3.45 秒，多给几刻收势。 */
    private static final int SABER_RUN_TICKS = 76;
    /** 第二段举刀过顶的起势 [800, 1350) 毫秒里。 */
    private static final int IN_OVERHEAD_PAUSE = 20;
    /** 身后一人离得近些：伏步那一步往前抢出去以后，旋斩仍够得着他。 */
    private static final double SABER_REAR = 1.0;
    /** 斜斩、裂盾、刈胫、旋斩四刀，加旋斩的金行附伤。 */
    private static final int SABER_FRONT_HITS_WITH_METAL = 5;
    /** 斜斩第 10 刻落下，过两刻对手才举盾：盾只拦后面的悬刃裂盾。 */
    private static final int SHIELD_UP_TICK = 12;
    /** 原版举盾过 5 刻才算格挡；裂盾第 27 刻到位，第 25 刻盾早已举稳。 */
    private static final int BEFORE_CLEAVE = 25;
    /** 裂盾到位后两刻，伏步刈胫（第 40 刻）还没出。 */
    private static final int AFTER_CLEAVE = 29;
    private static final int FACE_ATTACKER = 180;

    @GameTest(maxTicks = TIMEOUT)
    public void chapterNeedsUpperAndMiddleVolumes(GameTestHelper test) {
        // 只读过上卷时真炁篇读不成，卷不消耗；读完中卷再读就学会整套。
        try (var actor = StoryPlayer.join(test, UUID.randomUUID())) {
            var player = actor.player();
            YunxiGameTest.prepare(test, player);
            YunxiPracticeBody.practitioner(player);
            test.assertTrue(read(player, "weijian_upper"), "读不了上卷");
            test.assertFalse(read(player, "weijian_zhenqi"), "没读中卷就学成了真炁篇");
            test.assertTrue(read(player, "weijian_middle"), "读不了中卷");
            test.assertTrue(read(player, "weijian_zhenqi"), "前置齐了仍读不成真炁篇");
            test.assertTrue(known(player).contains(CHAIN), "读卷后没学会整套");
            test.succeed();
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void fullRunLandsFiveStrikesAndEndsWithMetal(GameTestHelper test) {
        // 两手经脉的真元都是金行：身前一人吃前四剑，身后一人吃转身截后一剑和金行附伤；整套正常收势。
        var actor = adept(test);
        var player = actor.player();
        YunxiPracticeBody.attune(player, YunxiPracticeBody.HANDS, Qi.QiAttribute.METAL);
        var front = enemy(test, player, REACH);
        var rear = enemy(test, player, -REACH);
        accepted(test, player);
        test.runAfterDelay(RUN_TICKS, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                test.assertTrue(front.hits == FRONT_STRIKES, "身前应中四剑，实际 " + front.hits);
                test.assertTrue(rear.hits == REAR_HITS_WITH_METAL, "身后应中一剑加金行，实际 " + rear.hits);
                test.assertTrue(METAL.equals(rear.damageType), "末剑没带金行 " + rear.damageType);
                test.assertTrue(ending(player) == CastPhase.FINISHED, "整套没有正常收势 " + ending(player));
                test.succeed();
            }
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void withoutMetalQiTheLastStrikeLandsPlain(GameTestHelper test) {
        // 身上只有无属性真元：末段照常出剑、整套照常收势，只是身后那一剑不带金行。
        var actor = adept(test);
        var player = actor.player();
        var rear = enemy(test, player, -REACH);
        accepted(test, player);
        test.runAfterDelay(RUN_TICKS, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                test.assertTrue(rear.hits == 1, "身后应只中一剑，实际 " + rear.hits);
                test.assertTrue(PLAIN_TAIL_CUT.equals(rear.damageType), "末剑伤害类型不对 " + rear.damageType);
                test.assertTrue(ending(player) == CastPhase.FINISHED, "整套没有正常收势 " + ending(player));
                test.succeed();
            }
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void pinnedTargetSteppingAwayMakesTheMiddleStrikesMiss(GameTestHelper test) {
        // 第一剑钉住身前那一人，他随后退开超过黏剑的距离：分苇、卷叶两剑落空，只中穿苇和回风扫苇。
        var actor = adept(test);
        var player = actor.player();
        var front = enemy(test, player, REACH);
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(AFTER_PIN, () -> {
                    var position = player.position().add(0, 0, STEPPED_BACK);
                    front.setPos(position.x, position.y, position.z);
                })
                .thenExecuteAfter(RUN_TICKS - AFTER_PIN, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(front.hits == THRUST_AND_SWEEP, "黏剑没落空，身前中了 " + front.hits);
                        test.assertTrue(ending(player) == CastPhase.FINISHED, "整套没有正常收势 " + ending(player));
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void runningOutOfQiBreaksAtTheNextSegment(GameTestHelper test) {
        // 第二段付过之后把真元抽空：第三段付不起，整套断在那里，只落了前两剑。
        var actor = adept(test);
        var player = actor.player();
        var front = enemy(test, player, REACH);
        accepted(test, player);
        test.startSequence()
                .thenExecuteAfter(AFTER_SECOND_PAID, () -> {
                    TechniqueFabric.service().tick();
                    YunxiPracticeBody.empty(player);
                })
                .thenExecuteAfter(RUN_TICKS - AFTER_SECOND_PAID, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(front.hits == 2, "真元断后仍在出剑，身前中了 " + front.hits);
                        test.assertTrue(ending(player) == CastPhase.INTERRUPTED, "没按断开收场 " + ending(player));
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void staggerInsideSegmentWindupBreaksTheRun(GameTestHelper test) {
        // 第二段起势里挨了一下：第二剑及其后都不出，只有第一剑落下。
        staggered(test, IN_SECOND_WINDUP, 1, CastPhase.INTERRUPTED);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void staggerBetweenSegmentsDoesNotBreak(GameTestHelper test) {
        // 第二剑落下之后、第三段起势之前挨打：整套照常打完，身前四剑都中。
        staggered(test, BETWEEN_SEGMENTS, FRONT_STRIKES, CastPhase.FINISHED);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void saberChapterNeedsBothVolumes(GameTestHelper test) {
        // 只读过试刃时刀的真炁篇读不成，卷不消耗；读完裂阵再读就学会整套。
        try (var actor = StoryPlayer.join(test, UUID.randomUUID())) {
            var player = actor.player();
            YunxiGameTest.prepare(test, player);
            YunxiPracticeBody.practitioner(player);
            test.assertTrue(read(player, "saber_upper"), "读不了试刃");
            test.assertFalse(read(player, "saber_zhenqi"), "没读裂阵就学成了刀的真炁篇");
            test.assertTrue(read(player, "saber_lower"), "读不了裂阵");
            test.assertTrue(read(player, "saber_zhenqi"), "前置齐了仍读不成刀的真炁篇");
            test.assertTrue(known(player).contains(SABER_CHAIN), "读卷后没学会重脊四刀");
            test.succeed();
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void saberRunLandsFourCutsAndSpinsWithMetal(GameTestHelper test) {
        // 两手经脉的真元都是金行：身前一人吃四刀和旋斩的金行，身后一人只吃旋斩和金行；整套正常收势。
        var actor = adept(test, SABER);
        var player = actor.player();
        YunxiPracticeBody.attune(player, YunxiPracticeBody.HANDS, Qi.QiAttribute.METAL);
        var front = enemy(test, player, REACH);
        var rear = enemy(test, player, -SABER_REAR);
        accepted(test, player, SABER_CHAIN);
        test.runAfterDelay(SABER_RUN_TICKS, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                test.assertTrue(front.hits == SABER_FRONT_HITS_WITH_METAL, "身前应中四刀加金行，实际 " + front.hits);
                test.assertTrue(rear.hits == REAR_HITS_WITH_METAL, "身后应中旋斩加金行，实际 " + rear.hits);
                test.assertTrue(METAL.equals(rear.damageType), "旋斩没带金行 " + rear.damageType);
                test.assertTrue(ending(player) == CastPhase.FINISHED, "整套没有正常收势 " + ending(player));
                test.succeed();
            }
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void saberSpinWithoutMetalQiLandsPlain(GameTestHelper test) {
        // 身上只有无属性真元：旋斩照常转完一圈，身后那一刀不带金行，整套照常收势。
        var actor = adept(test, SABER);
        var player = actor.player();
        var rear = enemy(test, player, -SABER_REAR);
        accepted(test, player, SABER_CHAIN);
        test.runAfterDelay(SABER_RUN_TICKS, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                test.assertTrue(rear.hits == 1, "身后应只中旋斩一刀，实际 " + rear.hits);
                test.assertTrue(PLAIN_WHEEL.equals(rear.damageType), "旋斩伤害类型不对 " + rear.damageType);
                test.assertTrue(ending(player) == CastPhase.FINISHED, "整套没有正常收势 " + ending(player));
                test.succeed();
            }
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void saberHitDuringOverheadPauseBreaksTheRun(GameTestHelper test) {
        // 举刀过顶那一停里挨了一下：裂盾及其后三刀都不出，只有起手斜斩落下。
        var actor = adept(test, SABER);
        var player = actor.player();
        var front = enemy(test, player, REACH);
        accepted(test, player, SABER_CHAIN);
        test.startSequence()
                .thenExecuteAfter(IN_OVERHEAD_PAUSE, () -> {
                    TechniqueFabric.service().tick();
                    var stagger = new Stagger(STAGGER_MILLIS, 1, StaggerKind.HIT);
                    TechniqueFabric.service().stagger(player.getUUID(), stagger);
                })
                .thenExecuteAfter(SABER_RUN_TICKS - IN_OVERHEAD_PAUSE, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(front.hits == 1, "过顶一停挨打后仍在出刀，身前中了 " + front.hits);
                        test.assertTrue(ending(player) == CastPhase.INTERRUPTED, "没按断开收场 " + ending(player));
                    }
                }).thenSucceed();
    }

    private static void staggered(GameTestHelper test, int atTick, int frontHits, CastPhase expected) {
        // 在给定刻数给施放者一次受击僵直，跑完整套时长后核身前命中数和收场方式。
        var actor = adept(test);
        var player = actor.player();
        var front = enemy(test, player, REACH);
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

    @GameTest(maxTicks = TIMEOUT)
    public void saberOverheadCleaveBreaksARaisedShield(GameTestHelper test) {
        // 斜斩落下后对手才正面举盾；悬刃裂盾是连盾带人的重手：盾被打下来，这一刀照样砍到人。
        var actor = adept(test, SABER);
        var player = actor.player();
        var front = enemy(test, player, REACH);
        front.setYRot(FACE_ATTACKER);
        front.setYBodyRot(FACE_ATTACKER);
        front.setYHeadRot(FACE_ATTACKER);
        accepted(test, player, SABER_CHAIN);
        float[] before = new float[1];
        int[] hitsBefore = new int[1];
        test.startSequence()
                .thenExecuteAfter(SHIELD_UP_TICK, () -> {
                    front.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
                    front.startUsingItem(InteractionHand.OFF_HAND);
                })
                .thenExecuteAfter(BEFORE_CLEAVE - SHIELD_UP_TICK, () -> {
                    test.assertTrue(front.isBlocking(), "裂盾到位前盾还没举稳");
                    before[0] = front.getHealth();
                    hitsBefore[0] = front.hits;
                })
                .thenExecuteAfter(AFTER_CLEAVE - BEFORE_CLEAVE, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(front.hits > hitsBefore[0], "悬刃裂盾没劈到举盾的人");
                        test.assertFalse(front.isBlocking(), "裂盾劈完盾还举着，没破盾");
                        test.assertTrue(front.getHealth() < before[0], "裂盾先破盾，这一刀应照样砍到人");
                    }
                }).thenSucceed();
    }

    private static StoryPlayer adept(GameTestHelper test) {
        // 苇间剑谱的练家子：读齐上卷、中卷和真炁篇。
        return adept(test, WEIJIAN);
    }

    private static StoryPlayer adept(GameTestHelper test, List<String> volumes) {
        // 真炁境、开好两手一足，依次读完给定的卷，主手持铁剑（铁剑也算刀）。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        YunxiPracticeBody.practitioner(player);
        for (String volume : volumes) {
            test.assertTrue(read(player, volume), "真炁境读不了 " + volume);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        return actor;
    }

    private static void accepted(GameTestHelper test, ServerPlayer player) {
        // 苇间五剑起手。
        accepted(test, player, CHAIN);
    }

    private static void accepted(GameTestHelper test, ServerPlayer player, String chain) {
        // 起手被受理才有后面的段。
        var result = cast(player, chain);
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

    /** 试剑目标站在玩家正前方（forward 为负则在身后）；玩家朝向 0，面向 +Z。 */
    private static ObservedCow enemy(GameTestHelper test, ServerPlayer player, double forward) {
        var cow = new ObservedCow(test.getLevel());
        var position = player.position().add(0, 0, forward);
        cow.setPos(position.x, position.y, position.z);
        test.assertTrue(test.getLevel().addFreshEntity(cow), "试剑目标未生成");
        cow.setNoAi(true /* noAi */);
        cow.setNoGravity(true /* noGravity */);
        // 一头牛挨不住五剑，血量放大到打不死，才数得清每一剑。
        cow.getAttribute(Attributes.MAX_HEALTH).setBaseValue(TOUGH_HEALTH);
        cow.setHealth(TOUGH_HEALTH);
        return cow;
    }
}
