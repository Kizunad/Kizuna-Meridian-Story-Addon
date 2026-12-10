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
    public void taijiCloseSwordLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_CLOSE_SWORD, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiPointWayLandsOnTick13(GameTestHelper test) {
        strike(test, TAIJI_POINT_WAY, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiHornetLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_HORNET, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiDragonflyLandsOnTick17(GameTestHelper test) {
        strike(test, TAIJI_DRAGONFLY, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiCarpLeapLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_CARP_LEAP, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiSwallowLeftLandsOnTick15(GameTestHelper test) {
        strike(test, TAIJI_SWALLOW_LEFT, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiSwallowRightLandsOnTick13(GameTestHelper test) {
        strike(test, TAIJI_SWALLOW_RIGHT, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiSmallStarLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_SMALL_STAR, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiGreatStarLandsOnTick17(GameTestHelper test) {
        strike(test, TAIJI_GREAT_STAR, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiWhirlwindLandsOnTick15(GameTestHelper test) {
        strike(test, TAIJI_WHIRLWIND, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiBeesToWoodLandsOnTick16(GameTestHelper test) {
        strike(test, TAIJI_BEES_TO_WOOD, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiPhoenixLandsOnTick15(GameTestHelper test) {
        strike(test, TAIJI_PHOENIX, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiDragonTailLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_DRAGON_TAIL, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiLotusWindLandsOnTick14(GameTestHelper test) {
        strike(test, TAIJI_LOTUS_WIND, InteractionHand.MAIN_HAND);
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
    public void taijiCraneWingsLandsOnTick11(GameTestHelper test) {
        strike(test, TAIJI_CRANE_WINGS, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiFenceStepLandsOnTick11(GameTestHelper test) {
        strike(test, TAIJI_FENCE_STEP, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiGooseShotLandsOnTick11(GameTestHelper test) {
        strike(test, TAIJI_GOOSE_SHOT, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiApeFruitLandsOnTick15(GameTestHelper test) {
        strike(test, TAIJI_APE_FRUIT, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiShuttleLandsOnTick14(GameTestHelper test) {
        strike(test, TAIJI_SHUTTLE, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiTigerTailLandsOnTick11(GameTestHelper test) {
        strike(test, TAIJI_TIGER_TAIL, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiCatPounceLandsOnTick17(GameTestHelper test) {
        strike(test, TAIJI_CAT_POUNCE, InteractionHand.OFF_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiSwallowNestLandsOnTick13(GameTestHelper test) {
        strike(test, TAIJI_SWALLOW_NEST, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiCoilPillarLandsOnTick16(GameTestHelper test) {
        strike(test, TAIJI_COIL_PILLAR, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiLiftWayLandsOnTick13(GameTestHelper test) {
        strike(test, TAIJI_LIFT_WAY, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiPlumWindLandsOnTick15(GameTestHelper test) {
        strike(test, TAIJI_PLUM_WIND, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiIvoryTabletLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_IVORY_TABLET, InteractionHand.MAIN_HAND);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void taijiReturnOriginLandsOnTick12(GameTestHelper test) {
        strike(test, TAIJI_RETURN_ORIGIN, InteractionHand.MAIN_HAND);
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
