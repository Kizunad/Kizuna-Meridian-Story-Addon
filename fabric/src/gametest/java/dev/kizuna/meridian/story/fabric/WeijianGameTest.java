package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.core.Qi;
import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.human.fabric.YunxiWorkReceipts;
import dev.kizuna.meridian.human.server.HumanStamina;
import dev.kizuna.meridian.story.fabric.YunxiGameTest.ObservedCow;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import dev.kizuna.meridian.technique.server.TechniqueService.Stagger;
import dev.kizuna.meridian.technique.server.TechniqueService.StaggerKind;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import static dev.kizuna.meridian.story.fabric.YunxiForms.*;

/** 《苇间剑谱》三卷：读卷条件、各式到位时刻与剂量、扣费、群体上限、背向扇区、守式和承接窗口。 */
public final class WeijianGameTest {
    private static final String PREFIX = "meridian_story:";
    private static final int TIMEOUT = 90;
    private static final int FOLLOW_TIMEOUT = 140;
    private static final double DIAMOND = 7.0;
    private static final long STAGGER_MILLIS = 500;
    private static final int MID_WARMUP = 5;
    private static final int ARM_MUSCLES = 3;
    private static final double EPSILON = 0.0001;
    private static final double DOSE_EPSILON = 0.001;
    private static final double REACH = 1.6;
    private static final double IRON = 6.0;
    private static final double WORK_WATTS = 20;
    /** 跃波进刺起手蹬步：两腿六块肌肉各 60 瓦、0.25 秒。 */
    private static final int LUNGE_LEG_MUSCLES = 6;
    private static final double LUNGE_LEG_WATTS = 60;
    private static final double LUNGE_LEG_SECONDS = 0.25;
    /** 守式挡下正面一点剂量的三成，每点 3000 焦；同一刻里还夹着不到一刻的持守费，留 50 焦的余量。 */
    private static final double GUARD_CONTACT_JOULES = 900;
    private static final double GUARD_CONTACT_SLACK = 50;
    private static final int GUARD_WARMUP = 8;
    private static final int GUARD_HOLD = 6;
    private static final int GUARD_RECOVERY = 6;
    private static final int FOLLOW_SKIP_MILLIS = 250;
    private static final List<String> UPPER = ids("reed_thrust", "wave_lunge", "duckweed_point", "reed_probe", "root_stab",
            "level_offer");
    private static final List<String> MIDDLE = ids("reed_cleave", "leaf_lift", "water_skim", "wind_sweep", "tail_cut",
            "shuttle_wipe");
    private static final List<String> LOWER = ids("boat_guard", "wave_draw", "pole_point", "turn_point", "post_coil");

    private static final List<String> THROAT_FORMS = ids("reed_thrust", "ferry_throat_thrust", "ghost_neck_flick",
            "taiji_hornet", "flower_water_split");
    private static final TagKey<DamageType> AIM_HEAD_NECK = aim("head_neck");
    private static final TagKey<DamageType> AIM_TORSO = aim("torso");

    /** 式、到位刻、武器伤害倍率、真元费（上卷为 0）、起手与收势刻数之和。 */
    private record Form(String id, int hit, double multiplier, double price, int length) {
        float dose() {
            return (float) (IRON * multiplier);
        }
    }

    private static final Form REED_THRUST = new Form(PREFIX + "reed_thrust", 12, 0.95, 0, 18);
    private static final Form WAVE_LUNGE = new Form(PREFIX + "wave_lunge", 12, 0.80, 0, 18);
    private static final Form DUCKWEED_POINT = new Form(PREFIX + "duckweed_point", 17, 0.60, 0, 26);
    private static final Form ROOT_STAB = new Form(PREFIX + "root_stab", 17, 1.05, 0, 25);
    private static final Form SHUTTLE_WIPE = new Form(PREFIX + "shuttle_wipe", 14, 0.95, 0.8, 22);
    private static final Form POLE_POINT = new Form(PREFIX + "pole_point", 11, 0.75, 0.8, 17);
    private static final Form REED_PROBE = new Form(PREFIX + "reed_probe", 16, 0.85, 0, 25);
    private static final Form LEVEL_OFFER = new Form(PREFIX + "level_offer", 15, 1.30, 0, 23);
    private static final Form REED_CLEAVE = new Form(PREFIX + "reed_cleave", 15, 1.45, 1.3, 23);
    private static final Form LEAF_LIFT = new Form(PREFIX + "leaf_lift", 14, 1.00, 0.9, 22);
    private static final Form WATER_SKIM = new Form(PREFIX + "water_skim", 15, 0.80, 1.5, 23);
    private static final Form WIND_SWEEP = new Form(PREFIX + "wind_sweep", 15, 0.90, 1.6, 24);
    private static final Form TAIL_CUT = new Form(PREFIX + "tail_cut", 12, 0.90, 0.8, 20);
    private static final Form WAVE_DRAW = new Form(PREFIX + "wave_draw", 11, 0.70, 0.6, 17);
    private static final Form TURN_POINT = new Form(PREFIX + "turn_point", 13, 1.00, 0.8, 20);
    private static final Form POST_COIL = new Form(PREFIX + "post_coil", 16, 1.10, 1.6, 24);
    private static final String BOAT_GUARD = PREFIX + "boat_guard";

    @GameTest(maxTicks = TIMEOUT)
    public void mortalReadsAllThreeVolumes(GameTestHelper test) {
        // 三卷都是外功，学没有门槛：凡人三卷都读得成，境界只在起式时核。
        try (var actor = StoryPlayer.join(test, UUID.randomUUID())) {
            var player = actor.player();
            YunxiGameTest.prepare(test, player);
            test.assertTrue(read(player, "weijian_upper"), "凡人读不了上卷");
            test.assertTrue(read(player, "weijian_middle"), "凡人读不了中卷");
            test.assertTrue(read(player, "weijian_lower"), "凡人读不了下卷");
            var learned = known(player);
            test.assertTrue(learned.containsAll(UPPER) && learned.containsAll(MIDDLE) && learned.containsAll(LOWER),
                    "凡人没学齐十七式");
            YunxiMortal.requireMortal(player);
            test.succeed();
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void adeptReadsAllThreeVolumes(GameTestHelper test) {
        try (var actor = adept(test, InteractionHand.MAIN_HAND)) {
            var learned = known(actor.player());
            test.assertTrue(learned.containsAll(UPPER) && learned.containsAll(MIDDLE) && learned.containsAll(LOWER),
                    "真炁境没学齐十七式");
            test.succeed();
        }
    }

    /** 文字写着刺喉、刺头面的剑、矛、刀式，左右手的伤害类型都瞄头颈，不再瞄躯干（瞄躯干打不到脖子）。 */
    @GameTest(maxTicks = TIMEOUT)
    public void throatFormsAimAtHeadAndNeck(GameTestHelper test) {
        var types = test.getLevel().registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE);
        for (String form : THROAT_FORMS) {
            for (String suffix : List.of("_main_hand", "_off_hand")) {
                var type = types.getOrThrow(ResourceKey.create(Registries.DAMAGE_TYPE, Identifier.parse(form + suffix)));
                test.assertTrue(type.is(AIM_HEAD_NECK), form + suffix + " 没有瞄头颈");
                test.assertTrue(!type.is(AIM_TORSO), form + suffix + " 还挂在躯干组");
            }
        }
        test.succeed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void upperThrustLandsOnTickTwelveForArmWorkOnly(GameTestHelper test) {
        mortalStrike(test, REED_THRUST, 0.167);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void upperOfferLandsOnTickFifteenForArmWorkOnly(GameTestHelper test) {
        mortalStrike(test, LEVEL_OFFER, 0.233);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void upperLungeLandsOnTickTwelveForArmAndLegWork(GameTestHelper test) {
        // 跃波进刺起手先蹬一大步：持剑臂三块肌肉照旧，另记两腿六块肌肉蹬地的那一笔。
        mortalStrike(test, WAVE_LUNGE, 0.167, LUNGE_LEG_MUSCLES);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void upperPointLandsOnTickSeventeenForArmWorkOnly(GameTestHelper test) {
        mortalStrike(test, DUCKWEED_POINT, 0.200);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void upperRootStabLandsOnTickSeventeenForArmWorkOnly(GameTestHelper test) {
        mortalStrike(test, ROOT_STAB, 0.300);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void upperProbeLandsOnTickSixteenForArmWorkOnly(GameTestHelper test) {
        mortalStrike(test, REED_PROBE, 0.283);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void middleWipePaysQiAndLands(GameTestHelper test) {
        adeptStrike(test, SHUTTLE_WIPE, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void lowerPolePointPaysQiAndLandsOffHand(GameTestHelper test) {
        adeptStrike(test, POLE_POINT, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void staggerInWarmupCancelsCleave(GameTestHelper test) {
        // 起手段挨打会打断整式：到了第 15 刻也不出剑，剑不磨；真元起手时已经付了。
        var actor = adept(test, InteractionHand.MAIN_HAND);
        var player = actor.player();
        var target = enemy(test, player, 0, REACH);
        pay(test, player, REED_CLEAVE);
        test.startSequence()
                .thenExecuteAfter(MID_WARMUP, () -> {
                    TechniqueFabric.service().tick();
                    TechniqueFabric.service().stagger(player.getUUID(), new Stagger(STAGGER_MILLIS, 1, StaggerKind.HIT));
                })
                .thenExecuteAfter(REED_CLEAVE.hit - MID_WARMUP + 1, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(target.hits == 0, "起手被打断后仍出了剑 " + target.hits);
                        test.assertTrue(player.getMainHandItem().getDamageValue() == 0, "整式取消却磨了剑");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void cleaveUsesSwordHeldWhenItLands(GameTestHelper test) {
        // 起手后把铁剑换成钻石剑：到位那一刻按手里实际的剑算剂量。
        var actor = adept(test, InteractionHand.MAIN_HAND);
        var player = actor.player();
        var target = enemy(test, player, 0, REACH);
        pay(test, player, REED_CLEAVE);
        test.startSequence()
                .thenExecuteAfter(MID_WARMUP, () ->
                        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_SWORD)))
                .thenExecuteAfter(REED_CLEAVE.hit - MID_WARMUP, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(target.hits == 1, "换剑后未中 " + target.hits);
                        near(test, target.damage, DIAMOND * REED_CLEAVE.multiplier, DOSE_EPSILON, "换成钻石剑后的剂量");
                        test.assertTrue(player.getMainHandItem().is(Items.DIAMOND_SWORD)
                                && player.getMainHandItem().getDamageValue() == 1, "末击没有磨在手里这把剑上");
                    }
                }).thenSucceed();
    }

    // 承接表逐条：窗口内跳过起手，窗口关了以后从头起手。一条承接一个用例，红了从名字和报错都能看出是哪一条。
    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void probeLeadsIntoRootStab(GameTestHelper test) {
        follow(test, REED_PROBE, ROOT_STAB, 250);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void probeLeadsIntoCleave(GameTestHelper test) {
        follow(test, REED_PROBE, REED_CLEAVE, 250);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void liftLeadsIntoOffer(GameTestHelper test) {
        follow(test, LEAF_LIFT, LEVEL_OFFER, 250);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void liftLeadsIntoRootStab(GameTestHelper test) {
        follow(test, LEAF_LIFT, ROOT_STAB, 250);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void liftLeadsIntoCleave(GameTestHelper test) {
        follow(test, LEAF_LIFT, REED_CLEAVE, 250);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void wipeLeadsIntoOffer(GameTestHelper test) {
        follow(test, SHUTTLE_WIPE, LEVEL_OFFER, 250);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void wipeLeadsIntoRootStab(GameTestHelper test) {
        follow(test, SHUTTLE_WIPE, ROOT_STAB, 250);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void wipeLeadsIntoCleave(GameTestHelper test) {
        follow(test, SHUTTLE_WIPE, REED_CLEAVE, 250);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void drawLeadsIntoOffer(GameTestHelper test) {
        follow(test, WAVE_DRAW, LEVEL_OFFER, 250);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void drawLeadsIntoRootStab(GameTestHelper test) {
        follow(test, WAVE_DRAW, ROOT_STAB, 250);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void drawLeadsIntoCleave(GameTestHelper test) {
        follow(test, WAVE_DRAW, REED_CLEAVE, 250);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void pointLeadsIntoLift(GameTestHelper test) {
        follow(test, DUCKWEED_POINT, LEAF_LIFT, 200);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void sweepLeadsIntoCoil(GameTestHelper test) {
        follow(test, WIND_SWEEP, POST_COIL, 300);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void tailCutLeadsIntoCoil(GameTestHelper test) {
        follow(test, TAIL_CUT, POST_COIL, 300);
    }

    @GameTest(maxTicks = FOLLOW_TIMEOUT)
    public void skimLeadsIntoCoil(GameTestHelper test) {
        follow(test, WATER_SKIM, POST_COIL, 300);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void boatGuardContactOpensCleave(GameTestHelper test) {
        guardOpens(test, REED_CLEAVE);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void middleCleavePaysQiAndLandsMainHand(GameTestHelper test) {
        adeptStrike(test, REED_CLEAVE, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void middleLiftPaysQiAndLandsOffHand(GameTestHelper test) {
        adeptStrike(test, LEAF_LIFT, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void lowerDrawPaysQiAndLands(GameTestHelper test) {
        adeptStrike(test, WAVE_DRAW, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void windSweepHitsAtMostThreeInFrontHalf(GameTestHelper test) {
        // 身前半圈站四人、背后一人：上限三人，背后不中。
        var actor = adept(test, InteractionHand.MAIN_HAND);
        var player = actor.player();
        var front = List.of(enemy(test, player, 0, REACH), enemy(test, player, 1.1, 1.1), enemy(test, player, -1.1, 1.1),
                enemy(test, player, 0.5, 1.9));
        var rear = enemy(test, player, 0, -REACH);
        pay(test, player, WIND_SWEEP);
        group(test, actor, WIND_SWEEP, front, 3, List.of(rear));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void waterSkimMissesOutsideItsArc(GameTestHelper test) {
        // 120° 内两人都中；站在身侧偏后的一人在扇面外，不中。
        var actor = adept(test, InteractionHand.MAIN_HAND);
        var player = actor.player();
        var inside = List.of(enemy(test, player, 0, REACH), enemy(test, player, 0.9, 1.3));
        var outside = enemy(test, player, 1.7, -0.3);
        pay(test, player, WATER_SKIM);
        group(test, actor, WATER_SKIM, inside, 2, List.of(outside));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void postCoilHitsTwoOfThreeAround(GameTestHelper test) {
        // 环身一圈，前、后、侧各一人：整式上限两人。
        var actor = adept(test, InteractionHand.MAIN_HAND);
        var player = actor.player();
        var around = List.of(enemy(test, player, 0, REACH), enemy(test, player, 0, -REACH), enemy(test, player, REACH, 0));
        pay(test, player, POST_COIL);
        group(test, actor, POST_COIL, around, 2, List.of());
    }

    @GameTest(maxTicks = TIMEOUT)
    public void turnPointStrikesRearNotFront(GameTestHelper test) {
        rearStrike(test, TURN_POINT);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void tailCutStrikesRearNotFront(GameTestHelper test) {
        rearStrike(test, TAIL_CUT);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void boatGuardStandsOnTickEightAndContactOpensThrust(GameTestHelper test) {
        guardOpens(test, REED_THRUST);
    }

    private static void guardOpens(GameTestHelper test, Form next) {
        // 单发从剪辑 350 毫秒处起播：起手 8 刻成架。架住正面一击后，后一式在收势结束后的窗口里跳过 250 毫秒起手。
        var actor = adept(test, InteractionHand.MAIN_HAND);
        var player = actor.player();
        var enemy = enemy(test, player, 0, REACH);
        accepted(test, player, BOAT_GUARD);
        String name = "横舟架浪 → " + next.id;
        test.startSequence()
                .thenExecuteAfter(GUARD_WARMUP - 1, () -> test.assertTrue(!guarding(player), "第七刻提前成架"))
                .thenExecuteAfter(1, () -> {
                    test.assertTrue(guarding(player), "第八刻未成架");
                    double before = stamina(player).availableJoules();
                    incoming(player, enemy);
                    double spent = before - stamina(player).availableJoules();
                    test.assertTrue(spent >= GUARD_CONTACT_JOULES - EPSILON && spent < GUARD_CONTACT_JOULES + GUARD_CONTACT_SLACK,
                            "挡下三成的体力费 实际 " + spent + " 应为 " + GUARD_CONTACT_JOULES + " 起");
                    var state = progress(player);
                    test.assertTrue(state.getActiveCast().getSustained().getGuardContact()
                            || state.getLastCast().getGuardContact(), "正面来击没有记成架住");
                })
                .thenExecuteAfter(GUARD_HOLD + GUARD_RECOVERY + 1, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(!guarding(player), "持守到期仍守");
                    YunxiPracticeBody.fill(player);
                    accepted(test, player, next.id);
                    test.assertTrue(progress(player).getActiveCast().getClipStartMillis() == FOLLOW_SKIP_MILLIS,
                            name + "：架住后没有跳过起手");
                })
                .thenExecuteAfter(next.hit - FOLLOW_SKIP_MILLIS / TICK_MILLIS, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(enemy.hits == 1, name + "：没有按缩短后的起手落下 " + enemy.hits);
                    }
                }).thenSucceed();
    }

    /** 一条承接：第一个人在窗口里接，起播应为 skip；换一个人等窗口关了再接，起播应为 0。 */
    private static void follow(GameTestHelper test, Form previous, Form next, int skip) {
        String name = previous.id + " → " + next.id;
        var first = adept(test, InteractionHand.MAIN_HAND);
        accepted(test, first.player(), previous.id);
        int recovery = previous.length - previous.hit;
        int open = previous.hit + (recovery + 1) / 2 + 1;
        StoryPlayer[] second = new StoryPlayer[1];
        test.startSequence()
                .thenExecuteAfter(open, () -> {
                    try (first) {
                        var player = first.player();
                        TechniqueFabric.service().tick();
                        YunxiPracticeBody.fill(player);
                        accepted(test, player, next.id);
                        int start = (int) progress(player).getActiveCast().getClipStartMillis();
                        test.assertTrue(start == skip, name + "：窗口内起播 " + start + " 应为 " + skip);
                    }
                    second[0] = adept(test, InteractionHand.MAIN_HAND);
                    accepted(test, second[0].player(), previous.id);
                })
                .thenExecuteAfter(previous.length + 12, () -> {
                    try (var late = second[0]) {
                        var player = late.player();
                        TechniqueFabric.service().tick();
                        YunxiPracticeBody.fill(player);
                        accepted(test, player, next.id);
                        int start = (int) progress(player).getActiveCast().getClipStartMillis();
                        test.assertTrue(start == 0, name + "：窗口关了以后起播 " + start + " 应为 0");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void emptyBoatGuardOpensNothing(GameTestHelper test) {
        // 空守没有架住任何来击：之后的直刺从头起手。
        var actor = adept(test, InteractionHand.MAIN_HAND);
        var player = actor.player();
        accepted(test, player, BOAT_GUARD);
        test.runAfterDelay(GUARD_WARMUP + GUARD_HOLD + GUARD_RECOVERY + 1, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                accepted(test, player, REED_THRUST.id);
                test.assertTrue(progress(player).getActiveCast().getClipStartMillis() == 0, "空守也给了承接");
                test.succeed();
            }
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void probeOpensOfferInSecondHalfOfRecovery(GameTestHelper test) {
        // 探苇问路第 16 刻到位、收势 9 刻。收势后半段起能承接，后一式跳过 250 毫秒起手。
        var actor = mortal(test, InteractionHand.MAIN_HAND);
        var player = actor.player();
        var target = enemy(test, player, 0, REACH);
        accepted(test, player, REED_PROBE.id);
        test.startSequence()
                .thenExecuteAfter(REED_PROBE.hit + 5, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(target.hits == 1, "探苇问路没有按时命中");
                    accepted(test, player, LEVEL_OFFER.id);
                    test.assertTrue(progress(player).getActiveCast().getClipStartMillis() == FOLLOW_SKIP_MILLIS,
                            "窗口内承接没有跳过起手");
                })
                .thenExecuteAfter(LEVEL_OFFER.hit - FOLLOW_SKIP_MILLIS / TICK_MILLIS - 1, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(target.hits == 1, "承接的一剑提前落下");
                })
                .thenExecuteAfter(1, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(target.hits == 2, "承接的一剑没有按缩短后的起手落下 " + target.hits);
                        near(test, target.damage, LEVEL_OFFER.dose(), DOSE_EPSILON, "承接后的剂量");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void offerInFirstHalfOfRecoveryStartsFromZero(GameTestHelper test) {
        // 收势前半段窗口还没开：这时出平送照常受理，但从头起手，要走满 15 刻才落剑。
        var actor = mortal(test, InteractionHand.MAIN_HAND);
        var player = actor.player();
        var target = enemy(test, player, 0, REACH);
        accepted(test, player, REED_PROBE.id);
        test.startSequence()
                .thenExecuteAfter(REED_PROBE.hit + 2, () -> {
                    TechniqueFabric.service().tick();
                    accepted(test, player, LEVEL_OFFER.id);
                    test.assertTrue(progress(player).getActiveCast().getClipStartMillis() == 0, "窗口没开就跳过了起手");
                })
                .thenExecuteAfter(LEVEL_OFFER.hit - FOLLOW_SKIP_MILLIS / TICK_MILLIS, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(target.hits == 1, "没承接上的一剑按缩短后的起手落下了");
                })
                .thenExecuteAfter(FOLLOW_SKIP_MILLIS / TICK_MILLIS, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(target.hits == 2, "从头起手的一剑没有在第 15 刻落下 " + target.hits);
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void offerAfterWindowStartsFromZero(GameTestHelper test) {
        // 窗口到探苇问路收势结束后 10 刻为止；再晚就是普通起手。
        var actor = mortal(test, InteractionHand.MAIN_HAND);
        var player = actor.player();
        accepted(test, player, REED_PROBE.id);
        test.runAfterDelay(REED_PROBE.length + 12, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                accepted(test, player, LEVEL_OFFER.id);
                test.assertTrue(progress(player).getActiveCast().getClipStartMillis() == 0, "窗口关了以后仍然跳过起手");
                test.succeed();
            }
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void thrustIsNotALeadIntoOffer(GameTestHelper test) {
        // 穿苇直刺不在承接表里：在它收势后半段出平送，照常受理，但不跳过起手。
        var actor = mortal(test, InteractionHand.MAIN_HAND);
        var player = actor.player();
        accepted(test, player, REED_THRUST.id);
        test.runAfterDelay(REED_THRUST.hit + 4, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                accepted(test, player, LEVEL_OFFER.id);
                test.assertTrue(progress(player).getActiveCast().getClipStartMillis() == 0, "直刺之后的平送跳过了起手");
                test.succeed();
            }
        });
    }

    private static void mortalStrike(GameTestHelper test, Form form, double seconds) {
        // 凡人身体：只记一笔持剑臂三块肌肉的做功，不动真元。
        mortalStrike(test, form, seconds, 0);
    }

    private static void mortalStrike(GameTestHelper test, Form form, double seconds, int legMuscles) {
        // 凡人身体：一笔做功里持剑臂三块肌肉按式的时长出力；带蹬步的式另有 legMuscles 块腿肌肉按蹬步出力；不动真元。
        var actor = mortal(test, InteractionHand.MAIN_HAND);
        var player = actor.player();
        var target = enemy(test, player, 0, REACH);
        int previous = YunxiWorkReceipts.read(player).size();
        accepted(test, player, form.id);
        var receipts = YunxiWorkReceipts.read(player);
        test.assertTrue(receipts.size() - previous == 1, "一次施放应只有一笔做功 " + (receipts.size() - previous));
        var paid = receipts.getLast().getExecuteActivity();
        String arm = player.getMainArm().getSerializedName();
        var armWork = paid.getEffortsList().stream().filter(effort -> effort.getWatts() == WORK_WATTS).toList();
        var legWork = paid.getEffortsList().stream().filter(effort -> effort.getWatts() == LUNGE_LEG_WATTS).toList();
        test.assertTrue(paid.getEffortsCount() == ARM_MUSCLES + legMuscles && armWork.size() == ARM_MUSCLES
                && armWork.stream().allMatch(effort -> effort.getTissueId().startsWith(arm)),
                "扣费肌肉错误 " + paid.getEffortsList());
        test.assertTrue(armWork.stream().allMatch(effort -> Math.abs(effort.getSeconds() - seconds) < EPSILON)
                && legWork.size() == legMuscles
                && legWork.stream().allMatch(effort -> Math.abs(effort.getSeconds() - LUNGE_LEG_SECONDS) < EPSILON),
                "做功剂量错误 " + paid.getEffortsList());
        test.assertTrue(paid.getAccountsCount() == 0, "上卷动用了真元");
        YunxiMortal.requireMortal(player);
        land(test, actor, form, target, "_main_hand");
    }

    private static void adeptStrike(GameTestHelper test, Form form, InteractionHand hand) {
        var actor = adept(test, hand);
        var player = actor.player();
        var target = enemy(test, player, 0, REACH);
        pay(test, player, form);
        land(test, actor, form, target, hand == InteractionHand.MAIN_HAND ? "_main_hand" : "_off_hand");
    }

    private static void rearStrike(GameTestHelper test, Form form) {
        // 前后各站一人：只中背后那人，玩家朝向不变。
        var actor = adept(test, InteractionHand.MAIN_HAND);
        var player = actor.player();
        var front = enemy(test, player, 0, REACH);
        var rear = enemy(test, player, 0, -REACH);
        float yaw = player.getYRot();
        pay(test, player, form);
        test.runAfterDelay(form.hit, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                test.assertTrue(rear.hits == 1, "背后一人未中 " + rear.hits);
                near(test, rear.damage, form.dose(), DOSE_EPSILON, "背后一剑的剂量");
                test.assertTrue(front.hits == 0, "打到了身前");
                test.assertTrue(player.getYRot() == yaw, "改了玩家朝向");
                test.succeed();
            }
        });
    }

    /** 伤害仓的瞄准标签。 */
    private static TagKey<DamageType> aim(String group) {
        return TagKey.create(Registries.DAMAGE_TYPE, Identifier.fromNamespaceAndPath("meridian", "aim/" + group));
    }

    private static void pay(GameTestHelper test, ServerPlayer player, Form form) {
        double before = lumen(player);
        accepted(test, player, form.id);
        near(test, before - lumen(player), form.price, EPSILON, "起手真元");
    }

    private static void land(GameTestHelper test, StoryPlayer actor, Form form, ObservedCow target, String suffix) {
        test.startSequence()
                .thenExecuteAfter(form.hit - 1, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(target.hits == 0, "提前一刻落剑");
                })
                .thenExecuteAfter(1, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(target.hits == 1, "到位那一刻未中 " + target.hits);
                        near(test, target.damage, form.dose(), DOSE_EPSILON, "铁剑剂量");
                        test.assertTrue((form.id + suffix).equals(target.damageType), "伤害手别错误 " + target.damageType);
                        test.assertTrue(target.getHealth() < target.getMaxHealth(), "命中后未受伤");
                    }
                }).thenSucceed();
    }

    private static void group(GameTestHelper test, StoryPlayer actor, Form form, List<ObservedCow> inside, int expected,
                              List<ObservedCow> outside) {
        test.runAfterDelay(form.hit, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                int hits = inside.stream().mapToInt(cow -> cow.hits).sum();
                test.assertTrue(hits == expected, "命中人数应为 " + expected + " 实际 " + hits);
                test.assertTrue(inside.stream().allMatch(cow -> cow.hits <= 1), "同一人被打了两次");
                for (var cow : inside) {
                    if (cow.hits == 1) {
                        near(test, cow.damage, form.dose(), DOSE_EPSILON, "群体式每人的剂量");
                    }
                }
                test.assertTrue(outside.stream().allMatch(cow -> cow.hits == 0), "扇面外的人被打中");
                test.succeed();
            }
        });
    }

    private static StoryPlayer mortal(GameTestHelper test, InteractionHand hand) {
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        test.assertTrue(read(player, "weijian_upper"), "凡人读不了上卷");
        player.setItemInHand(hand, new ItemStack(Items.IRON_SWORD));
        return actor;
    }

    private static StoryPlayer adept(GameTestHelper test, InteractionHand hand) {
        // 读卷的生存玩家经人体入口升到真炁、开两手一足，再把三卷读齐。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        YunxiPracticeBody.practitioner(player);
        for (String volume : List.of("weijian_upper", "weijian_middle", "weijian_lower")) {
            test.assertTrue(read(player, volume), "真炁境读不了 " + volume);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.setItemInHand(hand, new ItemStack(Items.IRON_SWORD));
        return actor;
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

    private static Set<String> known(ServerPlayer player) {
        return TechniqueFabric.service().known(player.getUUID()).stream()
                .map(entry -> entry.technique().getId()).collect(Collectors.toSet());
    }

    /** 试剑目标：right 为玩家右手一侧的格数（负数在左），forward 为身前的格数（负数在身后）。 */
    private static ObservedCow enemy(GameTestHelper test, ServerPlayer player, double right, double forward) {
        var cow = new ObservedCow(test.getLevel());
        // 玩家朝向 0，面向 +Z；右手一侧是 -X。
        var position = player.position().add(-right, 0, forward);
        cow.setPos(position.x, position.y, position.z);
        test.assertTrue(test.getLevel().addFreshEntity(cow), "试剑目标未生成");
        cow.setNoAi(true /* noAi */);
        cow.setNoGravity(true /* noGravity */);
        return cow;
    }

    private static List<String> ids(String... paths) {
        return List.of(paths).stream().map(path -> PREFIX + path).toList();
    }

    private static double lumen(ServerPlayer player) {
        var body = TechniqueFabric.service().observe(player.getUUID()).orElseThrow().body();
        return body.meridianStates().stream().flatMap(m -> m.lumenQi().entries().stream())
                .mapToDouble(Qi::amount).sum();
    }

    private static HumanStamina stamina(ServerPlayer player) {
        return HumanStamina.from(TechniqueFabric.service().observe(player.getUUID()).orElseThrow().body());
    }

    private static boolean guarding(ServerPlayer player) {
        return TechniqueFabric.service().activeGuard(player.getUUID()).isPresent();
    }

    private static void accepted(GameTestHelper test, ServerPlayer player, String form) {
        var result = cast(player, form);
        test.assertTrue(result.hasBinding(), "施放未受理 " + form + " " + result);
    }

    private static void near(GameTestHelper test, double actual, double expected, double tolerance, String name) {
        test.assertTrue(Math.abs(actual - expected) < tolerance, name + " 实际 " + actual + " 应为 " + expected);
    }
}
