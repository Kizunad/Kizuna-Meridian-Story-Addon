package dev.kizuna.meridian.story.fabric;

import static dev.kizuna.meridian.story.fabric.BlackInnGameTest.carry;
import static dev.kizuna.meridian.story.fabric.BlackInnGameTest.guard;
import static dev.kizuna.meridian.story.fabric.BlackInnGameTest.night;
import static dev.kizuna.meridian.story.fabric.BlackInnGameTest.ready;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.fabric.StoryRaidFixture;
import dev.kizuna.meridian.story.api.StoryInns;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Deed;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;

/** 黑店的每种收场都记进时间线、地点写客栈；店随之关门，没声张的过几日里头又陷了人。 */
public final class InnTimelineGameTest {
    private static final String ENV = "meridian_story_test:road_inn";
    private static final int TIMEOUT = 900;
    private static final int GOOD = 0;
    private static final int BAD = 99;
    /** 和 BlackInnGameTest 的道错开。 */
    private static final int LANE = 40;
    private static final float LETHAL = 10_000;

    private static List<Deed> deeds(InnScene s) {
        return Timeline.deedsOf(s.player.level().getServer(), s.id()).stream()
                .filter(deed -> deed.getType().startsWith(InnTimeline.TYPE)).toList();
    }

    private static void only(GameTestHelper test, InnScene s, String act, String whom) {
        var deeds = deeds(s);
        test.assertTrue(deeds.size() == 1 && deeds.getFirst().getType().equals(InnTimeline.TYPE + act),
                "该只记一笔 " + act + "，记了 " + deeds.stream().map(Deed::getType).toList());
        at(test, s, deeds.getFirst(), whom);
    }

    private static void at(GameTestHelper test, InnScene s, Deed deed, String whom) {
        test.assertTrue(deed.getTarget().equals(whom), "对谁记错了：" + deed.getTarget());
        test.assertTrue(deed.getPlace().getX() == s.site.origin().getX()
                && deed.getPlace().getZ() == s.site.origin().getZ(), "地点不是客栈：" + deed.getPlace());
    }

    private static void slay(GameTestHelper test, InnScene s, Mob mob) {
        var level = s.player.level();
        mob.setLastHurtByPlayer(s.player, 100);
        mob.hurtServer(level, level.damageSources().playerAttack(s.player), LETHAL);
        if (mob.isAlive()) {
            mob.kill(level);
        }
        test.assertFalse(mob.isAlive(), "没打死");
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void routingTheKeeperIsRecordedAtTheInn(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        ready(test, owner, LANE, scene).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            night(test, s, GOOD);
            s.attack(s.keeper());
            var c = s.current();
            s.move(s.site.at(RoadInns.RUT_START).north(60));
            s.tick();
            test.assertTrue(s.closed(c.getActor()).isPresent(), "走远了没有收场");
            only(test, s, InnTimeline.ROUTED, c.getActor());
            s.clock(LastRequest.DUSK);
            owner.close();
        })).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void wrongingAnHonestKeeperAndThenKillingHimAreTwoDeeds(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        ready(test, owner, LANE + 2, scene).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            test.assertTrue(s.meet(), "没有开场：" + s.why());
            s.roll(BAD);
            var c = s.current();
            var keeper = s.keeper();
            s.attack(keeper);
            only(test, s, InnTimeline.WRONGED, c.getActor());
            slay(test, s, keeper);
            var last = deeds(s).getLast();
            test.assertTrue(deeds(s).size() == 2 && last.getType().equals(InnTimeline.TYPE + InnTimeline.SLAIN),
                    "收场以后打死店家没记：" + deeds(s).stream().map(Deed::getType).toList());
            at(test, s, last, c.getActor());
            owner.close();
        })).thenSucceed();
    }

    /** 店里打死他：只算死了，不再另记一笔打跑，他也就不会回来。 */
    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void aKeeperKilledInTheFightIsNotAlsoRouted(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        ready(test, owner, LANE + 4, scene).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            night(test, s, BAD);
            var keeper = s.keeper();
            s.attack(keeper);
            var c = s.current();
            slay(test, s, keeper);
            slay(test, s, s.actor(c.getCastOrThrow(BlackInn.STAFF + 0)).orElseThrow());
            slay(test, s, s.actor(c.getCastOrThrow(BlackInn.STAFF + 1)).orElseThrow());
        })).thenWaitUntil(() -> {
            scene[0].tick();
            test.assertTrue(deeds(scene[0]).size() == 1 && !scene[0].view().progress().getRoadside().hasCurrent(),
                    "还没收场");
        }).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            var deed = deeds(s).getFirst();
            test.assertTrue(deed.getType().equals(InnTimeline.TYPE + InnTimeline.SLAIN), "记成了 " + deed.getType());
            s.clock(LastRequest.DUSK);
            owner.close();
        })).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void walkingOutBeforeAnythingHappensIsNoDeed(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        ready(test, owner, LANE + 6, scene).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            test.assertTrue(s.meet(), "没有开场：" + s.why());
            s.move(s.site.at(RoadInns.ENTRANCE_STEP).south(4));
            s.tick();
            test.assertFalse(s.view().progress().getRoadside().hasCurrent(), "离开前厅没有收场");
            test.assertTrue(deeds(s).isEmpty(), "没看出什么就走也记了：" + deeds(s));
            owner.close();
        })).thenSucceed();
    }

    /**
     * 一条链走到底：夜里溜走没声张 → 过几日有人陷在里面，不看歇期也开场 → 掀桌一定救得出人，说了实话他静一阵 →
     * 店关了，门口没人应 → 过了五日换掌柜，没人坐店时照样不开黑店。要拨世界日的都放在这一条里，免得几条互相拨乱。
     */
    @GameTest(maxTicks = 3 * TIMEOUT, environment = ENV)
    public void aSilentEscapeLeavesSomeoneInTheShedUntilHeIsFreed(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        var traveler = new Mob[1];
        ready(test, owner, LANE + 8, scene).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            night(test, s, GOOD);
            test.assertTrue(s.choose(BlackInn.SLIP), "后门选项没受理");
            s.move(s.site.at(RoadInns.BACK_DOOR));
            s.tick();
            only(test, s, InnTimeline.SLIPPED, "");
            test.assertTrue(look(s) == InnTimeline.Look.USUAL, "当天就变了样");
            s.move(s.site.at(RoadInns.SEAT));
            test.assertFalse(s.meet(), "歇期没满又开了场");
            advance(s, 4);
        })).thenWaitUntil(() -> test.assertTrue(look(scene[0]) == InnTimeline.Look.TAKEN, "几日后没有人陷进去"))
        .thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            carry(s.player);
            test.assertTrue(s.meet(), "有人陷在里头，歇期没满也该开场：" + s.why());
            // 坏签：平常是冤枉了店家；里头真陷着人的时候不许。
            s.roll(BAD);
            test.assertTrue(s.current().getInn().getTaken(), "没记下里头陷着人");
            s.attack(s.keeper());
            var c = s.current();
            test.assertTrue(c.getStage().equals(BlackInn.CAPTIVE), "里头陷着人却判了店家清白");
            traveler[0] = s.actor(c.getCastOrThrow(BlackInn.TRAVELER)).orElseThrow();
            test.assertFalse(s.choose(BlackInn.KNEW), "隔着屋子也答得上话");
            s.move(s.site.at(RoadInns.CAPTIVE).west());
            s.talk(traveler[0]);
            test.assertTrue(s.current().getStage().equals(BlackInn.CAPTIVE), "没答话就放了人");
            test.assertTrue(s.choose(BlackInn.KNEW), "说实话没受理");
            s.tick();
            test.assertTrue(s.current().getStage().equals(BlackInn.ANSWERING), "他没有静一阵");
        })).thenWaitUntil(() -> {
            scene[0].tick();
            test.assertTrue(traveler[0].entityTags().contains(BoundTraveler.RESTING), "没有松绑蹲下");
        }).thenExecute(() -> test.assertTrue(!BoundTraveler.roped(traveler[0])
                && traveler[0].getPose() != Pose.SITTING && deeds(scene[0]).size() == 1, "蹲着时还捆着，或已经收了场"))
        .thenWaitUntil(() -> {
            scene[0].tick();
            test.assertTrue(deeds(scene[0]).size() == 2, "静过以后没放出来");
        }).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            var deed = deeds(s).getLast();
            test.assertTrue(deed.getType().equals(InnTimeline.TYPE + InnTimeline.FREED), "记成了 " + deed.getType());
            at(test, s, deed, traveler[0].getStringUUID());
            test.assertTrue(HumanoidVisitors.withdrawing(traveler[0])
                    && !traveler[0].entityTags().contains(BoundTraveler.RESTING), "放了以后还蹲着不走");
        })).thenWaitUntil(() -> test.assertTrue(look(scene[0]) == InnTimeline.Look.SHUT, "放了人店没关"))
        .thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            s.move(s.site.at(RoadInns.SEAT));
            StoryRaidFixture.roadClock(s.player, s.view().facts().ticks() + BlackInn.REST);
            test.assertFalse(s.meet(), "关着的店又开了黑店");
            test.assertFalse(InnTimeline.reportedShut(s.player, s.site), "没报过捕快却照报过的说");
            advance(s, 6);
        })).thenWaitUntil(() -> test.assertTrue(look(scene[0]) == InnTimeline.Look.HONEST, "五日后没换掌柜"))
        .thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            test.assertFalse(s.meet(), "换了掌柜又开了黑店");
            var inn = StoryInns.nearest(s.player.level(), s.player.blockPosition(), 32).orElseThrow();
            test.assertTrue(inn.origin().equals(s.site.origin())
                    && inn.counter().equals(s.site.at(RoadInns.KEEPER)), "给新店家看的位置不对：" + inn);
            owner.close();
        })).thenSucceed();
    }

    private static InnTimeline.Look look(InnScene s) {
        return InnTimeline.look(s.player.level(), s.site);
    }

    private static void advance(InnScene s, int days) {
        var server = s.player.level().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                "meridian debug timeline advance " + days);
    }
}
