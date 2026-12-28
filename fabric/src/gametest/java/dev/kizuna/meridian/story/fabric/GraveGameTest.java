package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.human.fabric.HumanRevivalLines;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.fabric.StoryRaidFixture;
import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.origin.fabric.OriginNetworking;
import dev.kizuna.meridian.origin.fabric.Origins;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.GraveKeeper;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.OriginQuest;
import dev.kizuna.meridian.story.server.OriginGoals;
import dev.kizuna.meridian.story.server.StoryProgress;
import dev.kizuna.meridian.taunts.fabric.BubblePayload;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

public final class GraveGameTest {
    // 一座冢整地 47×42 列、落格 30996，约 33000 小件；铺设每刻保底 64 件（见 PavingBudget），一座不过约 520 刻。
    // 全服共用每刻的额度、先来先用：这一批同时建六座，不过约 3100 刻，其余留给选址（等候选区块在后台生成，按真实时间走）。
    private static final int TIMEOUT = 5000;
    private static final int DAY_COUNT = 5;
    private static final int SETTLE = 40;
    private static final int DISTANT = 100;
    private static final int SEARCH = 2000;
    private static final double LETHAL_HP = 10_000;
    /** 轻轻一下：周前辈挨三下也死不了。 */
    private static final float LIGHT_BLOW = 1.0F;
    private static final String ORIGIN = GraveVisits.ORIGIN;
    private static final String WUXIA = "story.meridian_story.wuxia.";

    @GameTest(maxTicks = TIMEOUT)
    public void firstFragmentRevealsTheDeathQuest(GameTestHelper test) {
        // 守墓人的长线：头一回从周前辈手里接过断刃，长线记成已透露、村里那桩旧闻开起来；
        // 他临走说出陈茶那一句，目标包只报一次透露，当前是去村里打听。
        var owner = keeper(test);
        var player = owner.player();
        var site = GraveSite.get(player.level());
        int[] guest = new int[1];
        selected(test, owner).thenWaitUntil(() -> GoalChecks.baseline(test, owner, OriginGoals.GRAVE_KEEPER))
                .thenWaitUntil(() -> test.assertTrue(record(owner).getDelivered() == GraveItems.GIFTS.size(), "等待开局"))
                .thenExecute(() -> {
                    test.assertTrue(!quest(owner).getRevealed(), "开局就透露了");
                    move(owner, site.guest().east(DISTANT));
                    selectLot(owner, site, "friend");
                    StoryRaidFixture.passDay(player);
                }).thenExecuteAfter(SETTLE, () -> move(owner, site.guest().east(1)))
                .thenWaitUntil(() -> test.assertTrue(arrived(owner), "旧识未走到 " + where(owner)))
                .thenExecute(() -> {
                    guest[0] = actor(owner).getId();
                    answer(test, owner, 0);
                })
                .thenWaitUntil(() -> test.assertTrue(quest(owner).getRevealed(), "接了断刃没透露"))
                .thenExecute(() -> {
                    test.assertTrue(record(owner).getLastFragment() == record(owner).getVisits(), "透露了却没记断刃");
                    test.assertTrue(owner.state(GraveQuest.RUMOR_LINE).getChapter().equals(GraveQuest.RUMOR_CHAPTER),
                            "村里那桩旧闻没开起来");
                    var hint = Component.translatable("story.meridian_story.grave_quest.hint");
                    test.assertTrue(owner.packets().filter(BubblePayload.class::isInstance)
                            .map(BubblePayload.class::cast)
                            .anyMatch(bubble -> bubble.entityId() == guest[0] && hint.equals(bubble.line())),
                            "周前辈没说陈茶那一句");
                })
                .thenWaitUntil(() -> GoalChecks.unveiled(test, owner, OriginGoals.GRAVE_KEEPER, "rumor"))
                .thenExecute(owner::close).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void deathAndRelogRetainAbsenceAndSwordSerial(GameTestHelper test) {
        var owner = keeper(test);
        var first = owner.player();
        var serial = new String[1];
        var rejoined = new StoryPlayer[1];
        selected(test, owner).thenWaitUntil(() -> test.assertTrue(
                record(owner).getDelivered() == GraveItems.GIFTS.size(), "等待遗物交付")).thenExecute(() -> {
                    first.setGameMode(GameType.SURVIVAL);
                    serial[0] = record(owner).getSwordSerial();
                    move(owner, GraveSite.get(first.level()).guest().east(DISTANT));
                    for (int day = 0; day < DAY_COUNT; day++) {
                        StoryRaidFixture.passDay(first);
                    }
                }).thenWaitUntil(() -> test.assertTrue(first.hasEffect(GraveMood.EFFECT), "等待离冢状态"))
                .thenExecute(() -> respawn(test, first))
                .thenWaitUntil(() -> {
                    var player = first.level().getServer().getPlayerList().getPlayer(first.getUUID());
                    test.assertTrue(player != null, "复活玩家没有登记");
                    test.assertTrue(player != first, "旧死亡实体未替换");
                    // 内存连接没有网络轮询，推进正式玩家网络刻，让 Healing 将复活身体同步到红心。
                    player.doTick();
                    test.assertTrue(player.isAlive(), "新实体血量 " + player.getHealth() + "，位置 " + player.position());
                    test.assertTrue(!player.isSpectator(), "复活玩家进入了旁观模式");
                    test.assertTrue(Origins.chosen(player).isPresent(), "复活后缺少出身");
                    var clock = CrisisEncounters.current(player).orElseThrow().getOnlineTicks();
                    var grave = StoryProgress.read(new PhysiqueScene(player).body()).getGrave();
                    test.assertTrue(grave.getSwordSerial().equals(serial[0]), "复活丢失剑号");
                    test.assertTrue(player.hasEffect(GraveMood.EFFECT),
                            "复活未续离冢状态，在线钟 " + clock + "，上次守候 " + grave.getLastVigil());
                })
                .thenExecute(owner::close)
                .thenExecuteAfter(SETTLE, () -> rejoined[0] = StoryPlayer.join(test, first.getUUID()))
                .thenWaitUntil(() -> {
                    var grave = record(rejoined[0]);
                    test.assertTrue(grave.getSwordSerial().equals(serial[0]), "重登改变剑号");
                    test.assertTrue(grave.getDelivered() == GraveItems.GIFTS.size(), "重登刷新领取权");
                    test.assertTrue(rejoined[0].player().hasEffect(GraveMood.EFFECT), "重登刷新了离冢钟");
                }).thenExecute(() -> rejoined[0].close()).thenSucceed();
    }

    private static void respawn(GameTestHelper test, ServerPlayer first) {
        var hit = new VanillaDamageFabric.DirectDamage(first, first.damageSources().genericKill(), "head", LETHAL_HP);
        test.assertTrue(VanillaDamageFabric.damageDirect(hit).isPresent(), "致死部位伤害未提交");
        test.assertTrue(!first.isAlive() && new PhysiqueScene(first).body().getVitality().getDead(), "旧身体未死亡");
        first.connection.handleClientCommand(new ServerboundClientCommandPacket(
                ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
        var revived = first.level().getServer().getPlayerList().getPlayer(first.getUUID());
        test.assertTrue(revived != null && revived != first, "服务端没有换出新实体");
        revived.setNoGravity(true /* noGravity */);
        revived.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        test.assertTrue(!new PhysiqueScene(revived).body().getVitality().getDead(), "重生后的权威身体仍是死态");
    }

    /** 选了守墓人：冢址一定就告诉他在哪边，只说一回；「江湖」窗同时写上；复活提旧剑的那句只在剑在身上时才有。 */
    @GameTest(maxTicks = TIMEOUT)
    public void keeperIsToldWhereTheTombLies(GameTestHelper test) {
        var owner = keeper(test);
        var player = owner.player();
        selected(test, owner).thenWaitUntil(() -> test.assertTrue(told(owner) == 1, "没告诉剑冢在哪边"))
                .thenExecute(() -> test.assertTrue(GraveSite.get(player.level()).located().isPresent(), "没定址就先说了"))
                .thenWaitUntil(() -> {
                    var way = JianghuBearings.way(player.blockPosition(),
                            GraveSite.get(player.level()).located().orElseThrow());
                    test.assertTrue(owner.packets().filter(JianghuBearings.Bearings.class::isInstance)
                            .map(JianghuBearings.Bearings.class::cast).reduce((before, after) -> after)
                            .flatMap(JianghuBearings.Bearings::tomb).filter(way::equals).isPresent(), "窗里没写 " + way);
                    test.assertTrue(record(owner).getDelivered() == GraveItems.GIFTS.size(), "等待遗物交付");
                })
                .thenExecute(() -> {
                    var line = "story.meridian_story.revival.weak.grave_keeper.1";
                    test.assertTrue(HumanRevivalLines.candidates(player).contains(line), "剑在身上却抽不到旧剑那句");
                    player.getInventory().clearOrCountMatchingItems(stack -> stack.is(GraveItems.SWORD), -1,
                            player.inventoryMenu.getCraftSlots());
                    var without = HumanRevivalLines.candidates(player);
                    test.assertTrue(!without.contains(line), "剑不在身上还会说旧剑坠手");
                    test.assertTrue(without.contains("story.meridian_story.revival.weak.grave_keeper.2"), "别的两句也没了");
                }).thenExecuteAfter(SETTLE, () -> {
                    test.assertTrue(told(owner) == 1, "剑冢在哪边说了不止一回");
                    owner.close();
                }).thenSucceed();
    }

    private static long told(StoryPlayer owner) {
        return owner.chat().stream().filter(line -> line.getContents() instanceof TranslatableContents text
                && text.getKey().equals(GraveVisits.LOCATED)).count();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void twoKeepersReceiveOnlyTheirOwnInheritance(GameTestHelper test) {
        var a = keeper(test);
        var b = keeper(test);
        selected(test, a, b).thenWaitUntil(() -> {
            test.assertTrue(record(a).getDelivered() == GraveItems.GIFTS.size(), "首人未收齐遗物");
            test.assertTrue(record(b).getDelivered() == GraveItems.GIFTS.size(), "后人未收齐遗物");
        }).thenExecute(() -> {
            var stone = GraveSite.get(a.player().level()).anchor().orElseThrow();
            var item = a.player().getInventory().getNonEquipmentItems().stream()
                    .filter(stack -> stack.is(GraveItems.SWORD)).findFirst().orElseThrow();
            for (var owner : List.of(a, b)) {
                GraveItems.GUIDE.use(owner.player().level(), owner.player(), InteractionHand.MAIN_HAND);
                var directions = Component.translatable("story.meridian_story.tomb.directions.way",
                        stone.getX(), stone.getY(), stone.getZ(),
                        JianghuBearings.way(owner.player().blockPosition(), stone));
                test.assertTrue(owner.chat().contains(directions), "路引未指向同一登记碑心");
            }
            var iron = new ItemStack(Items.IRON_SWORD);
            test.assertTrue(item.getMaxDamage() == iron.getMaxDamage() * 3 / 4, "旧剑耐久");
            var baseline = iron.get(DataComponents.ATTRIBUTE_MODIFIERS).modifiers();
            var stats = item.get(DataComponents.ATTRIBUTE_MODIFIERS).modifiers();
            test.assertTrue(stats.size() == baseline.size(), "旧剑面板数");
            for (int index = 0; index < stats.size(); index++) {
                var entry = stats.get(index);
                // 旧剑和原版铁剑同伤同速（用户 12-04 勾定，走查 W11）。
                double expected = baseline.get(index).modifier().amount();
                test.assertTrue(entry.attribute().equals(baseline.get(index).attribute())
                        && entry.modifier().amount() == expected, "旧剑伤害或攻速和原版铁剑不同");
            }
            a.close();
            b.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void keeperIsAskedThePathOnlyWhenLeavingTheFirstVigil(GameTestHelper test) {
        // 走查 4G（12-04）：守墓人选出身时不问江湖路取向；首次祭扫过、那一趟走出冢区时问一次，换冢前离开的那句。
        var owner = keeper(test);
        var player = owner.player();
        selected(test, owner).thenWaitUntil(() -> test.assertTrue(
                record(owner).getDelivered() == GraveItems.GIFTS.size(), "等待开局"))
                .thenExecuteAfter(SETTLE, () -> {
                    test.assertFalse(asked(owner, "ask.path.origin") || asked(owner, "ask.path.grave"),
                            "守墓人选出身时就问了取向");
                    move(owner, GraveSite.get(player.level()).guest());
                })
                .thenWaitUntil(() -> test.assertTrue(record(owner).getFirstSwept(), "守候没记首次祭扫 " + where(owner)))
                .thenExecuteAfter(SETTLE, () -> {
                    test.assertFalse(asked(owner, "ask.path.grave"), "还在冢前就问了取向");
                    move(owner, GraveSite.get(player.level()).guest().east(DISTANT));
                })
                .thenWaitUntil(() -> test.assertTrue(asked(owner, "ask.path.grave"), "首次祭扫后离冢没问取向"))
                .thenExecute(() -> move(owner, GraveSite.get(player.level()).guest()))
                .thenExecuteAfter(GraveVisits.VIGIL + SETTLE, () -> move(owner, GraveSite.get(player.level())
                        .guest().east(DISTANT)))
                .thenExecuteAfter(SETTLE, () -> {
                    test.assertTrue(owner.chat().stream().filter(message -> message.getContents()
                            instanceof TranslatableContents text && text.getKey().equals(WUXIA + "ask.path.grave"))
                            .count() == 1, "第二趟离冢又问了一次取向");
                    test.assertFalse(asked(owner, "ask.path.origin"), "守墓人收到了选出身时那一句");
                    owner.close();
                }).thenSucceed();
    }

    private static boolean asked(StoryPlayer owner, String key) {
        return owner.chat().stream().anyMatch(message -> message.getContents() instanceof TranslatableContents text
                && text.getKey().equals(WUXIA + key));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void dimensionAndUnbrokenVigilControlHomesickness(GameTestHelper test) {
        var owner = keeper(test);
        var player = owner.player();
        selected(test, owner).thenWaitUntil(() -> test.assertTrue(
                record(owner).getDelivered() == GraveItems.GIFTS.size(),
                "等待已成冢与开局")).thenExecute(() -> {
            var stone = GraveSite.get(player.level()).anchor().orElseThrow();
            test.assertTrue(!GraveVisits.inside(Level.NETHER, stone, stone), "地狱同坐标竟算归冢");
            move(owner, stone.east(DISTANT));
            for (int day = 0; day < DAY_COUNT; day++) {
                StoryRaidFixture.passDay(player);
            }
        }).thenWaitUntil(() -> test.assertTrue(player.hasEffect(GraveMood.EFFECT)
                && new PhysiqueScene(player).body().getModifiersList().stream()
                        .anyMatch(mod -> mod.getTissueId().equals("attention_network") && mod.getRecoveryPeak() == 0.8),
                "离冢五日未挂熄灯与注意恢复修正")).thenExecute(() -> {
            player.removeEffect(GraveMood.EFFECT);
        }).thenWaitUntil(() -> test.assertTrue(player.hasEffect(GraveMood.EFFECT), "清药后未恢复"))
                .thenExecute(() -> {
                    player.setNoGravity(true /* noGravity */);
                    var nether = player.level().getServer().getLevel(Level.NETHER);
                    travel(player, nether, GraveSite.get(player.level()).guest());
                })
                .thenExecuteAfter(GraveVisits.VIGIL + SETTLE, () -> {
                    test.assertTrue(player.level().dimension() == Level.NETHER && player.hasEffect(GraveMood.EFFECT),
                            "异维同坐标守候清除了离冢状态");
                    var overworld = player.level().getServer().overworld();
                    travel(player, overworld, GraveSite.get(overworld).guest());
                })
                .thenExecuteAfter(GraveVisits.VIGIL - SETTLE, () -> {
                    test.assertTrue(player.hasEffect(GraveMood.EFFECT), "守候不足二十秒提前消退");
                    move(owner, GraveSite.get(player.level()).guest().east(DISTANT));
                }).thenExecuteAfter(SETTLE, () -> move(owner, GraveSite.get(player.level()).guest()))
                .thenWaitUntil(() -> test.assertTrue(GraveInheritance.sweptAtGrave(player)
                        && !player.hasEffect(GraveMood.EFFECT), "连续守候后未解或祭扫凭据缺失"))
                .thenExecute(owner::close).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void steppingBackCannotRedrawTheLot(GameTestHelper test) {
        var owner = keeper(test);
        var site = GraveSite.get(owner.player().level());
        var visits = new int[1];
        selected(test, owner).thenWaitUntil(() -> test.assertTrue(
                record(owner).getDelivered() == GraveItems.GIFTS.size(),
                "等待祖冢")).thenExecute(() -> {
                    selectLot(owner, site, "quiet");
                    StoryRaidFixture.passDay(owner.player());
                    visits[0] = record(owner).getVisits() + 1;
                    move(owner, site.guest().east(1));
                })
                .thenWaitUntil(() -> test.assertTrue(record(owner).getVisits() == visits[0], "三十秒未落签 " + where(owner)))
                .thenExecute(() -> move(owner, site.guest().east(DISTANT)))
                .thenExecuteAfter(SETTLE, () -> move(owner, site.guest().east(1)))
                .thenExecuteAfter(GraveVisits.DRAW + SETTLE, () -> {
                    test.assertTrue(record(owner).getVisits() == visits[0], "当天离圈重进换了签");
                    test.assertTrue(GraveVisits.lot(34).equals("friend") && GraveVisits.lot(35).equals("quiet"),
                            "三成半概率边界错误");
                    owner.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void oldFriendSpeaksAndTakesBothAnswers(GameTestHelper test) {
        var owner = keeper(test);
        var player = owner.player();
        var site = GraveSite.get(player.level());
        var sequence = selected(test, owner).thenWaitUntil(() ->
                test.assertTrue(record(owner).getDelivered() == GraveItems.GIFTS.size(), "等待开局"));
        for (int choice = 0; choice < 2; choice++) {
            int index = choice;
            sequence.thenExecute(() -> {
                move(owner, site.guest().east(DISTANT));
                selectLot(owner, site, "friend");
                StoryRaidFixture.passDay(player);
            }).thenExecuteAfter(SETTLE, () -> move(owner, site.guest().east(1)))
                    .thenWaitUntil(() -> test.assertTrue(arrived(owner), "旧识未走到 " + where(owner)))
                    .thenExecute(() -> test.assertTrue("friend_zhou".equals(actor(owner).getAttached(StorySkins.SKIN)),
                            "周前辈没穿专属皮肤 " + actor(owner).getAttached(StorySkins.SKIN)))
                    .thenExecute(() -> answer(test, owner, index))
                    .thenWaitUntil(() -> test.assertTrue(actor(owner) == null, "结局后旧识未退场"));
        }
        sequence.thenExecute(owner::close).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void oldFriendTakesBlowsAndSpeaksOnce(GameTestHelper test) {
        // 用户 12-18：能打伤打死；一趟只开口一次。
        // 用户 12-15：不再站着挨打，放下背手转身还手，过后走回冢边。也是周前辈的逐人用例（任务书 V012-G 三）。
        CastCheck.watch();
        var owner = keeper(test);
        var player = owner.player();
        var health = new float[1];
        var struck = new boolean[1];
        // 诊断：等待期间目标有没有落到过玩家身上、玩家有没有掉过血。
        var aimed = new int[2];
        friendArrives(test, owner, selected(test, owner).thenWaitUntil(() ->
                test.assertTrue(record(owner).getDelivered() == GraveItems.GIFTS.size(), "等待开局")))
                .thenExecute(() -> {
                    // StoryPlayer.join 给的是创造模式；原版 canAttack 对创造玩家为假，目标会被清掉，周前辈永远还不了手。
                    player.setGameMode(GameType.SURVIVAL);
                    var guest = (Mob) actor(owner);
                    var level = (ServerLevel) guest.level();
                    CastCheck.spawnedUnseen(test, guest, "周前辈");
                    test.assertTrue(HumanoidReactions.profileOf(guest).equals(HumanoidReactions.profile(StoryReactions.ELDER)),
                            "周前辈挂的反应不是前辈那一份：" + HumanoidReactions.profileOf(guest));
                    health[0] = guest.getHealth();
                    for (int blow = 0; blow < 3; blow++) {
                        guest.invulnerableTime = 0;
                        guest.hurtServer(level, level.damageSources().playerAttack(player), LIGHT_BLOW);
                    }
                    test.assertTrue(guest.isAlive() && guest.getHealth() < health[0], "周前辈挨打没掉血 "
                            + guest.getHealth() + " / " + health[0]);
                    test.assertTrue(!guest.entityTags().contains(StoryPoses.PREFIX + StoryPoses.HANDS_BEHIND),
                            "挨打后还背着手站着 " + guest.entityTags());
                    test.assertTrue(spoke(owner, guest, "struck") == 1, "连打三下开口次数不是一次："
                            + spoke(owner, guest, "struck"));
                })
                .thenWaitUntil(() -> {
                    // 还手 = 真的朝打他的人挥了手、打着了，不只是记下目标。
                    var guest = (Mob) actor(owner);
                    test.assertTrue(guest != null && guest.isAlive(), "周前辈挨了几下轻的就不在场了");
                    if (guest.getTarget() == player) {
                        aimed[0]++;
                    }
                    if (player.hurtTime > 0) {
                        aimed[1]++;
                    }
                    if (guest.getTarget() == player && guest.swinging || player.getLastHurtByMob() == guest) {
                        struck[0] = true;
                    }
                    test.assertTrue(!HumanoidReactions.busy(guest) || !guest.entityTags().contains(
                            StoryPoses.PREFIX + StoryPoses.HANDS_BEHIND), "还手时又背回手去 " + guest.entityTags());
                    test.assertTrue(struck[0], "挨打后没还手：目标 " + guest.getTarget() + " 无 AI " + guest.isNoAi()
                            + " 反应中 " + HumanoidReactions.busy(guest) + " 离玩家 " + guest.distanceTo(player)
                            + " 玩家上回挨的 " + player.getLastHurtByMob() + " 难度 " + guest.level().getDifficulty()
                            + " 玩家模式 " + player.gameMode.getGameModeForPlayer() + " 玩家无敌 " + player.isInvulnerable()
                            + "/" + player.getAbilities().invulnerable + " canAttack " + guest.canAttack(player)
                            + " 在路上 " + dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches.onTheWay(guest)
                            + " 近身 " + guest.isWithinMeleeAttackRange(player) + " 视线 " + guest.hasLineOfSight(player)
                            + " 玩家血 " + player.getHealth() + " 瞄着玩家的刻数 " + aimed[0] + " 玩家受击刻数 " + aimed[1]
                            + " 标签 " + guest.entityTags());
                }).thenExecute(owner::close).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void slainOldFriendNeverReturnsAndDropsTheBlade(GameTestHelper test) {
        // 用户 12-18：周前辈被玩家打死永不再来；长线还没透露的，断刃从他身上掉出来、当场透露；钱不掉；记一笔弑友。
        // 本该是他来的那一趟，冢旁只多一座新坟（旁白）。
        var owner = keeper(test);
        var player = owner.player();
        var site = GraveSite.get(player.level());
        var slain = new UUID[1];
        var visits = new int[1];
        var sequence = friendArrives(test, owner, selected(test, owner).thenWaitUntil(() ->
                test.assertTrue(record(owner).getDelivered() == GraveItems.GIFTS.size(), "等待开局")))
                .thenExecute(() -> {
                    test.assertTrue(!StoryProgress.read(new PhysiqueScene(player).body()).getQuest().getRevealed(),
                            "开打前长线已透露，测不出断刃掉落");
                    player.setGameMode(GameType.SURVIVAL);
                    var guest = (Mob) actor(owner);
                    slain[0] = guest.getUUID();
                    var level = (ServerLevel) guest.level();
                    guest.invulnerableTime = 0;
                    guest.hurtServer(level, level.damageSources().playerAttack(player), (float) LETHAL_HP);
                    test.assertTrue(!guest.isAlive(), "周前辈挨了致命一下还活着 " + guest.getHealth());
                    // 冢是全服共用的：掉出来的东西当刻看完就收走，免得别的冢前用例在地上看见这把断刃。
                    var items = player.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                            new net.minecraft.world.phys.AABB(site.guest()).inflate(8));
                    var dropped = items.stream().map(item -> item.getItem()).toList();
                    items.forEach(net.minecraft.world.entity.Entity::discard);
                    test.assertTrue(dropped.stream().anyMatch(stack -> stack.is(GraveItems.FRAGMENT)),
                            "断刃没从他身上掉出来：" + dropped);
                    test.assertTrue(dropped.stream().allMatch(stack -> stack.is(GraveItems.FRAGMENT)),
                            "除了断刃还掉了别的：" + dropped);
                })
                .thenExecuteAfter(SETTLE, () -> {
                    var progress = StoryProgress.read(new PhysiqueScene(player).body());
                    test.assertTrue(progress.getGrave().getFriendSlain(), "打死后没记周前辈已故");
                    test.assertTrue(progress.getQuest().getRevealed(), "打死后长线没透露");
                    test.assertTrue(owner.heard("story.meridian_story.grave_quest.hint_slain"), "没出已故那句旁白");
                    test.assertTrue(progress.getWuxia().containsLedger("friend/" + slain[0] + "/slain"),
                            "没记弑友那一笔：" + progress.getWuxia().getLedgerMap().keySet());
                });
        sequence.thenExecute(() -> {
            move(owner, site.guest().east(DISTANT));
            selectLot(owner, site, "friend");
            // selectLot 会把签数直接拨到下一回该他来的前一签：签数得在拨完以后再记。
            visits[0] = record(owner).getVisits();
            StoryRaidFixture.passDay(player);
        }).thenExecuteAfter(SETTLE, () -> move(owner, site.guest().east(1)))
                // 在冢前待满一签的工夫才重新抽签。
                .thenWaitUntil(() -> test.assertTrue(record(owner).getVisits() > visits[0], "等待下一签"))
                .thenExecuteAfter(SETTLE, () -> {
                    test.assertTrue(record(owner).getLot().equals("quiet"), "周前辈已故，签还抽到他："
                            + record(owner).getLot());
                    test.assertTrue(actor(owner) == null, "周前辈已故还来了 " + where(owner));
                    test.assertTrue(owner.heard("story.meridian_story.friend.grave"), "本该他来的那一趟没有新坟的旁白");
                    owner.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void killedOldFriendStaysGoneUntilNextVisit(GameTestHelper test) {
        // 用户 12-02：周前辈死了又一直刷新。/kill 和 discard 清掉后这一趟不再来，下一签再来的是新的一位。
        var owner = keeper(test);
        var player = owner.player();
        var first = new UUID[1];
        var visits = new int[1];
        var sequence = friendArrives(test, owner, selected(test, owner).thenWaitUntil(() ->
                test.assertTrue(record(owner).getDelivered() == GraveItems.GIFTS.size(), "等待开局")))
                .thenExecute(() -> {
                    first[0] = actor(owner).getUUID();
                    test.assertTrue(!dev.kizuna.meridian.inventory.MobInventories.open((Mob) actor(owner)).snapshot()
                            .stream().allMatch(ItemStack::isEmpty), "周前辈身上本来就没带钱，测不出掉钱");
                    var server = player.level().getServer();
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "kill " + first[0]);
                })
                .thenExecuteAfter(SETTLE * 3, () -> {
                    test.assertTrue(player.level().getEntity(first[0]) == null, "/kill 后周前辈原地再生 " + where(owner));
                    test.assertTrue(owner.state(GraveVisits.LINE).getEnding().equals(GraveVisits.DEPARTED),
                            "/kill 后这一趟没记散场：" + owner.state(GraveVisits.LINE).getEnding());
                    var site = GraveSite.get(player.level());
                    var dropped = player.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                            new net.minecraft.world.phys.AABB(site.guest()).inflate(8)).stream()
                            .map(item -> item.getItem().toString()).toList();
                    test.assertTrue(dropped.isEmpty(), "/kill 周前辈地上掉了东西：" + dropped);
                    visits[0] = record(owner).getVisits();
                });
        friendArrives(test, owner, sequence)
                .thenExecute(() -> {
                    var guest = actor(owner);
                    test.assertTrue(record(owner).getVisits() > visits[0] && !guest.getUUID().equals(first[0]),
                            "下一趟来的不是新签的周前辈");
                    test.assertTrue(owner.state(GraveVisits.LINE).getEnding().isEmpty(), "新一趟沿用了上趟的散场");
                    guest.discard();
                })
                .thenExecuteAfter(SETTLE * 3, () -> {
                    test.assertTrue(actor(owner) == null, "discard 后周前辈原地再生 " + where(owner));
                    test.assertTrue(owner.state(GraveVisits.LINE).getEnding().equals(GraveVisits.DEPARTED),
                            "discard 后这一趟没记散场");
                    owner.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void oldFriendArrivalIsNarratedOnceAndTalkingUsesTheApproachLine(GameTestHelper test) {
        // 走查 D19：周前辈到场那一刻聊天栏有一句旁白（friend.scene），只说一次；
        // 走上前说话时先出另一句旁白（friend.approach），不再重复「脚步声在身后停下」。
        var owner = keeper(test);
        friendArrives(test, owner, selected(test, owner).thenWaitUntil(() ->
                test.assertTrue(record(owner).getDelivered() == GraveItems.GIFTS.size(), "等待开局")))
                .thenExecuteAfter(SETTLE, () -> {
                    test.assertTrue(heardCount(owner, "story.meridian_story.friend.scene") == 1,
                            "周前辈到场的旁白不是一句：" + heardCount(owner, "story.meridian_story.friend.scene"));
                    test.assertTrue(!owner.heard("story.meridian_story.friend.approach"), "还没说话就出了走近的旁白");
                    var guest = actor(owner);
                    move(owner, guest.blockPosition().east(1));
                    StoryGameTest.use(owner, guest);
                    test.assertTrue(owner.heard("story.meridian_story.friend.approach"), "说话时没有走近的旁白");
                    test.assertTrue(heardCount(owner, "story.meridian_story.friend.scene") == 1, "说话时又重复了到场旁白");
                    owner.close();
                }).thenSucceed();
    }

    private static long heardCount(StoryPlayer owner, String key) {
        return owner.chat().stream().filter(line -> line.getContents()
                instanceof net.minecraft.network.chat.contents.TranslatableContents text
                && text.getKey().equals(key)).count();
    }

    /** 走远、换成旧识签、过一天再回冢，等周前辈到场。 */
    private static GameTestSequence friendArrives(GameTestHelper test, StoryPlayer owner, GameTestSequence sequence) {
        var player = owner.player();
        var site = GraveSite.get(player.level());
        return sequence.thenExecute(() -> {
            move(owner, site.guest().east(DISTANT));
            selectLot(owner, site, "friend");
            StoryRaidFixture.passDay(player);
        }).thenExecuteAfter(SETTLE, () -> move(owner, site.guest().east(1)))
                .thenWaitUntil(() -> test.assertTrue(arrived(owner), "旧识未走到 " + where(owner)));
    }

    private static long spoke(StoryPlayer owner, LivingEntity guest, String key) {
        var expected = Component.translatable("story.meridian_story.friend." + key);
        return owner.packets().filter(BubblePayload.class::isInstance).map(BubblePayload.class::cast)
                .filter(bubble -> bubble.entityId() == guest.getId() && expected.equals(bubble.line())).count();
    }

    private static void answer(GameTestHelper test, StoryPlayer owner, int index) {
        var guest = actor(owner);
        move(owner, guest.blockPosition().east(1));
        StoryGameTest.use(owner, guest);
        test.assertTrue(!owner.offers().isEmpty(), "旧识没给出选项");
        owner.choose(owner.offers().getLast(), index);
        var key = List.of("thanks", "hurt").get(index);
        var expected = Component.translatable("story.meridian_story.friend." + key);
        test.assertTrue(owner.packets().filter(BubblePayload.class::isInstance).map(BubblePayload.class::cast)
                .anyMatch(bubble -> bubble.entityId() == guest.getId() && expected.equals(bubble.line())),
                "气泡说话者不是本场旧识");
        String ending = List.of("welcomed", "turned_away").get(index);
        test.assertTrue(owner.state(GraveVisits.LINE).getEnding().equals(ending), "本次祭拜结局错误");
    }

    private static boolean arrived(StoryPlayer owner) {
        return actor(owner) instanceof Mob friend && HumanoidVisitors.ready(friend);
    }

    private static LivingEntity actor(StoryPlayer owner) {
        var player = owner.player();
        return (LivingEntity) player.level().getEntity(GraveVisits.visitor(player, record(owner)));
    }

    private static void selectLot(StoryPlayer owner, GraveSite site, String wanted) {
        var player = owner.player();
        var body = new PhysiqueScene(player).body();
        var progress = StoryProgress.read(body);
        var grave = progress.getGrave();
        for (int visit = grave.getVisits() + 1; visit < SEARCH; visit++) {
            if (GraveVisits.lot(player, site, visit).equals(wanted)) {
                var prepared = grave.toBuilder()
                        .setVisits(visit - 1)
                        .setLastFragment(visit - 1)
                        .build();
                var next = progress.toBuilder().setGrave(prepared).build();
                if (new StoryBodies().write(player, body, next)) {
                    return;
                }
            }
        }
        throw new IllegalStateException("未找到访客签");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void fullPackRelogAndForgePreserveEntitlement(GameTestHelper test) {
        var owner = keeper(test);
        var inventory = owner.player().getInventory();
        var id = owner.player().getUUID();
        var next = new StoryPlayer[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(owner.packets()
                .anyMatch(packet -> packet.type().equals(OriginNetworking.OFFER.type())), "等待登录与候选"))
                .thenExecute(() -> {
                    owner.player().setGameMode(GameType.SURVIVAL);
                    var cobble = Items.COBBLESTONE.getDefaultInstance();
                    for (int slot = 0; slot < inventory.getNonEquipmentItems().size(); slot++) {
                        inventory.setItem(slot, cobble.copyWithCount(cobble.getMaxStackSize()));
                    }
                    owner.chooseOrigin(ORIGIN);
                }).thenWaitUntil(() -> test.assertTrue(!record(owner).getSwordSerial().isEmpty(),
                "满包时未登记剑号")).thenExecuteAfter(SETTLE, () -> {
                    test.assertTrue(record(owner).getDelivered() == 0, "满包吞掉遗物");
                    for (int slot = 0; slot < GraveItems.GIFTS.size(); slot++) {
                        inventory.setItem(slot, ItemStack.EMPTY);
                    }
                }).thenWaitUntil(() -> test.assertTrue(
                record(owner).getDelivered() == GraveItems.GIFTS.size(),
                        "腾空后未投递")).thenExecute(owner::close)
                .thenExecuteAfter(SETTLE, () -> next[0] = StoryPlayer.join(test, id))
                .thenWaitUntil(() -> {
                    var player = next[0].player();
                    test.assertTrue(record(next[0]).getDelivered() == GraveItems.GIFTS.size(), "重登丢失继承记录");
                    test.assertTrue(Origins.chosen(player).isPresent() && CrisisEncounters.current(player).isPresent(),
                            "等待重登的出身和在线时钟");
                }).thenWaitUntil(() -> test.assertTrue(GraveSite.get(next[0].player().level()).anchor().isPresent(),
                        "等待碑前重铸位置")).thenExecute(() -> verifyForge(test, next[0])).thenSucceed();
    }

    private static void verifyForge(GameTestHelper test, StoryPlayer owner) {
        // 碑前不再修剑（改用磨石）：只剩断剑用一枚碎片重铸（剑号不变），和路引用一枚碎片补发（换新剑号），都不要铁锭。
        var player = owner.player();
        var inventory = player.getInventory();
        var serial = record(owner).getSwordSerial();
        var broken = GraveItems.gift(GraveItems.BROKEN_SWORD, serial);
        var stone = GraveSite.get(player.level()).anchor().orElseThrow();
        move(owner, stone.south(1));
        inventory.setSelectedSlot(0);
        inventory.setItem(0, broken);
        inventory.setItem(1, new ItemStack(GraveItems.FRAGMENT, 2));
        forgeFromAfar(test, owner, stone);
        var reforged = inventory.getItem(0);
        test.assertTrue(GraveItems.bound(reforged, GraveItems.SWORD, serial), "断剑重铸后不是同号旧剑");
        test.assertTrue(reforged.getDamageValue() == 0, "重铸出来的剑带着旧损耗");
        test.assertTrue(inventory.countItem(GraveItems.FRAGMENT) == 1, "断剑重铸未收一枚碎片");
        inventory.setItem(0, new ItemStack(GraveItems.GUIDE));
        forge(test, owner, stone);
        var renewed = record(owner).getSwordSerial();
        test.assertTrue(!renewed.equals(serial), "路引补发未换剑号");
        test.assertTrue(inventory.contains(stack -> GraveItems.bound(stack, GraveItems.SWORD, renewed)), "补发后未收到旧剑");
        test.assertTrue(!inventory.contains(stack -> stack.is(GraveItems.FRAGMENT)), "补发未收碎片");
        owner.close();
    }

    private static void forge(GameTestHelper test, StoryPlayer owner, BlockPos stone) {
        var player = owner.player();
        var hit = new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(stone), net.minecraft.core.Direction.UP,
                stone, false /* inside */);
        player.setShiftKeyDown(true /* sneaking */);
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.invoker()
                .interact(player, player.level(), InteractionHand.MAIN_HAND, hit);
        player.setShiftKeyDown(false /* sneaking */);
        var messages = owner.chat();
        test.assertTrue(!messages.isEmpty(), "碑前未收到重铸确认");
        var event = messages.getLast().getStyle().getClickEvent();
        test.assertTrue(event instanceof net.minecraft.network.chat.ClickEvent.Custom, "碑前确认缺少按钮");
        var click = (net.minecraft.network.chat.ClickEvent.Custom) event;
        new net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket(click.id(), click.payload())
                .handle(player.connection);
    }

    private static void forgeFromAfar(GameTestHelper test, StoryPlayer owner, BlockPos stone) {
        // 走远了点一次只说太远；材料照旧，走回碑前再点同一个按钮就成。
        var player = owner.player();
        var hit = new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(stone), net.minecraft.core.Direction.UP,
                stone, false /* inside */);
        player.setShiftKeyDown(true /* sneaking */);
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.invoker()
                .interact(player, player.level(), InteractionHand.MAIN_HAND, hit);
        player.setShiftKeyDown(false /* sneaking */);
        var offered = owner.chat().getLast().getStyle().getClickEvent();
        var click = (net.minecraft.network.chat.ClickEvent.Custom) offered;
        var before = player.position();
        player.setPos(before.add(0, 20, 0));
        new net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket(click.id(), click.payload())
                .handle(player.connection);
        test.assertTrue(owner.heard("screen.meridian_story.choice_too_far"), "走远了点碑前选项没说太远");
        test.assertTrue(player.getInventory().countItem(GraveItems.FRAGMENT) == 2, "隔着老远就收了碎片");
        player.setPos(before);
        new net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket(click.id(), click.payload())
                .handle(player.connection);
        test.assertTrue(player.getInventory().countItem(GraveItems.FRAGMENT) == 1, "走近再点碑前选项没有成立");
    }

    private static StoryPlayer keeper(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, ORIGIN));
        releaseOnFailure(test, owner);
        return owner;
    }

    /**
     * 冢是全服唯一一席：一条用例红了或超时还占着席，同批别的用例的周前辈就永远排不上，一红变五红（orch 12-17 13:40）。
     * 失败时替它放席。GameTestHelper 不公开 GameTestInfo，只能反射取。
     */
    private static void releaseOnFailure(GameTestHelper test, StoryPlayer owner) {
        net.minecraft.gametest.framework.GameTestInfo info;
        try {
            var field = GameTestHelper.class.getDeclaredField("testInfo");
            field.setAccessible(true);
            info = (net.minecraft.gametest.framework.GameTestInfo) field.get(test);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("取不到 GameTestInfo，失败时放不了冢边的席", failure);
        }
        info.addListener(new net.minecraft.gametest.framework.GameTestListener() {
            @Override
            public void testStructureLoaded(net.minecraft.gametest.framework.GameTestInfo ignored) { }

            @Override
            public void testPassed(net.minecraft.gametest.framework.GameTestInfo ignored,
                                   net.minecraft.gametest.framework.GameTestRunner runner) { }

            @Override
            public void testFailed(net.minecraft.gametest.framework.GameTestInfo ignored,
                                   net.minecraft.gametest.framework.GameTestRunner runner) {
                var player = owner.player();
                var level = (ServerLevel) player.level();
                GraveSite.get(level).release(level, player.getUUID());
            }

            @Override
            public void testAddedForRerun(net.minecraft.gametest.framework.GameTestInfo old,
                                          net.minecraft.gametest.framework.GameTestInfo next,
                                          net.minecraft.gametest.framework.GameTestRunner runner) { }
        });
    }

    private static GameTestSequence selected(GameTestHelper test, StoryPlayer... players) {
        var sequence = test.startSequence();
        for (var actor : players) {
            sequence.thenWaitUntil(() -> test.assertTrue(actor.packets()
                    .anyMatch(packet -> packet.type().equals(OriginNetworking.OFFER.type())), "等待出身卡"))
                    .thenExecute(() -> actor.chooseOrigin(ORIGIN));
        }
        // 开局遗物可以先领，来访、磨剑和守候另等祖冢建好。
        return sequence.thenWaitUntil(() -> test.assertTrue(GraveSite.get(players[0].player().level())
                .anchor().isPresent(), "等待祖冢登记完成"))
                // 周前辈从远处没人看见的地方走来：冢四周的地面得在跑（假玩家不带区块票）。
                .thenExecute(() -> WalkInGround.keep(players[0].player().level(),
                        GraveSite.get(players[0].player().level()).guest()));
    }

    private static String where(StoryPlayer owner) {
        var player = owner.player();
        var site = GraveSite.get(player.level());
        return "玩家 " + player.blockPosition().toShortString() + " 碑 " + site.anchor().map(BlockPos::toShortString)
                + " 在圈内 " + site.anchor().filter(stone -> GraveVisits.inside(player.level().dimension(),
                player.blockPosition(), stone)).isPresent() + " 签数 " + record(owner).getVisits() + " 签 "
                + record(owner).getLot() + " " + site + " " + guestState(owner, site);
    }

    /** 这名玩家的旧识此刻在哪、走到哪一步、站位有没有人看着，近处还有哪些玩家朝哪边。 */
    private static String guestState(StoryPlayer owner, GraveSite site) {
        var player = owner.player();
        var level = player.level();
        var id = GraveVisits.visitor(player, record(owner));
        var spot = site.guest();
        var entity = level.getEntity(id);
        var watchers = level.players().stream()
                .filter(someone -> someone.position().distanceTo(Vec3.atCenterOf(spot)) < 64)
                .map(someone -> someone.getScoreboardName() + "@" + someone.blockPosition().toShortString() + "/"
                        + Math.round(someone.getYRot()))
                .toList();
        return "本人 " + player.getUUID().toString().substring(0, 8) + "，旧识 " + id.toString().substring(0, 8)
                + (entity == null ? " 不在" : " 在 " + entity.blockPosition().toShortString() + " 离站位 "
                + Math.round(entity.position().distanceTo(Vec3.atBottomCenterOf(spot))))
                + "，走来 " + dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches.phase(id)
                + "，站位有人看 " + HumanoidVisitors.seen(level, spot)
                + "，站位实体在跑 " + level.isPositionEntityTicking(spot) + "，近处玩家 " + watchers;
    }

    private static OriginQuest quest(StoryPlayer owner) {
        return StoryProgress.read(new PhysiqueScene(owner.player()).body()).getQuest();
    }

    private static GraveKeeper record(StoryPlayer owner) {
        return StoryProgress.read(new PhysiqueScene(owner.player()).body()).getGrave();
    }

    private static void move(StoryPlayer owner, BlockPos pos) {
        RivalVisitTest.move(owner, pos);
        // 空坪一格之外正侧着站也算看得见那一格。陈恪不寻路，有人看着空坪就一直占着席位不现身
        // （orch 12-16 20:14），同批几名守墓人都侧对空坪时他永远不来，别人的旧识也就排不上席位：
        // 背对空坪站。周前辈照样从没人看见的地方来。
        var player = owner.player();
        var spot = Vec3.atBottomCenterOf(GraveSite.get(player.level()).guest());
        var away = player.position().subtract(spot).multiply(1, 0, 1);
        if (away.lengthSqr() > 1.0E-6) {
            player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                    player.getEyePosition().add(away.normalize()));
        }
    }

    private static void travel(ServerPlayer player, ServerLevel level, BlockPos pos) {
        var feet = Vec3.atBottomCenterOf(pos);
        player.teleportTo(level, feet.x, feet.y, feet.z, Set.of(), 0, 0, true /* resetCamera */);
    }
}
