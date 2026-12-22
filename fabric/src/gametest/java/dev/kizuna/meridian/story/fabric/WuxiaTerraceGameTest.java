package dev.kizuna.meridian.story.fabric;

import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.labels;
import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.replied;

import dev.kizuna.meridian.human.fabric.HumanGuardStamina;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.fabric.WuxiaGameTest.Visit;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaClimb;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaMatch;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.notables.fabric.Notables;
import dev.kizuna.meridian.notables.server.NotableMood;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.EndActiveRequest;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;

/**
 * 第二席姜照砚坐镇山洞外石坪：坐第三席的人走近石坪她就在场，只说一句便约；她不先出手，你挥一下、收一式，她抢一步出掌；
 * 接住这一掌再趁空打中她算一着反抢，三着占第二席，席次存档逐席记下。窗口以外打她她让开；一直举着守式会破防，
 * 破防以后她那一掌打实算输。越级的约不到。石坪一个世界一处：用到石坪的用例各占一批。
 */
public final class WuxiaTerraceGameTest {
    private static final int LIMIT = 1800;
    /** 一直举着守式直到破防：留足余量。 */
    private static final int BREAK_LIMIT = 3600;
    private static final String P = WuxiaRoad.PREFIX;
    private static final String TERRACE_WIN = "meridian_story_test:terrace_win";
    private static final String TERRACE_BREAK = "meridian_story_test:terrace_break";
    private static final String TERRACE_REFUSE = "meridian_story_test:terrace_refuse";
    private static final String TERRACE_GROWN = "meridian_story_test:terrace_grown";
    private static final String TERRACE_FALLEN = "meridian_story_test:terrace_fallen";
    private static final String TERRACE_SLAIN = "meridian_story_test:terrace_slain";
    private static final String TERRACE_RESTING = "meridian_story_test:terrace_resting";
    /** 车道接在白苇馆那些用例后面。 */
    private static final int LANE = 40;

    /** 逐人（任务书 V012-G 三）：坐镇的人没人看见时才在岗位上，挨打照人物反应。自成一批，岗位全服一处。 */
    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:terrace_cast")
    public void castTerraceMasterFightsBackWhenStruck(GameTestHelper test) {
        CastCheck.watch();
        var v = new Visit(test);
        arrive(v, 9).thenWaitUntil(() -> v.expect(master(v).filter(HumanoidVisitors::ready).isPresent(), "等姜照砚在岗位上"))
                .thenExecute(() -> {
                    var mob = jiang(v);
                    CastCheck.spawnedUnseen(test, mob, "姜照砚");
                    v.scene.move(mob.blockPosition().east());
                    v.person.player().lookAt(Anchor.EYES, mob.getEyePosition());
                    CastCheck.hit(test, v.person.player(), mob, StoryReactions.WARDEN, "姜照砚", () -> {
                        release(v);
                        v.person.close();
                        test.succeed();
                    });
                });
    }

    private static GameTestSequence arrive(Visit v, int lane) {
        // 钟东南那一格落在测试场景之外的区块里，假玩家不带实体更新的票：测试里把这一块强制载入（正式游戏里本人走近自会载入）。
        return v.arrive(LANE + lane).thenExecute(() -> {
            var level = v.person.player().level();
            var center = center(v);
            level.setChunkForced(center.getX() >> 4, center.getZ() >> 4, true /* forced */);
            WuxiaTerrace.assign(level, center);
        });
    }

    private static void release(Visit v) {
        var center = center(v);
        v.person.player().level().setChunkForced(center.getX() >> 4, center.getZ() >> 4, false /* forced */);
    }

    /** 测试里的石坪：钟东南，和老世界的退法同一处。 */
    private static BlockPos center(Visit v) {
        return v.scene.village.bell().relative(Direction.EAST, WuxiaTerrace.FALLBACK)
                .relative(Direction.SOUTH, WuxiaTerrace.FALLBACK);
    }

    private static Optional<Mob> master(Visit v) {
        return WuxiaTerrace.GROUND.actor(v.person.player().level());
    }

    private static Mob jiang(Visit v) {
        return master(v).orElseThrow();
    }

    private static void talk(Visit v) {
        var actor = jiang(v);
        var player = v.person.player();
        v.scene.move(actor.blockPosition().east());
        player.lookAt(Anchor.EYES, actor.getEyePosition());
        player.setShiftKeyDown(true /* sneaking */);
        UseEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, actor, null);
        player.setShiftKeyDown(false /* sneaking */);
    }

    /** 本人的主手挥一下：和客户端一样发挥手包，服务端照原版处理。 */
    private static void swing(Visit v) {
        v.person.player().connection.handleAnimate(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
    }

    /** 当面打她一下原版近战（先出手、再到挥手包，和客户端左键的次序一致）。 */
    private static void hit(Visit v) {
        var actor = jiang(v);
        var player = v.person.player();
        player.lookAt(Anchor.EYES, actor.getEyePosition());
        player.attack(actor);
        swing(v);
    }

    /** 面朝她起通用守式，返回宿主的回执原因（受理为空串）。 */
    private static String guard(Visit v) {
        var player = v.person.player();
        player.lookAt(Anchor.EYES, jiang(v).getEyePosition());
        var outcome = YunxiForms.cast(player, YunxiForms.GUARD);
        return outcome.hasBinding() ? "" : outcome.getReason();
    }

    private static boolean guarding(Visit v) {
        return TechniqueFabric.service().activeGuard(v.id).isPresent();
    }

    private static void lower(Visit v) {
        var service = TechniqueFabric.service();
        service.activeGuard(v.id).ifPresent(guard -> service.endActive(v.id,
                EndActiveRequest.newBuilder().setBodyId(guard.bodyId()).setCastId(guard.castId()).build()));
    }

    private static Optional<String> lastMatch(Visit v) {
        return Optional.ofNullable(v.journey().getMatchesMap().get(Master.JIANG_ZHAOYAN.key))
                .map(WuxiaMatch::getOutcome);
    }

    private static List<Integer> climbs(WuxiaJourney journey) {
        return journey.getLadder().getClimbsList().stream().map(WuxiaClimb::getSeat).toList();
    }

    private static String trail(Visit v) {
        return StoryChat.wuxia.terrace.trail(v.id).orElse("");
    }

    /** 坐第三席，走近石坪等她到场，交谈约下。 */
    private static GameTestSequence booked(Visit v, int lane, Path path) {
        return arrive(v, lane).thenExecute(() -> {
            v.meet(path);
            WuxiaFerryGameTest.seat(v, WuxiaRules.THIRD_SEAT);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近石坪她没到场 ")))
                .thenExecute(() -> {
                    talk(v);
                    v.expect(WuxiaHallGameTest.spoke(v, jiang(v), "terrace.terms").isPresent()
                            && replied(v.person, "terms.terrace"), "约她时她没应声");
                    var offer = v.latest();
                    v.expect(labels(offer).equals(List.of(P + "terrace_challenge", P + "later")),
                            "第三席没拿到约第二席的选项 " + labels(offer));
                    v.person.choose(offer, 0);
                    v.expect(replied(v.person, "terrace.agreed") && StoryChat.wuxia.terrace.active(v.id),
                            "点头以后没开场");
                    v.expect(WuxiaHallGameTest.spoke(v, jiang(v), "terrace.bout.begin").isPresent(), "开场没说等你先动");
                });
    }

    /** 起守式：宿主还在缓（刚收架）就下一刻再试，起上了为止。 */
    private static GameTestSequence raise(GameTestSequence sequence, Visit v, int round) {
        return sequence.thenWaitUntil(() -> v.expect(guard(v).isEmpty(), "第 " + round + " 回起不了守式"));
    }

    @GameTest(maxTicks = LIMIT, environment = TERRACE_WIN)
    public void secondSeatFallsToThreeCounterSteals(GameTestHelper test) {
        // 先直接打她：她让开，不算一着，但这一下也算出了手，她抢步出掌；接住以后趁空打中她算一着反抢，打中这一下又引她再抢；
        // 三着反抢占第二席，席次存档记下第二席是今天胜她坐上的；胜后旁白说往上那一席还没人应约。
        var v = new Visit(test);
        var sequence = raise(booked(v, 0, Path.SWORD).thenExecute(() -> {
            // 证钱先处置了：不然胜后旁白先指去证钱。
            StoryChat.wuxia.records.change(v.person.player(), (journey, day) -> WuxiaRules.settle(journey,
                    WuxiaRules.Fare.REFUND));
            v.scene.move(jiang(v).blockPosition().east(2));
            hit(v);
            v.expect(StoryChat.wuxia.terrace.touches(v.id).equals(Optional.of(0)), "没接她那一掌就打中也算了一着 "
                    + StoryChat.wuxia.terrace.touches(v.id) + " 经过 " + trail(v) + " 场次 " + lastMatch(v));
            v.expect(trail(v).contains("让开") && StoryChat.wuxia.terrace.poised(v.id), "出了手她没让开、也没要抢步 "
                    + trail(v));
        }), v, 1);
        for (int round = 1; round <= 3; round++) {
            int touches = round;
            // 接住以后收架；宿主收这一式还要缓几刻，缓过来之前出手打不出去：每刻打一下，打中算上为止。
            sequence = sequence.thenWaitUntil(() -> v.expect(StoryChat.wuxia.terrace.window(v.id), "第 " + touches
                    + " 回没接住她那一掌：经过 " + trail(v))).thenExecute(() -> {
                v.expect(replied(v.person, "terrace.caught"), "接住了没旁白");
                lower(v);
            }).thenWaitUntil(() -> {
                hit(v);
                v.expect(StoryChat.wuxia.terrace.touches(v.id).map(count -> count >= touches)
                        .orElse(v.journey().getSeat() == WuxiaRules.SECOND_SEAT),
                        "第 " + touches + " 着反抢没算：经过 " + trail(v));
            });
            if (touches < 3) {
                sequence = raise(sequence, v, touches + 1);
            }
        }
        sequence.thenWaitUntil(() -> v.expect(v.journey().getSeat() == WuxiaRules.SECOND_SEAT,
                "三着反抢没占第二席：经过 " + trail(v)))
                .thenExecute(() -> {
                    var journey = v.journey();
                    v.expect(lastMatch(v).equals(Optional.of(Outcome.WON.key)), "胜场没记下");
                    v.expect(!dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.busy(jiang(v)), "输了还追着应约人打");
                    v.expect(climbs(journey).equals(List.of(5, 4, 3, 2)), "席次存档 " + climbs(journey));
                    var second = journey.getLadder().getClimbs(3);
                    v.expect(second.getHolder().equals(Master.JIANG_ZHAOYAN.key) && !second.getReckoned(),
                            "第二席记的不是这一场 " + second);
                    var trail = trail(v);
                    v.expect(trail.indexOf("抢步") < trail.indexOf("接住") && trail.indexOf("接住") < trail.indexOf("反抢"),
                            "不是抢步、接住再反抢的 " + trail);
                    v.expect(WuxiaHallGameTest.spoke(v, jiang(v), "terrace.bout.won").isPresent(), "胜后她没认");
                    v.expect(StoryScrollChecks.count(v.person.player(), StoryScrolls.JIANG_ZHAOYAN) == 1
                            && journey.getGiftsList().contains(Master.JIANG_ZHAOYAN.key)
                            && WuxiaHallGameTest.spoke(v, jiang(v), "gift.jiang_zhaoyan.say").isPresent(),
                            "胜后她没给那一卷");
                    // 石坪是测试定的、没记钟：练武场照退法从石坪倒推回钟、再退到钟西南；她指过去，旁白也指过去。
                    var pointed = WuxiaHallGameTest.spoke(v, jiang(v), "terrace.next_seat");
                    v.expect(pointed.isPresent() && pointed.get().getString().contains("步"), "胜后她没指去练武场 " + pointed);
                    v.expect(replied(v.person, "next.river"), "第二席旁白没指去练武场");
                    var refusal = StoryChat.wuxia.terrace.open(v.person.player(), jiang(v));
                    v.expect(refusal.isPresent(), "占了第二席还能再约她");
                    release(v);
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = BREAK_LIMIT, environment = TERRACE_BREAK)
    public void heldGuardBreaksAndHerNextLungeLands(GameTestHelper test) {
        // 打法的负对照：不出手、一直举着守式，她不先动；手臂撑到破防，宿主禁守。这时挥一下，她抢步出掌，架子起不来，
        // 这一掌打实判输；不挪席，同日不再应约。
        var v = new Visit(test);
        booked(v, 1, Path.KIN).thenExecute(() -> {
            v.scene.move(jiang(v).blockPosition().east(2));
            v.expect(guard(v).isEmpty(), "起不了守式");
        }).thenWaitUntil(() -> v.expect(guarding(v), "守式没成架"))
                .thenWaitUntil(() -> v.expect(!guarding(v), "守式还举着"))
                .thenExecute(() -> {
                    v.expect(!trail(v).contains("抢步") && !StoryChat.wuxia.terrace.poised(v.id), "不动手她也先出了手 "
                            + trail(v));
                    v.expect(StoryChat.wuxia.terrace.active(v.id), "举着守式也收了场 " + trail(v));
                    String refused = guard(v);
                    v.expect(refused.equals(HumanGuardStamina.BROKEN), "撑到头没破防：" + refused);
                })
                // 破防那一刻宿主还在收这一式，挥手包会被拦下：下一刻再挥，直到她看见这一下。
                .thenWaitUntil(() -> {
                    swing(v);
                    v.expect(trail(v).contains("挥手"), "破防后挥手她没看见：经过 " + trail(v));
                })
                .thenWaitUntil(() -> v.expect(lastMatch(v).isPresent(), "破防后她没抢步收场：经过 " + trail(v)))
                .thenExecute(() -> {
                    v.expect(lastMatch(v).equals(Optional.of(Outcome.STRUCK.key)), "破防挨了一掌没判输 " + lastMatch(v));
                    var trail = trail(v);
                    v.expect(trail.contains("挥手") && trail.indexOf("抢步") < trail.indexOf("她打实"),
                            "不是挥手以后抢步打实的 " + trail);
                    v.expect(v.journey().getSeat() == WuxiaRules.THIRD_SEAT, "输了也挪了席");
                    v.expect(climbs(v.journey()).equals(List.of(5, 4, 3)), "输了也记进席次存档");
                    v.expect(WuxiaHallGameTest.spoke(v, jiang(v), "terrace.bout.struck").isPresent(), "输后她没说话");
                    var refusal = StoryChat.wuxia.terrace.open(v.person.player(), jiang(v));
                    v.expect(refusal.equals(Optional.of("terrace.tomorrow")), "同日又能约第二席 " + refusal);
                    release(v);
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = TERRACE_GROWN)
    public void theSecondSeatBoutTakesItsWindowFromTheKeepersGrowth(GameTestHelper test) {
        // 把这名应约人遇到的成长等级钉到远超上限：石坪上开场用的是表里最后一档，接住以后反抢的窗口更短。
        var v = new Visit(test);
        var cap = StorySeats.cap(Master.JIANG_ZHAOYAN);
        int base = SeatRules.defaults().tier(Master.JIANG_ZHAOYAN, 0).ticks(SeatRules.WINDOW);
        StorySeats.pin(v.id, 1_000);
        booked(v, 5, Path.SWORD).thenExecute(() -> {
            v.expect(cap.ticks(SeatRules.WINDOW) < base, "最后一档的窗口没有比第 0 档短 " + cap);
            var tier = StoryChat.wuxia.terrace.tier(v.id);
            v.expect(tier.equals(Optional.of(cap)), "这一场用的不是最后一档 " + tier);
            StorySeats.unpin(v.id);
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = TERRACE_REFUSE)
    public void fourthSeatCannotSkipToTheSecond(GameTestHelper test) {
        // 负对照：坐第四席的人越级来约，她摇头、不给约战的选项，绕过聊天直接约也被拒；都不开场。
        var v = new Visit(test);
        arrive(v, 2).thenExecute(() -> {
            v.meet(Path.DEBT);
            WuxiaFerryGameTest.seat(v, WuxiaRules.FOURTH_SEAT);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近石坪她没到场 ")))
                .thenExecute(() -> {
                    talk(v);
                    v.expect(WuxiaHallGameTest.spoke(v, jiang(v), "refuse.terrace.unseated").isPresent(),
                            "越级来约她没摇头");
                    v.expect(v.person.offers(WuxiaRoad.ACTION).stream()
                            .noneMatch(offer -> labels(offer).contains(P + "terrace_challenge")), "越级也给了约第二席的选项");
                    var skip = StoryChat.wuxia.terrace.open(v.person.player(), jiang(v));
                    v.expect(skip.equals(Optional.of("terrace.unseated")), "第四席直接约第二席没被拒 " + skip);
                    v.expect(!StoryChat.wuxia.terrace.active(v.id) && lastMatch(v).isEmpty(), "越级也开了场");
                    release(v);
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = TERRACE_RESTING)
    public void laidUpJiangTurnsTheBoutDown(GameTestHelper test) {
        // 养伤的席主不接比试（石坪这一处的最小验收，细的在白苇馆那条）：坐着第三席的人来约，她回绝一句、
        // 不给约战的选项，绕过聊天直接约也不开场。收场把她治好，不留给后面的用例。
        var v = new Visit(test);
        String notable = StoryNotables.key(Master.JIANG_ZHAOYAN.key);
        arrive(v, 6).thenExecute(() -> {
            v.meet(Path.DEBT);
            WuxiaFerryGameTest.seat(v, WuxiaRules.THIRD_SEAT);
            WuxiaGameTest.layUp(v, notable);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近石坪她没到场 ")))
                .thenExecute(() -> {
                    talk(v);
                    v.expect(WuxiaHallGameTest.spoke(v, jiang(v), "refuse.terrace.resting").isPresent(),
                            "她在养伤，来约她没回绝");
                    v.expect(WuxiaGameTest.wavedOff(jiang(v)), "回绝时她没摆手 " + jiang(v).entityTags());
                    v.expect(v.person.offers(WuxiaRoad.ACTION).stream()
                            .noneMatch(offer -> labels(offer).contains(P + "terrace_challenge")), "养伤也给了约第二席的选项");
                    var refusal = StoryChat.wuxia.terrace.open(v.person.player(), jiang(v));
                    v.expect(refusal.equals(Optional.of("terrace.resting")), "养伤时直接约没被回绝 " + refusal);
                    v.expect(!StoryChat.wuxia.terrace.active(v.id) && lastMatch(v).isEmpty(), "养伤也开了场");
                    WuxiaGameTest.mend(v, notable);
                    release(v);
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = TERRACE_FALLEN)
    public void killedSeatMasterStaysGoneUntilEveryoneLeaves(GameTestHelper test) {
        // 席主在场外被打死：人还在石坪附近时不原地再生；都走开再回来，她才回到岗位。
        var v = new Visit(test);
        var fallen = new java.util.UUID[1];
        arrive(v, 3).thenExecute(() -> {
            v.meet(Path.DEBT);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近石坪她没到场 ")))
                .thenExecute(() -> {
                    fallen[0] = jiang(v).getUUID();
                    jiang(v).kill(v.person.player().level());
                    // 不是玩家打死的：江湖人物的账上不给在场的人记结仇。
                    var account = Notables.relation(v.person.player().level().getServer(),
                            StoryNotables.key(Master.JIANG_ZHAOYAN.key), v.id).orElseThrow();
                    v.expect(!account.getGrudge() && account.getFavor() == 0, "没动手的人被记了仇 " + account);
                })
                .thenExecuteAfter(WuxiaSeat.SECOND * 4, () -> v.expect(master(v).isEmpty()
                        && v.person.player().level().getEntity(fallen[0]) == null, "席主被打死后原地再生"))
                .thenExecute(() -> v.scene.move(center(v).east((int) WuxiaSeat.ARRIVE + 16)))
                .thenExecuteAfter(WuxiaSeat.SECOND * 2, () -> v.scene.move(center(v).east(2)))
                .thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "都走开再回来她没回岗位")))
                .thenExecute(() -> {
                    release(v);
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = TERRACE_SLAIN)
    public void aSeatMasterSlainByAPlayerHoldsAGrudgeAgainstThatPlayer(GameTestHelper test) {
        // 席主在场外被这名玩家亲手打死：江湖人物的账上记这名玩家结仇、好感 −40，不算一场胜；她当天进养伤。
        var v = new Visit(test);
        String notable = StoryNotables.key(Master.JIANG_ZHAOYAN.key);
        arrive(v, 4).thenExecute(() -> {
            v.meet(Path.DEBT);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近石坪她没到场 ")))
                .thenExecute(() -> {
                    var player = v.person.player();
                    var before = Notables.relation(player.level().getServer(), notable, v.id).orElseThrow();
                    v.expect(!before.getGrudge() && before.getFavor() == 0, "还没动手账上就有事 " + before);
                    jiang(v).hurtServer(player.level(), player.damageSources().playerAttack(player), Float.MAX_VALUE);
                })
                .thenWaitUntil(() -> {
                    var server = v.person.player().level().getServer();
                    var account = Notables.relation(server, notable, v.id).orElseThrow();
                    v.expect(account.getGrudge() && account.getFavor() == -40, "亲手打死她，账上没记结仇 " + account);
                    v.expect(account.getPlayerWins() == 0, "打死被记成了胜场");
                    v.expect(Notables.mood(server, notable).orElseThrow() == NotableMood.RESTING, "被打死的当天她没有进养伤");
                })
                .thenExecute(() -> {
                    release(v);
                    v.person.close();
                }).thenSucceed();
    }
}
