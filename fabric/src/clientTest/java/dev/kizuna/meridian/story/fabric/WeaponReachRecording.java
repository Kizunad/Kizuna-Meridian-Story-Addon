package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.world.TechniqueAimAssist;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 兵器长度与辅助瞄准的真客户端录像，每段一刺追风直刺（出手距离 2.9 米、扇形 24°），拿铁剑（长 1.0 米）：
 * 一、木人在正前方 3.7 米，出手距离够不着、加上剑长够得着，关着辅助瞄准，刺中；
 * 二、三、木人在 2.8 米、准星偏 16°（扇形半角 12° 之外、辅助瞄准放宽后的 19.5° 之内），辅助瞄准开着刺中、关着刺空。
 * 逐刻在客户端线程重画一帧存到 ../weapon-reach-frames/&lt;段&gt;/，结果写进 summary.txt；哪一段和预期不符就判失败。
 */
public final class WeaponReachRecording implements FabricClientGameTest {
    private static final String SCENE = "weapon-reach";
    private static final Path FRAMES = Path.of("../weapon-reach-frames");
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int GROUND_Y = 65;
    private static final int SETTLE_TICKS = 30;
    private static final int TAKE_TICKS = 24;
    /** 追风直刺冷却 2 秒，歇满再出下一刺。 */
    private static final int COOLDOWN_TICKS = 50;
    private static final int CAMERA_FOV = 70;
    private static final float VIEW_PITCH = 12;
    private static final float FACING_SOUTH = 0;
    private static final float FACING_NORTH = 180;
    private static final double ORIGIN_X = 0.5;
    private static final double ORIGIN_Z = 0.5;
    private static final double SEARCH_SIZE = 16;
    private static final String WIND_THRUST = "meridian_story:wind_thrust";
    private static final String DUMMY = "meridian_humanoid_dummy:dummy";
    private static final List<Take> TAKES = List.of(
            new Take("far-thrust", 3.7, 0, TechniqueAimAssist.Preference.OFF, Outcome.HIT),
            new Take("assist-on", 2.8, 16, TechniqueAimAssist.Preference.ON, Outcome.HIT),
            new Take("assist-off", 2.8, 16, TechniqueAimAssist.Preference.OFF, Outcome.MISS));

    private enum Outcome { HIT, MISS }

    /** 一段：木人离多远、偏准星几度、辅助瞄准开不开、应当刺中还是刺空。 */
    private record Take(String name, double distance, double degrees, TechniqueAimAssist.Preference preference,
                        Outcome expected) { }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            prepare(context, world);
            var host = world.getServer();
            var lines = new ArrayList<String>();
            boolean allExpected = true;
            for (Take take : TAKES) {
                Outcome outcome = shoot(context, host, take);
                lines.add(take.name() + " 距离 " + take.distance() + " 米 偏 " + take.degrees() + "° 辅助瞄准 "
                        + take.preference() + "：预期 " + take.expected() + "，实际 " + outcome);
                allExpected &= outcome == take.expected();
            }
            Files.createDirectories(FRAMES);
            Files.writeString(FRAMES.resolve("summary.txt"), String.join("\n", lines) + "\n");
            isTrue(allExpected, "有一段和预期不符：%s", lines);
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void prepare(ClientGameTestContext context, TestSingleplayerContext world) {
        world.getConnection().waitForChunksRender();
        var host = world.getServer();
        host.runCommand("fill -8 64 -8 8 80 12 air");
        host.runCommand("fill -8 64 -8 8 64 12 grass_block");
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        host.runCommand("gamerule advance_time false");
        host.runCommand("gamerule spawn_monsters false");
        host.runOnServer(server -> {
            // 和云溪连招实拍一样：真炁、学会追风直刺，主手铁剑。
            ServerPlayer player = player(server);
            player.setGameMode(GameType.SURVIVAL);
            YunxiPracticeBody.practitioner(player);
            TechniqueFabric.service().learn(player.getUUID(), WIND_THRUST);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        });
        context.runOnClient(client -> {
            client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            client.options.fov().set(CAMERA_FOV);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
    }

    private static Outcome shoot(ClientGameTestContext context, TestServerContext host, Take take)
            throws IOException {
        host.runCommand("kill @e[type=" + DUMMY + "]");
        host.runCommand(String.format(Locale.ROOT, "tp @a %.3f %d %.3f %.1f %.1f", ORIGIN_X, GROUND_Y, ORIGIN_Z,
                FACING_SOUTH, VIEW_PITCH));
        Vec3 spot = new Vec3(ORIGIN_X, GROUND_Y, ORIGIN_Z)
                .add(Vec3.directionFromRotation(0, (float) (FACING_SOUTH + take.degrees())).scale(take.distance()));
        host.runCommand(String.format(Locale.ROOT, "summon %s %.3f %d %.3f {Rotation:[%.1ff,0f]}", DUMMY,
                spot.x, GROUND_Y, spot.z, FACING_NORTH));
        host.runOnServer(server -> TechniqueAimAssist.prefer(player(server).getUUID(), take.preference()));
        context.waitTicks(SETTLE_TICKS);
        host.runOnServer(server -> cast(player(server)));
        record(context, host, take.name());
        boolean hit = host.computeOnServer(server -> {
            ServerPlayer player = player(server);
            return dummies(server).stream().anyMatch(dummy -> dummy.getLastHurtByMob() == player);
        });
        context.waitTicks(COOLDOWN_TICKS);
        return hit ? Outcome.HIT : Outcome.MISS;
    }

    private static List<LivingEntity> dummies(MinecraftServer server) {
        var around = AABB.ofSize(new Vec3(ORIGIN_X, GROUND_Y, ORIGIN_Z), SEARCH_SIZE, SEARCH_SIZE, SEARCH_SIZE);
        return server.overworld().getEntitiesOfClass(LivingEntity.class, around,
                entity -> BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString().equals(DUMMY));
    }

    private static void cast(ServerPlayer player) {
        var service = TechniqueFabric.service();
        var body = service.observe(player.getUUID()).orElseThrow().body();
        var request = CastRequest.newBuilder()
                .setBodyId(body.id().value())
                .setTechnique(TechniqueReference.newBuilder().setId(WIND_THRUST).setVersion(1))
                .setCastId(UUID.randomUUID().toString())
                .build();
        var outcome = service.cast(player.getUUID(), request);
        isTrue(outcome.hasBinding(), "追风直刺起手失败：%s", outcome);
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    private static void record(ClientGameTestContext context, TestServerContext host, String name)
            throws IOException {
        // 逐刻一帧：相邻两帧核对是相邻两个世界刻。
        var directory = Files.createDirectories(FRAMES.resolve(name));
        long previous = -1;
        for (int tick = 0; tick < TAKE_TICKS; tick++) {
            context.waitTick();
            long now = host.computeOnServer(server -> server.overworld().getGameTime());
            isTrue(previous < 0 || now == previous + 1, "相邻两帧不是相邻两刻：%d → %d", previous, now);
            previous = now;
            var path = directory.resolve(String.format(Locale.ROOT, "frame-%04d.png", tick));
            context.runOnClient(client -> ClientFrames.capture(client, path, WIDTH, HEIGHT));
        }
    }
}
