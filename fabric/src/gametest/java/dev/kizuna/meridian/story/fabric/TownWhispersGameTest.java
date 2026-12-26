package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.TownWhispers.Phase;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WhisperRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.phys.Vec3;

/**
 * 路人窃窃私语：村子里眼前有两个闲着的村民才起头，走近、站定、说、偷看、散开按先后，演完记号清干净、有冷却；
 * 搭话立刻散；剧情里的人不动。剪辑本身由 PA-Mobs 管，这里只核对点了哪些手势。
 * 开场要清走附近的村民，所以各占一个环境单独跑，免得清到别的用例的人。
 */
public final class TownWhispersGameTest {
    private static final int LIMIT = 2400;
    private static final int TRIES = 200;
    private static final int AWAY = 6;
    private static final int CLEAR = 64;
    private static final long SEED = 20261210L;

    private static final class Town {
        BlockPos gate;
        Villager near;
        Villager far;
        TownWhispers.Scene scene;
        List<ChunkPos> held = List.of();
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:whispers_pair")
    public void pairWhispersPeeksAndParts(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var stage = new FateScene(person.player());
        var column = test.absolutePos(BlockPos.ZERO).offset(AWAY, 0, AWAY);
        var town = new Town();
        var random = new SplittableRandom(SEED);
        PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(StoryChat.wuxia.records.read(person.player()).isPresent(),
                        "等待剧情进度"))
                .thenExecute(() -> guard(test, () -> {
                    StoryChat.wuxia.records.change(person.player(), (journey, day) ->
                            WuxiaRules.start(journey, WuxiaRules.Path.SWORD, WuxiaRules.Path.SWORD.aptitude));
                    StoryChat.wuxia.records.change(person.player(), (journey, day) -> Optional.of(ruthless(journey)));
                    town.gate = stage.prepare(column);
                }))
                .thenWaitUntil(() -> test.assertTrue(stage.registered(town.gate), "村口尚未登记"))
                .thenExecute(() -> guard(test, () -> {
                    var player = person.player();
                    var level = player.level();
                    level.getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(CLEAR))
                            .forEach(Entity::discard);
                    // 站在村口西边朝西看：八格外两个村民，相距三格。
                    var feet = Vec3.atBottomCenterOf(town.gate.west(2));
                    player.snapTo(feet.x, feet.y, feet.z, 90, 0);
                    player.setYHeadRot(90);
                    player.level().getChunkSource().move(player);
                    town.held = hold(level(person), feet);
                    town.near = villager(test, person, feet.add(-8, 0, 0));
                    town.far = villager(test, person, feet.add(-9, 0, -3));
                }))
                .thenWaitUntil(BackgroundWait.until(test, () ->
                        landed(test, town)))
                .thenExecute(() -> guard(test, () -> {
                    var player = person.player();
                    var whispers = StoryFabric.whispers;
                    whispers.scene(player).ifPresent(scene -> whispers.interrupt(scene.teller));

                    // 剧情里的人（身上带记号）不拉来嘀咕；剩一个人也凑不成。
                    town.far.addTag("meridian_story.test");
                    test.assertTrue(force(whispers, person, town, random).isEmpty(), "拉了剧情里的人来嘀咕");
                    town.far.removeTag("meridian_story.test");

                    var scene = force(whispers, person, town, random);
                    test.assertTrue(scene.isPresent(), "眼前两个闲着的村民，怎么掷也不起头");
                    town.scene = scene.get();
                    test.assertTrue(town.near.entityTags().contains(TownWhispers.TAG)
                            && town.far.entityTags().contains(TownWhispers.HANDS_DOWN), "两人没打上记号");
                    test.assertTrue(whispers.tick(player, random).isEmpty(), "一场没完又起一场");
                }))
                .thenWaitUntil(() -> test.assertTrue(town.scene != null && (over(person)
                        || town.scene.phase == Phase.WHISPERING), "还没开口"))
                .thenExecute(() -> running(test, person, town))
                .thenExecute(() -> guard(test, () -> {
                    double apart = town.near.position().distanceTo(town.far.position());
                    test.assertTrue(Math.abs(apart - WhisperRules.GAP) < 0.15, "两人相距 " + apart);
                    facing(test, town.scene.teller, town.scene.stance.tellerFacing());
                    facing(test, town.scene.hearer, town.scene.stance.hearerFacing());
                }))
                .thenWaitUntil(() -> test.assertTrue(StoryFabric.whispers.scene(person.player()).isEmpty(), "还没散"))
                .thenExecute(() -> guard(test, () -> {
                    test.assertTrue(StoryPoses.acted(town.scene.teller).equals(
                            List.of("whisper_dread_tell", "whisper_peek_tell", "whisper_part_hurry")),
                            "说的人做了 " + StoryPoses.acted(town.scene.teller));
                    test.assertTrue(StoryPoses.acted(town.scene.hearer).equals(
                            List.of("whisper_dread_hear", "whisper_peek", "whisper_part_hurry")),
                            "听的人做了 " + StoryPoses.acted(town.scene.hearer));
                    unmarked(test, town);

                    // 刚嘀咕过：本人和这两人都在冷却。
                    for (int i = 0; i < TRIES; i++) {
                        test.assertTrue(StoryFabric.whispers.tick(person.player(), random).isEmpty(), "冷却里又起头");
                    }
                    town.near.discard();
                    town.far.discard();
                    release(town);
                    person.close();
                }))
                .thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:whispers_talk")
    public void talkingToEitherBreaksItOff(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var stage = new FateScene(person.player());
        var column = test.absolutePos(BlockPos.ZERO).offset(AWAY, 0, AWAY);
        var town = new Town();
        var random = new SplittableRandom(SEED);
        PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(StoryChat.wuxia.records.read(person.player()).isPresent(),
                        "等待剧情进度"))
                .thenExecute(() -> guard(test, () -> {
                    StoryChat.wuxia.records.change(person.player(), (journey, day) ->
                            WuxiaRules.start(journey, WuxiaRules.Path.SWORD, WuxiaRules.Path.SWORD.aptitude));
                    town.gate = stage.prepare(column);
                }))
                .thenWaitUntil(() -> test.assertTrue(stage.registered(town.gate), "村口尚未登记"))
                .thenExecute(() -> guard(test, () -> {
                    var player = person.player();
                    player.level().getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(CLEAR))
                            .forEach(Entity::discard);
                    var feet = Vec3.atBottomCenterOf(town.gate.west(2));
                    player.snapTo(feet.x, feet.y, feet.z, 90, 0);
                    player.setYHeadRot(90);
                    player.level().getChunkSource().move(player);
                    town.held = hold(level(person), feet);
                    town.near = villager(test, person, feet.add(-8, 0, 0));
                    town.far = villager(test, person, feet.add(-9, 0, -3));
                }))
                .thenWaitUntil(BackgroundWait.until(test, () ->
                        landed(test, town)))
                .thenExecute(() -> guard(test, () -> {
                    var whispers = StoryFabric.whispers;
                    whispers.scene(person.player()).ifPresent(scene -> whispers.interrupt(scene.teller));
                    var scene = force(whispers, person, town, random);
                    test.assertTrue(scene.isPresent(), "没名气的人一次也没被嘀咕");
                    town.scene = scene.get();
                }))
                .thenWaitUntil(() -> test.assertTrue(town.scene != null && (over(person)
                        || town.scene.phase == Phase.WHISPERING), "还没开口"))
                .thenExecute(() -> running(test, person, town))
                .thenExecute(() -> guard(test, () -> {
                    var player = person.player();
                    var result = UseEntityCallback.EVENT.invoker().interact(player, player.level(),
                            InteractionHand.MAIN_HAND, town.far, null);
                    // 嘀咕自己不接这一下，散了就放行；后面由江湖往来接着开搭话，那是成。
                    test.assertTrue(result != InteractionResult.FAIL, "嘀咕把搭话拦下了 " + result);
                    test.assertTrue(StoryFabric.whispers.scene(player).isEmpty(), "搭话以后还在嘀咕");
                    unmarked(test, town);
                }))
                .thenIdle(WhisperRules.INTERVAL)
                .thenExecute(() -> guard(test, () -> {
                    test.assertTrue(StoryPoses.acted(town.near).stream().noneMatch(name -> name.contains("peek")),
                            "散了以后还在偷看 " + StoryPoses.acted(town.near));
                    town.near.discard();
                    town.far.discard();
                    release(town);
                    person.close();
                }))
                .thenSucceed();
    }

    /** 五案恶行，品德到邪极。 */
    private static WuxiaJourney ruthless(WuxiaJourney journey) {
        var builder = journey.toBuilder();
        int morality = journey.getMorality();
        for (int i = 0; i < 5; i++) {
            builder.putLedger("whisper_test" + i + "/bad", WuxiaEntry.newBuilder().setDelta(-20)
                    .setReason("whisper_test.bad").setNominal(-20).build());
            morality -= 20;
        }
        return builder.setMorality(Math.max(WuxiaRules.MORALITY_MIN, morality)).build();
    }

    private static ServerLevel level(StoryPlayer person) {
        return (ServerLevel) person.player().level();
    }

    /**
     * 把村民站的那片区块强制载着：测试场离出生点很远，光靠假玩家的区块票据，整仓跑到后面时区块可能一直不走刻，
     * 村民就悬在半空落不了地（12-11 两次整仓各撞上一次）。演完由 {@link #release} 放开。
     */
    private static List<ChunkPos> hold(ServerLevel level, Vec3 feet) {
        var center = ChunkPos.containing(BlockPos.containing(feet.add(-8, 0, -2)));
        var held = new java.util.ArrayList<ChunkPos>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                var chunk = new ChunkPos(center.x() + dx, center.z() + dz);
                if (level.setChunkForced(chunk.x(), chunk.z(), true)) {
                    held.add(chunk);
                }
            }
        }
        return List.copyOf(held);
    }

    private static void release(Town town) {
        var level = (ServerLevel) town.near.level();
        town.held.forEach(chunk -> level.setChunkForced(chunk.x(), chunk.z(), false));
        town.held = List.of();
    }

    /** 没落地时把两人的死活、位置、区块走没走刻一起报出来，光说没落地分不清是哪一种。 */
    private static void landed(GameTestHelper test, Town town) {
        test.assertTrue(town.near.onGround() && town.far.onGround(),
                "村民还没落地：" + state(town.near) + "；" + state(town.far));
    }

    private static String state(Villager villager) {
        var level = (ServerLevel) villager.level();
        return villager.position() + " ground=" + villager.onGround() + " removed=" + villager.getRemovalReason()
                + " health=" + villager.getHealth() + " noAi=" + villager.isNoAi() + " age=" + villager.tickCount
                + " vehicle=" + villager.getVehicle() + " ticking="
                + level.isPositionEntityTicking(villager.blockPosition())
                + " in=" + level.getBlockState(villager.blockPosition());
    }

    private static Villager villager(GameTestHelper test, StoryPlayer person, Vec3 at) {
        var level = person.player().level();
        var villager = EntityTypes.VILLAGER.create(level, EntitySpawnReason.COMMAND);
        test.assertTrue(villager != null, "造不出村民");
        villager.snapTo(at.x, at.y, at.z, 0, 0);
        level.addFreshEntity(villager);
        return villager;
    }

    private static Optional<TownWhispers.Scene> force(TownWhispers whispers, StoryPlayer person, Town town,
                                                      SplittableRandom random) {
        for (int i = 0; i < TRIES; i++) {
            whispers.forget(person.player(), town.near, town.far);
            var scene = whispers.tick(person.player(), random);
            if (scene.isPresent()) {
                return scene;
            }
        }
        return Optional.empty();
    }

    private static boolean over(StoryPlayer person) {
        return StoryFabric.whispers.scene(person.player()).isEmpty();
    }

    /** 中途自己散了（走不到位、受惊）就当场报出来：放在等待里的失败要到超时才报，那时人早走开了。 */
    private static void running(GameTestHelper test, StoryPlayer person, Town town) {
        if (over(person)) {
            test.fail("没开口就散了：" + town.scene.phase + " 第 " + town.scene.since + " 刻，两人相距 "
                    + town.near.distanceTo(town.far) + "，站位 " + town.scene.stance.hearer() + "，听的人在 "
                    + town.scene.hearer.position());
        }
    }

    private static void facing(GameTestHelper test, Villager villager, WhisperRules.Flat wanted) {
        double yaw = Math.toRadians(villager.yBodyRot);
        double dot = -Math.sin(yaw) * wanted.x() + Math.cos(yaw) * wanted.z();
        test.assertTrue(dot > 0.98, "身子没转到位，夹角余弦 " + dot);
    }

    private static void unmarked(GameTestHelper test, Town town) {
        for (var villager : List.of(town.near, town.far)) {
            test.assertTrue(!villager.entityTags().contains(TownWhispers.TAG)
                    && !villager.entityTags().contains(TownWhispers.HANDS_DOWN), "散了以后记号没清");
        }
    }

    private static void guard(GameTestHelper test, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException error) {
            test.fail(error.toString());
        }
    }
}
