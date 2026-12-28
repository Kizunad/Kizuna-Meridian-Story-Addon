package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.StoryRaidFixture;
import dev.kizuna.meridian.story.server.OriginGoals;
import dev.kizuna.meridian.taunts.fabric.BubblePayload;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

public final class FateGameTest {
    /** 算命人从视线外走来最多半分钟、生火四秒半，留足。 */
    private static final int LIMIT = 2400;
    private static final int SECOND = 20;
    private static final double KNEEL_TOLERANCE = 0.05;
    private static final int SCROLL_SEARCH = 64;
    /**
     * 各用例的路段落在固定远处、相隔 2048 格（大于庙的复用半径 768 的两倍）。原先按本用例原点外推 360 格、
     * 相隔 144 格：原点随整仓用例多少而挪，收煞、镇煞两条会落到一处，搜命帖时找到对方的庙（对方区块已卸、
     * 认不出庙，卡在 search），或两人进同一座庙、地上落两卷。
     */
    private static final BlockPos REGION = new BlockPos(-30_000, 0, -30_000);
    private static final int APART = 2048;
    private static final int PRICE = 8;
    private static final int SILVER_FRAGMENT = 100;
    private static final int OUTSIDE_TALK_RANGE = 8;
    private static final int BEHIND_WALL = 3;
    private static final double WALKED_ON = 8;
    private static final int READING_OPTIONS = 2;
    private static final int ESCORT_OPENING_ROW = 2;
    private static final double LOW = 0.34;
    private static final int SAMPLE_TICKETS = 512;

    @GameTest(maxTicks = LIMIT)
    public void payingForTheReadingRevealsTheLoneStarQuest(GameTestHelper test) {
        // 孤星的长线（候选一「身世」，暂定）：付钱听完批命，算命人摸到衣领里的布角认出针脚，长线透露、
        // 村里那桩旧闻开起来；目标包只报一次透露，当前是去村里打听。不付钱走开的不透露。
        var run = new Case(test, 7, PhysiqueScene.LONE);
        int[] teller = new int[1];
        var sequence = run.start()
                .thenWaitUntil(() -> GoalChecks.baseline(test, run.owner, OriginGoals.LONE_STAR));
        run.approach(sequence, "reading", "reading");
        sequence.thenExecute(() -> {
            Item cash = BuiltInRegistries.ITEM.getValue(Identifier.parse("meridian_currency:copper_cash"));
            run.owner.player().getInventory().add(new ItemStack(cash, PRICE));
            teller[0] = run.scene.actor().getId();
            run.talk(0);
        }).thenWaitUntil(() -> run.at("escort"))
                .thenExecute(() -> {
                    var progress = run.scene.progress();
                    test.assertTrue(progress.getQuest().getRevealed(), "付钱听完批命没透露");
                    test.assertTrue(progress.getLinesOrThrow(FateQuest.RUMOR_LINE).getChapter()
                            .equals(FateQuest.RUMOR_CHAPTER), "村里那桩旧闻没开起来");
                    var stitch = Component.translatable("story.meridian_story.fate_quest.stitch");
                    test.assertTrue(run.owner.packets().filter(BubblePayload.class::isInstance)
                            .map(BubblePayload.class::cast)
                            .anyMatch(bubble -> bubble.entityId() == teller[0] && stitch.equals(bubble.line())),
                            "算命人没说认出针脚那一句");
                })
                .thenWaitUntil(() -> GoalChecks.unveiled(test, run.owner, OriginGoals.LONE_STAR, "rumor"));
        sequence.thenExecute(run::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void walkingAwayFromTheReadingKeepsTheQuestHidden(GameTestHelper test) {
        // 不付钱就走：不透露，目标包只有来历钩子，不弹横幅（等拿到破幡庙的手札再透露）。
        var run = new Case(test, 8, PhysiqueScene.LONE);
        var sequence = run.start()
                .thenWaitUntil(() -> GoalChecks.baseline(test, run.owner, OriginGoals.LONE_STAR));
        run.approach(sequence, "reading", "reading");
        sequence.thenExecute(() -> run.talk(1)).thenWaitUntil(() -> run.at("escort"))
                .thenExecute(() -> test.assertTrue(!run.scene.progress().getQuest().getRevealed(), "没听完也透露了"))
                .thenExecute(() -> GoalChecks.hidden(test, run.owner, OriginGoals.LONE_STAR))
                .thenExecute(run::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void anEarlyTempleDoesNotSkipTheStoryAhead(GameTestHelper test) {
        // 听了村里的传闻，庙会比以前早立起来（走查 V5）：没走到庙那一章，进庙也不跳过前面的事。
        var run = new Case(test, 14, PhysiqueScene.LONE);
        run.start().thenWaitUntil(() -> run.at("reading")).thenExecute(() -> {
            var player = run.owner.player();
            var altar = MidnightScene.raiseTemple(player).orElseThrow();
            player.setPos(Vec3.atBottomCenterOf(TempleMarkets.get(player.level()).site(altar).yard()));
        }).thenExecuteAfter(SECOND * 3, () -> {
            run.at("reading");
            var progress = run.scene.progress();
            test.assertTrue(progress.getLinesOrThrow(FateRoad.LINE).getOutcomesCount() == 0, "进庙就算走过了前面的章");
            test.assertTrue(!progress.getFate().hasTemple(), "没拿到命帖就认了庙");
            test.assertTrue(CrisisEncounters.current(run.owner.player()).orElseThrow().getPending().getParty()
                    .isEmpty(), "没到庙那一章就来了人");
            run.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void ordinaryWalkerCanLodgeButCannotReceiveReading(GameTestHelper test) {
        var run = new Case(test, 0, PhysiqueScene.ORDINARY);
        var sequence = run.start();
        sequence.thenExecute(run.road::readyRoad);
        run.walkUntil(sequence, LoneStarRoad.SCOUT);
        sequence.thenExecute(() -> {
            run.road.win();
            test.assertTrue(!run.scene.progress().containsLines(FateRoad.LINE), "平常出身启动了批命");
            test.assertTrue(run.scene.progress().getRoad().getDraws() == 0, "普通人走进了孤星抽签");
        }).thenWaitUntil(() -> test.assertTrue(run.road.delivered("waybill"), "普通人没领到自己的驿记"))
                .thenExecute(run::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void killedSeerStaysGoneUntilYouLeave(GameTestHelper test) {
        // 批命那章打死算命人：原地不再请一位，身上不掉东西；本人走远再回来，才另来一位。
        var run = new Case(test, 6, PhysiqueScene.LONE);
        var sequence = run.start();
        var first = new java.util.UUID[1];
        var home = new net.minecraft.world.phys.Vec3[1];
        run.meet(sequence, "reading");
        sequence.thenExecute(() -> {
            var seer = run.scene.actor();
            first[0] = seer.getUUID();
            home[0] = run.owner.player().position();
            seer.kill(run.owner.player().level());
        }).thenExecuteAfter(SECOND * 4, () -> {
            var player = run.owner.player();
            test.assertTrue(run.scene.actor() == null, "算命人被打死后原地又来一位");
            var dropped = player.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    player.getBoundingBox().inflate(16)).stream().map(item -> item.getItem().toString()).toList();
            test.assertTrue(dropped.isEmpty(), "算命人死了掉东西：" + dropped);
            player.setPos(home[0].add(0, 0, 64));
        }).thenExecuteAfter(SECOND * 2, () -> run.owner.player().setPos(home[0]))
                .thenWaitUntil(() -> test.assertTrue(run.scene.actor() != null
                        && !run.scene.actor().getUUID().equals(first[0]), "走远再回来，算命人没另来一位"))
                .thenExecute(run::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT + FateScenes.RELIST)
    public void readingAndEscortOpenOnceWhenVisible(GameTestHelper test) {
        var run = new Case(test, 5, PhysiqueScene.LONE);
        var sequence = run.start();
        // 他坐定的那一刻就会开场，所以趁他还在走来、生火时先退到范围外（量火堆，他就坐在火边）。
        sequence.thenWaitUntil(() -> {
            run.at("reading");
            test.assertTrue(run.scene.actor() != null && FateSeer.hearth(run.scene.actor()).isPresent(),
                    "等待 reading 现场演员");
        }).thenExecute(() -> {
            var hearth = Vec3.atBottomCenterOf(FateSeer.hearth(run.scene.actor()).orElseThrow());
            run.owner.player().setPos(hearth.add(0, 0, OUTSIDE_TALK_RANGE + 2));
        }).thenWaitUntil(() -> test.assertTrue(run.scene.actor().entityTags().contains(FateSeer.SETTLED),
                "等待算命人生火坐定"))
                .thenExecuteAfter(SECOND, () -> {
                    test.assertTrue(run.owner.offers(FateScenes.ACTION).isEmpty(), "批命在范围外提前开场");
                    run.hideReadingBehindWall();
                }).thenExecuteAfter(SECOND, () -> {
                    test.assertTrue(run.owner.offers(FateScenes.ACTION).isEmpty(), "批命隔墙提前开场");
                    run.clearReadingWall();
                }).thenWaitUntil(() -> test.assertTrue(
                        !run.owner.offers(FateScenes.ACTION).isEmpty(), "批命未自动开场"));
        sequence.thenExecuteAfter(SECOND, () -> {
            // 算命人坐在自己生的火边摆卦，开场那一刻侧耳听你。
            var actor = run.scene.actor();
            var fire = FateSeer.hearth(actor).orElseThrow();
            StoryPoseChecks.seatedAtFire(test, actor, FateSeer.DIVINE,
                    FateSeer.seatReach(run.owner.player().level(), fire, actor.position()));
            String seer = run.scene.actor().getAttached(StorySkins.SKIN);
            test.assertTrue("blind_seer".equals(seer), "算命人穿的是 " + seer);
            test.assertTrue(StoryPoses.acted(run.scene.actor()).contains(FateSeer.LISTEN), "批命开场时算命人没有侧耳");
            run.checkOpening("reading", READING_OPTIONS, 1);
            run.choose(1);
        });
        run.approach(sequence, "escort", "escort.scene");
        sequence.thenExecuteAfter(SECOND, () -> {
            run.checkOpening("escort.scene", 1, ESCORT_OPENING_ROW);
            String escort = run.scene.actor().getAttached(StorySkins.SKIN);
            test.assertTrue("young_escort".equals(escort) && !"escort_guard".equals(escort),
                    "年轻镖师穿的是 " + escort);
        }).thenExecuteAfter(FateScenes.RELIST, () -> {
            // 那一排早被聊天顶走了：再搭话重列一排，新旧两排是同一轮。
            var before = run.owner.offers(FateScenes.ACTION);
            run.owner.player().setPos(run.scene.actor().position());
            StoryGameTest.use(run.owner, run.scene.actor());
            var after = run.owner.offers(FateScenes.ACTION);
            test.assertTrue(after.size() == before.size() + 1, "过了很久再搭话没有重列选项");
            test.assertTrue(after.getLast().equals(before.getLast()), "重列的不是同一轮");
            run.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void blindSeerWalksInLightsHisOwnFireAndTakesItAway(GameTestHelper test) {
        // 走查 4D（12-04）：玩家不用生篝火。算命人从看不见的地方走来，在玩家前方蹲下生火、坐下摆卦；收摊时火跟着收走。
        var run = new Case(test, 9, PhysiqueScene.LONE);
        var hearth = new BlockPos[1];
        var seer = new Mob[1];
        run.start().thenWaitUntil(() -> {
            run.at("reading");
            test.assertTrue(run.scene.actor() != null, "算命人没来");
        }).thenExecute(() -> {
            seer[0] = run.scene.actor();
            var player = run.owner.player();
            test.assertTrue(!FateSeer.seen(player, seer[0].getEyePosition()), "算命人在玩家眼前凭空出现");
            test.assertTrue(seer[0].distanceTo(player) >= 17, "算命人出现得太近：" + seer[0].distanceTo(player));
            hearth[0] = FateSeer.hearth(seer[0]).orElseThrow();
            test.assertTrue(player.level().getBlockState(hearth[0]).isAir(), "算命人还没到，火已经在了");
            test.assertTrue(BlockPos.findClosestMatch(player.blockPosition(), 3, 2,
                    pos -> player.level().getBlockState(pos).is(BlockTags.CAMPFIRES)).isEmpty(), "场地上有现成的篝火");
            // 他还在路上，你已经走过去了：站到他来路的对面，他该绕到你这一侧坐。
            var center = Vec3.atBottomCenterOf(hearth[0]);
            var onward = center.subtract(seer[0].position()).multiply(1, 0, 1).normalize();
            player.setPos(center.add(onward.scale(WALKED_ON)));
        }).thenWaitUntil(() -> test.assertTrue(StoryPoses.acted(seer[0]).contains(FateSeer.KINDLE),
                "算命人没有走到火堆前蹲下生火，还在 " + seer[0].blockPosition() + "，火堆 " + hearth[0]))
                .thenExecute(() -> {
                    // 空地上身后有余地：跪在火堆四邻那格中心再往外退半格，吹火时脸不进火里。
                    double kneel = seer[0].position().subtract(Vec3.atBottomCenterOf(hearth[0])).horizontalDistance();
                    test.assertTrue(Math.abs(kneel - (1 + FateSeer.BACK_OFF)) < KNEEL_TOLERANCE,
                            "生火时离火堆中心 " + kneel + " 格，该是 " + (1 + FateSeer.BACK_OFF));
                })
                .thenWaitUntil(() -> test.assertTrue(seer[0].entityTags().contains(FateSeer.SETTLED), "算命人没坐定"))
                .thenExecute(() -> {
                    var level = run.owner.player().level();
                    test.assertTrue(level.getBlockState(hearth[0]).is(Blocks.CAMPFIRE), "算命人生的火不在");
                    // 坐在玩家这一侧，身后有余地，比火边坐姿再退半格。
                    StoryPoseChecks.seatedThisSideOfFire(test, seer[0], FateSeer.DIVINE, FateSeer.SEAT,
                            run.owner.player().position());
                    test.assertTrue(seer[0].entityTags().contains(StoryPoses.GROUNDED), "摆卦的算命人没标坐地，交谈会让他起身");
                    test.assertTrue(seer[0].entityTags().contains(StoryPoses.PLAYER_SKELETON),
                            "穿专属皮肤的算命人没标玩家骨架，会去播村民袍子版");
                    FateSeer.rise(seer[0]);
                    test.assertTrue(!seer[0].entityTags().contains(StoryPoses.GROUNDED)
                            && !seer[0].entityTags().contains(StoryPoses.PREFIX + FateSeer.DIVINE), "收起摆卦后坐地标签还在");
                    seer[0].discard();
                }).thenExecuteAfter(1, () -> {
                    test.assertTrue(!run.owner.player().level().getBlockState(hearth[0]).is(BlockTags.CAMPFIRES),
                            "算命人收摊后火还留着");
                    run.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void poorWalkerLeavesAndOnlyDeathStartsMourning(GameTestHelper test) {
        var run = new Case(test, 1, PhysiqueScene.LONE);
        var sequence = run.start();
        run.approach(sequence, "reading", "reading");
        sequence.thenExecute(() -> {
            run.talk(0);
            run.at("reading");
            // 付不起不用掉这一轮：同一行再点还是说付不起，不是「选过了」。
            run.choose(0);
            test.assertTrue(run.owner.heard(FateScenes.PREFIX + "poor")
                    && !run.owner.heard("screen.meridian_story.choice_repeated"), "付不起一次，那一行就作废了");
            run.talk(1);
        });
        run.joinEscort(sequence);
        sequence.thenExecute(() -> {
            var escort = run.scene.actor();
            var registry = escort.registryAccess();
            var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registry);
            escort.saveWithoutId(output);
            run.saved = output.buildResult();
            escort.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        }).thenExecuteAfter(SECOND * 2, () -> {
            run.at("walking");
            test.assertTrue(run.scene.progress().getFate().getGrievingUntil() == 0, "仅卸载就记了丧伴");
            var level = run.scene.player().level();
            var restored = EntityTypes.VILLAGER.create(level, EntitySpawnReason.LOAD);
            restored.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), run.saved));
            test.assertTrue(level.addFreshEntity(restored) && run.scene.actor() == restored, "原同行者未能重新绑定");
            restored.die(restored.damageSources().generic());
        }).thenWaitUntil(() -> {
            run.at("paid_hand");
            var fate = run.scene.progress().getFate();
            test.assertTrue(!fate.getDeceased().isEmpty()
                    && fate.getGrievingUntil() > run.road.record().getOnlineTicks()
                    && run.scene.player().hasEffect(GraveMood.EFFECT), "真死未登记长期低落");
        }).thenExecute(run::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void readingFeeGoesThroughTheCurrencyServiceWithChange(GameTestHelper test) {
        // 走查 D16：身上只有一块碎银（一百文）也能付八文卦金，找回九十二文；原来只认实物铜钱，会说付不起。
        var run = new Case(test, 10, PhysiqueScene.LONE);
        var sequence = run.start();
        run.approach(sequence, "reading", "reading");
        sequence.thenExecute(() -> {
            var inventory = run.owner.player().getInventory();
            Item silver = BuiltInRegistries.ITEM.getValue(Identifier.parse("meridian_currency:silver_fragment"));
            Item cash = BuiltInRegistries.ITEM.getValue(Identifier.parse("meridian_currency:copper_cash"));
            inventory.add(new ItemStack(silver));
            run.talk(0);
            int value = inventory.countItem(cash) + SILVER_FRAGMENT * inventory.countItem(silver);
            test.assertTrue(inventory.countItem(silver) == 0 && value == SILVER_FRAGMENT - PRICE,
                    "碎银付卦金没找对零：铜钱 " + inventory.countItem(cash) + "，碎银 " + inventory.countItem(silver));
            test.assertTrue(!run.owner.heard(FateScenes.PREFIX + "poor"), "身上有碎银还说付不起");
        }).thenExecute(run::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void strikeReadingAndProtectEscortAtGate(GameTestHelper test) {
        var run = new Case(test, 2, PhysiqueScene.LONE);
        var sequence = run.start();
        run.meet(sequence, "reading");
        sequence.thenExecute(() -> run.scene.strike(run.scene.actor()));
        run.joinEscort(sequence);
        sequence.thenWaitUntil(() -> {
            var progress = run.scene.progress();
            var state = FateRoad.state(progress);
            String chapter = state.getChapter();
            if (chapter.equals("walking")) {
                var fate = progress.getFate();
                test.assertTrue(fate.hasGate(), "护送未登记村口");
                var player = run.scene.player();
                var escort = FateScenes.actor(player, fate);
                test.assertTrue(escort != null && escort.isAlive(), "等待本场活着的镖师");
                var site = Vec3.atBottomCenterOf(BlockPos.of(fate.getGate()).south());
                escort.setPos(site);
                player.setPos(site);
            }
            test.assertTrue(chapter.equals("paid_hand"), "等候 paid_hand，实际 " + chapter);
            test.assertTrue(state.getOutcomesOrThrow("reading").equals("strike") && state.containsClaims("cord"),
                    "动手应答或活着到村口丢失");
        }).thenExecute(run::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void drawingCurrentChangesOnlyAfterReadingAndChoice(GameTestHelper test) {
        new Case(test, 3, PhysiqueScene.LONE).finish(FateRoad.Grade.DRAWN);
    }

    @GameTest(maxTicks = LIMIT)
    public void stillingCurrentChangesOnlyAfterReadingAndChoice(GameTestHelper test) {
        new Case(test, 4, PhysiqueScene.LONE).finish(FateRoad.Grade.STILLED);
    }

    @GameTest(maxTicks = LIMIT)
    public void templeScrollCountSkipsOtherPlayersDrops(GameTestHelper test) {
        // 两场批命的邪修可能倒在同一处：别人那卷落在旁边，不能算进本人的数。
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var player = owner.player();
        var scroll = StoryScrolls.pick(StoryScrolls.pool(StoryScrolls.TEMPLE_MASTER), 0L).orElseThrow();
        test.assertTrue(templeScrolls(player) == 0, "还没落卷就数到了");
        var drops = new ArrayList<ItemEntity>();
        // 刚放下的落地物要等所在区段可见才查得到（整仓跑时测试场地多、开得慢），每回等全看得见再数。
        test.startSequence().thenExecute(() -> {
            drops.add(dropScroll(player, scroll, UUID.randomUUID()));
            drops.add(dropScroll(player, scroll, null));
        }).thenWaitUntil(() -> test.assertTrue(visible(player, drops) == 2, "别人那卷、无主的卷还没落地可见"))
                .thenExecute(() -> {
                    test.assertTrue(templeScrolls(player) == 0, "别人那卷、无主的卷算进了本人");
                    drops.add(dropScroll(player, scroll, player.getUUID()));
                }).thenWaitUntil(() -> test.assertTrue(visible(player, drops) == 3, "本人那卷还没落地可见"))
                .thenExecute(() -> {
                    test.assertTrue(templeScrolls(player) == 1, "本人那卷没数到");
                    drops.forEach(Entity::discard);
                    owner.close();
                }).thenSucceed();
    }

    private static ItemEntity dropScroll(ServerPlayer player, Item scroll, UUID target) {
        // 拣不起来：只看计数认不认主，不让测试玩家把本人那卷拣进背包。
        var dropped = new ItemEntity(player.level(), player.getX(), player.getY(), player.getZ(),
                new ItemStack(scroll), 0, 0, 0);
        dropped.setTarget(target);
        dropped.setUnlimitedLifetime();
        dropped.setNeverPickUp();
        player.level().addFreshEntity(dropped);
        return dropped;
    }

    /** 刚放下的几卷里，按范围查得到的有几卷；别的测试落在附近的卷不算。 */
    private static int visible(ServerPlayer player, List<ItemEntity> drops) {
        return player.level().getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(SCROLL_SEARCH),
                drops::contains).size();
    }

    /** 庙中邪修那一卷：地上落给本人的（只有本人拣得起）和本人身上加起来几份。 */
    static int templeScrolls(ServerPlayer player) {
        var pool = StoryScrolls.pool(StoryScrolls.TEMPLE_MASTER);
        int ground = player.level().getEntitiesOfClass(ItemEntity.class,
                player.getBoundingBox().inflate(SCROLL_SEARCH),
                item -> item.getItem().is(pool) && player.getUUID().equals(pickupTarget(item))).stream()
                .mapToInt(item -> item.getItem().getCount()).sum();
        return ground + StoryScrollChecks.count(player, StoryScrolls.TEMPLE_MASTER);
    }

    /** 落地物只许谁拣（ItemEntity 没有公开的读法，取存档里的 Owner）。 */
    private static UUID pickupTarget(ItemEntity item) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, item.level().registryAccess());
        item.saveWithoutId(output);
        return output.buildResult().read("Owner", UUIDUtil.CODEC).orElse(null);
    }

    // ---- 逐人：登场没人看见、挨打照人物反应（任务书 V012-G 三）；古庙剑客在 temple 那一段里核 ----

    @GameTest(maxTicks = LIMIT)
    public void castBlindSeerBegsThenFleesWhenStruck(GameTestHelper test) {
        var run = new Case(test, 11, PhysiqueScene.LONE);
        var sequence = run.start();
        run.meet(sequence, "reading");
        sequence.thenExecute(() -> {
            var seer = run.scene.actor();
            CastCheck.spawnedUnseen(test, seer, "盲眼算命人");
            run.owner.player().setPos(seer.position());
            CastCheck.hit(test, run.owner.player(), seer, StoryReactions.PLEADER, "盲眼算命人", () -> {
                run.close();
                test.succeed();
            });
        });
    }

    @GameTest(maxTicks = LIMIT)
    public void castYoungEscortFightsBackWhenStruck(GameTestHelper test) {
        var run = new Case(test, 12, PhysiqueScene.LONE);
        var sequence = run.start();
        run.meet(sequence, "reading");
        sequence.thenExecute(() -> run.scene.strike(run.scene.actor()));
        run.joinEscort(sequence);
        sequence.thenExecute(() -> {
            var escort = run.scene.actor();
            CastCheck.spawnedUnseen(test, escort, "少年镖师");
            CastCheck.hit(test, run.owner.player(), escort, StoryReactions.FIGHTER, "少年镖师", () -> {
                run.close();
                test.succeed();
            });
        });
    }

    private static final class Case {
        final GameTestHelper test;
        final String origin;
        final StoryPlayer owner;
        final RoadScene road;
        final FateScene scene;
        final BlockPos trail;
        BlockPos gate;
        CompoundTag saved;
        double normalSpeed;
        int baseline;
        WalkInGround ground;
        BitSet initialFate;
        BitSet initialFootman;

        Case(GameTestHelper test, int index, String origin) {
            this.test = test;
            this.origin = origin;
            owner = StoryPlayer.join(test, StoryPlayer.offered(test, origin));
            road = new RoadScene(owner.player());
            scene = new FateScene(owner.player());
            trail = REGION.east(index * APART);
        }

        GameTestSequence start() {
            CastCheck.watch();
            return PhysiqueGameTest.choose(test, owner, origin)
                    .thenWaitUntil(() -> test.assertTrue(
                            CrisisEncounters.current(owner.player()).isPresent(), "等待生人记录"))
                    .thenExecute(() -> {
                        gate = scene.prepare(trail);
                        // 少年镖师从 32–64 格外没人看见处走来：那一圈地面得在跑（假玩家不带区块票），收场放掉。
                        ground = WalkInGround.hold(owner.player().level(), owner.player().blockPosition());
                    })
                    .thenWaitUntil(() -> test.assertTrue(scene.registered(gate), "村口尚未认领"));
        }

        void close() {
            if (ground != null) {
                ground.close();
            }
            owner.close();
        }

        void at(String wanted) {
            test.assertTrue(scene.chapter().equals(wanted), "等候 " + wanted + "，实际 " + scene.chapter());
        }

        void meet(GameTestSequence sequence, String chapter) {
            sequence.thenWaitUntil(() -> {
                at(chapter);
                var actor = scene.actor();
                test.assertTrue(actor != null, actor != null ? "" : "等待 " + chapter + " 现场演员；" + actorScene());
            });
            if (chapter.equals("reading")) {
                // 算命人先走来生火，坐定了才算到场。
                sequence.thenWaitUntil(() -> test.assertTrue(
                        scene.actor().entityTags().contains(FateSeer.SETTLED), "等待算命人生火坐定"));
            }
        }

        void approach(GameTestSequence sequence, String chapter, String prompt) {
            meet(sequence, chapter);
            sequence.thenExecute(() -> owner.player().setPos(scene.actor().position()))
                    .thenWaitUntil(() -> test.assertTrue(narrationCount(prompt) == 1, chapter + " 未自动开场"));
        }

        void hideReadingBehindWall() {
            var actor = scene.actor();
            var level = actor.level();
            var side = awayFromFire(actor);
            var wall = actor.blockPosition().relative(side);
            level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(wall.above(), Blocks.STONE.defaultBlockState());
            var step = new Vec3(side.getStepX(), 0, side.getStepZ());
            owner.player().setPos(actor.position().add(step.scale(BEHIND_WALL)));
        }

        /** 算命人坐在自己生的火边：墙砌在背离火堆的一侧，不压在火上。 */
        private static Direction awayFromFire(Mob actor) {
            var fire = FateSeer.hearth(actor).map(Vec3::atBottomCenterOf).orElse(actor.position());
            var away = actor.position().subtract(fire);
            return Direction.Plane.HORIZONTAL.stream()
                    .max(Comparator.comparingDouble(side -> side.getStepX() * away.x
                            + side.getStepZ() * away.z))
                    .orElse(Direction.SOUTH);
        }

        void clearReadingWall() {
            var actor = scene.actor();
            var level = actor.level();
            var wall = actor.blockPosition().relative(awayFromFire(actor));
            level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(wall.above(), Blocks.AIR.defaultBlockState());
            owner.player().setPos(actor.position());
        }

        void checkOpening(String key, int optionCount, int rowCount) {
            var offers = owner.offers(FateScenes.ACTION);
            test.assertTrue(offers.size() == rowCount, key + " 开场应自动发送一行按钮");
            test.assertTrue(offers.getLast().buttons().size() == optionCount, key + " 开场按钮数量错误");
            StoryGameTest.use(owner, scene.actor());
            var repeatedOffers = owner.offers(FateScenes.ACTION);
            test.assertTrue(repeatedOffers.size() == rowCount, key + " 上一排还能点，重谈不该再发一排");
            // 平常右键一样接住：剧情来客不开原版买卖（借的是村民身子）；换个不相干的人来点也不开。
            var stranger = StoryPlayer.join(test, UUID.randomUUID());
            for (var visitor : java.util.List.of(owner.player(), stranger.player())) {
                VisitorTradeGameTest.rightClick(visitor, scene.actor());
                test.assertTrue(!(visitor.containerMenu instanceof net.minecraft.world.inventory.MerchantMenu),
                        key + " 右键开出了原版买卖");
            }
            stranger.close();
            test.assertTrue(owner.offers(FateScenes.ACTION).size() == rowCount, key + " 平常右键又发了一排");
            test.assertTrue(narrationCount(key) == 1, key + " 开场旁白应只发送一次");
        }

        /** 最后收到的一句批命线旁白键（失败信息用：卡住时看是 no_site 还是没回话）。 */
        String lastLine() {
            return owner.chat().reversed().stream()
                    .map(message -> message.getContents() instanceof
                            net.minecraft.network.chat.contents.TranslatableContents t ? t.getKey() : "")
                    .filter(key -> key.startsWith(FateScenes.PREFIX)).findFirst().orElse("（无）");
        }

        /** 卡在 search 时的现场：最近三句聊天全文（选项回执里套着的 no_site、choice_unavailable 在这里看得见），和附近登记的庙。 */
        String searchScene() {
            var chat = owner.chat();
            var recent = chat.subList(Math.max(0, chat.size() - 3), chat.size()).stream()
                    .map(Component::getString).toList();
            var markets = TempleMarkets.get(owner.player().level());
            var temples = markets.around(owner.player().blockPosition()).stream()
                    .map(altar -> altar.toShortString() + (TempleMarkets.intact(owner.player().level(),
                            markets.site(altar)) ? "" : "（认不出）")).toList();
            return "最近聊天 " + recent + "；玩家 " + owner.player().blockPosition().toShortString()
                    + "；附近登记的庙 " + temples;
        }

        /** 现场演员迟迟不出时的现场：记的演员还在不在、有没有待决的危机、离庙多远、庙前有没有落脚处。 */
        String actorScene() {
            var player = owner.player();
            var fate = scene.progress().getFate();
            String recorded = fate.getActor().isEmpty() ? "无"
                    : fate.getActor() + (player.level().getEntity(UUID.fromString(fate.getActor())) == null
                            ? "（实体不在）" : "（在）");
            String temple = "未记庙址";
            if (fate.hasTemple()) {
                var site = BlockPos.of(fate.getTemple());
                temple = site.toShortString() + "，离庙 " + (int) Math.sqrt(player.blockPosition().distSqr(site))
                        + "，落脚 " + FateSites.feet(player.level(), site).map(BlockPos::toShortString).orElse("无");
            }
            return "记的演员 " + recorded + "；危机 " + (CrisisEncounters.current(player).isPresent() ? "待决" : "无")
                    + "；轮次 " + fate.getRequest() + "/" + FateRoad.state(scene.progress()).getRevision()
                    + "；庙 " + temple + "；" + searchScene();
        }

        long narrationCount(String key) {
            var prompt = Component.translatable(FateScenes.PREFIX + key);
            return owner.chat().stream().filter(message -> message.getContents().equals(prompt.getContents())).count();
        }

        void talk(int index) {
            var actor = scene.actor();
            owner.player().setPos(actor.position());
            StoryGameTest.use(owner, actor);
            choose(index);
        }

        void choose(int index) {
            var offers = owner.offers(FateScenes.ACTION);
            test.assertTrue(!offers.isEmpty(), "等待命格聊天按钮 " + scene.chapter());
            owner.choose(offers.getLast(), index);
        }

        void joinEscort(GameTestSequence sequence) {
            approach(sequence, "escort", "escort.scene");
            sequence.thenExecute(() -> talk(0)).thenWaitUntil(() -> at("walking"));
        }

        void walkUntil(GameTestSequence sequence, String party) {
            sequence.thenIdle(SECOND * 2).thenWaitUntil(() -> {
                if (!road.record().hasPending() && owner.player().level().getGameTime() % SECOND == 1) {
                    road.walk();
                }
                test.assertTrue(party.equals(road.record().getPending().getParty()), "等待正式到场 " + party);
            });
        }

        StoryStore.View view() {
            var store = new StoryStore();
            store.ready(owner.player(), origin);
            return store.read(owner.player()).orElseThrow();
        }

        int chance() {
            return FateRoad.chance(view());
        }

        BitSet tickets(LoneStarRoad.Track track) {
            var current = view();
            var accepted = new BitSet(SAMPLE_TICKETS);
            for (int draw = 1; draw <= SAMPLE_TICKETS; draw++) {
                if (LoneStarRoad.selected(owner.player(), draw, track, current)) {
                    accepted.set(draw);
                }
            }
            return accepted;
        }

        void finish(FateRoad.Grade expected) {
            var sequence = start();
            approach(sequence, "reading", "reading");
            sequence.thenExecute(() -> {
                Item cash = BuiltInRegistries.ITEM.getValue(Identifier.parse("meridian_currency:copper_cash"));
                owner.player().getInventory().add(new ItemStack(cash, PRICE));
                talk(0);
                test.assertTrue(owner.player().getInventory().countItem(cash) == 0, "卦钱未扣");
            });
            joinEscort(sequence);
            sequence.thenExecute(() -> talk(0)).thenWaitUntil(() -> at("paid_hand"));
            sequence.thenExecute(() -> {
                test.assertTrue(!FateRoad.state(scene.progress()).containsClaims("cord"), "遣走也领到旗绳");
                baseline = chance();
                initialFate = tickets(LoneStarRoad.Track.FATE);
                initialFootman = tickets(LoneStarRoad.Track.FOOTMAN);
                var wolf = EntityTypes.WOLF.create(owner.player().level(), EntitySpawnReason.EVENT);
                wolf.setPos(owner.player().position());
                owner.player().level().addFreshEntity(wolf);
                wolf.die(owner.player().damageSources().playerAttack(owner.player()));
                StoryRaidFixture.roadClock(owner.player(), road.record().getOnlineTicks() + LoneStarRoad.REST);
                test.assertTrue(CrisisEncounters.requestRoad(owner.player(), FateRoad.STRAY,
                        road.record().getRoadRequest() + 1), "普通散兵未到");
                road.win();
            }).thenExecuteAfter(SECOND * 2, () -> {
                at("paid_hand");
                test.assertTrue(!FateRoad.state(scene.progress()).containsClaims("slip"), "普通狼或散兵给了命帖");
                road.readyRoad(LoneStarRoad.Track.FATE);
            });
            walkUntil(sequence, FateRoad.HIRED);
            sequence.thenExecute(road::win).thenWaitUntil(() -> at("search"))
                    .thenExecute(() -> scene.fallSite("slip")).thenExecuteAfter(SECOND * 2, () -> choose(0))
                    .thenWaitUntil(() -> test.assertTrue(scene.chapter().equals("directions"),
                            "等候 directions，实际 " + scene.chapter() + "，最后一句 " + lastLine() + "；" + searchScene()))
                    .thenExecute(() -> {
                        scene.read("slip");
                        var temple = BlockPos.of(scene.progress().getFate().getTemple());
                        var slip = FateRoad.state(scene.progress()).getClaimsOrThrow("slip");
                        test.assertTrue(slip.hasLoreX() && slip.getLoreX() == temple.getX()
                                && slip.getLoreY() == temple.getY() && slip.getLoreZ() == temple.getZ(),
                                "命帖没有保存庙址悬停坐标");
                        var lore = owner.player().getMainHandItem().get(DataComponents.LORE);
                        test.assertTrue(lore != null && lore.lines().getFirst().getString()
                                .contains(Integer.toString(temple.getX())), "命帖悬停没有显示精确庙址");
                        test.assertTrue(owner.chat().stream().noneMatch(message -> message.getString()
                                .contains(Integer.toString(temple.getX()))), "聊天栏泄露庙址坐标");
                        choose(0);
                        owner.player().setPos(Vec3.atBottomCenterOf(temple.south()));
                    });
            meet(sequence, "temple");
            sequence.thenExecute(() -> {
                // 逐人（任务书 V012-G 三）：古庙剑客进世界时没人看得见；挨打即开庙战（下一行）。
                CastCheck.spawnedUnseen(test, scene.actor(), "古庙剑客");
                scene.strike(scene.actor());
                test.assertTrue(FateRoad.MASTER.equals(road.record().getPending().getParty()), "出手未开庙战");
                at("temple");
                road.win();
            }).thenWaitUntil(() -> at("victory")).thenExecute(() -> {
                test.assertTrue(templeScrolls() == 1 && owner.heard("story.meridian_story.fate.scroll"),
                        "邪修倒下处没落那一卷");
                scene.fallSite("notebook");
            })
                    .thenExecuteAfter(SECOND * 2, () -> {
                        test.assertTrue(chance() == baseline, "打赢邪修就改变了行路签率");
                        test.assertTrue(tickets(LoneStarRoad.Track.FATE).equals(initialFate), "战胜就改变了同页路签");
                        choose(0);
                        at("unread");
                        test.assertTrue(chance() == baseline, "拾书改变了行路签率");
                        scene.read("notebook");
                        choose(2);
                        at("decision");
                        test.assertTrue(chance() == baseline, "暂缓改了签率");
                        test.assertTrue(tickets(LoneStarRoad.Track.FATE).equals(initialFate), "暂缓改变了同页路签");
                        scene.read("notebook");
                        choose(expected == FateRoad.Grade.DRAWN ? 0 : 1);
                        test.assertTrue(chance() == expected.chance, "结局未改变专属签率");
                        var after = tickets(LoneStarRoad.Track.FATE);
                        int change = after.cardinality() - initialFate.cardinality();
                        test.assertTrue(Integer.signum(change) == Integer.signum(expected.chance - baseline),
                                "同页孤星路签没有依结局增减");
                        test.assertTrue(tickets(LoneStarRoad.Track.FOOTMAN).equals(initialFootman), "结局改变了脚夫签");
                        test.assertTrue(templeScrolls() == 1, "拾书、读书以后又落了卷");
                        normalSpeed = owner.player().getAttributeValue(Attributes.ATTACK_SPEED);
                        new PhysiqueScene(owner.player()).injureTo(LOW);
                    }).thenWaitUntil(() -> checkBody(expected)).thenExecute(this::close).thenSucceed();
        }

        int templeScrolls() {
            return FateGameTest.templeScrolls(owner.player());
        }

        void checkBody(FateRoad.Grade expected) {
            var body = new PhysiqueScene(owner.player());
            var burst = body.effect();
            test.assertTrue(burst != null && burst.getAmplifier() == 1, "低血未爆发二级");
            test.assertTrue(body.physique().getArmBurst() == expected.power, "双臂档位错误");
            test.assertTrue(burst.getDuration() <= expected.seconds * SECOND
                    && burst.getDuration() > (expected.seconds - 1) * SECOND, "持续时间错误");
            PhysiqueGameTest.near(test, owner.player().getAttributeValue(Attributes.ATTACK_SPEED),
                    normalSpeed * (1 + expected.speed), "结局攻速");
        }
    }
}
