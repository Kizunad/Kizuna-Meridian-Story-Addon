package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.fabric.BequestGoods.Gift;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class BequestGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    /** 起新洞的测试另开一条南边的道，离别的用例远些。 */
    private static final int FRESH_LANE = 4000;
    /** 新洞至少在这么远以外（视距外）。 */
    private static final int FRESH_MIN = 64;
    private static final int TIMEOUT = 600;
    /**
     * 等传功回执的用例要的刻数：受功要连着三次写盘（供方留凭据、受方入账、供方销账），供方两次都要把整条实体存档队列
     * 刷到盘上，机器忙时二十多秒才回来，按刻数等会先用完。等的这一段按真实时间，
     * 这个数要比 {@link BackgroundWait#MOST_TICKS} 宽。
     */
    private static final int RECEIPT_TIMEOUT = 3 * TIMEOUT;
    private static final int SETTLE = 20;
    private static final BlockPos REGION = new BlockPos(14000, 0, 15000);
    private static final int SPACING = 192;
    private static final int BAD = 99;
    private static final int SITE_LANE = 0;
    private static final int ACCEPT_LANE = 1;
    private static final int NOTES_LANE = 2;
    private static final int RETURN_LANE = 3;
    private static final int LOOT_LANE = 4;
    private static final int STRUCK_LANE = 5;
    private static final int EMPTY_LANE = 6;
    private static final int OPENED_LANE = 7;
    private static final int WALK_LANE = 8;
    private static final int SLOPE_LANE = 9;
    private static final int SEAT_LANE = 10;
    private static final int EARLY_LANE = 11;
    private static final int LEGACY_LANE = 12;
    private static final int MARKET_LANE = 13;
    private static final int WATCHED_LANE = 14;
    private static final int HOLD_LANE = 15;
    private static final int TRIBUTE_LANE = 16;
    /** 走进洞的步速（格/刻），比走路略快。 */
    private static final double WALK_SPEED = 0.25;
    private static final int GOOD = 10;
    private static final String ENV = "meridian_story_test:bequest";

    private record Run(GameTestHelper test, BequestScene s) {
        void expect(boolean ok, String message) {
            test.assertTrue(ok, message);
        }

        RoadsideCase open(int roll) {
            expect(s.place(), "山洞没放好");
            expect(s.meet(), "有村口与石榻却没有开场");
            if (s.current().getRoll() != roll) {
                s.roll(roll);
            }
            return s.current();
        }
    }

    /** 等这一案传功收场（受方有了记录）；量一下从开始等到收场用了多久。 */
    private static Runnable settled(GameTestHelper test, BequestScene[] scene, RoadsideCase[] original, String what) {
        var began = new long[2];
        return BackgroundWait.until(test, () -> {
            if (began[0] == 0) {
                began[0] = System.nanoTime();
                began[1] = test.getTick();
            }
            test.assertTrue(scene[0].view().progress().getRoadside()
                    .containsMountainHistory(original[0].getActor()), what);
            LOGGER.info("传功回执 GameTest：{} 用了 {} ms、{} 刻", what, (System.nanoTime() - began[0]) / 1_000_000,
                    test.getTick() - began[1]);
        });
    }

    private static void run(GameTestHelper test, int lane, Consumer<Run> check) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var player = owner.player();
        var scene = new BequestScene[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(player).isPresent(), "等身体"))
                .thenExecute(() -> scene[0] = new BequestScene(player, REGION.east(lane * SPACING)))
                .thenWaitUntil(() -> test.assertTrue(scene[0].gate(), "等村口登记"))
                .thenExecute(() -> {
                    try (owner) {
                        check.accept(new Run(test, scene[0]));
                    } catch (RuntimeException error) {
                        test.fail(error.toString());
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void registeredCaveRequiresOpenPassageAndVillage(GameTestHelper test) {
        run(test, SITE_LANE, r -> {
            var s = r.s;
            var level = s.player.level();
            r.expect(s.place() && s.site.walkable(level), "洞口与石榻不通");
            // 新洞口是一片敞开的山坳，堵不住；把榻边那格（人站着说话、弟子来认人的地方）砌死：到不了榻边就不开场。
            var plug = java.util.List.of(s.site.bedside(), s.site.bedside().above());
            s.move(s.site.bedside().east());
            plug.forEach(pos -> level.setBlockAndUpdate(pos, Blocks.GOLD_BLOCK.defaultBlockState()));
            r.expect(!s.site.walkable(level) && !s.meet(), "堵洞仍开场");
            plug.forEach(pos -> level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState()));
            level.setBlockAndUpdate(s.bell, Blocks.AIR.defaultBlockState());

            r.expect(!s.meet(), "无村口仍开场");
        });
    }

    /**
     * 老人本来就在洞里（orch 12-16）：从村口一路正对着石榻走进洞，每一步都照真实走路那样问一次开不开场；
     * 走到榻前时老人已经坐在榻上，开场发生在人走到跟前以前，走到跟前才开口。
     */
    @GameTest(maxTicks = TIMEOUT * 2, environment = ENV)
    public void elderIsAlreadyOnTheBedWhenYouWalkIn(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var player = owner.player();
        var scene = new BequestScene[1];
        var openedAt = new double[] {-1};
        var step = new int[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(player).isPresent(), "等身体"))
                .thenExecute(() -> scene[0] = new BequestScene(player, REGION.east(WATCHED_LANE * SPACING)))
                .thenWaitUntil(() -> test.assertTrue(scene[0].gate(), "等村口登记"))
                .thenExecute(() -> test.assertTrue(scene[0].place(), "山洞没放好"))
                .thenWaitUntil(() -> {
                    var s = scene[0];
                    var from = Vec3.atBottomCenterOf(s.bell.west(2));
                    var to = Vec3.atBottomCenterOf(s.site.bedside().east());
                    double t = Math.min(1, step[0]++ * WALK_SPEED / from.distanceTo(to));
                    s.walkToward(from.lerp(to, t), Vec3.atBottomCenterOf(s.site.bedside()));
                    s.clock();
                    if (openedAt[0] < 0) {
                        s.events.bequest.approach(player, s.view());
                        if (s.current().hasBequest()) {
                            openedAt[0] = player.position().distanceTo(Vec3.atBottomCenterOf(s.site.elder()));
                        }
                    }
                    test.assertTrue(t >= 1, "还在路上");
                })
                .thenExecute(() -> {
                    try (owner) {
                        var s = scene[0];
                        test.assertTrue(openedAt[0] > MountainEncounters.REACH,
                                "走到榻前老人还不在，或者到了跟前才冒出来：开场时离老人 " + openedAt[0]);
                        var c = s.current();
                        var elder = LastRequest.elder(player, c).orElseThrow(() -> new AssertionError("老人不在"));
                        test.assertTrue(elder.position().distanceTo(Vec3.atBottomCenterOf(s.site.elder())) < 1.5,
                                "老人没坐在榻上：" + elder.position());
                        s.events.bequest.tick(player, c);
                        test.assertTrue(elder.entityTags().contains(LastRequest.GREETED), "走到跟前老人没开口");
                    }
                }).thenSucceed();
    }

    /** 盯着榻边看这么久（刻）：比原先的推迟上限（100）和找地方走来的上限（600）都长。 */
    private static final int STARE = 700;

    /** 读档、传送进洞正看着榻边的：一直看着就一直不放人，转开视线那一刻才放（orch 12-16 20:14）。 */
    @GameTest(maxTicks = TIMEOUT * 2, environment = ENV)
    public void watchedBedsideWaitsUntilThePlayerLooksAway(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var player = owner.player();
        var scene = new BequestScene[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(player).isPresent(), "等身体"))
                .thenExecute(() -> scene[0] = new BequestScene(player, REGION.east(HOLD_LANE * SPACING)))
                .thenWaitUntil(() -> test.assertTrue(scene[0].gate(), "等村口登记"))
                .thenExecute(() -> {
                    var s = scene[0];
                    test.assertTrue(s.place(), "山洞没放好");
                    s.faceBed();
                    s.clock();
                    test.assertTrue(!s.events.bequest.approach(player, s.view()), "正看着榻边就当面放了人");
                    test.assertTrue(player.level().getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class,
                            new net.minecraft.world.phys.AABB(s.site.bedside()).inflate(8)).isEmpty(), "榻边当面冒出了人");
                })
                .thenExecuteFor(STARE, () -> {
                    var s = scene[0];
                    s.faceBed();
                    s.clock();
                    test.assertTrue(!s.events.bequest.approach(player, s.view()), "一直看着榻边，看久了还是当面放了人");
                })
                .thenExecute(() -> {
                    try (owner) {
                        var s = scene[0];
                        s.clock();
                        // 背过身去：脸朝榻边的反方向。
                        var me = player.getEyePosition();
                        player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                                me.add(me.subtract(net.minecraft.world.phys.Vec3.atCenterOf(s.site.bedside()))));
                        test.assertTrue(s.events.bequest.approach(player, s.view()), "转开视线了还不放人");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = RECEIPT_TIMEOUT, environment = ENV)
    public void oneTransferReplacementAndLateDelivery(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var player = owner.player();
        var scene = new BequestScene[1];
        var original = new RoadsideCase[1];
        var opened = new long[1];
        var back = new StoryPlayer[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(player).isPresent(), "等身体"))
                .thenExecute(() -> scene[0] = new BequestScene(player, REGION.east(ACCEPT_LANE * SPACING)))
                .thenWaitUntil(() -> test.assertTrue(scene[0].gate(), "等村口登记"))
                .thenExecute(() -> {
                    var s = scene[0];
                    var r = new Run(test, s);
                    var c = r.open(BAD);
                    original[0] = c;
                    opened[0] = s.view().facts().opened();
                    r.expect(LastRequest.eligible(player, c), "老人或受方缺实资");
                    r.expect(s.choose(c, LastRequest.ACCEPT), "拒绝受功");
                    r.expect(!s.choose(c, LastRequest.ACCEPT), "回执前重复受理");
                }).thenWaitUntil(settled(test, scene, original, "等原号传功与交佩"))
                .thenExecute(() -> {
                    try (owner) {
                        var s = scene[0];
                        var r = new Run(test, s);
                        var paid = s.history(original[0].getActor());
                        r.expect(s.view().facts().opened() == opened[0] + 1 && paid.getBequest().getCreditedQi() > 0
                                && !paid.getBequest().getFundingDigest().isEmpty(), "非一次实收");
                        r.expect(paid.getReturnParty().equals(LastRequest.ENEMY) && !paid.getShouted(), "追兵提前认功");
                        checkDelivery(r, paid);
                    }
                }).thenExecuteAfter(SETTLE, () -> back[0] = StoryPlayer.join(test, player.getUUID()))
                .thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(back[0].player()).isPresent(), "等重登"))
                .thenExecute(() -> {
                    try (var again = back[0]) {
                        var store = new StoryStore();
                        store.ready(again.player(), "");
                        var kept = store.read(again.player()).orElseThrow().progress().getRoadside()
                                .getMountainHistoryOrThrow(original[0].getActor());
                        test.assertTrue(kept.getBequest().getDelivered() && !BequestPromise.owed(kept),
                                "重登后交佩没存住");
                        test.assertTrue(StoryScrollChecks.count(again.player(), StoryScrolls.BEQUEST) == 1,
                                "重登以后卷数不对");
                    }
                }).thenSucceed();
    }

    /** G-041：玉佩送到以后，石榻上立着灵牌，弟子在榻边等人来了才上香，香插进炉里，说一句就走，八天后再来。 */
    @GameTest(maxTicks = RECEIPT_TIMEOUT, environment = ENV)
    public void discipleOffersIncenseBeforeTheTablet(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var player = owner.player();
        var scene = new BequestScene[1];
        var actor = UUID.randomUUID().toString();
        var due = new long[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(player).isPresent(), "等身体"))
                .thenExecute(() -> {
                    var s = scene[0] = new BequestScene(player, REGION.east(TRIBUTE_LANE * SPACING));
                    test.assertTrue(s.place(), "山洞没放好");
                    s.turnAway();
                    due[0] = s.view().facts().ticks() + 1;
                    s.store.change(player, view -> {
                        var past = RoadsideCase.newBuilder().setActor(actor).setKind(LastRequest.KIND)
                                .setSite(s.site.mouth().asLong()).setDisciple(UUID.randomUUID().toString())
                                .setEnding("accepted").setBequest(dev.kizuna.meridian.story.protocol.pb.StoryMessages
                                        .Bequest.newBuilder().setGate(s.bell.asLong()).setSerial(1).setDue(1)
                                        .setDelivered(true).setTributeAt(due[0])).build();
                        return view.progress().toBuilder().setRoadside(view.progress().getRoadside().toBuilder()
                                .putMountainHistory(actor, past)).build();
                    });
                })
                .thenWaitUntil(() -> test.assertTrue(CaveTribute.shown(player.level(), scene[0].site,
                        CaveTribute.TABLET_TAG).size() == 1, "榻上没有灵牌"))
                .thenWaitUntil(() -> test.assertTrue(mourner(scene[0]).isPresent(), "弟子没来"))
                .thenExecute(() -> {
                    test.assertTrue(mourner(scene[0]).orElseThrow().getMainHandItem().is(CaveTribute.INCENSE),
                            "弟子手里没有香");
                    scene[0].faceBed();
                })
                .thenWaitUntil(() -> test.assertTrue(CaveTribute.shown(player.level(), scene[0].site,
                        CaveTribute.INCENSE_TAG).size() == 1, "香没插进炉里"))
                .thenExecute(() -> test.assertTrue(mourner(scene[0]).orElseThrow().getMainHandItem().isEmpty(),
                        "香插好了手里还有"))
                .thenWaitUntil(() -> test.assertTrue(scene[0].history(actor).getBequest().getTributeAt()
                        >= due[0] + CaveTribute.EVERY, "没定下回来上香的日子"))
                .thenExecute(() -> {
                    test.assertTrue(CaveTribute.shown(player.level(), scene[0].site, CaveTribute.TABLET_TAG).size() == 1,
                            "灵牌多摆了一块");
                    owner.close();
                }).thenSucceed();
    }

    private static java.util.Optional<net.minecraft.world.entity.Mob> mourner(BequestScene s) {
        return s.player.level().getEntitiesOfClass(net.minecraft.world.entity.Mob.class,
                new net.minecraft.world.phys.AABB(s.site.bedside()).inflate(2),
                mob -> mob.entityTags().contains(CaveTribute.MOURNER_TAG)).stream().findFirst();
    }

    /** 用户 12-03：老人托付的东西拿去鬼市卖了，这一案按背约收场：交佩走不通，弟子不再等，弟子和同伴找上门。 */
    @GameTest(maxTicks = RECEIPT_TIMEOUT, environment = ENV)
    public void sellingTheBequestAtTheGhostMarketBreaksThePromise(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var player = owner.player();
        var scene = new BequestScene[1];
        var original = new RoadsideCase[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(player).isPresent(), "等身体"))
                .thenExecute(() -> scene[0] = new BequestScene(player, REGION.east(MARKET_LANE * SPACING)))
                .thenWaitUntil(() -> test.assertTrue(scene[0].gate(), "等村口登记"))
                .thenExecute(() -> {
                    var r = new Run(test, scene[0]);
                    var c = r.open(GOOD);
                    original[0] = c;
                    r.expect(scene[0].choose(c, LastRequest.ACCEPT), "拒绝受功");
                }).thenWaitUntil(settled(test, scene, original, "等传功与交佩"))
                .thenExecute(() -> {
                    long clock = test.getLevel().getOverworldClockTime();
                    try (owner) {
                        var s = scene[0];
                        var r = new Run(test, s);
                        var paid = s.history(original[0].getActor());
                        r.expect(BequestPromise.owed(paid) && BequestGoods.slot(player, Gift.JADE.stack(paid)) >= 0,
                                "受功后没欠着交佩");
                        var market = new MidnightScene(player, REGION.east(MARKET_LANE * SPACING).south(SPACING));
                        market.midnight(MidnightScene.MarketOutcome.ANY);
                        market.invite();
                        market.greet(TempleMarkets.Stall.BUYER);
                        r.expect(market.act(TempleMarkets.Stall.BUYER, GhostCounter.LOOK)
                                && market.record().getSilverFragments() == GhostCounter.Want.BEQUEST.silver,
                                "收货人没先看中老人托付的玉佩");
                        r.expect(market.act(TempleMarkets.Stall.BUYER, GhostCounter.SELL) && market.record().getSold(),
                                "玉佩没卖出去");
                        r.expect(BequestGoods.slot(player, Gift.JADE.stack(paid)) < 0, "卖了玉佩还在身上");
                        var sold = s.history(paid.getActor());
                        r.expect(sold.getBequest().getSold() && sold.getEnding().equals(LastRequest.SOLD)
                                && !BequestPromise.owed(sold), "卖掉以后没按背约收场");
                        r.expect(sold.getReturnParty().equals(LastRequest.ACCUSER), "弟子和同伴没找上门");
                        r.expect(MountainEncounters.actor(player, sold.getDisciple()).isEmpty(), "弟子还在村口等");
                        s.move(BlockPos.of(sold.getBequest().getGate()).east());
                        player.getInventory().add(Gift.JADE.stack(sold));
                        r.expect(!s.choose(sold, LastRequest.DELIVER) && !s.choose(sold, LastRequest.REPLACE),
                                "卖了以后还能交佩或补佩");
                        // 到点以后这一案轮到找上门（真正带人到场归来犯那边管，这里只看鬼市卖佩把案子接上了归咎这条路）。
                        s.advance(sold.getReturnAt() - 1);
                        var early = s.history(paid.getActor());
                        r.expect(early.getReturnAt() > s.view().facts().ticks(), "没到时候就该找上门");
                        s.advance(sold.getReturnAt());
                        var due = s.history(paid.getActor());
                        r.expect(due.getReturnParty().equals(LastRequest.ACCUSER)
                                && due.getReturnAt() <= s.view().facts().ticks()
                                && s.events.revisit(player, s.view()), "到时候弟子和同伴没轮到上门");
                    } catch (IllegalStateException failure) {
                        // 夹具开不了市之类：记成本条失败，别崩掉整个测试服。
                        test.fail(failure.toString());
                    } finally {
                        test.setTime(clock);
                    }
                }).thenSucceed();
    }

    // ---- 逐人：登场没人看见、挨打照人物反应（任务书 V012-G 三） ----

    private static final int CAST_ELDER_LANE = 20;
    private static final int CAST_DISCIPLE_LANE = 21;

    @GameTest(maxTicks = TIMEOUT * 2, environment = ENV)
    public void castElderOnlyBegsWhenStruck(GameTestHelper test) {
        cast(test, CAST_ELDER_LANE, false);
    }

    @GameTest(maxTicks = TIMEOUT * 2, environment = ENV)
    public void castDiscipleFightsBackWhenStruck(GameTestHelper test) {
        cast(test, CAST_DISCIPLE_LANE, true);
    }

    private static final int CAST_LEAVES_LANE = 22;
    private static final int SLAIN_ELDER_LANE = 23;
    private static final int SLAIN_DISCIPLE_LANE = 24;
    private static final int ENTRUST_LANE = 25;
    private static final float LETHAL = 10_000F;

    /** 一下打死：{@code by} 为空是不是玩家打的（不记在谁头上）。 */
    private static void slay(net.minecraft.server.level.ServerPlayer by, net.minecraft.world.entity.Mob mob) {
        var level = (net.minecraft.server.level.ServerLevel) mob.level();
        mob.invulnerableTime = 0;
        var source = by == null ? level.damageSources().genericKill() : level.damageSources().playerAttack(by);
        mob.hurtServer(level, source, LETHAL);
    }

    private static boolean booked(BequestScene s, String key) {
        return s.view().progress().getWuxia().containsLedger(key);
    }

    /** 用户 12-18：玩家杀了洞中老人，这一案按「害命」收场：玉佩留下能拿但交不出去，钱不掉，弟子隔一天带同伴找上门。 */
    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void slainElderEndsTheCaseAndTheDiscipleFetchesHelp(GameTestHelper test) {
        run(test, SLAIN_ELDER_LANE, r -> {
            var s = r.s;
            var c = r.open(BAD);
            var elder = LastRequest.elder(s.player, c).orElseThrow();
            var where = elder.position();
            slay(s.player, elder);
            r.expect(!elder.isAlive(), "老人挨了致命一下还活着 " + elder.getHealth());
            var closed = s.history(c.getActor());
            r.expect(closed.getEnding().equals(LastRequest.SLAIN) && closed.getBequest().getElderSlain(),
                    "老人死了这一案没按害命收场：" + closed.getEnding());
            r.expect(closed.getReturnParty().equals(LastRequest.ACCUSER)
                    && closed.getReturnAt() > s.view().facts().ticks(), "弟子没隔些时候找上门：" + closed.getReturnParty()
                    + " @" + closed.getReturnAt());
            r.expect(!BequestPromise.owed(closed), "老人死了交佩还算数");
            r.expect(booked(s, "roadside/" + c.getNumber() + "/slain"), "没记杀老人那一笔");
            var jade = Gift.JADE.stack(c);
            var dropped = s.player.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(where, where).inflate(4)).stream().map(item -> item.getItem()).toList();
            boolean framed = MountainRetreats.framed(s.player.level(), s.site, jade);
            r.expect(framed || dropped.stream().anyMatch(stack -> BequestGoods.same(stack, jade)), "玉佩不见了");
            r.expect(dropped.stream().allMatch(stack -> BequestGoods.same(stack, jade)), "老人身上掉了玉佩以外的东西：" + dropped);
        });
    }

    /** 用户 12-18：玩家杀了村口的弟子：记一笔，交佩不再算，这一案怎么收都有同门隔一天找上门。 */
    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void slainDiscipleSendsKinAndVoidsTheJade(GameTestHelper test) {
        run(test, SLAIN_DISCIPLE_LANE, r -> {
            var s = r.s;
            var c = r.open(0);
            var disciple = MountainEncounters.actor(s.player, c.getDisciple()).orElseThrow();
            slay(s.player, disciple);
            r.expect(!disciple.isAlive(), "弟子挨了致命一下还活着");
            var open = s.current();
            r.expect(open.getActor().equals(c.getActor()) && open.getBequest().getDiscipleSlain()
                    && !open.getBequest().getProxy() && open.getBequest().getSuccessorAt() == 0,
                    "弟子死在玩家手里没记上，或者还派人来接替：" + open.getBequest());
            r.expect(booked(s, "bequest/" + c.getDisciple() + "/slain_disciple"), "没记杀弟子那一笔");
            r.expect(s.choose(open, LastRequest.DECLINE), "弟子死后推辞不了");
            var closed = s.history(c.getActor());
            r.expect(closed.getReturnParty().equals(LastRequest.KIN) && closed.getReturnAt() > s.view().facts().ticks(),
                    "同门没隔些时候找上门：" + closed.getReturnParty());
            r.expect(CrisisEncounters.partyExists(LastRequest.KIN), "同门这支队伍没有定义：人不来，后面的路遇也全卡住");
        });
    }

    /**
     * 用户 12-18：弟子不是死在玩家手里：老人改托玩家「代为送还」，隔一天同门走到村口接替，交佩对着他。
     */
    @GameTest(maxTicks = RECEIPT_TIMEOUT, environment = ENV)
    public void discipleDiesElderEntrustsAndKinTakesTheJade(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var player = owner.player();
        var scene = new BequestScene[1];
        var original = new RoadsideCase[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(player).isPresent(), "等身体"))
                .thenExecute(() -> scene[0] = new BequestScene(player, REGION.east(ENTRUST_LANE * SPACING)))
                .thenWaitUntil(() -> test.assertTrue(scene[0].gate(), "等村口登记"))
                .thenExecute(() -> {
                    var s = scene[0];
                    var r = new Run(test, s);
                    var c = r.open(GOOD);
                    var disciple = MountainEncounters.actor(player, c.getDisciple()).orElseThrow();
                    slay(null, disciple);
                    var open = s.current();
                    r.expect(open.getBequest().getProxy() && open.getBequest().getSuccessorAt() > 0
                            && !open.getBequest().getDiscipleSlain(), "弟子死了老人没改托：" + open.getBequest());
                    original[0] = open;
                    r.expect(LastRequest.eligible(player, open), "改托后老人或受方缺实资");
                    r.expect(s.choose(open, LastRequest.ACCEPT), "改托后受不了功");
                }).thenWaitUntil(settled(test, scene, original, "等改托传功"))
                .thenExecute(() -> {
                    try (owner) {
                        var s = scene[0];
                        var r = new Run(test, s);
                        String actor = original[0].getActor();
                        var paid = s.history(actor);
                        r.expect(paid.getEnding().equals(LastRequest.ENTRUSTED), "改托收场不是代为送还：" + paid.getEnding());
                        r.expect(BequestPromise.owed(paid), "代为送还没欠着");
                        s.advance(paid.getBequest().getSuccessorAt());
                        var next = s.history(actor);
                        r.expect(!next.getDisciple().equals(paid.getDisciple()) && next.getBequest().getSuccessorAt() == 0,
                                "到了时候同门没来接替");
                        var kin = MountainEncounters.actor(player, next.getDisciple()).orElseThrow();
                        r.expect(kin.entityTags().contains(LastRequest.KIN_TAG) && !kin.getUUID().equals(UUID.fromString(
                                paid.getDisciple())), "接替的不是新的一位同门");
                        var gate = BlockPos.of(next.getBequest().getGate());
                        kin.setPos(Vec3.atBottomCenterOf(gate));
                        s.move(gate.east());
                        r.expect(s.choose(next, LastRequest.DELIVER), "玉佩交不到接替的同门手里");
                        r.expect(s.history(actor).getBequest().getDelivered(), "交给同门没落档");
                    }
                }).thenSucceed();
    }

    /** 来碰面的本人动手：行李被搜走或老人回手，戏当场收，老人起身离开，不留在榻上挨打。 */
    @GameTest(maxTicks = TIMEOUT * 2, environment = ENV)
    public void castElderLeavesWhenHisGuestStrikesHim(GameTestHelper test) {
        CastCheck.watch();
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        cast(test, owner, CAST_LEAVES_LANE, false, (s, mob) -> {
            WalkInGround.keep(s.player.level(), s.site.bedside());
            CastCheck.hitAndLeaves(test, s.player, mob, "洞中老人", 0.5, () -> {
                owner.close();
                test.succeed();
            });
        });
    }

    private static void cast(GameTestHelper test, int lane, boolean disciple) {
        CastCheck.watch();
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        cast(test, owner, lane, disciple, (s, mob) -> {
            if (disciple) {
                CastCheck.hit(test, s.player, mob, StoryReactions.FIGHTER, "洞中老人的弟子", () -> {
                    owner.close();
                    test.succeed();
                });
                return;
            }
            // 本人动手戏就收了（另有专测）：求饶这一段由路过的旁人来打。
            var passer = StoryPlayer.join(test, UUID.randomUUID());
            passer.player().setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
            var beside = s.player.position();
            passer.player().teleportTo(beside.x, beside.y, beside.z);
            CastCheck.hit(test, passer.player(), mob, StoryReactions.HELPLESS, "洞中老人", () -> {
                passer.close();
                owner.close();
                test.succeed();
            });
        });
    }

    private static void cast(GameTestHelper test, StoryPlayer owner, int lane, boolean disciple,
                             java.util.function.BiConsumer<BequestScene, net.minecraft.world.entity.Mob> then) {
        var player = owner.player();
        var scene = new BequestScene[1];
        var opened = new RoadsideCase[1];
        String name = disciple ? "洞中老人的弟子" : "洞中老人";
        java.util.function.Supplier<java.util.Optional<net.minecraft.world.entity.Mob>> who = () ->
                MountainEncounters.actor(player, disciple ? opened[0].getDisciple() : opened[0].getActor());
        test.startSequence().thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(player).isPresent(), "等身体"))
                .thenExecute(() -> scene[0] = new BequestScene(player, REGION.east(lane * SPACING)))
                .thenWaitUntil(() -> test.assertTrue(scene[0].gate(), "等村口登记"))
                .thenExecute(() -> {
                    var s = scene[0];
                    test.assertTrue(s.place(), "山洞没放好");
                    test.assertTrue(s.meet(), "有村口与石榻却没有开场");
                    opened[0] = s.current();
                })
                .thenWaitUntil(() -> test.assertTrue(who.get().filter(HumanoidVisitors::ready).isPresent(),
                        "等" + name + "到场"))
                .thenExecute(() -> {
                    var mob = who.get().orElseThrow();
                    CastCheck.spawnedUnseen(test, mob, name);
                    then.accept(scene[0], mob);
                });
    }

    private static void checkDelivery(Run r, RoadsideCase paid) {
        var s = r.s;
        var player = s.player;
        var inventory = player.getInventory();
        var old = Gift.JADE.stack(paid);
        int first = BequestGoods.slot(player, old);
        r.expect(first >= 0 && !s.choose(paid, LastRequest.DELIVER), "人在山洞就交了佩");
        r.expect(StoryScrollChecks.count(player, StoryScrolls.BEQUEST) == 0, "还没送到就给了卷");
        inventory.removeItem(first, 1);
        r.expect(s.choose(paid, LastRequest.REPLACE), "原洞不能补佩");
        var reissued = s.history(paid.getActor());
        var replaced = Gift.JADE.stack(reissued);
        int slot = BequestGoods.slot(player, replaced);
        r.expect(slot >= 0 && reissued.getBequest().getSerial() > paid.getBequest().getSerial(), "补佩没换号");
        inventory.setItem(slot, old);
        s.move(BlockPos.of(paid.getBequest().getGate()).east());
        r.expect(!s.choose(reissued, LastRequest.DELIVER), "旧佩被核销");
        inventory.setItem(slot, replaced.copy());
        s.advance(paid.getBequest().getDue());
        r.expect(s.history(paid.getActor()).getBequest().getOverdue(), "第五日未欠约");
        var graves = new GraveVisits(s.store, new RivalVisit(s.store));
        graves.reconcileMood(player, s.view(), GraveMood.Mood.AT_PEACE);
        r.expect(player.hasEffect(GraveMood.EFFECT), "单独欠约未见低落");
        r.expect(s.choose(reissued, LastRequest.DELIVER), "迟交失败");
        r.expect(StoryScrollChecks.count(player, StoryScrolls.BEQUEST) == 1, "守约送到，弟子没代师父给卷");
        r.expect(StoryScrollChecks.extraMatches(player, StoryScrolls.BEQUEST, paid.getActor()), "弟子添头那一卷不对");
        graves.reconcileMood(player, s.view(), GraveMood.Mood.HOMESICK);
        r.expect(player.hasEffect(GraveMood.EFFECT), "迟交同时解除了离冢低落");
        graves.reconcileMood(player, s.view(), GraveMood.Mood.AT_PEACE);
        r.expect(!player.hasEffect(GraveMood.EFFECT), "守墓与欠约均解后仍低落");
        r.expect(!s.choose(reissued, LastRequest.DELIVER), "重复交佩");
        r.expect(StoryScrollChecks.count(player, StoryScrolls.BEQUEST) == 1, "再点交佩又给了卷");
        r.expect(BequestGoods.slot(player, replaced) < 0, "交佩后玩家仍有原件");
        r.expect(!BequestPromise.overdue(s.view().progress(), s.view().facts().ticks()), "交佩未解欠约");
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void declineOnlyGivesSignedNotes(GameTestHelper test) {
        run(test, NOTES_LANE, r -> {
            var s = r.s;
            var c = r.open(0);
            r.expect(s.choose(c, LastRequest.DECLINE), "无法推辞");
            var closed = s.history(c.getActor());
            r.expect(BequestGoods.slot(s.player, Gift.NOTES.stack(c)) >= 0 && !BequestPromise.owed(closed)
                    && closed.getBequest().getCreditedQi() == 0, "手札和传功兼得");
            r.expect(!s.choose(c, LastRequest.ACCEPT), "推辞后又受功");
            r.expect(StoryScrollChecks.count(s.player, StoryScrolls.BEQUEST) == 0, "辞了也给了卷");
        });
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void discipleOnlyAccusesAtBedsideAfterThreeDays(GameTestHelper test) {
        run(test, RETURN_LANE, r -> {
            var s = r.s;
            var c = r.open(BAD);
            r.expect(s.choose(c, LastRequest.DECLINE), "无法推辞");
            var left = s.history(c.getActor());
            r.expect(BequestGoods.slot(s.player, Gift.NOTES.stack(c)) < 0, "坏签拿到了手札");
            s.advance(left.getReturnAt() - 1);
            r.expect(!s.history(c.getActor()).getBequest().getWitnessedNote(), "弟子提前归咎");
            s.move(s.bell);
            s.advance(left.getReturnAt());
            r.expect(!s.history(c.getActor()).getBequest().getWitnessedNote(), "在村口就归咎");
            s.move(s.site.bedside());
            s.events.bequest.promise.tick(s.player, s.view());
            r.expect(s.history(c.getActor()).getReturnParty().equals(LastRequest.ACCUSER), "弟子重访未归咎");
        });
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void strikingTakesOnlyActualBundle(GameTestHelper test) {
        run(test, LOOT_LANE, r -> strike(r, 0, "looted"));
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void elderPalmWoundsChestAndKeepsBundle(GameTestHelper test) {
        run(test, STRUCK_LANE, r -> strike(r, BAD, "struck"));
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void emptyDonorStillOffersRefusal(GameTestHelper test) {
        run(test, EMPTY_LANE, r -> {
            var s = r.s;
            var c = r.open(0);
            var elder = LastRequest.elder(s.player, c).orElseThrow();
            var server = s.player.level().getServer();
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                    "meridian qi set " + elder.getStringUUID() + " 0");
            r.expect(!LastRequest.eligible(s.player, c) && !s.choose(c, LastRequest.ACCEPT), "无资仍可受功");
            r.expect(s.choose(c, LastRequest.DECLINE), "无资不能推辞");
        });
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void fullyOpenedStudentCanStillStrike(GameTestHelper test) {
        run(test, OPENED_LANE, r -> {
            var s = r.s;
            var server = s.player.level().getServer();
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                    "meridian opening complete " + s.player.getScoreboardName() + " all");
            var c = r.open(0);
            r.expect(!LastRequest.eligible(s.player, c) && !s.choose(c, LastRequest.ACCEPT), "全开仍可受功");
            attack(r, c, "looted");
        });
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void unchosenWalkerMeetsElderOnlyAfterMoving(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var player = owner.player();
        var scene = new BequestScene[1];
        var store = new StoryStore();
        store.ready(player, "");
        var tracker = new FallenCultivator(store);
        test.startSequence().thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(player).isPresent(), "等身体"))
                .thenExecute(() -> scene[0] = new BequestScene(player, REGION.east(WALK_LANE * SPACING)))
                .thenWaitUntil(() -> test.assertTrue(scene[0].gate(), "等村口登记"))
                .thenExecute(() -> {
                    var s = scene[0];
                    test.assertTrue(s.place(), "不能登记山洞");
                    s.advance(LoneStarRoad.REST);
                    s.move(s.site.bedside());
                    s.clock();
                    tracker.tick(player, s.view());
                    test.assertTrue(!s.current().hasBequest(), "原地开场");
                }).thenIdle(LoneStarRoad.SECOND).thenExecute(() -> {
                    try (owner) {
                        var s = scene[0];
                        s.clock();
                        s.turnAway();
                        player.awardStat(net.minecraft.stats.Stats.WALK_ONE_CM, LoneStarRoad.CM);
                        tracker.tick(player, s.view());
                        test.assertTrue(s.current().hasBequest(), "未选出身徒步入洞未见老人");
                    }
                }).thenSucceed();
    }

    /**
     * 附近没有山洞时起一座第二版：只落在视距外没生成过的新地上（见 FreshGround），要几刻选址；
     * 落成后嵌进地形、登记、可走，榻边挂着空展示框，占的区块量地前都没生成过。
     */
    @GameTest(maxTicks = TIMEOUT * 4, environment = ENV)
    public void searchRaisesSecondCaveOnFreshGround(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var player = owner.player();
        var found = new MountainRetreats.Site[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(player).isPresent(), "等身体"))
                .thenExecute(() -> {
                    var s = new BequestScene(player, REGION.east(SLOPE_LANE * SPACING).south(FRESH_LANE));
                    s.move(s.bell.west());
                    MountainRetreats.get(player.level()).search(player);
                }).thenWaitUntil(() -> {
                    var site = MountainRetreats.get(player.level()).nearby(player.blockPosition())
                            .filter(at -> at.version() == MountainRetreats.VERSION
                                    && at.mouth().distSqr(player.blockPosition()) > (double) FRESH_MIN * FRESH_MIN);
                    test.assertTrue(site.isPresent(), "视距外还没起出山洞");
                    found[0] = site.get();
                }).thenExecute(() -> {
                    try (owner) {
                        var level = player.level();
                        var site = found[0];
                        var origin = site.mouth().subtract(MountainRetreats.MOUTH);
                        var box = PropSites.footprint(level, MountainRetreats.TEMPLATE, origin);
                        var fresh = FreshGround.get(level);
                        for (var chunk : FreshGround.chunks(box, 0)) {
                            test.assertTrue(fresh.storyGenerated(chunk), "山洞占的区块不是剧情量地时新生成的 " + chunk);
                            level.getChunk(chunk.x(), chunk.z());
                        }
                        test.assertTrue(site.walkable(level), "起出的山洞走不进去");
                        var frame = MountainRetreats.frame(level, site);
                        test.assertTrue(frame.isPresent() && frame.get().getItem().isEmpty(), "榻边没挂空展示框");
                    }
                }).thenSucceed();
    }

    /**
     * 新洞的老人坐在石榻上、面朝洞口；这一案的青玉佩在榻边展示框里，老人身上不另揣一枚。
     * 玩家挤到他身上也推不走；存档往返以后还坐着，框里还是同一案的那一枚，不会多出第二枚。
     */
    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void elderSitsOnBedAndFramedJadeIsTheOnlyOne(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var player = owner.player();
        var scene = new BequestScene[1];
        var opened = new RoadsideCase[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(player).isPresent(), "等身体"))
                .thenExecute(() -> scene[0] = new BequestScene(player, REGION.east(SEAT_LANE * SPACING)))
                .thenWaitUntil(() -> test.assertTrue(scene[0].gate(), "等村口登记"))
                .thenExecute(() -> {
                    var r = new Run(test, scene[0]);
                    var s = r.s;
                    var level = player.level();
                    var c = r.open(0);
                    opened[0] = c;
                    var elder = LastRequest.elder(player, c).orElseThrow();
                    seated(r, elder);
                    var jade = Gift.JADE.stack(c);
                    r.expect(jade.is(GraveItems.OLD_JADE), "玉佩还是绿宝石");
                    r.expect(MountainRetreats.framed(level, s.site, jade), "这一案的玉佩不在榻边框里");
                    r.expect(!BequestGoods.carries(elder, jade), "框里有了，老人身上又揣了一枚");
                    r.expect(!MountainRetreats.hangJade(level, s.site, jade), "框里有玉还能再挂一枚");
                    MountainRetreats.get(level).register(level, s.origin);
                    var frames = level.getEntitiesOfClass(net.minecraft.world.entity.decoration.ItemFrame.class,
                            new net.minecraft.world.phys.AABB(s.site.at(MountainRetreats.FRAME)).inflate(1));
                    r.expect(frames.size() == 1, "重登记多挂了展示框：" + frames.size());
                    var frame = MountainRetreats.frame(level, s.site).orElseThrow();
                    var copy = (net.minecraft.world.entity.decoration.ItemFrame) reload(level, frame);
                    r.expect(BequestGoods.same(copy.getItem(), jade) && copy.getPos().equals(frame.getPos()),
                            "存档往返后框里不是同一案的玉佩");
                    seated(r, (net.minecraft.world.entity.Mob) reload(level, elder));
                    // 玩家走近、挤到他身上。
                    s.move(s.site.elder());
                }).thenIdle(LoneStarRoad.SECOND * 2).thenExecute(() -> {
                    try (owner) {
                        var r = new Run(test, scene[0]);
                        seated(r, LastRequest.elder(player, opened[0]).orElseThrow());
                    }
                }).thenSucceed();
    }

    /** 没跟老人说话先把框里的玉佩摘下：先拿着，老人开口时认下，照常受功交佩；框留空不补。 */
    @GameTest(maxTicks = RECEIPT_TIMEOUT, environment = ENV)
    public void jadeTakenBeforeTalkingIsStillTheCaseJade(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var player = owner.player();
        var scene = new BequestScene[1];
        var original = new RoadsideCase[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(player).isPresent(), "等身体"))
                .thenExecute(() -> scene[0] = new BequestScene(player, REGION.east(EARLY_LANE * SPACING)))
                .thenWaitUntil(() -> test.assertTrue(scene[0].gate(), "等村口登记"))
                .thenExecute(() -> {
                    var r = new Run(test, scene[0]);
                    var s = r.s;
                    var level = player.level();
                    var c = r.open(BAD);
                    original[0] = c;
                    var frame = MountainRetreats.frame(level, s.site).orElseThrow();
                    var taken = frame.getItem().copy();
                    frame.setItem(net.minecraft.world.item.ItemStack.EMPTY);
                    player.getInventory().add(taken);
                    r.expect(LastRequest.eligible(player, c), "先摘下玉佩就不让受功了");
                    r.expect(s.choose(c, LastRequest.ACCEPT), "先摘下玉佩不能应下");
                }).thenWaitUntil(settled(test, scene, original, "等传功收场"))
                .thenExecute(() -> {
                    try (owner) {
                        var r = new Run(test, scene[0]);
                        var s = r.s;
                        var paid = s.history(original[0].getActor());
                        var jade = Gift.JADE.stack(paid);
                        r.expect(BequestGoods.slot(player, jade) >= 0 && BequestPromise.owed(paid), "先摘的那枚没认作本案的佩");
                        r.expect(player.getInventory().countItem(GraveItems.OLD_JADE) == 1, "多出了第二枚玉佩");
                        var frame = MountainRetreats.frame(player.level(), s.site).orElseThrow();
                        r.expect(frame.getItem().isEmpty(), "框里补了一枚");
                    }
                }).thenSucceed();
    }

    /** 老档拿到的绿宝石玉佩：认出是这一案的，换成青玉佩，案号序号照旧。 */
    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void legacyEmeraldJadeIsRecognisedAndUpgraded(GameTestHelper test) {
        run(test, LEGACY_LANE, r -> {
            var s = r.s;
            var c = r.open(0);
            var jade = Gift.JADE.stack(c);
            var emerald = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.EMERALD);
            emerald.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    jade.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA));
            emerald.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                    jade.get(net.minecraft.core.component.DataComponents.CUSTOM_NAME));
            s.player.getInventory().add(emerald);
            int slot = BequestGoods.slot(s.player, jade);
            r.expect(slot >= 0 && net.minecraft.world.item.ItemStack.isSameItemSameComponents(
                    s.player.getInventory().getItem(slot), jade), "老档绿宝石玉佩没认出或没换成青玉佩");
            r.expect(s.player.getInventory().countItem(net.minecraft.world.item.Items.EMERALD) == 0, "绿宝石还留着");
            var plain = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.EMERALD);
            r.expect(!BequestGoods.same(plain, jade), "普通绿宝石也认作玉佩");
        });
    }

    private static void seated(Run r, net.minecraft.world.entity.Mob elder) {
        var seat = net.minecraft.world.phys.Vec3.atBottomCenterOf(r.s.site.elder());
        r.expect(elder.position().horizontalDistance() > 0 && elder.position().subtract(seat).horizontalDistance() < 0.3
                && Math.abs(elder.getY() - seat.y) < 0.2, "老人没在石榻上：" + elder.position() + " 应在 " + seat);
        r.expect(elder.entityTags().contains(StoryPoses.PREFIX + StoryPoses.CAMPFIRE), "老人没坐着");
        r.expect(Math.abs(net.minecraft.util.Mth.wrapDegrees(elder.getYRot() - MountainRetreats.ELDER_YAW)) < 1,
                "老人没朝洞口：" + elder.getYRot());
        r.expect(elder.isNoAi(), "老人会自己走开");
    }

    private static net.minecraft.world.entity.Entity reload(net.minecraft.server.level.ServerLevel level,
                                                          net.minecraft.world.entity.Entity entity) {
        var reporter = net.minecraft.util.ProblemReporter.DISCARDING;
        var out = net.minecraft.world.level.storage.TagValueOutput.createWithContext(reporter, level.registryAccess());
        entity.saveWithoutId(out);
        var in = net.minecraft.world.level.storage.TagValueInput.create(reporter, level.registryAccess(),
                out.buildResult());
        return net.minecraft.world.entity.EntityType.create(entity.getType(), in, level,
                net.minecraft.world.entity.EntitySpawnReason.LOAD).orElseThrow();
    }

    private static void strike(Run r, int roll, String ending) {
        attack(r, r.open(roll), ending);
    }

    private static void attack(Run r, RoadsideCase c, String ending) {
        var s = r.s;
        var mob = LastRequest.elder(s.player, c).orElseThrow();
        AttackEntityCallback.EVENT.invoker().interact(s.player, s.player.level(), InteractionHand.MAIN_HAND, mob, null);
        var closed = s.history(c.getActor());
        r.expect(closed.getEnding().equals(ending) && closed.getBequest().getCreditedQi() == 0, "夺包串支");
        r.expect((BequestGoods.slot(s.player, Gift.BUNDLE.stack(c)) >= 0) == ending.equals("looted"), "行李归属错误");
    }
}
