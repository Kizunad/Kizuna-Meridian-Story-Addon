package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.peddler.PeddlerVisits;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Bequest;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaDeed;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import net.minecraft.world.phys.AABB;

public final class WuxiaLedgerTest {
    private static final int LIMIT = 1200;
    private static final int RELOG = 40;
    private static final int APTITUDE_45 = 1;
    private static final long NOW = 100 * WuxiaRules.DAY;
    private static final int SECOND_SERIAL = 2;

    /** 本人进度的江湖部分；读不到时给空，由断言报出来，不在测试序列里抛异常。 */
    private static Optional<WuxiaJourney> journey(ServerPlayer player) {
        return StoryChat.wuxia.records.read(player);
    }

    // ---- 选完出身给一次取向入口 ----

    @GameTest(maxTicks = LIMIT)
    public void pathOfferFollowsTheOriginCardOnce(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(!person.offers(WuxiaRoad.ACTION).isEmpty(), "选完出身没有给取向入口"))
                .thenExecute(() -> guard(test, () -> {
                    var paths = person.offers(WuxiaRoad.ACTION).getLast();
                    person.choose(paths, Path.KIN.ordinal());
                    var aptitudes = person.offers(WuxiaRoad.ACTION).getLast();
                    person.choose(aptitudes, APTITUDE_45);
                    var chosen = journey(person.player());
                    test.assertTrue(chosen.filter(j -> j.getPath().equals(Path.KIN.key)
                            && j.getAptitude() == WuxiaRules.APTITUDES.get(APTITUDE_45)
                            && j.getMorality() == Path.KIN.morality).isPresent(), "不在钟前也该能选定取向 " + chosen);
                    int before = person.offers(WuxiaRoad.ACTION).size();
                    StoryChat.wuxia.chosen(person.player());
                    test.assertTrue(person.offers(WuxiaRoad.ACTION).size() == before, "选过取向又问了一次");
                    person.close();
                })).thenSucceed();
    }

    // ---- 路遇收场入账：同案一次、重登不重复、同类三日只计一案 ----

    @GameTest(maxTicks = LIMIT)
    public void roadCasesBookOnceAndSurviveRelog(GameTestHelper test) {
        var id = StoryPlayer.offered(test, PhysiqueScene.ORDINARY);
        var person = new StoryPlayer[] {StoryPlayer.join(test, id)};
        var spared = new String[1];
        PhysiqueGameTest.choose(test, person[0], PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(journey(person[0].player()).isPresent(), "等待剧情进度"))
                .thenExecute(() -> guard(test, () -> {
            var player = person[0].player();
            var road = new Road(player);
            var debt = road.open(FathersDebt.KIND, Optional.empty());
            test.assertTrue(road.events.end(player, debt, "spared", "", 0), "少年案没收场");
            spared[0] = "roadside/" + debt.getNumber() + "/spared";
            var once = journey(player).orElse(WuxiaJourney.getDefaultInstance());
            test.assertTrue(once.getLedgerOrDefault(spared[0], null) != null
                    && once.getLedgerOrThrow(spared[0]).getDelta() == WuxiaDeeds.SPARE_YOUTH
                    && once.getMorality() == WuxiaDeeds.SPARE_YOUTH, "放过少年没有按 +10 入账 " + once);
            test.assertTrue(!road.events.end(player, debt, "spared", "", 0)
                    && journey(player).equals(Optional.of(once)), "同一案又收场入账");
            var again = road.open(FathersDebt.KIND, Optional.empty());
            road.events.end(player, again, "spared", "", 0);
            var capped = journey(player).orElse(WuxiaJourney.getDefaultInstance());
            var key = "roadside/" + again.getNumber() + "/spared";
            test.assertTrue(capped.getMorality() == WuxiaDeeds.SPARE_YOUTH && capped.containsLedger(key)
                    && capped.getLedgerOrThrow(key).getDelta() == 0, "三日内同类善行计了两案 " + capped);
            var crate = road.open(EscortCart.KIND, Optional.of("owner"));
            road.events.end(player, crate, "withdraw", "", 0);
            var returned = journey(player).orElse(WuxiaJourney.getDefaultInstance());
            test.assertTrue(returned.getMorality() == WuxiaDeeds.SPARE_YOUTH + WuxiaDeeds.RETURN_CRATE
                    && returned.getRecent(returned.getRecentCount() - 1).getReason().equals("escort_cart.returned"),
                    "原箱已到货主手里却没按归还计 " + returned);
            person[0].close();
        })).thenExecuteAfter(RELOG, () -> person[0] = StoryPlayer.join(test, id))
                .thenWaitUntil(() -> test.assertTrue(journey(person[0].player()).isPresent(), "等待重登"))
                .thenExecute(() -> guard(test, () -> {
                    var back = journey(person[0].player()).orElse(WuxiaJourney.getDefaultInstance());
                    test.assertTrue(back.getMorality() == WuxiaDeeds.SPARE_YOUTH + WuxiaDeeds.RETURN_CRATE
                            && back.getLedgerCount() == 3 && back.containsLedger(spared[0]), "重登后账变了 " + back);
                    person[0].close();
                })).thenSucceed();
    }

    // ---- 杀货郎入账：每个货郎一笔，原版流浪商人和不是玩家杀的不算 ----

    @GameTest(maxTicks = LIMIT)
    public void killingThePeddlerCostsMorality(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(journey(person.player()).isPresent(), "等待剧情进度"))
                .thenExecute(() -> guard(test, () -> {
                    var player = person.player();
                    var level = test.getLevel();
                    int before = journey(player).orElseThrow().getMorality();
                    // 原版流浪商人：玩家杀了不记。
                    var plain = EntityTypes.WANDERING_TRADER.create(level, EntitySpawnReason.COMMAND);
                    plain.snapTo(test.absolutePos(new BlockPos(1, 1, 1)), 0, 0);
                    level.addFreshEntity(plain);
                    plain.hurtServer(level, level.damageSources().playerAttack(player), Float.MAX_VALUE);
                    test.assertTrue(journey(player).orElseThrow().getMorality() == before, "杀原版流浪商人记了品德");
                    // 货郎不是玩家杀的（摔死、怪打死）：不记。
                    var fell = peddler(test, 2);
                    // 虚空的伤害会按身体总量放大，留出余地才不越界。
                    fell.hurtServer(level, level.damageSources().fellOutOfWorld(), Float.MAX_VALUE / 1024);
                    test.assertTrue(journey(player).orElseThrow().getMorality() == before, "货郎不是玩家杀的也记了");
                    // 玩家杀了货郎：记 −20，缘由是杀货郎。
                    var first = peddler(test, 3);
                    first.hurtServer(level, level.damageSources().playerAttack(player), Float.MAX_VALUE);
                    var once = journey(player).orElseThrow();
                    String key = WuxiaDeeds.PEDDLER + "/" + first.getUUID() + "/" + WuxiaDeeds.KILLED;
                    test.assertTrue(once.getMorality() == before + WuxiaDeeds.KILL_PEDDLER
                            && once.containsLedger(key)
                            && once.getRecent(once.getRecentCount() - 1).getReason().equals("peddler.killed"),
                            "杀货郎没有按 −20 入账 " + once);
                    // 再杀一个：同样记一笔，不受同类三日一案的限制。
                    var second = peddler(test, 4);
                    second.hurtServer(level, level.damageSources().playerAttack(player), Float.MAX_VALUE);
                    test.assertTrue(journey(player).orElseThrow().getMorality() == before + 2 * WuxiaDeeds.KILL_PEDDLER,
                            "第二个货郎没记");
                    level.getEntitiesOfClass(ItemEntity.class, test.getBounds()).forEach(ItemEntity::discard);
                    person.close();
                })).thenSucceed();
    }

    private static WanderingTrader peddler(GameTestHelper test, int x) {
        var spot = test.absolutePos(new BlockPos(x, 1, 1));
        test.assertTrue(PeddlerVisits.arrive(test.getLevel(), spot), "货郎落不了脚");
        return test.getLevel().getEntitiesOfClass(WanderingTrader.class, new AABB(spot), PeddlerVisits::peddler)
                .getFirst();
    }

    // ---- 首段旧档迁入正式账 ----

    @GameTest(maxTicks = LIMIT)
    public void legacyJourneyMigratesOnTheNextBooking(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(journey(person.player()).isPresent(), "等待剧情进度"))
                .thenExecute(() -> guard(test, () -> {
            var player = person.player();
            var legacy = WuxiaJourney.newBuilder()
                    .setPath(Path.DEBT.key)
                    .setAptitude(Path.DEBT.aptitude)
                    .setMorality(Path.DEBT.morality - WuxiaRules.FARE)
                    .setIntroduced(true /* introduced */)
                    .addBooked("opening/debt")
                    .addBooked("ferry_fare/keep")
                    .addRecent(WuxiaDeed.newBuilder().setDeed("opening/debt").setDelta(Path.DEBT.morality))
                    .addRecent(WuxiaDeed.newBuilder().setDeed("ferry_fare/keep").setDelta(-WuxiaRules.FARE))
                    .build();
            var road = new Road(player);
            test.assertTrue(road.store.change(player, view -> view.progress().toBuilder().setWuxia(legacy).build()),
                    "写不进首段旧档");
            var debt = road.open(FathersDebt.KIND, Optional.empty());
            road.events.end(player, debt, "spared", "", 0);
            var moved = journey(player).orElse(WuxiaJourney.getDefaultInstance());
            test.assertTrue(moved.getBookedCount() == 0 && moved.containsLedger("opening/debt")
                    && moved.containsLedger("ferry_fare/keep"), "旧账没迁进正式账 " + moved);
            test.assertTrue(moved.getMorality() == legacy.getMorality() + WuxiaDeeds.SPARE_YOUTH,
                    "迁移时把旧账又加了一遍 " + moved.getMorality());
            test.assertTrue(WuxiaRules.decided(moved, WuxiaRules.FERRY_FARE)
                    && WuxiaRules.settle(moved, WuxiaRules.Fare.REFUND).isEmpty(), "迁移后证钱又能改选");
            test.assertTrue(moved.getRecent(0).getReason().equals("opening.debt"), "旧的缘由没补上语言键");
            person.close();
        })).thenSucceed();
    }

    // ---- 分值表覆盖到的各类旧案 ----

    @GameTest(maxTicks = LIMIT)
    public void scoreTableCoversTheOldCases(GameTestHelper test) {
        var empty = Progress.getDefaultInstance();
        test.assertTrue(delta(WuxiaDeeds.closed(empty, roadCase("", 1), "rescued", NOW), "roadside/1/rescued")
                == WuxiaDeeds.RESCUE, "救下伤者不是 +8");
        test.assertTrue(delta(WuxiaDeeds.closed(empty, roadCase("", 2), "wrested", NOW), "roadside/2/wrested")
                == WuxiaDeeds.ROB_SCROLL, "抢卷不是 −10");
        var calmed = WuxiaDeeds.closed(empty, roadCase(FranticCultivator.KIND, 3), "calmed", NOW);
        test.assertTrue(calmed.equals(empty), "走火同道收场按表无分，不该入账");
        var ring = WuxiaDeeds.closed(empty, roadCase(VillageRing.KIND, 4), "won", NOW);
        test.assertTrue(ring.equals(empty), "按约赢擂按表无分，不该入账");
        var held = roadCase(LastRequest.KIND, 5).toBuilder()
                .setBequest(Bequest.newBuilder().setSerial(1)).build();
        var handed = held.toBuilder().setBequest(held.getBequest().toBuilder().setDelivered(true)).build();
        test.assertTrue(delta(WuxiaDeeds.delivered(empty, held, handed, NOW), "roadside/5/delivered")
                == WuxiaDeeds.FULFIL_BEQUEST, "原佩交到弟子手里不是 +12");
        var replaced = handed.toBuilder().setBequest(handed.getBequest().toBuilder().setSerial(SECOND_SERIAL)).build();
        var heldReplacement = replaced.toBuilder().setBequest(replaced.getBequest().toBuilder().setDelivered(false))
                .build();
        test.assertTrue(WuxiaDeeds.delivered(empty, heldReplacement, replaced, NOW).equals(empty),
                "补领的新佩也入了账");
        test.succeed();
    }

    private static void guard(GameTestHelper test, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException error) {
            test.fail(error.toString());
        }
    }

    private static int delta(Progress progress, String key) {
        var entry = progress.getWuxia().getLedgerOrDefault(key, null);
        return entry == null ? Integer.MIN_VALUE : entry.getDelta();
    }

    private static RoadsideCase roadCase(String kind, long number) {
        return RoadsideCase.newBuilder().setNumber(number).setKind(kind).setActor(UUID.randomUUID().toString()).build();
    }

    /** 测试用的路遇：直接以当前进度开一案，再走正式的收场。 */
    private static final class Road {
        final StoryStore store = new StoryStore();
        final MountainEncounters events = new MountainEncounters(store);
        private final ServerPlayer player;

        Road(ServerPlayer player) {
            this.player = player;
            store.ready(player, PhysiqueScene.ORDINARY);
        }

        RoadsideCase open(String kind, Optional<String> crateHolder) {
            var road = store.read(player).map(view -> view.progress().getRoadside())
                    .orElseThrow(() -> new IllegalStateException("读不到剧情进度"));
            var scene = MountainEncounters.scene(player, road, kind, player.blockPosition());
            crateHolder.ifPresent(scene::setCrateHolder);
            var c = scene.build();
            if (!events.open(player, road, c)) {
                throw new IllegalStateException("开不了测试案");
            }
            return c;
        }
    }
}
