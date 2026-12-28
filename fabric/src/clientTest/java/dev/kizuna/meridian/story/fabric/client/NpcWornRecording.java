package dev.kizuna.meridian.story.fabric.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.kizuna.backpack3d.api.NpcEquipment;
import dev.kizuna.backpack3d.item.AccessoryItems;
import dev.kizuna.backpack3d.item.ContainerItems;
import dev.kizuna.backpack3d.item.WearableItems;
import dev.kizuna.meridian.story.fabric.StorySkins;
import dev.kizuna.meridian.story.fabric.client.YunxiRecording.Camera;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;
import jdk.jfr.Recording;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 剧情人物身上的背包、挂件和 Gear 的甲：六个人各穿一身，拍站着的正、侧、背面，再逐刻拍走路和出招，最后量帧时间。
 *
 * <p>帧存 {@code ../npc-worn-frames/<段>/<机位>-%04d.png}；帧时间存 {@code frame-times.tsv}：二十个人，不穿、只穿甲、
 * 全套（甲、背囊、腰包、剑匣）轮着各量几轮，每行一帧。这里只记录，不按快慢判失败：没有显卡的机器上量出来的数要人看过才能下结论。</p>
 *
 * <p>{@code npc-worn-times} 只量帧时间，每轮多量些帧，另存一份 {@code round-<轮>-<bare|armour|worn>.jfr}：客户端线程花在
 * Java 代码里的时间和显卡快慢无关，从这里数。</p>
 *
 * <p>{@code npc-outfits} 拍剧情人物照身份表真穿的那一身：排开看正背面，山贼头目走一段，再由玩家打死山贼、镖师、
 * 头目各一个，拍掉出来的那件甲和拾起来。</p>
 */
public final class NpcWornRecording implements FabricClientGameTest {
    /** 一个人：皮肤、实体类型、身上的东西（登记 ID）、匣里和手里的兵器。 */
    private record Look(String character, EntityType<? extends Mob> type, List<String> worn, String held) { }

    private record Outfit(String name, List<String> worn) { }

    private static final String SCENE = "npc-worn";
    private static final String TIMES_SCENE = "npc-worn-times";
    private static final String OUTFITS_SCENE = "npc-outfits";
    /** 身份表里配了 BS3D 层上的甲的人；两位留原版靴子的席主也排进来对照。 */
    private static final List<String> OUTFITTED = List.of("escort_chief", "escort_guard", "escort_guard_2",
            "escort_guard_3", "escort_guard_4", "bandit_chief", "bandit", "bandit_2", "bandit_3", "bandit_4", "bandit_5",
            "bandit_6", "fei_tingchao", "jiang_zhaoyan", "guan_bosheng", "ye_tingjiang", "he_dengcao");
    private static final int OUTFIT_ROW = 6;
    /** 掉甲的几率最低 8%，这么多个编号里一定有掉的。 */
    private static final int DROP_TRIES = 400;
    private static final int BLOW_EVERY = 14;
    private static final int MOST_BLOWS = 60;
    private static final int LINGER = 24;
    private static final int LOOT_WALK = 14;
    private static final Path FRAMES = Path.of("../npc-worn-frames");
    private static final String SABER = "meridian_story:broad_tipped_steel_saber";
    private static final String SWORD = "minecraft:iron_sword";
    private static final String SWORD_CASE = "bs3d_quickbar:sword_case";
    private static final String FORM = "meridian_story:escort_flat_slap";
    private static final List<Look> CAST = List.of(
            new Look("escort_chief", EntityTypes.VINDICATOR,
                    List.of("bs3d_gear:xue_wu_zha_jia", "bs3d_gear:pi_sheng_hu_wan", "bs3d:pi_yao_nang"), SABER),
            new Look("herb_gatherer", EntityTypes.VILLAGER,
                    List.of("bs3d:zhu_bei_lou", "bs3d_quickbar:medicine_case", "bs3d_gear:cu_bu_bang_tui"), ""),
            new Look("fei_tingchao", EntityTypes.VINDICATOR,
                    List.of("bs3d:bao_fu", SWORD_CASE, "bs3d_gear:po_mian_tie_kui", "bs3d_gear:xing_tu_tie_jing"), ""),
            new Look("traveling_merchant", EntityTypes.WANDERING_TRADER,
                    List.of("bs3d:shu_ji", "bs3d:qian_dai", "bs3d_quickbar:food_pouch"), ""),
            new Look("bandit_chief", EntityTypes.VINDICATOR,
                    List.of("bs3d_gear:war_suit"), ""), // 战装自带披风，再披一件会被拒
            new Look("village_woman", EntityTypes.VILLAGER,
                    List.of("bs3d:bu_kua_bao", "bs3d:he_bao"), ""));
    /** 军士那一身：盔、身、臂、裙。 */
    private static final List<String> ARMOUR = List.of("bs3d_gear:zha_jia_kui", "bs3d_gear:zha_jia_shen",
            "bs3d_gear:zha_jia_bi", "bs3d_gear:zha_jia_qun");
    /** 量帧时间的几身，按这个次序轮。全套比街上实际会穿的多；中间一身用来分开甲和包各占多少。 */
    private static final List<Outfit> OUTFITS = List.of(new Outfit("bare", List.of()), new Outfit("armour", ARMOUR),
            new Outfit("worn", Stream.concat(ARMOUR.stream(),
                    Stream.of("bs3d:niu_pi_bei_nang", "bs3d:pi_yao_nang", SWORD_CASE)).toList()));
    private static final int WIDTH = 960;
    private static final int HEIGHT = 720;
    private static final int CAMERA_FOV = 44;
    private static final int GROUND_Y = 65;
    private static final double SPACING = 1.5;
    private static final double ROW_Z = 0.5;
    private static final int SETTLE = 30;
    private static final int LEAD = 6;
    private static final int WALK_TICKS = 60;
    /** 每刻走这么远，相当于每秒 2.2 格，和镇上人走路差不多。 */
    private static final double WALK_STEP = 0.11;
    private static final int FORM_TICKS = 40;
    private static final int EAST = -90;
    private static final int WEST = 90;
    private static final double REACH = 1.6;
    /** 对打时站这么远：再近，掉的甲还没落地就被拾走了。 */
    private static final double BOUT_GAP = 2.5;
    /** 手臂出力掉到歇好时的这么多，就歇一口气再打。 */
    private static final double TIRED = 0.6;
    private static final String REST = "meridian body heal @a stamina";
    private static final double SEARCH = 2;
    private static final int CROWD = 20;
    private static final int CROWD_COLUMNS = 5;
    private static final int TIMED_ROUNDS = 3;
    private static final int TIMED_FRAMES = 50;
    private static final int PROFILED_FRAMES = 200;
    private static final int WARMUP_FRAMES = 40;
    private static final Duration SAMPLE_PERIOD = Duration.ofMillis(10);
    private static volatile Camera camera;

    public static Camera view() {
        // 给镜头 mixin 用；不在画这一帧时是空。
        return camera;
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        String scene = System.getProperty("meridian.story.scene");
        boolean timesOnly = TIMES_SCENE.equals(scene);
        boolean outfits = OUTFITS_SCENE.equals(scene);
        if (!timesOnly && !outfits && !SCENE.equals(scene)) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            prepare(context, world);
            var host = world.getServer();
            if (outfits) {
                outfits(context, host);
            } else {
                if (!timesOnly) {
                    lineUp(context, host);
                    walk(context, host);
                    form(context, host);
                }
                frameTimes(context, host, timesOnly);
            }
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            camera = null;
        }
    }

    private static void prepare(ClientGameTestContext context, TestSingleplayerContext world) throws IOException {
        // 平地、正午晴天；玩家站到画面外，无敌，不引卫道士来打。
        Files.createDirectories(FRAMES);
        world.getConnection().waitForChunksRender();
        var host = world.getServer();
        for (int x = -32; x < 48; x += 16) {
            host.runCommand("fill " + x + " 64 -48 " + (x + 15) + " 76 48 air");
            host.runCommand("fill " + x + " 64 -48 " + (x + 15) + " 64 48 grass_block");
        }
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        host.runCommand("difficulty easy");
        host.runCommand("gamerule advance_time false");
        host.runCommand("gamerule spawn_monsters false");
        host.runCommand("gamerule spawn_mobs false");
        host.runCommand("gamemode spectator @a");
        host.runCommand("tp @a 4 " + (GROUND_Y + 6) + " 14 180 30");
        context.runOnClient(client -> {
            client.options.setCameraType(CameraType.FIRST_PERSON);
            client.options.fov().set(CAMERA_FOV);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
        context.waitTicks(SETTLE);
        context.runOnClient(client -> {
            // 进世界时弹的出身选择会挡住画面，先关掉。
            client.gui.setScreen(null);
            client.gui.hud.getChat().clearMessages(false /* clearSentHistory */);
        });
    }

    // ---- 站着：远近、正侧背 ----

    private static void lineUp(ClientGameTestContext context, TestServerContext host) throws IOException {
        List<Integer> ids = host.computeOnServer(server -> {
            List<Integer> found = new ArrayList<>();
            for (int index = 0; index < CAST.size(); index++) {
                found.add(spawn(server, CAST.get(index), index * SPACING, ROW_Z, 0 /* yaw */).getId());
            }
            return found;
        });
        context.waitTicks(SETTLE);
        for (int index = 0; index < ids.size(); index++) {
            int id = ids.get(index);
            int wanted = CAST.get(index).worn().size();
            int shown = context.computeOnClient(client -> {
                var look = NpcEquipment.appearance((LivingEntity) client.level.getEntity(id));
                return look == null ? 0 : (int) look.models().stream().map(model -> model.getItemType()).distinct().count();
            });
            isTrue(shown == wanted, "%s 该看得见 %d 件，客户端收到 %d 件", CAST.get(index).character(), wanted, shown);
        }
        double middle = (CAST.size() - 1) * SPACING / 2;
        still(context, "stand", "all-front", new Camera(middle, GROUND_Y + 1.6, ROW_Z + 12, 180, 3));
        still(context, "stand", "all-back", new Camera(middle, GROUND_Y + 1.6, ROW_Z - 12, 0, 3));
        // 挂件过 24 格、背包和甲过 48 格不画：这两张里人都在，身上的东西一张少挂件、一张全没有。
        still(context, "stand", "all-back-30", new Camera(middle, GROUND_Y + 3, ROW_Z - 30, 0, 3));
        still(context, "stand", "all-back-52", new Camera(middle, GROUND_Y + 4, ROW_Z - 52, 0, 3));
        for (int index = 0; index < CAST.size(); index++) {
            double x = index * SPACING;
            String name = CAST.get(index).character();
            still(context, "stand", name + "-front", new Camera(x, GROUND_Y + 1.2, ROW_Z + 3.4, 180, 4));
            still(context, "stand", name + "-back", new Camera(x, GROUND_Y + 1.2, ROW_Z - 3.4, 0, 4));
            // 旁边有人挡着，侧面从斜前方、斜后方看。
            still(context, "stand", name + "-front-side", new Camera(x + 1.6, GROUND_Y + 1.4, ROW_Z + 2.9, 151, 8));
            still(context, "stand", name + "-back-side", new Camera(x - 1.6, GROUND_Y + 1.4, ROW_Z - 2.9, -29, 8));
        }
        clear(context, host);
    }

    // ---- 走路 ----

    private static void walk(ClientGameTestContext context, TestServerContext host) throws IOException {
        for (Look look : CAST) {
            int id = host.computeOnServer(server -> spawn(server, look, 0, ROW_Z, EAST).getId());
            context.waitTicks(SETTLE);
            for (int tick = 0; tick < WALK_TICKS; tick++) {
                double x = tick * WALK_STEP;
                host.runOnServer(server -> server.overworld().getEntity(id).setPos(x, GROUND_Y, ROW_Z));
                context.waitTick();
                String frame = String.format(Locale.ROOT, "%04d", tick);
                still(context, "walk-" + look.character(), "side-" + frame,
                        new Camera(x, GROUND_Y + 1.2, ROW_Z + 4, 180, 4));
                still(context, "walk-" + look.character(), "back-" + frame,
                        new Camera(x - 3.4, GROUND_Y + 1.6, ROW_Z - 1.4, -68, 8));
            }
            clear(context, host);
        }
    }

    // ---- 出招：总镖头用刀真出一式 ----

    private static void form(ClientGameTestContext context, TestServerContext host) throws IOException {
        host.runCommand("meridian humanoid spawn vindicator true_qi 0.5 " + GROUND_Y + " " + ROW_Z);
        UUID actor = host.computeOnServer(NpcWornRecording::fighter);
        context.waitTicks(SETTLE);
        for (int tick = 0; tick < FORM_TICKS; tick++) {
            if (tick == LEAD) {
                String refusal = host.computeOnServer(server -> cast(actor));
                isTrue(refusal.isEmpty(), "没起手：%s", refusal);
            }
            context.waitTick();
            String frame = String.format(Locale.ROOT, "%04d", tick);
            still(context, "form-escort_chief", "side-" + frame, new Camera(0.9, GROUND_Y + 1.2, ROW_Z + 4.4, 180, 4));
            still(context, "form-escort_chief", "back-" + frame,
                    new Camera(-2.9, GROUND_Y + 1.7, ROW_Z - 1.6, -65, 8));
        }
        clear(context, host);
    }

    private static UUID fighter(MinecraftServer server) {
        // 关 AI，不让他自己选式；面朝东边的牛。
        var level = server.overworld();
        var found = level.getEntities(EntityTypes.VINDICATOR,
                AABB.ofSize(new Vec3(0.5, GROUND_Y, ROW_Z), SEARCH, SEARCH, SEARCH), LivingEntity::isAlive);
        isTrue(found.size() == 1, "该正好有一名真炁卫道士，实际 %d", found.size());
        Mob mob = found.getFirst();
        place(mob, 0.5, ROW_Z, EAST);
        dress(mob, CAST.getFirst());
        var cow = EntityTypes.COW.create(level, EntitySpawnReason.COMMAND);
        place(cow, 0.5 + REACH, ROW_Z, WEST);
        isTrue(level.addFreshEntity(cow), "挨打的牛没生成");
        TechniqueFabric.service().learn(mob.getUUID(), FORM);
        return mob.getUUID();
    }

    private static String cast(UUID actor) {
        // 和 AI 出式走同一个服务入口；没起手就带回拒绝的原因。
        var service = TechniqueFabric.service();
        service.tick();
        var body = service.statusHost(actor).orElseThrow().inspect().body();
        var outcome = service.cast(actor, CastRequest.newBuilder()
                .setBodyId(body.id().value())
                .setTechnique(TechniqueReference.newBuilder().setId(FORM).setVersion(1))
                .setCastId(UUID.randomUUID().toString())
                .build());
        return outcome.hasBinding() ? "" : outcome.toString().replace('\n', ' ');
    }

    // ---- 帧时间 ----

    private static void frameTimes(ClientGameTestContext context, TestServerContext host, boolean profiled)
            throws IOException {
        // 二十个人全在 24 格以内，挂件、背包、甲都画；同一批人几身换着量，免得机器忙闲不同把差别盖住。
        List<Integer> ids = host.computeOnServer(server -> {
            List<Integer> found = new ArrayList<>();
            for (int index = 0; index < CROWD; index++) {
                var look = new Look(StorySkins.CHARACTERS.get(index), EntityTypes.VILLAGER, List.of(), "");
                found.add(spawn(server, look, index % CROWD_COLUMNS * SPACING,
                        -(index / CROWD_COLUMNS) * SPACING, 180 /* yaw */).getId());
            }
            return found;
        });
        var view = new Camera((CROWD_COLUMNS - 1) * SPACING / 2, GROUND_Y + 4.5, 11, 180, 18);
        List<String> rows = new ArrayList<>(List.of("round\toutfit\tframe\textract_us\trender_us\tfinish_us"));
        for (int round = 0; round < TIMED_ROUNDS * OUTFITS.size(); round++) {
            var outfit = OUTFITS.get(round % OUTFITS.size());
            host.runOnServer(server -> {
                for (int id : ids) {
                    var mob = (Mob) server.overworld().getEntity(id);
                    NpcEquipment.clear(mob);
                    wear(mob, outfit.worn());
                }
            });
            context.waitTicks(LEAD * 2);
            // 少穿一件，量出来的比值就偏小；有一个人不齐就停。
            int dressed = context.computeOnClient(client -> (int) ids.stream().filter(id -> {
                var look = NpcEquipment.appearance((LivingEntity) client.level.getEntity(id));
                return (look == null ? 0 : look.models().stream().map(model -> model.getItemType()).distinct().count())
                        == outfit.worn().size();
            }).count());
            isTrue(dressed == CROWD, "%s 该有 %d 人穿齐，客户端看见 %d 人", outfit.name(), CROWD, dressed);
            int number = round;
            rows.addAll(context.computeOnClient(client -> time(client, view, number, outfit.name(), profiled)));
            if (round < OUTFITS.size()) {
                still(context, "crowd", outfit.name(), view);
            }
        }
        Files.writeString(FRAMES.resolve("frame-times.tsv"), String.join("\n", rows) + "\n");
        clear(context, host);
    }

    private static List<String> time(Minecraft client, Camera view, int round, String outfit, boolean profiled)
            throws IOException {
        List<String> rows = new ArrayList<>();
        int frames = profiled ? PROFILED_FRAMES : TIMED_FRAMES;
        camera = view;
        for (int frame = 0; frame < WARMUP_FRAMES; frame++) {
            draw(client);
        }
        try (var recording = new Recording()) {
            if (profiled) {
                recording.enable("jdk.ExecutionSample").withPeriod(SAMPLE_PERIOD);
                recording.enable("jdk.NativeMethodSample").withPeriod(SAMPLE_PERIOD);
                recording.enable("jdk.GarbageCollection");
                recording.start();
            }
            for (int frame = 0; frame < frames; frame++) {
                long[] spent = draw(client);
                rows.add(round + "\t" + outfit + "\t" + frame + "\t" + spent[0] / 1000 + "\t" + spent[1] / 1000
                        + "\t" + spent[2] / 1000);
            }
            if (profiled) {
                recording.stop();
                recording.dump(FRAMES.resolve("round-" + round + "-" + outfit + ".jfr"));
            }
        }
        camera = null;
        return rows;
    }

    /** 画一帧，返回取快照、提交绘制、等显卡画完各花的纳秒数。显卡和这边各跑各的，不等它就量不到它的份。 */
    private static long[] draw(Minecraft client) {
        var renderer = client.gameRenderer;
        renderer.update(DeltaTracker.ONE);
        long start = System.nanoTime();
        renderer.extract(DeltaTracker.ONE, true /* renderLevel */);
        long extracted = System.nanoTime();
        renderer.render(DeltaTracker.ONE, true /* renderLevel */);
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        try (var fence = encoder.createFence()) {
            encoder.submit();
            long submitted = System.nanoTime();
            fence.awaitCompletion(Long.MAX_VALUE);
            return new long[] {extracted - start, submitted - extracted, System.nanoTime() - submitted};
        }
    }

    // ---- 身份表里真配的那一身 ----

    private static void outfits(ClientGameTestContext context, TestServerContext host) throws IOException {
        for (int from = 0; from < OUTFITTED.size(); from += OUTFIT_ROW) {
            var row = OUTFITTED.subList(from, Math.min(from + OUTFIT_ROW, OUTFITTED.size()));
            host.runOnServer(server -> {
                for (int index = 0; index < row.size(); index++) {
                    outfitted(server, row.get(index), UUID.randomUUID(), index * SPACING, ROW_Z, 0 /* yaw */);
                }
            });
            context.waitTicks(SETTLE);
            double middle = (row.size() - 1) * SPACING / 2;
            String take = "outfits-" + from / OUTFIT_ROW;
            still(context, take, "front", new Camera(middle, GROUND_Y + 1.4, ROW_Z + 9, 180, 3));
            still(context, take, "back", new Camera(middle, GROUND_Y + 1.4, ROW_Z - 9, 0, 3));
            for (int index = 0; index < row.size(); index++) {
                double x = index * SPACING;
                still(context, take, row.get(index) + "-front", new Camera(x, GROUND_Y + 1.2, ROW_Z + 3.4, 180, 4));
                still(context, take, row.get(index) + "-back", new Camera(x, GROUND_Y + 1.2, ROW_Z - 3.4, 0, 4));
            }
            clear(context, host);
        }
        for (String character : List.of("bandit_chief", "escort_guard", "bandit")) {
            int id = host.computeOnServer(server ->
                    outfitted(server, character, UUID.randomUUID(), 0, ROW_Z, EAST).getId());
            context.waitTicks(SETTLE);
            for (int tick = 0; tick < WALK_TICKS; tick++) {
                double x = tick * WALK_STEP;
                host.runOnServer(server -> server.overworld().getEntity(id).setPos(x, GROUND_Y, ROW_Z));
                context.waitTick();
                String frame = String.format(Locale.ROOT, "%04d", tick);
                still(context, "outfit-walk-" + character, "side-" + frame,
                        new Camera(x, GROUND_Y + 1.2, ROW_Z + 4, 180, 4));
                still(context, "outfit-walk-" + character, "back-" + frame,
                        new Camera(x - 3.4, GROUND_Y + 1.6, ROW_Z - 1.4, -68, 8));
            }
            clear(context, host);
        }
        for (String character : List.of("bandit", "escort_guard", "bandit_chief")) {
            win(context, host, character);
        }
    }

    private static Mob outfitted(MinecraftServer server, String character, UUID id, double x, double z, int yaw) {
        var level = server.overworld();
        Mob mob = EntityTypes.VINDICATOR.create(level, EntitySpawnReason.COMMAND);
        mob.setUUID(id);
        place(mob, x, z, yaw);
        StorySkins.dress(mob, character);
        isTrue(level.addFreshEntity(mob), "%s 没生成", character);
        return mob;
    }

    /** 玩家用铁剑把他打死，甲掉在地上，再走过去拾起来。掉不掉只看实体编号，先在镜头外试出一个会掉的编号。 */
    private static void win(ClientGameTestContext context, TestServerContext host, String character) throws IOException {
        host.runCommand("gamemode survival @a");
        host.runCommand("clear @a");
        host.runCommand("item replace entity @a weapon.mainhand with " + SWORD);
        host.runCommand("effect give @a regeneration 600 4 true");
        host.runCommand("tp @a " + -BOUT_GAP + " " + GROUND_Y + " " + ROW_Z + " " + EAST + " 0");
        UUID lucky = host.computeOnServer(server -> dropper(server, character));
        clear(context, host);
        int id = host.computeOnServer(server -> outfitted(server, character, lucky, 0, ROW_Z, WEST).getId());
        context.runOnClient(client -> client.options.setCameraType(CameraType.THIRD_PERSON_BACK));
        // 每砍一下手臂都要做功，累了伤害只剩四分之一：三个人由同一个玩家接着打，打之前和打累了都要歇。
        host.runCommand(REST);
        context.waitTicks(SETTLE);
        double rested = host.computeOnServer(NpcWornRecording::armStrength);
        List<String> blows = new ArrayList<>(List.of("tick\thp_after\tarm_before\trested=" + rested));
        int fallen = -1;
        for (int tick = 0; fallen < 0 || tick < fallen + LINGER + LOOT_WALK + LINGER; tick++) {
            boolean strike = fallen < 0 && tick % BLOW_EVERY == 0;
            if (strike) {
                Files.writeString(FRAMES.resolve("win-" + character + ".tsv"), String.join("\n", blows) + "\n");
                isTrue(tick < MOST_BLOWS * BLOW_EVERY, "%s 打了 %d 下还没倒", character, MOST_BLOWS);
                if (host.computeOnServer(NpcWornRecording::armStrength) < rested * TIRED) {
                    host.runCommand(REST);
                }
            }
            int now = tick;
            double walked = fallen < 0 ? 0 : Math.clamp((tick - fallen - LINGER) / (double) LOOT_WALK, 0, 1);
            boolean dead = host.computeOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                var mob = (Mob) server.overworld().getEntity(id);
                if (strike && mob != null) {
                    double arm = armStrength(server);
                    player.swing(InteractionHand.MAIN_HAND, true /* updateSelf */);
                    player.attack(mob);
                    blows.add(now + "\t" + mob.getHealth() + "\t" + arm);
                }
                if (walked > 0) {
                    player.teleportTo(-BOUT_GAP + walked * BOUT_GAP, GROUND_Y, ROW_Z);
                }
                return mob == null || mob.isDeadOrDying();
            });
            if (dead && fallen < 0) {
                fallen = tick;
            }
            context.waitTick();
            String frame = String.format(Locale.ROOT, "%04d", tick);
            still(context, "win-" + character, "side-" + frame,
                    new Camera(-BOUT_GAP / 2, GROUND_Y + 1.4, ROW_Z + 4.2, 180, 10));
            still(context, "win-" + character, "back-" + frame,
                    new Camera(-BOUT_GAP - 2.6, GROUND_Y + 2.2, ROW_Z - 1.6, -68, 16));
        }
        Files.writeString(FRAMES.resolve("win-" + character + ".tsv"), String.join("\n", blows) + "\n");
        int picked = host.computeOnServer(server -> {
            var inventory = server.getPlayerList().getPlayers().getFirst().getInventory();
            int found = 0;
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                found += WearableItems.definition(inventory.getItem(slot)) != null ? 1 : 0;
            }
            return found;
        });
        isTrue(picked == 1, "%s 掉的甲该拾起一件，背包里有 %d 件", character, picked);
        context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));
        clear(context, host);
    }

    private static double armStrength(MinecraftServer server) {
        var player = server.getPlayerList().getPlayers().getFirst();
        return VanillaDamageFabric.armCoefficient(player, player.getMainArm());
    }

    private static UUID dropper(MinecraftServer server, String character) {
        var level = server.overworld();
        var player = server.getPlayerList().getPlayers().getFirst();
        for (int number = 0; number < DROP_TRIES; number++) {
            var id = new UUID(OUTFITS_SCENE.hashCode(), number);
            var mob = outfitted(server, character, id, 0, ROW_Z + 20, 0 /* yaw */);
            int before = NpcEquipment.worn(mob).size();
            isTrue(before == 4, "%s 没穿齐四件，只有 %d 件", character, before);
            mob.hurtServer(level, level.damageSources().playerAttack(player), Float.MAX_VALUE);
            int after = NpcEquipment.worn(mob).size();
            mob.discard();
            if (after < before) {
                return id;
            }
        }
        throw new IllegalStateException(character + " 试了 " + DROP_TRIES + " 个编号都不掉甲");
    }

    // ---- 共用 ----

    private static Mob spawn(MinecraftServer server, Look look, double x, double z, int yaw) {
        var level = server.overworld();
        Mob mob = look.type().create(level, EntitySpawnReason.COMMAND);
        place(mob, x, z, yaw);
        dress(mob, look);
        isTrue(level.addFreshEntity(mob), "%s 没生成", look.character());
        return mob;
    }

    private static void place(Mob mob, double x, double z, int yaw) {
        // 站定、不出声、不会自己消失。
        mob.snapTo(x, GROUND_Y, z, yaw, 0);
        mob.setYBodyRot(yaw);
        mob.setYHeadRot(yaw);
        mob.setNoAi(true /* noAi */);
        mob.setSilent(true /* silent */);
        mob.setPersistenceRequired();
    }

    private static void dress(Mob mob, Look look) {
        StorySkins.dress(mob, look.character());
        NpcEquipment.clear(mob); // 身份表里配的那一身也脱掉，只穿这一场要拍的
        for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            // 有几位配着原版盔甲，和甲层抢同一处，先脱掉。
            mob.setItemSlot(slot, ItemStack.EMPTY);
        }
        wear(mob, look.worn());
        mob.setItemInHand(InteractionHand.MAIN_HAND, look.held().isEmpty() ? ItemStack.EMPTY : item(look.held()));
    }

    private static void wear(Mob mob, List<String> worn) {
        for (String name : worn) {
            var id = Identifier.parse(name);
            ItemStack stack = item(name);
            if (ContainerItems.definition(stack) != null) {
                stack = ContainerItems.create(id);
            } else if (WearableItems.definition(stack) != null) {
                stack = WearableItems.create(id);
            } else {
                stack = AccessoryItems.create(id);
                if (name.equals(SWORD_CASE)) {
                    var slots = AccessoryItems.contents(stack, mob.registryAccess());
                    slots.set(0, item(SWORD));
                    AccessoryItems.setContents(stack, slots, mob.registryAccess());
                }
            }
            NpcEquipment.wear(mob, stack);
        }
    }

    private static ItemStack item(String id) {
        return new ItemStack(BuiltInRegistries.ITEM.getOptional(Identifier.parse(id)).orElseThrow());
    }

    private static void clear(ClientGameTestContext context, TestServerContext host) {
        // 直接移走，不用 /kill：打死的人会把随身的铜钱、碎银掉在地上，留到下一段的画面里。
        host.runOnServer(server -> {
            List<Entity> found = new ArrayList<>();
            server.overworld().getAllEntities().forEach(found::add);
            found.stream().filter(entity -> !(entity instanceof Player)).forEach(Entity::discard);
        });
        context.waitTicks(SETTLE);
    }

    private static void still(ClientGameTestContext context, String take, String name, Camera view)
            throws IOException {
        Path directory = Files.createDirectories(FRAMES.resolve(take));
        context.runOnClient(client -> {
            camera = view;
            ClientFrames.capture(client, directory.resolve(name + ".png"), WIDTH, HEIGHT);
            camera = null;
        });
    }
}
