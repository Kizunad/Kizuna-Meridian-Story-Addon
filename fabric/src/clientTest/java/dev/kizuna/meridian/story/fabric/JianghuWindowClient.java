package dev.kizuna.meridian.story.fabric;

import dev.kizuna.inventoryui.client.BackpackWindows;
import dev.kizuna.inventoryui.client.InventoryUiClient;
import dev.kizuna.inventoryui.workspace.IconStyle;
import dev.kizuna.inventoryui.workspace.UiVersion;
import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.fabric.client.ChatChoices;
import dev.kizuna.meridian.story.fabric.client.JianghuModule;
import dev.kizuna.meridian.story.server.OriginGoals;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

/**
 * 「江湖」窗实拍：一个没读过任何修炼卷的平常出身。
 * 先核对检视的入口对他锁着、「江湖」的入口开着，打开 E 背包拍入口列和「取向未定」那一行；
 * 窗口留着不关，在聊天里点问剑与资质、收两桩旧案，窗里要自己换成品德、取向和最近缘由；
 * 新版、旧版各拍一张，核对窗里的几行字；新版再换水墨、物品两种图标风格各拍一张，看入口列里那一格。
 */
public final class JianghuWindowClient implements ClientModInitializer {
    private static final String SCENE = "jianghu_window";
    /** 检视 · 肌肉：要读过内观卷才开，拿它当「这个人确实什么卷都没读」的对照。 */
    private static final String LOCKED_FEATURE = "meridian_ui:muscles";
    private static final String PREFIX = "story.meridian_story.wuxia.";
    private static final List<String> GOAL_ROWS = List.of(OriginGoals.hookKey(OriginGoals.ORDINARY),
            OriginGoals.openingKey(OriginGoals.ORDINARY, OriginGoals.FIST));
    private static final int LIMIT = 6000;
    private static final int SETTLE = 40;
    /**
     * 定了取向、收了两桩旧案以后窗里的七行：品德和段名、刻度、取向和资质、「最近」、三笔缘由。
     * 选取向本身就记一笔「动身」，所以是三笔：动身、放过少年、还镖箱，先后照入账的次序。
     */
    private static final List<String> CHOSEN = List.of(PREFIX + "sheet.morality", PREFIX + "sheet.gauge.evil",
            PREFIX + "sheet.aptitude", PREFIX + "sheet.recent", PREFIX + "deed.opening", PREFIX + "deed.debt.spared",
            PREFIX + "deed.escort_cart.returned");
    private enum Stage { START, BACKPACK, UNSET, UNSET_SHOT, PATH, APTITUDE, DEEDS, MODERN, MODERN_SHOT, INK, INK_SHOT,
        ITEM, ITEM_SHOT, CLASSIC, CLASSIC_SHOT, DONE }

    private final ChatChoices choices = new ChatChoices(WuxiaRoad.ACTION);
    private Stage stage = Stage.START;
    private int ticks;
    private int steady;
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
                throw new IllegalStateException("江湖窗取景超时 " + stage);
            }
            if (client.getSingleplayerServer() == null || client.player == null || client.gui.overlay() != null) {
                return;
            }
            client.gui.toastManager().clear();
            step(client);
        } catch (RuntimeException failed) {
            finish(client, failed.toString());
        }
    }

    private void step(Minecraft client) {
        var runtime = InventoryUiClient.runtime();
        switch (stage) {
            case START -> {
                if (onServer(client, JianghuWindowClient::start)) {
                    stage = Stage.BACKPACK;
                }
            }
            case BACKPACK -> {
                // 没读过卷：检视锁着，江湖开着。然后打开真的 E 背包，入口列里要有江湖这一格。
                check(!runtime.workspace().canOpen(LOCKED_FEATURE), "对照的检视入口没锁，这个人读过卷了");
                check(runtime.workspace().canOpen(JianghuModule.FEATURE), "江湖入口对没读过卷的人锁着");
                runtime.uiVersion(UiVersion.MODERN);
                client.gui.setScreen(new InventoryScreen(client.player));
                steady = 0;
                stage = Stage.UNSET;
            }
            case UNSET -> {
                if (++steady < SETTLE) {
                    return;
                }
                check(BackpackWindows.entryBounds(client.gui.screen(), JianghuModule.FEATURE).isPresent(),
                        "E 背包的入口列里没有江湖这一格");
                runtime.open(JianghuModule.FEATURE, null);
                steady = 0;
                stage = Stage.UNSET_SHOT;
            }
            case UNSET_SHOT -> window(client, "01-unset", List.of(PREFIX + "sheet.unset"), Stage.PATH);
            case PATH, APTITUDE -> {
                // 背包还开着就先合上；江湖窗留在工作区里不关，后面账一变它要自己重摆。
                if (client.gui.screen() instanceof InventoryScreen) {
                    client.gui.setScreen(null);
                    return;
                }
                if (choices.offered() && choices.locate(client)) {
                    choices.click(client);
                    client.gui.setScreen(null);
                    stage = stage == Stage.PATH ? Stage.APTITUDE : Stage.DEEDS;
                }
            }
            case DEEDS -> {
                if (onServer(client, JianghuWindowClient::deeds)) {
                    stage = Stage.MODERN;
                }
            }
            case MODERN -> {
                runtime.uiVersion(UiVersion.MODERN);
                client.gui.setScreen(new InventoryScreen(client.player));
                steady = 0;
                stage = Stage.MODERN_SHOT;
            }
            case MODERN_SHOT -> window(client, "02-modern", CHOSEN, Stage.INK);
            case INK -> restyle(client, IconStyle.INK, Stage.INK_SHOT);
            case INK_SHOT -> window(client, "04-ink", CHOSEN, Stage.ITEM);
            case ITEM -> restyle(client, IconStyle.ITEM, Stage.ITEM_SHOT);
            case ITEM_SHOT -> window(client, "05-item", CHOSEN, Stage.CLASSIC);
            case CLASSIC -> {
                // 旧版没有入口列，从工作区正式入口开。图标风格先放回缺省，别留在偏好里。
                check(runtime.missingIcons().stream().noneMatch(missing -> missing.getPath().endsWith("/jianghu.png")),
                        "有图标风格缺江湖入口的图 " + runtime.missingIcons());
                runtime.iconStyle(IconStyle.DEFAULT);
                client.gui.setScreen(null);
                runtime.uiVersion(UiVersion.CLASSIC);
                runtime.openWorkspace();
                runtime.open(JianghuModule.FEATURE, null);
                steady = 0;
                stage = Stage.CLASSIC_SHOT;
            }
            case CLASSIC_SHOT -> window(client, "03-classic", CHOSEN, Stage.DONE);
            default -> { }
        }
    }

    /** 换一种图标风格：背包合上再开，入口列按新风格重摆；江湖窗留在工作区里。 */
    private void restyle(Minecraft client, IconStyle style, Stage next) {
        if (client.gui.screen() instanceof InventoryScreen) {
            client.gui.setScreen(null);
            return;
        }
        InventoryUiClient.runtime().iconStyle(style);
        client.gui.setScreen(new InventoryScreen(client.player));
        steady = 0;
        stage = next;
    }

    private void window(Minecraft client, String name, List<String> expected, Stage next) {
        if (++steady < SETTLE) {
            return;
        }
        var rows = JianghuModule.shown().orElseThrow(() -> new IllegalStateException("江湖窗没开 " + name));
        var keys = rows.stream().map(JianghuWindowClient::key).toList();
        // 平常出身的目标那一段排在品德上面：还没透露，只有来历一句和指向拳师的「起步」。
        var all = Stream.concat(GOAL_ROWS.stream(), expected.stream()).toList();
        check(keys.equals(all), name + " 江湖窗的行 " + keys);
        steady = 0;
        shoot(client, name, next);
    }

    /** 一行字的语言键；刻度那行是几段拼起来的，取第一段的键；「动身」那笔随选的取向不同，只留到 opening 为止。 */
    private static String key(Component text) {
        if (text.getContents() instanceof TranslatableContents translatable) {
            String key = translatable.getKey();
            return key.startsWith(PREFIX + "deed.opening.") ? PREFIX + "deed.opening" : key;
        }
        return text.getSiblings().stream().map(JianghuWindowClient::key).filter(found -> !found.isEmpty())
                .findFirst().orElse("");
    }

    private static boolean onServer(Minecraft client, java.util.function.Predicate<ServerPlayer> change) {
        var server = client.getSingleplayerServer();
        var id = client.player.getUUID();
        return server.submit(() -> change.test(server.getPlayerList().getPlayer(id))).join();
    }

    private static boolean start(ServerPlayer player) {
        // 经正式出身命令落定平常出身；不解锁任何修炼进度，取向入口由剧情在聊天里给出。
        if (player == null || CrisisEncounters.current(player).isEmpty()) {
            return false;
        }
        var server = player.level().getServer();
        var commands = server.getCommands();
        var source = server.createCommandSourceStack();
        commands.performPrefixedCommand(source, "gamerule spawn_monsters false");
        commands.performPrefixedCommand(source, "time set noon");
        player.setGameMode(GameType.SURVIVAL);
        commands.performPrefixedCommand(source, "meridian debug origin set " + player.getScoreboardName()
                + " meridian_story:ordinary");
        return true;
    }

    private static boolean deeds(ServerPlayer player) {
        // 取向落定以后，两桩旧案按正式收场入账：放过少年、原镖箱交到货主手里。
        if (StoryChat.wuxia.records.read(player).filter(journey -> !journey.getPath().isEmpty()).isEmpty()) {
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

    private static void check(boolean ok, String why) {
        if (!ok) {
            throw new IllegalStateException(why);
        }
    }

    private void shoot(Minecraft client, String name, Stage next) {
        capturing = true;
        Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                image.writeToFile(Path.of("../jianghu-window-" + name + ".png"));
                client.execute(() -> {
                    capturing = false;
                    if (next == Stage.DONE) {
                        finish(client, null);
                    } else {
                        stage = next;
                    }
                });
            } catch (Exception failure) {
                client.execute(() -> finish(client, failure.toString()));
            }
        });
    }

    private void finish(Minecraft client, String error) {
        stage = Stage.DONE;
        try {
            Files.writeString(Path.of("../clienttest-results.txt"), "success=" + (error == null) + "\nerror=" + error);
        } catch (java.io.IOException invalid) {
            throw new java.io.UncheckedIOException(invalid);
        }
        if (client.level != null) {
            client.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
        }
        client.stop();
    }
}
