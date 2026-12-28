package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.server.FameRules.Visitor;
import dev.kizuna.meridian.story.server.SectRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * 名声招来的访客：没名气不排；有名气到期就有人从远处走来；挑战者点到为止、赢了入账并可指点结人情；
 * 慕名的行商备一卷没学过的卷、好价成交记人情、不买就走远消失；赏金客先喊话，动手就接进来犯轻场，打到三成血以下退走、赏格涨。
 */
public final class FameVisitsGameTest {
    private static final int LIMIT = 3600;
    private static final int APART = 20480;
    private static final int LANE = 512;
    private static final int CHUNKS = 5;
    private static final java.util.Map<UUID, java.util.List<long[]>> FORCED = new java.util.HashMap<>();
    private static final Identifier COPPER = Identifier.parse("meridian_currency:copper_cash");

    private static FameVisits fame() {
        return StoryChat.fame;
    }

    static GameTestSequence ready(GameTestHelper test, StoryPlayer person, int lane) {
        return PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(StoryChat.wuxia.records.read(person.player()).isPresent(),
                        "等待剧情进度"))
                .thenExecute(() -> {
                    stand(test, person.player(), lane);
                    // 测试玩家进服是创造模式，调度对创造模式的人一律不排，切回生存。
                    person.player().setGameMode(GameType.SURVIVAL);
                    test.getLevel().getServer().getCommands().performPrefixedCommand(
                            test.getLevel().getServer().createCommandSourceStack().withSuppressedOutput(),
                            "time set noon");
                })
                // 区块已经生成好，但要外圈也在后台载完，这一圈才推进实体；没载完来人站着不走。
                .thenWaitUntil(BackgroundWait.until(test, () -> {
                    for (long[] chunk : FORCED.getOrDefault(person.player().getUUID(), java.util.List.of())) {
                        test.assertTrue(test.getLevel().isPositionEntityTicking(
                                new BlockPos((int) chunk[0] << 4, 64, (int) chunk[1] << 4)),
                                "来路区块还没推进实体：" + chunk[0] + "," + chunk[1]);
                    }
                }));
    }

    static boolean deeds(ServerPlayer player, int morality, int... deltas) {
        return StoryChat.wuxia.records.change(player, (journey, day) -> {
            var builder = journey.toBuilder().setMorality(morality);
            for (int i = 0; i < deltas.length; i++) {
                builder.putLedger("test/" + i + "/act", WuxiaEntry.newBuilder().setDelta(deltas[i]).build());
            }
            return Optional.of(builder.build());
        });
    }

    private static Supplier<Boolean> waiting(ServerPlayer player) {
        return () -> fame().stage(player).filter(FameVisits.Stage.WAITING::equals).isPresent();
    }

    private static void click(GameTestHelper test, ServerPlayer player, int option) {
        var selection = fame().selection(player, option);
        test.assertTrue(selection.isPresent(), "没有给出选项");
        test.assertTrue(fame().choose(player, selection.get()).isPresent(), "选项没被受理");
    }

    /**
     * 真从远处走来、真打过一场的人，手势要真的起播。12-10 录像查出：关 AI 时身上留着走路的速度，PA 当他一直在走，
     * 活计和手势全被吞掉；只拿原地生成的人测剪辑（FameActsGameTest）看不出来。
     */
    private static void played(GameTestHelper test, Mob guest, Visitor visitor, String act) {
        String clip = FameActs.gestureClip(visitor, act);
        test.assertTrue(dev.kizuna.playeranimation.mobs.MobAnimationServer.snapshot(guest).stream()
                .anyMatch(request -> request.hasPlay() && request.getPlay().getAnimationId().equals(clip)),
                "手势没起播：" + clip);
    }

    private static Mob guest(GameTestHelper test, ServerPlayer player) {
        UUID id = fame().guest(player).orElseThrow();
        return (Mob) test.getLevel().getEntity(id);
    }

    @GameTest(maxTicks = LIMIT)
    public void nobodyComesToTheUnknown(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person, 0)
                .thenIdle(200)
                .thenExecute(() -> {
                    var view = StoryChat.wuxia.records.read(person.player());
                    test.assertTrue(view.isPresent(), "剧情进度没了");
                    test.assertTrue(fame().guest(person.player()).isEmpty(), "没名气也来了人");
                    leave(test, person);
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT + FameVisits.IGNORED_TICKS + 400)
    public void anUnansweredVisitorWaitsThreeMinutesThenSaysGoodbye(GameTestHelper test) {
        // 玩家在跟前没答话：头三分钟他一直等着，到点说一句告辞才走。
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        test.onEachTick(person::tickConnection);
        ready(test, person, 9)
                .thenExecute(() -> test.assertTrue(deeds(person.player(), 30, 10, 10, 8), "账没写进去"))
                .thenWaitUntil(() -> test.assertTrue(fame().record(person.player())
                        .map(record -> record.getNextAt() > 0).orElse(false), "有名气却没排期"))
                .thenExecute(() -> fame().dueNow(person.player()))
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), "到期了没人走来"))
                .thenIdle(3_500)
                .thenExecute(() -> test.assertTrue(waiting(person.player()).get(), "不到三分钟就走了"))
                .thenWaitUntil(() -> test.assertTrue(fame().guest(person.player()).isEmpty(), "过了三分钟还没走"))
                .thenExecute(() -> {
                    test.assertTrue(said(person, ".ignored") == 1, "走前没说告辞的话");
                    leave(test, person);
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT + FameVisits.HUNTER_PATIENCE + 400)
    public void bountyHunterWaitsAMinuteAndPressesOnceBeforeStriking(GameTestHelper test) {
        // 赏金客喊完话：半分钟催一句，催完按钮照样能点；满一分钟才动手，动手以后点旧按钮说得清缘由。
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var pay = new java.util.concurrent.atomic.AtomicReference<StoryChat.Selection>();
        test.onEachTick(person::tickConnection);
        ready(test, person, 13)
                .thenExecute(() -> fame().force(person.player(), Visitor.BOUNTY_HUNTER))
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), "赏金客没走到"))
                .thenExecute(() -> {
                    person.player().addEffect(new MobEffectInstance(MobEffects.RESISTANCE, -1, 4));
                    pay.set(fame().selection(person.player(), FameVisits.ACCEPT).orElseThrow());
                })
                .thenIdle(500)
                .thenExecute(() -> test.assertTrue(waiting(person.player()).get() && said(person, ".press") == 0,
                        "不到半分钟就催了或动手了"))
                .thenIdle(200)
                .thenExecute(() -> test.assertTrue(waiting(person.player()).get() && said(person, ".press") == 1,
                        "过了半分钟该恰好催一句：" + said(person, ".press")))
                .thenIdle(400)
                .thenExecute(() -> test.assertTrue(waiting(person.player()).get() && said(person, ".press") == 1
                        && fame().selection(person.player(), FameVisits.ACCEPT).equals(Optional.of(pay.get())),
                        "不到一分钟就动手了、又催了或换了按钮"))
                .thenWaitUntil(() -> test.assertTrue(fame().stage(person.player())
                        .filter(FameVisits.Stage.FIGHTING::equals).isPresent(), "满一分钟没动手"))
                .thenExecute(() -> {
                    var old = new net.minecraft.nbt.CompoundTag();
                    old.putString("session", pay.get().nonce());
                    old.putLong("revision", pay.get().revision());
                    old.putInt("option", pay.get().option());
                    new net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket(StoryChat.ACTION,
                            Optional.of(old)).handle(person.player().connection);
                    test.assertTrue(person.heard("screen.meridian_story.choice_changed"), "动手后点付钱，没说事情有变化");
                    leave(test, person);
                }).thenSucceed();
    }

    /** 他说过几回以这个尾巴结尾的台词。 */
    private static long said(StoryPlayer person, String suffix) {
        return person.packets().filter(dev.kizuna.meridian.taunts.fabric.BubblePayload.class::isInstance)
                .map(dev.kizuna.meridian.taunts.fabric.BubblePayload.class::cast)
                .filter(bubble -> bubble.line().getContents()
                        instanceof net.minecraft.network.chat.contents.TranslatableContents text
                        && text.getKey().endsWith(suffix)).count();
    }

    @GameTest(maxTicks = LIMIT)
    public void renownSchedulesAVisitorWhoWalksUpWhenDue(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person, 1)
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(deeds(player, 30, 10, 10, 8), "账没写进去");
                })
                // 名气到初闻：下一次检查就排上第一拨，并且在若干在线日后。
                .thenWaitUntil(() -> test.assertTrue(fame().record(person.player())
                        .map(record -> record.getNextAt() > 0).orElse(false), "有名气却没排期"))
                .thenExecute(() -> fame().dueNow(person.player()))
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), "到期了没人走来"))
                .thenExecute(() -> {
                    var player = person.player();
                    var guest = guest(test, player);
                    test.assertTrue(guest.distanceTo(player) <= HumanoidApproaches.Plan.DEFAULT.stopWithin() + 1,
                            "到了却离得远：" + guest.distanceTo(player));
                    var record = fame().record(player).orElseThrow();
                    test.assertTrue(record.getWave() == 1 && record.getNextAt() > 0, "来人没记一拨：" + record);
                    guest.discard();
                    leave(test, person);
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void challengerSparsToThreeTouchesAndOwesAFavourWhenTaught(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var taught = new java.util.concurrent.atomic.AtomicReference<Mob>();
        ready(test, person, 2)
                .thenExecute(() -> fame().force(person.player(), Visitor.CHALLENGER))
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), "挑战者没走到"))
                .thenWaitUntil(() -> played(test, guest(test, person.player()), Visitor.CHALLENGER, "arrive"))
                .thenExecute(() -> {
                    var player = person.player();
                    click(test, player, FameVisits.ACCEPT);
                    test.assertTrue(fame().stage(player).filter(FameVisits.Stage.SPARRING::equals).isPresent(),
                            "应战后没开打");
                    var challenger = guest(test, player);
                    for (int hit = 0; hit < FameSpar.HITS; hit++) {
                        // 同一刻连打会被受击无敌帧吞掉后两下：每下前清掉无敌帧。
                        challenger.invulnerableTime = 0;
                        challenger.hurtServer(test.getLevel(), player.damageSources().playerAttack(player), 1.0F);
                    }
                })
                .thenWaitUntil(() -> test.assertTrue(fame().stage(person.player())
                        .filter(FameVisits.Stage.AFTER::equals).isPresent(), "三下打中没判赢"))
                .thenWaitUntil(() -> played(test, guest(test, person.player()), Visitor.CHALLENGER, "concede"))
                .thenExecute(() -> {
                    var player = person.player();
                    var ledger = StoryChat.wuxia.records.read(player).orElseThrow().getLedgerMap();
                    test.assertTrue(ledger.keySet().stream().anyMatch(key -> key.endsWith("/spar_won")),
                            "切磋赢了没入账：" + ledger.keySet());
                    var challenger = guest(test, player);
                    taught.set(challenger);
                    click(test, player, FameVisits.TEACH);
                    var record = fame().record(player).orElseThrow();
                    test.assertTrue(record.getFavorsOrDefault(Visitor.CHALLENGER.key, 0) == 1, "指点后没记人情");
                    test.assertTrue(fame().guest(player).isEmpty(), "指点完还占着来客位");
                })
                // 先播完认输、作别手势再转身走远（FameActs.leave）。
                .thenWaitUntil(() -> test.assertTrue(HumanoidVisitors.withdrawing(taught.get()),
                        "指点完、手势播完没告辞走远"))
                .thenExecute(() -> {
                    var challenger = taught.get();
                    person.player().setGameMode(GameType.SPECTATOR);
                    awaitGone(test, person, challenger);
                });
    }

    /** 低真气那条看多久。 */
    private static final int RING_WATCH = 200;

    /** 应战、等挑战者摆开架势：返回开打时他站的地方（圈心）。 */
    private static GameTestSequence sparring(GameTestHelper test, StoryPlayer person, int lane,
                                             java.util.concurrent.atomic.AtomicReference<BlockPos> center) {
        return ready(test, person, lane)
                .thenExecute(() -> fame().force(person.player(), Visitor.CHALLENGER))
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), "挑战者没走到"))
                .thenWaitUntil(() -> played(test, guest(test, person.player()), Visitor.CHALLENGER, "arrive"))
                .thenExecute(() -> {
                    var player = person.player();
                    // 玩家不能被打输：这几条只看出圈怎么判。
                    player.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, -1, 4));
                    click(test, player, FameVisits.ACCEPT);
                    var challenger = guest(test, player);
                    center.set(challenger.blockPosition());
                    test.assertTrue(challenger.hasHome() && challenger.getHomePosition().equals(center.get())
                            && challenger.getHomeRadius() == FameSpar.RING, "应战后挑战者没设活动范围");
                });
    }

    private static double fromCenter(Entity entity, BlockPos center) {
        double dx = entity.getX() - (center.getX() + 0.5);
        double dz = entity.getZ() - (center.getZ() + 0.5);
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static void moveTo(GameTestHelper test, Entity entity, BlockPos center, double east) {
        BlockPos column = center.offset((int) Math.ceil(east), 0, 0);
        BlockPos ground = test.getLevel().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
        entity.teleportTo(ground.getX() + 0.5, ground.getY(), ground.getZ() + 0.5);
    }

    @GameTest(maxTicks = LIMIT)
    public void challengerLowOnQiStaysInsideTheRing(GameTestHelper test) {
        // 12-12 实拍：挑战者真气见底就退，退出 16 格比试作废。设了圈以后低真气 200 刻里不出圈、离玩家不过 16 格。
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var center = new java.util.concurrent.atomic.AtomicReference<BlockPos>();
        var challenger = new java.util.concurrent.atomic.AtomicReference<Mob>();
        double[] farthest = {0, 0};
        int[] watched = {0};
        sparring(test, person, 5, center)
                .thenExecute(() -> {
                    challenger.set(guest(test, person.player()));
                    emptyQi(test, challenger.get());
                })
                .thenWaitUntil(() -> {
                    var player = person.player();
                    var mob = challenger.get();
                    boolean sparring = fame().stage(player).filter(FameVisits.Stage.SPARRING::equals).isPresent();
                    if (sparring) {
                        farthest[0] = Math.max(farthest[0], fromCenter(mob, center.get()));
                        farthest[1] = Math.max(farthest[1], mob.distanceTo(player));
                        if (watched[0] % 20 == 0) {
                            org.slf4j.LoggerFactory.getLogger("meridian_story/test").info(
                                    "低真气挑战者 第 {} 刻：离圈心 {} 离玩家 {} 在走 {}", watched[0],
                                    String.format("%.2f", fromCenter(mob, center.get())),
                                    String.format("%.2f", mob.distanceTo(player)), !mob.getNavigation().isDone());
                        }
                    }
                    // 比完了（他三下打中玩家）也停：只要不是出圈或走开收的场。
                    if (sparring && ++watched[0] < RING_WATCH) {
                        throw test.assertionException(net.minecraft.network.chat.Component.literal("还在看"));
                    }
                })
                .thenExecute(() -> {
                    org.slf4j.LoggerFactory.getLogger("meridian_story/test").info(
                            "低真气挑战者看了 {} 刻：离圈心最远 {}，离玩家最远 {}", watched[0],
                            String.format("%.2f", farthest[0]), String.format("%.2f", farthest[1]));
                    test.assertTrue(farthest[0] <= FameSpar.RING + FameSpar.RING_SLACK,
                            "低真气挑战者退出了圈：离圈心最远 " + farthest[0]);
                    test.assertTrue(farthest[1] <= 16, "低真气挑战者离玩家超过 16 格：" + farthest[1]);
                    var ledger = StoryChat.wuxia.records.read(person.player()).orElseThrow().getLedgerMap();
                    test.assertTrue(ledger.keySet().stream().noneMatch(key -> key.endsWith("/spar_won")),
                            "他没出圈却判了玩家赢");
                    leave(test, person);
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void challengerOutOfTheRingConcedes(GameTestHelper test) {
        // 用户 12-13 定：挑战者自己出了圈算他认输，玩家赢，播认栽收势；活动范围放开。
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var center = new java.util.concurrent.atomic.AtomicReference<BlockPos>();
        sparring(test, person, 6, center)
                .thenExecute(() -> {
                    var player = person.player();
                    moveTo(test, player, center.get(), 0);
                    moveTo(test, guest(test, player), center.get(), FameSpar.RING + FameSpar.RING_SLACK + 1);
                })
                .thenWaitUntil(() -> test.assertTrue(fame().stage(person.player())
                        .filter(FameVisits.Stage.AFTER::equals).isPresent(), "挑战者出圈没判玩家赢"))
                .thenWaitUntil(() -> played(test, guest(test, person.player()), Visitor.CHALLENGER, "concede"))
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(!guest(test, player).hasHome(), "比完了活动范围没放开");
                    var ledger = StoryChat.wuxia.records.read(player).orElseThrow().getLedgerMap();
                    test.assertTrue(ledger.keySet().stream().anyMatch(key -> key.endsWith("/spar_won")),
                            "出圈判赢没入账：" + ledger.keySet());
                    guest(test, player).discard();
                    leave(test, person);
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void playerOutOfTheRingLeavesItUnfinished(GameTestHelper test) {
        // 玩家自己出了圈仍算没比完：不入账，挑战者告辞，活动范围放开。
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var center = new java.util.concurrent.atomic.AtomicReference<BlockPos>();
        var challenger = new java.util.concurrent.atomic.AtomicReference<Mob>();
        sparring(test, person, 7, center)
                .thenExecute(() -> {
                    var player = person.player();
                    challenger.set(guest(test, player));
                    moveTo(test, challenger.get(), center.get(), 0);
                    moveTo(test, player, center.get(), FameSpar.RING + FameSpar.RING_SLACK + 1);
                })
                .thenWaitUntil(() -> test.assertTrue(fame().stage(person.player()).isEmpty(), "玩家出圈没收场"))
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(!challenger.get().hasHome(), "没比完活动范围没放开");
                    var ledger = StoryChat.wuxia.records.read(player).orElseThrow().getLedgerMap();
                    test.assertTrue(ledger.keySet().stream().noneMatch(key -> key.endsWith("/spar_won")),
                            "玩家出圈却判了赢");
                    challenger.get().discard();
                    leave(test, person);
                }).thenSucceed();
    }

    private static void emptyQi(GameTestHelper test, Mob mob) {
        // 内腔、外壁都清空，等同真气见底。
        var lumen = dev.kizuna.meridian.protocol.pb.MeridianMessages.DebugQi.newBuilder()
                .setMode(dev.kizuna.meridian.protocol.pb.MeridianMessages.DebugQiMode.SET_INVENTORY)
                .setAmount(0).setDensity(0.01).build();
        for (var request : java.util.List.of(lumen, lumen.toBuilder().setWall(true /* wall */).build())) {
            var status = dev.kizuna.meridian.humanoid.fabric.HumanoidHealthHost.debugQi(mob, request);
            test.assertTrue(status == dev.kizuna.meridian.protocol.pb.MeridianMessages.FailureCode
                    .FAILURE_CODE_UNSPECIFIED, "清空挑战者真元失败：" + status);
        }
    }

    private static void awaitGone(GameTestHelper test, StoryPlayer person, Entity guest) {
        // 玩家转旁观（谁也看不见它）以后它才消失。
        if (guest.isRemoved()) {
            test.assertTrue(guest.getRemovalReason() == Entity.RemovalReason.DISCARDED, "不是走远消失的");
            leave(test, person);
            test.succeed();
            return;
        }
        test.runAfterDelay(1, () -> awaitGone(test, person, guest));
    }

    @GameTest(maxTicks = LIMIT)
    public void admirerSellsAnUnlearnedScrollAtAGoodPrice(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person, 3)
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(deeds(player, 70, 10, 10), "账没写进去");
                    player.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(COPPER), 64));
                    player.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(COPPER), 64));
                    fame().force(player, Visitor.ADMIRER);
                })
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), "行商没走到"))
                .thenWaitUntil(() -> played(test, guest(test, person.player()), Visitor.ADMIRER, "arrive"))
                .thenExecute(() -> {
                    var player = person.player();
                    var peddler = guest(test, player);
                    test.assertTrue(FamePack.isDown(peddler) || peddler.getMainHandItem().is(FamePack.PACK),
                            "走到跟前，担子既不在肩上也不在地上");
                    var price = FameVisits.admirerPrice(player);
                    test.assertTrue(price.units() < FameVisits.ADMIRER_SCROLL_COPPER,
                            "侠义的人在慕名行商那里没得好价：" + price);
                    int before = scrolls(player);
                    click(test, player, FameVisits.ACCEPT);
                    test.assertTrue(scrolls(player) == before + 1, "买了却没拿到卷");
                    var record = fame().record(player).orElseThrow();
                    test.assertTrue(record.getFavorsOrDefault(Visitor.ADMIRER.key, 0) == 1, "买过没记人情");
                    test.assertTrue(fame().guest(player).isEmpty(), "成交后没告辞");
                    leave(test, person);
                }).thenSucceed();
    }

    /** 师门亲授的卷不在外面卖：行商的货里挑不出苇间三卷。 */
    @GameTest(maxTicks = LIMIT)
    public void admirerNeverCarriesSectTaughtVolumes(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        test.startSequence().thenWaitUntil(() -> {
            // 身体载好以前什么都学不了，货单是空的，等它有货再看。
            var goods = FameVisits.stockable(person.player());
            test.assertTrue(!goods.isEmpty(), "行商没货可挑");
            test.assertTrue(goods.stream().noneMatch(item ->
                    SectHouse.VOLUMES.contains(item.scroll().volume().getId())), "行商还带着师门亲授的卷");
        }).thenExecute(person::close).thenSucceed();
    }

    /** 外传以后：到了日子执事从远处走来，问一句给三个回法；认下就停课，他走远，不再来第二回。 */
    @GameTest(maxTicks = LIMIT)
    public void stewardWalksUpAsksOnceAndSuspendsLessons(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person, STEWARD_LANE)
                .thenExecute(() -> {
                    var sect = StoryChat.wuxia.sect;
                    test.assertTrue(sect.change(person.player(), (record, now) -> Optional.of(record.toBuilder()
                            .setSect(SectRules.BAIWEI).setStewardAt(1).build())), "没排上执事");
                })
                .thenWaitUntil(() -> test.assertTrue(StoryChat.wuxia.steward.waiting(person.player().getUUID())
                        .isPresent(), "执事没走到"))
                .thenExecute(() -> {
                    var player = person.player();
                    var offer = person.offers(WuxiaRoad.ACTION).getLast();
                    test.assertTrue(offer.buttons().size() == SectRules.Answer.values().length, "没给三个回法");
                    var steward = (Mob) player.level().getEntity(StoryChat.wuxia.steward.waiting(player.getUUID())
                            .orElseThrow());
                    person.choose(offer, SectRules.Answer.ADMIT.ordinal());
                    test.assertTrue(!steward.getOffhandItem().isEmpty() && !steward.getMainHandItem().isEmpty(),
                            "记账时手里没有册子和笔");
                    var now = StoryChat.wuxia.sect.read(player).orElseThrow();
                    test.assertTrue(now.record().getLeaks() == 1 && now.record().getStewardAt() == 0
                            && now.record().getSuspendedUntil() == now.day() + SectRules.SUSPENSION_DAYS,
                            "认下以后没停课：" + now.record());
                    test.assertTrue(StoryChat.wuxia.steward.waiting(player.getUUID()).isEmpty(), "答完他没告辞");
                    leave(test, person);
                }).thenSucceed();
    }

    /** 执事问着话，玩家进了下界：他不留在原地，账改日再问。 */
    @GameTest(maxTicks = LIMIT)
    public void stewardDoesNotStayBehindWhenYouChangeDimension(GameTestHelper test) {
        stewardGoes(test, STEWARD_LANE + 1, FameVisitsGameTest::toNether);
    }

    /** 执事问着话，玩家一下到了很远的地方（死后在远处重生）：他也不留在原地。 */
    @GameTest(maxTicks = LIMIT)
    public void stewardDoesNotStayBehindWhenYouRespawnFarAway(GameTestHelper test) {
        stewardGoes(test, STEWARD_LANE + 2, player -> {
            // 他那一片不再有人撑着，和真重生以后一样可能正在卸载。
            release(test, player);
            player.setNoGravity(true /* noGravity */);
            player.teleportTo(player.getX(), 200, player.getZ() - 1000);
        });
    }

    private static void stewardGoes(GameTestHelper test, int lane, java.util.function.Consumer<ServerPlayer> away) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var steward = new java.util.concurrent.atomic.AtomicReference<Mob>();
        ready(test, person, lane)
                .thenExecute(() -> test.assertTrue(StoryChat.wuxia.sect.change(person.player(), (record, now) ->
                        Optional.of(record.toBuilder().setSect(SectRules.BAIWEI).setStewardAt(1).build())), "没排上执事"))
                .thenWaitUntil(() -> test.assertTrue(StoryChat.wuxia.steward.waiting(person.player().getUUID())
                        .isPresent(), "执事没走到"))
                .thenExecute(() -> {
                    var player = person.player();
                    steward.set((Mob) player.level().getEntity(StoryChat.wuxia.steward.waiting(player.getUUID())
                            .orElseThrow()));
                    away.accept(player);
                })
                .thenWaitUntil(() -> test.assertTrue(StoryChat.wuxia.steward.waiting(person.player().getUUID())
                        .isEmpty(), "人走了，这趟还没作罢"))
                .thenExecute(() -> {
                    test.assertTrue(steward.get().getRemovalReason() == Entity.RemovalReason.DISCARDED,
                            "执事还留在原地：" + steward.get().getRemovalReason());
                    var now = StoryChat.wuxia.sect.read(person.player()).orElseThrow();
                    test.assertTrue(now.record().getStewardAt() > now.ticks() && now.record().getLeaks() == 0,
                            "没改日再来：" + now.record());
                    leave(test, person);
                }).thenSucceed();
    }

    private static final int STEWARD_LANE = 40;

    /** 挑战者等着回话，玩家进了下界：他不留在原地。 */
    @GameTest(maxTicks = LIMIT)
    public void visitorDoesNotStayBehindWhenYouChangeDimension(GameTestHelper test) {
        guestGoes(test, STEWARD_LANE + 3, false /* sparring */, FameVisitsGameTest::toNether);
    }

    /** 比试比到一半，玩家进了下界：没比完，挑战者也不留在原地。 */
    @GameTest(maxTicks = LIMIT)
    public void sparringPartnerDoesNotStayBehindWhenYouChangeDimension(GameTestHelper test) {
        guestGoes(test, STEWARD_LANE + 4, true /* sparring */, FameVisitsGameTest::toNether);
    }

    /** 挑战者等着回话，玩家死后在远处重生：他身边那一片没人撑着了，也不留在原地。 */
    @GameTest(maxTicks = LIMIT)
    public void visitorDoesNotStayBehindWhenYouRespawnFarAway(GameTestHelper test) {
        guestGoes(test, STEWARD_LANE + 5, false /* sparring */, player -> {
            release(test, player);
            player.setNoGravity(true /* noGravity */);
            player.teleportTo(player.getX(), 200, player.getZ() - 1000);
        });
    }

    private static void toNether(ServerPlayer player) {
        var nether = player.level().getServer().getLevel(net.minecraft.world.level.Level.NETHER);
        player.setNoGravity(true /* noGravity */);
        player.teleportTo(nether, player.getX(), 100, player.getZ(), java.util.Set.of(), 0, 0, true /* resetCamera */);
    }

    private static void guestGoes(GameTestHelper test, int lane, boolean sparring,
                                  java.util.function.Consumer<ServerPlayer> away) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var challenger = new java.util.concurrent.atomic.AtomicReference<Mob>();
        ready(test, person, lane)
                .thenExecute(() -> fame().force(person.player(), Visitor.CHALLENGER))
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), "挑战者没走到"))
                .thenExecute(() -> {
                    var player = person.player();
                    challenger.set(guest(test, player));
                    if (sparring) {
                        click(test, player, FameVisits.ACCEPT);
                    }
                    away.accept(player);
                })
                .thenWaitUntil(() -> test.assertTrue(fame().guest(person.player()).isEmpty(), "人走了，这趟还没作罢"))
                .thenExecute(() -> {
                    test.assertTrue(challenger.get().getRemovalReason() == Entity.RemovalReason.DISCARDED,
                            "访客还留在原地：" + challenger.get().getRemovalReason());
                    var ledger = StoryChat.wuxia.records.read(person.player()).orElseThrow().getLedgerMap();
                    test.assertTrue(ledger.keySet().stream().noneMatch(key -> key.endsWith("/spar_won")),
                            "没比完却判了输赢");
                    leave(test, person);
                }).thenSucceed();
    }

    private static int scrolls(ServerPlayer player) {
        int count = 0;
        for (var stack : player.getInventory().getNonEquipmentItems()) {
            if (stack.getItem() instanceof dev.kizuna.meridian.technique.fabric.TechniqueScrollItem) {
                count += stack.getCount();
            }
        }
        return count;
    }

    /** 赏金客挨的伤里实际落到血上的比例，上一下量出来的；起步按全额算。 */
    private static final float[] HIT_TAKEN = {1F};

    @GameTest(maxTicks = LIMIT)
    public void bountyHunterShoutsFightsAndBacksOffWhenBroken(GameTestHelper test) {
        HIT_TAKEN[0] = 1F;
        var beaten = new java.util.concurrent.atomic.AtomicReference<Mob>();
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person, 4)
                .thenExecute(() -> fame().force(person.player(), Visitor.BOUNTY_HUNTER))
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), "赏金客没走到"))
                .thenWaitUntil(() -> played(test, guest(test, person.player()), Visitor.BOUNTY_HUNTER, "arrive"))
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(CrisisEncounters.current(player).map(record -> !record.hasPending())
                            .orElse(false), "喊话时就开打了");
                    // 只验赏金客被打退：玩家挨打不能死，死了这一拨就按「玩家死在来人手里」收场。
                    player.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, -1, 4));
                    player.addEffect(new MobEffectInstance(MobEffects.REGENERATION, -1, 4));
                    beaten.set(guest(test, player));
                    click(test, player, FameVisits.DECLINE);
                    test.assertTrue(fame().stage(player).filter(FameVisits.Stage.FIGHTING::equals).isPresent(),
                            "动手后没接进来犯");
                    test.assertTrue(CrisisEncounters.current(player).map(record -> record.hasPending()
                            && record.getPending().getRoadRequest() > 0).orElse(false), "来犯轻场没排上");
                })
                .thenWaitUntil(() -> {
                    // 类人的血量跟着身体走，直接 setHealth 会被同步回去：每十刻真打一下（一成血，留时间让身体把血量同步过来），打到三成以下为止。
                    var player = person.player();
                    var id = fame().guest(player);
                    if (id.isPresent() && test.getLevel().getEntity(id.get()) instanceof Mob hunter
                            && hunter.isAlive() && hunter.getHealth() > hunter.getMaxHealth() * 0.3F
                            && test.getTick() % 10 == 0) {
                        // 不带击退的伤害，免得一下下把他推出视线被算成甩开。
                        // 身体会吃掉大半伤害（一成血的伤只掉零点二），按上一下实际掉的血折算，每下掉一成左右。
                        hunter.invulnerableTime = 0;
                        float before = hunter.getHealth();
                        // 身体减伤时有时无（12-10 iz：连着几下只掉一成的二十分之一，下一下整整吃满直接打死）：
                        // 封顶到「全额吃下也还剩两成血」，两成在三成退走线下面，吃满也只会打残不会打死。
                        // 「全额」也不可靠（12-13 yk：九点四五血挨四点六五的一下直接打死，掉的血比伤还多）：
                        // 每下的伤再封到一成半血，快到线上时一下下小步往下压，不靠一记大的越线。
                        float amount = Math.min(Math.min(hunter.getMaxHealth() * 0.1F / HIT_TAKEN[0],
                                hunter.getHealth() - hunter.getMaxHealth() * 0.2F), hunter.getMaxHealth() * 0.15F);
                        boolean hurt = hunter.hurtServer(test.getLevel(), test.getLevel().damageSources().generic(),
                                amount);
                        float taken = (before - hunter.getHealth()) / amount;
                        if (taken > 0.01F) {
                            HIT_TAKEN[0] = Math.min(1F, taken);
                        }
                        org.slf4j.LoggerFactory.getLogger("meridian_story/test").info(
                                "赏金客挨打 hurt={} 伤 {} 血 {}/{} 距离 {}", hurt, amount, hunter.getHealth(), hunter.getMaxHealth(),
                                hunter.distanceTo(player));
                    }
                    test.assertTrue(id.isEmpty(), "打残了没退走");
                })
                .thenExecute(() -> {
                    var record = fame().record(person.player()).orElseThrow();
                    test.assertTrue(record.getBounty() == 2, "打退后赏格没涨：" + record.getBounty());
                    test.assertTrue(record.getLastLethalWave() == record.getWave(), "拿命来的这一拨没记");
                })
                .thenWaitUntil(() -> played(test, beaten.get(), Visitor.BOUNTY_HUNTER, "yield"))
                .thenExecute(() -> leave(test, person)).thenSucceed();
    }

    /** 榜文和赏金客对得上：偏邪只有告诫，不来人；邪极贴了悬赏，照榜来的才肯来。 */
    @GameTest(maxTicks = LIMIT)
    public void bountyHunterComesOnlyWhenTheBoardSaysBounty(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person, 22)
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(deeds(player, -40, -10, -10, -10, -10, -10, -10, -10, -10, -10), "账没写进去");
                    test.assertTrue(StoryFabric.boards.notice(player).orElseThrow().kind()
                            == dev.kizuna.meridian.story.server.BoardRules.Kind.WARNING, "偏邪贴的不是告诫");
                    test.assertFalse(StoryFabric.boards.wanted(player), "告诫算成了悬赏");
                    // 头一拨先记成挑战者来过：眼下这一拨只剩赏金客可抽。
                    test.assertTrue(fame().waved(player, Visitor.CHALLENGER), "记录没写进去");
                    fame().dueNow(player);
                })
                .thenIdle(200)
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(fame().guest(player).isEmpty(), "榜上只是告诫，却来了人");
                    test.assertTrue(deeds(player, -70, -10, -10, -10, -10, -10, -10, -10, -10, -10), "账没写进去");
                    test.assertTrue(StoryFabric.boards.wanted(player), "邪极没贴悬赏");
                    fame().dueNow(player);
                })
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), "贴了悬赏，赏金客没来"))
                .thenExecute(() -> {
                    test.assertTrue(guest(test, person.player()).getMainHandItem().is(TownSabers.STEEL_SABER),
                            "来的不是赏金客");
                    guest(test, person.player()).discard();
                    leave(test, person);
                }).thenSucceed();
    }

    // ---- 苦主 ----

    /** 账上添一案抢书：roadside/{@code number}，十个在线日以前的事。 */
    private static void robbed(GameTestHelper test, ServerPlayer player, int number) {
        // 这一案按早就传开的算：头一遍写进去会按没有旁人判成没人知道，再写一遍盖掉。
        StoryChat.wuxia.records.change(player, (journey, day) -> Optional.of(journey.toBuilder()
                .putLedger("roadside/" + number + "/wrested", WuxiaEntry.newBuilder().setDelta(-10)
                        .setReason("fallen.wrested").build()).build()));
        test.assertTrue(StoryChat.wuxia.records.change(player, (journey, day) -> Optional.of(journey.toBuilder()
                .putLedger("roadside/" + number + "/wrested", WuxiaEntry.newBuilder().setDelta(-10).setNominal(-10)
                        .setReason("fallen.wrested").setAt(-10 * WuxiaRules.DAY).build()).build())), "案子没写进去");
        // 住处就在脚下：苦主只到住处和城镇来。
        player.setRespawnPosition(new ServerPlayer.RespawnConfig(net.minecraft.world.level.storage.LevelData.RespawnData
                .of(player.level().dimension(), player.blockPosition(), 0, 0), true /* forced */), false /* message */);
    }

    private static boolean booked(ServerPlayer player, String act) {
        return StoryChat.wuxia.records.read(player).orElseThrow().getLedgerMap()
                .containsKey("aggrieved/roadside/7/" + act);
    }

    private static boolean hired(ServerPlayer player) {
        return fame().record(player).orElseThrow().getFollowupsList().stream()
                .anyMatch(next -> next.getContext().equals("hired/roadside/7"));
    }

    @GameTest(maxTicks = LIMIT)
    public void aggrievedTakesBackTheVeryScrollAndNeverReturns(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var left = new java.util.concurrent.atomic.AtomicReference<Mob>();
        ready(test, person, 14)
                .thenExecute(() -> {
                    var player = person.player();
                    var stolen = dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase.newBuilder()
                            .setNumber(7).setScroll("meridian_villager:outer_scroll").build();
                    var item = dev.kizuna.meridian.technique.fabric.TechniqueScrollItems.scrolls().values().stream()
                            .findFirst().orElseThrow();
                    var scroll = new ItemStack(item);
                    scroll.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                            FallenCultivator.identity(player, stolen));
                    // 旁边放一卷同样的、不是那一案的：不能拿错。
                    player.getInventory().add(new ItemStack(item));
                    player.getInventory().add(scroll);
                    robbed(test, player, 7);
                })
                // 不点名、不到期：账上有这一案，他自己就来。
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), "苦主没上门"))
                .thenExecute(() -> {
                    var player = person.player();
                    left.set(guest(test, player));
                    test.assertTrue("fame_aggrieved".equals(left.get().getAttached(StorySkins.SKIN)), "来的不是苦主");
                    int before = scrolls(player);
                    click(test, player, FameVisits.GIVE_BACK);
                    test.assertTrue(scrolls(player) == before - 1 && FallenCultivator.holding(player, 7) < 0,
                            "还的不是那一卷");
                    test.assertTrue(booked(player, "returned") && !hired(player), "还了书没入账，或还去请人");
                    test.assertTrue(fame().record(player).orElseThrow().getGrievancesList().contains("roadside/7"),
                            "这一案没划掉");
                })
                .thenWaitUntil(() -> test.assertTrue(left.get().getMainHandItem().has(
                        net.minecraft.core.component.DataComponents.CUSTOM_DATA), "接过来的书没到他手上"))
                .thenWaitUntil(() -> test.assertTrue(left.get().getMainHandItem().isEmpty(), "书没揣进怀里"))
                .thenWaitUntil(() -> test.assertTrue(HumanoidVisitors.withdrawing(left.get()) || left.get().isRemoved(),
                        "了结以后没走"))
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(dev.kizuna.meridian.story.server.GrievanceRules.open(
                            StoryChat.wuxia.records.read(player).orElseThrow(), fame().record(player).orElseThrow())
                            .isEmpty(), "了结过的案子还会再来");
                    leave(test, person);
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void drivenAggrievedHiresAHunterWhoComesWithoutANotice(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var brother = new java.util.concurrent.atomic.AtomicReference<Mob>();
        ready(test, person, 15)
                .thenExecute(() -> robbed(test, person.player(), 7))
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), "苦主没上门"))
                .thenExecute(() -> {
                    var player = person.player();
                    brother.set(guest(test, player));
                    test.assertTrue(FallenCultivator.holding(player, 7) < 0, "身上不该有那卷书");
                    click(test, player, FameVisits.DECLINE);
                    test.assertTrue(booked(player, "driven") && hired(player), "赶走了没入账，或没去请人");
                    test.assertTrue(StoryFabric.boards.notice(player).isEmpty(), "对照不成立：已经有榜文了");
                })
                .thenWaitUntil(() -> test.assertTrue(HumanoidVisitors.withdrawing(brother.get())
                        || brother.get().isRemoved(), "赶走以后没走"))
                .thenExecute(() -> {
                    var player = person.player();
                    brother.get().discard();
                    // 赏金客只在路上来：撤掉住处，把他的日子提前。
                    player.setRespawnPosition(null, false /* message */);
                    test.assertTrue(fame().followupsNow(player), "日子没提前");
                })
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), "他请的人没来"))
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(guest(test, player).getMainHandItem().is(TownSabers.STEEL_SABER), "来的不是赏金客");
                    test.assertTrue(!hired(player), "人到了还挂在名单上");
                })
                .thenIdle(FameActs.POSTER_SHOW + 10)
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(guest(test, player).getOffhandItem().isEmpty(), "没有榜文，他却亮了榜");
                    guest(test, player).discard();
                    leave(test, person);
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void struckAggrievedRunsAndKillingHimIsBooked(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person, 16)
                .thenExecute(() -> robbed(test, person.player(), 7))
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), "苦主没上门"))
                .thenExecute(() -> {
                    var player = person.player();
                    var brother = guest(test, player);
                    brother.hurtServer(test.getLevel(), player.damageSources().playerAttack(player), 0.5F);
                })
                .thenWaitUntil(() -> test.assertTrue(fame().stage(person.player())
                        .filter(FameVisits.Stage.FLED::equals).isPresent(), "挨了打没跑"))
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(booked(player, "driven") && hired(player), "打跑了没照赶走算");
                    test.assertTrue(fame().selection(player, FameVisits.ACCEPT).isEmpty(), "跑了还能点选项");
                    var brother = guest(test, player);
                    brother.invulnerableTime = 0;
                    brother.die(player.damageSources().playerAttack(player));
                    test.assertTrue(booked(player, "slain"), "打死他没入账");
                    test.assertTrue(fame().guest(player).isEmpty(), "人死了还占着来客位");
                    test.assertTrue(fame().record(player).orElseThrow().getFollowupsList().size() == 1, "请了不止一位");
                    leave(test, person);
                }).thenSucceed();
    }

    // ---- 逐人：远处走来、挨打照人物反应（任务书 V012-G 三）；切磋里的那一下归切磋，这里是没应战时 ----

    @GameTest(maxTicks = LIMIT)
    public void castChallengerFightsBackWhenStruck(GameTestHelper test) {
        cast(test, 10, Visitor.CHALLENGER, StoryReactions.FIGHTER, "挑战者");
    }

    @GameTest(maxTicks = LIMIT)
    public void castAdmirerBegsThenFleesWhenStruck(GameTestHelper test) {
        cast(test, 11, Visitor.ADMIRER, StoryReactions.PLEADER, "慕名行商");
    }

    @GameTest(maxTicks = LIMIT)
    public void castBountyHunterFightsBackWhenStruck(GameTestHelper test) {
        cast(test, 12, Visitor.BOUNTY_HUNTER, StoryReactions.FIGHTER, "赏金客");
    }

    private static void cast(GameTestHelper test, int lane, Visitor visitor, String profile, String who) {
        CastCheck.watch();
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person, lane)
                .thenExecute(() -> {
                    var player = person.player();
                    if (visitor == Visitor.ADMIRER) {
                        test.assertTrue(deeds(player, 70, 10, 10), "账没写进去");
                    }
                    // 还手的人真打着了也别把人打死，打死就按「死在来人手里」收场。
                    player.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, -1, 4));
                    fame().force(player, visitor);
                })
                .thenWaitUntil(() -> test.assertTrue(waiting(person.player()).get(), who + "没走到"))
                .thenExecute(() -> {
                    var player = person.player();
                    var guest = guest(test, player);
                    var spawn = CastCheck.spawn(guest);
                    CastCheck.spawnedUnseen(test, guest, who);
                    test.assertTrue(spawn.nearest() >= HumanoidApproaches.Plan.DEFAULT.nearest() - 1,
                            who + "生成得太近：" + spawn.nearest());
                    CastCheck.hit(test, player, guest, profile, who, () -> {
                        guest.discard();
                        leave(test, person);
                        test.succeed();
                    });
                });
    }

    static void leave(GameTestHelper test, StoryPlayer person) {
        // 放掉本用例加的强制加载票，再让玩家下线。
        release(test, person.player());
        person.close();
    }

    private static void release(GameTestHelper test, ServerPlayer player) {
        for (long[] chunk : FORCED.getOrDefault(player.getUUID(), java.util.List.of())) {
            test.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false /* forced */);
        }
        FORCED.remove(player.getUUID());
    }

    private static void stand(GameTestHelper test, ServerPlayer player, int lane) {
        // 送到远处平地（不在村子、不在住处），四周区块先生成好：访客从 32–64 格外走来要读得到地面。
        BlockPos column = test.absolutePos(BlockPos.ZERO).offset(APART, 0, APART + lane * LANE);
        int chunkX = SectionPos.blockToSectionCoord(column.getX());
        int chunkZ = SectionPos.blockToSectionCoord(column.getZ());
        // GameTest 只推进结构所在区块的实体刻，远处的访客生成了也不会走；给这一圈区块加强制加载票，收场时放掉。
        var forced = new java.util.ArrayList<long[]>();
        for (int dx = -CHUNKS; dx <= CHUNKS; dx++) {
            for (int dz = -CHUNKS; dz <= CHUNKS; dz++) {
                test.getLevel().getChunk(chunkX + dx, chunkZ + dz);
                if (test.getLevel().setChunkForced(chunkX + dx, chunkZ + dz, true /* forced */)) {
                    forced.add(new long[] {chunkX + dx, chunkZ + dz});
                }
            }
        }
        FORCED.put(player.getUUID(), forced);
        BlockPos ground = test.getLevel().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
        player.teleportTo(ground.getX() + 0.5, ground.getY(), ground.getZ() + 0.5);
        player.level().getChunkSource().move(player);
    }
}
