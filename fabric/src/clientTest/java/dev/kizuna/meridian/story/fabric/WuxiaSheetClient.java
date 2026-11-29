package dev.kizuna.meridian.story.fabric;

import dev.kizuna.inventoryui.client.InventoryUiClient;
import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.fabric.client.ChatChoices;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

/**
 * 人物页实拍：选完出身在聊天里接到取向入口，点问剑与资质，再收两桩旧案入账，
 * 打开新版界面的「检视 · 体表」，截下体表正文下方的品德、段名、资质和最近三笔缘由。
 */
public final class WuxiaSheetClient implements ClientModInitializer {
    private static final String SCENE = "wuxia_sheet";
    private static final String BODY = "meridian_ui:body";
    private static final int LIMIT = 6000;
    private static final int SETTLE = 60;
    private enum Stage { START, PATH, APTITUDE, DEEDS, OPEN, SHOT, DONE }

    private final ChatChoices choices = new ChatChoices(WuxiaRoad.ACTION);
    private Stage stage = Stage.START;
    private int ticks;
    private int wait;
    private boolean capturing;

    @Override
    public void onInitializeClient() {
        if (SCENE.equals(System.getProperty("meridian.story.scene"))) {
            choices.listen();
            ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        }
    }

    private void tick(Minecraft client) {
        if (stage == Stage.DONE || capturing) {
            return;
        }
        try {
            if (++ticks > LIMIT) {
                throw new IllegalStateException("人物页取景超时 " + stage);
            }
            var server = client.getSingleplayerServer();
            if (server == null || client.player == null || client.gui.overlay() != null) {
                return;
            }
            client.gui.toastManager().clear();
            var id = client.player.getUUID();
            switch (stage) {
                case START -> {
                    if (server.submit(() -> start(server.getPlayerList().getPlayer(id))).join()) {
                        boolean chosen = server.submit(() -> StoryChat.wuxia.records
                                .read(server.getPlayerList().getPlayer(id))
                                .filter(journey -> !journey.getPath().isEmpty()).isPresent()).join();
                        stage = chosen ? Stage.DEEDS : Stage.PATH;
                    }
                }
                case PATH, APTITUDE -> {
                    if (choices.offered() && choices.locate(client)) {
                        choices.click(client);
                        client.gui.setScreen(null);
                        stage = stage == Stage.PATH ? Stage.APTITUDE : Stage.DEEDS;
                    }
                }
                case DEEDS -> {
                    if (server.submit(() -> deeds(server.getPlayerList().getPlayer(id))).join()) {
                        stage = Stage.OPEN;
                    }
                }
                case OPEN -> {
                    var runtime = InventoryUiClient.runtime();
                    runtime.openWorkspace();
                    runtime.open(BODY, null);
                    wait = 0;
                    stage = Stage.SHOT;
                }
                case SHOT -> {
                    if (++wait > SETTLE) {
                        capture(client);
                    }
                }
                default -> { }
            }
        } catch (RuntimeException failed) {
            finish(client, failed.toString());
        }
    }

    private boolean start(ServerPlayer player) {
        // 经正式出身命令落定，选卡后的取向入口由剧情在聊天里给出。
        if (player == null || CrisisEncounters.current(player).isEmpty()) {
            return false;
        }
        var server = player.level().getServer();
        var commands = server.getCommands();
        var source = server.createCommandSourceStack();
        commands.performPrefixedCommand(source, "gamerule spawn_monsters false");
        commands.performPrefixedCommand(source, "time set noon");
        player.setGameMode(GameType.SURVIVAL);
        // 体表窗要先解锁内观，照正式指令解锁，界面才显示正文。
        commands.performPrefixedCommand(source, "execute as " + player.getScoreboardName()
                + " run meridian progression unlock");
        commands.performPrefixedCommand(source, "meridian debug origin set " + player.getScoreboardName()
                + " meridian_story:ordinary");
        return true;
    }

    private boolean deeds(ServerPlayer player) {
        // 两桩旧案按正式收场入账：放过少年 +10，原镖箱交到货主手里 +10。
        var journey = StoryChat.wuxia.records.read(player);
        if (journey.filter(value -> !value.getPath().isEmpty()).isEmpty()) {
            return false;
        }
        var store = new StoryStore();
        store.ready(player, "meridian_story:ordinary");
        var events = new MountainEncounters(store);
        close(player, store, events, FathersDebt.KIND, Optional.empty(), "spared");
        close(player, store, events, EscortCart.KIND, Optional.of("owner"), "withdraw");
        return true;
    }

    private static void close(ServerPlayer player, StoryStore store, MountainEncounters events, String kind,
                              Optional<String> holder, String ending) {
        var road = store.read(player).map(view -> view.progress().getRoadside())
                .orElseThrow(() -> new IllegalStateException("读不到剧情进度"));
        var scene = MountainEncounters.scene(player, road, kind, player.blockPosition());
        holder.ifPresent(scene::setCrateHolder);
        var c = scene.build();
        if (!events.open(player, road, c) || !events.end(player, c, ending, "", 0)) {
            throw new IllegalStateException("旧案没能收场 " + kind);
        }
    }

    private void capture(Minecraft client) {
        capturing = true;
        Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                image.writeToFile(Path.of("../wuxia-sheet.png"));
                client.execute(() -> finish(client, null));
            } catch (Exception failed) {
                client.execute(() -> finish(client, failed.toString()));
            }
        });
    }

    private void finish(Minecraft client, String error) {
        stage = Stage.DONE;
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
