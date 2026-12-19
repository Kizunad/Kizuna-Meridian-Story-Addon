package dev.kizuna.meridian.story.fabric;

import dev.kizuna.backpack3d.item.AccessoryItems;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 剑鞘里装各种剑的背面照：每种剑柄一张，外加空鞘、旧剑、裂口旧剑和断剑。存到 ../scabbard-swords/。 */
public final class ScabbardSwordsShot implements FabricClientGameTest {
    static final String SCENE = "scabbard-swords";
    private static final Path SHOTS = Path.of("../scabbard-swords");
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int CAMERA_FOV = 40;
    private static final float FACING = 200;
    /** 系鞘动作 58 刻，等它放完再拍。 */
    private static final int DON_TICKS = 90;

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
            context.runOnClient(client -> {
                client.gui.setScreen(null);
                client.options.fov().set(CAMERA_FOV);
                client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!client.gui.hud.isHidden()) {
                    client.gui.hud.toggle();
                }
            });
            Files.createDirectories(SHOTS);
            for (var name : List.of("empty", "iron", "wood", "stone", "copper", "gold", "diamond", "netherite", "saber",
                    "old", "cracked", "broken")) {
                host.runOnServer(server -> {
                    var player = GraveScabbardRecording.player(server);
                    // 上一件剑鞘连人带物清掉：死亡掉落不参与，直接清空 BS3D 身上的挂件。
                    ((dev.kizuna.backpack3d.server.PlayerStorage) player)
                            .bs3d$setInventory(dev.kizuna.backpack3d.service.TransferService.empty());
                    player.getInventory().clearContent();
                    player.teleportTo(server.overworld(), 0.5, player.getY(), 0.5, Set.of(), FACING, 0, true);
                    var scabbard = AccessoryItems.create(GraveScabbard.TYPE);
                    AccessoryItems.setContents(scabbard, List.of(swords().get(name)), player.registryAccess());
                    player.getInventory().setItem(0, scabbard);
                    GraveScabbardRecording.wear(player);
                });
                context.waitTicks(DON_TICKS);
                context.runOnClient(client -> ClientFrames.capture(client, SHOTS.resolve(name + ".png"), WIDTH, HEIGHT));
                context.waitTicks(2);
            }
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static Map<String, ItemStack> swords() {
        var old = GraveItems.gift(GraveItems.SWORD, UUID.randomUUID().toString());
        var cracked = old.copy();
        cracked.setDamageValue(cracked.getMaxDamage() - 5);
        var swords = new LinkedHashMap<String, ItemStack>();
        swords.put("empty", ItemStack.EMPTY);
        swords.put("iron", new ItemStack(Items.IRON_SWORD));
        swords.put("wood", new ItemStack(Items.WOODEN_SWORD));
        swords.put("stone", new ItemStack(Items.STONE_SWORD));
        swords.put("copper", new ItemStack(Items.COPPER_SWORD));
        swords.put("gold", new ItemStack(Items.GOLDEN_SWORD));
        swords.put("diamond", new ItemStack(Items.DIAMOND_SWORD));
        swords.put("netherite", new ItemStack(Items.NETHERITE_SWORD));
        swords.put("saber", new ItemStack(GhostRelics.SABER));
        swords.put("old", old);
        swords.put("cracked", cracked);
        swords.put("broken", new ItemStack(GraveItems.BROKEN_SWORD));
        return swords;
    }
}
