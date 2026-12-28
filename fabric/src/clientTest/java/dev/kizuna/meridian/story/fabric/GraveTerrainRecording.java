package dev.kizuna.meridian.story.fabric;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

import static org.apache.commons.lang3.Validate.isTrue;

/** 真实地形实拍：挑出生点在热带草原、旁有沙漠和草原丘陵的种子新建世界，等祖冢在正式选址下建成后截图。 */
public final class GraveTerrainRecording implements FabricClientGameTest {
    static final String SCENE = "grave-terrain";
    private static final int SEEDS = 1500;
    private static final int RING = 192;
    private static final int STEP = 32;
    private static final int PROBE_Y = 80;
    // 新冢选址逐轮放宽削填上限（8、12、16、20 格），每轮 16 块、一块一步（20 刻），真实地形可能要量到第四轮。
    private static final int BUILD_TIMEOUT = 7200;
    private static final int SETTLE = 60;
    private static final int RELIEF = 40;
    private static final int NORTH = 180;
    private static final int EAST = -90;

    private record View(String name, int dx, int dy, int dz, int yaw, int pitch) { }

    private static final View[] VIEWS = {
            // 新冢墓碑朝西：远景从西边高处看整座山，墓前从碑西八格看碑和蜡烛，侧景从南边看山体接地。
            new View("aerial", -46, 30, 0, EAST, 30),
            new View("entrance", -8, 2, 0, EAST, 8),
            new View("flank", 0, 18, 40, NORTH, 22)
    };

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        long seed = savannaSeed();
        try (var world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(settings -> settings.setSeed(Long.toString(seed))).create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            host.runCommand("gamerule spawn_monsters false");
            host.runCommand("time set noon");
            host.runCommand("weather clear");
            int ticks = 0;
            boolean built = false;
            while (!built && ticks < BUILD_TIMEOUT) {
                built = host.computeOnServer(GraveTerrainRecording::advance);
                context.waitTick();
                ticks++;
            }
            isTrue(built, "真实地形 %d 刻内没有建成祖冢，种子 %d", BUILD_TIMEOUT, seed);
            var report = host.computeOnServer(server -> report(server, seed));
            Files.writeString(Path.of("grave-terrain.txt"), report + "建成用刻 " + ticks + "\n");
            shoot(context, world);
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static boolean advance(MinecraftServer server) {
        var level = server.overworld();
        var site = GraveSite.get(level);
        site.advance(level);
        return site.anchor().isPresent();
    }

    private static String report(MinecraftServer server, long seed) {
        // 记下冢址所在群系、周围地形起伏和路引文字，证明不是平地。
        var level = server.overworld();
        var site = GraveSite.get(level);
        var stone = site.anchor().orElseThrow();
        var biome = level.getBiome(stone).unwrapKey().map(key -> key.identifier().toString()).orElse("?");
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        for (int dx = -RELIEF; dx <= RELIEF; dx += 2) {
            for (int dz = -RELIEF; dz <= RELIEF; dz += 2) {
                var column = stone.offset(dx, 0, dz);
                level.getChunkAt(column);
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column.getX(), column.getZ());
                low = Math.min(low, y);
                high = Math.max(high, y);
            }
        }
        var spawn = level.getRespawnData().globalPos().pos();
        return "种子 " + seed + "\n出生点 " + spawn.toShortString() + "\n碑心 " + stone.toShortString()
                + "\n距出生点 " + (int) Math.sqrt(stone.distSqr(spawn)) + " 格\n碑心群系 " + biome
                + "\n碑心周围 ±" + RELIEF + " 格地表高差 " + (high - low) + "（y " + low + "–" + high + "）"
                + "\n路引 " + GraveItems.directions(site, server.getPlayerList().getPlayers().getFirst()).getString() + "\n";
    }

    private static void shoot(ClientGameTestContext context, TestSingleplayerContext world) {
        var host = world.getServer();
        var stone = host.computeOnServer(server -> GraveSite.get(server.overworld()).anchor().orElseThrow());
        host.runCommand("gamemode spectator @a");
        context.runOnClient(client -> {
            client.gui.setScreen(null);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
        for (var view : VIEWS) {
            var eye = stone.offset(view.dx(), view.dy(), view.dz());
            host.runCommand("tp @a " + eye.getX() + " " + eye.getY() + " " + eye.getZ() + " " + view.yaw() + " "
                    + view.pitch());
            context.waitTicks(SETTLE);
            world.getConnection().waitForChunksRender();
            context.takeScreenshot("grave-terrain-" + view.name());
        }
    }

    private static long savannaSeed() {
        // 只算噪声不建世界：出生点群系是热带草原，周围 192 格内既有沙漠又有草原丘陵。
        var registries = VanillaRegistries.createLookup();
        var parameters = registries.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
        var biomes = MultiNoiseBiomeSource.createFromPreset(parameters);
        for (long seed = 1; seed <= SEEDS; seed++) {
            var random = RandomState.create(registries, NoiseGeneratorSettings.OVERWORLD, seed);
            var spawn = random.sampler().findSpawnPosition();
            Map<String, Integer> counts = new TreeMap<>();
            for (int dx = -RING; dx <= RING; dx += STEP) {
                for (int dz = -RING; dz <= RING; dz += STEP) {
                    counts.merge(biome(biomes, random, spawn.offset(dx, 0, dz)), 1, Integer::sum);
                }
            }
            boolean savanna = biome(biomes, random, spawn).contains("savanna");
            boolean hills = counts.containsKey("savanna_plateau") || counts.containsKey("windswept_savanna");
            if (savanna && hills && counts.containsKey("desert")) {
                System.out.println("[grave-terrain] 种子 " + seed + " 出生点 " + spawn.toShortString() + " " + counts);
                return seed;
            }
        }
        throw new IllegalStateException("前 " + SEEDS + " 个种子里没有草原接沙漠的出生点");
    }

    private static String biome(MultiNoiseBiomeSource biomes, RandomState random, BlockPos pos) {
        var holder = biomes.getNoiseBiome(QuartPos.fromBlock(pos.getX()), QuartPos.fromBlock(PROBE_Y),
                QuartPos.fromBlock(pos.getZ()), random.sampler());
        return holder.unwrapKey().map(key -> key.identifier().getPath()).orElse("?");
    }
}
