package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import dev.kizuna.meridian.story.fabric.client.YunxiRecording.Camera;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 踏江残页实拍（{@code -PstoryScene=river-tread}）：一片没膝的浅水里拍两式，身前有人有船；再到一段三格深的江边拍老人踏水过江。
 * 每刻一帧，存到 {@code ../river-tread-frames/<段>/<side|front>-0000.png}。
 */
public final class RiverTreadRecording implements FabricClientGameTest {
    private static final String SCENE = "river-tread";
    private static final Path FRAMES = Path.of("../river-tread-frames");
    private static final int WIDTH = 960;
    private static final int HEIGHT = 720;
    /** 浅水那片的石底高度，人站在上面。 */
    private static final int FLOOR = 65;
    /** 江岸在浅水南边另一处；岸上人站的高度。 */
    private static final BlockPos BANK = new BlockPos(0, FLOOR, 60);
    private static final int LEAD = 6;
    private static final int TAKE = 60;
    private static final int LONGEST = 900;
    private static final int FOV = 50;
    private static volatile Camera camera;

    public static Camera view() {
        return camera;
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            prepare(context, world);
            form(context, world, "river_stomp_ring");
            form(context, world, "river_push_wave");
            elder(context, world);
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            camera = null;
        }
    }

    private static void prepare(ClientGameTestContext context, TestSingleplayerContext world) {
        world.getConnection().waitForChunksRender();
        var host = world.getServer();
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        host.runCommand("gamerule advance_time false");
        host.runCommand("gamerule spawn_monsters false");
        host.runCommand("fill -12 60 -6 12 80 24 air");
        host.runCommand("fill -12 60 -6 12 64 24 stone");
        host.runCommand("fill -12 65 -6 12 65 24 grass_block");
        host.runCommand("fill -8 65 -4 8 65 20 water");
        // 江：九格宽、三十格长、三格深，南岸和四周是草地。
        host.runCommand("fill -20 60 28 20 80 76 air");
        host.runCommand("fill -20 60 28 20 63 76 stone");
        host.runCommand("fill -20 64 28 20 64 76 grass_block");
        host.runCommand("fill -4 62 30 4 64 59 water");
        // 岸上一堵矮墙：老人从墙后走出来。
        host.runCommand("fill -14 65 74 -4 68 74 spruce_planks");
        context.runOnClient(client -> {
            client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            client.options.fov().set(FOV);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
        host.runOnServer(server -> {
            var player = player(server);
            player.setGameMode(GameType.SURVIVAL);
            player.getInventory().clearContent();
            for (String page : dev.kizuna.meridian.story.server.RiverPageRules.PAGES) {
                TechniqueFabric.service().learn(player.getUUID(), page);
            }
        });
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    private static void form(ClientGameTestContext context, TestSingleplayerContext world, String form)
            throws IOException {
        // 人朝 +Z；一位村民近、一位远，中间一只小船。
        var host = world.getServer();
        host.runCommand("kill @e[tag=river_prop]");
        host.runCommand("tp @a 0.5 " + FLOOR + " 0.5 0 0");
        // 上一段的人和船没了会冒白烟，等它散尽再拍。
        context.waitTicks(60);
        context.getInput().lookAt(0, 0);
        host.runCommand("meridian debug fatigue clear @a all");
        host.runCommand("meridian technique cooldown clear @a");
        host.runOnServer(server -> {
            var player = player(server);
            prop(player, EntityTypes.VILLAGER, 1.4, 2.9);
            prop(player, EntityTypes.VILLAGER, -1.5, 5.5);
            prop(player, EntityTypes.OAK_BOAT, 0.2, 4.2);
        });
        context.waitTicks(20);
        var views = List.of(new Camera(-7.5, FLOOR + 2.6, 3.5, -90, 14), new Camera(5.5, FLOOR + 3.2, 10.5, 150, 18));
        film(context, form, LEAD, 0, views);
        String refusal = host.computeOnServer(server -> {
            TechniqueFabric.service().tick();
            var outcome = YunxiForms.cast(player(server), "meridian_story:" + form);
            return outcome.hasBinding() ? "" : outcome.toString();
        });
        isTrue(refusal.isEmpty(), "%s 没起手：%s", form, refusal);
        film(context, form, TAKE, LEAD, views);
    }

    private static void prop(ServerPlayer player, EntityType<?> type, double side, double ahead) {
        var level = player.level();
        var thing = type.create(level, EntitySpawnReason.COMMAND);
        thing.snapTo(0.5 + side, FLOOR + (type == EntityTypes.OAK_BOAT ? 0.6 : 0), 0.5 + ahead, 180, 0);
        thing.addTag("river_prop");
        thing.setSilent(true);
        isTrue(level.addFreshEntity(thing), "没摆上 %s", type);
    }

    private static void elder(ClientGameTestContext context, TestSingleplayerContext world) throws IOException {
        // 本人先背对江，等老人到了水边再转过来看。
        var host = world.getServer();
        host.runCommand("kill @e[tag=river_prop]");
        host.runCommand("tp @a 5.5 " + FLOOR + " 66.5 0 0");
        context.getInput().lookAt(0, 0);
        context.waitTicks(20);
        var store = new StoryStore();
        boolean started = host.computeOnServer(server -> {
            var player = player(server);
            store.ready(player, "meridian_story:reborn");
            return RiverElder.start(player, BANK, new Vec3(0, 0, -1), store);
        });
        isTrue(started, "江边没开场");
        for (int waited = 0; host.computeOnServer(server -> RiverElder.elder() == null); waited++) {
            isTrue(waited < LONGEST, "老人没来");
            context.waitTick();
        }
        host.runCommand("tp @a 5.5 " + FLOOR + " 66.5 150 5");
        context.getInput().lookAt(150, 5);
        var views = List.of(new Camera(-7.5, FLOOR + 2.4, 60.5, -105, 12), new Camera(0.5, FLOOR + 3.2, 68.5, 180, 14));
        int shot = 0;
        while (host.computeOnServer(server -> RiverElder.playing())) {
            isTrue(shot < LONGEST, "这一场没收完");
            film(context, "river_elder", 1, shot++, views);
        }
        film(context, "river_elder", 20, shot, views);
    }

    private static void film(ClientGameTestContext context, String take, int ticks, int from, List<Camera> views)
            throws IOException {
        var directory = Files.createDirectories(FRAMES.resolve(take));
        var names = List.of("side", "front");
        for (int tick = from; tick < from + ticks; tick++) {
            context.waitTick();
            int frame = tick;
            context.runOnClient(client -> {
                for (int view = 0; view < views.size(); view++) {
                    camera = views.get(view);
                    ClientFrames.capture(client, directory.resolve(String.format(Locale.ROOT, "%s-%04d.png",
                            names.get(view), frame)), WIDTH, HEIGHT);
                }
            });
        }
    }
}
