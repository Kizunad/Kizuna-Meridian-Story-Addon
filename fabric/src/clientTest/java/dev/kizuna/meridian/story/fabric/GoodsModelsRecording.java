package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 镖箱、崖上黑花的立体模型实拍：崖顶那株方块近景；手里拿镖箱（第三人称正面）；手里一朵、两朵；
 * 地上掉的镖箱、一朵、一对。图在 {@code ../goods-shots/}。
 * 跑法：{@code -PstoryScene=goods-models}。
 */
public final class GoodsModelsRecording implements FabricClientGameTest {
    private static final String SCENE = "goods-models";
    private static final Path ROOT = Path.of("../goods-shots");
    private static final int WIDTH = 1200;
    private static final int HEIGHT = 800;
    private static final int GROUND_Y = 65;
    private static final BlockPos FLOWER = new BlockPos(0, GROUND_Y, 6);

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            Files.createDirectories(ROOT);
            host.runCommand("fill -16 64 -16 16 80 16 air");
            host.runCommand("fill -16 64 -16 16 64 16 grass_block");
            host.runCommand("time set noon");
            host.runCommand("weather clear");
            host.runCommand("gamerule advance_time false");
            host.runOnServer(server -> {
                var level = server.overworld();
                level.setBlockAndUpdate(FLOWER, CliffFlower.state());
                isTrue(level.getBlockState(FLOWER).is(CliffFlower.BLOCK), "新方块没放下");
                var player = player(server);
                player.setGameMode(GameType.CREATIVE);
                player.getAbilities().flying = false;
                player.getInventory().clearContent();
            });
            context.runOnClient(client -> {
                client.gui.setScreen(null);
                client.options.setCameraType(CameraType.FIRST_PERSON);
                client.options.fov().set(40);
            });
            // 一 崖上的黑花方块近景：花在玩家南边（z 更大），朝南看是 yaw 0。
            look(context, host, 0.5, GROUND_Y, 3.2, 0, 20);
            shot(context, "1-block-flower");
            // 二 手里拿镖箱、一朵、两朵：第三人称正面，镜头在玩家前方看回来。
            hold(host, crate());
            front(context, host);
            shot(context, "2-held-crate");
            hold(host, flower(1));
            shot(context, "3-held-flower");
            hold(host, flower(2));
            shot(context, "4-held-flower-pair");
            // 三 地上掉的一件、一朵、一对：第一人称俯看地面。
            hold(host, ItemStack.EMPTY);
            context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));
            host.runOnServer(server -> {
                drop(server, crate(), -1.2);
                drop(server, flower(1), 0.0);
                drop(server, flower(2), 1.2);
            });
            look(context, host, 0.0, GROUND_Y, -3.0, 0, 30);
            context.waitTicks(20);
            shot(context, "5-dropped");
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static ItemStack crate() {
        var stack = new ItemStack(Items.CHEST);
        stack.set(DataComponents.CUSTOM_NAME, Component.translatable("story.meridian_story.escort_cart.crate"));
        return StoryIcons.apply(stack);
    }

    private static ItemStack flower(int count) {
        var stack = new ItemStack(Items.WITHER_ROSE, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.translatable("story.meridian_story.herb.flower"));
        return StoryIcons.apply(stack);
    }

    private static void drop(net.minecraft.server.MinecraftServer server, ItemStack stack, double x) {
        var level = server.overworld();
        var item = new ItemEntity(level, x, GROUND_Y + 0.1, 0.0, stack, 0, 0, 0);
        item.setNoGravity(false);
        item.setUnlimitedLifetime();
        item.setPickUpDelay(Short.MAX_VALUE);
        level.addFreshEntity(item);
    }

    private static void hold(net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext host, ItemStack stack) {
        host.runOnServer(server -> player(server).setItemInHand(InteractionHand.MAIN_HAND, stack));
    }

    private static void look(ClientGameTestContext context, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext host,
                             double x, double y, double z, float yaw, float pitch) {
        host.runCommand("tp @a " + x + " " + y + " " + z + " " + yaw + " " + pitch);
        context.waitTicks(20);
    }

    private static void front(ClientGameTestContext context, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext host) {
        look(context, host, 0.5, GROUND_Y, -3.0, 0, 0);
        context.runOnClient(client -> client.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
        context.waitTicks(10);
    }

    private static void shot(ClientGameTestContext context, String name) {
        context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false));
        context.waitTicks(8);
        context.runOnClient(client -> {
            isTrue(client.gui.screen() == null, "画面被界面挡住 %s", client.gui.screen());
            ClientFrames.capture(client, ROOT.resolve(name + ".png"), WIDTH, HEIGHT);
        });
        context.waitTicks(5);
    }

    private static ServerPlayer player(net.minecraft.server.MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }
}
