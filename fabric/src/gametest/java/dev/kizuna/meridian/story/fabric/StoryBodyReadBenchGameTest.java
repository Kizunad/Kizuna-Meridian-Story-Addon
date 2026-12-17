package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.origin.fabric.OriginNetworking;
import dev.kizuna.meridian.protocol.HealthHostProtobuf;
import dev.kizuna.meridian.protocol.MeridianProtocol;
import dev.kizuna.meridian.protocol.pb.HealthHostMessages.HealthHostRequest;
import dev.kizuna.meridian.server.BodyHealthHost;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.LoggerFactory;

/**
 * 剧情每秒那一拍读身体的耗时基准（orch 12-17 13:59，STORY-BODY-READ-PERF-TASK.md）。
 * 在服务器线程里直接计时：StoryBodies.read 单次，StoryFabric.tick 每名玩家一次（正式代码每 20 刻对每名在线玩家跑一次）。
 * 只断言测得出数，不卡快慢；数打进日志的「BODYREAD-BENCH」行，交付前后各跑一次比。
 */
public final class StoryBodyReadBenchGameTest {
    private static final String FEUD = StoryPlayer.ORIGIN + "#0";
    private static final int TIMEOUT = 600;
    private static final int WARMUP = 100;
    private static final int READS = 400;
    private static final int TICK_ROUNDS = 40;

    @GameTest(maxTicks = TIMEOUT)
    public void onePlayerBodyReadAndStoryTick(GameTestHelper test) {
        bench(test, 1);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void eightPlayersBodyReadAndStoryTick(GameTestHelper test) {
        bench(test, 8);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void bodyReadMatchesTheByteRoundTripOfTheSameTick(GameTestHelper test) {
        // StoryBodies.read 走宿主进程内查询；和同一刻经字节入口查到的身体必须是同一份（结清时刻、修订号、剧情记录都一样）。
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test));
        test.startSequence()
                .thenWaitUntil(() -> test.assertTrue(owner.packets()
                        .anyMatch(packet -> packet.type().equals(OriginNetworking.OFFER.type())), "等待正式出身候选"))
                .thenExecute(owner::chooseOrigin)
                .thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(owner.player())
                        .filter(record -> record.getFeudsList().stream().anyMatch(feud -> feud.getKey().equals(FEUD)))
                        .isPresent(), "等待引擎接上出身仇家和剧情订阅"))
                .thenExecute(() -> {
                    var read = new StoryBodies().read(owner.player());
                    test.assertTrue(read.isPresent(), "读不到身体");
                    String requestId = java.util.UUID.randomUUID().toString();
                    byte[] payload = HealthHostProtobuf.encodeRequest(HealthHostRequest.newBuilder()
                            .setProtocolVersion(MeridianProtocol.VERSION).setRequestId(requestId)
                            .setSubjectId(owner.player().getStringUUID()).setInspect(true).build());
                    var bytes = FabricLoader.getInstance()
                            .getEntrypoints("meridian_health_host", BodyHealthHost.class).stream()
                            .map(host -> HealthHostProtobuf.decodeResponse(host.exchange(payload)))
                            .filter(response -> response.getRequestId().equals(requestId) && response.hasBody())
                            .map(response -> response.getBody()).findFirst();
                    test.assertTrue(bytes.isPresent(), "字节入口读不到身体");
                    test.assertTrue(bytes.get().equals(read.get()), "进程内查询和字节往返读到的身体不一样：修订号 "
                            + read.get().getRevision() + " / " + bytes.get().getRevision());
                    owner.close();
                })
                .thenSucceed();
    }

    private static void bench(GameTestHelper test, int count) {
        List<StoryPlayer> players = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            players.add(StoryPlayer.join(test, StoryPlayer.offered(test)));
        }
        test.startSequence()
                .thenWaitUntil(() -> players.forEach(owner -> test.assertTrue(owner.packets()
                        .anyMatch(packet -> packet.type().equals(OriginNetworking.OFFER.type())), "等待正式出身候选")))
                .thenExecute(() -> players.forEach(StoryPlayer::chooseOrigin))
                .thenWaitUntil(() -> players.forEach(owner -> test.assertTrue(CrisisEncounters.current(owner.player())
                        .filter(record -> record.getFeudsList().stream().anyMatch(feud -> feud.getKey().equals(FEUD)))
                        .isPresent(), "等待引擎接上出身仇家和剧情订阅")))
                .thenExecute(() -> {
                    var bodies = new StoryBodies();
                    var tick = storyTick();
                    var story = storyFabric();
                    ServerPlayer first = players.getFirst().player();
                    test.assertTrue(bodies.read(first).isPresent(), "读不到身体，基准不成立");
                    for (int index = 0; index < WARMUP; index++) {
                        bodies.read(first);
                    }
                    long[] reads = new long[READS];
                    for (int index = 0; index < READS; index++) {
                        long start = System.nanoTime();
                        bodies.read(players.get(index % count).player());
                        reads[index] = System.nanoTime() - start;
                    }
                    for (int index = 0; index < WARMUP / 10; index++) {
                        for (var owner : players) {
                            invoke(tick, story, owner.player());
                        }
                    }
                    long[] perPlayer = new long[TICK_ROUNDS * count];
                    long[] rounds = new long[TICK_ROUNDS];
                    for (int round = 0; round < TICK_ROUNDS; round++) {
                        long roundStart = System.nanoTime();
                        for (int index = 0; index < count; index++) {
                            long start = System.nanoTime();
                            invoke(tick, story, players.get(index).player());
                            perPlayer[round * count + index] = System.nanoTime() - start;
                        }
                        rounds[round] = System.nanoTime() - roundStart;
                    }
                    LoggerFactory.getLogger("meridian_story_test").info(
                            "BODYREAD-BENCH players={} read[ms] median={} p90={} mean={} | storyTick/player[ms] median={} p90={} mean={} | storyTick all players[ms] median={} p90={}",
                            count, ms(reads, 50), ms(reads, 90), mean(reads), ms(perPlayer, 50), ms(perPlayer, 90),
                            mean(perPlayer), ms(rounds, 50), ms(rounds, 90));
                    players.forEach(StoryPlayer::close);
                })
                .thenSucceed();
    }

    private static StoryFabric storyFabric() {
        return FabricLoader.getInstance().getEntrypointContainers("main", ModInitializer.class).stream()
                .map(container -> container.getEntrypoint())
                .filter(StoryFabric.class::isInstance).map(StoryFabric.class::cast)
                .findFirst().orElseThrow(() -> new IllegalStateException("找不到剧情入口"));
    }

    private static Method storyTick() {
        try {
            Method method = StoryFabric.class.getDeclaredMethod("tick", ServerPlayer.class);
            method.setAccessible(true);
            return method;
        } catch (NoSuchMethodException missing) {
            throw new IllegalStateException("StoryFabric.tick(ServerPlayer) 不在了，基准要跟着改", missing);
        }
    }

    private static void invoke(Method tick, StoryFabric story, ServerPlayer player) {
        try {
            tick.invoke(story, player);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("调剧情那一拍失败", failure);
        }
    }

    private static String ms(long[] nanos, int percentile) {
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        int index = Math.min(sorted.length - 1, sorted.length * percentile / 100);
        return String.format("%.3f", sorted[index] / 1e6);
    }

    private static String mean(long[] nanos) {
        return String.format("%.3f", Arrays.stream(nanos).average().orElse(0) / 1e6);
    }
}
