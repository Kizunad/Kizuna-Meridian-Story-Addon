package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import dev.kizuna.meridian.story.fabric.client.SkinnedActorRenderer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 皮肤实拍：StorySkins.CHARACTERS 全量一排，远景正面、背面各一张；每 14 人一组近景正、背各一张；每 7 人一张脸部特写；
 * 再拍两张侧面近景看外层（费听潮的袍摆、镖头的帽檐），查错位、漏透明和两层闪烁。
 * 截图存 ../npc-skins2-shots/，断言每人都换成了人形渲染器。
 */
public final class NpcSkins2Recording implements FabricClientGameTest {
    private static final String SCENE = "npc-skins2";
    private static final Path SHOTS = Path.of("../npc-skins2-shots");
    private static final int WIDTH = 1920;
    private static final int HEIGHT = 1080;
    private static final int GROUND_Y = 65;
    private static final int SETTLE = 40;
    private static final int CAMERA_FOV = 50;
    private static final double EYE_HEIGHT = 1.62;
    private static final double SPACING = 1.25;
    private static final double ROW_Z = 0.5;
    private static final double LOOK_Y = 65.95;
    private static final double WIDE_DISTANCE = 22;
    private static final double HALF_DISTANCE = 11;
    private static final double FACE_DISTANCE = 6.5;
    private static final float FACING_SOUTH = 0;
    private static final String TAG = "meridian_story_test.skin2.";
    /** 实体类型轮着用：村民、卫道士、流浪商人都得换成人形。 */
    private static final List<EntityType<? extends Mob>> TYPES = List.of(EntityTypes.VILLAGER,
            EntityTypes.VINDICATOR, EntityTypes.WANDERING_TRADER);

    private record Shot(double x, double y, double z, double atX, double atY, double atZ) { }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            int reach = (int) Math.ceil(StorySkins.CHARACTERS.size() * SPACING) + 12;
            for (int x = -6; x < reach; x += 20) {
                int to = Math.min(x + 19, reach);
                host.runCommand(String.format("fill %d 64 -30 %d 84 30 air", x, to));
                host.runCommand(String.format("fill %d 64 -30 %d 64 30 grass_block", x, to));
            }
            host.runCommand("time set noon");
            host.runCommand("weather clear");
            host.runCommand("gamerule advance_time false");
            host.runCommand("difficulty normal");
            host.runCommand("gamemode spectator @a");
            context.runOnClient(client -> {
                client.options.fov().set(CAMERA_FOV);
                if (!client.gui.hud.isHidden()) {
                    client.gui.hud.toggle();
                }
            });
            List<String> people = StorySkins.CHARACTERS;
            List<Integer> ids = line(host, people);
            Files.createDirectories(SHOTS);
            double center = (seatX(0) + seatX(people.size() - 1)) / 2;
            double wide = Math.max(WIDE_DISTANCE, (seatX(people.size() - 1) - seatX(0)) * 0.7);
            shoot(context, host, "row-front", new Shot(center, 68.2, ROW_Z + wide, center, LOOK_Y, ROW_Z));
            checkRenderers(context, ids, people);
            shoot(context, host, "row-back", new Shot(center, 68.2, ROW_Z - wide, center, LOOK_Y, ROW_Z));
            // 每 14 人一组：近景正、背各一张；每 7 人一张脸部特写（看脸是不是各是各的）。
            int group = 14;
            for (int from = 0, number = 1; from < people.size(); from += group, number++) {
                int to = Math.min(from + group, people.size()) - 1;
                double at = (seatX(from) + seatX(to)) / 2;
                shoot(context, host, "group" + number + "-front", new Shot(at, 67, ROW_Z + HALF_DISTANCE, at, LOOK_Y, ROW_Z));
                shoot(context, host, "group" + number + "-back", new Shot(at, 67, ROW_Z - HALF_DISTANCE, at, LOOK_Y, ROW_Z));
            }
            for (int from = 0, number = 1; from < people.size(); from += 7, number++) {
                int to = Math.min(from + 7, people.size()) - 1;
                double at = (seatX(from) + seatX(to)) / 2;
                shoot(context, host, "faces" + number, new Shot(at, 66.8, ROW_Z + FACE_DISTANCE, at, 66.7, ROW_Z));
            }
            // 侧面近景：把人请出排，单独站开，从正侧面和斜后方各拍一张。
            for (String who : List.of("fei_tingchao", "escort_chief")) {
                int index = people.indexOf(who);
                double x = seatX(index);
                double z = ROW_Z + 6;
                host.runOnServer(server -> {
                    var mob = (Mob) server.overworld().getEntity(ids.get(index));
                    mob.snapTo(x, GROUND_Y, z, FACING_SOUTH, 0);
                    mob.setYHeadRot(FACING_SOUTH);
                    mob.setYBodyRot(FACING_SOUTH);
                });
                shoot(context, host, "side-" + who, new Shot(x + 2.6, 66.3, z, x, LOOK_Y, z));
                shoot(context, host, "side-back-" + who, new Shot(x + 1.9, 66.6, z - 1.9, x, LOOK_Y, z));
            }
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static double seatX(int index) {
        return index * SPACING + 0.5;
    }

    private static List<Integer> line(TestServerContext host, List<String> people) {
        return host.computeOnServer(server -> {
            var level = server.overworld();
            var found = new ArrayList<Integer>();
            for (int index = 0; index < people.size(); index++) {
                Mob mob = TYPES.get(index % TYPES.size()).create(level, EntitySpawnReason.COMMAND);
                mob.snapTo(seatX(index), GROUND_Y, ROW_Z, FACING_SOUTH, 0);
                mob.setYHeadRot(FACING_SOUTH);
                mob.setYBodyRot(FACING_SOUTH);
                mob.setNoAi(true /* noAi */);
                mob.addTag(TAG + index);
                StorySkins.dress(mob, people.get(index));
                level.addFreshEntity(mob);
                found.add(mob.getId());
            }
            return found;
        });
    }

    private static void checkRenderers(ClientGameTestContext context, List<Integer> ids, List<String> people) {
        context.runOnClient(client -> {
            for (int index = 0; index < ids.size(); index++) {
                var entity = client.level.getEntity(ids.get(index));
                isTrue(entity instanceof LivingEntity, "客户端没有载入 %s", people.get(index));
                Object renderer = client.getEntityRenderDispatcher().getRenderer(entity);
                isTrue(renderer instanceof SkinnedActorRenderer, "%s 的渲染器是 %s", people.get(index),
                        renderer.getClass().getSimpleName());
            }
        });
    }

    private static void shoot(ClientGameTestContext context, TestServerContext host, String name, Shot shot) {
        double dx = shot.atX() - shot.x();
        double dy = shot.atY() - shot.y();
        double dz = shot.atZ() - shot.z();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        host.runCommand(String.format(Locale.ROOT, "tp @a %.3f %.3f %.3f %.2f %.2f",
                shot.x(), shot.y() - EYE_HEIGHT, shot.z(), yaw, pitch));
        context.waitTicks(SETTLE);
        context.runOnClient(client -> ClientFrames.capture(client, SHOTS.resolve(name + ".png"), WIDTH, HEIGHT));
    }
}
