package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.TownWhispers.Phase;
import dev.kizuna.meridian.story.fabric.TownWhispers.Scene;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import dev.kizuna.meridian.story.server.WhisperRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.phys.Vec3;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 路人窃窃私语实拍：玩家站在村里，眼前两个村民凑到一起、说、偷看、散开，按品德段各拍一遍，
 * 再拍一遍远景、一遍说到一半被搭话。从玩家眼里看，一刻一帧存到 ../whisper-frames/&lt;段&gt;/ 留给拼 mp4，
 * 每段里开口、散开各在第几帧记进那里的 whispers.txt。
 */
public final class TownWhispersRecording implements FabricClientGameTest {
    static final String SCENE = "town-whispers";
    private static final Path FRAMES = Path.of("../whisper-frames");
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int TIMEOUT = 1200;
    private static final int SETTLE = 20;
    private static final int TAIL = 40;
    private static final int TRIES = 400;
    /** 说到第几刻去搭话。 */
    private static final int TALK_AT = 40;
    private static final double TELLER = 6.5;
    private static final double APART = 3;
    private static final int CLOSE = 35;
    private static final int WIDE = 70;
    private static final double CLEAR = 64;
    private static final double AIM = 1.1;

    /** 一段：名字、品德段、视野、要不要中途搭话。 */
    private record Take(String name, Band band, int fov, boolean talk) { }

    private static final List<Take> TAKES = List.of(
            new Take("praise", Band.CHIVALROUS, CLOSE, false),
            new Take("plain", Band.NEUTRAL, CLOSE, false),
            new Take("dread", Band.CROOKED, CLOSE, false),
            new Take("dread-hurry", Band.RUTHLESS, CLOSE, false),
            new Take("praise-wide", Band.CHIVALROUS, WIDE, false),
            new Take("talk", Band.NEUTRAL, CLOSE, true));

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        var report = new StringBuilder();
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            host.runCommand("gamerule spawn_monsters false");
            host.runCommand("gamerule advance_time false");
            host.runCommand("time set noon");
            host.runCommand("weather clear");
            int ready = RumorPaperRecording.waitFor(context, host,
                    server -> RumorPaperRecording.start(RumorPaperRecording.player(server)), TIMEOUT);
            isTrue(ready < TIMEOUT, "%d 刻内出身和剧情进度没就绪", TIMEOUT);
            ready = RumorPaperRecording.waitFor(context, host,
                    server -> RumorPaperRecording.village(RumorPaperRecording.player(server)), TIMEOUT);
            isTrue(ready < TIMEOUT, "%d 刻内村子没登记上", TIMEOUT);
            context.runOnClient(client -> {
                client.gui.setScreen(null);
                if (!client.gui.hud.isHidden()) {
                    client.gui.hud.toggle();
                }
            });
            var feet = host.computeOnServer(server -> RumorPaperRecording.player(server).position());
            for (var take : TAKES) {
                film(context, host, take, feet, report);
            }
            Files.writeString(FRAMES.resolve("whispers.txt"), report);
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void film(ClientGameTestContext context, TestServerContext host, Take take, Vec3 feet,
                             StringBuilder report) throws IOException {
        context.runOnClient(client -> client.options.fov().set(take.fov()));
        // 玩家朝西看：眼前一个村民，右手边三格外再一个。
        var near = feet.add(-TELLER, 0, 0);
        host.runOnServer(server -> {
            var player = RumorPaperRecording.player(server);
            player.level().getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(CLEAR))
                    .forEach(Entity::discard);
            StoryChat.wuxia.records.change(player, (journey, day) ->
                    Optional.of(journey.toBuilder().setMorality(take.band().floor).build()));
            look(player, feet, near.add(0, 0, -WhisperRules.GAP / 2));
            villager(player, near);
            villager(player, near.add(0, 0, -APART));
        });
        var scene = new Scene[1];
        int waited = RumorPaperRecording.waitFor(context, host, server -> {
            scene[0] = begin(RumorPaperRecording.player(server)).orElse(null);
            return scene[0] != null;
        }, SETTLE * 2);
        isTrue(waited < SETTLE * 2, "%s：眼前两个村民也没起头", take.name());

        // 谁说谁听是掷出来的，起头以后才知道两人站到哪儿：镜头对着两人站位的正中。
        host.runOnServer(server -> {
            var at = scene[0].stance;
            look(RumorPaperRecording.player(server), feet, new Vec3((at.teller().x() + at.hearer().x()) / 2, feet.y,
                    (at.teller().z() + at.hearer().z()) / 2));
        });
        var film = new Film(context, host, Files.createDirectories(FRAMES.resolve(take.name())));
        int spoke = -1;
        int left = TIMEOUT;
        boolean talked = false;
        while (left-- > 0 && host.computeOnServer(server -> running(server))) {
            int frame = film.shoot();
            if (spoke < 0 && host.computeOnServer(server -> scene[0].phase == Phase.WHISPERING)) {
                spoke = frame;
            }
            if (take.talk() && !talked && spoke >= 0 && frame - spoke >= TALK_AT) {
                talked = true;
                host.runOnServer(server -> {
                    var player = RumorPaperRecording.player(server);
                    UseEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND,
                            scene[0].teller, null);
                });
            }
        }
        isTrue(spoke >= 0, "%s：没开口就散了", take.name());
        int ended = film.count;
        for (int i = 0; i < TAIL; i++) {
            film.shoot();
        }
        String acted = host.computeOnServer(server ->
                StoryPoses.acted(scene[0].teller) + "\t" + StoryPoses.acted(scene[0].hearer));
        report.append(take.name()).append("\t开口 ").append(spoke).append("\t散 ").append(ended).append("\t共 ")
                .append(film.count).append('\t').append(acted).append('\n');
    }

    /** 一段录像：一刻一帧，相邻两帧不是相邻两个世界刻就报错，片子按 20 帧每秒放就是真实快慢。 */
    private static final class Film {
        private final ClientGameTestContext context;
        private final TestServerContext host;
        private final Path directory;
        private long last = -1;
        private int count;

        Film(ClientGameTestContext context, TestServerContext host, Path directory) {
            this.context = context;
            this.host = host;
            this.directory = directory;
        }

        /** 走一刻、存一帧，返回到现在为止的帧数。 */
        int shoot() {
            context.waitTick();
            long now = host.computeOnServer(server -> server.overworld().getGameTime());
            isTrue(last < 0 || now == last + 1, "相邻两帧不是相邻两刻：%d → %d", last, now);
            last = now;
            var path = directory.resolve(String.format("frame-%04d.png", count++));
            context.runOnClient(client -> ClientFrames.capture(client, path, WIDTH, HEIGHT));
            return count;
        }
    }

    private static boolean running(MinecraftServer server) {
        return StoryFabric.whispers.scene(RumorPaperRecording.player(server)).isPresent();
    }

    /** 走正式入口：清掉冷却一直掷，直到起头；平时的检查先起了头就用那一场。 */
    private static Optional<Scene> begin(ServerPlayer player) {
        var whispers = StoryFabric.whispers;
        var random = new SplittableRandom(20261211L);
        for (int i = 0; i < TRIES && whispers.scene(player).isEmpty(); i++) {
            whispers.forget(player);
            whispers.tick(player, random);
        }
        return whispers.scene(player);
    }

    private static void villager(ServerPlayer player, Vec3 at) {
        var level = player.level();
        var villager = EntityTypes.VILLAGER.create(level, EntitySpawnReason.COMMAND);
        villager.snapTo(at.x, at.y, at.z, 0, 0);
        level.addFreshEntity(villager);
    }

    /** 站在 feet，看着两人胸口那么高的地方。 */
    private static void look(ServerPlayer player, Vec3 feet, Vec3 at) {
        double dx = at.x - feet.x;
        double dz = at.z - feet.z;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) Math.toDegrees(Math.atan2(player.getEyeHeight() - AIM, Math.hypot(dx, dz)));
        player.connection.teleport(feet.x, feet.y, feet.z, yaw, pitch);
    }
}
