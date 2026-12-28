package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.fabric.StoryRaidFixture;
import dev.kizuna.meridian.humanoid.protocol.pb.CrisisMessages.Pending;
import dev.kizuna.meridian.humanoid.server.CrisisRules;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadTravel;
import dev.kizuna.meridian.story.server.StoryProgress;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

public final class RoadGameTest {
    private static final int TIMEOUT = 900;
    private static final int SECOND = LoneStarRoad.SECOND;
    private static final int AWAY = 128;
    /** 路上这几条用例自己的一片地。跟着各自结构的位置加偏移的话，格子一换两条就落到同一处，别条的玩家看得见这条的落脚处。 */
    private static final BlockPos REGION = new BlockPos(-30_000, 0, 60_000);
    /** 每条往东、往南各走 AWAY 格，来客从 64 格外走来，隔这么远互不相见。 */
    private static final int SPACING = 512;
    /** 脚夫该在同一处的范围。 */
    private static final int REACH = 56;
    private static final int REJOIN = 5;
    /** 站在区块里靠西第几格。 */
    private static final int STAND = 2;
    private static final int LEGACY_TICKET = 17;

    @GameTest
    public void onlyWalkingNewSegmentsCounts(GameTestHelper test) {
        var position = Vec3.ZERO;
        var before = new LoneStarRoad.Step(position, 0, 0);
        var stationary = new LoneStarRoad.Step(position, 0, SECOND);
        test.assertTrue(!stationary.followed(before), "挂机在线被算作徒步");
        var moved = position.add(RoadScene.WALK, 0, 0);
        var jump = new LoneStarRoad.Step(moved, 0, SECOND);
        test.assertTrue(!jump.followed(before), "传送或骑行无徒步统计也计时");
        var walk = new LoneStarRoad.Step(moved, RoadScene.WALK * LoneStarRoad.CM, SECOND);
        test.assertTrue(walk.followed(before) && !walk.followed(null), "真实徒步与重登第一点混同");
        var road = RoadTravel.getDefaultInstance();
        for (int tile = 0; tile < LoneStarRoad.DRAW / SECOND; tile++) {
            road = LoneStarRoad.credit(road, tile);
        }
        test.assertTrue(road.getWalkingTicks() == LoneStarRoad.DRAW, "实际行路六分钟未满签");
        var back = LoneStarRoad.credit(road, 1);
        var circle = LoneStarRoad.credit(back, 0);
        test.assertTrue(circle.getWalkingTicks() == road.getWalkingTicks(), "原路折返刷出行路时长");
        test.succeed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void roadYieldsToProtectionAndFullRaid(GameTestHelper test) {
        var run = new Journey(test, 0);
        run.start().thenExecute(() -> {
            var player = run.scene.player();
            test.assertTrue(!CrisisEncounters.requestRoad(player, LoneStarRoad.SCOUT, 1), "首两日提前来人");
            run.scene.camp();
            var campPos = player.blockPosition().east();
            var camp = RoadTravel.newBuilder().setCamp(campPos.asLong()).build();
            test.assertTrue(!LoneStarRoad.outside(player, camp), "营地内被算作在外行路");
            player.level().removeBlock(campPos, false /* moving */);
            test.assertTrue(LoneStarRoad.outside(player, camp), "拆掉营火仍算营地");
            StoryRaidFixture.heatDue(player);
            test.assertTrue(!CrisisEncounters.requestRoad(player, LoneStarRoad.SCOUT, 1), "轻场抢了到期完整招敌");
            run.owner.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void scheduledRaidLetsTheRoadThroughAndResumesOnTime(GameTestHelper test) {
        // 12-04 bug：仇家排上（还没来人）以后路遇和鬼市全停。现在排着的那一场给路遇让路，路遇了结后原样回来，
        // 来人时刻和征兆都不动；已经来了人的时候不出路遇。
        var run = new Journey(test, 6);
        var scheduled = new Pending[1];
        var sequence = run.start().thenExecute(() -> {
            // 行路预置会把在线钟往前拨两天，征兆和来人排在那以后，免得路遇前就给出征兆。
            scheduled[0] = StoryRaidFixture.schedule(run.scene.player(), LoneStarRoad.REST);
            test.assertTrue(!CrisisSlot.occupied(run.scene.record()), "排着没来人的一场占了场位，路遇、鬼市会停");
        });
        run.encounter(sequence, LoneStarRoad.SCOUT);
        sequence.thenExecute(() -> {
            var record = run.scene.record();
            test.assertTrue(record.getDeferred().equals(scheduled[0]), "让路的那一场没原样存着：" + record.getDeferred());
            test.assertTrue(CrisisSlot.occupied(record), "路遇在场时场位不算占着");
            test.assertTrue(CrisisEncounters.leaveRoad(run.scene.player(), record.getPending().getRoadRequest()),
                    "路遇没能收场");
        }).thenExecute(() -> {
            var record = run.scene.record();
            test.assertTrue(record.getPending().equals(scheduled[0]) && !record.hasDeferred(),
                    "路遇了结后排着的那一场没原样回来：" + record.getPending());
            test.assertTrue(record.getRoadCount() == 1 && record.getSettledCount() == 0, "路遇的了结记错了地方");
            var leader = test.spawn(EntityTypes.PILLAGER, 1, 1, 1);
            leader.setNoAi(true /* noAi */);
            StoryRaidFixture.arrive(run.scene.player(), leader, "", scheduled[0].getParty());
            StoryRaidFixture.roadClock(run.scene.player(), record.getOnlineTicks() + 3 * CrisisRules.DAY_TICKS);
            test.assertTrue(CrisisSlot.occupied(run.scene.record()), "来了人的一场不算占着场位");
            test.assertTrue(!CrisisEncounters.requestRoad(run.scene.player(), LoneStarRoad.SCOUT,
                    run.scene.record().getRoadRequest() + 1), "来了人还出路遇");
            run.owner.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void roadEscapeAndLossReloadWithoutFullSettlement(GameTestHelper test) {
        var run = new Journey(test, 1);
        var sequence = run.start();
        run.encounter(sequence, LoneStarRoad.SCOUT);
        sequence.thenExecute(run.owner::close).thenExecuteAfter(REJOIN, run::rejoin)
                .thenWaitUntil(() -> run.outcome("escape")).thenExecute(() -> {
                    var record = run.scene.record();
                    test.assertTrue(record.getSettledAt() == 0 && record.getSettledCount() == 0,
                            "轻场写入了完整招敌静默时刻");
                    test.assertTrue(!record.hasGrudge() && record.getRoadCount() == 1 && record.getRoadSettledAt() > 0,
                            "轻场逃脱产生记仇者或未记自己的收场");
                    var player = run.scene.player();
                    player.setGameMode(GameType.SURVIVAL);
                    long ticket = record.getRoadRequest() + 1;
                    test.assertTrue(!CrisisEncounters.requestRoad(player, LoneStarRoad.SCOUT, ticket),
                            "重登刷新了两日冷却");
                });
        run.encounter(sequence, LoneStarRoad.SCOUT);
        sequence.thenExecute(() -> StoryRaidFixture.fallToLeader(run.scene.player(), run.scene.leader()))
                .thenExecute(() -> run.owner.close()).thenExecuteAfter(REJOIN, run::rejoin)
                .thenWaitUntil(() -> run.outcome("loss"))
                .thenExecute(() -> {
                    test.assertTrue(run.scene.record().getRoadCount() == 2 && run.scene.state().getClaimsCount() == 0,
                            "逃输冒领驿记或重登丢失战果");
                    run.owner.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void escortReturnsWithFoodAfterPursuit(GameTestHelper test) {
        new Journey(test, 2).finish(Route.ESCORT);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void soloTradesOnlyOwnTokenForSafePassage(GameTestHelper test) {
        new Journey(test, 3).finish(Route.SOLO);
    }

    private enum Route { ESCORT, SOLO }

    @GameTest(maxTicks = TIMEOUT)
    public void killedFootmanStaysGoneUntilYouLeaveCamp(GameTestHelper test) {
        new Journey(test, 5).footmanFalls();
    }

    /** 逐人（任务书 V012-G 三）：营火边借宿的脚夫望着营火等他从远处走来，挨打就跑。 */
    @GameTest(maxTicks = 4 * TIMEOUT)
    public void castFootmanRunsWhenStruck(GameTestHelper test) {
        new Journey(test, 7).footmanShies();
    }

    /** 一直盯着营火、平常的远处又走不来人：等满时限以后放宽范围，脚夫从近处看不见的地方走来，不会一直不来。 */
    @GameTest(maxTicks = 2 * TIMEOUT)
    public void watchedCampStillGetsItsFootman(GameTestHelper test) {
        new Journey(test, 8).footmanFindsAnotherWay();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void legacyWaitingTicketSurvivesRejoinAndDeliversOnce(GameTestHelper test) {
        var run = new Journey(test, 4);
        var sequence = run.start();
        sequence.thenExecute(() -> {
            var player = run.owner.player();
            var bodies = new StoryBodies();
            var body = bodies.read(player).orElseThrow();
            var oldRoad = RoadTravel.newBuilder()
                    .setWaiting(true /* waiting */)
                    .setDraws(LEGACY_TICKET)
                    .build();
            var progress = StoryProgress.read(body);
            var oldLine = StoryProgress.begin("walk", 0);
            var saved = progress.toBuilder()
                    .putLines(LoneStarRoad.LINE, oldLine)
                    .setRoad(oldRoad)
                    .clearFootmanRoad()
                    .build();
            test.assertTrue(bodies.write(player, body, saved), "未能保存旧脚夫签");
            StoryRaidFixture.roadClock(player, LoneStarRoad.REST);
            run.owner.close();
        }).thenExecuteAfter(REJOIN, run::rejoin)
                .thenWaitUntil(() -> test.assertTrue(
                        CrisisEncounters.current(run.scene.player()).isPresent(), "等待重登生人记录"))
                .thenExecute(() -> run.scene.ground(run.trail))
                .thenWaitUntil(() -> {
                    var pending = run.scene.record().getPending();
                    if (!pending.getArrived() && run.scene.player().level().getGameTime() % SECOND == 1) {
                        run.scene.walk();
                    }
                    test.assertTrue(pending.getRoadRequest() == LEGACY_TICKET
                            && LoneStarRoad.SCOUT.equals(pending.getParty()), "等待原脚夫签号");
                }).thenExecute(() -> run.scene.win())
                .thenWaitUntil(() -> test.assertTrue(run.scene.delivered("waybill"), "等待旧案唯一驿记"))
                .thenExecute(() -> run.owner.close()).thenSucceed();
    }

    private static final class Journey {
        private final GameTestHelper test;
        private final UUID id;
        private final BlockPos trail;
        private StoryPlayer owner;
        private RoadScene scene;
        private BlockPos camp;

        Journey(GameTestHelper test, int index) {
            this.test = test;
            id = StoryPlayer.offered(test, PhysiqueScene.LONE);
            trail = REGION.east(index * SPACING);
            rejoin();
        }

        void rejoin() {
            owner = StoryPlayer.join(test, id);
            scene = new RoadScene(owner.player());
        }

        GameTestSequence start() {
            return PhysiqueGameTest.choose(test, owner, PhysiqueScene.LONE)
                    .thenWaitUntil(() -> test.assertTrue(owner.state(FateRoad.LINE).getChapter().equals("reading"),
                            "等待孤星批命线开章"))
                    .thenExecute(() -> scene.ground(trail));
        }

        void encounter(GameTestSequence sequence, String party) {
            encounter(sequence, party, trail);
        }

        void encounter(GameTestSequence sequence, String party, BlockPos destination) {
            sequence.thenExecute(() -> {
                scene.ground(destination);
                scene.readyRoad();
            }).thenIdle(SECOND * 2).thenWaitUntil(() -> {
                // 排着、还没来人的那一场不挡路遇（12-04 bug），照样走。
                var waiting = scene.record().getPending();
                boolean open = !scene.record().hasPending() || !waiting.getArrived() && waiting.getRoadRequest() == 0;
                if (open && scene.player().level().getGameTime() % SECOND == 1) {
                    scene.walk();
                }
                var pending = scene.record().getPending();
                test.assertTrue(pending.getRoadRequest() > 0 && pending.getParty().equals(party),
                        "等待正式行路到场 " + party + "，实际 " + pending.getParty());
            });
        }

        void outcome(String expected) {
            var state = scene.state();
            test.assertTrue(state.getChapter().equals("walk") && expected.equals(state.getOutcomesMap().get("walk")),
                    "读档后等待独行战果 " + expected);
        }

        private StoryPlayer.Invitation invitation() {
            var guest = scene.visitor();
            test.assertTrue(guest != null, "等待本人的脚夫：" + where());
            // 还在路上的不能过去找：人一离开营地，脚夫就当你走了，掉头撤走，再也等不来。
            test.assertTrue(HumanoidVisitors.ready(guest), "等待脚夫走到，他在 "
                    + guest.blockPosition().toShortString() + "：" + where());
            test.assertTrue(guest.blockPosition().closerThan(owner.player().blockPosition(), REACH),
                    "等待脚夫回到同一地点：" + where());
            owner.player().setPos(guest.position());
            int before = owner.offers().size();
            StoryGameTest.use(owner, guest);
            var offers = owner.offers();
            test.assertTrue(offers.size() > before, "脚夫未在聊天栏给出选项");
            return offers.getLast();
        }

        /** 等不到脚夫时报出卡在哪一段。 */
        private String where() {
            var player = scene.player();
            var road = road(scene);
            var fire = BlockPos.of(road.getCamp());
            var others = player.level().players().stream().filter(other -> other != player
                    && other.position().distanceTo(player.position()) < SPACING / 2.0).count();
            return "章 " + scene.state().getChapter() + "，人在 " + player.blockPosition().toShortString() + " 仰角 "
                    + player.getXRot() + "，营火 " + (road.hasCamp() ? fire.toShortString() + " 相距 "
                    + Math.round(Math.sqrt(fire.distSqr(player.blockPosition()))) : "没有") + "，有追兵 "
                    + scene.record().hasPending() + "，近处别的玩家 " + others;
        }

        void choose(int button) {
            owner.choose(invitation(), button);
        }

        private void handInWaybill(int button) {
            var receipt = Component.translatable("story.meridian_story.road.waybill_received")
                    .withStyle(ChatFormatting.GRAY);
            var offer = invitation();
            test.assertTrue(!owner.chat().contains(receipt), "打开留宿选项就收了驿记");
            owner.choose(offer, offer.buttons().size() - 1);
            test.assertTrue(scene.delivered("waybill") && !owner.chat().contains(receipt), "改日再谈却收了驿记");
            choose(button);
            test.assertTrue(owner.chat().getLast().equals(receipt), "交出驿记后未收到脚夫收件旁白");
        }

        void finish(Route route) {
            boolean escort = route == Route.ESCORT;
            String proof = escort ? "escort_stub" : "road_token";
            String prize = escort ? "loaf" : "pass";
            var sequence = start();
            encounter(sequence, LoneStarRoad.SCOUT);
            sequence.thenExecute(scene::win)
                    .thenWaitUntil(() -> test.assertTrue(scene.delivered("waybill"), "等待驿记"))
                    .thenExecute(() -> {
                        scene.camp();
                        camp = scene.player().blockPosition();
                        // 抬头望天：脚夫的落脚处不在眼前，当场就在；从远处走来那一段由 castFootmanRunsWhenStruck 管。
                        scene.player().setXRot(OutOfView.SKY);
                    }).thenWaitUntil(() -> handInWaybill(escort ? 0 : 1))
                    .thenExecute(() -> StoryPoseChecks.seatedClearOfSmoke(test, scene.visitor(),
                            Vec3.atBottomCenterOf(camp)))
                    .thenWaitUntil(() -> test.assertTrue(scene.delivered(proof), "未领本人凭据"))
                    .thenExecute(() -> {
                        test.assertTrue(party().equals(LoneStarRoad.SCOUT), "未开脉就能引来追兵");
                        scene.openMeridian();
                    });
            if (!escort) {
                sequence.thenExecute(() -> loseToken(proof))
                        .thenWaitUntil(() -> choose(0))
                        .thenWaitUntil(() -> test.assertTrue(scene.delivered(proof), "营地未补发本人的路签"));
            }
            encounter(sequence, LoneStarRoad.PURSUIT, trail.east(AWAY));
            sequence.thenWaitUntil(() -> choose(0))
                    .thenWaitUntil(() -> test.assertTrue(!scene.record().hasPending(), "换道未撤队"))
                    .thenExecute(() -> scene.ground(camp))
                    .thenWaitUntil(() -> choose(0))
                    .thenWaitUntil(() -> test.assertTrue(scene.delivered(prize), "等待终章奖励 " + prize))
                    .thenExecute(() -> {
                        String ending = escort ? "escorted" : "passed";
                        test.assertTrue(scene.state().getEnding().equals(ending), "结局串线");
                    });
            encounter(sequence, FateRoad.STRAY, trail.south(AWAY));
            sequence.thenExecute(owner::close).thenSucceed();
        }

        void footmanFalls() {
            // 营地里打死脚夫：这一程不在营火边另冒一个；离开营地再回来，脚夫才重新来借宿。
            var fallen = new UUID[1];
            var sequence = start();
            encounter(sequence, LoneStarRoad.SCOUT);
            sequence.thenExecute(scene::win)
                    .thenWaitUntil(() -> test.assertTrue(scene.delivered("waybill"), "等待驿记"))
                    .thenExecute(() -> {
                        scene.camp();
                        camp = scene.player().blockPosition();
                        // 抬头望天：脚夫的落脚处不在眼前，当场就在；从远处走来那一段由 castFootmanRunsWhenStruck 管。
                        scene.player().setXRot(OutOfView.SKY);
                    }).thenWaitUntil(() -> test.assertTrue(scene.visitor() != null, "等待营地脚夫"))
                    .thenExecute(() -> {
                        var guest = scene.visitor();
                        fallen[0] = guest.getUUID();
                        guest.kill(scene.player().level());
                    }).thenExecuteAfter(SECOND * 4, () -> test.assertTrue(scene.visitor() == null,
                            "脚夫被打死后在营火边原地再生"))
                    .thenExecute(() -> scene.ground(trail.east(AWAY)))
                    .thenExecuteAfter(SECOND * 2, () -> scene.ground(camp))
                    .thenWaitUntil(() -> test.assertTrue(scene.visitor() != null
                            && !scene.visitor().getUUID().equals(fallen[0]), "离开营地再回来，脚夫没来借宿：章 "
                            + scene.state().getChapter() + " 结局 " + scene.state().getEnding() + " 人 "
                            + scene.player().blockPosition().toShortString() + " 营 " + camp.toShortString()
                            + " 存档营地 " + BlockPos.of(road(scene).getCamp()).toShortString() + " 有营地 "
                            + road(scene).hasCamp() + " 营火在 " + scene.player().level()
                            .getBlockState(BlockPos.of(road(scene).getCamp()))
                            .is(net.minecraft.tags.BlockTags.CAMPFIRES) + " 记死 "
                            + RoadFootman.fallen(scene.player()) + " 有追兵 " + scene.record().hasPending()))
                    .thenExecute(owner::close).thenSucceed();
        }

        void footmanFindsAnotherWay() {
            CastCheck.watch();
            var called = new int[1];
            var sequence = start();
            encounter(sequence, LoneStarRoad.SCOUT);
            sequence.thenExecute(scene::win)
                    .thenWaitUntil(() -> test.assertTrue(scene.delivered("waybill"), "等待驿记"))
                    .thenExecute(() -> {
                        var player = scene.player();
                        var level = player.level();
                        // 只有脚下和背后（西边）两个区块在跑，离营火都不到 24 格：平常的 24–48 格走不来人，
                        // 放宽到 8–64 格才走得来。站在区块西半边，营火在东邻，都在同一个区块里。
                        var chunk = net.minecraft.world.level.ChunkPos.containing(trail);
                        for (int west = 0; west <= 1; west++) {
                            level.getChunk(chunk.x() - west, chunk.z());
                            level.setChunkForced(chunk.x() - west, chunk.z(), true /* forced */);
                        }
                        player.setPos(chunk.getMinBlockX() + STAND + 0.5, player.getY(),
                                chunk.getMinBlockZ() + 8.5);
                        scene.camp();
                        player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                                Vec3.atCenterOf(scene.fireSpot()));
                        player.setYHeadRot(player.getYRot());
                        called[0] = level.getServer().getTickCount();
                    })
                    .thenWaitUntil(() -> test.assertTrue(scene.visitor() != null, "盯着营火等了 "
                            + (scene.player().level().getServer().getTickCount() - called[0]) + " 刻，脚夫一直没来："
                            + where()))
                    .thenExecute(() -> {
                        int waited = scene.player().level().getServer().getTickCount() - called[0];
                        test.assertTrue(waited >= HumanoidVisitors.ENTER_HOLD, "才 " + waited
                                + " 刻人就来了，平常的范围也走得来，这条没测到放宽");
                        CastCheck.spawnedUnseen(test, scene.visitor(), "借宿脚夫");
                    })
                    .thenWaitUntil(() -> test.assertTrue(scene.visitor() != null
                            && HumanoidVisitors.ready(scene.visitor()), "等待脚夫走到营火边：" + where()))
                    .thenExecute(() -> {
                        var chunk = net.minecraft.world.level.ChunkPos.containing(trail);
                        for (int west = 0; west <= 1; west++) {
                            scene.player().level().setChunkForced(chunk.x() - west, chunk.z(), false /* forced */);
                        }
                        owner.close();
                    }).thenSucceed();
        }

        void footmanShies() {
            CastCheck.watch();
            var sequence = start();
            encounter(sequence, LoneStarRoad.SCOUT);
            sequence.thenExecute(scene::win)
                    .thenWaitUntil(() -> test.assertTrue(scene.delivered("waybill"), "等待驿记"))
                    .thenExecute(() -> {
                        scene.camp();
                        // 营地四周的地面在跑实体，人才走得过来；眼睛望着营火，落脚处就在眼前。
                        WalkInGround.keep(scene.player().level(), scene.player().blockPosition());
                        scene.player().lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                                Vec3.atCenterOf(scene.fireSpot()));
                        scene.player().setYHeadRot(scene.player().getYRot());
                    })
                    .thenWaitUntil(() -> test.assertTrue(scene.visitor() != null
                            && HumanoidVisitors.ready(scene.visitor()), "等待营地脚夫"))
                    .thenExecute(() -> {
                        var guest = scene.visitor();
                        CastCheck.spawnedUnseen(test, guest, "借宿脚夫");
                        CastCheck.hit(test, scene.player(), guest, StoryReactions.SHY, "借宿脚夫", () -> {
                            owner.close();
                            test.succeed();
                        });
                    });
        }

        private static dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadTravel road(RoadScene scene) {
            return new StoryBodies().read(scene.player()).map(StoryProgress::read).orElseThrow().getRoad();
        }

        private String party() {
            var player = scene.player();
            var store = new StoryStore();
            store.ready(player, PhysiqueScene.LONE);
            return LoneStarRoad.party(player, store.read(player).orElseThrow());
        }

        private void loseToken(String proof) {
            var player = scene.player();
            var claim = scene.state().getClaimsOrThrow(proof);
            var mine = new StoryLetters(player.getStringUUID(), LoneStarRoad.LINE, proof, claim);
            mine.take(player, 1);
            var borrowed = new StoryLetters(UUID.randomUUID().toString(), LoneStarRoad.LINE, proof, claim);
            test.assertTrue(player.getInventory().add(borrowed.letter(1)), "未放入旁人的凭据");
            test.assertTrue(party().equals(LoneStarRoad.SCOUT), "凭旁人的路签引来了追兵");
        }
    }
}
