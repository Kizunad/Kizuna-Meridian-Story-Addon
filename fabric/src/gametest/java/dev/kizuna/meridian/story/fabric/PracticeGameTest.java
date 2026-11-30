package dev.kizuna.meridian.story.fabric;

import com.google.protobuf.Any;
import dev.kizuna.meridian.core.BodySnapshot;
import dev.kizuna.meridian.human.server.HumanStamina;
import dev.kizuna.meridian.human.fabric.YunxiWorkReceipts;
import dev.kizuna.meridian.protocol.pb.ActivityMessages.BodyActivity;
import dev.kizuna.meridian.story.fabric.YunxiGameTest.ObservedCow;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastOutcome;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.KnownTechnique;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.Quantity;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueProgress;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.Unit;
import dev.kizuna.meridian.technique.server.TechniqueHost;
import dev.kizuna.meridian.technique.server.TechniquePractice;
import dev.kizuna.meridian.technique.server.TechniqueState;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import static dev.kizuna.meridian.story.fabric.YunxiForms.*;

/**
 * 逐式五级落到云溪、寻隙上：同一把铁剑同一式，一级与五级的剂量、格中减伤和步法返还各有确定差值；
 * 经验只认服务端裁定的有效使用，一次施放至多一次，同场同对手至多五次；旧档熟练度只折一次；玩家与 NPC 同表。
 */
public final class PracticeGameTest {
    private static final int TIMEOUT = 120;
    private static final int LONG_TIMEOUT = 420;
    private static final int MASTER = 5;
    private static final int NOVICE = 1;
    /** 规划定下的数，照写成字面值：表若被改动，用例要红。 */
    private static final long PER_USE = 100;
    private static final long MASTER_EXPERIENCE = 4_200;
    private static final long OLD_SAVE_EXPERIENCE = 2_100;
    private static final int BOUT_LIMIT = 5;
    private static final double NOVICE_THRUST_DOSE = 5.1;
    private static final double MASTER_THRUST_DOSE = 6.222;
    private static final double OLD_SAVE_THRUST_DOSE = 5.916;
    private static final double NOVICE_SHARE = 0.3;
    private static final double MASTER_SHARE = 0.366;
    private static final double NOVICE_REFUND = 1;
    private static final double MASTER_REFUND = 1.22;
    /** 追风直刺起手 200 毫秒落剑，即第四刻。 */
    private static final int THRUST_HIT = 4;
    /** 看见对面直刺起手，下一刻才按错步。 */
    private static final int REACTION = 1;
    private static final int THRUST_END = 12;
    private static final int THRUST_COOLDOWN = 41;
    /** 错步第二刻横挪：直刺起手后一刻再按，第三刻已离开剑路，第四刻剑落空。 */
    private static final int STEP_TICK = 2;
    private static final int STEP_END = 14;
    private static final int STEP_COOLDOWN = 61;
    private static final int PARRY_END = WARMUP + HOLD + RECOVERY + 2;
    private static final int SETTLE = 2;
    private static final int USES = 6;
    private static final int FLOOR_FROM = 0;
    private static final int FLOOR_TO = 7;
    private static final int FACE_NORTH = 180;
    private static final double THRUST_ARM_JOULES = 3 * 20 * 0.20;
    private static final double STEP_JOULES = 20;
    private static final double STEP_SECONDS = 0.20;
    private static final double JOULES_PER_POINT = 3000;
    private static final double FRONT_DOSE = 1;
    private static final double HALF = 0.5;
    private static final double TARGET = 1.6;
    private static final double SIDE_REACH = 1;
    private static final double GROUND_LOSS = 1 - 0.546;
    private static final double NPC_OFFSET = -3;
    private static final double EPSILON = 0.0001;
    private static final BlockPos FEET = new BlockPos(3, 2, 3);

    @GameTest(maxTicks = TIMEOUT)
    public void noviceThrustDosesCatalogValueAndEarnsOnce(GameTestHelper test) {
        thrust(test, NOVICE, NOVICE_THRUST_DOSE, PER_USE);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void masterThrustDosesTwentyTwoPercentMore(GameTestHelper test) {
        thrust(test, MASTER, MASTER_THRUST_DOSE, MASTER_EXPERIENCE + PER_USE);
    }

    private static void thrust(GameTestHelper test, int level, double dose, long experience) {
        // 一刺打中正前方的牛：第四刻落剑，剂量是铁剑 6 点乘 0.85 再乘等级倍率；收势后经验入一次。
        var actor = practitioner(test, level);
        var player = actor.player();
        var cow = cow(test, player.position(), TARGET);
        accepted(test, cast(player, THRUST));
        test.startSequence()
                .thenExecuteAfter(THRUST_HIT - 1, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(cow.hits == 0, "第三刻提前落剑");
                })
                .thenExecuteAfter(1, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(cow.hits == 1, "第四刻没有落剑 " + cow.hits);
                    near(test, cow.damage, dose, "等级 " + level + " 的直刺剂量");
                })
                .thenExecuteAfter(THRUST_END, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(experience(player, THRUST) == experience,
                                "收势后经验 " + experience(player, THRUST) + " 应为 " + experience);
                    }
                })
                .thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void noviceParryPreventsThirtyPercent(GameTestHelper test) {
        parry(test, NOVICE, NOVICE_SHARE);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void masterParryPreventsThirtySixPointSixPercent(GameTestHelper test) {
        parry(test, MASTER, MASTER_SHARE);
    }

    private static void parry(GameTestHelper test, int level, double share) {
        // 成架时守参数里挡掉的份额乘等级倍率；一点正面来击按挡下剂量乘 3000 J 收格中费；收势后守式入一次经验。
        var actor = practitioner(test, level);
        var player = actor.player();
        var enemy = cow(test, player.position(), TARGET);
        long before = experience(player, PARRY);
        accepted(test, cast(player, PARRY));
        test.startSequence()
                .thenExecuteAfter(WARMUP, () -> {
                    var active = TechniqueFabric.service().activeGuard(player.getUUID());
                    test.assertTrue(active.isPresent(), "第八刻未成架");
                    var guard = active.orElseThrow().guard();
                    near(test, 1 - guard.getDamageMultiplier().getValue(), share, "等级 " + level + " 挡掉的份额");
                    var stamina = stamina(player);
                    incoming(player, enemy);
                    YunxiWorkReceipts.expectHitFee(test, player, stamina.cost(FRONT_DOSE * share * JOULES_PER_POINT));
                })
                .thenExecuteAfter(PARRY_END, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        long gained = experience(player, PARRY) - before;
                        test.assertTrue(gained == PER_USE, "格中后守式经验 " + gained);
                    }
                })
                .thenSucceed();
    }

    @GameTest(maxTicks = LONG_TIMEOUT)
    public void noviceDodgeReturnsFivePercentToNextStep(GameTestHelper test) {
        dodge(test, NOVICE, NOVICE_REFUND);
    }

    @GameTest(maxTicks = LONG_TIMEOUT)
    public void masterDodgeReturnsMoreToNextStep(GameTestHelper test) {
        dodge(test, MASTER, MASTER_REFUND);
    }

    private static void dodge(GameTestHelper test, int level, double refund) {
        // 对面先起直刺，看见起手后一刻才按错步；错步第二刻（全局第三刻）横移出剑路，直刺第四刻落剑落空：
        // 这一步得一次经验，并给下一次错步留下该步起手做功 20 J 的 5% 乘等级倍率；下一次错步起手照此少付。
        floor(test);
        var stepper = practitioner(test, level);
        var attacker = practitioner(test, NOVICE);
        var player = stepper.player();
        var foe = attacker.player();
        Vec3 origin = player.position();
        foe.snapTo(origin.x, origin.y, origin.z + TARGET, FACE_NORTH, 0);
        long before = experience(player, SIDE_STEP);
        accepted(test, cast(foe, THRUST));
        test.startSequence()
                .thenExecuteAfter(REACTION, () -> accepted(test, cast(player, SIDE_STEP)))
                .thenExecuteAfter(STEP_TICK, () -> {
                    TechniqueFabric.service().tick();
                    // 剑还没落，横移已经起了：这一刻有横向初速度。
                    near(test, player.getDeltaMovement().x, SIDE_REACH * GROUND_LOSS, "错步第二刻的横移初速度");
                    // 测试玩家没有客户端替他走位，按横移的落脚处挪过去。
                    player.snapTo(origin.x + SIDE_REACH, origin.y, origin.z, 0, 0);
                })
                .thenExecuteAfter(THRUST_HIT - REACTION - STEP_TICK, () -> TechniqueFabric.service().tick())
                .thenExecuteAfter(STEP_END, () -> {
                    TechniqueFabric.service().tick();
                    var progress = progress(player);
                    long gained = experience(player, SIDE_STEP) - before;
                    test.assertTrue(gained == PER_USE, "躲开直刺后错步经验增量 " + gained);
                    near(test, progress.getStepRefundJoules(), refund, "留给下一步的返还");
                    test.assertTrue(experience(foe, THRUST) == 0, "落空的直刺得了经验");
                })
                .thenExecuteAfter(STEP_COOLDOWN, () -> {
                    try (stepper; attacker) {
                        accepted(test, cast(player, SIDE_STEP));
                        var paid = startWork(test, player);
                        near(test, joules(paid), STEP_JOULES - refund, "返还后的错步起手做功");
                        double seconds = STEP_SECONDS * (1 - refund / STEP_JOULES);
                        boolean shortened = paid.getEffortsList().stream()
                                .allMatch(effort -> Math.abs(effort.getSeconds() - seconds) < EPSILON);
                        test.assertTrue(shortened, "返还没有按同一比例缩短各块腿肌的做功");
                        test.assertTrue(!progress(player).hasStepRefundJoules(), "返还用过一次仍留着");
                    }
                })
                .thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void whiffedThrustEarnsNothing(GameTestHelper test) {
        // 面前没人，这一刺挥空：收势后经验不变。
        var actor = practitioner(test, NOVICE);
        var player = actor.player();
        accepted(test, cast(player, THRUST));
        test.runAfterDelay(THRUST_END, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                test.assertTrue(experience(player, THRUST) == 0, "挥空得了经验");
                test.succeed();
            }
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void emptyParryEarnsNothing(GameTestHelper test) {
        // 架起来没有人打：守到期收势，经验不变。
        var actor = practitioner(test, NOVICE);
        var player = actor.player();
        accepted(test, cast(player, PARRY));
        test.runAfterDelay(PARRY_END, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                test.assertTrue(experience(player, PARRY) == 0, "空架得了经验");
                test.succeed();
            }
        });
    }

    @GameTest(maxTicks = LONG_TIMEOUT)
    public void walkingStepsEarnNothing(GameTestHelper test) {
        // 没有人出手时连走两步：都不算闪避，没有经验也没有返还。
        floor(test);
        var actor = practitioner(test, NOVICE);
        var player = actor.player();
        accepted(test, cast(player, SIDE_STEP));
        test.startSequence()
                .thenExecuteAfter(STEP_END + STEP_COOLDOWN, () -> accepted(test, cast(player, SIDE_STEP)))
                .thenExecuteAfter(STEP_END, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(experience(player, SIDE_STEP) == 0, "空走的错步得了经验");
                        test.assertTrue(!progress(player).hasStepRefundJoules(), "空走的错步留下了返还");
                    }
                })
                .thenSucceed();
    }

    @GameTest(maxTicks = USES * (THRUST_END + THRUST_COOLDOWN) + TIMEOUT)
    public void sixthThrustOnSameFoeInOneBoutEarnsNothing(GameTestHelper test) {
        // 同一场里六次直刺都打中同一头牛：只有前五次入经验。
        var actor = practitioner(test, NOVICE);
        var player = actor.player();
        var cow = cow(test, player.position(), TARGET);
        var sequence = test.startSequence();
        for (int use = 0; use < USES; use++) {
            sequence.thenExecute(() -> {
                cow.setHealth(cow.getMaxHealth());
                accepted(test, cast(player, THRUST));
            }).thenIdle(THRUST_END + THRUST_COOLDOWN);
        }
        sequence.thenExecute(() -> {
            try (actor) {
                TechniqueFabric.service().tick();
                test.assertTrue(cow.hits == USES, "六刺没有都打中 " + cow.hits);
                long earned = experience(player, THRUST);
                long expected = BOUT_LIMIT * PER_USE;
                test.assertTrue(earned == expected, "同场第六次也入了经验 " + earned);
            }
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void oldSaveProficiencyMapsToExperienceOnce(GameTestHelper test) {
        // 旧档只有熟练度 0.5：起手按 2100 经验的四级出剑，收势后写成显式经验 2200，不再从熟练度重算。
        var actor = practitioner(test, NOVICE);
        var player = actor.player();
        oldSave(player, THRUST, HALF);
        var cow = cow(test, player.position(), TARGET);
        accepted(test, cast(player, THRUST));
        double dose = OLD_SAVE_THRUST_DOSE;
        long migrated = OLD_SAVE_EXPERIENCE;
        test.startSequence()
                .thenExecuteAfter(THRUST_HIT, () -> {
                    TechniqueFabric.service().tick();
                    near(test, cow.damage, dose, "旧档四级的直刺剂量");
                })
                .thenExecuteAfter(THRUST_END, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        var known = known(player, THRUST);
                        long expected = migrated + PER_USE;
                        test.assertTrue(known.hasExperience() && known.getExperience() == expected,
                                "旧档折算后的经验 " + known.getExperience());
                    }
                })
                .thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void playerAndNpcThrustAlike(GameTestHelper test) {
        // 五级玩家和五级陈恪同时直刺各自面前的牛：同在第四刻落剑，剂量、起手做功一样，收势后各入一次经验。
        floor(test);
        var actor = practitioner(test, MASTER);
        var player = actor.player();
        var rival = npc(test, player, MASTER);
        var playerCow = cow(test, player.position(), TARGET);
        var rivalCow = cow(test, rival.position(), TARGET);
        double playerPaid = startDrop(test, player, THRUST);
        double rivalPaid = startDrop(test, rival, THRUST);
        double receipt = joules(startWork(test, player));
        double dose = MASTER_THRUST_DOSE;
        long expected = MASTER_EXPERIENCE + PER_USE;
        test.startSequence()
                .thenExecuteAfter(THRUST_HIT - 1, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(playerCow.hits == 0 && rivalCow.hits == 0, "第三刻有人提前落剑");
                })
                .thenExecuteAfter(1, () -> {
                    TechniqueFabric.service().tick();
                    near(test, playerCow.damage, dose, "玩家五级直刺剂量");
                    near(test, rivalCow.damage, dose, "陈恪五级直刺剂量");
                    near(test, receipt, THRUST_ARM_JOULES, "玩家直刺起手做功");
                    near(test, rivalPaid, playerPaid, "陈恪与玩家直刺起手耗费");
                })
                .thenExecuteAfter(THRUST_END, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        test.assertTrue(experience(player, THRUST) == expected, "玩家直刺经验");
                        test.assertTrue(experience(rival, THRUST) == expected, "陈恪直刺经验");
                    }
                })
                .thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void playerAndNpcSideStepAlike(GameTestHelper test) {
        // 五级玩家和五级陈恪同时错步：第一刻都不动，第二刻同一横向初速度，起手做功一样。
        floor(test);
        var actor = practitioner(test, MASTER);
        var player = actor.player();
        var rival = npc(test, player, MASTER);
        double playerPaid = startDrop(test, player, SIDE_STEP);
        double rivalPaid = startDrop(test, rival, SIDE_STEP);
        double receipt = joules(startWork(test, player));
        test.startSequence()
                .thenExecuteAfter(STEP_TICK - 1, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(player.getDeltaMovement().horizontalDistance() < EPSILON, "玩家第一刻提前横移");
                    test.assertTrue(rival.getDeltaMovement().horizontalDistance() < EPSILON, "陈恪第一刻提前横移");
                })
                .thenExecuteAfter(1, () -> {
                    try (actor) {
                        TechniqueFabric.service().tick();
                        near(test, player.getDeltaMovement().x, SIDE_REACH * GROUND_LOSS, "玩家横移初速度");
                        near(test, rival.getDeltaMovement().x, SIDE_REACH * GROUND_LOSS, "陈恪横移初速度");
                        near(test, receipt, STEP_JOULES, "玩家错步起手做功");
                        near(test, rivalPaid, playerPaid, "陈恪与玩家错步起手耗费");
                    }
                })
                .thenSucceed();
    }

    private static StoryPlayer practitioner(GameTestHelper test, int level) {
        // 读过上卷、口授了错步的凡人持铁剑，三式按档案给定的等级起步。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = actor.player();
        YunxiGameTest.prepare(test, player);
        TechniqueFabric.service().learn(player.getUUID(), SIDE_STEP);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        for (String form : List.of(THRUST, PARRY, SIDE_STEP)) {
            TechniqueFabric.service().setPractice(player.getUUID(), form, level);
        }
        return actor;
    }

    private static Mob npc(GameTestHelper test, ServerPlayer player, int level) {
        // 陈恪站在玩家西边三格、同样面朝南、悬空不落，学会直刺与错步并练到同一级。
        Vec3 spot = player.position().add(NPC_OFFSET, 0, 0);
        var feet = BlockPos.containing(spot);
        var arrived = RivalVisit.arrive(test.getLevel(), feet, RivalVisit.guest(player.getUUID()));
        test.assertTrue(arrived.isPresent(), "陈恪没有到场");
        var rival = arrived.orElseThrow();
        rival.setNoGravity(true /* noGravity */);
        rival.snapTo(spot.x, spot.y, spot.z, 0, 0);
        rival.setYHeadRot(0);
        rival.setYBodyRot(0);
        var service = TechniqueFabric.service();
        for (String form : List.of(THRUST, SIDE_STEP)) {
            service.learn(rival.getUUID(), form);
            service.setPractice(rival.getUUID(), form, level);
        }
        return rival;
    }

    private static CastOutcome cast(LivingEntity caster, String form) {
        // 玩家和 NPC 走同一个施放入口，身体身份取自各自的身体。
        var body = TechniqueFabric.service().observe(caster.getUUID()).orElseThrow().body();
        var reference = TechniqueReference.newBuilder()
                .setId(form)
                .setVersion(1)
                .build();
        var request = CastRequest.newBuilder()
                .setBodyId(body.id().value())
                .setTechnique(reference)
                .setCastId(UUID.randomUUID().toString())
                .build();
        return TechniqueFabric.service().cast(caster.getUUID(), request);
    }

    private static String accepted(GameTestHelper test, CastOutcome outcome) {
        test.assertTrue(outcome.hasBinding(), "施放未受理 " + outcome);
        return outcome.getCastId();
    }

    private static BodyActivity startWork(GameTestHelper test, ServerPlayer player) {
        // 刚受理的起手是玩家身体最近一笔带做功的回执，里面是这一次实付的各笔做功。
        var receipts = YunxiWorkReceipts.read(player);
        test.assertTrue(!receipts.isEmpty(), "玩家身体没有做功回执");
        return receipts.getLast().getExecuteActivity();
    }

    private static double startDrop(GameTestHelper test, LivingEntity caster, String form) {
        // 同一刻起手前后各量一次余力，差值就是起手实付；玩家与 NPC 用同一种量法。
        double before = HumanStamina.from(body(caster)).availableJoules();
        accepted(test, cast(caster, form));
        return before - HumanStamina.from(body(caster)).availableJoules();
    }

    private static BodySnapshot body(LivingEntity entity) {
        return TechniqueFabric.service().observe(entity.getUUID()).orElseThrow().body();
    }

    private static double joules(BodyActivity activity) {
        return activity.getEffortsList().stream().mapToDouble(effort -> effort.getWatts() * effort.getSeconds()).sum();
    }

    private static TechniqueProgress progress(LivingEntity entity) {
        return TechniqueState.read(body(entity));
    }

    private static KnownTechnique known(LivingEntity entity, String form) {
        return progress(entity).getKnownList().stream()
                .filter(known -> known.getTechnique().getId().equals(form))
                .findFirst()
                .orElseThrow();
    }

    static long experience(LivingEntity entity, String form) {
        return TechniquePractice.experience(known(entity, form));
    }

    private static void oldSave(ServerPlayer player, String form, double proficiency) {
        // 把学会记录改回旧档的样子：去掉经验字段，只留熟练度。
        var host = TechniqueFabric.service().statusHost(player.getUUID()).orElseThrow();
        var body = host.inspect().body();
        var progress = TechniqueState.read(body).toBuilder();
        for (int index = 0; index < progress.getKnownCount(); index++) {
            var known = progress.getKnown(index);
            if (known.getTechnique().getId().equals(form)) {
                var ratio = Quantity.newBuilder()
                        .setValue(proficiency)
                        .setUnit(Unit.RATIO)
                        .build();
                progress.setKnown(index, known.toBuilder().clearExperience().setProficiency(ratio).build());
            }
        }
        Any payload = TechniqueState.pack(progress.build());
        var activity = BodyActivity.newBuilder().putProgress(TechniqueState.KEY, payload).build();
        host.submit(new TechniqueHost.Submission(UUID.randomUUID().toString(), body.revision(), activity));
    }

    private static ObservedCow cow(GameTestHelper test, Vec3 from, double forward) {
        var cow = new ObservedCow(test.getLevel());
        Vec3 position = from.add(0, 0, forward);
        cow.setPos(position.x, position.y, position.z);
        test.assertTrue(test.getLevel().addFreshEntity(cow), "试剑目标未生成");
        cow.setNoAi(true /* noAi */);
        cow.setNoGravity(true /* noGravity */);
        return cow;
    }

    private static void floor(GameTestHelper test) {
        // 错步要查落脚，夹具自己铺一层地面。
        for (int x = FLOOR_FROM; x <= FLOOR_TO; x++) {
            for (int z = FLOOR_FROM; z <= FLOOR_TO; z++) {
                test.setBlock(new BlockPos(x, FEET.getY() - 1, z), Blocks.STONE);
            }
        }
    }

    private static HumanStamina stamina(ServerPlayer player) {
        return HumanStamina.from(body(player));
    }

    private static void near(GameTestHelper test, double actual, double expected, String name) {
        test.assertTrue(Math.abs(actual - expected) < EPSILON, name + " 实际 " + actual + " 应为 " + expected);
    }
}
