package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import dev.kizuna.meridian.story.fabric.client.SkinnedActorRenderer;
import dev.kizuna.playeranimation.client.MobAnimationRegistry;
import dev.kizuna.playeranimation.client.PlayerAnimationClient;
import dev.kizuna.playeranimation.client.PlayerPlayback;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 剧情人物专属皮肤的真客户端录像：八人一排（村民、卫道士、流浪商人都有），排尾一个没穿皮肤的村民和一个流浪商人作对照。
 * 先远景正、背各一段，再沿排横移近拍正面和背面；贺灯草和对照村民各放一招，姜照砚走一段；最后撤掉贺灯草的皮肤，
 * 看他回到村民原样。帧存到 ../npc-skin-frames/&lt;段&gt;/，frames.tsv 记每帧世界刻、各演员的渲染器、PA 几何和在播片段。
 */
public final class NpcSkinRecording implements FabricClientGameTest {
    private static final String SCENE = "npc-skins";
    private static final Path FRAMES = Path.of(System.getProperty("meridian.story.frames", "../npc-skin-frames"));
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int GROUND_Y = 65;
    private static final int SETTLE = 40;
    private static final int CAMERA_FOV = 50;
    // tp 摆的是脚，旁观者的眼睛在脚上方 1.62 格；机位写的是眼睛的位置。
    private static final double EYE_HEIGHT = 1.62;
    private static final double SPACING = 2;
    private static final double ROW_Z = 0.5;
    private static final double LOOK_Y = 65.9;
    private static final double EYE_Y = 66.6;
    // 远景离排 13 格，十个人都进画面；近拍离排 4.5 格，一次看到三四个人，每刻横移 0.1 格。
    private static final double WIDE_DISTANCE = 13;
    private static final double WIDE_EYE_Y = 67.6;
    private static final int WIDE_TICKS = 20;
    private static final double PAN_DISTANCE = 4.5;
    private static final double PAN_STEP = 0.1;
    private static final double PAN_MARGIN = 1.5;
    private static final int TECHNIQUE_TICKS = 80;
    private static final String TECHNIQUE = "yunxi_wind_thrust";
    // 姜照砚出列，沿排前 2.5 格的一条线往东走 10 格，每刻 0.1 格，略慢于村民常速。
    private static final double WALK_Z = 3.0;
    private static final double WALK_STEP = 0.1;
    private static final int WALK_TICKS = 100;
    private static final float FACING_SOUTH = 0;
    private static final float FACING_EAST = -90;
    private static final int UNDRESS_TICKS = 30;
    private static final String TAG = "meridian_story_test.skin.";

    /** 排里的一位：穿哪张皮肤（空串是对照，不穿），用什么实体。 */
    private record Seat(String skin, EntityType<? extends Mob> type) { }

    private static final List<Seat> ROW = List.of(
            new Seat("he_dengcao", EntityTypes.VILLAGER), new Seat("ye_tingjiang", EntityTypes.VILLAGER),
            new Seat("guan_bosheng", EntityTypes.VINDICATOR), new Seat("jiang_zhaoyan", EntityTypes.VILLAGER),
            new Seat("fei_tingchao", EntityTypes.VILLAGER), new Seat("pu_shouyan", EntityTypes.WANDERING_TRADER),
            new Seat("ferry_clerk", EntityTypes.VILLAGER), new Seat("baiwei_master", EntityTypes.VILLAGER),
            new Seat("", EntityTypes.VILLAGER), new Seat("", EntityTypes.WANDERING_TRADER));
    private static final int FIGHTER = 0;
    private static final int WALKER = 3;
    private static final int TALKER = 7;
    private static final int TALK_TICKS = 80;
    private static final int CONTROL = 8;
    private static final int SKINNED = 8;

    /** 机位：眼睛在 (x, y, z)，看向 (atX, atY, atZ)。 */
    private record Shot(double x, double y, double z, double atX, double atY, double atZ) { }

    private interface ShotPlan {
        Shot at(int tick);
    }

    private interface TickAction {
        void at(int tick);
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            prepare(context, world);
            var host = world.getServer();
            List<Integer> ids = line(host);
            look(context, host, wide(ROW_Z + WIDE_DISTANCE));
            checkRenderers(context, ids);
            record(context, host, "wide-front", WIDE_TICKS, ids, tick -> wide(ROW_Z + WIDE_DISTANCE), tick -> { });
            look(context, host, wide(ROW_Z - WIDE_DISTANCE));
            record(context, host, "wide-back", WIDE_TICKS, ids, tick -> wide(ROW_Z - WIDE_DISTANCE), tick -> { });
            pan(context, host, ids, "pan-front", ROW_Z + PAN_DISTANCE);
            pan(context, host, ids, "pan-back", ROW_Z - PAN_DISTANCE);
            techniques(context, host, ids);
            walk(context, host, ids);
            talk(context, host, ids);
            undress(context, host, ids);
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void prepare(ClientGameTestContext context, TestSingleplayerContext world) {
        world.getConnection().waitForChunksRender();
        var host = world.getServer();
        host.runCommand("fill -6 64 -16 28 80 18 air");
        host.runCommand("fill -6 64 -16 28 64 18 grass_block");
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        host.runCommand("gamerule advance_time false");
        // 卫道士是敌对生物，和平难度下一生成就被移走。
        host.runCommand("difficulty normal");
        host.runCommand("gamemode spectator @a");
        context.runOnClient(client -> {
            client.options.fov().set(CAMERA_FOV);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
    }

    private static double seatX(int index) {
        return index * SPACING + 0.5;
    }

    private static double rowCenter() {
        return (seatX(0) + seatX(ROW.size() - 1)) / 2;
    }

    private static Shot wide(double z) {
        return new Shot(rowCenter(), WIDE_EYE_Y, z, rowCenter(), LOOK_Y, ROW_Z);
    }

    private static List<Integer> line(TestServerContext host) {
        // 和剧情仓请人一样：关掉 AI，由剧本摆位置；穿皮肤走正式的 StorySkins.dress。
        return host.computeOnServer(server -> {
            var level = server.overworld();
            var found = new ArrayList<Integer>();
            for (int index = 0; index < ROW.size(); index++) {
                var seat = ROW.get(index);
                Mob mob = seat.type().create(level, EntitySpawnReason.COMMAND);
                mob.snapTo(seatX(index), GROUND_Y, ROW_Z, FACING_SOUTH, 0);
                mob.setYHeadRot(FACING_SOUTH);
                mob.setYBodyRot(FACING_SOUTH);
                mob.setNoAi(true /* noAi */);
                mob.addTag(TAG + index);
                if (!seat.skin().isEmpty()) {
                    StorySkins.dress(mob, seat.skin());
                }
                level.addFreshEntity(mob);
                found.add(mob.getId());
            }
            return found;
        });
    }

    private static void checkRenderers(ClientGameTestContext context, List<Integer> ids) {
        // 穿了皮肤的八人用人形渲染器，PA 都绑到同一份玩家几何；对照两人照旧用原版渲染器和村民几何。
        context.runOnClient(client -> {
            var dispatcher = client.getEntityRenderDispatcher();
            var control = living(client, ids.get(CONTROL));
            var villagerGeometry = MobAnimationRegistry.model(control);
            isTrue(villagerGeometry != null, "对照村民没有 PA 几何");
            var playerGeometry = MobAnimationRegistry.model(living(client, ids.get(FIGHTER)));
            isTrue(playerGeometry != null && playerGeometry.body() != villagerGeometry.body(),
                    "贺灯草没有绑到玩家几何");
            for (int index = 0; index < ROW.size(); index++) {
                var entity = living(client, ids.get(index));
                boolean skinned = index < SKINNED;
                // 按 LivingEntity 取到的渲染器泛型和本渲染器（Mob）对不上，当 Object 判断类型。
                Object renderer = dispatcher.getRenderer(entity);
                isTrue(skinned == (renderer instanceof SkinnedActorRenderer), "%s 的渲染器是 %s", ROW.get(index),
                        renderer.getClass().getSimpleName());
                var geometry = MobAnimationRegistry.model(entity);
                var expected = skinned ? playerGeometry : villagerGeometry;
                isTrue(geometry != null && geometry.body() == expected.body(), "%s 的 PA 几何不对", ROW.get(index));
            }
        });
    }

    private static LivingEntity living(Minecraft client, int id) {
        var entity = client.level.getEntity(id);
        isTrue(entity instanceof LivingEntity, "客户端没有载入实体 %d", id);
        return (LivingEntity) entity;
    }

    private static void pan(ClientGameTestContext context, TestServerContext host, List<Integer> ids, String name,
                            double cameraZ) throws IOException {
        // 正面从西往东拍，背面从东往西拍，画面里都是从排头到排尾。
        boolean front = cameraZ > ROW_Z;
        double start = front ? seatX(0) - PAN_MARGIN : seatX(ROW.size() - 1) + PAN_MARGIN;
        double step = front ? PAN_STEP : -PAN_STEP;
        int ticks = (int) Math.round((seatX(ROW.size() - 1) - seatX(0) + 2 * PAN_MARGIN) / PAN_STEP);
        ShotPlan plan = tick -> {
            double x = start + step * tick;
            return new Shot(x, EYE_Y, cameraZ, x, LOOK_Y, ROW_Z);
        };
        look(context, host, plan.at(0));
        record(context, host, name, ticks, ids, plan, tick -> { });
    }

    private static void techniques(ClientGameTestContext context, TestServerContext host, List<Integer> ids)
            throws IOException {
        // 同一招先在贺灯草（人形）身上放，再在对照村民身上放：前者是玩家骨架加皮肤，后者仍是村民网格。
        for (int index : List.of(FIGHTER, CONTROL)) {
            host.runOnServer(server -> {
                var mob = (Mob) server.overworld().getEntity(ids.get(index));
                mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
            });
            double x = seatX(index);
            Shot shot = new Shot(x + 1.6, EYE_Y, ROW_Z + 3.2, x, LOOK_Y, ROW_Z);
            look(context, host, shot);
            String name = index == FIGHTER ? "technique-skinned" : "technique-control";
            var seen = record(context, host, name, TECHNIQUE_TICKS, List.of(ids.get(index)), tick -> shot, tick -> {
                if (tick == 0) {
                    host.runCommand("kizuna_anim_mob play @e[tag=" + TAG + index + "] " + TECHNIQUE);
                }
            });
            isTrue(seen.contains(TECHNIQUE), "%s 没播到 %s，实播 %s", name, TECHNIQUE, seen);
        }
    }

    private static void walk(ClientGameTestContext context, TestServerContext host, List<Integer> ids)
            throws IOException {
        int walker = ids.get(WALKER);
        double fromX = seatX(1);
        host.runOnServer(server -> place(server.overworld().getEntity(walker), fromX, WALK_Z, FACING_EAST));
        double midX = fromX + WALK_STEP * WALK_TICKS / 2;
        Shot shot = new Shot(midX, EYE_Y, WALK_Z + 6.5, midX, LOOK_Y, WALK_Z);
        look(context, host, shot);
        var seen = record(context, host, "walk", WALK_TICKS, List.of(walker), tick -> shot, tick -> host.runOnServer(
                server -> place(server.overworld().getEntity(walker), fromX + WALK_STEP * (tick + 1), WALK_Z,
                        FACING_EAST)));
        isTrue(seen.contains("walk"), "姜照砚走动时自动层没播 walk，实播 %s", seen);
        isTrue(seen.stream().noneMatch(clip -> clip.endsWith("_robed")), "穿皮肤的村民播了袍子版剪辑：%s", seen);
    }

    private static void talk(ClientGameTestContext context, TestServerContext host, List<Integer> ids)
            throws IOException {
        // 穿皮肤的村民（白苇馆主）摆叉腰，搭话时一次性的交谈打断；玩家骨架标签让他播玩家版而不是 _robed。
        int speaker = ids.get(TALKER);
        host.runOnServer(server -> StoryPoses.pose(server.overworld().getEntity(speaker), StoryPoses.AKIMBO));
        double x = seatX(TALKER);
        Shot shot = new Shot(x + 1.6, EYE_Y, ROW_Z + 3.2, x, LOOK_Y, ROW_Z);
        look(context, host, shot);
        var seen = record(context, host, "talk", TALK_TICKS, List.of(speaker), tick -> shot, tick -> {
            if (tick == TALK_TICKS / 4) {
                host.runOnServer(server -> StoryPoses.talk(server.overworld().getEntity(speaker)));
            }
        });
        isTrue(seen.stream().noneMatch(clip -> clip.endsWith("_robed")), "穿皮肤的村民说话播了袍子版剪辑：%s", seen);
        isTrue(!seen.isEmpty(), "白苇馆主没播任何剪辑");
    }

    private static void place(Entity entity, double x, double z, float yaw) {
        var mob = (Mob) entity;
        mob.snapTo(x, GROUND_Y, z, yaw, 0);
        mob.setYHeadRot(yaw);
        mob.setYBodyRot(yaw);
    }

    private static void undress(ClientGameTestContext context, TestServerContext host, List<Integer> ids)
            throws IOException {
        // 撤掉贺灯草的皮肤：渲染器换回村民的，PA 也解绑回村民几何。
        int fighter = ids.get(FIGHTER);
        host.runOnServer(server -> ((Mob) server.overworld().getEntity(fighter)).removeAttached(StorySkins.SKIN));
        double x = seatX(FIGHTER);
        Shot shot = new Shot(x + 1.6, EYE_Y, ROW_Z + 3.2, x, LOOK_Y, ROW_Z);
        look(context, host, shot);
        record(context, host, "undressed", UNDRESS_TICKS, List.of(fighter), tick -> shot, tick -> { });
        context.runOnClient(client -> {
            var entity = living(client, fighter);
            Object renderer = client.getEntityRenderDispatcher().getRenderer(entity);
            isTrue(!(renderer instanceof SkinnedActorRenderer), "撤了皮肤还是人形渲染器");
            var control = MobAnimationRegistry.model(living(client, ids.get(CONTROL)));
            isTrue(MobAnimationRegistry.model(entity).body() == control.body(), "撤了皮肤 PA 还绑着玩家几何");
        });
    }

    private static void look(ClientGameTestContext context, TestServerContext host, Shot shot) {
        teleport(host, shot);
        context.waitTicks(SETTLE);
    }

    private static void teleport(TestServerContext host, Shot shot) {
        double dx = shot.atX() - shot.x();
        double dy = shot.atY() - shot.y();
        double dz = shot.atZ() - shot.z();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        host.runCommand(String.format(Locale.ROOT, "tp @a %.3f %.3f %.3f %.2f %.2f",
                shot.x(), shot.y() - EYE_HEIGHT, shot.z(), yaw, pitch));
    }

    private static Set<String> record(ClientGameTestContext context, TestServerContext host, String name, int ticks,
                                      List<Integer> actors, ShotPlan plan, TickAction action) throws IOException {
        var directory = Files.createDirectories(FRAMES.resolve(name));
        var rows = new ArrayList<String>();
        var seen = new TreeSet<String>();
        long previous = -1;
        for (int tick = 0; tick < ticks; tick++) {
            teleport(host, plan.at(tick));
            action.at(tick);
            context.waitTick();
            long now = host.computeOnServer(server -> server.overworld().getGameTime());
            isTrue(previous < 0 || now == previous + 1, "相邻两帧不是相隔 1 刻：%d → %d", previous, now);
            previous = now;
            var path = directory.resolve(String.format(Locale.ROOT, "frame-%04d.png", rows.size()));
            String state = context.computeOnClient(client -> sample(client, path, actors, seen));
            rows.add(rows.size() + "\t" + now + "\t" + state);
        }
        var table = "frame\tworld_tick\tentity:renderer:clip@seconds/weight\n" + String.join("\n", rows) + "\n";
        Files.writeString(directory.resolve("frames.tsv"), table);
        return seen;
    }

    private static String sample(Minecraft client, Path path, List<Integer> actors, Set<String> seen) {
        // 与渲染同一时刻读渲染器和 PA 的显式、自动两层片段。
        ClientFrames.capture(client, path, WIDTH, HEIGHT);
        var cells = new ArrayList<String>();
        double now = PlayerPlayback.now(1);
        for (int id : actors) {
            var entity = client.level.getEntity(id);
            if (entity == null) {
                cells.add(id + ":gone");
                continue;
            }
            var renderer = client.getEntityRenderDispatcher().getRenderer(entity).getClass().getSimpleName();
            var clips = new ArrayList<String>();
            for (var playback : Arrays.asList(PlayerAnimationClient.PLAYBACK.entity(id),
                    PlayerAnimationClient.PLAYBACK.automaticEntity(id))) {
                if (playback == null) {
                    continue;
                }
                for (var clip : playback.active(now)) {
                    seen.add(clip.entry().id());
                    clips.add(String.format(Locale.ROOT, "%s@%.3f/%.3f", clip.entry().id(), clip.time(),
                            clip.weight()));
                }
            }
            cells.add(id + ":" + renderer + ":" + String.join(",", clips));
        }
        return String.join(" ", cells);
    }
}
