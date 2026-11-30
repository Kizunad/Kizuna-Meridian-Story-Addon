package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** 场景 stalls：用户的三座集市摊（面摊、药铺、兵刃货车摊）在平地上并排搭起，摊主各站柜台后，拍一张正面。 */
public final class MarketStallsClientTest implements ClientModInitializer {
    static final String SCENE = "stalls";
    private static final int LIMIT = 3600;
    private static final int SETTLE = 60;
    private static final int GAP = 13;
    private static final int BACK = 17;
    private static final int LIFT = 6;
    private static final int PAD = 24;
    private BlockPos middle;
    private int ticks;
    private int steady;
    private boolean built;
    private boolean done;

    @Override
    public void onInitializeClient() {
        if (SCENE.equals(System.getProperty("meridian.story.scene"))) {
            ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        }
    }

    private void tick(Minecraft client) {
        if (done) {
            return;
        }
        try {
            if (++ticks > LIMIT) {
                throw new IllegalStateException("取景超时");
            }
            var server = client.getSingleplayerServer();
            if (server == null || client.player == null || client.gui.overlay() != null) {
                return;
            }
            client.gui.toastManager().clear();
            if (!built) {
                var id = client.player.getUUID();
                built = server.submit(() -> build(server.getPlayerList().getPlayer(id))).join();
                return;
            }
            if (!client.levelRenderer.isSectionCompiledAndVisible(middle) || !client.levelRenderer.hasRenderedAllSections()
                    || ++steady < SETTLE) {
                return;
            }
            done = true;
            client.gui.hud.getChat().clearMessages(false /* clearSentHistory */);
            Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
                try (image) {
                    image.writeToFile(Path.of("../stalls-side-by-side.png"));
                    client.execute(() -> finish(client, ""));
                } catch (IOException failure) {
                    client.execute(() -> finish(client, failure.toString()));
                }
            });
        } catch (RuntimeException failure) {
            done = true;
            finish(client, failure.toString());
        }
    }

    private boolean build(ServerPlayer player) {
        if (player == null || CrisisEncounters.current(player).isEmpty()) {
            return false;
        }
        var level = player.level();
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        var feet = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, player.blockPosition());
        for (int x = -PAD; x <= PAD; x++) {
            for (int z = -PAD; z <= PAD; z++) {
                var floor = feet.offset(x, -1, z);
                level.setBlockAndUpdate(floor, Blocks.GRASS_BLOCK.defaultBlockState());
                for (int y = 1; y <= LIFT * 2; y++) {
                    level.setBlockAndUpdate(floor.above(y), Blocks.AIR.defaultBlockState());
                }
            }
        }
        middle = feet;
        int lane = -1;
        for (var variant : MarketStall.Variant.values()) {
            var site = feet.east(lane++ * GAP);
            if (!MarketStall.place(level, site, variant, Direction.SOUTH)) {
                throw new IllegalStateException("没搭成 " + variant);
            }
            var keeper = HumanoidVisitors.arrive(level, site, UUID.randomUUID(), Component.literal("摊主"),
                    EntityTypes.WANDERING_TRADER).orElseThrow();
            StoryPoses.tend(keeper, MarketStall.counter(level, site));
        }
        var eye = Vec3.atBottomCenterOf(feet.south(BACK)).add(0, LIFT, 0);
        player.teleportTo(eye.x, eye.y, eye.z);
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
        player.lookAt(Anchor.EYES, Vec3.atCenterOf(feet.above(2)));
        return true;
    }

    private void finish(Minecraft client, String error) {
        try {
            Files.writeString(Path.of("../clienttest-results.txt"), "success=" + error.isEmpty() + "\nerror=" + error);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        if (client.level != null) {
            client.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
        }
        client.stop();
    }
}
