package dev.kizuna.meridian.story.fabric;

// 第②批（TWIST-WIRING）：手写书（苇间剑谱、寻隙剑谱、云溪剑谱上下卷）式效果的逐式用例，手写，不走式卡生成器。
// 公共帮手（出招的人、落点、站位、时机、接续）照抄式卡生成的用例（TaijiCardGameTest），判据一样；
// 另加三个本批才有的：跃进（施放者自己上步）、守式架住推开、瞬格窗口。

import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.story.fabric.YunxiGameTest.ObservedCow;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import dev.kizuna.meridian.technique.fabric.world.TechniqueGuardReactions;
import dev.kizuna.meridian.technique.fabric.world.TechniqueSettleFeel;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TargetStatus;
import java.util.List;
import java.util.OptionalDouble;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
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
 * 手写书 24 式的式效果（站位、时机、落点、接续、守式还手）逐式各一条：真出这一式，核结算真的发生。
 * 数据由 handoff/twist-wiring/apply_batch2.py 写进 weijian、xunxi、yunxi_lower、technique_catalog 四个目录。
 */
public final class HandbookSettleGameTest {
    private static final String PREFIX = "meridian_story:";
    private static final int TIMEOUT = 90;
    /** 出招的人把四部书都读了：云溪上卷由 YunxiGameTest.prepare 先读，这里补苇间三卷、寻隙全卷和云溪下卷。 */
    private static final List<String> VOLUMES = List.of("weijian_upper", "weijian_middle", "weijian_lower",
            "xunxi_full", "yunxi_lower");
    private static final InteractionHand MAIN = InteractionHand.MAIN_HAND;
    /** 当对手的式：截击要它在起手里（点水破萍起手 17 刻），加重要它在收势里。 */
    private static final String LONG_WARMUP = PREFIX + "duckweed_point";
    /** 跃波进刺：牛站在出手够不着的远处，跃进约 1.5 格以后才够得着。 */
    private static final double LUNGE_START = 3.5;
    private static final double LUNGE_CLOSED = 0.6;
    /** 式卡写的推步最远 1.5 格；空地上站得住，客户端会走满。 */
    private static final double LUNGE_STEP = 1.5;
    /** 每刻水平速度超过这个才算推出去了（式卡 6 格每秒，每刻 0.3 格）。 */
    private static final double LUNGE_PUSH = 0.05;
    /** 推步方向和指向对手的方向夹角余弦的下限。 */
    private static final double LUNGE_AIM = 0.9;
    /** 守式：起手 8 刻成架（同 WeijianGameTest、YunxiForms）；瞬格窗口 150 毫秒，成架 4 刻（200 毫秒）后再挡就在窗口外。 */
    private static final int GUARD_SET = 8;
    private static final int PARRY_LATE = 4;
    private static final double REACH = 1.6;

    // ---- 苇间剑谱 ----

    @GameTest(maxTicks = TIMEOUT)
    public void reedThrustSettlesIntercept(GameTestHelper test) {
        // 截击：对手起手时打中，它那一式被打断、响截击声。
        timing(test, PREFIX + "reed_thrust", 12, 2.9, 0, true, MAIN, LONG_WARMUP, true, 0, 0, true, 1);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void waveLungeStepsInBeforeTheThrust(GameTestHelper test) {
        // 跃进：施放者自己上步，够到原本够不着的对手。
        lunge(test, PREFIX + "wave_lunge", 12);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void duckweedPointLandsOnLegs(GameTestHelper test) {
        // 落点：平视打中落在腿上。
        lands(test, PREFIX + "duckweed_point", 17, 2.6, 0, true, MAIN, "legs");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void reedProbeSettlesPunish(GameTestHelper test) {
        // 对手出搅浪带剑：11 刻出手、收势到 17 刻，16 刻这一下正在它的收势里。
        timing(test, PREFIX + "reed_probe", 16, 2.7, 0, true, MAIN, PREFIX + "wave_draw", true, 0, 0, false, 1.5);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void rootStabLandsOnLegs(GameTestHelper test) {
        // 落点：平视打中落在腿上。
        lands(test, PREFIX + "root_stab", 17, 2.5, 0, true, MAIN, "legs");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void rootStabSettlesExploit(GameTestHelper test) {
        // 接续：对手带着那种状态时，这一下的后果真的发生。
        exploit(test, PREFIX + "root_stab", 17, 2.5, 0, true, MAIN, "EXPLOIT_LEG_HURT", 1, "", true);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void levelOfferLandsOnTorso(GameTestHelper test) {
        // 落点：平视打中落在躯干。
        lands(test, PREFIX + "level_offer", 15, 3.1, 0, true, MAIN, "torso");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void reedCleaveLandsOnArms(GameTestHelper test) {
        // 落点：平视打中落在臂上。
        lands(test, PREFIX + "reed_cleave", 15, 2.6, 0, true, MAIN, "arms");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void leafLiftSettlesExploit(GameTestHelper test) {
        // 接续：对手带着那种状态时，这一下的后果真的发生。
        exploit(test, PREFIX + "leaf_lift", 14, 2.6, 0, true, MAIN, "EXPLOIT_ARM_HURT", 1, "", false);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void waterSkimLandsOnLegs(GameTestHelper test) {
        // 落点：平视打中落在腿上。
        lands(test, PREFIX + "water_skim", 15, 2.4, 0, true, MAIN, "legs");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void windSweepSettlesShovePush(GameTestHelper test) {
        // 逼退：打中以后对手被推开。
        shove(test, PREFIX + "wind_sweep", 15, 2.4, 0, true, MAIN, "SHOVE_PUSH");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void tailCutSettlesIntercept(GameTestHelper test) {
        // 截击：对手起手时打中，它那一式被打断、响截击声。
        timing(test, PREFIX + "tail_cut", 12, 2.2, 180, true, MAIN, LONG_WARMUP, true, 0, 0, true, 1);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void shuttleWipeSettlesShoveSwap(GameTestHelper test) {
        // 换位：打中以后两人对调站位。
        shove(test, PREFIX + "shuttle_wipe", 14, 2.6, 0, true, MAIN, "SHOVE_SWAP");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void boatGuardPushesTheAttackerBack(GameTestHelper test) {
        // 架住推开：成架时正面挨一下，来人被推开、响逼退声。
        guardPush(test, PREFIX + "boat_guard");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void waveDrawSettlesShovePull(GameTestHelper test) {
        // 拉近：打中以后对手被拉到身前。
        shove(test, PREFIX + "wave_draw", 11, 2.3, 0, true, MAIN, "SHOVE_PULL");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void polePointSettlesPunish(GameTestHelper test) {
        // 对手出月弧轻撩：4 刻出手、收势到 12 刻，11 刻这一下正在它的收势里。
        timing(test, PREFIX + "pole_point", 11, 2.6, 0, true, MAIN, PREFIX + "moon_lift", true, 0, 0, false, 1.5);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void turnPointLandsOnTorso(GameTestHelper test) {
        // 落点：平视打中落在躯干。
        lands(test, PREFIX + "turn_point", 13, 2.2, 180, true, MAIN, "torso");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void postCoilSettlesExploit(GameTestHelper test) {
        // 接续：对手带着那种状态时，这一下的后果真的发生。
        exploit(test, PREFIX + "post_coil", 16, 2.2, 0, true, MAIN, "EXPLOIT_STAGGERED", 1, "", false);
    }

    // ---- 寻隙剑谱 ----

    @GameTest(maxTicks = TIMEOUT)
    public void heldThrustSettlesIntercept(GameTestHelper test) {
        // 0 刻那一下只钉住人不伤人，10 刻的真刺落在对手起手里。
        timing(test, PREFIX + "held_thrust", 10, 2.4, 0, true, MAIN, LONG_WARMUP, true, 0, 0, true, 1);
    }

    // ---- 云溪剑谱 ----

    @GameTest(maxTicks = TIMEOUT)
    public void windThrustSettlesIntercept(GameTestHelper test) {
        // 截击：对手起手时打中，它那一式被打断、响截击声。
        timing(test, PREFIX + "wind_thrust", 4, 2.9, 0, true, MAIN, LONG_WARMUP, true, 0, 0, true, 1);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void flashParryStaggersOnlyInsideTheWindow(GameTestHelper test) {
        // 瞬格：窗口内架住来人僵住，窗口外架住不僵。
        parry(test, PREFIX + "flash_parry");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void cloudCleaverSettlesPunish(GameTestHelper test) {
        // 对手出月弧轻撩：4 刻出手、收势到 12 刻，9 刻这一劈正在它的收势里。
        timing(test, PREFIX + "cloud_cleaver", 9, 2.4, 0, true, MAIN, PREFIX + "moon_lift", true, 0, 0, false, 1.5);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void shadowReturnSettlesShoveSwap(GameTestHelper test) {
        // 换位：打中以后两人对调站位。
        shove(test, PREFIX + "shadow_return", 7, 2.2, 180, true, MAIN, "SHOVE_SWAP");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void twinPearlsSettlesExploit(GameTestHelper test) {
        // 两剑都加重：核第一剑（6 刻）。第二剑时对照那边也挨了第一剑的受击硬直，两边都成立，比不出来。
        exploit(test, PREFIX + "twin_pearls", 6, 2.3, 0, true, MAIN, "EXPLOIT_STAGGERED", 1.5, "", false);
    }

    // ---- 本批新加的三个帮手 ----

    private static void lunge(GameTestHelper test, String id, int hit) {
        // 跃进：牛站在远处，施放者起手里自己朝它蹬出去，到位那一刻离它近了、刺中了。
        // 假玩家没有客户端替它走：看到推步的初速度朝着牛，就照客户端的样子把人挪过去（同 WuxiaRiverGameTest 的错步）。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = fighter(test, actor, true, MAIN);
        var target = enemy(test, player, 0, LUNGE_START);
        double before = flat(player.position(), target.position());
        var result = cast(player, id);
        test.assertTrue(result.hasBinding(), "施放未受理 " + id + " " + result);
        boolean[] stepped = {false};
        for (int tick = 1; tick < hit; tick++) {
            test.runAfterDelay(tick, () -> {
                if (stepped[0]) {
                    return;
                }
                Vec3 push = player.getDeltaMovement().multiply(1, 0, 1);
                if (push.length() < LUNGE_PUSH) {
                    return;
                }
                stepped[0] = true;
                Vec3 toward = target.position().subtract(player.position()).multiply(1, 0, 1).normalize();
                test.assertTrue(push.normalize().dot(toward) > LUNGE_AIM,
                        "跃进：推步没朝着对手 " + push + " " + id);
                Vec3 to = player.position().add(toward.scale(LUNGE_STEP));
                player.teleportTo(to.x, to.y, to.z);
            });
        }
        test.runAfterDelay(hit, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                test.assertTrue(stepped[0], "跃进：起手里没有推步 " + id);
                double after = flat(player.position(), target.position());
                test.assertTrue(before - after > LUNGE_CLOSED,
                        "跃进：施放者没朝对手跃近 " + before + " → " + after + " " + id);
                test.assertTrue(target.hits == 1, "跃进以后这一刺没中 " + target.hits + " " + id);
                test.succeed();
            }
        });
    }

    private static void guardPush(GameTestHelper test, String id) {
        // 守式架住推开：成架那一刻正面来一下，挡住以后来人被往外推、响一声逼退。
        var actor = StoryPlayer.join(test, UUID.randomUUID());
        var player = fighter(test, actor, true, MAIN);
        var enemy = enemy(test, player, 0, REACH);
        var result = cast(player, id);
        test.assertTrue(result.hasBinding(), "施放未受理 " + id + " " + result);
        test.runAfterDelay(GUARD_SET, () -> {
            try (actor) {
                TechniqueFabric.service().tick();
                test.assertTrue(TechniqueFabric.service().activeGuard(player.getUUID()).isPresent(), "第八刻未成架 " + id);
                List<String> heard = heard(() -> {
                    incoming(player, enemy);
                    TechniqueGuardReactions.flush();
                });
                var away = enemy.position().subtract(player.position());
                var velocity = enemy.getDeltaMovement();
                test.assertTrue(velocity.x * away.x + velocity.z * away.z > 0, "架住以后来人没被往外推 " + velocity + " " + id);
                test.assertTrue(heard.contains("push"), "架住推开没响逼退 " + heard + " " + id);
                test.succeed();
            }
        });
    }

    private static void parry(GameTestHelper test, String id) {
        // 瞬格：两人各起同一个守式，一个成架当刻就挡住来人，一个成架 200 毫秒后才挡住（窗口 150 毫秒外）。
        // 窗口内那边来人进受击硬直、响瞬格声；窗口外那边来人不僵、不响。来人用读了书的人，才挨得上硬直。
        var quickSeat = StoryPlayer.join(test, UUID.randomUUID());
        var quickFoe = StoryPlayer.join(test, UUID.randomUUID());
        var lateSeat = StoryPlayer.join(test, UUID.randomUUID());
        var lateFoe = StoryPlayer.join(test, UUID.randomUUID());
        var quick = fighter(test, quickSeat, true, MAIN);
        var quickAttacker = fighter(test, quickFoe, false, MAIN);
        var late = fighter(test, lateSeat, true, MAIN);
        var lateAttacker = fighter(test, lateFoe, false, MAIN);
        late.teleportTo(late.getX(), late.getY() + CONTROL_RISE, late.getZ());
        floor(test, late);
        face(quick, quickAttacker, REACH + 0.4, 0);
        face(late, lateAttacker, REACH + 0.4, 0);
        for (var guarder : List.of(quick, late)) {
            var result = cast(guarder, id);
            test.assertTrue(result.hasBinding(), "施放未受理 " + id + " " + result);
        }
        List<String> heard = new CopyOnWriteArrayList<>();
        test.startSequence()
                .thenExecuteAfter(GUARD_SET, () -> {
                    TechniqueFabric.service().tick();
                    heard.addAll(heard(() -> {
                        incoming(quick, quickAttacker);
                        TechniqueGuardReactions.flush();
                    }));
                })
                .thenExecuteAfter(PARRY_LATE, () -> {
                    TechniqueFabric.service().tick();
                    test.assertTrue(TechniqueFabric.service().activeGuard(late.getUUID()).isPresent(),
                            "窗口外那边已经收势，测不出 " + id);
                    heard.addAll(heard(() -> {
                        incoming(late, lateAttacker);
                        TechniqueGuardReactions.flush();
                    }));
                })
                .thenExecute(() -> {
                    try (quickSeat; quickFoe; lateSeat; lateFoe) {
                        var service = TechniqueFabric.service();
                        test.assertTrue(service.staggerRemainingMillis(quickAttacker.getUUID()) > 0,
                                "瞬格：成架当刻挡住，来人没僵住 " + id);
                        test.assertTrue(service.staggerRemainingMillis(lateAttacker.getUUID()) == 0,
                                "瞬格：窗口外挡住也僵住了来人 " + id);
                        test.assertTrue(heard.stream().filter("parry"::equals).count() == 1, "瞬格该只响一声 " + heard);
                    }
                }).thenSucceed();
    }

    private static List<String> heard(Runnable settle) {
        // 只在这一段里听结算音。
        List<String> heard = new CopyOnWriteArrayList<>();
        try (TechniqueSettleFeel.Listening listening = TechniqueSettleFeel.listen((name, at) -> heard.add(name))) {
            settle.run();
        }
        return heard;
    }

    // ---- 以下照抄式卡生成的用例（TaijiCardGameTest）的公共帮手 ----

    private static ServerPlayer fighter(GameTestHelper test, StoryPlayer actor, boolean armed, InteractionHand hand) {
        // 练过身子、读了四部书的出招人；armed 时手里一把铁剑。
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
                test.getLevel().setBlockAndUpdate(below.offset(x, 0, z), Blocks.STONE.defaultBlockState());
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
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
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
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(SHOVE_TARGET_HP);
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
                    LAME.contains(entity.getUUID()) ? OptionalDouble.of(LAME_LEGS) : OptionalDouble.empty());
        }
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
                    ARMLESS.contains(entity.getUUID()) ? OptionalDouble.of(LAME_LEGS) : OptionalDouble.empty());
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
            case "EXPLOIT_SHIELD_DOWN" ->
                    target.getCooldowns().addCooldown(Items.SHIELD.getDefaultInstance(), CONDITION_TICKS);
            case "EXPLOIT_WINDED" -> afflict(target, "meridian_technique:winded", "");
            case "EXPLOIT_DAZED" -> afflict(target, "meridian_technique:dazed", "");
            case "EXPLOIT_HAS_STATUS" -> afflict(target, parts[1], parts.length > 2 ? parts[2] : "");
            default -> throw new IllegalArgumentException("不认得的接续条件 " + when);
        }
    }

    private static void afflict(ServerPlayer target, String status, String route) {
        // 照命中挂状态的那条路挂上；带路的是缠身伤势，挂在那一路。
        var builder = TargetStatus.newBuilder().setStatusId(status);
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

    private static boolean read(ServerPlayer player, String volume) {
        // 照玩家的路读一卷：卷轴拿在手上右键，读完手里清空。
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
        // 一头记挨打次数的牛，站在出招人前方 forward、右侧 right 处。
        var cow = new ObservedCow(test.getLevel());
        var position = player.position().add(-right, 0, forward);
        cow.setPos(position.x, position.y, position.z);
        test.assertTrue(test.getLevel().addFreshEntity(cow), "试剑目标未生成");
        cow.setNoAi(true);
        cow.setNoGravity(true);
        return cow;
    }
}
