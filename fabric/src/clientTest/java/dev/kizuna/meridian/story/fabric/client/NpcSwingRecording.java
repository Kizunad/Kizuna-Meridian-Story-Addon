package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.meridian.story.fabric.client.YunxiRecording.Camera;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.playeranimation.animation.AnimationEntry;
import dev.kizuna.playeranimation.animation.AnimationPlayer;
import dev.kizuna.playeranimation.client.PlayerAnimationClient;
import dev.kizuna.playeranimation.client.PlayerPlayback;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.illager.Vindicator;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * NPC 出式时会不会露出原版挥砍：真炁卫道士经功法宿主真正施放，命中那一刻服务端照常挥手，客户端的自动层见到挥手就播
 * {@code attack_main}。收势只剩 0.3 秒的式，剪辑淡出时自动层的挥砍还没收完，就会从底下露出来。
 *
 * <p>每段一式，逐刻画一帧存到 {@code ../npc-swing-frames/<式>/}；frames.tsv 记挥手游标、式的剪辑和自动层各自的权重，
 * 最后一列是画面上看得见的挥砍份量（自动层挥砍的权重乘以上面剪辑没盖住的部分）。任何一段露出来就判失败，失败前把各段都拍完。</p>
 */
public final class NpcSwingRecording implements FabricClientGameTest {
    /** 一段：式、兵器（空串是空手）、该播的剪辑。 */
    private record Take(String form, String weapon, String clip) { }

    private static final String SCENE = "npc-swing";
    private static final String NAMESPACE = "meridian_story:";
    private static final Path FRAMES = Path.of("../npc-swing-frames");
    private static final String SWORD = "minecraft:iron_sword";
    private static final String SPEAR = "minecraft:iron_spear";
    private static final String SABER = "meridian_story:broad_tipped_steel_saber";
    private static final String MACE = "minecraft:mace";
    private static final String BARE = "";
    /** 前五段最后一击离收势只有 0.3–0.35 秒；锤那段 0.55 秒，挥手早挥完了，作对照。 */
    private static final List<Take> TAKES = List.of(
            new Take("taiji_goose_draw", SWORD, "taiji_sheyan_chou"),
            new Take("alley_elbow_sweep", BARE, "quanjiao_zhouji"),
            new Take("line_withdraw_stab", SPEAR, "changbing_chuo_huidian"),
            new Take("escort_flat_slap", SABER, "dao_pumo_beipai"),
            new Take("saber_lift", SABER, "dao_houliao"),
            new Take("hammer_hook", MACE, ""));
    private static final Set<String> SWINGS = Set.of("attack_main", "attack_off", "spear_stab", "spear_stab_off");
    private static final int WIDTH = 960;
    private static final int HEIGHT = 720;
    private static final int GROUND_Y = 65;
    private static final double ACTOR_X = 0.5;
    private static final double LANE_Z = 0.5;
    private static final double REACH = 1.6;
    private static final int EAST = -90;
    private static final int WEST = 90;
    private static final double SEARCH = 2;
    private static final int LEAD = 4;
    private static final int TAKE_TICKS = 40;
    private static final int SETTLE = 24;
    private static final int CAMERA_FOV = 44;
    private static final Camera SIDE = new Camera(1.2, GROUND_Y + 1.2, 5.2, 180, 3);
    /** 权重是浮点数，低于这个份量画面上分不出来。 */
    private static final double VISIBLE = 0.01;
    private static volatile Camera camera;
    private final List<String> problems = new ArrayList<>();
    private Vindicator actor;

    public static Camera view() {
        // 给镜头 mixin 用；不在录这一段时是空。
        return camera;
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        // 各段互不影响，露了也先拍完，最后一起报。
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            prepare(context, world);
            for (Take take : TAKES) {
                shoot(context, world.getServer(), take);
            }
            Files.writeString(FRAMES.resolve("problems.txt"), String.join("\n", problems) + "\n");
            isTrue(problems.isEmpty(), "NPC 出式有问题：\n%s", String.join("\n", problems));
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            camera = null;
        }
    }

    private static void prepare(ClientGameTestContext context, TestSingleplayerContext world) throws IOException {
        // 平地、正午晴天；玩家站到画面外当观众，无敌。
        Files.createDirectories(FRAMES);
        world.getConnection().waitForChunksRender();
        var host = world.getServer();
        host.runCommand("fill -16 64 -16 16 80 16 air");
        host.runCommand("fill -16 64 -16 16 64 16 grass_block");
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        host.runCommand("difficulty easy");
        host.runCommand("gamerule advance_time false");
        host.runCommand("gamerule spawn_monsters false");
        host.runCommand("gamerule spawn_mobs false");
        host.runCommand("tp @a -6.5 " + GROUND_Y + " " + LANE_Z + " " + EAST + " 0");
        host.runOnServer(server -> YunxiRecording.player(server).setInvulnerable(true /* invulnerable */));
        context.runOnClient(client -> {
            client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            client.options.fov().set(CAMERA_FOV);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
    }

    private void shoot(ClientGameTestContext context, TestServerContext host, Take take) throws IOException {
        // 每段换一名新卫道士，出生即带真炁身体；站稳后施放一次，前后逐刻录。
        host.runCommand("kill @e[type=!minecraft:player]");
        context.waitTicks(LEAD);
        host.runCommand("meridian humanoid spawn vindicator true_qi " + ACTOR_X + " " + GROUND_Y + " " + LANE_Z);
        host.runOnServer(server -> place(server, take));
        context.waitTicks(SETTLE);
        context.runOnClient(client -> {
            // 进世界时弹的出身选择会挡住画面，先关掉。
            client.gui.setScreen(null);
            client.gui.hud.getChat().clearMessages(false /* clearSentHistory */);
        });
        int id = host.computeOnServer(server -> actor.getId());
        var reel = new Reel(context, host, take.form(), id);
        reel.advance(LEAD);
        String refusal = host.computeOnServer(server -> cast(take.form()));
        if (!refusal.isEmpty()) {
            problems.add(take.form() + " 没起手：" + refusal);
            return;
        }
        reel.advance(TAKE_TICKS);
        reel.finish();
        if (!take.clip().isEmpty() && !reel.seen.contains(take.clip())) {
            problems.add(take.form() + "：该播 " + take.clip() + "，实际播的是 " + reel.seen);
        }
        if (!reel.swung) {
            problems.add(take.form() + "：整段没见到挥手，这一段证明不了什么");
        }
        if (reel.maxShown > VISIBLE) {
            problems.add(String.format(Locale.ROOT, "%s：挥砍露出来了，最多 %.3f（第 %d 帧）", take.form(),
                    reel.maxShown, reel.worstFrame));
        }
    }

    private void place(MinecraftServer server, Take take) {
        // 关 AI，不让他自己选式；面朝东边的牛，手里换成这一段的兵器。
        var level = server.overworld();
        var found = level.getEntities(EntityTypes.VINDICATOR,
                AABB.ofSize(new Vec3(ACTOR_X, GROUND_Y, LANE_Z), SEARCH, SEARCH, SEARCH), LivingEntity::isAlive);
        isTrue(found.size() == 1, "该正好有一名真炁卫道士，实际 %d", found.size());
        actor = found.getFirst();
        still(actor, ACTOR_X, EAST);
        var held = take.weapon().isEmpty() ? ItemStack.EMPTY
                : new ItemStack(BuiltInRegistries.ITEM.getOptional(Identifier.parse(take.weapon())).orElseThrow());
        actor.setItemInHand(InteractionHand.MAIN_HAND, held);
        actor.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        var cow = EntityTypes.COW.create(level, EntitySpawnReason.COMMAND);
        still(cow, ACTOR_X + REACH, WEST);
        isTrue(level.addFreshEntity(cow), "挨打的牛没生成");
        TechniqueFabric.service().learn(actor.getUUID(), NAMESPACE + take.form());
    }

    private static void still(Mob mob, double x, int yaw) {
        // 站定、不出声、不会自己消失。
        mob.snapTo(x, GROUND_Y, LANE_Z, yaw, 0);
        mob.setYBodyRot(yaw);
        mob.setYHeadRot(yaw);
        mob.setNoAi(true /* noAi */);
        mob.setSilent(true /* silent */);
        mob.setPersistenceRequired();
    }

    private String cast(String form) {
        // 和 AI 出式走同一个服务入口；没起手就带回拒绝的原因。
        var service = TechniqueFabric.service();
        service.tick();
        var body = service.statusHost(actor.getUUID()).orElseThrow().inspect().body();
        var request = CastRequest.newBuilder()
                .setBodyId(body.id().value())
                .setTechnique(TechniqueReference.newBuilder().setId(NAMESPACE + form).setVersion(1))
                .setCastId(UUID.randomUUID().toString())
                .build();
        var outcome = service.cast(actor.getUUID(), request);
        return outcome.hasBinding() ? "" : outcome.toString().replace('\n', ' ');
    }

    /** 一段逐刻录像，每刻一帧。 */
    private static final class Reel {
        private final ClientGameTestContext context;
        private final TestServerContext host;
        private final Path directory;
        private final int entityId;
        private final List<String> rows = new ArrayList<>();
        private final Set<String> seen = new LinkedHashSet<>();
        private boolean swung;
        private double maxShown;
        private int worstFrame = -1;

        Reel(ClientGameTestContext context, TestServerContext host, String name, int entityId) throws IOException {
            this.context = context;
            this.host = host;
            this.entityId = entityId;
            directory = Files.createDirectories(FRAMES.resolve(name));
        }

        void advance(int ticks) {
            // 录像时两端锁步，相邻两帧就是相邻两刻。
            for (int tick = 0; tick < ticks; tick++) {
                context.waitTick();
                long now = host.computeOnServer(server -> server.overworld().getGameTime());
                int frame = rows.size();
                String row = context.computeOnClient(client -> sample(client, frame));
                rows.add(frame + "\t" + now + "\t" + row);
            }
        }

        private String sample(Minecraft client, int frame) {
            // 先画一帧，再读同一时刻 PA 两层正在播的剪辑和权重。
            camera = SIDE;
            ClientFrames.capture(client, directory.resolve(String.format(Locale.ROOT, "side-%04d.png", frame)),
                    WIDTH, HEIGHT);
            camera = null;
            var entity = (LivingEntity) client.level.getEntity(entityId);
            isTrue(entity != null, "客户端没有这名卫道士");
            swung |= entity.swinging;
            double now = PlayerPlayback.now(1);
            var technique = active(PlayerAnimationClient.PLAYBACK.entity(entityId), now);
            var automatic = active(PlayerAnimationClient.PLAYBACK.automaticEntity(entityId), now);
            double uncovered = 1;
            for (var clip : technique) {
                seen.add(clip.entry().id());
                if (clip.entry().mask() == AnimationEntry.Mask.FULL) {
                    uncovered *= 1 - clip.weight();
                }
            }
            double swing = 0;
            for (var clip : automatic) {
                if (SWINGS.contains(clip.entry().id())) {
                    swing = Math.max(swing, clip.weight());
                }
            }
            double shown = swing * uncovered;
            if (shown > maxShown) {
                maxShown = shown;
                worstFrame = frame;
            }
            return String.format(Locale.ROOT, "%s\t%.3f\t%s\t%s\t%.3f", entity.swinging, entity.getAttackAnim(1),
                    names(technique), names(automatic), shown);
        }

        private static List<AnimationPlayer.ActivePlayback> active(AnimationPlayer player, double now) {
            // 这一层还没播过东西时没有播放器。
            return player == null ? List.of() : player.active(now);
        }

        private static String names(List<AnimationPlayer.ActivePlayback> clips) {
            // 剪辑名、剪辑时刻、混合权重，和别的录像表同一种写法。
            var names = new ArrayList<String>();
            for (var clip : clips) {
                names.add(String.format(Locale.ROOT, "%s@%.3f/%.3f", clip.entry().id(), clip.time(), clip.weight()));
            }
            return String.join(" ", names);
        }

        void finish() throws IOException {
            // 逐帧表写在帧旁边，拼片时按它烧字。
            Files.writeString(directory.resolve("frames.tsv"), "frame\tworld_tick\tswinging\tattack_anim\t"
                    + "technique@seconds/weight\tautomatic@seconds/weight\tswing_shown\n" + String.join("\n", rows)
                    + "\n");
        }
    }
}
