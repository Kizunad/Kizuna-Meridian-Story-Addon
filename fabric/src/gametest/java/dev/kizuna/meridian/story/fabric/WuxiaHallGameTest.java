package dev.kizuna.meridian.story.fabric;

import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.labels;
import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.replied;

import dev.kizuna.meridian.story.fabric.WuxiaGameTest.Visit;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaClimb;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaMatch;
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
    /** 车道接在清江渡那些用例后面。 */
    private static final int LANE = 30;
    /** 打一下就退开这么远，出了他的手够得着的地方，仍在院子里。 */
    private static final int BACK_OFF = 5;
    /** 隔开一串连击：多等一会儿再出手。 */
    private static final int APART = WuxiaHall.CHAIN + 10;
    /** 连击：比原版受击无敌的 10 刻稍长，又在一串的时限内。 */
    private static final int QUICK = 12;
    private static final long OLD_DAY = 3;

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
        }).thenWaitUntil(() -> v.expect(master(v).isPresent(), "走近白苇馆他没到场"))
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
            StoryChat.wuxia.records.change(v.person.player(), (journey, day) -> WuxiaRules.settle(journey,
                    WuxiaRules.Fare.REFUND));
            morality[0] = v.journey().getMorality();
            strike(v, true /* backOff */);
        }).thenWaitUntil(() -> v.expect(StoryChat.wuxia.hall.touches(v.id).equals(Optional.of(1))
                && StoryChat.wuxia.hall.guarding(v.id), "第一下没算一着或他没起架"))
                .thenExecuteAfter(APART, () -> {
                    v.expect(!StoryChat.wuxia.hall.guarding(v.id), "隔开了他还架着");
                    strike(v, true /* backOff */);
                })
                .thenWaitUntil(() -> v.expect(StoryChat.wuxia.hall.touches(v.id).equals(Optional.of(2)),
                        "隔开的第二下没算一着"))
                .thenExecuteAfter(APART, () -> {
            v.expect(v.journey().getSeat() == WuxiaRules.FOURTH_SEAT, "还差一着就占了席");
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
                    v.expect(replied(v.person, "next.rest.third"), "第三席没说往上还没人应约");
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

    @GameTest(maxTicks = LIMIT, environment = HALL_REFUSE)
    public void skippingASeatIsRefused(GameTestHelper test) {
        // 负对照：只坐第五席的人越级来约，他摇头、不给约战的选项，绕过聊天直接约也被拒；未入榜的同样被拒。都不开场。
        var v = new Visit(test);
        arrive(v, 2).thenExecute(() -> {
            v.meet(Path.DEBT);
            WuxiaFerryGameTest.seat(v, WuxiaRules.FIFTH_SEAT);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(() -> v.expect(master(v).isPresent(), "走近白苇馆他没到场"))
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
