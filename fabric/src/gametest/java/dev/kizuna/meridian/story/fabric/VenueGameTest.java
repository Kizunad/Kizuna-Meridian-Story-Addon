package dev.kizuna.meridian.story.fabric;

import dev.kizuna.backpack3d.api.NpcEquipment;
import dev.kizuna.backpack3d.item.WearableItems;
import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.StoryRaidFixture;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import dev.kizuna.meridian.taunts.fabric.BubblePayload;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

public final class VenueGameTest {
    /*
     * 车道：每个用例在 VENUES 往东 lane × SPACING 处开场，一条车道只给一个用例，同车道两场会互相占地、开不了场。
     * 新用例拿下一个没登记的号，并在这里补一行。
     *  南移 1024：cartCastWalksInWhenTheRoadIsWatched；再往东一条 ringCastWalksInWhenTheRoadIsWatched
     *  30–43 逐人挨打（CAST_LANE 起）
     *  0 twoWarrantsArriveAndSettleSeparately          11 fixedBoutPaysHouseAfterWhiteSashYields
     *  1 originalCrateReturnedWithoutBanditShare       12 exposedLotsReturnRealDepositBeforeThanks
     *  2 banditVictoryTransfersOnlyCartGoods           13 leavingPlatformForfeitsThreeBoutPrize
     *  3 bankWitnessClaimsOnlyAfterBattle              14 cartCastStandsOnUserMarkers
     *  4 bookmakerCannotAcceptUncoveredStake           15 escortCastWearsTheirSkins
     *  5 masterCanYieldAliveAfterThreeRealBouts        16 ringRolesWearTheirOwnSkinsAndPoolPicksByIdentity
     *  6 injuredChallengerYieldsToMaster               17 sidingWithBanditsGivesNoScroll
     *  7 whiteSashPayoutUsesBothDeposits               18 ringPrizeScrollFollowsThirdWinOnce
     *  8 chosenBanditsCanLoseWithoutPayment            19 escortVictoryHandsPatronAndGuardScrollsOnce
     *  9 guardVictoryPaysAndKeepsOneEscort             20 guardScrollNeedsThreeGuardsStanding
     * 10 bountyRequiresRealBanditVictory
     */
    private static final BlockPos VENUES = new BlockPos(4096, 0, 4096);
    private static final int SPACING = 64;
    private static final int TIMEOUT = 600;
    private static final int THREE = 3;
    private static final double LETHAL = 10000;
    private static final int SETTLE = 20;

    private record Run(GameTestHelper test, VenueScene scene, RoadsideCase c, StoryPlayer owner) {
        void expect(boolean ok, String message) {
            test.assertTrue(ok, message);
        }

        void enter() {
            scene.move(scene.role(c, "patron").blockPosition().north());
            expect(scene.click(c, VillageRing.ENTER), "不能从发赏人处上台");
        }

        /** 木擂上照旧说木擂原句，不串到石台版。 */
        void woodenLine(String line) {
            String key = "story.meridian_story.village_ring.";
            expect(owner.heard(key + line) && !owner.heard(key + "stone." + line), "木擂上的「" + line + "」旁白不对");
        }

        void wager() {
            scene.move(scene.role(c, "house").blockPosition().south());
            expect(scene.click(c, VillageRing.BET), "两边足额却无法受注");
        }

        void hit(LivingEntity victim, LivingEntity attacker) {
            var source = victim.damageSources().mobAttack(attacker);
            var hit = new VanillaDamageFabric.DirectDamage(victim, source, "head", LETHAL);
            var before = VanillaDamageFabric.inspectBody(victim).orElseThrow();
            var receipt = VanillaDamageFabric.damageDirect(hit).orElseThrow();
            expect(receipt.deathPrevented() && !receipt.body().equals(before) && victim.isAlive(),
                    "重击未认输保命 " + victim.getName().getString() + " spared=" + receipt.deathPrevented()
                            + " alive=" + victim.isAlive());
        }
    }

    private static void run(GameTestHelper test, int lane, int roll, String kind, Consumer<Run> check) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var prepared = new VenueScene[1];
        PhysiqueGameTest.choose(test, owner, PhysiqueScene.ORDINARY).thenWaitUntil(() ->
                test.assertTrue(CrisisEncounters.current(owner.player()).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    var p = owner.player();
                    p.setGameMode(GameType.SURVIVAL);
                    var site = VENUES.east(lane * SPACING);
                    prepared[0] = new VenueScene(p, site, roll);
                }).thenIdle(LoneStarRoad.SECOND).thenExecute(() -> {
                    try (owner) {
                        var scene = prepared[0];
                        check.accept(new Run(test, scene, scene.open(kind), owner));
                    } catch (RuntimeException failed) {
                        test.fail(failed.toString());
                    }
                }).thenSucceed();
    }

    /**
     * 穿专属皮肤的人都要带 PA-Mobs 的玩家骨架标签（否则村民、流浪商人会被挑 _robed 剪辑，客户端却按玩家几何画）；
     * 脱皮肤时摘掉；标签是实体标签，随实体存档，重登和区块重载后仍在。
     */
    @GameTest
    public void dressedNpcsCarryPlayerSkeletonTag(GameTestHelper test) {
        var tag = StorySkins.PLAYER_SKELETON_TAG;
        var villager = test.spawn(EntityTypes.VILLAGER, 1, 1, 1);
        var trader = test.spawn(EntityTypes.WANDERING_TRADER, 2, 1, 1);
        var escort = test.spawn(EntityTypes.PILLAGER, 3, 1, 1);
        var thug = test.spawn(EntityTypes.VINDICATOR, 4, 1, 1);
        var crowd = test.spawn(EntityTypes.VILLAGER, 5, 1, 1);
        StorySkins.dress(villager, "blind_seer");
        StorySkins.dress(trader, StorySkins.CHARACTERS.getFirst());
        StorySkins.dress(escort, "escort_guard");
        StorySkins.dress(thug, "bandit");
        StorySkins.dressPasserby(crowd, "男", "壮");
        for (var mob : java.util.List.of(villager, trader, escort, thug, crowd)) {
            test.assertTrue(mob.entityTags().contains(tag), mob.getType() + " 穿了皮肤没打玩家骨架标签");
        }
        StorySkins.dress(villager, "blind_seer");
        test.assertTrue(villager.entityTags().stream().filter(tag::equals).count() == 1, "重复穿，标签重复");
        // 打中描述里称他还是称她，看穿的哪张皮肤。
        StorySkins.dress(trader, "ye_tingjiang");
        StorySkins.undress(crowd);
        StorySkins.dressPasserby(crowd, "女", "老");
        test.assertTrue(StorySkins.woman(trader) && StorySkins.woman(crowd), "叶停桨、池里的老妇没认作女子");
        test.assertTrue(!StorySkins.woman(villager) && !StorySkins.woman(thug), "盲卜者、山贼认成了女子");
        StorySkins.dress(trader, "emei_su_ling");
        test.assertTrue(StorySkins.woman(trader), "峨眉苏苓没认作女子");
        StorySkins.dress(trader, "emei_ding_yiwei");
        test.assertTrue(!StorySkins.woman(trader), "峨眉丁一味认成了女子");
        var output = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
                net.minecraft.util.ProblemReporter.DISCARDING, villager.registryAccess());
        villager.saveWithoutId(output);
        test.assertTrue(output.buildResult().toString().contains(tag), "标签没进存档");
        StorySkins.undress(villager);
        test.assertTrue(!villager.entityTags().contains(tag) && !villager.hasAttached(StorySkins.SKIN),
                "脱皮肤后标签和皮肤没摘净");
        test.succeed();
    }

    /** 登记进 CHARACTERS 的每个人物都要有自己的 64×64 皮肤文件（审查 12-04：缺图会在游戏里显示紫黑格），且各不相同。 */
    @GameTest
    public void everyRegisteredSkinHasItsOwnPng(GameTestHelper test) throws java.io.IOException {
        var seen = new java.util.HashMap<String, String>();
        for (String id : StorySkins.CHARACTERS) {
            var path = StorySkins.texture(id).getPath();
            try (var in = StorySkins.class.getResourceAsStream("/assets/meridian_story/" + path)) {
                test.assertTrue(in != null, id + " 没有皮肤文件 " + path);
                var image = javax.imageio.ImageIO.read(in);
                test.assertTrue(image.getWidth() == 64 && image.getHeight() == 64, id + " 不是 64×64");
                var pixels = new int[64 * 64];
                image.getRGB(0, 0, 64, 64, pixels, 0, 64);
                String hash = java.util.Arrays.hashCode(pixels) + "/" + java.util.Arrays.stream(pixels).sum();
                String other = seen.put(hash, id);
                test.assertTrue(other == null, id + " 和 " + other + " 是同一张图");
            }
        }
        test.succeed();
    }

    /**
     * 剧情人物的固定盔甲（{@code meridian_humanoid/outfit/story_<人物键>.json}）：每份都对得上一个有皮肤的人物；
     * 配了的人 {@link StorySkins#dress} 时照穿、反复调不重发，没配的人不穿。
     */
    @GameTest
    public void storyOutfitsBelongToKnownCharactersAndAreWornOnDress(GameTestHelper test) {
        var files = test.getLevel().getServer().getResourceManager().listResources("meridian_humanoid/outfit",
                id -> id.getNamespace().equals(StorySkins.NAMESPACE) && id.getPath().endsWith(".json"));
        test.assertTrue(!files.isEmpty(), "Story 一份固定盔甲都没有");
        for (var file : files.keySet()) {
            String name = file.getPath().substring(file.getPath().lastIndexOf('/') + 1, file.getPath().length() - 5);
            test.assertTrue(name.startsWith(StorySkins.OUTFIT_PREFIX)
                    && StorySkins.known(name.substring(StorySkins.OUTFIT_PREFIX.length())),
                    file + " 对不上有皮肤的人物");
        }
        var chest = net.minecraft.world.entity.EquipmentSlot.CHEST;
        var chief = test.spawn(EntityTypes.WANDERING_TRADER, new BlockPos(1, 2, 1));
        chief.setNoAi(true);
        StorySkins.dress(chief, "escort_chief");
        test.assertTrue(NpcEquipment.worn(chief).size() == 4, "镖头的棉甲该有四件，穿上了 " + NpcEquipment.worn(chief).size());
        NpcEquipment.clear(chief);
        StorySkins.dress(chief, "escort_chief");
        test.assertTrue(NpcEquipment.worn(chief).isEmpty(), "脱了以后再穿皮肤又补了甲");
        var keeper = test.spawn(EntityTypes.VILLAGER, new BlockPos(3, 2, 1));
        keeper.setNoAi(true);
        StorySkins.dress(keeper, "inn_keeper");
        for (var slot : new net.minecraft.world.entity.EquipmentSlot[]{net.minecraft.world.entity.EquipmentSlot.HEAD,
                chest, net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET}) {
            test.assertTrue(keeper.getItemBySlot(slot).isEmpty(), "没配盔甲的掌柜穿了 " + slot);
        }
        test.assertTrue(NpcEquipment.worn(keeper).isEmpty(), "没配盔甲的掌柜身上有 BS3D 层上的东西");
        test.succeed();
    }

    /** 掉率实测的样本数：0.08 时标准差约 0.011，下面的上下限各留三个半标准差。 */
    private static final int DROP_SAMPLES = 600;
    /** 断气前这么多刻里挨过玩家打，和原版一样算玩家打死的。 */
    private static final int HURT_BY_PLAYER_TICKS = 100;

    /**
     * 剧情人物的甲按身份表里的几率掉（镖师 0.08）：被玩家打死 {@value #DROP_SAMPLES} 次，掉出甲的比例落在
     * 0.041～0.119 之间，一次至多一件；总镖头写的是 0，一件不掉。每次都是新实体重新穿一套，所以反复打能反复掉。
     * 实测比例写进日志。
     */
    @GameTest(maxTicks = 200)
    public void storyOutfitArmorDropsAtLowChanceWhenKilledByPlayer(GameTestHelper test) {
        var guards = killDressed(test, "escort_guard", DROP_SAMPLES);
        var chiefs = killDressed(test, "escort_chief", DROP_SAMPLES / 10);
        double rate = (double) guards.stream().filter(count -> count > 0).count() / DROP_SAMPLES;
        System.out.printf("[剧情人物掉甲实测] 镖师号衣 %.4f%n", rate);
        test.assertTrue(guards.stream().allMatch(count -> count <= 1), "一个镖师掉了不止一件甲");
        test.assertTrue(rate >= 0.041 && rate <= 0.119, "掉率 " + rate + " 不在 0.041～0.119（配置 0.08）");
        test.assertTrue(chiefs.stream().allMatch(count -> count == 0), "总镖头写了不掉，却掉了甲");
        test.succeed();
    }

    /** 一个接一个生成、穿上、由玩家打死，返回每人掉出几件 BS3D 层上的甲。 */
    private static java.util.List<Integer> killDressed(GameTestHelper test, String character, int count) {
        var level = test.getLevel();
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var at = new BlockPos(2, 2, 2);
        var area = new net.minecraft.world.phys.AABB(test.absolutePos(at)).inflate(4);
        var dropped = new java.util.ArrayList<Integer>();
        for (int i = 0; i < count; i++) {
            var mob = test.spawn(EntityTypes.WANDERING_TRADER, at);
            mob.setNoAi(true);
            StorySkins.dress(mob, character);
            test.assertTrue(NpcEquipment.worn(mob).size() == 4, character + " 第 " + i + " 个没穿齐四件");
            // 不用一下上千的伤害：那会先把整套甲打碎，断气时身上已经没东西可掉。
            mob.setLastHurtByPlayer(player, HURT_BY_PLAYER_TICKS);
            mob.die(level.damageSources().playerAttack(player));
            int pieces = 0;
            for (var item : level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, area)) {
                if (WearableItems.definition(item.getItem()) != null) {
                    pieces += item.getItem().getCount();
                }
                item.discard();
            }
            dropped.add(pieces);
            mob.discard();
        }
        return dropped;
    }

    /** 和 run 一样开场、查完；再下线、隔一会儿重登，用重登后的本人再查一遍。 */
    // ---- 逐人：登场没人看见、挨打照人物反应（任务书 V012-G 三）；同类的几位（镖师二到四、喽啰二到六）同一份配置，各测一位 ----

    private static final int CAST_LANE = 30;

    @GameTest(maxTicks = TIMEOUT)
    public void castEscortPatronBegsThenFleesWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE + 0, EscortCart.KIND, "patron", StoryReactions.PLEADER, "镖主");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void castEscortGuardFightsBackWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE + 1, EscortCart.KIND, "guard", StoryReactions.FIGHTER, "镖师");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void castBanditChiefFightsBackWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE + 2, EscortCart.KIND, "chief", StoryReactions.FIGHTER, "匪首");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void castBanditFightsBackWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE + 3, EscortCart.KIND, "bandit", StoryReactions.FIGHTER, "喽啰");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void castRingPatronBegsThenFleesWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE + 4, VillageRing.KIND, "patron", StoryReactions.PLEADER, "村擂东家");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void castRingHouseBegsThenFleesWhenStruck(GameTestHelper test) {
        // 签桌上的假签先拿走：不拿走的话这一下会当场抖出假签、散场（下一条）。
        cast(test, CAST_LANE + 5, VillageRing.KIND, "house", "村擂庄家", (s, mob, done) -> {
            if (s.player.level().getBlockEntity(RoadVenue.table(s.player.level(), s.center))
                    instanceof net.minecraft.world.Container box) {
                box.clearContent();
            }
            CastCheck.hit(test, s.player, mob, StoryReactions.PLEADER, "村擂庄家", done);
        });
    }

    /** 假签还在桌上时打庄家：签抖出来、场子散了，庄家逃走，不站着也不踱步。 */
    @GameTest(maxTicks = TIMEOUT)
    public void castRingHouseRunsWhenTheLotsAreExposed(GameTestHelper test) {
        cast(test, CAST_LANE + 13, VillageRing.KIND, "house", "村擂庄家", (s, mob, done) -> {
            WalkInGround.keep(s.player.level(), s.center);
            CastCheck.hitAndLeaves(test, s.player, mob, "村擂庄家", 3, done);
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void castRingBettorBegsThenFleesWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE + 6, VillageRing.KIND, "bettor", StoryReactions.PLEADER, "押注人");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void castWhiteSashFightsBackWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE + 7, VillageRing.KIND, "white", StoryReactions.FIGHTER, "白衣");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void castRingRivalFightsBackWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE + 8, VillageRing.KIND, "second", StoryReactions.FIGHTER, "擂台对手");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void castRingThirdFightsBackWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE + 9, VillageRing.KIND, "third", StoryReactions.FIGHTER, "第三人");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void castRingMasterFightsBackWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE + 10, VillageRing.KIND, "master", StoryReactions.FIGHTER, "教头");
    }

    /** 保住镖以后，下一回同号山路上来照应的那位镖师（EscortCart 人情）。 */
    @GameTest(maxTicks = TIMEOUT)
    public void castFavorGuardFightsBackWhenStruck(GameTestHelper test) {
        castLater(test, CAST_LANE + 11, VenueScene.GOOD, "照应镖师", StoryReactions.FIGHTER, s -> {
            var c = s.current();
            s.strike(c, "bandit");
            s.retreat(c, "chief", "bandit");
            var next = s.prepareGround(s.center.north(SPACING));
            var feet = next.relative(s.player.getDirection().getOpposite(), RoadVenue.APPROACH);
            var level = s.player.level();
            level.setBlockAndUpdate(feet.below(), Blocks.DIRT_PATH.defaultBlockState());
            s.move(feet);
            var server = level.getServer();
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
            var now = CrisisEncounters.current(s.player).orElseThrow().getOnlineTicks();
            StoryRaidFixture.roadClock(s.player, now + RoadShow.REST);
            test.assertTrue(s.enterRoad() && s.current().getStage().equals("escort"), "下次同号山路未见镖师");
            return s.current();
        }, "guard");
    }

    /** 镖被劫、人去追赃时，在岔口等着认货的失主。 */
    @GameTest(maxTicks = TIMEOUT)
    public void castCartOwnerBegsThenFleesWhenStruck(GameTestHelper test) {
        castLater(test, CAST_LANE + 12, VenueScene.BAD, "失主", StoryReactions.PLEADER, s -> {
            var c = s.current();
            s.strike(c, "chief");
            s.strike(c, "guard");
            s.retreat(c, "chief", "bandit");
            test.assertTrue(s.current().getStage().equals(EscortCart.CLAIM), "原主未到场");
            return s.current();
        }, "owner");
    }

    /** 用例里抛出的非断言异常（没开场、找不到人）只算本条没过，不把整个测试服带崩。 */
    private static void safely(GameTestHelper test, Runnable work) {
        try {
            work.run();
        } catch (net.minecraft.gametest.framework.GameTestException failed) {
            throw failed;
        } catch (RuntimeException error) {
            test.fail(error.toString());
        }
    }

    /** 看着大路时镖车一行人不当面冒出来：十几个人从远处看不见的地方走来，各到各位，镖主到了才开口。 */
    @GameTest(maxTicks = 4 * TIMEOUT)
    public void cartCastWalksInWhenTheRoadIsWatched(GameTestHelper test) {
        walksIn(test, EscortCart.KIND, 0);
    }

    /** 看着村口时擂台一伙人也一样：从远处走来，台上的自己登台。 */
    @GameTest(maxTicks = 4 * TIMEOUT)
    public void ringCastWalksInWhenTheRoadIsWatched(GameTestHelper test) {
        walksIn(test, VillageRing.KIND, 1);
    }

    private static void walksIn(GameTestHelper test, String kind, int lane) {
        CastCheck.watch();
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var scene = new VenueScene[1];
        var early = new String[1];
        PhysiqueGameTest.choose(test, owner, PhysiqueScene.ORDINARY).thenWaitUntil(() ->
                test.assertTrue(CrisisEncounters.current(owner.player()).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    owner.player().setGameMode(GameType.SURVIVAL);
                    // 单开一条远离别的车道的带：四周要撑起一圈能走的地面。
                    scene[0] = new VenueScene(owner.player(), VENUES.south(WALK_IN_BAND).east(lane * WALK_IN_SPACING),
                            VenueScene.GOOD);
                    scene[0].approachable();
                }).thenIdle(2 * LoneStarRoad.SECOND)
                .thenWaitUntil(() -> {
                    var s = scene[0];
                    if (!s.road().hasCurrent() && test.getTick() % LoneStarRoad.SECOND == 0) {
                        // 望着场地正中：车和人都在眼前。
                        s.player.setYRot(180);
                        s.player.setYHeadRot(180);
                        s.player.setXRot(0);
                        s.openInSight(kind, s.center);
                    }
                    test.assertTrue(s.road().hasCurrent(), "看着大路，" + kind + " 一直没开场");
                })
                .thenExecute(() -> safely(test, () -> {
                    var s = scene[0];
                    var c = s.current();
                    for (var role : c.getCastMap().keySet()) {
                        CastCheck.spawnedUnseen(test, s.role(c, role), role);
                    }
                    test.assertTrue(c.getCastMap().keySet().stream().anyMatch(role ->
                            !dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.ready(s.role(c, role))),
                            "站位就在眼前，却没有一个人是走来的");
                }))
                .thenWaitUntil(() -> {
                    var s = scene[0];
                    var c = s.current();
                    s.tick();
                    if (RoadShow.gathering(s.player, c) && early[0] == null) {
                        // 记下头一件抢先发生的事：人没到齐就开了口、动了手、伤了人。
                        early[0] = tooEarly(owner, s, c);
                    }
                    for (var role : c.getCastMap().keySet()) {
                        test.assertTrue(RoadShow.actor(s.player, c, role).filter(mob ->
                                mob.entityTags().contains(RoadShow.STOOD)).isPresent(),
                                "等" + role + "走到站位；没到齐时：" + early[0]);
                    }
                    test.assertTrue(!owner.offers().isEmpty(), "全场到齐了发赏人没开口");
                })
                .thenExecute(() -> test.assertTrue(early[0] == null, "人没到齐：" + early[0]))
                .thenWaitUntil(() -> {
                    // 到齐以后镖车两拨人照旧自己开打；擂台等玩家上台。
                    var s = scene[0];
                    s.tick();
                    test.assertTrue(!kind.equals(EscortCart.KIND) || RoadShow.actor(s.player, s.current(), "guard")
                            .filter(mob -> mob.getTarget() != null).isPresent(), "到齐以后两拨人没开打");
                })
                .thenExecute(owner::close).thenSucceed();
    }

    private static String tooEarly(StoryPlayer owner, VenueScene s, RoadsideCase c) {
        if (!owner.offers().isEmpty()) {
            return "已经报了选项";
        }
        for (var role : c.getCastMap().keySet()) {
            var actor = RoadShow.actor(s.player, c, role);
            if (actor.isEmpty()) {
                return role + " 没了";
            }
            if (actor.get().getTarget() != null || actor.get().getLastHurtByMob() != null) {
                return role + " 已经动了手：打 " + actor.get().getTarget() + "，被 " + actor.get().getLastHurtByMob() + " 打";
            }
        }
        return null;
    }

    private static final int WALK_IN_BAND = 1024;
    private static final int WALK_IN_SPACING = 256;

    private static void castLater(GameTestHelper test, int lane, int roll, String who, String profile,
                                  java.util.function.Function<VenueScene, RoadsideCase> stage, String role) {
        CastCheck.watch();
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var prepared = new VenueScene[1];
        var staged = new RoadsideCase[1];
        PhysiqueGameTest.choose(test, owner, PhysiqueScene.ORDINARY).thenWaitUntil(() ->
                test.assertTrue(CrisisEncounters.current(owner.player()).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    var p = owner.player();
                    p.setGameMode(GameType.SURVIVAL);
                    prepared[0] = new VenueScene(p, VENUES.east(lane * SPACING), roll);
                }).thenIdle(LoneStarRoad.SECOND)
                .thenExecute(() -> safely(test, () -> {
                    prepared[0].open(EscortCart.KIND);
                    staged[0] = stage.apply(prepared[0]);
                }))
                .thenWaitUntil(() -> {
                    test.assertTrue(staged[0] != null, who + "那一段没排出来");
                    prepared[0].tick();
                    test.assertTrue(RoadShow.actor(owner.player(), staged[0], role).filter(
                            dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors::ready).isPresent(), "等" + who + "到位");
                })
                .thenExecute(() -> {
                    var mob = prepared[0].role(staged[0], role);
                    CastCheck.spawnedUnseen(test, mob, who);
                    CastCheck.hit(test, owner.player(), mob, profile, who, () -> {
                        owner.close();
                        test.succeed();
                    });
                });
    }

    /** 人到位以后怎么打他；打完查完调 {@code done} 收尾。 */
    private interface Strike {
        void at(VenueScene scene, net.minecraft.world.entity.Mob mob, Runnable done);
    }

    private static void cast(GameTestHelper test, int lane, String kind, String role, String profile, String who) {
        cast(test, lane, kind, role, who, (s, mob, done) -> CastCheck.hit(test, s.player, mob, profile, who, done));
    }

    private static void cast(GameTestHelper test, int lane, String kind, String role, String who,
                             Strike strike) {
        CastCheck.watch();
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var prepared = new VenueScene[1];
        var opened = new RoadsideCase[1];
        PhysiqueGameTest.choose(test, owner, PhysiqueScene.ORDINARY).thenWaitUntil(() ->
                test.assertTrue(CrisisEncounters.current(owner.player()).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    var p = owner.player();
                    p.setGameMode(GameType.SURVIVAL);
                    prepared[0] = new VenueScene(p, VENUES.east(lane * SPACING), VenueScene.GOOD);
                }).thenIdle(LoneStarRoad.SECOND)
                .thenExecute(() -> safely(test, () -> opened[0] = prepared[0].open(kind)))
                .thenWaitUntil(() -> {
                    test.assertTrue(opened[0] != null, who + "那一场没开");
                    prepared[0].tick();
                    test.assertTrue(RoadShow.actor(owner.player(), opened[0], role).filter(
                            dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors::ready).isPresent(), "等" + who + "到位");
                })
                .thenExecute(() -> {
                    var mob = prepared[0].role(opened[0], role);
                    CastCheck.spawnedUnseen(test, mob, who);
                    strike.at(prepared[0], mob, () -> {
                        owner.close();
                        test.succeed();
                    });
                });
    }

    private static void relogged(GameTestHelper test, int lane, int roll, String kind, Consumer<Run> check,
                                 Consumer<Run> recheck) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var id = owner.player().getUUID();
        var first = new Run[1];
        var back = new StoryPlayer[1];
        PhysiqueGameTest.choose(test, owner, PhysiqueScene.ORDINARY).thenWaitUntil(() ->
                test.assertTrue(CrisisEncounters.current(owner.player()).isPresent(), "等待身体"))
                .thenExecute(() -> owner.player().setGameMode(GameType.SURVIVAL))
                .thenIdle(LoneStarRoad.SECOND).thenExecute(() -> safely(test, () -> {
                    var scene = new VenueScene(owner.player(), VENUES.east(lane * SPACING), roll);
                    first[0] = new Run(test, scene, scene.open(kind), owner);
                    check.accept(first[0]);
                    owner.close();
                })).thenExecuteAfter(SETTLE, () -> back[0] = StoryPlayer.join(test, id))
                .thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(back[0].player()).isPresent(),
                        "等重登"))
                .thenExecute(() -> safely(test, () -> {
                    try (var again = back[0]) {
                        again.player().setGameMode(GameType.SURVIVAL);
                        var scene = VenueScene.resumed(again.player(), first[0].scene.center);
                        recheck.accept(new Run(test, scene, first[0].c, again));
                    }
                })).thenSucceed();
    }

    private static boolean extra(Run r, String source) {
        return StoryScrollChecks.extraMatches(r.scene.player, source, r.c.getActor());
    }

    private static int scrolls(Run r, String source) {
        return StoryScrollChecks.count(r.scene.player, source);
    }

    /**
     * 护车胜、四个镖师都还站着：镖头随赏银递一卷，离你最近的镖师另给一卷；山贼头目开场就带着他那一卷、身上也会。
     * 拿旧快照再推一刻不再给，重登以后也不再给。
     */
    @GameTest(maxTicks = TIMEOUT)
    public void escortVictoryHandsPatronAndGuardScrollsOnce(GameTestHelper test) {
        relogged(test, 19, VenueScene.GOOD, EscortCart.KIND, r -> {
            var s = r.scene;
            var chief = s.role(r.c, "chief");
            var chiefPool = StoryScrolls.pool(StoryScrolls.ESCORT_CHIEF);
            var carried = MobInventories.open(chief).snapshot().stream().filter(stack -> stack.is(chiefPool))
                    .findFirst();
            r.expect(carried.isPresent(), "山贼头目入场没带卷");
            var more = StoryScrolls.extra(StoryScrolls.ESCORT_CHIEF, r.c.getActor());
            r.expect(MobInventories.open(chief).snapshot().stream()
                    .filter(stack -> stack.is(StoryScrolls.extraPool(StoryScrolls.ESCORT_CHIEF))).count()
                    == (more.isPresent() ? 1 : 0), "山贼头目身上的添头那一卷不对");
            r.expect(NpcEquipment.worn(chief).size() == 4, "山贼头目到场没穿齐配给他的皮甲");
            // 会不会这一卷看境界：测试池里的卷要真炁，头目是游炁，学不了只记日志，卷照样随身、死了照样掉。
            s.strike(r.c, "bandit");
            var fighting = s.current();
            r.expect(scrolls(r, StoryScrolls.ESCORT_PATRON) == 0 && scrolls(r, StoryScrolls.ESCORT_GUARD) == 0,
                    "还没打完就给了卷");
            s.retreat(r.c, "chief", "bandit");
            r.expect(s.history(r.c).getEnding().equals("paid"), "护车胜了没收场");
            r.expect(scrolls(r, StoryScrolls.ESCORT_PATRON) == 1, "镖头没随赏银给卷");
            r.expect(scrolls(r, StoryScrolls.ESCORT_GUARD) == 1, "镖师都站着却没给卷");
            r.expect(r.owner.heard("story.meridian_story.escort_cart.scroll.patron")
                    && r.owner.heard("story.meridian_story.escort_cart.scroll.guard"), "给卷那一下没有旁白");
            s.events.tick(s.player, s.view(), fighting);
            r.expect(extra(r, StoryScrolls.ESCORT_PATRON) && extra(r, StoryScrolls.ESCORT_GUARD), "镖局添头那一卷不对");
            r.expect(scrolls(r, StoryScrolls.ESCORT_PATRON) == 1 && scrolls(r, StoryScrolls.ESCORT_GUARD) == 1,
                    "旧快照再推一刻又给了卷");
        }, r -> {
            r.expect(r.scene.history(r.c).getEnding().equals("paid") && !r.scene.road().hasCurrent(),
                    "重登后护车收场没存住");
            r.expect(extra(r, StoryScrolls.ESCORT_PATRON) && extra(r, StoryScrolls.ESCORT_GUARD), "镖局添头那一卷不对");
            r.expect(scrolls(r, StoryScrolls.ESCORT_PATRON) == 1 && scrolls(r, StoryScrolls.ESCORT_GUARD) == 1,
                    "重登以后卷数不对");
        });
    }

    /** 护车胜了，可镖师只剩两个还站着：镖头照给，镖师那一卷不给。 */
    @GameTest(maxTicks = TIMEOUT)
    public void guardScrollNeedsThreeGuardsStanding(GameTestHelper test) {
        run(test, 20, VenueScene.GOOD, EscortCart.KIND, r -> {
            var s = r.scene;
            var away = s.center.west(MountainEncounters.AWAY);
            s.role(r.c, "guard_3").snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(away));
            s.role(r.c, "guard_4").snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(away.north()));
            s.strike(r.c, "bandit");
            s.retreat(r.c, "chief", "bandit");
            r.expect(s.history(r.c).getEnding().equals("paid"), "护车胜了没收场");
            r.expect(scrolls(r, StoryScrolls.ESCORT_PATRON) == 1, "镖头没随赏银给卷");
            r.expect(scrolls(r, StoryScrolls.ESCORT_GUARD) == 0, "镖师只剩两个站着也给了卷");
        });
    }

    /** 帮劫匪：镖车没护住，谁都不给卷。 */
    @GameTest(maxTicks = TIMEOUT)
    public void sidingWithBanditsGivesNoScroll(GameTestHelper test) {
        run(test, 17, VenueScene.GOOD, EscortCart.KIND, r -> {
            var s = r.scene;
            s.strike(r.c, "guard");
            s.retreat(r.c, "guard", "patron");
            r.expect(scrolls(r, StoryScrolls.ESCORT_PATRON) == 0 && scrolls(r, StoryScrolls.ESCORT_GUARD) == 0,
                    "帮劫匪也拿到了镖局的卷");
        });
    }

    /**
     * 村外擂连守三场：发赏人随赏银给一卷（庄家不给）；第三场以前、受伤下台都没有；旧快照再推、重登以后不再给。
     */
    @GameTest(maxTicks = TIMEOUT)
    public void ringPrizeScrollFollowsThirdWinOnce(GameTestHelper test) {
        relogged(test, 18, VenueScene.BAD, VillageRing.KIND, r -> {
            r.enter();
            var s = r.scene;
            r.hit(s.role(r.c, "white"), s.player);
            r.hit(s.role(r.c, "second"), s.player);
            var twoDown = s.current();
            r.expect(scrolls(r, StoryScrolls.RING_PRIZE) == 0, "没守满三场就给了卷");
            r.hit(s.role(r.c, "master"), s.player);
            r.expect(s.history(r.c).getEnding().equals("won"), "三胜没收场");
            r.expect(scrolls(r, StoryScrolls.RING_PRIZE) == 1, "连守三场没给卷");
            r.expect(StoryScrolls.extra(StoryScrolls.RING_PRIZE, r.c.getActor()).isPresent()
                    && extra(r, StoryScrolls.RING_PRIZE), "擂台原有那卷之外没再给一卷");
            r.woodenLine("scroll");
            r.woodenLine("scroll.extra");
            s.events.tick(s.player, s.view(), twoDown.toBuilder()
                    .addBouts("won/" + r.c.getCastOrThrow("master")).build());
            r.expect(scrolls(r, StoryScrolls.RING_PRIZE) == 1, "旧快照再推一刻又给了卷");
        }, r -> r.expect(scrolls(r, StoryScrolls.RING_PRIZE) == 1 && extra(r, StoryScrolls.RING_PRIZE),
                "重登以后卷数不对"));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void originalCrateReturnedWithoutBanditShare(GameTestHelper test) {
        run(test, 1, VenueScene.BAD, EscortCart.KIND, r -> {
            var s = r.scene;
            s.strike(r.c, "chief");
            s.strike(r.c, "guard");
            r.expect(s.current().getStage().equals(EscortCart.GUARDS), "第二击改了阵营");
            s.retreat(r.c, "chief", "bandit");
            r.expect(s.current().getStage().equals(EscortCart.CLAIM), "原主未到场");
            var owner = s.role(s.current(), "owner");
            r.expect("cart_owner".equals(owner.getAttached(StorySkins.SKIN)), "失主没穿自己的皮肤："
                    + owner.getAttached(StorySkins.SKIN));
            s.move(owner.blockPosition().south());
            var box = (Container) s.player.level().getBlockEntity(s.at(RoadVenue.CRATE));
            var pack = MobInventories.open(owner);
            r.expect(s.click(r.c, EscortCart.RETURN), "货单未换回原箱");
            r.expect(box.isEmpty() && s.player.getInventory().countItem(Items.CHEST) == 0, "追赃又领了分赃");
            r.expect(pack.snapshot().stream().anyMatch(stack -> net.minecraft.world.item.ItemStack
                    .isSameItemSameComponents(stack, EscortCart.crate(r.c))), "失主未收到原箱");
            r.expect(!s.click(r.c, EscortCart.RETURN) && s.history(r.c).getEnding().equals("returned"),
                    "原箱重复领取");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void banditVictoryTransfersOnlyCartGoods(GameTestHelper test) {
        run(test, 2, VenueScene.GOOD, EscortCart.KIND, r -> {
            r.scene.strike(r.c, "guard");
            r.scene.retreat(r.c, "guard", "patron");
            r.expect(r.scene.history(r.c).getWinner().equals(EscortCart.BANDITS)
                    && r.scene.player.getInventory().countItem(Items.CHEST) == 1, "未分到车上的一箱货");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void bankWitnessClaimsOnlyAfterBattle(GameTestHelper test) {
        run(test, 3, VenueScene.GOOD, EscortCart.KIND, r -> {
            var s = r.scene;
            s.move(s.at(RoadVenue.BANK));
            r.expect(s.click(r.c, EscortCart.WAIT), "未受理坡上观望");
            r.expect(s.player.getInventory().countItem(Items.CHEST) == 0, "战前领货");
            s.retreat(r.c, "chief", "bandit");
            r.expect(s.history(r.c).getEnding().equals("salvage"), "未给遗货");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void bookmakerCannotAcceptUncoveredStake(GameTestHelper test) {
        run(test, 4, VenueScene.GOOD, VillageRing.KIND, r -> {
            var s = r.scene;
            var house = s.role(r.c, "house");
            var pack = MobInventories.open(house);
            for (int slot = 0; slot < MobInventory.SIZE; slot++) {
                pack.extract(slot, Integer.MAX_VALUE);
            }
            var stake = VenueScene.coins("silver_fragment", 1);
            var item = stake.getItem();
            s.player.getInventory().add(stake);
            s.move(house.blockPosition().south());
            r.expect(!s.click(r.c, VillageRing.BET) && s.current().getStage().equals(RoadShow.OPEN),
                    "庄家没有足额押金也受注");
            r.expect(s.player.getInventory().countItem(item) == 1, "拒注却扣了玩家本金");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void masterCanYieldAliveAfterThreeRealBouts(GameTestHelper test) {
        run(test, 5, VenueScene.BAD, VillageRing.KIND, r -> {
            r.enter();
            var witness = test.spawn(EntityTypes.VILLAGER, 1, 1, 1);
            witness.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(r.scene.center.above().south()));
            for (var role : List.of("white", "second", "master")) {
                r.hit(r.scene.role(r.c, role), r.scene.player);
            }
            var result = r.scene.history(r.c);
            r.expect(result.getBoutsCount() == THREE && result.getRenowned() && result.getEnding().equals("won"),
                    "三胜未领赏传名");
            var purse = new ScenePurse(r.scene.player, r.c);
            r.expect(purse.paid("award"), "未实付赏银");
            r.expect(!CrisisEncounters.ringVictory(r.scene.player, r.c.getNumber()), "同一轮重复传名");
            r.woodenLine("won");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void injuredChallengerYieldsToMaster(GameTestHelper test) {
        run(test, 6, VenueScene.BAD, VillageRing.KIND, r -> {
            r.enter();
            for (var role : List.of("white", "second")) {
                r.hit(r.scene.role(r.c, role), r.scene.player);
            }
            r.hit(r.scene.player, r.scene.role(r.c, "master"));
            var result = r.scene.history(r.c);
            r.expect(result.getWounded() && result.getEnding().equals("hurt"), "受伤败北未记回执");
            r.expect(scrolls(r, StoryScrolls.RING_PRIZE) == 0, "受伤下台也给了卷");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void whiteSashPayoutUsesBothDeposits(GameTestHelper test) {
        run(test, 7, VenueScene.GOOD, VillageRing.KIND, r -> {
            var s = r.scene;
            s.player.getInventory().add(VenueScene.coins("silver_fragment", 1));
            r.wager();
            var fighter = s.role(r.c, "second");
            r.hit(fighter, s.role(r.c, "white"));
            r.expect(r.owner.packets().noneMatch(packet -> packet instanceof BubblePayload bubble
                    && bubble.entityId() == fighter.getId()), "擂台拳手受击冒出嘲讽气泡");
            var purse = new ScenePurse(s.player, r.c);
            r.expect(s.history(r.c).getEnding().equals("bet_good") && purse.paid("pay_cover")
                    && purse.paid("pay_stake") && !purse.paid("award"), "受注没有独立结清两笔实款");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void chosenBanditsCanLoseWithoutPayment(GameTestHelper test) {
        run(test, 8, VenueScene.GOOD, EscortCart.KIND, r -> {
            var s = r.scene;
            s.strike(r.c, "patron");
            s.retreat(r.c, "chief", "bandit");
            var paid = new ScenePurse(s.player, r.c);
            r.expect(!paid.paid("award") && paid.paid("refund_prize")
                    && s.history(r.c).getEnding().equals("withdraw"), "帮贼落败仍领赏");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void guardVictoryPaysAndKeepsOneEscort(GameTestHelper test) {
        run(test, 9, VenueScene.GOOD, EscortCart.KIND, r -> {
            var s = r.scene;
            s.strike(r.c, "bandit");
            s.retreat(r.c, "chief", "bandit");
            var favor = s.history(r.c);
            r.expect(favor.getEscortFavor() && new ScenePurse(s.player, r.c).paid("award"), "镖头未付银留人情");
            var next = s.prepareGround(s.center.north(SPACING));
            var feet = next.relative(s.player.getDirection().getOpposite(), RoadVenue.APPROACH);
            var level = s.player.level();
            level.setBlockAndUpdate(feet.below(), Blocks.DIRT_PATH.defaultBlockState());
            s.move(feet);
            var server = level.getServer();
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
            var now = CrisisEncounters.current(s.player).orElseThrow().getOnlineTicks();
            StoryRaidFixture.roadClock(s.player, now + RoadShow.REST);
            r.expect(s.enterRoad() && s.current().getStage().equals("escort"), "下次同号山路未见镖师");
            var visit = s.current();
            r.expect(!s.history(r.c).getEscortFavor(), "照应未消耗");
            var fork = EscortCart.at(level, next, RoadVenue.FORK);
            s.move(fork);
            s.tick();
            r.expect(s.current().equals(visit), "镖师未到路口就散场");
            s.role(visit, "guard").snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(fork));
            s.tick();
            r.expect(s.history(visit).getEnding().equals("fork"), "两人已到路口却未散场");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void bountyRequiresRealBanditVictory(GameTestHelper test) {
        run(test, 10, VenueScene.BAD, EscortCart.KIND, r -> {
            var s = r.scene;
            s.strike(r.c, "guard");
            s.retreat(r.c, "guard", "patron");
            var warrant = s.history(r.c);
            r.expect(warrant.getWarrants() == 2 && warrant.getReturnParty().equals(EscortCart.WARRANT),
                    "未挂两拨悬赏");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void twoWarrantsArriveAndSettleSeparately(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var holder = new Run[1];
        var player = owner.player();
        var sequence = PhysiqueGameTest.choose(test, owner, PhysiqueScene.ORDINARY).thenWaitUntil(() ->
                test.assertTrue(CrisisEncounters.current(player).isPresent(), "等待身体")).thenExecute(() -> {
            var scene = new VenueScene(player, VENUES, VenueScene.BAD);
            player.setGameMode(GameType.SURVIVAL);
            var c = scene.open(EscortCart.KIND);
            holder[0] = new Run(test, scene, c, owner);
            scene.strike(c, "guard");
            scene.retreat(c, "guard", "patron");
            new RoadScene(player).ground(scene.center.south(SPACING));
            var record = CrisisEncounters.current(player).orElseThrow();
            StoryRaidFixture.roadClock(player, record.getOnlineTicks() + LoneStarRoad.REST);
        });
        waitForWarrant(sequence, holder);
        sequence.thenWaitUntil(() -> {
            var r = holder[0];
            var c = r.scene.history(r.c);
            r.expect(c.getWarrants() == 1 && c.getWarrantOutcomesCount() == 1 && c.getTicket() == 0,
                    "第一拨未独立销签");
            long now = CrisisEncounters.current(r.scene.player).orElseThrow().getOnlineTicks();
            r.expect(c.getReturnAt() >= now + EscortCart.WARRANT_INTERVAL - LoneStarRoad.SECOND,
                    "第二拨未间隔两个在线日");
            StoryRaidFixture.roadClock(r.scene.player, c.getReturnAt());
        });
        waitForWarrant(sequence, holder);
        sequence.thenWaitUntil(() -> {
            var r = holder[0];
            var c = r.scene.history(r.c);
            r.expect(c.getWarrants() == 0 && c.getReturnParty().isEmpty()
                    && c.getWarrantOutcomesList().equals(List.of("escape", "escape")), "两拨未各记收场");
        }).thenExecute(owner::close).thenSucceed();
    }

    private static void waitForWarrant(GameTestSequence sequence, Run[] holder) {
        sequence.thenWaitUntil(() -> {
            var r = holder[0];
            var c = r.scene.history(r.c);
            r.expect(c.getShouted() && !c.getFollowupLeader().isEmpty(), "等本拨悬赏人到场");
            var leader = MountainEncounters.actor(r.scene.player, c.getFollowupLeader()).orElseThrow();
            r.expect(!leader.entityTags().contains("meridian.no_taunt"), "悬赏来犯头目误挂访客静音标签");
            r.expect(CrisisEncounters.leaveRoad(r.scene.player, c.getTicket()), "本拨到场签没有对应的轻场");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void fixedBoutPaysHouseAfterWhiteSashYields(GameTestHelper test) {
        run(test, 11, VenueScene.BAD, VillageRing.KIND, r -> {
            var s = r.scene;
            s.player.getInventory().add(VenueScene.coins("silver_fragment", 1));
            r.wager();
            var level = s.player.level();
            var past = s.current().toBuilder().setArrivedAt(level.getGameTime() - TIMEOUT).build();
            s.events.update(s.player, s.current(), past);
            s.tick();
            var purse = new ScenePurse(s.player, r.c);
            r.expect(s.history(r.c).getEnding().equals("bet_bad") && purse.paid("pay_cover")
                    && purse.paid("pay_stake"), "串局未收回两份押金");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void exposedLotsReturnRealDepositBeforeThanks(GameTestHelper test) {
        run(test, 12, VenueScene.GOOD, VillageRing.KIND, r -> {
            r.scene.strike(r.c, "house");
            var purse = new ScenePurse(r.scene.player, r.c);
            r.expect(r.scene.history(r.c).getEnding().equals("exposed") && purse.paid("return_deposit")
                    && purse.paid("thanks") && !purse.paid("pay_stake"), "揭庄未按实退钱");
            r.woodenLine("exposed");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void leavingPlatformForfeitsThreeBoutPrize(GameTestHelper test) {
        run(test, 13, VenueScene.GOOD, VillageRing.KIND, r -> {
            r.enter();
            r.scene.move(r.scene.center.south(RoadVenue.APPROACH));
            r.scene.tick();
            r.expect(r.scene.history(r.c).getEnding().equals("left")
                    && !new ScenePurse(r.scene.player, r.c).paid("award"), "自己下台仍领赏");
            r.woodenLine("left");
        });
    }

    /**
     * 新镖车（用户建筑 9×16×16）：每个角色站在用户摆的标记上、朝向按标记；货箱是镖主北边那只箱子；
     * 收场以后车身连车尾外那片地都还原成空地。
     */
    @GameTest(maxTicks = TIMEOUT)
    public void cartCastStandsOnUserMarkers(GameTestHelper test) {
        run(test, 14, VenueScene.GOOD, EscortCart.KIND, r -> {
            var s = r.scene;
            var level = s.player.level();
            var venue = RoadVenue.get(level);
            for (var role : EscortCart.CAST) {
                var mob = s.role(r.c, role.name());
                var spot = s.at(role.offset());
                r.expect(mob.blockPosition().equals(spot), role.name() + " 没站在标记上：" + mob.blockPosition()
                        + " 应在 " + spot);
                var local = role.name().startsWith("chief") || RoadShow.title(role.name()).equals("bandit")
                        ? net.minecraft.core.Direction.NORTH : net.minecraft.core.Direction.SOUTH;
                float yaw = venue.facing(s.center, EscortCart.KIND, local).toYRot();
                r.expect(Math.abs(net.minecraft.util.Mth.wrapDegrees(mob.getYRot() - yaw)) < 1, role.name()
                        + " 朝向不对：" + mob.getYRot() + " 应为 " + yaw);
                r.expect(level.getBlockState(spot.below()).isSolid(), role.name() + " 脚下悬空");
            }
            var patron = s.role(r.c, "patron").blockPosition();
            r.expect(level.getBlockState(patron.below()).is(Blocks.SPRUCE_PLANKS), "镖主没站在车板上");
            var crate = s.at(RoadVenue.CRATE);
            r.expect(level.getBlockState(crate).is(Blocks.CHEST) && crate.distManhattan(patron) == 1,
                    "货箱不是镖主北边那只箱子");
            r.expect(((Container) level.getBlockEntity(crate)).getItem(0).is(Items.CHEST), "货箱里没有本案的货");
            r.expect(level.getBlockEntity(s.at(new BlockPos(0, 6, 7))) instanceof
                    net.minecraft.world.level.block.entity.SignBlockEntity sign
                    && sign.getFrontText().getMessage(0, false).getString().contains("镇远镖"),
                    "车尾告示牌没带原字");
            r.expect(venue.available(level, s.center, EscortCart.KIND, s.player.blockPosition()) == false,
                    "车在场时场地仍算空着");
            var body = new java.util.ArrayList<BlockPos>();
            for (int x = 0; x <= 8; x++) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z <= 15; z++) {
                        body.add(s.at(new BlockPos(x, y, z).subtract(RoadVenue.CART_ANCHOR)));
                    }
                }
            }
            s.strike(r.c, "guard");
            s.retreat(r.c, "guard", "patron");
            r.expect(r.scene.history(r.c).getWinner().equals(EscortCart.BANDITS), "未按劫匪得手收场");
            for (var pos : body) {
                r.expect(level.getBlockState(pos).isAir(), "收场后车没拆净：" + pos.toShortString() + " "
                        + level.getBlockState(pos));
            }
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void escortCastWearsTheirSkins(GameTestHelper test) {
        // 劫镖一案：镖头、山贼头目各一张；四个镖师、六个喽啰每人一张（同场十张各不相同，不是群演池）。
        run(test, 15, VenueScene.GOOD, EscortCart.KIND, r -> {
            var seen = new java.util.HashSet<String>();
            for (var role : EscortCart.CAST) {
                var mob = r.scene.role(r.c, role.name());
                String want = switch (RoadShow.title(role.name())) {
                    case "patron" -> "escort_chief";
                    case "guard" -> role.name().equals("guard") ? "escort_guard" : "escort_" + role.name();
                    case "chief" -> "bandit_chief";
                    default -> role.name();
                };
                String worn = mob.getAttached(StorySkins.SKIN);
                r.expect(want.equals(worn), role.name() + " 穿的是 " + worn + "，应为 " + want);
                r.expect(seen.add(worn), role.name() + " 和同场的人穿同一张皮：" + worn);
            }
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void ringRolesWearTheirOwnSkinsAndPoolPicksByIdentity(GameTestHelper test) {
        // 村外擂七个角色人物志里各有条目：各穿自己的 ring_<角色> 皮肤，同场七张各不相同，也不是群演池里的；
        // 旁边自己生出来的村民不穿。无名路人才走池：按性别、年纪挑，挑法只由 UUID、身份和邻居决定。
        run(test, 16, VenueScene.GOOD, VillageRing.KIND, r -> {
            var worn = new java.util.HashSet<String>();
            for (var role : VillageRing.CAST) {
                var mob = r.scene.role(r.c, role.name());
                String skin = mob.getAttached(StorySkins.SKIN);
                r.expect(("ring_" + role.name()).equals(skin), role.name() + " 穿的是 " + skin);
                r.expect(!StorySkins.POOL.contains(skin), role.name() + " 套了群演池的皮：" + skin);
                r.expect(worn.add(skin), role.name() + " 和同场的人撞脸：" + skin);
            }
            var level = r.scene.player.level();
            var bystander = EntityTypes.VILLAGER.create(level,
                    net.minecraft.world.entity.EntitySpawnReason.COMMAND);
            var patron = r.scene.role(r.c, "patron");
            bystander.snapTo(patron.getX() + 1, patron.getY(), patron.getZ(), 0, 0);
            level.addFreshEntity(bystander);
            r.expect(!bystander.hasAttached(StorySkins.SKIN), "旁边的普通村民也穿上了皮肤");
            bystander.discard();
            // 挑法只由 UUID 和附近已穿的决定：同一 UUID、同样的邻居，挑出来一样；起点那张被占了就换下一张。
            var id = java.util.UUID.fromString("00000000-0000-0000-0000-00000000002a");
            String first = StorySkins.passerby(id, List.of());
            r.expect(first.equals(StorySkins.passerby(id, List.of())), "同一个人两次挑的不一样");
            r.expect(!first.equals(StorySkins.passerby(id, List.of(first))), "起点那张被占了还挑它");
            r.expect(first.equals(StorySkins.passerby(id, StorySkins.POOL)), "池里全被占时没退回起点那张");
            // 按身份挑：要女人就不会是男装，要老人就不会是壮年；池里男女老少都有。
            for (long n = 0; n < 40; n++) {
                var any = new java.util.UUID(n * 7919, n * 104729 + 3);
                r.expect("女".equals(StorySkins.sexOf(StorySkins.passerby(any, List.of(), "女", null))), "要女人挑出了男装");
                r.expect("老".equals(StorySkins.ageOf(StorySkins.passerby(any, List.of(), null, "老"))), "要老人挑出了壮年");
            }
            long women = StorySkins.POOL.stream().filter(p -> StorySkins.sexOf(p).equals("女")).count();
            long old = StorySkins.POOL.stream().filter(p -> StorySkins.ageOf(p).equals("老")).count();
            r.expect(women >= 3 && old >= 3, "池里女装 " + women + " 张、老人 " + old + " 张，太少");
            // 公共入口：别的附属登记的皮肤能穿、能认、贴图走登记的；同 ID 换贴图或撞自带 ID 都拒。
            var other = net.minecraft.resources.Identifier.fromNamespaceAndPath("other_addon", "textures/skin_a.png");
            StorySkins.register("other_addon:grocer", other);
            StorySkins.register("other_addon:grocer", other);
            r.expect(StorySkins.known("other_addon:grocer") && !StorySkins.known("other_addon:nobody"), "登记后认不出");
            r.expect(other.equals(StorySkins.texture("other_addon:grocer")), "贴图没走登记的");
            r.expect(StorySkins.texture("apothecary_keeper").getPath().endsWith("npc/apothecary_keeper.png"),
                    "自带人物的贴图路径不对");
            boolean swapped = false;
            try {
                StorySkins.register("other_addon:grocer", net.minecraft.resources.Identifier.fromNamespaceAndPath(
                        "other_addon", "textures/skin_b.png"));
            } catch (IllegalArgumentException expected) {
                swapped = true;
            }
            boolean clash = false;
            try {
                StorySkins.register("blacksmith", other);
            } catch (IllegalArgumentException expected) {
                clash = true;
            }
            r.expect(swapped && clash, "重复登记换贴图或撞自带 ID 没被拒");
            var shopkeeper = EntityTypes.VILLAGER.create(level,
                    net.minecraft.world.entity.EntitySpawnReason.COMMAND);
            StorySkins.dress(shopkeeper, "other_addon:grocer");
            r.expect("other_addon:grocer".equals(shopkeeper.getAttached(StorySkins.SKIN)), "登记的人物没穿上");
        });
    }
}
