package dev.kizuna.meridian.story.fabric;

import dev.kizuna.backpack3d.item.AccessoryItems;
import dev.kizuna.backpack3d.protocol.StackCodec;
import dev.kizuna.backpack3d.protocol.Volumes;
import dev.kizuna.backpack3d.protocol.pb.VolumeProtocol.WornAccessory;
import dev.kizuna.backpack3d.server.PlayerStorage;
import dev.kizuna.backpack3d.service.TransferService;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 鬼市五件兵器拿在手里的照片：背面、正面、第一人称，弓另拍拉开三档，断矛另拍插在背枪带里的，末了拍一张快捷栏。存到 ../ghost-arms/。 */
public final class GhostArmsShot implements FabricClientGameTest {
    static final String SCENE = "ghost-arms";
    private static final Path SHOTS = Path.of("../ghost-arms");
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int CAMERA_FOV = 40;
    private static final int FIRST_PERSON_FOV = 70;
    private static final float FACING = 200;
    /** 换手动画放完、姿态落稳再拍。 */
    private static final int SETTLE_TICKS = 50;
    /** 弓的三档在 0、13、18 刻换模型，各取中间一刻；拍一张耗两刻左右。 */
    private static final int[] DRAW_WAITS = {5, 9, 8};
    private static final Identifier STRAP = Identifier.fromNamespaceAndPath("bs3d_quickbar", "spear_strap");
    private static final Map<String, CameraType> VIEWS = Map.of("back", CameraType.THIRD_PERSON_BACK,
            "front", CameraType.THIRD_PERSON_FRONT, "first", CameraType.FIRST_PERSON);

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
            Files.createDirectories(SHOTS);
            context.runOnClient(client -> {
                if (!client.gui.hud.isHidden()) {
                    client.gui.hud.toggle();
                }
            });
            for (var item : GhostRelics.WEAPONS) {
                var name = BuiltInRegistries.ITEM.getKey(item).getPath();
                host.runOnServer(server -> {
                    var player = GraveScabbardRecording.player(server);
                    player.getInventory().clearContent();
                    player.teleportTo(server.overworld(), 0.5, player.getY(), 0.5, Set.of(), FACING, 0, true);
                    player.getInventory().setSelectedSlot(0);
                    player.getInventory().setItem(0, new ItemStack(item));
                    player.getInventory().setItem(9, new ItemStack(Items.ARROW, 16));
                });
                context.waitTicks(SETTLE_TICKS);
                for (var view : VIEWS.entrySet()) {
                    look(context, view.getValue());
                    shoot(context, name + "-" + view.getKey());
                }
                if (item == GhostRelics.BOW) {
                    draw(context, name);
                }
            }
            host.runOnServer(server -> {
                var player = GraveScabbardRecording.player(server);
                player.getInventory().clearContent();
                wearStrap(player, new ItemStack(GhostRelics.SPEAR));
            });
            context.waitTicks(SETTLE_TICKS);
            look(context, CameraType.THIRD_PERSON_BACK);
            shoot(context, "strap-back");
            host.runOnServer(server -> {
                var inventory = GraveScabbardRecording.player(server).getInventory();
                inventory.clearContent();
                for (int slot = 0; slot < GhostRelics.WEAPONS.size(); slot++) {
                    inventory.setItem(slot, new ItemStack(GhostRelics.WEAPONS.get(slot)));
                }
            });
            context.runOnClient(client -> client.gui.hud.toggle());
            context.waitTicks(SETTLE_TICKS);
            shoot(context, "hotbar");
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** 背上背枪带，格里插着这杆长兵。 */
    private static void wearStrap(ServerPlayer player, ItemStack polearm) {
        var strap = AccessoryItems.create(STRAP);
        AccessoryItems.setContents(strap, List.of(polearm), player.registryAccess());
        var storage = (PlayerStorage) player;
        var data = storage.bs3d$getInventory();
        storage.bs3d$setInventory(data.toBuilder().setFormatVersion(TransferService.SAVE_VERSION)
                .setRevision(data.getRevision() + 1).clearWornAccessories()
                .addWornAccessories(WornAccessory.newBuilder().setId(AccessoryItems.identity(strap))
                        .setLayer("acc_back_long").setStackNbt(StackCodec.encode(strap, player.registryAccess()))
                        .setBaseSize(Volumes.UNIT))
                .build());
    }

    private static void draw(ClientGameTestContext context, String name) {
        look(context, CameraType.THIRD_PERSON_FRONT);
        context.getInput().holdKey(options -> options.keyUse);
        for (int stage = 0; stage < DRAW_WAITS.length; stage++) {
            context.waitTicks(DRAW_WAITS[stage]);
            shoot(context, name + "-draw" + stage);
        }
        look(context, CameraType.THIRD_PERSON_BACK);
        shoot(context, name + "-full-back");
        context.getInput().releaseKey(options -> options.keyUse);
    }

    private static void look(ClientGameTestContext context, CameraType camera) {
        context.runOnClient(client -> {
            client.gui.setScreen(null);
            client.options.fov().set(camera == CameraType.FIRST_PERSON ? FIRST_PERSON_FOV : CAMERA_FOV);
            client.options.setCameraType(camera);
        });
        context.waitTicks(2);
    }

    private static void shoot(ClientGameTestContext context, String name) {
        context.runOnClient(client -> ClientFrames.capture(client, SHOTS.resolve(name + ".png"), WIDTH, HEIGHT));
        context.waitTicks(1);
    }
}
