package dev.kizuna.meridian.story.fabric;

import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.labels;
import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.replied;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.notables.fabric.Notables;
import dev.kizuna.meridian.notables.server.NotableMood;
import dev.kizuna.meridian.story.fabric.WuxiaGameTest.Visit;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaClimb;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaMatch;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * 第一席费听潮坐镇河湾练武场：坐第二席的人走近他就在场，说定连比两场再约；第一场见式，他的剑落实也不算输、不动席次；
 * 第二场他起手更远，化开（守式接住或错步躲开，都只认服务端的事实）以后打中他算一着，三着占榜首；第二场他一剑打实算输；
 * 两场之间离场算退出；越级的约不到。练武场一个世界一处：用到练武场的用例各占一批。
 */
public final class WuxiaRiverGameTest {
    private static final int LIMIT = 2400;
    private static final String P = WuxiaRoad.PREFIX;
    private static final String RIVER_WIN = "meridian_story_test:river_win";
    private static final String RIVER_STEP = "meridian_story_test:river_step";
    private static final String RIVER_STRUCK = "meridian_story_test:river_struck";
    private static final String RIVER_LEAVE = "meridian_story_test:river_leave";
    private static final String RIVER_REFUSE = "meridian_story_test:river_refuse";
    private static final String RIVER_GROWN = "meridian_story_test:river_grown";
    private static final String RIVER_RESTING = "meridian_story_test:river_resting";
    /** 车道接在石坪那些用例后面。 */
    private static final int LANE = 50;
    private static final String STEP = "meridian_story:side_step";
    /** 错步起手以后，宿主隔这么久才推步、记下起点。 */
    private static final int IMPULSE = 3;
    /**
     * 推步以后挪多远：测试里的假玩家没有客户端替它走这一步，照客户端的样子挪过去。错步本身推一格；撤步回撩的扇形加上剑长，
     * 一格横移有时还在扇形里（交付待定），测试挪远些，只验「错步在拍上、服务端记下有效闪避」这条路。
     */
    private static final double SIDESTEP = 2.5;

    /** 逐人（任务书 V012-G 三）：坐镇的人没人看见时才在岗位上，挨打照人物反应。自成一批，岗位全服一处。 */
    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:river_cast")
    public void castRiverSwordsmanFightsBackWhenStruck(GameTestHelper test) {
        CastCheck.watch();
        var v = new Visit(test);
        // 到钟前时面朝西，岗位正在眼前：照规矩有人看着他就不现身，先背过身去。
        arrive(v, 9).thenExecute(() -> v.scene.turnFrom(center(v)))
                .thenWaitUntil(() -> v.expect(master(v).filter(HumanoidVisitors::ready).isPresent(), "等费听潮在岗位上"))
                .thenExecute(() -> {
                    var mob = fei(v);
                    CastCheck.spawnedUnseen(test, mob, "费听潮");
                    v.scene.move(mob.blockPosition().east());
                    v.person.player().lookAt(Anchor.EYES, mob.getEyePosition());
                    CastCheck.hit(test, v.person.player(), mob, StoryReactions.DUELIST, "费听潮", () -> {
                        dismiss(v);
                        v.person.close();
                        test.succeed();
                    });
                });
    }

    private static GameTestSequence arrive(Visit v, int lane) {
        // 钟西南那一片落在测试场景之外的区块里，假玩家不带实体更新的票：测试里把练武场连同四周一圈区块强制载入，
        // 他退步、上前都不出载入的区块；测完不卸。
        return v.arrive(LANE + lane).thenExecute(() -> {
            var level = v.person.player().level();
            var center = center(v);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setChunkForced((center.getX() >> 4) + dx, (center.getZ() >> 4) + dz, true /* forced */);
                }
            }
            WuxiaRiver.assign(level, center);
        });
    }

    /** 测试里的练武场：钟西南，和老世界的退法同一处。 */
    private static BlockPos center(Visit v) {
        return v.scene.village.bell().relative(Direction.WEST, WuxiaRiver.FALLBACK)
                .relative(Direction.SOUTH, WuxiaRiver.FALLBACK);
    }

    /** 测完先请他走、隔两刻本人再下线，不让他带着没收完的一式留在强制载入的区块里。 */
    private static void dismiss(Visit v) {
        master(v).ifPresent(mob -> HumanoidVisitors.depart(v.person.player().level(), mob.getUUID()));
    }

    private static Optional<Mob> master(Visit v) {
        return WuxiaRiver.GROUND.actor(v.person.player().level());
    }

    private static Mob fei(Visit v) {
        return master(v).orElseThrow();
    }

    private static void talk(Visit v) {
        var actor = fei(v);
        var player = v.person.player();
        v.scene.move(actor.blockPosition().east());
        player.lookAt(Anchor.EYES, actor.getEyePosition());
        player.setShiftKeyDown(true /* sneaking */);
        UseEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, actor, null);
        player.setShiftKeyDown(false /* sneaking */);
    }

    private static void face(Visit v) {
        v.person.player().lookAt(Anchor.EYES, fei(v).getEyePosition());
    }

    private static void hit(Visit v) {
        face(v);
        v.person.player().attack(fei(v));
    }

    /** 错步：正式施放，宿主推步时记下起点；假玩家没有客户端替它走，推步以后照客户端的样子横挪过去。 */
    private static GameTestSequence sidestep(GameTestSequence sequence, Visit v, String when) {
        return sequence.thenExecute(() -> {
            face(v);
            var outcome = YunxiForms.cast(v.person.player(), STEP);
            v.expect(outcome.hasBinding(), when + "错步没受理 " + outcome.getReason());
        }).thenExecuteAfter(IMPULSE, () -> {
            var player = v.person.player();
            var side = fei(v).position().subtract(player.position()).multiply(1, 0, 1).normalize()
                    .cross(new Vec3(0, 1, 0)).scale(SIDESTEP);
            var to = player.position().add(side);
            player.teleportTo(to.x, to.y, to.z);
        });
    }

    /** 学会错步、握着剑（错步要握剑才出得了）。 */
    private static void armed(Visit v) {
        TechniqueFabric.service().learn(v.id, STEP);
        v.person.player().setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
    }

    private static Optional<String> lastMatch(Visit v) {
        return Optional.ofNullable(v.journey().getMatchesMap().get(Master.FEI_TINGCHAO.key))
                .map(WuxiaMatch::getOutcome);
    }

    private static List<Integer> climbs(WuxiaJourney journey) {
        return journey.getLadder().getClimbsList().stream().map(WuxiaClimb::getSeat).toList();
    }

    private static String trail(Visit v) {
        return StoryChat.wuxia.river.trail(v.id).orElse("");
    }

    private static boolean second(Visit v) {
        return StoryChat.wuxia.river.round(v.id).equals(Optional.of(WuxiaRiver.TRUE));
    }

    /** 坐第二席，证钱已退，走近练武场等他到场，交谈约下。 */
    private static GameTestSequence booked(Visit v, int lane, Path path) {
        return arrive(v, lane).thenExecute(() -> {
            v.meet(path);
            StoryChat.wuxia.records.change(v.person.player(), (journey, day) -> WuxiaRules.settle(journey,
                    WuxiaRules.Fare.REFUND));
            WuxiaFerryGameTest.seat(v, WuxiaRules.SECOND_SEAT);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近练武场他没到场")))
                .thenExecute(() -> {
                    v.expect(fei(v) instanceof RivalSwordsman && fei(v).getMainHandItem().is(Items.IRON_SWORD),
                            "到场的不是持剑的玩家体型来客");
                    talk(v);
                    v.expect(WuxiaHallGameTest.spoke(v, fei(v), "river.terms").isPresent()
                            && replied(v.person, "terms.river"), "约他时没说两场的规矩");
                    var offer = v.latest();
                    v.expect(labels(offer).equals(List.of(P + "river_challenge", P + "later")),
                            "第二席没拿到约榜首的选项 " + labels(offer));
                    v.person.choose(offer, 0);
                    v.expect(replied(v.person, "river.agreed") && StoryChat.wuxia.river.active(v.id), "点头以后没开场");
                    v.expect(WuxiaHallGameTest.spoke(v, fei(v), "river.bout.begin").isPresent(), "开场没说话");
                });
    }

    /** 第一场站着不动看他使完三式：他的剑落实也不收场、不动席次，见式完换第二场。 */
    private static GameTestSequence seen(GameTestSequence sequence, Visit v) {
        return sequence.thenWaitUntil(() -> v.expect(second(v), "第一场没换第二场：经过 " + trail(v)))
                .thenExecute(() -> {
                    var trail = trail(v);
                    v.expect(trail.contains("第1场第3式") && trail.contains("见式完"), "第一场没使完三式 " + trail);
                    v.expect(v.journey().getSeat() == WuxiaRules.SECOND_SEAT && lastMatch(v).isEmpty(),
                            "见式动了席次或收了场 " + lastMatch(v));
                    v.expect(WuxiaHallGameTest.spoke(v, fei(v), "river.seen").isPresent(), "换第二场没说话");
                });
    }

    @GameTest(maxTicks = LIMIT, environment = RIVER_WIN)
    public void topSeatFallsToThreeSidestepsOnTheBeat(GameTestHelper test) {
        // 第一场挨了剑也不算输；第二场先直接打他，他让开不算；之后每一式他出了式才错步，这一剑落空，功法服务把有效闪避
        // 记进本人身体，读到了才算化开，窗口里打中他算一着。三着占榜首，席次存档五席齐了；胜后旁白说鸣汀会还开不了。
        var v = new Visit(test);
        var sequence = seen(booked(v, 0, Path.SWORD).thenExecute(() -> armed(v)), v).thenExecute(() -> {
            hit(v);
            v.expect(StoryChat.wuxia.river.touches(v.id).equals(Optional.of(0)) && trail(v).contains("让开"),
                    "没化开就打中也算了一着 " + trail(v));
        });
        // 顿剑直刺两式都在拍上错步；撤步回撩那一式退开不接（它的扇形加剑长，测试里横挪的错步时有时无记成有效闪避，交付待定）。
        // 一组两着，第二组的第一式拿下第三着。
        int[] counted = new int[1];
        for (int form = 1; form <= 4; form++) {
            String cast = "第2场第" + (form == 4 ? 1 : form) + "式";
            int nth = form;
            var ready = sequence.thenWaitUntil(() -> v.expect(trail(v).split(cast, -1).length - 1 >= (nth == 4 ? 2 : 1),
                    "第二场" + cast + "他没出：经过 " + trail(v)));
            if (form == 2) {
                sequence = ready.thenExecute(() -> {
                    var player = v.person.player();
                    var away = player.position().subtract(fei(v).position()).multiply(1, 0, 1).normalize().scale(4);
                    var to = player.position().add(away);
                    player.teleportTo(to.x, to.y, to.z);
                });
                continue;
            }
            int touches = ++counted[0];
            sequence = sidestep(ready, v, cast)
                    .thenWaitUntil(() -> v.expect(StoryChat.wuxia.river.window(v.id) || touches == 3
                            && v.journey().getSeat() == WuxiaRules.FIRST_SEAT, cast + "错步没认成化开：经过 " + trail(v)))
                    .thenWaitUntil(() -> {
                        // 宿主收这一步还要缓几刻，缓过来之前打不出去：每刻打一下，打中算上为止。
                        if (StoryChat.wuxia.river.window(v.id)) {
                            hit(v);
                        }
                        v.expect(StoryChat.wuxia.river.touches(v.id).map(count -> count >= touches)
                                .orElse(v.journey().getSeat() == WuxiaRules.FIRST_SEAT), "第 " + touches
                                + " 着没算：经过 " + trail(v));
                    });
        }
        sequence.thenWaitUntil(() -> v.expect(v.journey().getSeat() == WuxiaRules.FIRST_SEAT,
                "三着没占榜首：经过 " + trail(v)))
                .thenExecute(() -> {
                    var journey = v.journey();
                    v.expect(lastMatch(v).equals(Optional.of(Outcome.WON.key)), "胜场没记下");
                    // 江湖人物的账：他败给这名玩家一场，服气的人好感 +5，当天进养伤。
                    var server = v.person.player().level().getServer();
                    String notable = StoryNotables.key(Master.FEI_TINGCHAO.key);
                    var account = Notables.relation(server, notable, v.id).orElseThrow();
                    v.expect(account.getPlayerWins() == 1 && account.getPlayerLosses() == 0 && account.getFavor() == 5,
                            "胜了榜首，他的账上没记对 " + account);
                    v.expect(Notables.mood(server, notable).orElseThrow() == NotableMood.RESTING, "败了以后他没有进养伤");
                    v.expect(climbs(journey).equals(List.of(5, 4, 3, 2, 1)), "席次存档 " + climbs(journey));
                    var first = journey.getLadder().getClimbs(4);
                    v.expect(first.getHolder().equals(Master.FEI_TINGCHAO.key) && !first.getReckoned(),
                            "榜首记的不是这一场 " + first);
                    var trail = trail(v);
                    v.expect(trail.indexOf("错步化开") > trail.indexOf("见式完")
                            && trail.indexOf("打中") > trail.indexOf("错步化开"), "不是第二场化开再打中的 " + trail);
                    v.expect(WuxiaHallGameTest.spoke(v, fei(v), "river.bout.won").isPresent(), "胜后他没认");
                    v.expect(StoryScrollChecks.count(v.person.player(), StoryScrolls.FEI_TINGCHAO) == 1
                            && WuxiaHallGameTest.spoke(v, fei(v), "gift.fei_tingchao.say").isPresent()
                            && !WuxiaGifts.owed(v.person.player(), v.journey(), Master.FEI_TINGCHAO), "胜后他没赠卷");
                    v.expect(replied(v.person, "next.top"), "榜首没说鸣汀会还开不了");
                    v.expect(StoryChat.wuxia.river.open(v.person.player(), fei(v)).isPresent(), "占了榜首还能再约他");
                    dismiss(v);
                }).thenExecuteAfter(2, v.person::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = RIVER_STEP)
    public void earlySidestepMeetsTheLaterBeat(GameTestHelper test) {
        // 打法的负对照：第二场他一上前就照第一场的拍子错步，起步早于他这一式起手，不算有效闪避；错步还在缓，他贴上来这一剑打实，
        // 判输。
        var v = new Visit(test);
        var sequence = seen(booked(v, 1, Path.KIN).thenExecute(() -> armed(v)), v)
                .thenWaitUntil(() -> v.expect(StoryChat.wuxia.river.advancing(v.id), "第二场他没上前"));
        sidestep(sequence, v, "早").thenWaitUntil(() -> v.expect(lastMatch(v).isPresent(), "躲早了没收场：经过 " + trail(v)))
                .thenExecute(() -> {
                    var trail = trail(v);
                    v.expect(lastMatch(v).equals(Optional.of(Outcome.STRUCK.key)),
                            "躲早了没判输 " + lastMatch(v) + " " + trail);
                    v.expect(!trail.contains("错步化开") && trail.indexOf("第2场第1式") < trail.indexOf("他打实"),
                            "躲早的那一步也算了化开 " + trail);
                    v.expect(v.journey().getSeat() == WuxiaRules.SECOND_SEAT, "输了也挪了席");
                    dismiss(v);
                }).thenExecuteAfter(2, v.person::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = RIVER_STRUCK)
    public void cleanHitInTheTrueBoutLoses(GameTestHelper test) {
        // 第二场站着不化开，他第一剑打实判输；不挪席，席次存档不多记，同日不再应约。
        var v = new Visit(test);
        seen(booked(v, 2, Path.DEBT), v)
                .thenWaitUntil(() -> v.expect(lastMatch(v).isPresent(), "第二场挨了剑没收场：经过 " + trail(v)))
                .thenExecute(() -> {
                    v.expect(lastMatch(v).equals(Optional.of(Outcome.STRUCK.key)), "打实没判输 " + lastMatch(v));
                    // 江湖人物的账：他胜了这名玩家一场，好感不动。
                    var account = Notables.relation(v.person.player().level().getServer(),
                            StoryNotables.key(Master.FEI_TINGCHAO.key), v.id).orElseThrow();
                    v.expect(account.getPlayerLosses() == 1 && account.getPlayerWins() == 0 && account.getFavor() == 0,
                            "输给榜首，他的账上没记对 " + account);
                    var trail = trail(v);
                    v.expect(trail.indexOf("他打实") > trail.indexOf("见式完"), "不是第二场打实的 " + trail);
                    v.expect(v.journey().getSeat() == WuxiaRules.SECOND_SEAT, "输了也挪了席");
                    v.expect(climbs(v.journey()).equals(List.of(5, 4, 3, 2)), "输了也记进席次存档");
                    v.expect(WuxiaHallGameTest.spoke(v, fei(v), "river.bout.struck").isPresent(), "输后他没说话");
                    var refusal = StoryChat.wuxia.river.open(v.person.player(), fei(v));
                    v.expect(refusal.equals(Optional.of("river.tomorrow")), "同日又能约榜首 " + refusal);
                    dismiss(v);
                }).thenExecuteAfter(2, v.person::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = RIVER_LEAVE)
    public void leavingBetweenBoutsWithdraws(GameTestHelper test) {
        // 两场之间离场：见式打完，换第二场的空当里走出练武场，算退出；不挪席，同日不再应约。
        var v = new Visit(test);
        seen(booked(v, 3, Path.SWORD), v).thenExecute(() -> v.scene.move(center(v).north(WuxiaRiver.ARENA + 4)))
                .thenWaitUntil(() -> v.expect(lastMatch(v).isPresent(), "离场没收场"))
                .thenExecute(() -> {
                    v.expect(lastMatch(v).equals(Optional.of(Outcome.LEFT.key)), "两场之间离场没算退出 " + lastMatch(v));
                    v.expect(v.journey().getSeat() == WuxiaRules.SECOND_SEAT, "退出也挪了席");
                    var refusal = StoryChat.wuxia.river.open(v.person.player(), fei(v));
                    v.expect(refusal.isPresent(), "退出以后同日又能约榜首");
                    dismiss(v);
                }).thenExecuteAfter(2, v.person::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = RIVER_GROWN)
    public void theTopSeatBoutTakesItsWindowFromTheKeepersGrowth(GameTestHelper test) {
        // 把这名应约人遇到的成长等级钉到远超上限：练武场上开场用的是表里最后一档，化开以后出手的窗口更短。
        var v = new Visit(test);
        var cap = StorySeats.cap(Master.FEI_TINGCHAO);
        int base = SeatRules.defaults().tier(Master.FEI_TINGCHAO, 0).ticks(SeatRules.WINDOW);
        StorySeats.pin(v.id, 1_000);
        booked(v, 5, Path.SWORD).thenExecute(() -> {
            v.expect(cap.ticks(SeatRules.WINDOW) < base, "最后一档的窗口没有比第 0 档短 " + cap);
            var tier = StoryChat.wuxia.river.tier(v.id);
            v.expect(tier.equals(Optional.of(cap)), "这一场用的不是最后一档 " + tier);
            StorySeats.unpin(v.id);
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = RIVER_REFUSE)
    public void thirdSeatCannotSkipToTheTop(GameTestHelper test) {
        // 负对照：坐第三席的人越级来约，他摇头、不给约战的选项，绕过聊天直接约也被拒；都不开场。
        var v = new Visit(test);
        arrive(v, 4).thenExecute(() -> {
            v.meet(Path.DEBT);
            WuxiaFerryGameTest.seat(v, WuxiaRules.THIRD_SEAT);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近练武场他没到场")))
                .thenExecute(() -> {
                    // 到场的他带着江湖人物账本：建档时两式都是四级，身上就是四级门槛。
                    var ledgerKey = Optional.of(StoryNotables.key(StoryNotables.FEI_TINGCHAO));
                    v.expect(Notables.embodied(fei(v)).equals(ledgerKey), "费听潮到场没带上账本");
                    long thrust = PracticeGameTest.experience(fei(v), WuxiaRiver.THRUST);
                    v.expect(thrust == 2_100, "费听潮的顿剑直刺应当是四级门槛 2100，实际 " + thrust);
                    talk(v);
                    v.expect(WuxiaHallGameTest.spoke(v, fei(v), "refuse.river.unseated").isPresent(), "越级来约他没摇头");
                    v.expect(v.person.offers(WuxiaRoad.ACTION).stream()
                            .noneMatch(offer -> labels(offer).contains(P + "river_challenge")), "越级也给了约榜首的选项");
                    var skip = StoryChat.wuxia.river.open(v.person.player(), fei(v));
                    v.expect(skip.equals(Optional.of("river.unseated")), "第三席直接约榜首没被拒 " + skip);
                    v.expect(!StoryChat.wuxia.river.active(v.id) && lastMatch(v).isEmpty(), "越级也开了场");
                    dismiss(v);
                }).thenExecuteAfter(2, v.person::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = RIVER_RESTING)
    public void laidUpFeiTurnsTheBoutDown(GameTestHelper test) {
        // 养伤的席主不接比试（练武场这一处的最小验收，细的在白苇馆那条）：坐着第二席的人来约，他回绝一句、
        // 不给约战的选项，绕过聊天直接约也不开场。收场把他治好，不留给后面的用例。
        var v = new Visit(test);
        String notable = StoryNotables.key(Master.FEI_TINGCHAO.key);
        arrive(v, 6).thenExecute(() -> {
            v.meet(Path.DEBT);
            StoryChat.wuxia.records.change(v.person.player(), (journey, day) -> WuxiaRules.settle(journey,
                    WuxiaRules.Fare.REFUND));
            WuxiaFerryGameTest.seat(v, WuxiaRules.SECOND_SEAT);
            WuxiaGameTest.layUp(v, notable);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近练武场他没到场")))
                .thenExecute(() -> {
                    talk(v);
                    v.expect(WuxiaHallGameTest.spoke(v, fei(v), "refuse.river.resting").isPresent(),
                            "他在养伤，来约他没回绝");
                    v.expect(WuxiaGameTest.wavedOff(fei(v)), "回绝时他没摆手 " + fei(v).entityTags());
                    v.expect(v.person.offers(WuxiaRoad.ACTION).stream()
                            .noneMatch(offer -> labels(offer).contains(P + "river_challenge")), "养伤也给了约榜首的选项");
                    var refusal = StoryChat.wuxia.river.open(v.person.player(), fei(v));
                    v.expect(refusal.equals(Optional.of("river.resting")), "养伤时直接约没被回绝 " + refusal);
                    v.expect(!StoryChat.wuxia.river.active(v.id) && lastMatch(v).isEmpty(), "养伤也开了场");
                    WuxiaGameTest.mend(v, notable);
                    dismiss(v);
                }).thenExecuteAfter(2, v.person::close).thenSucceed();
    }
}
