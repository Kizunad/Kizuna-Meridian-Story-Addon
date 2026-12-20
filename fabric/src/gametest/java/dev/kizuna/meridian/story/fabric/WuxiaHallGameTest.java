package dev.kizuna.meridian.story.fabric;

import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.labels;
import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.replied;

import dev.kizuna.meridian.notables.fabric.Notables;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.fabric.WuxiaGameTest.Visit;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaClimb;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaMatch;
import dev.kizuna.meridian.story.server.JianghuRumors;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import dev.kizuna.meridian.taunts.fabric.BubblePayload;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;

/**
 * 第三席关泊声坐镇白苇馆：坐第四席的人走近院子他就在场，先说定收手规矩再约；落在他身上的一下他认，紧跟着来的末拍他接住还一掌；
 * 隔开了打，三着落实占第三席，席次存档逐席记下。越级的约不到，老档按已有席次折算，重登后席次存档原样读回。
 * 白苇馆一个世界一处：用到院子的用例各占一批。
 */
public final class WuxiaHallGameTest {
    private static final int LIMIT = 1800;
    private static final String P = WuxiaRoad.PREFIX;
    private static final String HALL_WIN = "meridian_story_test:hall_win";
    private static final String HALL_CHAIN = "meridian_story_test:hall_chain";
    private static final String HALL_REFUSE = "meridian_story_test:hall_refuse";
    private static final String HALL_RESTING = "meridian_story_test:hall_resting";
    private static final String HALL_COPY = "meridian_story_test:hall_copy";
    private static final String HALL_PAIR = "meridian_story_test:hall_pair";
    private static final String HALL_GIFT = "meridian_story_test:hall_gift";
    private static final String HALL_GROWN = "meridian_story_test:hall_grown";
    /** 车道接在清江渡那些用例后面。 */
    private static final int LANE = 30;
    /** 打一下就退开这么远，出了他的手够得着的地方，仍在院子里。 */
    private static final int BACK_OFF = 5;
    /** 隔开一串连击：比连击的时限多等这么久再出手。时限按他这一场的档取，见 {@link #apart}。 */
    private static final int CLEAR = 10;
    /** 最高档的用例：比第 0 档的连击时限多等这么久，第 0 档已经算分开，最高档还在一串里。 */
    private static final int JUST_PAST_BASE = 3;
    /** 钉成长等级用的数：远超表里最后一档，用的就是上限那一档。 */
    private static final int FAR_GROWN = 1_000;
    /** 连击：比原版受击无敌的 10 刻稍长，又在一串的时限内。 */
    private static final int QUICK = 12;
    private static final long OLD_DAY = 3;

    /** 逐人（任务书 V012-G 三）：坐镇的人没人看见时才在岗位上，挨打照人物反应。自成一批，岗位全服一处。 */
    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:hall_cast")
    public void castHallMasterFightsBackWhenStruck(GameTestHelper test) {
        CastCheck.watch();
        var v = new Visit(test);
        // 到钟前时面朝西，岗位正在眼前：照规矩有人看着他就不现身，先背过身去。
        arrive(v, 9).thenExecute(() -> v.scene.turnFrom(center(v)))
                .thenWaitUntil(() -> v.expect(master(v).filter(HumanoidVisitors::ready).isPresent(), "等关泊声在岗位上"))
                .thenExecute(() -> {
                    var mob = guan(v);
                    CastCheck.spawnedUnseen(test, mob, "关泊声");
                    v.scene.move(mob.blockPosition().east());
                    v.person.player().lookAt(Anchor.EYES, mob.getEyePosition());
                    CastCheck.hit(test, v.person.player(), mob, StoryReactions.WARDEN, "关泊声", () -> {

                        v.person.close();
                        test.succeed();
                    });
                });
    }

    private static GameTestSequence arrive(Visit v, int lane) {
        return v.arrive(LANE + lane).thenExecute(() -> WuxiaHall.assign(v.person.player().level(), center(v)));
    }

    /** 测试里的院子：钟西边，和老世界的退法同一处。 */
    private static BlockPos center(Visit v) {
        return v.scene.village.bell().relative(Direction.WEST, WuxiaHall.FALLBACK);
    }

    private static Optional<Mob> master(Visit v) {
        return WuxiaHall.actor(v.person.player().level());
    }

    private static Mob guan(Visit v) {
        return master(v).orElseThrow();
    }

    private static void talk(Visit v) {
        var actor = guan(v);
        var player = v.person.player();
        v.scene.move(actor.blockPosition().east());
        player.lookAt(Anchor.EYES, actor.getEyePosition());
        player.setShiftKeyDown(true /* sneaking */);
        UseEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, actor, null);
        player.setShiftKeyDown(false /* sneaking */);
    }

    /** 当面打他一下原版近战，打完退开。 */
    private static void strike(Visit v, boolean backOff) {
        var actor = guan(v);
        var player = v.person.player();
        v.scene.move(actor.blockPosition().east());
        player.lookAt(Anchor.EYES, actor.getEyePosition());
        player.attack(actor);
        if (backOff) {
            v.scene.move(actor.blockPosition().east(BACK_OFF));
        }
    }

    /** 这名应约人这一场里，隔多久才算隔开一串连击：他此刻那一档的连击时限再多等一会儿。 */
    private static int apart(Visit v) {
        return StorySeats.tier(v.test.getLevel().getServer(), Master.GUAN_BOSHENG, v.id).ticks(SeatRules.CHAIN) + CLEAR;
    }

    /** 他（或别人）头顶说过这一句：只核键名，参数由程序填。 */
    static Optional<Component> spoke(Visit v, Mob actor, String key) {
        return v.person.packets().filter(BubblePayload.class::isInstance).map(BubblePayload.class::cast)
                .filter(bubble -> bubble.entityId() == actor.getId()
                        && bubble.line().getContents() instanceof TranslatableContents text
                        && text.getKey().equals(P + key))
                .map(BubblePayload::line).findFirst();
    }

    private static Optional<String> lastMatch(Visit v) {
        return Optional.ofNullable(v.journey().getMatchesMap().get(Master.GUAN_BOSHENG.key))
                .map(WuxiaMatch::getOutcome);
    }

    private static List<Integer> climbs(WuxiaJourney journey) {
        return journey.getLadder().getClimbsList().stream().map(WuxiaClimb::getSeat).toList();
    }

    /** 坐第四席，走近院子等他到场，说定规矩约下。 */
    private static GameTestSequence booked(Visit v, int lane, Path path) {
        return arrive(v, lane).thenExecute(() -> {
            v.meet(path);
            WuxiaFerryGameTest.seat(v, WuxiaRules.FOURTH_SEAT);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近白苇馆他没到场")))
                .thenExecute(() -> {
                    talk(v);
                    v.expect(spoke(v, guan(v), "hall.terms").isPresent() && replied(v.person, "terms.hall"),
                            "开场前没把收手规矩说定");
                    var offer = v.latest();
                    v.expect(labels(offer).equals(List.of(P + "hall_challenge", P + "later")),
                            "第四席没拿到约第三席的选项 " + labels(offer));
                    v.person.choose(offer, 0);
                    v.expect(replied(v.person, "hall.agreed") && StoryChat.wuxia.hall.active(v.id), "点头以后没开场");
                    v.expect(spoke(v, guan(v), "hall.bout.begin").isPresent(), "开场没说话");
                });
    }

    @GameTest(maxTicks = LIMIT, environment = HALL_WIN)
    public void thirdSeatFallsToThreeSpacedTouches(GameTestHelper test) {
        // 打一下退开，隔过一串连击的时限再来：每一下都是新的一着，三着落实占第三席，席次存档记下第三席是今天胜他坐上的；
        // 不记品德；他说完话，旁白说往上两席还没人应约。
        var v = new Visit(test);
        int[] morality = new int[1];
        booked(v, 0, Path.SWORD).thenExecute(() -> {
            // 石坪定在钟东南：他认输以后指过去，旁白也指过去。
            WuxiaTerrace.assign(v.person.player().level(), v.scene.village.bell()
                    .relative(Direction.EAST, WuxiaTerrace.FALLBACK).relative(Direction.SOUTH, WuxiaTerrace.FALLBACK));
            StoryChat.wuxia.records.change(v.person.player(), (journey, day) -> WuxiaRules.settle(journey,
                    WuxiaRules.Fare.REFUND));
            morality[0] = v.journey().getMorality();
            strike(v, true /* backOff */);
        }).thenWaitUntil(() -> v.expect(StoryChat.wuxia.hall.touches(v.id).equals(Optional.of(1))
                && StoryChat.wuxia.hall.guarding(v.id), "第一下没算一着或他没起架"))
                .thenExecuteAfter(apart(v), () -> {
                    v.expect(!StoryChat.wuxia.hall.guarding(v.id), "隔开了他还架着");
                    strike(v, true /* backOff */);
                })
                .thenWaitUntil(() -> v.expect(StoryChat.wuxia.hall.touches(v.id).equals(Optional.of(2)),
                        "隔开的第二下没算一着"))
                .thenExecuteAfter(apart(v), () -> {
            v.expect(v.journey().getSeat() == WuxiaRules.FOURTH_SEAT, "还差一着就占了席");
            v.expect(StoryScrollChecks.count(v.person.player(), StoryScrolls.GUAN_BOSHENG) == 0, "没胜就给了卷");
            strike(v, true /* backOff */);
        }).thenWaitUntil(() -> v.expect(v.journey().getSeat() == WuxiaRules.THIRD_SEAT, "三着落实没占第三席"))
                .thenExecute(() -> {
                    var journey = v.journey();
                    v.expect(lastMatch(v).equals(Optional.of(Outcome.WON.key)), "胜场没记下");
                    v.expect(climbs(journey).equals(List.of(5, 4, 3)), "席次存档 " + climbs(journey));
                    var third = journey.getLadder().getClimbs(2);
                    v.expect(third.getHolder().equals(Master.GUAN_BOSHENG.key) && !third.getReckoned(),
                            "第三席记的不是这一场 " + third);
                    v.expect(journey.getMorality() == morality[0], "按约赢擂动了品德");
                    v.expect(spoke(v, guan(v), "hall.bout.won").isPresent(), "胜后他没认");
                    v.expect(StoryScrollChecks.count(v.person.player(), StoryScrolls.GUAN_BOSHENG) == 1
                            && spoke(v, guan(v), "gift.guan_bosheng.say").isPresent()
                            && !WuxiaGifts.owed(v.person.player(), journey, Master.GUAN_BOSHENG), "胜后他没赠卷");
                    var pointed = spoke(v, guan(v), "hall.next_seat");
                    v.expect(pointed.isPresent() && pointed.get().getString().contains("步"), "胜后他没指去石坪 " + pointed);
                    v.expect(replied(v.person, "next.terrace"), "第三席旁白没指去石坪");
                    var refusal = StoryChat.wuxia.hall.open(v.person.player(), guan(v));
                    v.expect(refusal.isPresent(), "占了第三席还能再约他");
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = HALL_CHAIN)
    public void chainedFinalBeatIsCaughtAndCountered(GameTestHelper test) {
        // 打法的负对照：落了一着紧跟着再来一下，末拍被他接住、不算一着，他随即还一掌，打实算输；不占席，同日不再应约。
        var v = new Visit(test);
        booked(v, 1, Path.KIN).thenExecute(() -> strike(v, false /* backOff */))
                .thenExecuteAfter(QUICK, () -> {
                    v.expect(StoryChat.wuxia.hall.touches(v.id).equals(Optional.of(1)), "第一下没算一着");
                    strike(v, false /* backOff */);
                })
                .thenWaitUntil(() -> v.expect(replied(v.person, "hall.caught"), "末拍没被接住：已落实 "
                        + StoryChat.wuxia.hall.touches(v.id) + "，他架着 " + StoryChat.wuxia.hall.guarding(v.id)
                        + "，守式 " + dev.kizuna.meridian.technique.fabric.TechniqueFabric.service()
                        .activeGuard(guan(v).getUUID()).isPresent() + "，宿主 "
                        + dev.kizuna.meridian.technique.fabric.TechniqueFabric.service().observe(guan(v).getUUID())
                        .isPresent() + "，收场 " + lastMatch(v) + "，经过 " + StoryChat.wuxia.hall.trail(v.id)))
                .thenExecute(() -> v.expect(StoryChat.wuxia.hall.touches(v.id).orElse(1) == 1, "连击的末拍也算了一着"))
                .thenWaitUntil(() -> v.expect(lastMatch(v).isPresent(), "接住以后没还手收场"))
                .thenExecute(() -> {
                    v.expect(lastMatch(v).equals(Optional.of(Outcome.STRUCK.key)), "挨了还手没判输 " + lastMatch(v));
                    var trail = StoryChat.wuxia.hall.trail(v.id).orElse("");
                    v.expect(trail.contains("接住；") && trail.indexOf("还手") < trail.indexOf("他打实"),
                            "不是接住末拍以后还手打实的 " + trail);
                    v.expect(v.journey().getSeat() == WuxiaRules.FOURTH_SEAT, "输了也挪了席");
                    v.expect(climbs(v.journey()).equals(List.of(5, 4)), "输了也记进席次存档");
                    v.expect(spoke(v, guan(v), "hall.bout.struck").isPresent(), "输后没说怎么输的");
                    var refusal = StoryChat.wuxia.hall.open(v.person.player(), guan(v));
                    v.expect(refusal.equals(Optional.of("hall.tomorrow")), "同日又能约第三席 " + refusal);
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = HALL_GROWN)
    public void grownGuanStillGuardsWhereHeOnceHadLowered(GameTestHelper test) {
        // 首胜难度随席主成长有界地涨：把这名应约人遇到的成长等级钉到远超上限，用的是表里最后一档。
        // 落了一着以后，比第 0 档的连击时限多等几刻再来一下：第 0 档这时他早收了架、算新的一着；
        // 最高档他还架着，这一下是连击的末拍，被接住、不算一着，他还一掌打实判输。
        var v = new Visit(test);
        StorySeats.pin(v.id, FAR_GROWN);
        int base = SeatRules.defaults().tier(Master.GUAN_BOSHENG, 0).ticks(SeatRules.CHAIN);
        int capped = StorySeats.cap(Master.GUAN_BOSHENG).ticks(SeatRules.CHAIN);
        booked(v, 6, Path.SWORD).thenExecute(() -> {
            var tier = StorySeats.tier(test.getLevel().getServer(), Master.GUAN_BOSHENG, v.id);
            v.expect(tier.equals(StorySeats.cap(Master.GUAN_BOSHENG)), "成长等级远超上限，用的却不是最后一档 " + tier);
            v.expect(capped > base + JUST_PAST_BASE + JUST_PAST_BASE, "最高档的连击时限 " + capped + " 没比第 0 档的 "
                    + base + " 长出够用的余量，这条用例分不出两档");
            strike(v, true /* backOff */);
        }).thenWaitUntil(() -> v.expect(StoryChat.wuxia.hall.touches(v.id).equals(Optional.of(1))
                && StoryChat.wuxia.hall.guarding(v.id), "第一下没算一着或他没起架"))
                .thenExecuteAfter(base + JUST_PAST_BASE, () -> {
                    v.expect(StoryChat.wuxia.hall.guarding(v.id), "最高档隔了 " + (base + JUST_PAST_BASE)
                            + " 刻他就收了架，连击时限没有跟着成长变长：经过 " + StoryChat.wuxia.hall.trail(v.id));
                    strike(v, false /* backOff */);
                })
                .thenWaitUntil(() -> v.expect(replied(v.person, "hall.caught"), "这一下没被当成连击的末拍接住：经过 "
                        + StoryChat.wuxia.hall.trail(v.id)))
                .thenExecute(() -> v.expect(StoryChat.wuxia.hall.touches(v.id).orElse(1) == 1, "连击的末拍也算了一着"))
                .thenWaitUntil(() -> v.expect(lastMatch(v).isPresent(), "接住以后没还手收场"))
                .thenExecute(() -> {
                    v.expect(lastMatch(v).equals(Optional.of(Outcome.STRUCK.key)), "挨了还手没判输 " + lastMatch(v));
                    StorySeats.unpin(v.id);
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = HALL_RESTING)
    public void laidUpGuanTurnsTheBoutDownUntilHeMends(GameTestHelper test) {
        // 养伤的席主不接比试：坐着第四席的人来约，他回绝一句、旁白交代大概还要等多久，不给约战的选项，
        // 绕过聊天直接约也不开场，身上的东西没动；伤好以后同一天照常说规矩、开场（当日那一场没被回绝占掉）。
        var v = new Visit(test);
        String guan = StoryNotables.key(Master.GUAN_BOSHENG.key);
        int[] left = new int[1];
        arrive(v, 7).thenExecute(() -> {
            v.meet(Path.DEBT);
            WuxiaFerryGameTest.seat(v, WuxiaRules.FOURTH_SEAT);
            left[0] = WuxiaGameTest.layUp(v, guan);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近白苇馆他没到场")))
                .thenExecute(() -> {
                    var carried = WuxiaGameTest.carried(v);
                    talk(v);
                    v.expect(spoke(v, guan(v), "refuse.hall.resting").isPresent(), "他在养伤，来约他没回绝");
                    v.expect(WuxiaGameTest.wavedOff(guan(v)), "回绝时他没摆手 " + guan(v).entityTags());
                    v.expect(replied(v.person, "resting.wait." + JianghuRumors.wait(left[0])),
                            "回绝以后没交代大概还要等多久");
                    v.expect(v.person.offers(WuxiaRoad.ACTION).stream()
                            .noneMatch(offer -> labels(offer).contains(P + "hall_challenge")), "养伤也给了约第三席的选项");
                    var refusal = StoryChat.wuxia.hall.open(v.person.player(), guan(v));
                    v.expect(refusal.equals(Optional.of("hall.resting")), "养伤时直接约没被回绝 " + refusal);
                    v.expect(!StoryChat.wuxia.hall.active(v.id) && lastMatch(v).isEmpty(), "养伤也开了场");
                    v.expect(carried.equals(WuxiaGameTest.carried(v)), "被回绝还动了身上的东西 "
                            + WuxiaGameTest.carried(v));
                    WuxiaGameTest.mend(v, guan);
                    talk(v);
                    v.expect(spoke(v, guan(v), "hall.terms").isPresent(), "伤好以后来约，他没说规矩");
                    var offer = v.latest();
                    v.expect(labels(offer).equals(List.of(P + "hall_challenge", P + "later")),
                            "伤好以后没拿到约第三席的选项 " + labels(offer));
                    v.person.choose(offer, 0);
                    v.expect(replied(v.person, "hall.agreed") && StoryChat.wuxia.hall.active(v.id), "伤好以后点头没开场");
                    StoryChat.wuxia.hall.leave(v.person.player());
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = HALL_REFUSE)
    public void skippingASeatIsRefused(GameTestHelper test) {
        // 负对照：只坐第五席的人越级来约，他摇头、不给约战的选项，绕过聊天直接约也被拒；未入榜的同样被拒。都不开场。
        var v = new Visit(test);
        arrive(v, 2).thenExecute(() -> {
            v.meet(Path.DEBT);
            WuxiaFerryGameTest.seat(v, WuxiaRules.FIFTH_SEAT);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近白苇馆他没到场")))
                .thenExecute(() -> {
                    talk(v);
                    v.expect(spoke(v, guan(v), "refuse.hall.unseated").isPresent(), "越级来约他没摇头");
                    v.expect(v.person.offers(WuxiaRoad.ACTION).stream()
                            .noneMatch(offer -> labels(offer).contains(P + "hall_challenge")), "越级也给了约第三席的选项");
                    var skip = StoryChat.wuxia.hall.open(v.person.player(), guan(v));
                    v.expect(skip.equals(Optional.of("hall.unseated")), "第五席直接约第三席没被拒 " + skip);
                    WuxiaFerryGameTest.seat(v, WuxiaRules.UNRANKED);
                    var unranked = StoryChat.wuxia.hall.open(v.person.player(), guan(v));
                    v.expect(unranked.equals(Optional.of("hall.unseated")), "未入榜直接约第三席没被拒 " + unranked);
                    v.expect(!StoryChat.wuxia.hall.active(v.id) && lastMatch(v).isEmpty(), "越级也开了场");
                    v.person.close();
                }).thenSucceed();
    }

    /** 问过渡、拿到船娘给的抄件（身上带着最近补认的那份）。 */
    private static void carryCopy(Visit v) {
        var player = v.person.player();
        StoryChat.wuxia.records.change(player, (journey, day) -> WuxiaRules.askFerry(journey)
                .flatMap(WuxiaRules::issueCopy));
        player.getInventory().add(WuxiaCopy.create(player, v.journey().getFerry().getCopySerial()));
    }

    private static boolean offersCopy(Visit v) {
        return v.person.offers(WuxiaRoad.ACTION).stream().anyMatch(offer -> labels(offer).contains(P + "show_copy"));
    }

    @GameTest(maxTicks = LIMIT, environment = HALL_COPY)
    public void beatenGuanRecognizesHisLineOnce(GameTestHelper test) {
        // 认字：坐第四席的人带着抄件来，他不给「出示抄件」；胜过他的人带着抄件来，多一个「出示抄件」，他认出第五行是自己改的，
        // 记下这件事，自己还没看出是哪一行的也一并算看出（只记一次）；认过以后再来不再给；抄件丢了也不给。
        var v = new Visit(test);
        arrive(v, 4).thenExecute(() -> {
            v.meet(Path.SWORD);
            carryCopy(v);
            WuxiaFerryGameTest.seat(v, WuxiaRules.FOURTH_SEAT);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近白苇馆他没到场")))
                .thenExecute(() -> {
                    talk(v);
                    v.expect(!offersCopy(v), "没胜过他也能出示抄件");
                    WuxiaFerryGameTest.seat(v, WuxiaRules.THIRD_SEAT);
                    // 这条只看认字：赠卷当作已经拿过，免得多出「讨教」一项（讨教另有用例）。
                    StoryChat.wuxia.records.change(v.person.player(), (journey, day) ->
                            WuxiaRules.gift(journey, Master.GUAN_BOSHENG));
                    int before = v.journey().getFerry().getFactsCount();
                    talk(v);
                    v.expect(spoke(v, guan(v), "hall.seated").isPresent(), "胜过他再来没说不必再比");
                    var offer = v.latest();
                    v.expect(labels(offer).equals(List.of(P + "show_copy", P + "later")), "没给出示抄件 " + labels(offer));
                    v.person.choose(offer, 0);
                    v.expect(spoke(v, guan(v), "hall.copy.recognized").isPresent(), "他没认字");
                    v.expect(replied(v.person, "copy.recognized"), "认字后没旁白落定");
                    int favor = Notables.relation(test.getLevel().getServer(),
                            StoryNotables.key(Master.GUAN_BOSHENG.key), v.id).orElseThrow().getFavor();
                    v.expect(favor == StoryNotables.COPY_FAVOR, "当面出示抄件以后关泊声对这名玩家的好感是 " + favor);
                    var journey = v.journey();
                    v.expect(WuxiaRules.knows(journey, WuxiaRules.Fact.ALTERED_BY)
                            && WuxiaRules.knows(journey, WuxiaRules.Fact.ALTERED_LINE), "认字没记下 " + journey.getFerry());
                    v.expect(journey.getFerry().getFactsCount() == before + 2, "认字记了几件 " + journey.getFerry());
                    int chats = v.person.offers(WuxiaRoad.ACTION).size();
                    talk(v);
                    v.expect(v.person.offers(WuxiaRoad.ACTION).size() == chats, "认过字再来又给出示抄件");
                    v.expect(v.journey().getFerry().getFactsCount() == before + 2, "认过字又推进了");
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = HALL_GIFT)
    public void seatedOldSaveAsksGuanForHisVolumeOnce(GameTestHelper test) {
        // 老档：早已坐上第三席，却是赠卷以前胜的，没拿过他那一卷。找他说话多一个「讨教」：点了他递一卷、说一句，记下；
        // 坐第四席（没胜过他）的人没有这一项；讨过以后再来不再给，重登以后也不再给。
        var v = new Visit(test);
        var sequence = arrive(v, 5).thenExecute(() -> {
            v.meet(Path.SWORD);
            WuxiaFerryGameTest.seat(v, WuxiaRules.FOURTH_SEAT);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近白苇馆他没到场")))
                .thenExecute(() -> {
                    talk(v);
                    v.expect(!labels(v.latest()).contains(P + WuxiaGifts.ASK), "没胜过他也能讨教");
                    WuxiaFerryGameTest.seat(v, WuxiaRules.THIRD_SEAT);
                    talk(v);
                    var offer = v.latest();
                    v.expect(labels(offer).equals(List.of(P + WuxiaGifts.ASK, P + "later")), "老档没给讨教 " + labels(offer));
                    v.person.choose(offer, 0);
                    v.expect(StoryScrollChecks.count(v.person.player(), StoryScrolls.GUAN_BOSHENG) == 1
                            && v.journey().getGiftsList().equals(List.of(Master.GUAN_BOSHENG.key))
                            && spoke(v, guan(v), "gift.guan_bosheng.say").isPresent(), "讨教没给卷");
                    v.person.choose(offer, 0);
                    int chats = v.person.offers(WuxiaRoad.ACTION).size();
                    talk(v);
                    v.expect(v.person.offers(WuxiaRoad.ACTION).size() == chats
                            && StoryScrollChecks.count(v.person.player(), StoryScrolls.GUAN_BOSHENG) == 1,
                            "讨过了再来又给");
                    v.person.close();
                });
        v.rejoin(sequence).thenExecute(() -> {
            v.expect(StoryScrollChecks.count(v.person.player(), StoryScrolls.GUAN_BOSHENG) == 1
                    && !WuxiaGifts.owed(v.person.player(), v.journey(), Master.GUAN_BOSHENG), "重登以后又欠着那一卷");
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = HALL_PAIR)
    public void twoPlayersKeepTheirOwnLadders(GameTestHelper test) {
        // 两人各占一份榜：A 坐第三席，B 刚走上江湖路，照样能约第五席上擂；B 约不到 A 坐着的第三席；A 的榜不受 B 影响。
        var v = new Visit(test);
        var other = new StoryPlayer[1];
        arrive(v, 5).thenExecute(() -> {
            other[0] = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
            other[0].chooseOrigin(PhysiqueScene.ORDINARY);
        }).thenWaitUntil(() -> v.expect(StoryChat.wuxia.records.read(other[0].player()).isPresent(), "等待第二人"))
                .thenExecute(() -> {
                    v.meet(Path.KIN);
                    WuxiaFerryGameTest.seat(v, WuxiaRules.THIRD_SEAT);
                    var them = new Visit(test, other[0], v.scene.with(other[0].player()));
                    them.meet(Path.DEBT);
                    v.expect(them.journey().getSeat() == WuxiaRules.UNRANKED, "A 的席串到了 B 身上");
                    them.challenge();
                    v.expect(StoryChat.wuxia.bouts.active(them.id), "A 坐第三席，B 约不到第五席");
                    them.scene.move(center(v).east(2));
                })
                .thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(),
                        "走近白苇馆他没到场")))
                .thenExecute(() -> {
                    var them = new Visit(test, other[0], v.scene.with(other[0].player()));
                    var refusal = StoryChat.wuxia.hall.open(them.person.player(), guan(v));
                    v.expect(refusal.equals(Optional.of("hall.unseated")), "B 约到了 A 坐的第三席 " + refusal);
                    v.expect(!StoryChat.wuxia.hall.active(them.id), "B 越级也开了场");
                    v.expect(v.journey().getSeat() == WuxiaRules.THIRD_SEAT
                            && climbs(v.journey()).equals(List.of(5, 4, 3)), "B 的约战动了 A 的榜");
                    v.expect(climbs(them.journey()).isEmpty(), "B 的榜里有 A 的席 " + climbs(them.journey()));
                    them.person.close();
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void ladderIsReckonedSavedAndReadBack(GameTestHelper test) {
        // 席次存档：老档只有第四席和两场胜场，读出时按已有战绩折算（两席都标折算、日子取原胜场）；
        // 胜第三席以后逐席写进存档，重登读回原样，/meridian progression jianghu 读出第三席和三条记录。
        var v = new Visit(test);
        var sequence = v.arrive(LANE + 3).thenExecute(() -> {
            v.meet(Path.SWORD);
            var won = WuxiaMatch.newBuilder().setOutcome(Outcome.WON.key).setDay(OLD_DAY).build();
            StoryChat.wuxia.records.change(v.person.player(), (journey, day) -> Optional.of(journey.toBuilder()
                    .setSeat(WuxiaRules.FOURTH_SEAT).clearLadder()
                    .putMatches(Master.HE_DENGCAO.key, won).putMatches(Master.YE_TINGJIANG.key, won).build()));
            var stored = StoryChat.wuxia.records.stored(v.person.player()).orElseThrow();
            v.expect(stored.getLadder().getVersion() == 0, "老档竟已有席次存档");
            var read = v.journey();
            v.expect(climbs(read).equals(List.of(5, 4)) && read.getLadder().getClimbsList().stream()
                    .allMatch(climb -> climb.getReckoned() && climb.getDay() == OLD_DAY), "老档折算 " + read.getLadder());
            status(v);
            v.expect(heardLadder(v, 2), "进度指令没读出折算的两席");
            StoryChat.wuxia.records.change(v.person.player(), (journey, day) -> Optional.of(WuxiaRules.finish(journey,
                    Master.GUAN_BOSHENG, Outcome.WON, day)));
        });
        v.rejoin(sequence).thenExecute(() -> {
            var stored = StoryChat.wuxia.records.stored(v.person.player()).orElseThrow();
            v.expect(stored.getSeat() == WuxiaRules.THIRD_SEAT, "重登后席次没读回 " + stored.getSeat());
            v.expect(stored.getLadder().getVersion() == WuxiaRules.LADDER_VERSION
                    && climbs(stored).equals(List.of(5, 4, 3)), "重登后席次存档没读回 " + stored.getLadder());
            v.expect(stored.getLadder().getClimbs(0).getReckoned() && !stored.getLadder().getClimbs(2).getReckoned(),
                    "折算标记没存下 " + stored.getLadder());
            status(v);
            v.expect(heardLadder(v, 3), "进度指令没读出第三席");
            v.person.close();
        }).thenSucceed();
    }

    /** 本人跑一遍 /meridian progression jianghu。 */
    private static void status(Visit v) {
        var player = v.person.player();
        player.level().getServer().getCommands().performPrefixedCommand(player.createCommandSourceStack(),
                "meridian progression jianghu");
    }

    /** 最近一次进度指令的席次存档那一行列了几席，第一行的江湖榜席次是不是最后那一席。 */
    private static boolean heardLadder(Visit v, int count) {
        var chat = v.person.chat();
        for (int i = chat.size() - 1; i >= 0; i--) {
            var line = chat.get(i);
            if (line.getContents() instanceof TranslatableContents text && text.getKey().equals(P + "status.ladder")) {
                long climbs = line.getSiblings().stream().filter(part -> part.getContents()
                        instanceof TranslatableContents piece && piece.getKey().startsWith(P + "status.climb")).count();
                return climbs == count;
            }
        }
        return false;
    }
}
