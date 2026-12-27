package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import dev.kizuna.playeranimation.client.PlayerAnimationClient;
import dev.kizuna.playeranimation.client.PlayerPlayback;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 剧情 NPC 新剪辑的真客户端近景：一个穿专属皮肤的人，按拍摄单一段接一段播，斜前方和侧面各拍一遍，一刻一帧。
 * 场景名 {@code npc-acts-<批>}：从这一批起，照 {@link #SETS} 的顺序往后全录，一次起动录完；某批没播到不拦后面的，最后一起报。
 * 帧在 {@code <帧目录>/<人物>-<机位>/}，frames.tsv 记每帧在播的片段。
 * 手里拿的原版物品是替身，只为看清东西什么时候在手上；正式图标归接线的窗口。
 */
public final class NpcActsRecording implements FabricClientGameTest {
    private static final String SCENE = "npc-acts-";
    private static final Path FRAMES = Path.of(System.getProperty("meridian.story.frames", "../npc-acts-frames"));
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int GROUND_Y = 65;
    private static final int SETTLE = 40;
    private static final int CAMERA_FOV = 50;
    private static final double EYE_HEIGHT = 1.62;
    /** 离人这么远，一人高占画面六成半以上。 */
    private static final double DISTANCE = 2.9;
    private static final double EYE_Y = 66.35;
    private static final double LOOK_Y = 65.95;
    private static final double AT = 0.5;
    private static final String TAG = "meridian_story_test.act";
    private static final String CALM = "calm_hands_down";
    private static final String GIVE_COPY = "gesture_guan_give_copy";
    /** 左手平放的书：右手要抹得到封面，原版缺省摆法会竖在掌外。 */
    private static final Identifier FLAT_BOOK =
            Identifier.fromNamespaceAndPath("meridian_story_client_test", "flat_book");
    private static final int CALM_TICKS = 10;
    /** 换段后过这么多刻停掉上一段：一次性剪辑播完停在末帧，不停就一直盖着后面的循环。 */
    private static final int RELEASE_TICKS = 5;
    /** 从这一刻起上一段应当已经淡完。 */
    private static final int CLEAR_TICKS = 9;

    /** 一段：片段、播多少刻、是否循环，主手拿什么、起止刻（起止都是 0 就是空手），左手拿什么、起止刻。 */
    private record Beat(String clip, int ticks, boolean loop, Item held, int from, int to, Item left, int leftFrom,
            int leftTo) {
        Beat(String clip, int ticks, boolean loop, Item held, int from, int to, Item left) {
            this(clip, ticks, loop, held, from, to, left, 0, ticks);
        }

        Beat(String clip, int ticks, boolean loop, int paperFrom, int paperTo) {
            this(clip, ticks, loop, Items.PAPER, paperFrom, paperTo, Items.AIR);
        }

        Beat(String clip, int ticks) {
            this(clip, ticks, false, 0, 0);
        }

        Beat(String clip, int ticks, Item held, int from, int to) {
            this(clip, ticks, false, held, from, to, Items.AIR);
        }

        /** 同一段的村民袍子版。 */
        Beat robed() {
            return new Beat(clip + "_robed", ticks, loop, held, from, to, left, leftFrom, leftTo);
        }
    }

    /** 皮肤为空：不换皮肤的原版村民，播袍子版。 */
    private record Take(String name, String skin, List<Beat> beats) { }

    private record Batch(String name, List<Take> takes) { }

    private static final Beat REST = new Beat(CALM, CALM_TICKS, true, 0, 0);
    private static final String AGGRIEVED = "idle_fame_aggrieved";
    private static final Beat HOLD = new Beat(AGGRIEVED, 10, true, 0, 0);
    private static final List<Beat> ONLOOK = List.of(REST,
            new Beat("idle_onlook_crane_enter", 16), new Beat("idle_onlook_crane", 128, true, 0, 0),
            new Beat("idle_onlook_crane_exit", 14), REST,
            new Beat("idle_onlook_tense_enter", 14), new Beat("idle_onlook_tense", 112, true, 0, 0),
            new Beat("idle_onlook_tense_exit", 14), REST,
            new Beat("gesture_onlook_clap", 48), REST, new Beat("gesture_onlook_hail", 44), REST,
            new Beat("gesture_onlook_approve", 60), REST, new Beat("gesture_onlook_flinch", 44), REST,
            new Beat("gesture_onlook_shield", 48), REST, new Beat("gesture_onlook_point", 60), REST,
            new Beat("gesture_onlook_lean", 60), REST, new Beat("gesture_onlook_groan", 52), REST,
            new Beat("gesture_onlook_mimic", 64), REST);
    private static final List<Batch> SETS = List.of(new Batch("baiwei", List.of(
            new Take("guan", "guan_bosheng", List.of(REST, new Beat("gesture_guan_accept_card", 70, false, 12, 54), REST,
                    new Beat("gesture_guan_decline_card", 40), REST, new Beat("idle_guan_watch_enter", 16),
                    new Beat("idle_guan_watch", 160, true, 0, 0), new Beat("gesture_guan_approve", 30), REST,
                    new Beat("idle_guan_watch_enter", 16), new Beat("idle_guan_watch", 80, true, 0, 0),
                    new Beat("idle_guan_watch_exit", 14), REST)),
            new Take("pupil", "scholar", List.of(REST, new Beat("pupil_present_card", 40, false, 0, 27), REST,
                    new Beat("pupil_bow_master", 70), REST)))),
            // 苦主自己的皮肤还在做，先借群演池的老农穿。
            new Batch("renown", List.of(new Take("aggrieved", "old_farmer", List.of(REST,
                    new Beat("idle_fame_aggrieved_enter", 16), new Beat(AGGRIEVED, 140, true, 0, 0),
                    new Beat("gesture_fame_aggrieved_arrive", 60), HOLD, new Beat("gesture_fame_aggrieved_talk", 52),
                    HOLD, new Beat("gesture_fame_aggrieved_take", 76, false, 12, 36), HOLD,
                    new Beat("gesture_fame_aggrieved_relent", 60), new Beat(AGGRIEVED, 30, true, 0, 0),
                    new Beat("idle_fame_aggrieved_exit", 14), REST, new Beat("idle_fame_aggrieved_enter", 16), HOLD,
                    new Beat("gesture_fame_aggrieved_driven", 60))))),
            // 执事的皮肤也还没有，先借书生的。
            new Batch("baiwei2", List.of(
            new Take("guan2", "guan_bosheng", List.of(REST, new Beat("gesture_guan_correct_wrist", 45), REST,
                    new Beat("gesture_guan_correct_stance", 45), REST, new Beat("gesture_guan_receive_blade", 25), REST,
                    new Beat("gesture_guan_slow_palm", 35), REST,
                    new Beat(GIVE_COPY, 60, false, Items.BOOK, 16, 20, Items.BOOK, 20, 49), REST,
                    new Beat("gesture_guan_hang_plate", 70, Items.PAPER, 0, 26), REST,
                    new Beat("gesture_guan_farewell_pupil", 50), REST)),
            new Take("pupil2", "scholar", List.of(REST, new Beat("pupil_offer_incense", 100, Items.STICK, 0, 74),
                    REST)),
            new Take("steward", "scholar", List.of(REST, new Beat("gesture_steward_address", 50), REST,
                    new Beat("gesture_steward_note", 45, false, Items.FEATHER, 0, 45, Items.BOOK), REST,
                    new Beat("gesture_steward_doubt", 45, false, Items.AIR, 0, 0, Items.BOOK), REST)))),
            new Batch("arena", List.of(new Take("onlook", "old_farmer", ONLOOK),
                    new Take("onlook_robed", null, ONLOOK.stream().map(Beat::robed).toList()))));

    private enum Angle {
        FRONT(35), SIDE(90);

        private final double degrees;

        Angle(double degrees) {
            this.degrees = degrees;
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        String scene = System.getProperty("meridian.story.scene", "");
        if (!scene.startsWith(SCENE)) {
            return;
        }
        var names = SETS.stream().map(Batch::name).toList();
        int first = names.indexOf(scene.substring(SCENE.length()));
        isTrue(first >= 0, "没有这一批：%s", scene);
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            prepare(context, host);
            var missing = new ArrayList<String>();
            for (var batch : SETS.subList(first, SETS.size())) {
                for (var take : batch.takes()) {
                    for (var angle : Angle.values()) {
                        missing.addAll(film(context, host, take, angle));
                    }
                }
            }
            isTrue(missing.isEmpty(), "没播到或被盖住：%s", missing);
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void prepare(ClientGameTestContext context, TestServerContext host) {
        host.runCommand("fill -8 64 -8 8 80 8 air");
        host.runCommand("fill -8 64 -8 8 64 8 grass_block");
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        host.runCommand("gamerule advance_time false");
        host.runCommand("gamerule spawn_mobs false");
        host.runCommand("gamemode spectator @a");
        context.runOnClient(client -> {
            client.options.fov().set(CAMERA_FOV);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
    }

    /** 录一遍，返回没播到的片段。 */
    private static List<String> film(ClientGameTestContext context, TestServerContext host, Take take, Angle angle)
            throws IOException {
        int id = host.computeOnServer(server -> {
            var level = server.overworld();
            Mob mob = EntityTypes.VILLAGER.create(level, EntitySpawnReason.COMMAND);
            mob.snapTo(AT, GROUND_Y, AT, 0, 0);
            mob.setYHeadRot(0);
            mob.setYBodyRot(0);
            mob.setNoAi(true /* noAi */);
            // PA-Mobs 的平和待机见到攻击姿态就让位，不往拍摄单里插背手、叉腰。
            mob.setAggressive(true /* aggressive */);
            mob.addTag(TAG);
            if (take.skin() != null) {
                StorySkins.dress(mob, take.skin());
            }
            level.addFreshEntity(mob);
            return mob.getId();
        });
        aim(host, angle);
        context.waitTicks(SETTLE);
        var directory = Files.createDirectories(FRAMES.resolve(
                take.name() + "-" + angle.name().toLowerCase(Locale.ROOT)));
        // 上一轮更长的录像会留下尾巴，混进这一轮。
        try (var stale = Files.list(directory)) {
            for (Path old : stale.toList()) {
                Files.delete(old);
            }
        }
        var rows = new ArrayList<String>();
        var seen = new TreeSet<String>();
        var covered = new TreeSet<String>();
        String previous = null;
        for (var beat : take.beats()) {
            host.runCommand("kizuna_anim_mob play @e[tag=" + TAG + "] " + beat.clip() + (beat.loop() ? " true" : ""));
            hold(host, id, EquipmentSlot.OFFHAND, Items.AIR);
            hold(host, id, EquipmentSlot.MAINHAND, Items.AIR);
            for (int tick = 0; tick < beat.ticks(); tick++) {
                if (beat.to() > 0 && (tick == beat.from() || tick == beat.to())) {
                    hold(host, id, EquipmentSlot.MAINHAND, tick == beat.from() ? beat.held() : Items.AIR);
                }
                if (tick == beat.leftFrom() || tick == beat.leftTo()) {
                    hold(host, id, EquipmentSlot.OFFHAND, tick == beat.leftFrom() ? beat.left() : Items.AIR);
                    if (tick == beat.leftFrom() && beat.clip().equals(GIVE_COPY)) {
                        layFlat(host, id);
                    }
                }
                String ended = previous;
                boolean changed = ended != null && !ended.equals(beat.clip());
                if (changed && tick == RELEASE_TICKS) {
                    host.runOnServer(server -> MobAnimationServer.stop((Mob) server.overworld().getEntity(id), ended));
                }
                context.waitTick();
                var path = directory.resolve(String.format(Locale.ROOT, "frame-%05d.png", rows.size()));
                String state = context.computeOnClient(client -> sample(client, path, id, seen));
                rows.add(rows.size() + "\t" + beat.clip() + "\t" + tick + "\t" + state);
                if (changed && tick >= CLEAR_TICKS && ("," + state).contains("," + ended + "@")) {
                    covered.add(beat.clip() + "（" + ended + " 没停掉）");
                }
            }
            previous = beat.clip();
        }
        Files.writeString(directory.resolve("frames.tsv"),
                "frame\tbeat\ttick\tclip@seconds/weight\n" + String.join("\n", rows) + "\n");
        host.runOnServer(server -> server.overworld().getEntity(id).discard());
        var problems = new ArrayList<>(take.beats().stream().map(Beat::clip).filter(clip -> !seen.contains(clip))
                .distinct().toList());
        problems.addAll(covered);
        return problems.stream().map(clip -> take.name() + "/" + angle + "/" + clip).toList();
    }

    private static void hold(TestServerContext host, int id, EquipmentSlot slot, Item item) {
        host.runOnServer(server -> ((Mob) server.overworld().getEntity(id)).setItemSlot(slot, new ItemStack(item)));
    }

    private static void layFlat(TestServerContext host, int id) {
        host.runOnServer(server -> ((Mob) server.overworld().getEntity(id)).getOffhandItem()
                .set(DataComponents.ITEM_MODEL, FLAT_BOOK));
    }

    private static void aim(TestServerContext host, Angle angle) {
        // 人面朝南（+Z）；角度从正前方往他的左手边量。
        double turn = Math.toRadians(angle.degrees);
        double dx = Math.sin(turn) * DISTANCE;
        double dz = Math.cos(turn) * DISTANCE;
        float yaw = (float) Math.toDegrees(Math.atan2(dx, -dz));
        float pitch = (float) Math.toDegrees(Math.atan2(EYE_Y - LOOK_Y, DISTANCE));
        host.runCommand(String.format(Locale.ROOT, "tp @a %.3f %.3f %.3f %.2f %.2f", AT + dx, EYE_Y - EYE_HEIGHT,
                AT + dz, yaw, pitch));
    }

    private static String sample(Minecraft client, Path path, int id, TreeSet<String> seen) {
        // 与渲染同一时刻读 PA 的显式、自动两层片段。
        ClientFrames.capture(client, path, WIDTH, HEIGHT);
        var clips = new ArrayList<String>();
        double now = PlayerPlayback.now(1);
        for (var playback : Arrays.asList(PlayerAnimationClient.PLAYBACK.entity(id),
                PlayerAnimationClient.PLAYBACK.automaticEntity(id))) {
            if (playback == null) {
                continue;
            }
            for (var clip : playback.active(now)) {
                seen.add(clip.entry().id());
                clips.add(String.format(Locale.ROOT, "%s@%.3f/%.3f", clip.entry().id(), clip.time(), clip.weight()));
            }
        }
        return String.join(",", clips);
    }
}
