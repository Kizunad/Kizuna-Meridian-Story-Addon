package dev.kizuna.meridian.story.fabric;

// 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑
// 式卡：docs/cards/taiji/。逐式一个用例：读卷后对试剑目标出招，核到位刻（提前一刻不中）、铁剑剂量、手别伤害类型、
// 只记体力做功不动真元；内功式核只扣本行真元、不记体力做功、状态在身、每块绑定肌肉的峰值；另有读卷门槛两个用例、
// 兵器书另有不握兵器出招被拒一个用例。数值改式卡重生成，不要手改这里。

import com.google.gson.JsonParser;
import dev.kizuna.meridian.core.CapabilityModifier;
import dev.kizuna.meridian.core.Qi;
import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.human.fabric.YunxiWorkReceipts;
import dev.kizuna.meridian.story.fabric.YunxiGameTest.ObservedCow;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import dev.kizuna.meridian.technique.fabric.world.TechniqueStatusBenefits;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueFailure;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import static dev.kizuna.meridian.story.fabric.YunxiForms.*;

public final class TaijiCardGameTest {
    private static final String PREFIX = "meridian_story:";
    private static final int TIMEOUT = 90;
    private static final double IRON = 6.0;
    private static final double BARE = 1.0;
    private static final int FIST_MUSCLES = 12;
    private static final int ARM_MUSCLES = 3;
    private static final double EPSILON = 0.0001;
    private static final double DOSE_EPSILON = 0.001;
    private static final double QI_EPSILON = 0.001;
    private static final List<String> VOLUMES = List.of("taiji_qishi", "taiji_chaoshui", "taiji_zhanchi", "taiji_chuansuo", "taiji_guiyuan");
    private static final List<String> ELEMENT_MERIDIANS = List.of();
    private static final String REFUSAL_KEY = "technique.meridian_story.yunxi_sword_required";

    /** 式、所在卷、到位刻、倍率、持剑臂每块功率、做功秒数、打击距离、朝向偏移、腿部肌肉块数（带位移的式为 6）。 */
    private record Form(String id, String volume, int hit, double multiplier, double watts, double seconds,
                        double distance, double facing, int legs) {
        float dose() {
            return (float) (IRON * multiplier);
        }
    }

    /** 拳掌式、所在卷、到位刻、倍率、打击距离、朝向偏移、伤害身份（不分手，几式可共用）。 */
    private record Fist(String id, String volume, int hit, double multiplier, double distance, double facing,
                        String damageType, double base) {
        float dose() {
            return (float) (base * multiplier);
        }
    }

    /** 内功式、所在卷、起手后看平台的刻数、真元价、本行、本行两经左右四条、平台峰值（力量、爆发、耐力、恢复、动作速度）。 */
    private record Buff(String id, String volume, int plateau, double qi, Qi.QiAttribute attribute,
                        List<String> meridians, CapabilityModifier.TissuePeaks peaks) { }

    private static final Form TAIJI_OPENING = new Form(PREFIX + "taiji_opening", "taiji_qishi", 16, 1.45, 25, 0.15, 2, 0, 0);
    private static final Form TAIJI_CLOSE_SWORD = new Form(PREFIX + "taiji_close_sword", "taiji_qishi", 12, 1.80, 20, 0.2, 2.6, 0, 0);
    private static final Form TAIJI_POINT_WAY = new Form(PREFIX + "taiji_point_way", "taiji_qishi", 13, 1.80, 20, 0.2, 3.2, 0, 0);
    private static final Form TAIJI_HORNET = new Form(PREFIX + "taiji_hornet", "taiji_qishi", 12, 1.90, 25, 0.2, 2.7, 0, 0);
    private static final Form TAIJI_DRAGONFLY = new Form(PREFIX + "taiji_dragonfly", "taiji_qishi", 17, 1.80, 25, 0.2, 2.7, 0, 0);
    private static final Form TAIJI_CARP_LEAP = new Form(PREFIX + "taiji_carp_leap", "taiji_qishi", 12, 1.90, 25, 0.2, 2.7, 0, 0);
    private static final Form TAIJI_SWALLOW_LEFT = new Form(PREFIX + "taiji_swallow_left", "taiji_chaoshui", 15, 1.80, 30, 0.3, 2.6, 0, 6);
    private static final Form TAIJI_SWALLOW_RIGHT = new Form(PREFIX + "taiji_swallow_right", "taiji_chaoshui", 13, 1.45, 30, 0.15, 2.4, 0, 0);
    private static final Form TAIJI_SMALL_STAR = new Form(PREFIX + "taiji_small_star", "taiji_chaoshui", 12, 1.80, 25, 0.15, 1.8, 0, 0);
    private static final Form TAIJI_GREAT_STAR = new Form(PREFIX + "taiji_great_star", "taiji_chaoshui", 17, 2.80, 25, 0.2, 2.6, 0, 0);
    private static final Form TAIJI_WHIRLWIND = new Form(PREFIX + "taiji_whirlwind", "taiji_chaoshui", 15, 1.45, 30, 0.3, 2.4, 0, 0);
    private static final Form TAIJI_BEES_TO_WOOD = new Form(PREFIX + "taiji_bees_to_wood", "taiji_chaoshui", 16, 1.90, 25, 0.25, 2.2, 180, 0);
    private static final Form TAIJI_PHOENIX = new Form(PREFIX + "taiji_phoenix", "taiji_zhanchi", 15, 1.80, 30, 0.2, 2.6, 0, 0);
    private static final Form TAIJI_DRAGON_TAIL = new Form(PREFIX + "taiji_dragon_tail", "taiji_zhanchi", 12, 1.80, 25, 0.15, 2.2, 90, 0);
    private static final Form TAIJI_LOTUS_WIND = new Form(PREFIX + "taiji_lotus_wind", "taiji_zhanchi", 14, 1.80, 25, 0.15, 1.8, 0, 6);
    private static final Form TAIJI_GOOSE_DRAW = new Form(PREFIX + "taiji_goose_draw", "taiji_zhanchi", 9, 1.80, 20, 0.15, 2.2, 0, 6);
    private static final Form TAIJI_DRAGON_CLAW = new Form(PREFIX + "taiji_dragon_claw", "taiji_zhanchi", 16, 1.90, 25, 0.3, 3.3, 0, 0);
    private static final Form TAIJI_CRANE_WINGS = new Form(PREFIX + "taiji_crane_wings", "taiji_zhanchi", 11, 1.45, 30, 0.2, 2.4, 0, 0);
    private static final Form TAIJI_FENCE_STEP = new Form(PREFIX + "taiji_fence_step", "taiji_chuansuo", 11, 1.80, 25, 0.25, 2.2, 0, 0);
    private static final Form TAIJI_GOOSE_SHOT = new Form(PREFIX + "taiji_goose_shot", "taiji_chuansuo", 11, 1.90, 25, 0.15, 2.7, 0, 0);
    private static final Form TAIJI_APE_FRUIT = new Form(PREFIX + "taiji_ape_fruit", "taiji_chuansuo", 15, 1.90, 25, 0.25, 3.1, 0, 0);
    private static final Form TAIJI_SHUTTLE = new Form(PREFIX + "taiji_shuttle", "taiji_chuansuo", 14, 1.90, 25, 0.15, 2.6, 0, 6);
    private static final Form TAIJI_TIGER_TAIL = new Form(PREFIX + "taiji_tiger_tail", "taiji_chuansuo", 11, 1.80, 25, 0.15, 2.2, 0, 0);
    private static final Form TAIJI_CAT_POUNCE = new Form(PREFIX + "taiji_cat_pounce", "taiji_chuansuo", 17, 1.90, 25, 0.3, 2.7, 0, 6);
    private static final Form TAIJI_SWALLOW_NEST = new Form(PREFIX + "taiji_swallow_nest", "taiji_guiyuan", 13, 1.80, 30, 0.15, 2.2, 0, 0);
    private static final Form TAIJI_COIL_PILLAR = new Form(PREFIX + "taiji_coil_pillar", "taiji_guiyuan", 16, 2.00, 40, 0.25, 2.4, 0, 0);
    private static final Form TAIJI_LIFT_WAY = new Form(PREFIX + "taiji_lift_way", "taiji_guiyuan", 13, 1.80, 25, 0.2, 1.8, 0, 0);
    private static final Form TAIJI_PLUM_WIND = new Form(PREFIX + "taiji_plum_wind", "taiji_guiyuan", 15, 1.45, 30, 0.2, 2.4, 0, 0);
    private static final Form TAIJI_IVORY_TABLET = new Form(PREFIX + "taiji_ivory_tablet", "taiji_guiyuan", 12, 1.90, 25, 0.15, 2.7, 0, 0);
    private static final Form TAIJI_RETURN_ORIGIN = new Form(PREFIX + "taiji_return_origin", "taiji_guiyuan", 12, 1.45, 25, 0.2, 2.2, 0, 0);

    @GameTest(maxTicks = TIMEOUT)
    public void firstVolumeGateMatchesRealm(GameTestHelper test) {
        // 首卷 凡人卷：凡人能读。
        try (var actor = StoryPlayer.join(test, UUID.randomUUID())) {
            var player = actor.player();
            YunxiGameTest.prepare(test, player);
            test.assertTrue(read(player, VOLUMES.getFirst()) == true, "凡人读首卷的结果不对");
            test.succeed();
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void practitionerReadsEveryVolume(GameTestHelper test) {
        try (var actor = StoryPlayer.join(test, UUID.randomUUID())) {
            var player = actor.player();
            YunxiGameTest.prepare(test, player);
            YunxiPracticeBody.practitioner(player);
            YunxiPracticeBody.openAll(player, ELEMENT_MERIDIANS);
            for (String volume : VOLUMES) {
                test.assertTrue(read(player, volume), "真炁境读不了 " + volume);
            }
            test.succeed();
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void strikeWithoutWeaponIsRefused(GameTestHelper test) {
        // 空手（HELD_ITEM_REQUIRED）、握一根木棍（不在任何兵器标签里，HELD_ITEM_UNUSABLE）都要被拒，
        // 失败码和提示翻译键对上，提示文字已经写好。
        try (var actor = StoryPlayer.join(test, UUID.randomUUID())) {
            var player = actor.player();
            YunxiGameTest.prepare(test, player);
            YunxiPracticeBody.practitioner(player);
            for (String volume : VOLUMES) {
                test.assertTrue(read(player, volume), "读不了 " + volume);
            }
            String first = PREFIX + "taiji_opening";
            for (var expected : List.of(java.util.Map.entry(ItemStack.EMPTY, TechniqueFailure.HELD_ITEM_REQUIRED),
                    java.util.Map.entry(new ItemStack(Items.STICK), TechniqueFailure.HELD_ITEM_UNUSABLE))) {
                var held = expected.getKey();
                player.setItemInHand(InteractionHand.MAIN_HAND, held.copy());
                player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                var result = cast(player, first);
                test.assertTrue(!result.hasBinding(), "没握兵器也出了招 " + held);
                test.assertTrue(result.getFailure() == expected.getValue(), "拒绝的失败码不对，应为 " + expected.getValue() + "：" + result);
                test.assertTrue(REFUSAL_KEY.equals(result.getTranslationKey()), "拒绝的提示键不对 " + result.getTranslationKey());
            }
            for (String locale : List.of("zh_cn", "en_us")) {
                String text = lang(locale);
                test.assertTrue(!text.isBlank() && !text.contains("⟦"), locale + " 的拒绝提示没写好 「" + text + "」");
            }
            test.succeed();
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiOpeningLandsOnTick16(GameTestHelper test) {
        strike(test, TAIJI_OPENING, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiOpeningSettlesShovePush(GameTestHelper test) {
        shove(test, PREFIX + "taiji_opening", 16, 2, 0, true, InteractionHand.MAIN_HAND, "SHOVE_PUSH");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiCloseSwordLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_CLOSE_SWORD, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiCloseSwordSettlesShovePull(GameTestHelper test) {
        shove(test, PREFIX + "taiji_close_sword", 12, 2.6, 0, true, InteractionHand.MAIN_HAND, "SHOVE_PULL");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiPointWayLandsOnTick13(GameTestHelper test) {
        strike(test, TAIJI_POINT_WAY, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiPointWaySettlesIntercept(GameTestHelper test) {
        timing(test, PREFIX + "taiji_point_way", 13, 3.2, 0, true, InteractionHand.MAIN_HAND,
                PREFIX + "taiji_opening", true, 0, 12,
                true, 1);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiHornetLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_HORNET, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiHornetLandsOnTorso(GameTestHelper test) {
        lands(test, PREFIX + "taiji_hornet", 12, 2.7, 0, true, InteractionHand.MAIN_HAND, "torso");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiDragonflyLandsOnTick17(GameTestHelper test) {
        strike(test, TAIJI_DRAGONFLY, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiDragonflyLandsOnLegs(GameTestHelper test) {
        lands(test, PREFIX + "taiji_dragonfly", 17, 2.7, 0, true, InteractionHand.MAIN_HAND, "legs");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiCarpLeapLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_CARP_LEAP, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiCarpLeapSettlesExploit(GameTestHelper test) {
        exploit(test, PREFIX + "taiji_carp_leap", 12, 2.7, 0, true, InteractionHand.MAIN_HAND,
                "EXPLOIT_STAGGERED", 1, "head", false);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiSwallowLeftLandsOnTick15(GameTestHelper test) {
        strike(test, TAIJI_SWALLOW_LEFT, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiSwallowLeftLandsOnLegs(GameTestHelper test) {
        lands(test, PREFIX + "taiji_swallow_left", 15, 2.6, 0, true, InteractionHand.OFF_HAND, "legs");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiSwallowRightLandsOnTick13(GameTestHelper test) {
        strike(test, TAIJI_SWALLOW_RIGHT, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiSwallowRightSettlesShoveSwap(GameTestHelper test) {
        shove(test, PREFIX + "taiji_swallow_right", 13, 2.4, 0, true, InteractionHand.OFF_HAND, "SHOVE_SWAP");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiSmallStarLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_SMALL_STAR, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiSmallStarSettlesPunish(GameTestHelper test) {
        timing(test, PREFIX + "taiji_small_star", 12, 1.8, 0, true, InteractionHand.OFF_HAND,
                PREFIX + "taiji_opening", true, 5, 0,
                false, 1.5);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiGreatStarLandsOnTick17(GameTestHelper test) {
        strike(test, TAIJI_GREAT_STAR, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiGreatStarLandsOnHead(GameTestHelper test) {
        lands(test, PREFIX + "taiji_great_star", 17, 2.6, 0, true, InteractionHand.OFF_HAND, "head");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiWhirlwindLandsOnTick15(GameTestHelper test) {
        strike(test, TAIJI_WHIRLWIND, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiWhirlwindSettlesShovePush(GameTestHelper test) {
        shove(test, PREFIX + "taiji_whirlwind", 15, 2.4, 0, true, InteractionHand.OFF_HAND, "SHOVE_PUSH");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiBeesToWoodLandsOnTick16(GameTestHelper test) {
        strike(test, TAIJI_BEES_TO_WOOD, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiBeesToWoodSettlesExploit(GameTestHelper test) {
        exploit(test, PREFIX + "taiji_bees_to_wood", 16, 2.2, 180, true, InteractionHand.OFF_HAND,
                "EXPLOIT_ARM_HURT", 1, "torso", false);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiPhoenixLandsOnTick15(GameTestHelper test) {
        strike(test, TAIJI_PHOENIX, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiPhoenixLandsOnArms(GameTestHelper test) {
        lands(test, PREFIX + "taiji_phoenix", 15, 2.6, 0, true, InteractionHand.MAIN_HAND, "arms");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiDragonTailLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_DRAGON_TAIL, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiDragonTailSettlesShovePush(GameTestHelper test) {
        shove(test, PREFIX + "taiji_dragon_tail", 12, 2.2, 90, true, InteractionHand.MAIN_HAND, "SHOVE_PUSH");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiDragonTailMainHandHitsTheSideItSwingsTo(GameTestHelper test) {
        side(test, PREFIX + "taiji_dragon_tail", 12, 2.2, 90, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiDragonTailOffHandHitsTheSideItSwingsTo(GameTestHelper test) {
        side(test, PREFIX + "taiji_dragon_tail", 12, 2.2, -90, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiLotusWindLandsOnTick14(GameTestHelper test) {
        strike(test, TAIJI_LOTUS_WIND, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiLotusWindSettlesIntercept(GameTestHelper test) {
        timing(test, PREFIX + "taiji_lotus_wind", 14, 1.8, 0, true, InteractionHand.MAIN_HAND,
                PREFIX + "taiji_opening", true, 0, 13,
                true, 1);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiGooseDrawLandsOnTick9(GameTestHelper test) {
        strike(test, TAIJI_GOOSE_DRAW, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiDragonClawLandsOnTick16(GameTestHelper test) {
        strike(test, TAIJI_DRAGON_CLAW, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiDragonClawSettlesPunish(GameTestHelper test) {
        timing(test, PREFIX + "taiji_dragon_claw", 16, 3.3, 0, true, InteractionHand.MAIN_HAND,
                PREFIX + "taiji_opening", true, 1, 0,
                false, 1.5);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiCraneWingsLandsOnTick11(GameTestHelper test) {
        strike(test, TAIJI_CRANE_WINGS, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiCraneWingsSettlesExploit(GameTestHelper test) {
        exploit(test, PREFIX + "taiji_crane_wings", 11, 2.4, 0, true, InteractionHand.MAIN_HAND,
                "EXPLOIT_DAZED", 2, "", false);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiFenceStepLandsOnTick11(GameTestHelper test) {
        strike(test, TAIJI_FENCE_STEP, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiFenceStepSettlesShovePush(GameTestHelper test) {
        shove(test, PREFIX + "taiji_fence_step", 11, 2.2, 0, true, InteractionHand.OFF_HAND, "SHOVE_PUSH");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiGooseShotLandsOnTick11(GameTestHelper test) {
        strike(test, TAIJI_GOOSE_SHOT, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiGooseShotLandsOnHead(GameTestHelper test) {
        lands(test, PREFIX + "taiji_goose_shot", 11, 2.7, 0, true, InteractionHand.OFF_HAND, "head");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiApeFruitLandsOnTick15(GameTestHelper test) {
        strike(test, TAIJI_APE_FRUIT, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiApeFruitSettlesIntercept(GameTestHelper test) {
        timing(test, PREFIX + "taiji_ape_fruit", 15, 3.1, 0, true, InteractionHand.OFF_HAND,
                PREFIX + "taiji_opening", true, 0, 14,
                true, 1);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiShuttleLandsOnTick14(GameTestHelper test) {
        strike(test, TAIJI_SHUTTLE, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiShuttleSettlesShoveSwap(GameTestHelper test) {
        shove(test, PREFIX + "taiji_shuttle", 14, 2.6, 0, true, InteractionHand.OFF_HAND, "SHOVE_SWAP");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiTigerTailLandsOnTick11(GameTestHelper test) {
        strike(test, TAIJI_TIGER_TAIL, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiTigerTailSettlesExploit(GameTestHelper test) {
        exploit(test, PREFIX + "taiji_tiger_tail", 11, 2.2, 0, true, InteractionHand.OFF_HAND,
                "EXPLOIT_ARM_HURT", 1, "", false);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiCatPounceLandsOnTick17(GameTestHelper test) {
        strike(test, TAIJI_CAT_POUNCE, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiCatPounceLandsOnLegs(GameTestHelper test) {
        lands(test, PREFIX + "taiji_cat_pounce", 17, 2.7, 0, true, InteractionHand.OFF_HAND, "legs");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiSwallowNestLandsOnTick13(GameTestHelper test) {
        strike(test, TAIJI_SWALLOW_NEST, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiSwallowNestSettlesPunish(GameTestHelper test) {
        timing(test, PREFIX + "taiji_swallow_nest", 13, 2.2, 0, true, InteractionHand.MAIN_HAND,
                PREFIX + "taiji_opening", true, 4, 0,
                false, 1.5);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiCoilPillarLandsOnTick16(GameTestHelper test) {
        strike(test, TAIJI_COIL_PILLAR, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiCoilPillarSettlesShoveTrip(GameTestHelper test) {
        trip(test, PREFIX + "taiji_coil_pillar", 16, 2.4, 0, true, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiLiftWayLandsOnTick13(GameTestHelper test) {
        strike(test, TAIJI_LIFT_WAY, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiLiftWaySettlesIntercept(GameTestHelper test) {
        timing(test, PREFIX + "taiji_lift_way", 13, 1.8, 0, true, InteractionHand.MAIN_HAND,
                PREFIX + "taiji_opening", true, 0, 12,
                true, 1);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiPlumWindLandsOnTick15(GameTestHelper test) {
        strike(test, TAIJI_PLUM_WIND, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiPlumWindLandsOnLegs(GameTestHelper test) {
        lands(test, PREFIX + "taiji_plum_wind", 15, 2.4, 0, true, InteractionHand.MAIN_HAND, "legs");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiIvoryTabletLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_IVORY_TABLET, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiIvoryTabletSettlesExploit(GameTestHelper test) {
        exploit(test, PREFIX + "taiji_ivory_tablet", 12, 2.7, 0, true, InteractionHand.MAIN_HAND,
                "EXPLOIT_STAGGERED", 1, "head", false);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiReturnOriginLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_RETURN_ORIGIN, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiReturnOriginSettlesShovePush(GameTestHelper test) {
        shove(test, PREFIX + "taiji_return_origin", 12, 2.2, 0, true, InteractionHand.MAIN_HAND, "SHOVE_PUSH");
    }

    private static void strike(GameTestHelper test, Form form, InteractionHand hand) {
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        YunxiPracticeBody.practitioner(player);
        for (String volume : VOLUMES) {
            test.assertTrue(read(player, volume), "读不了 " + volume);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.setItemInHand(hand, new ItemStack(Items.IRON_SWORD));
        double reach = Math.min(1.6, form.distance - 0.4);
        double radians = Math.toRadians(form.facing);
        // Framework 扇区朝向 = Vec3.directionFromRotation(0, yaw + facing_offset) = (-sin, cos)；enemy 的 right 取 x 负向，所以这里传 +sin。
        var target = enemy(test, player, Math.sin(radians) * reach, Math.cos(radians) * reach);
        double qi = lumen(player);
        int previous = YunxiWorkReceipts.read(player).size();
        var result = cast(player, form.id);
        test.assertTrue(result.hasBinding(), "施放未受理 " + form.id + " " + result);
        var receipts = YunxiWorkReceipts.read(player);
        test.assertTrue(receipts.size() - previous == 1, "一次施放应只有一笔做功 " + (receipts.size() - previous));
        var paid = receipts.getLast().getExecuteActivity();
        test.assertTrue(paid.getEffortsCount() == ARM_MUSCLES + form.legs, "做功肌肉块数 " + paid.getEffortsCount());
        String arm = player.getMainArm().getSerializedName();
        test.assertTrue(paid.getEffortsList().stream().filter(e -> e.getTissueId().startsWith(arm) && e.getWatts() == form.watts)
                .allMatch(e -> Math.abs(e.getSeconds() - form.seconds) < EPSILON), "持剑臂做功剂量错误 " + paid.getEffortsList());
        test.assertTrue(paid.getAccountsCount() == 0, "外功动用了真元");
        test.assertTrue(Math.abs(qi - lumen(player)) < EPSILON, "外功扣了真元");
        String suffix = hand == InteractionHand.MAIN_HAND ? "_main_hand" : "_off_hand";
        test.startSequence()
                .thenExecuteAfter(form.hit - 1, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(target.hits == 0, "提前一刻落剑");
                })
                .thenExecuteAfter(1, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(target.hits == 1, "到位那一刻未中 " + target.hits);
                        test.assertTrue(Math.abs(target.damage - form.dose()) < DOSE_EPSILON,
                                "铁剑剂量 实际 " + target.damage + " 应为 " + form.dose());
                        test.assertTrue((form.id + suffix).equals(target.damageType), "伤害手别错误 " + target.damageType);
                    }
                }).thenSucceed();
    }

    private static void fist(GameTestHelper test, Fist form) {
        // 拳掌：两手空着出招，两臂两腿各六块一笔做功，不动真元；到位刻打中、空手剂量、伤害身份对上。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        YunxiPracticeBody.practitioner(player);
        for (String volume : VOLUMES) {
            test.assertTrue(read(player, volume), "读不了 " + volume);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        double reach = Math.min(1.6, form.distance - 0.4);
        double radians = Math.toRadians(form.facing);
        var target = enemy(test, player, Math.sin(radians) * reach, Math.cos(radians) * reach);
        double qi = lumen(player);
        int previous = YunxiWorkReceipts.read(player).size();
        var result = cast(player, form.id);
        test.assertTrue(result.hasBinding(), "施放未受理 " + form.id + " " + result);
        var receipts = YunxiWorkReceipts.read(player);
        test.assertTrue(receipts.size() - previous == 1, "一次施放应只有一笔做功 " + (receipts.size() - previous));
        var paid = receipts.getLast().getExecuteActivity();
        test.assertTrue(paid.getEffortsCount() == FIST_MUSCLES, "做功肌肉块数 " + paid.getEffortsCount());
        test.assertTrue(paid.getAccountsCount() == 0, "外功动用了真元");
        test.assertTrue(Math.abs(qi - lumen(player)) < EPSILON, "外功扣了真元");
        test.startSequence()
                .thenExecuteAfter(form.hit - 1, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(target.hits == 0, "提前一刻落拳");
                })
                .thenExecuteAfter(1, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(target.hits == 1, "到位那一刻未中 " + target.hits);
                        test.assertTrue(Math.abs(target.damage - form.dose()) < DOSE_EPSILON,
                                "空手剂量 实际 " + target.damage + " 应为 " + form.dose());
                        test.assertTrue(form.damageType.endsWith(":" + target.damageType) || form.damageType.equals(target.damageType),
                                "伤害身份错误 " + target.damageType);
                    }
                }).thenSucceed();
    }

    private static void buff(GameTestHelper test, Buff form) {
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        YunxiPracticeBody.practitioner(player);
        YunxiPracticeBody.openAll(player, form.meridians());
        YunxiPracticeBody.fill(player);
        YunxiPracticeBody.attune(player, form.meridians(), form.attribute());
        for (String volume : VOLUMES) {
            test.assertTrue(read(player, volume), "读不了 " + volume);
        }
        double qi = lumen(player);
        int previous = YunxiWorkReceipts.read(player).size();
        var result = cast(player, form.id());
        test.assertTrue(result.hasBinding(), "施放未受理 " + form.id() + " " + result);
        test.assertTrue(YunxiWorkReceipts.read(player).size() == previous, "内功记了体力做功");
        double spent = qi - lumen(player);
        test.assertTrue(Math.abs(spent - form.qi()) < QI_EPSILON, "真元扣款 实际 " + spent + " 应为 " + form.qi());
        List<String> muscles = result.getBinding().getSlotsList().stream()
                .filter(slot -> slot.getSlotId().equals("muscles")).findFirst().orElseThrow().getModuleIdsList();
        test.assertTrue(!muscles.isEmpty(), "内功没有绑定肌肉 " + result);
        test.startSequence()
                .thenExecuteAfter(form.plateau(), () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        var effect = TechniqueStatusBenefits.get(form.id()).effect();
                        test.assertTrue(player.hasEffect(effect), "状态不在身上 " + form.id());
                        var body = TechniqueFabric.service().observe(player.getUUID()).orElseThrow().body();
                        for (String muscle : muscles) {
                            var own = body.modifiers().stream()
                                    .filter(m -> m.target().tissueId() != null && m.target().tissueId().value().equals(muscle))
                                    .toList();
                            test.assertTrue(own.size() == 1, "肌肉修正条数 " + muscle + " " + own);
                            test.assertTrue(own.getFirst().peaks().tissue().equals(form.peaks()),
                                    "峰值不符 " + muscle + " " + own.getFirst().peaks());
                        }
                    }
                }).thenSucceed();
    }

    /** 站位、时机用例的施放者：读完各卷、按需握兵器，站在石地上。 */
    private static ServerPlayer fighter(GameTestHelper test, StoryPlayer actor, boolean armed, InteractionHand hand) {
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        YunxiPracticeBody.practitioner(player);
        for (String volume : VOLUMES) {
            test.assertTrue(read(player, volume), "读不了 " + volume);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        if (armed) {
            player.setItemInHand(hand, new ItemStack(Items.IRON_SWORD));
        }
        floor(test, player);
        return player;
    }

    private static void floor(GameTestHelper test, ServerPlayer player) {
        // 脚下铺一片石地并算站着：测试玩家刚加入时 onGround 是假，书级规则要求着地的会回 NOT_GROUNDED。
        var below = player.blockPosition().below();
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                test.getLevel().setBlockAndUpdate(below.offset(x, 0, z), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            }
        }
        player.setOnGround(true);
    }

    private static void spare(ServerPlayer caster) {
        // 时机用例里施放者不吃对手那一下：对手先出手，打到施放者会给受击硬直、打断起手，这条只测施放者打对手。
        // 带落点的一下走伤害附属的直接伤害，不经原版受伤入口，拦 ALLOW_DAMAGE 拦不住；直接伤害认无敌，所以让施放者无敌。
        caster.getAbilities().invulnerable = true;
    }

    /** 站位用例的牛的血量：比任何一式的一下都多。 */
    private static final float SHOVE_TARGET_HP = 1000;

    /** 落点用例记下每个目标挨的那一下落在哪一组（伤害附属挑部位前问到的）；监听只登记一次。 */
    private static final java.util.Map<UUID, String> LANDINGS = new java.util.concurrent.ConcurrentHashMap<>();
    private static boolean listeningLandings;

    private static void listenLandings() {
        // 受伤入口里落点还绑着，这时问得到组；只记，不拦伤害。
        if (listeningLandings) {
            return;
        }
        listeningLandings = true;
        net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            dev.kizuna.meridian.technique.fabric.world.TechniquePlacementScope.aimedGroup(entity, source)
                    .ifPresent(group -> LANDINGS.put(entity.getUUID(), group));
            return true;
        });
    }

    private static void lands(GameTestHelper test, String id, int hit, double distance, double facing, boolean armed,
                              InteractionHand hand, String group) {
        // 落点：施放者平视对方躯干（和 NPC 平视同一个点）出这一式，这一下要落在式卡写的主组。
        // 只借视线的俯仰，朝向不动：往身后出的式照样打身后的目标。
        listenLandings();
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = fighter(test, actor, armed, hand);
        double reach = Math.min(1.6, distance - 0.4);
        double radians = Math.toRadians(facing);
        var target = enemy(test, player, Math.sin(radians) * reach, Math.cos(radians) * reach);
        float yaw = player.getYRot();
        player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                dev.kizuna.meridian.technique.fabric.world.TechniquePlacementScope.gazePoint(player, target,
                        dev.kizuna.meridian.technique.fabric.world.TechniquePlacementScope.Lean.LEVEL));
        player.setYRot(yaw);
        player.setYHeadRot(yaw);
        var result = cast(player, id);
        test.assertTrue(result.hasBinding(), "施放未受理 " + id + " " + result);
        test.startSequence()
                .thenExecuteAfter(hit, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(target.hits == 1, "到位那一刻未中 " + target.hits);
                        String landed = LANDINGS.get(target.getUUID());
                        test.assertTrue(group.equals(landed), "落点：平视这一下落在 " + landed + "，式卡写的是 " + group + " " + id);
                    }
                }).thenSucceed();
    }

    private static double flat(net.minecraft.world.phys.Vec3 a, net.minecraft.world.phys.Vec3 b) {
        // 水平距离。
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    private static void shove(GameTestHelper test, String id, int hit, double distance, double facing, boolean armed,
                              InteractionHand hand, String kind) {
        // 站位：真出这一式，打中石地上一头有物理、没有自主行动的牛，核这一下的站位结算真的发生了。
        // 逼退：人贴地滑开（原版受击击退会把它抛起来，站位接管位移以后不抛）；拉近：离施放者更近；
        // 拉开：施放者自己有往后退的速度；换位：两人对调。绊倒另走 trip。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = fighter(test, actor, armed, hand);
        double reach = Math.min(1.6, distance - 0.4);
        double radians = Math.toRadians(facing);
        var target = enemy(test, player, Math.sin(radians) * reach, Math.cos(radians) * reach);
        target.setNoAi(false);
        target.setNoGravity(false);
        target.removeFreeWill();
        // 牛只有 10 点血，倍率高的式一下就打死，死了的不挪、不绊、不换；血给足，这条只测站位。
        target.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(SHOVE_TARGET_HP);
        target.setHealth(SHOVE_TARGET_HP);
        var casterStart = player.position();
        var targetStart = target.position();
        double[] highest = {Double.NEGATIVE_INFINITY};
        var result = cast(player, id);
        test.assertTrue(result.hasBinding(), "施放未受理 " + id + " " + result);
        test.startSequence()
                .thenExecuteAfter(hit, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(target.hits == 1, "到位那一刻未中 " + target.hits);
                    switch (kind) {
                        case "SHOVE_SWAP" -> {
                            test.assertTrue(flat(player.position(), targetStart) < 0.3, "换位：施放者没到对方的位置 " + id);
                            test.assertTrue(flat(target.position(), casterStart) < 0.3, "换位：对方没到施放者的位置 " + id);
                        }
                        case "SHOVE_RETREAT" -> {
                            var back = casterStart.subtract(targetStart);
                            var velocity = player.getDeltaMovement();
                            test.assertTrue(velocity.x * back.x + velocity.z * back.z > 0.05,
                                    "拉开：施放者没有往后退的速度 " + velocity + " " + id);
                        }
                        default -> { }
                    }
                })
                .thenExecuteFor(30, () -> highest[0] = Math.max(highest[0], target.getY()))
                .thenExecute(() -> {
                    try (actor) {
                        double before = flat(targetStart, casterStart);
                        double after = flat(target.position(), player.position());
                        if (kind.equals("SHOVE_PUSH")) {
                            test.assertTrue(after > before + 0.1, "逼退：人没被推开 " + before + " → " + after + " " + id);
                            test.assertTrue(highest[0] - targetStart.y < 0.2,
                                    "逼退：人被原版击退抛起来了（站位没接管位移）高出 " + (highest[0] - targetStart.y) + " " + id);
                        }
                        if (kind.equals("SHOVE_PULL")) {
                            test.assertTrue(after < before - 0.2, "拉近：人没被拉过来 " + before + " → " + after + " " + id);
                        }
                    }
                }).thenSucceed();
    }

    private static void face(ServerPlayer player, ServerPlayer partner, double distance, double facing) {
        // 对手站在这一式打得到的方位和距离上，面朝施放者。
        double reach = Math.min(1.6, distance - 0.4);
        double radians = Math.toRadians(facing);
        var at = player.position().add(-Math.sin(radians) * reach, 0, Math.cos(radians) * reach);
        partner.teleportTo(at.x, at.y, at.z);
        partner.setYRot(player.getYRot() + 180);
        partner.setYHeadRot(player.getYRot() + 180);
    }

    /** 绊倒用例里对手的腿：比站位设置里「站不稳」的门槛低得多（同 Technique TechniqueShoveGameTest）。 */
    private static final double LAME_LEGS = 0.3;
    /** 绊倒用例里腿伤了的人；名单外的不报，监听只登记一次。 */
    private static final java.util.Set<UUID> LAME = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static boolean listeningLame;

    private static void listenLame() {
        // 名单里的人报腿伤，别人不报；只登记一次。
        if (!listeningLame) {
            listeningLame = true;
            dev.kizuna.meridian.technique.fabric.world.TechniqueShoveScope.LEG_CAPABILITY.register(entity ->
                    LAME.contains(entity.getUUID()) ? java.util.OptionalDouble.of(LAME_LEGS) : java.util.OptionalDouble.empty());
        }
    }

    private static void trip(GameTestHelper test, String id, int hit, double distance, double facing, boolean armed,
                             InteractionHand hand) {
        // 绊倒：真出这一式，打中一个腿伤过门槛的人，他要倒地。站得稳的只踉跄（受击硬直），可伤害附属每一下都给
        // 受击硬直，看踉跄分不出接没接；倒地只有绊倒给。牛没有功法身体，挂不上倒地，所以对手用人。
        listenLame();
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var other = StoryPlayer.join(test, UUID.randomUUID());
        var player = fighter(test, actor, armed, hand);
        var target = fighter(test, other, false, InteractionHand.MAIN_HAND);
        face(player, target, distance, facing);
        LAME.add(target.getUUID());
        float before = target.getHealth();
        var result = cast(player, id);
        test.assertTrue(result.hasBinding(), "施放未受理 " + id + " " + result);
        test.runAfterDelay(hit, () -> {
            try (actor; other) {
                // 到期的那一下可能正在这次 tick 里才交付，腿伤名单要留到核完再撤。
                TechniqueFabric.service().tick();
                test.assertTrue(target.getHealth() < before, "这一下没打中对手，测不出绊倒 " + id);
                var service = TechniqueFabric.service();
                test.assertTrue(service.staggerRemainingMillis(target.getUUID(),
                        dev.kizuna.meridian.technique.server.TechniqueService.StaggerKind.DOWN) > 0,
                        "绊倒：腿伤了的人挨这一下没倒地 " + id + "（" + (target.isAlive() ? "活着" : "打死了") + "，血 "
                        + before + " → " + target.getHealth() + "，受击硬直 " + service.staggerRemainingMillis(target.getUUID(),
                        dev.kizuna.meridian.technique.server.TechniqueService.StaggerKind.HIT) + " 毫秒，腿 "
                        + dev.kizuna.meridian.technique.fabric.world.TechniqueShoveScope.footing(target).legCapability() + "）");
                test.succeed();
            } finally {
                LAME.remove(target.getUUID());
            }
        });
    }

    /** 时机用例的对照组抬高这么多格，两组的式都够不着另一组。 */
    private static final int CONTROL_RISE = 8;

    private static void timing(GameTestHelper test, String id, int hit, double distance, double facing, boolean armed,
                               InteractionHand hand, String partnerId, boolean partnerArmed, int casterStart,
                               int partnerStart, boolean intercept, double punish) {
        // 时机：对手（另一个读了本书的人）正在出式，这一式在它的起手（截击）或收势（加重）里打中。
        // 伤害附属每一下都给受击硬直，看硬直分不出接没接；所以头顶另摆一组对照（同样两个人，对手不出式），
        // 截击看出手者收到的命中提示标了截击、对照那边不标；加重看这边掉的血比对照多出倍率的一半以上。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var other = StoryPlayer.join(test, UUID.randomUUID());
        var watcher = StoryPlayer.join(test, UUID.randomUUID());
        var idle = StoryPlayer.join(test, UUID.randomUUID());
        var player = fighter(test, actor, armed, hand);
        var partner = fighter(test, other, partnerArmed, InteractionHand.MAIN_HAND);
        var calm = fighter(test, watcher, armed, hand);
        var still = fighter(test, idle, partnerArmed, InteractionHand.MAIN_HAND);
        calm.teleportTo(calm.getX(), calm.getY() + CONTROL_RISE, calm.getZ());
        floor(test, calm);
        face(player, partner, distance, facing);
        face(calm, still, distance, facing);
        // 加重时对手先出手，它那一下打到施放者会打断施放者的起手；这条只测施放者打对手。
        spare(player);
        float[] health = {0, 0};
        // 两人按各自的起手刻出式：对手先或后起手，由用例算好，到位那一刻对手正好在窗口里。对照组的对手不出式。
        Runnable partnerCast = () -> {
            var result = cast(partner, partnerId);
            test.assertTrue(result.hasBinding(), "对手没起手 " + partnerId + " " + result);
        };
        if (partnerStart == 0) {
            partnerCast.run();
        } else {
            test.runAfterDelay(partnerStart, partnerCast);
        }
        Runnable casterCast = () -> {
            for (var caster : List.of(player, calm)) {
                var result = cast(caster, id);
                test.assertTrue(result.hasBinding(), "施放未受理 " + id + " " + result);
            }
        };
        if (casterStart == 0) {
            casterCast.run();
        } else {
            test.runAfterDelay(casterStart, casterCast);
        }
        test.runAfterDelay(casterStart + hit - 1, () -> {
            health[0] = partner.getHealth();
            health[1] = still.getHealth();
        });
        test.runAfterDelay(casterStart + hit, () -> {
            try (actor; other; watcher; idle) {
                TechniqueFabric.service().tick();
                float timed = health[0] - partner.getHealth();
                float plain = health[1] - still.getHealth();
                test.assertTrue(timed > 0, "这一下没打中对手，测不出时机 " + id + "（施放者硬直 "
                        + TechniqueFabric.service().staggerRemainingMillis(player.getUUID()) + " 毫秒，两人相距 "
                        + flat(player.position(), partner.position()) + "）");
                test.assertTrue(plain > 0, "对照那一下没打中，比不出时机 " + id);
                if (intercept) {
                    test.assertTrue(intercepted(actor, partner), "截击：在对手起手里打中，命中提示却没标截击 " + id);
                    test.assertTrue(!intercepted(watcher, still), "截击：对手没出式也标了截击 " + id);
                } else {
                    test.assertTrue(timed > plain * (1 + (punish - 1) / 2),
                            "加重：收势里打中掉了 " + timed + "，平常一下 " + plain + "，没加重 " + id);
                }
                test.succeed();
            }
        });
    }

    /** 接续用例里臂伤了的人；名单外的不报，监听只登记一次。臂的能力比同腿伤，低于站位的「站不稳」门槛。 */
    private static final java.util.Set<UUID> ARMLESS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static boolean listeningArms;
    /** 接续用例里先给对手的硬直、倒地、盾冷却：够撑到这一下打到。 */
    private static final long CONDITION_MILLIS = 4000;
    private static final int CONDITION_TICKS = 80;

    private static void listenArms() {
        // 名单里的人报臂伤，别人不报；只登记一次。
        if (!listeningArms) {
            listeningArms = true;
            dev.kizuna.meridian.technique.fabric.world.TechniqueExploitScope.ARM_CAPABILITY.register(entity ->
                    ARMLESS.contains(entity.getUUID()) ? java.util.OptionalDouble.of(LAME_LEGS) : java.util.OptionalDouble.empty());
        }
    }

    private static void condition(ServerPlayer target, String when) {
        // 把接续要的条件摆在对手身上：腿伤、臂伤由测试监听报；硬直、倒地直接给；破盾进盾的冷却；呼吸乱、眩晕、带状态直接挂。
        var service = TechniqueFabric.service();
        String[] parts = when.split(" ");
        switch (parts[0]) {
            case "EXPLOIT_LEG_HURT" -> LAME.add(target.getUUID());
            case "EXPLOIT_ARM_HURT" -> ARMLESS.add(target.getUUID());
            case "EXPLOIT_STAGGERED" -> service.stagger(target.getUUID(),
                    new dev.kizuna.meridian.technique.server.TechniqueService.Stagger(CONDITION_MILLIS, 0.5));
            case "EXPLOIT_DOWNED" -> service.stagger(target.getUUID(),
                    new dev.kizuna.meridian.technique.server.TechniqueService.Stagger(CONDITION_MILLIS, 0.5,
                            dev.kizuna.meridian.technique.server.TechniqueService.StaggerKind.DOWN));
            case "EXPLOIT_SHIELD_DOWN" -> target.getCooldowns().addCooldown(Items.SHIELD.getDefaultInstance(), CONDITION_TICKS);
            case "EXPLOIT_WINDED" -> afflict(target, "meridian_technique:winded", "");
            case "EXPLOIT_DAZED" -> afflict(target, "meridian_technique:dazed", "");
            case "EXPLOIT_HAS_STATUS" -> afflict(target, parts[1], parts.length > 2 ? parts[2] : "");
            default -> throw new IllegalArgumentException("不认得的接续条件 " + when);
        }
    }

    private static void afflict(ServerPlayer target, String status, String route) {
        // 照命中挂状态的那条路挂上；带路的是缠身伤势，挂在那一路。
        var builder = dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TargetStatus.newBuilder().setStatusId(status);
        if (!route.isEmpty()) {
            builder.setRoute(dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.InjuryRoute.valueOf(route));
        }
        dev.kizuna.meridian.technique.fabric.world.TechniqueAfflictions.apply(target, builder.build(), 1);
    }

    private static void exploit(GameTestHelper test, String id, int hit, double distance, double facing, boolean armed,
                                InteractionHand hand, String when, double dose, String group, boolean trip) {
        // 接续：两组人（对照组抬高，两组够不着），这边的对手身上先摆好 when 的条件，对照那边不摆；同一式各打一下。
        // 接续要在这边成立、对照那边不成立；写了加重的这边掉血多出倍率的一半以上，写了落点的这边落在那一组，写了绊倒的这边倒地。
        listenLame();
        listenArms();
        listenLandings();
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var other = StoryPlayer.join(test, UUID.randomUUID());
        var watcher = StoryPlayer.join(test, UUID.randomUUID());
        var idle = StoryPlayer.join(test, UUID.randomUUID());
        var player = fighter(test, actor, armed, hand);
        var target = fighter(test, other, false, InteractionHand.MAIN_HAND);
        var calm = fighter(test, watcher, armed, hand);
        var still = fighter(test, idle, false, InteractionHand.MAIN_HAND);
        calm.teleportTo(calm.getX(), calm.getY() + CONTROL_RISE, calm.getZ());
        floor(test, calm);
        face(player, target, distance, facing);
        face(calm, still, distance, facing);
        condition(target, when);
        if (trip) {
            // 绊倒只撂倒站不稳的人，和绊倒那条用例一样先让对手腿脚不稳。
            LAME.add(target.getUUID());
        }
        var held = java.util.concurrent.ConcurrentHashMap.<UUID>newKeySet();
        var listening = dev.kizuna.meridian.technique.fabric.world.TechniqueExploitScope.listen(
                (entity, written) -> held.add(entity.getUUID()));
        float[] health = {target.getHealth(), still.getHealth()};
        for (var caster : List.of(player, calm)) {
            var result = cast(caster, id);
            test.assertTrue(result.hasBinding(), "施放未受理 " + id + " " + result);
        }
        test.runAfterDelay(hit, () -> {
            try (actor; other; watcher; idle; listening) {
                TechniqueFabric.service().tick();
                float exploited = health[0] - target.getHealth();
                float plain = health[1] - still.getHealth();
                test.assertTrue(exploited > 0, "这一下没打中对手，测不出接续 " + id);
                test.assertTrue(plain > 0, "对照那一下没打中，比不出接续 " + id);
                test.assertTrue(held.contains(target.getUUID()), "接续：对手身上有 " + when + "，这一下接续却没成立 " + id);
                test.assertTrue(!held.contains(still.getUUID()), "接续：对照那边没有 " + when + " 也成立了 " + id);
                if (dose > 1) {
                    test.assertTrue(exploited > plain * (1 + (dose - 1) / 2),
                            "接续加重：这边掉了 " + exploited + "，对照 " + plain + "，没加重 " + id);
                }
                if (!group.isEmpty()) {
                    String landed = LANDINGS.get(target.getUUID());
                    test.assertTrue(group.equals(landed), "接续落点：落在 " + landed + "，接续写的是 " + group + " " + id);
                }
                if (trip) {
                    test.assertTrue(TechniqueFabric.service().staggerRemainingMillis(target.getUUID(),
                            dev.kizuna.meridian.technique.server.TechniqueService.StaggerKind.DOWN) > 0,
                            "接续绊倒：对手没倒地 " + id);
                }
                test.succeed();
            } finally {
                LAME.remove(target.getUUID());
                ARMLESS.remove(target.getUUID());
            }
        });
    }

    private static boolean intercepted(StoryPlayer seat, ServerPlayer target) {
        // 出手者收到的命中提示里，有没有打在这个人身上、标了截击的。
        return seat.packets()
                .filter(payload -> payload.type().equals(
                        dev.kizuna.meridian.technique.fabric.world.TechniqueHitFeel.CHANNEL.type()))
                .map(payload -> {
                    try {
                        return dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.HitFeel.parseFrom(
                                ((dev.kizuna.meridian.fabric.ProtobufChannel.Payload) payload).bytes());
                    } catch (com.google.protobuf.InvalidProtocolBufferException failure) {
                        throw new IllegalStateException("命中提示无法解码", failure);
                    }
                })
                .anyMatch(feel -> feel.getTargetEntityId() == target.getId() && feel.getIntercepted());
    }

    private static void side(GameTestHelper test, String id, int hit, double distance, double facing, InteractionHand hand) {
        // 兵器只在出招那只手上，两侧同样远各站一头牛：动作挥过去的那一侧挨一下，另一侧不挨。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        YunxiPracticeBody.practitioner(player);
        for (String volume : VOLUMES) {
            test.assertTrue(read(player, volume), "读不了 " + volume);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        player.setItemInHand(hand, new ItemStack(Items.IRON_SWORD));
        double reach = Math.min(1.6, distance - 0.4);
        double radians = Math.toRadians(facing);
        var near = enemy(test, player, Math.sin(radians) * reach, Math.cos(radians) * reach);
        var other = enemy(test, player, -Math.sin(radians) * reach, Math.cos(radians) * reach);
        var result = cast(player, id);
        test.assertTrue(result.hasBinding(), "施放未受理 " + id + " " + result);
        test.startSequence().thenExecuteAfter(hit, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                test.assertTrue(near.hits == 1, "动作那一侧的人没挨打 " + hand + " " + id);
                test.assertTrue(other.hits == 0, "伤到了另一侧的人 " + hand + " " + id);
            }
        }).thenSucceed();
    }

    private static boolean read(ServerPlayer player, String volume) {
        var hand = InteractionHand.MAIN_HAND;
        var scroll = new ItemStack(TechniqueScrollItems.scrolls().get(Identifier.parse(PREFIX + volume + "_scroll")));
        player.setItemInHand(hand, scroll);
        player.gameMode.useItem(player, player.level(), scroll, hand);
        boolean consumed = scroll.isEmpty();
        player.setItemInHand(hand, ItemStack.EMPTY);
        return consumed;
    }

    /** 试剑目标：right 为玩家右手一侧的格数（负数在左），forward 为身前的格数（负数在身后）。 */
    private static ObservedCow enemy(GameTestHelper test, ServerPlayer player, double right, double forward) {
        var cow = new ObservedCow(test.getLevel());
        var position = player.position().add(-right, 0, forward);
        cow.setPos(position.x, position.y, position.z);
        test.assertTrue(test.getLevel().addFreshEntity(cow), "试剑目标未生成");
        cow.setNoAi(true);
        cow.setNoGravity(true);
        return cow;
    }

    private static double lumen(ServerPlayer player) {
        var body = TechniqueFabric.service().observe(player.getUUID()).orElseThrow().body();
        return body.meridianStates().stream().flatMap(m -> m.lumenQi().entries().stream()).mapToDouble(Qi::amount).sum();
    }

    private static String lang(String locale) {
        var path = "/assets/meridian_story/lang/" + locale + ".json";
        try (var stream = TaijiCardGameTest.class.getResourceAsStream(path)) {
            if (stream == null) {
                return "";
            }
            var json = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            return json.has(REFUSAL_KEY) ? json.get(REFUSAL_KEY).getAsString() : "";
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(path, failure);
        }
    }
}
