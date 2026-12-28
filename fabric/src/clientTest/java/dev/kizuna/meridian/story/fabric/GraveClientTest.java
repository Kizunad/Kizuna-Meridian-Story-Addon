package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.fabric.client.ChatChoices;
import dev.kizuna.meridian.story.fabric.client.StoryInventory;
import dev.kizuna.inventoryui.client.InventoryUiClient;
import dev.kizuna.inventoryui.client.status.StatusIcons;
import dev.kizuna.inventoryui.status.StatusArrangement;
import dev.kizuna.inventoryui.workspace.UiVersion;
import dev.kizuna.meridian.humanoid.fabric.StoryRaidFixture;
import dev.kizuna.meridian.story.server.StoryProgress;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.gui.components.ChatComponent.ChatMethod;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.world.entity.LivingEntity;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import dev.kizuna.meridian.origin.fabric.client.OriginScreen;
import dev.kizuna.meridian.origin.fabric.client.StoryOriginCards;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

public final class GraveClientTest implements ClientModInitializer {
    private static final int READY = 45;
    private static final int SETTLE = 50;
    private static final int TIMEOUT = 5200;
    private static final BlockPos[] CAMERAS = {
            // 新冢：远景从西边山脚外看山腰的碑；碑前五格看碑；西山脚看「无名剑冢」告示牌。坐标相对碑心。
            new BlockPos(-26, 6, 6), new BlockPos(-6, 1, 2), new BlockPos(-25, -3, -2)
    };
    private static final BlockPos[] TARGETS = {
            new BlockPos(0, 1, 0), new BlockPos(0, 1, 0), new BlockPos(-19, -4, -2)
    };
    private static final String[] NAMES = {"entrance", "stone", "shelter", "inheritance", "origin",
            "notes", "homesick", "vigil", "visitor", "fragment", "directions"};
    private final ChatChoices choices = new ChatChoices();
    private int ticks;
    private int frame;
    private int wait;
    private boolean started;
    private boolean placed;
    private boolean capturing;
    private boolean done;
    private BlockPos landmark;
    /** 本镜位要拿在手里的东西已挪到的快捷栏格；-1 表示还没挪。 */
    private int held = -1;
    /** 拍出身卡前玩家用的那一版界面；拍完切回去，没切过是 null。 */
    private UiVersion usual;
    private static final int COURTYARD_EDGE = 8;
    private static final int CARD = 4;
    private static final int BOOK = 5;
    private static final int MELANCHOLY = 6;
    private static final int VIGIL = 7;
    private static final int VISITOR = 8;
    private static final int FRAGMENT = 9;
    private static final int DIRECTIONS = 10;
    private static final int ICON_HALF = 12;
    private static final int ABSENT_DAYS = 5;
    private static final int AWAY = 45;

    @Override
    public void onInitializeClient() {
        if ("grave".equals(System.getProperty("meridian.story.scene"))) {
            choices.listen();
            ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        }
    }

    private void tick(Minecraft client) {
        if (done || capturing) {
            return;
        }
        try {
            if (++ticks > TIMEOUT) {
                throw new IllegalStateException("等待祖冢取景超时，镜位 " + frame);
            }
            var server = client.getSingleplayerServer();
            if (server == null || client.player == null || client.gui.overlay() != null || ticks < READY) {
                return;
            }
            var who = client.player.getUUID();
            client.gui.toastManager().clear();
            if (!started) {
                started = server.submit(() -> start(server.getPlayerList().getPlayer(who))).join();
                return;
            }
            if (frame == NAMES.length) {
                finish(client, null);
                return;
            }
            if (frame == DIRECTIONS) {
                directions(client);
                return;
            }
            if (frame == CARD) {
                card(client);
                return;
            }
            if (usual != null) {
                // 出身卡拍完了：合上它，切回玩家缺省的那一版，后面的旧札、心绪图标照旧按那一版拍。
                client.gui.setScreen(null);
                InventoryUiClient.runtime().uiVersion(usual);
                usual = null;
            }
            if (frame >= BOOK) {
                if (frame == FRAGMENT) {
                    fragment(client);
                    return;
                }
                story(client);
                return;
            }
            if (!placed) {
                placed = server.submit(() -> camera(server.getPlayerList().getPlayer(who))).join();
                if (placed) {
                    client.gui.setScreen(null);
                    if (client.gui.hud.isHidden() != (frame < CAMERAS.length)) {
                        client.gui.hud.toggle();
                    }
                    if (frame == CAMERAS.length) {
                        client.gui.setScreen(new StoryInventory(client.player));
                    }
                }
            } else if (frame == 0 && !courtyardVisible(client)) {
                wait = 0;
            } else if (frame == CAMERAS.length && client.gui.screen() instanceof StoryInventory view
                    && !view.hover(client, "item.meridian_story.grave_sword")) {
                return;
            } else if (++wait >= SETTLE) {
                capture(client);
            }
        } catch (RuntimeException failure) {
            finish(client, failure.toString());
        }
    }

    private boolean courtyardVisible(Minecraft client) {
        var renderer = client.levelRenderer;
        return renderer.isSectionCompiledAndVisible(landmark) && renderer.hasRenderedAllSections()
                && renderer.isSectionCompiledAndVisible(landmark.west(COURTYARD_EDGE))
                && renderer.isSectionCompiledAndVisible(landmark.east(COURTYARD_EDGE));
    }

    private void card(Minecraft client) {
        if (!placed) {
            // 这一镜拍的是旧版出身界面的只读卡，而玩家缺省用新版（签筒）：先切到旧版再让服务端发卡。
            client.gui.setScreen(null);
            usual = StoryOriginCards.useClassic(client);
            client.player.connection.sendCommand("meridian body origin");
            placed = true;
        }
        if (client.gui.screen() instanceof OriginScreen screen && StoryOriginCards.chosen(screen, GraveVisits.ORIGIN)
                && ++wait >= SETTLE) {
            capture(client);
        }
    }

    private void story(Minecraft client) {
        var server = client.getSingleplayerServer();
        var owner = client.player.getUUID();
        var player = server.getPlayerList().getPlayer(owner);
        if (!placed) {
            client.gui.setScreen(null);
            if (frame == BOOK) {
                // 像玩家那样：先把旧札拿到手上，再右键翻开。遗物按空格发放，开局别的东西会把它挤到别的格。
                if (!wield(client, GraveItems.NOTES, "旧札")) {
                    return;
                }
                client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
            } else if (frame == VISITOR) {
                if (!server.submit(() -> greet(player)).join()) {
                    return;
                }
                client.gui.hud.getChat().openScreen(ChatMethod.MESSAGE, ChatScreen::new);
            } else {
                server.submit(() -> approach(player)).join();
            }
            placed = true;
            return;
        }
        if (frame == BOOK && !(client.gui.screen() instanceof BookViewScreen)) {
            return;
        }
        if (frame == VISITOR && !choices.locate(client)) {
            return;
        }
        if (frame == MELANCHOLY || frame == VIGIL) {
            boolean sad = client.player.hasEffect(GraveMood.EFFECT);
            if (sad != (frame == MELANCHOLY)) {
                return;
            }
            if (!(client.gui.screen() instanceof InventoryScreen)) {
                client.gui.setScreen(new InventoryScreen(client.player));
            }
            if (frame == MELANCHOLY && !hoverMood(client)) {
                return;
            }
        }
        if (++wait >= SETTLE) {
            capture(client);
        }
    }

    private static boolean hoverMood(Minecraft client) {
        var layout = StatusIcons.lastLayout();
        for (int i = 0; i < layout.slots().size(); i++) {
            if (layout.slots().get(i) instanceof StatusArrangement.Single single
                    && single.effect().id().equals("meridian_story:homesick")) {
                var cell = layout.cells().get(i);
                long window = client.getWindow().handle();
                double scale = client.getWindow().getGuiScale();
                double x = (cell.left() + ICON_HALF) * scale;
                double y = (cell.top() + ICON_HALF) * scale;
                var callback = GLFW.glfwSetCursorPosCallback(window, null);
                GLFW.glfwSetCursorPosCallback(window, callback);
                if (callback == null) {
                    GLFW.glfwSetCursorPos(window, x, y);
                } else {
                    callback.invoke(window, x, y);
                }
                return true;
            }
        }
        return false;
    }

    private void fragment(Minecraft client) {
        if (!placed) {
            choices.click(client);
            placed = true;
        }
        if (!client.player.getInventory().contains(stack -> stack.is(GraveItems.FRAGMENT))) {
            return;
        }
        if (!(client.gui.screen() instanceof StoryInventory inventory)) {
            client.gui.setScreen(new StoryInventory(client.player));
            return;
        }
        if (!inventory.hover(client, "item.meridian_story.grave_fragment")) {
            return;
        }
        if (++wait >= SETTLE) {
            capture(client);
        }
    }

    private void directions(Minecraft client) {
        if (!placed) {
            client.gui.setScreen(null);
            if (!wield(client, GraveItems.GUIDE, "路引")) {
                return;
            }
            client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
            placed = true;
        }
        var server = client.getSingleplayerServer();
        var stone = server.submit(() -> GraveSite.get(server.overworld()).anchor().orElseThrow()).join();
        var expected = Component.translatable("story.meridian_story.tomb.directions.way",
                stone.getX(), stone.getY(), stone.getZ(), JianghuBearings.way(client.player.blockPosition(), stone));
        if (choices.received(expected) && ++wait >= SETTLE) {
            capture(client);
        }
    }

    /** 服务端在背包里找到这样东西，不在快捷栏就和当前选中格对调，再选中它；等客户端手上同步成它才算拿好。 */
    private boolean wield(Minecraft client, Item item, String name) {
        if (held < 0) {
            var server = client.getSingleplayerServer();
            var who = client.player.getUUID();
            held = server.submit(() -> carry(server.getPlayerList().getPlayer(who), item, name)).join();
            return false;
        }
        return client.player.getInventory().getSelectedSlot() == held && client.player.getMainHandItem().is(item);
    }

    private static int carry(ServerPlayer player, Item item, String name) {
        var inventory = player.getInventory();
        int slot = -1;
        for (int i = 0; i < inventory.getContainerSize() && slot < 0; i++) {
            if (inventory.getItem(i).is(item)) {
                slot = i;
            }
        }
        String before = name + "在第 " + slot + " 格，选中第 " + inventory.getSelectedSlot() + " 格，手里是 "
                + player.getMainHandItem();
        System.out.println("[grave-client] " + before);
        if (slot < 0) {
            throw new IllegalStateException(name + "不在身上：" + before);
        }
        int target = slot;
        if (!Inventory.isHotbarSlot(slot)) {
            target = inventory.getSelectedSlot();
            var moved = inventory.getItem(slot);
            inventory.setItem(slot, inventory.getItem(target));
            inventory.setItem(target, moved);
        }
        inventory.setSelectedSlot(target);
        player.connection.send(new ClientboundSetHeldSlotPacket(target));
        return target;
    }

    private void approach(ServerPlayer player) {
        var site = GraveSite.get(player.level());
        var visitorSpot = site.guest().east(3);
        BlockPos feet;
        if (frame == MELANCHOLY) {
            feet = visitorSpot.east(AWAY);
            for (int day = 0; day < ABSENT_DAYS; day++) {
                StoryRaidFixture.passDay(player);
            }
        } else {
            feet = visitorSpot;
            var bodies = new StoryBodies();
            var body = bodies.read(player).orElseThrow();
            var progress = StoryProgress.read(body);
            var grave = progress.getGrave();
            int visits = grave.getVisits();
            while (!GraveVisits.lot(player, site, visits + 1).equals("friend")) {
                visits++;
            }
            var next = grave.toBuilder().setVisits(visits).build();
            bodies.write(player, body, progress.toBuilder().setGrave(next).build());
        }
        // 新冢在山腰：远处的点按那一列地表落脚；照旧面朝西看来客（来客站碑前五格）。
        player.level().getChunkAt(feet);
        feet = feet.atY(player.level().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                feet.getX(), feet.getZ()));
        var point = Vec3.atBottomCenterOf(feet);
        player.teleportTo(player.level(), point.x, point.y, point.z, Set.of(), 90, 0, true /* resetCamera */);
    }

    private static boolean greet(ServerPlayer player) {
        var body = new StoryBodies().read(player).orElseThrow();
        var grave = StoryProgress.read(body).getGrave();
        if (!(player.level().getEntity(GraveVisits.visitor(player, grave)) instanceof LivingEntity guest)) {
            return false;
        }
        player.setShiftKeyDown(true /* sneaking */);
        var result = UseEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND,
                guest, null);
        player.setShiftKeyDown(false /* sneaking */);
        return result.consumesAction();
    }

    private static boolean start(ServerPlayer player) {
        if (player == null || CrisisEncounters.current(player).isEmpty()) {
            return false;
        }
        var server = player.level().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "difficulty peaceful");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "meridian debug origin set " + player.getScoreboardName() + " " + GraveVisits.ORIGIN);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set day");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        return true;
    }

    private boolean camera(ServerPlayer player) {
        var site = GraveSite.get(player.level()).anchor();
        if (site.isEmpty() || !player.getInventory().contains(stack -> stack.is(GraveItems.GUIDE))) {
            return false;
        }
        if (frame >= CAMERAS.length) {
            player.setGameMode(GameType.SURVIVAL);
            return true;
        }
        var stone = site.get();
        landmark = stone;
        player.setGameMode(GameType.SPECTATOR);
        Vec3 feet = Vec3.atBottomCenterOf(stone.offset(CAMERAS[frame]));
        Vec3 eye = feet.add(0, player.getEyeHeight(), 0);
        Vec3 direction = Vec3.atCenterOf(stone.offset(TARGETS[frame])).subtract(eye);
        float yaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(direction.y, direction.horizontalDistance()));
        player.teleportTo(player.level(), feet.x, feet.y, feet.z, Set.of(), yaw, pitch, true /* resetCamera */);
        return true;
    }

    private void capture(Minecraft client) {
        capturing = true;
        Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                image.writeToFile(Path.of("../grave-" + NAMES[frame] + ".png"));
                client.execute(() -> {
                    frame++;
                    wait = 0;
                    held = -1;
                    placed = false;
                    capturing = false;
                });
            } catch (Exception failed) {
                client.execute(() -> finish(client, failed.toString()));
            }
        });
    }

    private void finish(Minecraft client, String error) {
        done = true;
        try {
            Files.writeString(Path.of("../clienttest-results.txt"), "success=" + (error == null) + "\nerror=" + error);
        } catch (IOException failed) {
            throw new java.io.UncheckedIOException(failed);
        }
        if (client.level != null) {
            client.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
        }
        client.stop();
    }
}
