package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.server.WuxiaRules;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 榜文牌实拍：名满江湖的人进村，村钟旁自己立起一块告示板；走过去，牌子抖纸屑、响翻纸声，右键翻开看自己的榜文；
 * 再换成恶名，同一块牌子右键看到的是悬赏。一刻一帧存进 build/board-frames/&lt;段&gt;-NNN.png（每秒 20 帧）留给拼 mp4，另留八张定格，后四张是白天、背面、夜里、雨天，旁边站一个人。
 */
public final class FameBoardRecording implements FabricClientGameTest {
    static final String SCENE = "fame-board";
    private static final int TIMEOUT = 1200;
    private static final int SETTLE = 40;
    private static final int READ_HOLD = 60;
    private static final double STEP = 0.2;
    private static final double START = 11;
    private static final double STOP = 2.2;
    private static final double ASIDE = 32;
    private static final double EYE = 1.62;
    /** 看向纸贴着的高度。 */
    private static final double FACE = 1.1;
    /** 看整块告示板时站多远，旁边那个人离板子多远。 */
    private static final double WHOLE = 4.2;
    private static final double BESIDE = 1.5;
    private static final Path FRAMES = Path.of("../board-frames");
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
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
            ready = RumorPaperRecording.waitFor(context, host,
                    server -> !FameBoards.Posted.get(server.overworld()).boards.isEmpty(), TIMEOUT);
            isTrue(ready < TIMEOUT, "%d 刻内村钟旁没立起牌子", TIMEOUT);
            var board = host.computeOnServer(server -> FameBoards.Posted.get(server.overworld()).boards.getFirst());
            context.runOnClient(client -> client.gui.setScreen(null));

            // 从牌子正面走过去；偏开一点，不让钟挡在镜头和牌子中间。
            var at = Vec3.atBottomCenterOf(board.at());
            var toward = Vec3.atBottomCenterOf(board.bell()).subtract(at).multiply(1, 0, 1).normalize()
                    .yRot((float) Math.toRadians(ASIDE));
            host.runCommand(tp(at.add(toward.scale(START)), at));
            context.waitTicks(SETTLE);
            world.getConnection().waitForChunksRender();
            context.takeScreenshot("board-01-village");
            Files.createDirectories(FRAMES);
            var film = new Film(context, host);
            int frame = 0;
            for (double left = START; left > STOP; left -= STEP) {
                var feet = at.add(toward.scale(left));
                host.runOnServer(server -> look(RumorPaperRecording.player(server), feet, at));
                film.shoot("walk", frame++);
            }
            context.takeScreenshot("board-02-sign");
            frame = read(context, film, board.at(), "walk", frame);
            context.takeScreenshot("board-03-invite");
            context.runOnClient(client -> client.gui.setScreen(null));
            host.runOnServer(server -> disgrace(RumorPaperRecording.player(server)));
            context.waitTicks(SETTLE);
            int second = read(context, film, board.at(), "bounty", 0);
            context.takeScreenshot("board-04-bounty");
            context.runOnClient(client -> client.gui.setScreen(null));
            show(context, host, at, Vec3.atBottomCenterOf(board.bell()).subtract(at).multiply(1, 0, 1).normalize());
            Files.writeString(Path.of("fame-board.txt"), "钟 " + board.bell().toShortString() + " 牌 "
                    + board.at().toShortString() + "\n逐刻截图 " + frame + " + " + second + " 张，相邻两帧最多隔 " + film.widest + " 刻\n");
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** 旁边站一个人比大小：白天正面、背面，夜里，雨天，各一张定格。 */
    private static void show(ClientGameTestContext context, TestServerContext host, Vec3 at, Vec3 toward) {
        var front = toward.yRot((float) Math.toRadians(ASIDE / 2));
        var person = at.add(toward.yRot((float) Math.PI / 2).scale(BESIDE));
        host.runCommand("summon minecraft:villager " + person.x + " " + person.y + " " + person.z
                + " {NoAI:1b,Silent:1b,Rotation:[" + Math.toDegrees(Math.atan2(-toward.x, toward.z)) + "f,0f]}");
        host.runCommand(tp(at.add(front.scale(WHOLE)), at));
        context.waitTicks(SETTLE);
        context.takeScreenshot("board-05-day");
        host.runCommand(tp(at.subtract(front.scale(WHOLE)), at));
        context.waitTicks(SETTLE);
        context.takeScreenshot("board-06-back");
        host.runCommand(tp(at.add(front.scale(WHOLE)), at));
        host.runCommand("time set midnight");
        context.waitTicks(SETTLE);
        context.takeScreenshot("board-07-night");
        host.runCommand("time set noon");
        host.runCommand("weather rain");
        context.waitTicks(4 * SETTLE);
        context.takeScreenshot("board-08-rain");
    }

    /** 客户端右键牌子，等翻开，再录一段停留。 */
    private static int read(ClientGameTestContext context, Film film, BlockPos at, String take, int from) {
        int frame = from;
        context.runOnClient(client -> client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false)));
        for (int i = 0; i < READ_HOLD; i++) {
            film.shoot(take, frame++);
        }
        isTrue(context.computeOnClient(client -> client.gui.screen() instanceof BookViewScreen), "右键没翻开榜文");
        isTrue(context.computeOnClient(client -> client.player.getMainHandItem().isEmpty()), "手里多了一本书");
        return frame;
    }

    /** 善行换成五案恶行：邪极。 */
    private static void disgrace(ServerPlayer player) {
        StoryChat.wuxia.records.change(player, (journey, day) -> {
            var builder = journey.toBuilder().clearLedger();
            for (int i = 0; i < 5; i++) {
                builder.putLedger("board_recording" + i + "/bad", WuxiaEntry.newBuilder().setDelta(-20)
                        .setReason("board_recording.bad").setNominal(-20).build());
            }
            return Optional.of(builder.setMorality(WuxiaRules.MORALITY_MIN).build());
        });
    }

    /** 一刻存一帧：takeScreenshot 自己要耗两三刻，拼出来会快放。 */
    private static final class Film {
        private final ClientGameTestContext context;
        private final TestServerContext host;
        private long last = -1;
        private long widest;

        Film(ClientGameTestContext context, TestServerContext host) {
            this.context = context;
            this.host = host;
        }

        void shoot(String take, int frame) {
            context.waitTick();
            long now = host.computeOnServer(server -> server.overworld().getGameTime());
            // 一段的头一帧前面有定格和等待，不算。
            if (frame > 0 && last >= 0) {
                widest = Math.max(widest, now - last);
            }
            last = now;
            var path = FRAMES.resolve(String.format("%s-%03d.png", take, frame));
            context.runOnClient(client -> ClientFrames.capture(client, path, WIDTH, HEIGHT));
        }
    }

    /** 站在 feet，看着牌面。 */
    private static void look(ServerPlayer player, Vec3 feet, Vec3 sign) {
        double dx = sign.x - feet.x;
        double dz = sign.z - feet.z;
        player.connection.teleport(feet.x, feet.y, feet.z, (float) Math.toDegrees(Math.atan2(-dx, dz)),
                (float) Math.toDegrees(Math.atan2(EYE - FACE, Math.hypot(dx, dz))));
    }

    private static String tp(Vec3 from, Vec3 sign) {
        double dx = sign.x - from.x;
        double dz = sign.z - from.z;
        double yaw = Math.toDegrees(Math.atan2(-dx, dz));
        double pitch = Math.toDegrees(Math.atan2(EYE - FACE, Math.hypot(dx, dz)));
        return "tp @a " + from.x + " " + from.y + " " + from.z + " " + yaw + " " + pitch;
    }
}
