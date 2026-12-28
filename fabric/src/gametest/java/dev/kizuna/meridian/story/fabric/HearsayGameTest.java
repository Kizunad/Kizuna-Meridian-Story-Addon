package dev.kizuna.meridian.story.fabric;

import dev.kizuna.backpack3d.protocol.StackCodec;
import dev.kizuna.backpack3d.protocol.pb.VolumeProtocol.SavedInventory;
import dev.kizuna.backpack3d.protocol.pb.VolumeProtocol.WearableSlot;
import dev.kizuna.backpack3d.protocol.pb.VolumeProtocol.WornWearable;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.server.NicknameRules.Arm;
import dev.kizuna.meridian.story.server.RumorRules;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastOutcome;
import dev.kizuna.meridian.technique.server.TechniqueCastEndReason;
import dev.kizuna.meridian.technique.server.TechniqueCastEnded;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.locale.Language;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 坏事有没有人看见（G-026）、外号（G-023）、说得出做过的事（G-024）：真世界里从记账一路核到外人眼里。 */
public final class HearsayGameTest {
    private static final int LIMIT = 1200;
    private static final String REASON = "town_keeper.slain_keeper";
    private static final int DELTA = -20;

    private static WuxiaEntry entry(ServerPlayer player, UUID victim) {
        return StoryChat.wuxia.records.read(player).orElseThrow()
                .getLedgerOrThrow("town_keeper/" + victim + "/slain_keeper");
    }

    /** 事迹账上这一笔外人知不知道。 */
    private static boolean told(ServerPlayer player, UUID victim) {
        return Timeline.deedsOf(player.level().getServer(), player.getUUID()).stream()
                .filter(deed -> deed.getTarget().equals(victim.toString())).findFirst().orElseThrow().getKnown();
    }

    private static int own(ServerPlayer player) {
        return StoryChat.wuxia.records.read(player).orElseThrow().getMorality();
    }

    private static Villager villager(GameTestHelper test, ServerPlayer player) {
        var villager = EntityTypes.VILLAGER.create(test.getLevel(), EntitySpawnReason.COMMAND);
        villager.setNoAi(true);
        villager.snapTo(player.getX() + 4, player.getY(), player.getZ(), 90, 0);
        test.getLevel().addFreshEntity(villager);
        return villager;
    }

    @GameTest(maxTicks = LIMIT)
    public void onlySurvivorsMakeAKillingKnown(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var witness = new Villager[1];
        var spread = new UUID[1];
        var hidden = new UUID[1];
        FameVisitsGameTest.ready(test, person, 17)
                .thenExecute(() -> witness[0] = villager(test, person.player()))
                .thenIdle(2)
                .thenExecute(() -> {
                    var player = person.player();
                    int before = own(player);
                    test.assertTrue(MerchantStandings.morality(player) == before, "对照不成立：开头两本账就不一样");

                    // 有活口：记进品德，外人还不知道；到了日子才传开。
                    var seen = UUID.randomUUID();
                    StoryKillings.record(player, REASON, seen, DELTA);
                    test.assertTrue(own(player) == before + DELTA, "品德没照记");
                    test.assertTrue(entry(player, seen).getWitnessesList().contains(witness[0].getStringUUID()),
                            "眼前的村民没算看见");
                    test.assertTrue(person.heard("story.meridian_story.hearsay.seen"), "没告诉本人有人看见");
                    test.assertTrue(MerchantStandings.morality(player) == before
                            && StoryEncounters.morality(player) == before, "还没传开，外人就知道了");
                    test.assertTrue(StoryEncounters.talkedOf(player).isEmpty(), "还没传开就有人说起");
                    test.assertFalse(told(player, seen), "还没传开，事迹账就当人人知道");

                    // 转过背去的隔墙不算；这里换成活口死了：没人知道。
                    witness[0].die(player.damageSources().playerAttack(player));
                    witness[0].discard();
                    test.assertTrue(entry(player, seen).getSecret(), "活口死了还会传开");

                    // 没有旁人：当场就是没人知道。
                    var unseen = UUID.randomUUID();
                    StoryKillings.record(player, REASON, unseen, DELTA);
                    test.assertTrue(entry(player, unseen).getSecret()
                            && person.heard("story.meridian_story.hearsay.unseen"), "没有旁人却不算没人看见");
                    test.assertTrue(own(player) == before + 2 * DELTA && MerchantStandings.morality(player) == before,
                            "没人看见的漏给了外人");

                    // 到了日子：划成老账，外人的态度跟着变，也说得出是哪件事。
                    var known = UUID.randomUUID();
                    StoryKillings.record(player, REASON, known, DELTA);
                    StoryChat.wuxia.records.change(player, (journey, day) -> Optional.of(journey.toBuilder()
                            .putLedger("town_keeper/" + known + "/slain_keeper", entry(player, known).toBuilder()
                                    .setSecret(false).setSpreadAt(1).build()).build()));
                    spread[0] = known;
                    hidden[0] = unseen;
                })
                .thenWaitUntil(() -> test.assertTrue(person.heard("story.meridian_story.hearsay.spread"),
                        "到了日子没传开"))
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(MerchantStandings.morality(player) == own(player) - 2 * DELTA,
                            "传开以后外人的态度没变 " + MerchantStandings.morality(player));
                    test.assertTrue(StoryEncounters.talkedOf(player).equals(Optional.of(REASON)), "说不出是哪件事");
                    test.assertTrue(told(player, spread[0]), "传开了，事迹账还瞒着");
                    test.assertFalse(told(player, hidden[0]), "没人看见的，事迹账说出去了");
                    FameVisitsGameTest.leave(test, person);
                }).thenSucceed();
    }

    /** 这些人当作遮着脸；别的人照旧读真存档，不相干的用例不受影响。 */
    private static final Set<UUID> COVERED = ConcurrentHashMap.newKeySet();

    static {
        var real = Faces.covered;
        Faces.covered = player -> COVERED.contains(player.getUUID()) || real.test(player);
    }

    private static SavedInventory wearing(GameTestHelper test, String layer) {
        return SavedInventory.newBuilder().addWornWearables(WornWearable.newBuilder()
                .setStackNbt(StackCodec.encode(new ItemStack(Items.BREAD), test.getLevel().registryAccess()))
                .addSlots(WearableSlot.newBuilder().setLayer(layer))).build();
    }

    @GameTest(maxTicks = 100)
    public void onlyTheFaceLayerHidesTheFace(GameTestHelper test) {
        var registries = test.getLevel().registryAccess();
        test.assertTrue(Faces.covers(wearing(test, "face"), registries), "面巾遮不住脸");
        test.assertFalse(Faces.covers(wearing(test, "head"), registries), "斗笠也算遮脸");
        test.assertFalse(Faces.covers(SavedInventory.getDefaultInstance(), registries), "什么都没戴也算遮脸");
        test.succeed();
    }

    @GameTest(maxTicks = LIMIT)
    public void aCoveredFaceIsAStranger(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        FameVisitsGameTest.ready(test, person, 20)
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(FameVisitsGameTest.deeds(player, -40, -20, -20), "账没写进去");
                    test.assertTrue(MerchantStandings.morality(player) == -40, "对照不成立：露着脸也认不出");
                    COVERED.add(player.getUUID());
                    test.assertTrue(StoryEncounters.stranger(player) && MerchantStandings.morality(player) == 0
                            && StoryEncounters.morality(player) == 0 && StoryEncounters.renown(player) == 0,
                            "蒙着脸，名声还跟着走");
                    villager(test, player);
                })
                .thenIdle(25)
                .thenExecute(() -> {
                    var player = person.player();
                    var victim = UUID.randomUUID();
                    StoryKillings.record(player, REASON, victim, DELTA);
                    test.assertTrue(entry(player, victim).getMasked() && !entry(player, victim).getSecret(),
                            "有人看见的蒙面人没记成蒙面");
                    test.assertTrue(person.heard("story.meridian_story.hearsay.masked"), "没告诉本人没被认出");
                    COVERED.remove(player.getUUID());
                    // 当着看见的人摘下来：认出来了，照常等着传开。
                })
                .thenWaitUntil(() -> test.assertTrue(person.heard("story.meridian_story.hearsay.bared"),
                        "当面摘了面巾还没被认出"))
                .thenExecute(() -> {
                    test.assertTrue(StoryChat.wuxia.records.read(person.player()).orElseThrow().getLedgerMap().values()
                            .stream().noneMatch(WuxiaEntry::getMasked), "认出来了账上还记着蒙面");
                    FameVisitsGameTest.leave(test, person);
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void aBreakthroughIsTalkedAbout(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        FameVisitsGameTest.ready(test, person, 21)
                .thenExecute(() -> {
                    var player = person.player();
                    var store = StoryKillings.store;
                    Breakthroughs.look(player);
                    var view = store.read(player).orElseThrow();
                    test.assertTrue(view.progress().getFame().getRealm() == view.facts().realm()
                            && view.progress().getFame().getRealmAt() == 0, "头一回看就当破了境");
                    // 上回看见时低一个境界：这一眼就是刚破境。
                    store.change(player, now -> now.progress().toBuilder().setFame(now.progress().getFame().toBuilder()
                            .setRealm(now.facts().realm() + 1)).build());
                    Breakthroughs.look(player);
                    test.assertTrue(store.read(player).orElseThrow().progress().getFame().getRealmAt() == 0,
                            "跌了境也当破境");
                    test.assertFalse(Breakthroughs.talked(player), "没破境就有人说");
                    long online = view.facts().ticks();
                    store.change(player, now -> now.progress().toBuilder().setFame(now.progress().getFame().toBuilder()
                            .setRealmAt(Math.max(1, online - 2 * dev.kizuna.meridian.story.server.FameRules.DAY))).build());
                })
                .thenExecute(() -> {
                    for (var who : StoryNotables.CAST) {
                        test.assertTrue(Language.getInstance().has(
                                "story.meridian_story.notable." + who + ".breakthrough"), who + " 没有话说");
                    }
                    FameVisitsGameTest.leave(test, person);
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void nicknameFollowsTheWeaponAndGoesOnTheBoard(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        FameVisitsGameTest.ready(test, person, 18)
                .thenExecute(() -> {
                    var player = person.player();
                    var names = StoryFabric.nicknames;
                    names.tell(player);
                    test.assertTrue(names.of(player).isEmpty(), "没名气就有了外号");
                    test.assertTrue(FameVisitsGameTest.deeds(player, 50, 20, 20, 20), "账没写进去");
                    // 真的出招结束那条线：手里拿着刀，出了三十来招。
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(TownSabers.STEEL_SABER));
                    for (int i = 0; i < 40; i++) {
                        TechniqueFabric.CAST_ENDED.invoker().onCastEnded(new TechniqueCastEnded(player.getUUID(),
                                "test/" + i, TechniqueCastEndReason.values()[0], CastOutcome.getDefaultInstance()));
                    }
                    names.save(player);
                    names.tell(player);
                    String saber = names.of(player).orElseThrow();
                    test.assertTrue(saber.startsWith("good.saber."), "使刀的好人叫成了 " + saber);
                    test.assertTrue(person.heard(Nicknames.KEY + "given"), "起了外号没告诉本人");
                    test.assertTrue(StoryFabric.boards.page(player).toString().contains(Nicknames.KEY + saber),
                            "榜文上没写外号");
                    names.count(player, Arm.SPEAR, 170);
                    names.save(player);
                    names.tell(player);
                    test.assertTrue(names.of(player).orElseThrow().startsWith("good.spear.")
                            && person.heard(Nicknames.KEY + "changed"), "换了兵器没改口 " + names.of(player));
                    FameVisitsGameTest.leave(test, person);
                }).thenSucceed();
    }

    @GameTest(maxTicks = 100)
    public void everyWeaponIsRecognised(GameTestHelper test) {
        // 铁剑在测试数据里另标成了刀和棍，这里用钻石剑。
        var held = Map.of(ItemStack.EMPTY, Arm.FIST, new ItemStack(Items.DIAMOND_SWORD), Arm.SWORD,
                new ItemStack(Items.IRON_AXE), Arm.AXE, new ItemStack(Items.BOW), Arm.BOW,
                new ItemStack(Items.MACE), Arm.HAMMER, new ItemStack(Items.IRON_SPEAR), Arm.SPEAR,
                new ItemStack(TownSabers.STEEL_SABER), Arm.SABER);
        held.forEach((stack, arm) -> test.assertTrue(Nicknames.arm(stack).equals(Optional.of(arm)),
                stack + " 认成了 " + Nicknames.arm(stack)));
        test.assertTrue(Nicknames.arm(new ItemStack(Items.BREAD)).isEmpty(), "面包也算兵器");
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void everyNameAndDeedHasItsWords(GameTestHelper test) {
        var words = Language.getInstance();
        for (var side : List.of("good", "evil", "mixed")) {
            for (int i = 1; i <= 2; i++) {
                for (var arm : Arm.values()) {
                    test.assertTrue(words.has(Nicknames.KEY + side + "." + arm.key + "." + i), side + arm.key + i);
                }
                test.assertTrue(words.has(Nicknames.KEY + side + ".plain." + i), side + " 缺泛称");
            }
        }
        for (var theme : List.of("good.rescue", "good.faith", "evil.kill", "evil.rob")) {
            test.assertTrue(words.has(Nicknames.KEY + theme + ".1") && words.has(Nicknames.KEY + theme + ".2"), theme);
        }
        for (var deed : RumorRules.DEEDS) {
            for (int i = 1; i <= RumorRules.DEED_VARIANTS; i++) {
                String key = RumorPapers.KEY + "paper.deed." + deed + "." + i;
                test.assertTrue(words.has(key), "缺 " + key);
            }
        }
        test.succeed();
    }
}
