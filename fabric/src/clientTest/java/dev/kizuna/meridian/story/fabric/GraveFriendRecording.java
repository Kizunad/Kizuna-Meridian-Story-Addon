package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.GameType;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 周前辈挨打的真客户端录像（用户 12-18：周前辈能打伤打死）：平地上预留并建好剑冢，周前辈背手站在碑前石台，
 * 本人站在他东边两格连打三下。每两刻存一帧到 ../grave-friend-frames/，frames.tsv 记世界刻、他的血量和姿态标签。
 */
public final class GraveFriendRecording implements FabricClientGameTest {
    static final String SCENE = "grave-friend";
    private static final Path FRAMES = Path.of("../grave-friend-frames");
    private static final int WIDTH = 1200;
    private static final int HEIGHT = 800;
    private static final BlockPos NORTH_WEST = new BlockPos(-20, 64, -20);
    private static final int BUILD_TIMEOUT = 2400;
    private static final int SETTLE = 40;
    private static final int TICKS = 240;
    private static final int EVERY = 2;
    private static final int[] HITS = {40, 90, 140};
    private static final int STANDOFF = 2;
    private static final float WEST = 90;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            host.runCommand("gamerule spawn_monsters false");
            host.runCommand("time set noon");
            host.runCommand("weather clear");
            host.runCommand("gamerule advance_time false");
            String reserved = host.computeOnServer(server -> {
                var level = server.overworld();
                level.getChunkAt(NORTH_WEST);
                return GraveSite.get(level).reserve(level, NORTH_WEST).toString();
            });
            int ticks = 0;
            boolean built = false;
            while (!built && ticks < BUILD_TIMEOUT) {
                built = host.computeOnServer(server -> {
                    var site = GraveSite.get(server.overworld());
                    site.advance(server.overworld());
                    return site.anchor().isPresent();
                });
                context.waitTick();
                ticks++;
            }
            isTrue(built, "平地 %d 刻内没有建成剑冢：%s", BUILD_TIMEOUT, reserved);
            UUID friend = UUID.randomUUID();
            host.runOnServer(server -> {
                var level = server.overworld();
                var site = GraveSite.get(level);
                var player = server.getPlayerList().getPlayers().getFirst();
                player.setGameMode(GameType.CREATIVE);
                var feet = site.guest().east(STANDOFF);
                player.teleportTo(level, feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, java.util.Set.of(), WEST, 0,
                        true /* resetCamera */);
                var guest = HumanoidVisitors.arrive(level, site.guest(), friend,
                        Component.translatable("story.meridian_story.friend.name")).orElseThrow();
                guest.addTag(GraveVisits.FRIEND);
                StoryPoses.pose(guest, StoryPoses.HANDS_BEHIND);
                StoryPoses.face(guest, player.position());
            });
            context.runOnClient(client -> {
                client.gui.setScreen(null);
                if (!client.gui.hud.isHidden()) {
                    client.gui.hud.toggle();
                }
            });
            context.waitTicks(SETTLE);
            world.getConnection().waitForChunksRender();
            record(context, host, friend);
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void record(ClientGameTestContext context,
                               net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext host, UUID friend)
            throws IOException {
        var directory = Files.createDirectories(FRAMES);
        var rows = new ArrayList<String>();
        float before = host.computeOnServer(server -> ((Mob) server.overworld().getEntity(friend)).getHealth());
        for (int tick = 0; tick < TICKS; tick++) {
            int now = tick;
            for (int hit : HITS) {
                if (now == hit) {
                    host.runOnServer(server -> {
                        var player = server.getPlayerList().getPlayers().getFirst();
                        var guest = server.overworld().getEntity(friend);
                        player.attack(guest);
                        player.swing(InteractionHand.MAIN_HAND, true /* updateSelf */);
                    });
                }
            }
            context.waitTick();
            if (tick % EVERY == 0) {
                String state = host.computeOnServer(server -> {
                    var guest = (Mob) server.overworld().getEntity(friend);
                    return server.overworld().getGameTime() + "\t" + guest.getHealth() + "\t"
                            + String.format(Locale.ROOT, "%.2f,%.2f", guest.getX(), guest.getZ()) + "\t"
                            + guest.entityTags().stream().filter(tag -> tag.startsWith(StoryPoses.PREFIX)).toList();
                });
                var path = directory.resolve(String.format(Locale.ROOT, "frame-%04d.png", rows.size()));
                context.runOnClient(client -> ClientFrames.capture(client, path, WIDTH, HEIGHT));
                rows.add(rows.size() + "\t" + state);
            }
        }
        Files.writeString(directory.resolve("frames.tsv"), "frame\tworld_tick\thealth\tx,z\tposes\n"
                + String.join("\n", rows) + "\n");
        float after = host.computeOnServer(server -> {
            var guest = server.overworld().getEntity(friend);
            return guest instanceof Mob mob && mob.isAlive() ? Float.valueOf(mob.getHealth()) : Float.valueOf(-1);
        });
        // 用户 12-18：能打伤打死。连打三下空手要掉血，但打不死。
        isTrue(after > 0 && after < before, "周前辈挨三下空手没掉血或死了：%s → %s", before, after);
    }
}
