package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.humanoid.fabric.HumanoidEntityAccess;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.notables.fabric.Notables;
import dev.kizuna.meridian.origin.fabric.OriginNetworking;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.GraveKeeper;
import dev.kizuna.meridian.story.server.StoryProgress;
import dev.kizuna.meridian.taunts.fabric.BubblePayload;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import static dev.kizuna.meridian.story.fabric.YunxiForms.*;

/**
 * 陈恪经正式回冢入口到场：聊天约剑、服务端复核不满足时由他开口提示，满足后立架；离开空坪散场，当天不再来。
 * 调试指令请来的陈恪对没学两式的人只给提示；邀请只管那一次回冢。
 */
public final class RivalVisitTest {
    // 一座冢整地 47×42 列、落格 30996，约 33000 小件；铺设每刻保底 64 件（见 PavingBudget），一座不过约 520 刻。
    // 每条单独一批，只建这一座；其余留给选址和等区块（在后台生成，按真实时间走，空转的测试服一秒能走几百刻）。
    private static final int TIMEOUT = 5000;
    private static final String PREFIX = "story.meridian_story.rival.";
    private static final int NEAR = 2;
    private static final int OUT_OF_ARENA = 12;
    private static final int GUARD_READY = 12;
    private static final int STAY_ON = 60;
    private static final int DISTANT = 100;
    /** 打上手势标签后隔这么多刻，PA-Mobs 早该读到、开始播了。 */
    static final int READ = 5;
    /** 朝向和「他到守墓人」夹角的余弦下限（约 25 度）。 */
    private static final double FACING = 0.9;
    private static final int SETTLE = 40;
    private static final int ROOM = 2;
    private static final BlockPos HOSTLESS_FEET = new BlockPos(3, 2, 5);

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:rival_visit")
    public void swordsmanArrivesInvitesAndChecksAcceptance(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, GraveVisits.ORIGIN));
        var player = owner.player();
        returned(test, owner)
                .thenWaitUntil(() -> test.assertTrue(rival(owner) instanceof RivalSwordsman,
                        "陈恪未到场 " + diagnose(owner)))
                .thenWaitUntil(() -> test.assertTrue(said(owner, "invite"), "陈恪未约剑"))
                .thenExecute(() -> {
                    test.assertTrue(narrated(owner, "scene"), "到场没有旁白");
                    test.assertTrue(StoryPoseChecks.poses(rival(owner)).equals(Set.of(RivalVisit.WAIT)),
                            "等应约时陈恪不是抱剑等人，实际 " + StoryPoseChecks.poses(rival(owner)));
                    test.assertTrue(StoryPoses.acted(rival(owner)).contains(RivalVisit.RECOGNIZE), "到场没有认剑的手势");
                    test.assertTrue(((RivalSwordsman) rival(owner)).getMainHandItem().is(Items.IRON_SWORD),
                            "陈恪手里没剑");
                    owner.choose(owner.offers().getLast(), 0);
                })
                .thenWaitUntil(() -> test.assertTrue(said(owner, "unarmed"), "空手应约没有提示"))
                .thenExecuteAfter(READ, () -> acting(test, rival(owner), "认剑、约剑"))
                .thenExecute(() -> {
                    test.assertFalse(RivalDuel.active(player.getUUID()), "空手应约却开了场");
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
                    owner.choose(owner.offers().getLast(), 0);
                    test.assertTrue(RivalDuel.active(player.getUUID()), "持剑在空坪应约未开场");
                    test.assertTrue(narrated(owner, "stand"), "开场没有旁白");
                })
                .thenExecuteAfter(GUARD_READY, () -> {
                    test.assertTrue(rival(owner) instanceof RivalSwordsman, "成架前陈恪离场 " + diagnose(owner));
                    test.assertTrue(StoryPoseChecks.poses(rival(owner)).isEmpty(), "比试中陈恪还摆着等人的姿态");
                    test.assertTrue(TechniqueFabric.service().activeGuard(rival(owner).getUUID()).isPresent(),
                            "陈恪未成架");
                    test.assertTrue(said(owner, "ready"), "成架后没说好了");
                    move(owner, GraveSite.get(player.level()).guest().east(OUT_OF_ARENA));
                })
                .thenWaitUntil(() -> test.assertTrue(left(owner), "离开空坪后陈恪未走"))
                .thenWaitUntil(() -> test.assertTrue(record(owner).hasRivalSetback(), "散场未记冷却"))
                .thenExecuteAfter(STAY_ON, () -> {
                    test.assertTrue(left(owner), "散场当天又来了");
                    test.assertFalse(record(owner).getRivalWon(), "散场被记成胜场");
                    owner.close();
                })
                .thenSucceed();
    }

    /** 逐人（任务书 V012-G 三）：陈恪进世界时没人看得见；比试外挨打就地还手。冢址全世界一处，单独一批。 */
    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:rival_cast")
    public void castSwordsmanFightsBackWhenStruckOutsideABout(GameTestHelper test) {
        CastCheck.watch();
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, GraveVisits.ORIGIN));
        var player = owner.player();
        returned(test, owner)
                .thenWaitUntil(() -> test.assertTrue(rival(owner) instanceof RivalSwordsman swordsman
                        && dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.ready(swordsman),
                        "陈恪未到场 " + diagnose(owner)))
                .thenExecute(() -> {
                    // StoryPlayer.join 给的是创造模式；原版 canAttack 对创造玩家为假。
                    player.setGameMode(GameType.SURVIVAL);
                    var swordsman = (RivalSwordsman) rival(owner);
                    CastCheck.spawnedUnseen(test, swordsman, "陈恪");
                    CastCheck.hit(test, player, swordsman, StoryReactions.DUELIST, "陈恪", () -> {
                        owner.close();
                        test.succeed();
                    });
                });
    }

    /** 冢址全世界只有一处，与上一条同批跑会互相占空坪，单独一批。 */
    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:rival_summon")
    public void summonedSwordsmanRefusesUnlearnedKeeper(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, GraveVisits.ORIGIN));
        var player = owner.player();
        var stale = new AtomicReference<StoryPlayer.Invitation>();
        var sent = new AtomicInteger();
        summoned(test, owner)
                .thenWaitUntil(() -> test.assertTrue(said(owner, "invite"), "召来的陈恪未约剑 " + diagnose(owner)))
                .thenExecute(() -> owner.choose(owner.offers().getLast(), 0))
                .thenWaitUntil(() -> test.assertTrue(said(owner, "unlearned"), "没学两式应约没有提示"))
                .thenExecute(() -> {
                    test.assertFalse(RivalDuel.active(player.getUUID()), "没学两式却开了场");
                    test.assertTrue(rival(owner) instanceof RivalSwordsman, "提示后陈恪走了");
                    test.assertTrue(rival(owner) instanceof RivalSwordsman chen && Notables.embodied(chen)
                            .equals(Optional.of(StoryNotables.key(StoryNotables.CHEN_KE))), "陈恪到场没带上账本");
                    stale.set(owner.offers().getLast());
                    sent.set(owner.offers().size());
                    // 学齐两式、记下首次祭扫再走远：下一次回冢他按正式条件来。
                    YunxiPracticeBody.practitioner(player);
                    var service = TechniqueFabric.service();
                    service.learn(player.getUUID(), LIFT);
                    service.learn(player.getUUID(), TWIN);
                    sweep(test, owner);
                    move(owner, GraveSite.get(player.level()).guest().east(DISTANT));
                })
                .thenWaitUntil(() -> test.assertTrue(rival(owner) == null, "走远后陈恪未走"))
                .thenExecute(() -> approach(owner))
                .thenWaitUntil(() -> test.assertTrue(rival(owner) instanceof RivalSwordsman
                        && owner.offers().size() > sent.get(), "学齐两式回冢后陈恪未重新约剑"))
                .thenExecute(() -> {
                    owner.choose(stale.get(), 0);
                    test.assertFalse(RivalDuel.active(player.getUUID()), "上一次回冢的邀请仍然开了场");
                    owner.choose(owner.offers().getLast(), 0);
                    test.assertTrue(RivalDuel.active(player.getUUID()), "这次回冢的邀请未开场");
                    owner.close();
                })
                .thenSucceed();
    }

    /**
     * 12-10 崩服回归：陈恪人已在场、功法宿主却还认不出他（刚生成时实体分段没接上就是这样）。
     * 这时请他到场不许抛 NoHostException，也先不算到场、不学守架；宿主接上后下一刻再请，守架、剑都补上。
     */
    @GameTest(maxTicks = TIMEOUT)
    public void unhostedSwordsmanArrivesWithoutCrashing(GameTestHelper test) {
        var level = test.getLevel();
        var feet = test.absolutePos(HOSTLESS_FEET);
        level.setBlockAndUpdate(feet.below(), Blocks.STONE.defaultBlockState());
        var visit = UUID.randomUUID();
        var body = new AtomicReference<RivalSwordsman>();
        test.startSequence()
                .thenExecute(() -> {
                    body.set(HumanoidVisitors.arrive(level, feet, visit, Component.literal("陈恪"),
                            RivalSwordsman.type()).orElseThrow());
                    // 宿主对「正在读档」的人回未认领，和实体分段没接上时一样认不出他。
                    ((HumanoidEntityAccess) (Mob) body.get()).meridian$beginHumanoidLoading();
                    test.assertFalse(StoryScrolls.hosted(body.get()), "测试没能让宿主认不出陈恪");
                    var waiting = RivalVisit.arrive(level, feet, visit);
                    test.assertTrue(waiting.isEmpty(), "宿主认不出时陈恪不该算到场");
                    test.assertTrue(level.getEntity(visit) == body.get(), "等宿主时陈恪被换了一个人");
                    test.assertFalse(body.get().getMainHandItem().is(Items.IRON_SWORD), "宿主认不出时就先给了剑");
                    ((HumanoidEntityAccess) (Mob) body.get()).meridian$finishHumanoidLoading();
                })
                .thenExecuteAfter(1, () -> {
                    var rival = RivalVisit.arrive(level, feet, visit);
                    test.assertTrue(rival.isPresent() && rival.get() == body.get(), "宿主接上后陈恪没到场");
                    test.assertTrue(TechniqueFabric.service().known(visit).stream()
                            .anyMatch(entry -> entry.technique().getId().equals(RivalDuel.GUARD)),
                            "宿主接上后陈恪没学会守架");
                    test.assertTrue(body.get().getMainHandItem().is(Items.IRON_SWORD), "宿主接上后陈恪手里没剑");
                    body.get().discard();
                })
                .thenSucceed();
    }

    /** 走查 4G（12-04）：首次祭扫后回冢，没练成的守墓人先见陈恪一面：他向碑行礼、跟你约好练成再来，然后走，不约剑。 */
    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:rival_intro")
    public void swordsmanFirstBowsAtTheStoneAndPromisesToReturn(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, GraveVisits.ORIGIN));
        var player = owner.player();
        var seen = new AtomicReference<Entity>();
        var from = new AtomicReference<Vec3>();
        var walked = new AtomicReference<>(0.0);
        settled(test, owner)
                .thenExecute(() -> {
                    test.assertFalse(RivalVisit.ready(player), "测试守墓人一开始就练成了");
                    test.assertFalse(record(owner).getRivalMet(), "没见过面就记了见过");
                    sweep(test, owner);
                    move(owner, GraveSite.get(player.level()).guest().east(DISTANT));
                })
                .thenExecuteAfter(SETTLE, () -> approach(owner))
                .thenWaitUntil(() -> test.assertTrue(rival(owner) instanceof RivalSwordsman,
                        "首次祭扫后陈恪没来露面 " + diagnose(owner)))
                .thenExecute(() -> {
                    seen.set(rival(owner));
                    test.assertTrue(narrated(owner, "first.scene"), "露面没有旁白");
                    test.assertTrue(record(owner).getRivalMet(), "露面没记下见过");
                    test.assertTrue(StoryPoses.acted(seen.get()).contains(RivalVisit.TOMB_BOW), "陈恪没向碑行礼");
                })
                .thenExecuteAfter(READ, () -> acting(test, seen.get(), "向碑行礼"))
                .thenWaitUntil(() -> test.assertTrue(said(owner, "first.greeting"), "陈恪没认出旧剑"))
                .thenExecuteAfter(READ, () -> {
                    acting(test, seen.get(), "认剑");
                    facing(test, owner, "认剑");
                })
                .thenWaitUntil(() -> test.assertTrue(said(owner, "first.promise"), "陈恪没跟你约好练成再来"))
                .thenExecute(() -> {
                    test.assertTrue(said(owner, "first.greeting") && said(owner, "first.ask"), "露面的几句话缺了");
                    test.assertTrue(StoryPoses.acted(seen.get()).equals(List.of(RivalVisit.TOMB_BOW, RivalVisit.RECOGNIZE,
                            RivalVisit.ASK, RivalVisit.PROMISE)),
                            "陈恪的动作不对：" + StoryPoses.acted(seen.get()));
                })
                // 他告辞那一刻守墓人正好背对着他：也得自己走开，不许原地没了（用户 12-03，orch 12-27）。
                .thenExecute(() -> away(owner))
                .thenWaitUntil(() -> test.assertTrue(narrated(owner, "first.leave"), "陈恪走时没有旁白"))
                .thenExecute(() -> {
                    from.set(seen.get().position());
                    test.assertFalse(HumanoidVisitors.seen((ServerLevel) player.level(), seen.get().blockPosition()),
                            "这条要在没人看着他的时候告辞才算数");
                    test.assertTrue(rival(owner) == seen.get() && !seen.get().isRemoved(), "没人看着，陈恪原地没了");
                    test.assertTrue(left(owner), "约好以后陈恪没走");
                    test.assertFalse(said(owner, "invite"), "露面那一次就约了剑");
                })
                .thenWaitUntil(() -> {
                    test.assertFalse(seen.get().isRemoved() && walked.get() < HumanoidVisitors.GONE_WALK,
                            "陈恪只走出 " + walked.get() + " 格就没了");
                    walked.set(Math.max(walked.get(), seen.get().position().distanceTo(from.get())));
                    test.assertTrue(walked.get() >= HumanoidVisitors.GONE_WALK, "陈恪只走出 " + walked.get() + " 格");
                })
                .thenExecute(() -> {
                    move(owner, GraveSite.get(player.level()).guest().east(DISTANT));
                })
                .thenExecuteAfter(SETTLE, () -> approach(owner))
                .thenExecuteAfter(STAY_ON, () -> {
                    // 见过了、还没练成：再回冢他不再来露面。
                    test.assertTrue(left(owner), "见过以后没练成他又来了 " + diagnose(owner));
                    test.assertTrue(owner.chat().stream().filter(message -> message.getContents()
                            instanceof TranslatableContents text && text.getKey().equals(PREFIX + "first.scene"))
                            .count() == 1, "露面演了不止一次");
                    owner.close();
                })
                .thenSucceed();
    }

    private static GameTestSequence summoned(GameTestHelper test, StoryPlayer owner) {
        // 没学剑的守墓人持剑，经调试指令请他，再站到冢前。
        var player = owner.player();
        return settled(test, owner).thenExecute(() -> {
            player.setGameMode(GameType.SURVIVAL);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            var server = player.level().getServer();
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                    "meridian debug rival summon " + player.getScoreboardName());
            approach(owner);
        });
    }

    static GameTestSequence returned(GameTestHelper test, StoryPlayer owner) {
        // 学齐两式、记下首次祭扫，空手先走远再回到冢前。
        var player = owner.player();
        return settled(test, owner)
                .thenExecute(() -> {
                    YunxiGameTest.prepare(test, player);
                    YunxiPracticeBody.practitioner(player);
                    TechniqueFabric.service().learn(player.getUUID(), TWIN);
                    sweep(test, owner);
                    player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    move(owner, GraveSite.get(player.level()).guest().east(DISTANT));
                })
                .thenExecuteAfter(SETTLE, () -> approach(owner));
    }

    static GameTestSequence settled(GameTestHelper test, StoryPlayer owner) {
        // 正式出身入口定下守墓人，等冢址和遗物。
        var player = owner.player();
        return test.startSequence()
                .thenWaitUntil(() -> test.assertTrue(owner.packets()
                        .anyMatch(packet -> packet.type().equals(OriginNetworking.OFFER.type())), "等待出身卡"))
                .thenExecute(() -> owner.chooseOrigin(GraveVisits.ORIGIN))
                .thenWaitUntil(() -> test.assertTrue(GraveSite.get(player.level()).anchor().isPresent(),
                        "等待祖冢登记完成"))
                .thenWaitUntil(() -> test.assertTrue(record(owner).getDelivered() == GraveItems.GIFTS.size(),
                        "等待遗物交付"));
    }

    static void approach(StoryPlayer owner) {
        // 假玩家挪位不带区块票：冢址区块只靠一次性载入，到期卸载后陈恪随之离场，回来时又按初到招呼。
        // 测试世界里把冢址区块常驻，先同步载入再走回去。
        var level = (ServerLevel) owner.player().level();
        var guest = GraveSite.get(level).guest();
        var chunk = ChunkPos.containing(guest);
        // 连外圈一起常驻：他告辞时要走得出去，不然走到区块边上就停住了。
        for (int x = -ROOM; x <= ROOM; x++) {
            for (int z = -ROOM; z <= ROOM; z++) {
                level.setChunkForced(chunk.x() + x, chunk.z() + z, true /* forced */);
            }
        }
        level.getChunkAt(guest);
        move(owner, guest.east(NEAR));
        // 陈恪「本来就在」空坪上，有人看着那一格就不现身（不当面冒出来，orch 12-16 20:14）：走回冢前背对空坪。
        away(owner);
    }

    /** 背对空坪。 */
    private static void away(StoryPlayer owner) {
        var player = owner.player();
        player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                player.getEyePosition().add(1, 0, 0));
    }

    /** 他告辞了：已经走没影，或者正自己往外走。 */
    static boolean left(StoryPlayer owner) {
        return !(rival(owner) instanceof Mob rival) || HumanoidVisitors.withdrawing(rival);
    }

    static String diagnose(StoryPlayer owner) {
        var player = owner.player();
        var level = player.level();
        var guest = GraveSite.get(level).guest();
        var grave = record(owner);
        return "player=" + player.blockPosition() + " guest=" + guest + " chunk=" + level.hasChunkAt(guest)
                + " floor=" + level.getBlockState(guest.below()) + " feet=" + level.getBlockState(guest)
                + " swept=" + grave.getFirstSwept() + " ready=" + RivalVisit.ready(player) + " lot=" + grave.getLot()
                + " setback=" + grave.hasRivalSetback() + " won=" + grave.getRivalWon()
                + " lastVigil=" + grave.getLastVigil();
    }

    static void sweep(GameTestHelper test, StoryPlayer owner) {
        // 直接写首次祭扫，下一次回冢就该见到他。
        var player = owner.player();
        var body = new PhysiqueScene(player).body();
        var progress = StoryProgress.read(body);
        var swept = progress.getGrave().toBuilder().setFirstSwept(true /* firstSwept */).build();
        var next = progress.toBuilder().setGrave(swept).build();
        test.assertTrue(new StoryBodies().write(player, body, next), "首次祭扫未写入");
    }

    /** 他点名的手势 PA-Mobs 真读到、正在做（或排着）：标签没人读的话他只会站着（主线上原先就是这样）。 */
    static void acting(GameTestHelper test, Entity actor, String what) {
        var unread = actor.entityTags().stream().filter(tag -> tag.startsWith(StoryPoses.ACT)).toList();
        test.assertTrue(unread.isEmpty(), what + "：手势标签没人读 " + unread);
        test.assertTrue(actor instanceof Mob mob && dev.kizuna.playeranimation.mobs.MobIdlePoses.gesturing(mob),
                what + "：陈恪没在做手势");
    }

    private static void facing(GameTestHelper test, StoryPlayer owner, String what) {
        var actor = rival(owner);
        var toward = owner.player().position().subtract(actor.position()).multiply(1, 0, 1).normalize();
        double yaw = Math.toRadians(actor.getYRot());
        double along = -Math.sin(yaw) * toward.x + Math.cos(yaw) * toward.z;
        test.assertTrue(along > FACING, what + "：陈恪没朝着守墓人，朝向余弦 " + along);
    }

    static Entity rival(StoryPlayer owner) {
        var player = owner.player();
        return player.level().getEntity(RivalVisit.guest(player.getUUID()));
    }

    static boolean said(StoryPlayer owner, String line) {
        var expected = Component.translatable(PREFIX + line);
        return owner.packets().filter(BubblePayload.class::isInstance).map(BubblePayload.class::cast)
                .anyMatch(bubble -> expected.equals(bubble.line()));
    }

    static boolean narrated(StoryPlayer owner, String line) {
        return owner.chat().stream().anyMatch(message -> message.getContents() instanceof TranslatableContents text
                && text.getKey().equals(PREFIX + line));
    }

    static GraveKeeper record(StoryPlayer owner) {
        return StoryProgress.read(new PhysiqueScene(owner.player()).body()).getGrave();
    }

    static void move(StoryPlayer owner, BlockPos pos) {
        // 剑冢在山腰石台上：离开石台的点按那一列地表落脚，免得悬空摔伤或埋进山石。
        var level = owner.player().level();
        level.getChunkAt(pos);
        owner.player().setPos(Vec3.atBottomCenterOf(
                level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos)));
    }
}
