package dev.kizuna.meridian.story.fabric;

import dev.kizuna.backpack3d.item.AccessoryItems;
import dev.kizuna.backpack3d.protocol.StackCodec;
import dev.kizuna.backpack3d.protocol.Volumes;
import dev.kizuna.backpack3d.protocol.pb.VolumeProtocol.MoveRequest;
import dev.kizuna.backpack3d.protocol.pb.VolumeProtocol.Placement;
import dev.kizuna.backpack3d.protocol.pb.VolumeProtocol.QuickSlotRef;
import dev.kizuna.backpack3d.server.HeldRedirect;
import dev.kizuna.backpack3d.server.PlayerAccount;
import dev.kizuna.backpack3d.server.PlayerStorage;
import dev.kizuna.backpack3d.server.VolumeServer;
import dev.kizuna.backpack3d.service.TransferService;
import dev.kizuna.meridian.human.fabric.HumanWhetstone;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import dev.kizuna.playeranimation.client.PlayerAnimationClient;
import dev.kizuna.playeranimation.client.PlayerPlayback;
import dev.kizuna.playeranimation.server.ServerPlayerAnimations;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 剑鞘与磨石的真客户端实拍（orch 12-10：预览片里手上没有鞘和剑，看不出手到没到位）。
 * 本人第三人称，先正面、再背面各拍一遍：手里拿着装了旧剑的剑鞘 → 走 BS3D 正式转移斜背上身（系鞘）→
 * 拔剑（挂件栏切到鞘里那一格，剑留在鞘里、主手是它）→ 副手磨石右键磨一次 → 磨到头再磨一次打滑 →
 * 切回原版栏收剑 → 走正式转移把鞘解回背包（解鞘）。
 * 每刻存一帧到 ../grave-scabbard-frames/&lt;正面|背面&gt;/，frames.tsv 记世界刻、本人正在播的片段和主手、副手。
 *
 * <p>拔剑动作：BS3D 清单里声明了 draw_animation，但主线上没有哪个模组在切到鞘里那一格时播它，
 * 这里由录像在切格前直接播，切格放在剪辑的 equip 事件（0.70 s）那一刻。
 */
public final class GraveScabbardRecording implements FabricClientGameTest {
    static final String SCENE = "grave-scabbard";
    private static final Path FRAMES = Path.of("../grave-scabbard-frames");
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int CAMERA_FOV = 55;
    private static final String LAYER = "acc_back_right";
    private static final int SOURCE_SLOT = 0;
    private static final int SETTLE = 40;
    private static final int LEAD = 10;
    // 系鞘 2.9 s（58 刻）后多看一会儿；GraveScabbard 每 5 刻看一次身上，开播最多晚 5 刻。
    private static final int DON_TICKS = 80;
    private static final String DRAW_CLIP = "grave_scabbard_draw";
    private static final int DRAW_EQUIP_TICK = 14;
    private static final int DRAW_TICKS = 34;
    private static final int GRIND_MAX_TICKS = 200;
    private static final int GRIND_AFTER = 16;
    private static final int SLIP_TICKS = 40;
    private static final int SHEATHE_TICKS = 16;
    private static final int DOFF_TICKS = 60;
    // 磨到头：远超任何配置的最多磨刀次数。
    private static final int WORN_OUT = 999;
    private static final float FACING = 200;

    private record Pass(String name, CameraType camera) { }

    private static final List<Pass> PASSES = List.of(
            new Pass("front", CameraType.THIRD_PERSON_FRONT),
            new Pass("back", CameraType.THIRD_PERSON_BACK));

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
            host.runCommand("gamemode survival @a");
            context.runOnClient(client -> {
                client.gui.setScreen(null);
                client.options.fov().set(CAMERA_FOV);
                if (!client.gui.hud.isHidden()) {
                    client.gui.hud.toggle();
                }
            });
            for (var pass : PASSES) {
                film(context, host, pass);
            }
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void film(ClientGameTestContext context, TestServerContext host, Pass pass) throws IOException {
        context.runOnClient(client -> client.options.setCameraType(pass.camera()));
        host.runOnServer(server -> {
            var player = player(server);
            player.getInventory().clearContent();
            player.teleportTo(server.overworld(), 0.5, player.getY(), 0.5, Set.of(), FACING, 0, true /* resetCamera */);
            // 旧剑磨损到一半，鞘里装着它，鞘拿在主手（选中第 0 格）。
            var sword = GraveItems.gift(GraveItems.SWORD, UUID.randomUUID().toString());
            sword.setDamageValue(sword.getMaxDamage() / 2);
            var scabbard = AccessoryItems.create(GraveScabbard.TYPE);
            AccessoryItems.setContents(scabbard, List.of(sword), player.registryAccess());
            player.getInventory().setSelectedSlot(SOURCE_SLOT);
            player.getInventory().setItem(SOURCE_SLOT, scabbard);
        });
        context.waitTicks(SETTLE);
        var take = new Take(Files.createDirectories(FRAMES.resolve(pass.name())));
        take.roll(context, host, LEAD);
        // 系鞘：走 BS3D 正式转移穿上，GraveScabbard 看到身上多了鞘就播系鞘。
        host.runOnServer(server -> wear(player(server)));
        take.roll(context, host, DON_TICKS);
        take.expect("grave_scabbard_don");
        // 拔剑：先播，到 equip 事件那一刻切到鞘里那一格。
        host.runOnServer(server -> ServerPlayerAnimations.play(player(server), DRAW_CLIP));
        take.roll(context, host, DRAW_EQUIP_TICK);
        host.runOnServer(server -> HeldRedirect.switchBar(player(server), true,
                QuickSlotRef.newBuilder().setAccessory(wornId(player(server))).setSlot(0).build()));
        take.roll(context, host, DRAW_TICKS - DRAW_EQUIP_TICK);
        take.expect(DRAW_CLIP);
        boolean drawn = host.computeOnServer(server -> player(server).getMainHandItem().is(GraveItems.SWORD));
        isTrue(drawn, "切到鞘里那一格后主手不是旧剑");
        // 磨剑：副手拿磨石右键，读条读满。
        host.runOnServer(server -> {
            var player = player(server);
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(HumanWhetstone.WHETSTONE, 4));
            player.getOffhandItem().use(player.level(), player, InteractionHand.OFF_HAND);
        });
        int ground = 0;
        while (ground < GRIND_MAX_TICKS && host.computeOnServer(server -> player(server).isUsingItem())) {
            take.roll(context, host, 1);
            ground++;
        }
        isTrue(ground > 0 && ground < GRIND_MAX_TICKS, "磨剑读条没开始或 %d 刻没读完", GRIND_MAX_TICKS);
        take.roll(context, host, GRIND_AFTER);
        take.expect("whetstone_grind");
        // 打滑：这把剑记成磨到头，再磨一次。
        host.runOnServer(server -> {
            var player = player(server);
            player.getMainHandItem().set(HumanWhetstone.SHARPENED, WORN_OUT);
            player.getOffhandItem().use(player.level(), player, InteractionHand.OFF_HAND);
        });
        take.roll(context, host, SLIP_TICKS);
        take.expect("whetstone_slip");
        // 收剑：切回原版栏，副手磨石收起。
        host.runOnServer(server -> {
            var player = player(server);
            HeldRedirect.switchBar(player, false, null);
            player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        });
        take.roll(context, host, SHEATHE_TICKS);
        // 解鞘：走正式转移从身上解回原版背包。
        host.runOnServer(server -> unwear(player(server)));
        take.roll(context, host, DOFF_TICKS);
        take.expect("grave_scabbard_doff");
        take.close();
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    private static String wornId(ServerPlayer player) {
        return ((PlayerStorage) player).bs3d$getInventory().getWornAccessoriesList().stream()
                .filter(worn -> worn.getLayer().equals(LAYER)).findFirst()
                .orElseThrow(() -> new IllegalStateException("身上没有剑鞘")).getId();
    }

    private static void wear(ServerPlayer player) {
        var scabbard = player.getInventory().getItem(SOURCE_SLOT);
        commit(player, request(player).setPlayerSlot(SOURCE_SLOT)
                .setStackFingerprint(StackCodec.fingerprint(scabbard, player.registryAccess()))
                .setTarget(Volumes.WORN).setWornTarget(Placement.newBuilder().setWearableLayer(LAYER)).build());
    }

    private static void unwear(ServerPlayer player) {
        commit(player, request(player).setItem(wornId(player)).setTarget(Volumes.PLAYER).build());
    }

    private static MoveRequest.Builder request(ServerPlayer player) {
        return MoveRequest.newBuilder().setOperation(UUID.randomUUID().toString())
                .setRevision(((PlayerStorage) player).bs3d$getInventory().getRevision());
    }

    private static void commit(ServerPlayer player, MoveRequest request) {
        try {
            new TransferService(stack -> VolumeServer.RULES.material(stack).size())
                    .commit(new PlayerAccount(player), request);
        } catch (IOException failure) {
            throw new IllegalStateException("BS3D 保存失败", failure);
        }
    }

    /** 一遍录像：每刻一帧，frames.tsv 记世界刻、本人在播的片段（剪辑时刻/权重）和主手、副手。 */
    private static final class Take {
        private final Path directory;
        private final List<String> rows = new ArrayList<>();
        private final Set<String> seen = new TreeSet<>();
        private long previous = -1;

        Take(Path directory) {
            this.directory = directory;
        }

        void roll(ClientGameTestContext context, TestServerContext host, int ticks) {
            for (int tick = 0; tick < ticks; tick++) {
                context.waitTick();
                String state = host.computeOnServer(server -> {
                    var player = player(server);
                    return server.overworld().getGameTime() + "\t" + id(player.getMainHandItem()) + "\t"
                            + id(player.getOffhandItem());
                });
                long now = Long.parseLong(state.substring(0, state.indexOf('\t')));
                isTrue(previous < 0 || now == previous + 1, "相邻两帧不是相隔 1 刻：%d → %d", previous, now);
                previous = now;
                var path = directory.resolve(String.format(Locale.ROOT, "frame-%04d.png", rows.size()));
                String playing = context.computeOnClient(client -> sample(client, path));
                rows.add(rows.size() + "\t" + state + "\t" + playing);
            }
        }

        private String sample(Minecraft client, Path path) {
            // 与渲染同一时刻读 PA 的显式片段：片名、剪辑时刻和混合权重。
            ClientFrames.capture(client, path, WIDTH, HEIGHT);
            var clips = new ArrayList<String>();
            var playback = PlayerAnimationClient.PLAYBACK.player(client.player.getUUID());
            if (playback != null) {
                for (var clip : playback.active(PlayerPlayback.now(1))) {
                    seen.add(clip.entry().id());
                    clips.add(String.format(Locale.ROOT, "%s@%.3f/%.3f", clip.entry().id(), clip.time(),
                            clip.weight()));
                }
            }
            return String.join(" ", clips);
        }

        void expect(String clip) {
            isTrue(seen.stream().anyMatch(id -> id.endsWith(clip)), "%s 预期播到 %s，实播 %s", directory, clip, seen);
        }

        void close() throws IOException {
            Files.writeString(directory.resolve("frames.tsv"), "frame\tworld_tick\tmain_hand\toff_hand\tclip@seconds/weight\n"
                    + String.join("\n", rows) + "\n");
        }

        private static String id(ItemStack stack) {
            return stack.isEmpty() ? "-" : net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem())
                    .toString();
        }
    }
}
