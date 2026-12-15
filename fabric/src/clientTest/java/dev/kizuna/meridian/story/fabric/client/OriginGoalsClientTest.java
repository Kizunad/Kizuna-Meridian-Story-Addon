package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.inventoryui.client.InventoryUiClient;
import dev.kizuna.inventoryui.workspace.UiVersion;
import dev.kizuna.meridian.origin.fabric.Origins;
import dev.kizuna.meridian.origin.fabric.client.StoryOriginCards;
import dev.kizuna.meridian.story.fabric.GoalsFixture;
import dev.kizuna.meridian.story.server.OriginGoals;
import dev.kizuna.meridian.technique.fabric.client.ScreenBanner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerPlayer;

/**
 * 出身长线实拍（守墓人）：新版签筒里立着三支剧情出身的签，点守墓人那支看签文（名字、一句来历），「就是它」定下；
 * 透露以前打开「江湖」窗，目标那一段只有钩子一行；服务端记成已透露，截「目标初显」横幅；
 * 再记村里那桩旧闻听过了，截阶段横幅；最后在新版、旧版的 E 界面各打开一次「江湖」窗截图，
 * 核对最上面目标那一段的几行字，下面紧接着是品德那一段。
 */
public final class OriginGoalsClientTest implements ClientModInitializer {
    private static final String SCENE = "origin_goals";
    private enum Stage { CARDS, LOOK, PAPER, CHOOSE, CHOSEN, HIDDEN, HIDDEN_SHOT, REVEAL, REVEAL_BANNER, RUMOR, RUMOR_BANNER,
        MODERN, MODERN_SHOT, CLASSIC, CLASSIC_SHOT, DONE }
    private static final int TIMEOUT = 6000;
    private static final int FRAMES = 5;
    private static final int SETTLE = 12;
    /** 横幅淡入要十刻，停在正中再拍。 */
    private static final int BANNER_SETTLE = 24;
    private static final int WINDOW_SETTLE = 40;
    private static final String ORIGIN = OriginGoals.GRAVE_KEEPER;
    private static final String SHEET_PREFIX = "story.meridian_story.wuxia.sheet.";
    private static final Set<String> CARDS = Set.of(OriginGoals.ORDINARY, OriginGoals.LONE_STAR,
            OriginGoals.GRAVE_KEEPER);
    private Stage stage = Stage.CARDS;
    private int ticks;
    private int frames;
    private int steady;
    private boolean capturing;
    /** 定白天、关刷怪只做一次，免得每刻重跑、回显刷满聊天栏拍进图里。只在服务端线程上读写。 */
    private boolean settled;

    @Override
    public void onInitializeClient() {
        if (SCENE.equals(System.getProperty("meridian.story.scene"))) {
            ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
                frames = 0;
                ScreenEvents.afterExtract(screen).register((drawn, graphics, x, y, delta) -> frames++);
            });
            ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        }
    }

    private void tick(Minecraft client) {
        if (capturing || stage == Stage.DONE) {
            return;
        }
        try {
            if (++ticks > TIMEOUT) {
                throw new IllegalStateException("目标实拍超时 " + stage);
            }
            if (client.player == null || client.getSingleplayerServer() == null || client.gui.overlay() != null) {
                return;
            }
            client.gui.toastManager().clear();
            step(client);
        } catch (RuntimeException failed) {
            finish(client, failed.toString());
        }
    }

    private void step(Minecraft client) {
        switch (stage) {
            case CARDS -> {
                if (frames >= FRAMES && StoryOriginCards.lotsDealt(client.gui.screen(), CARDS)) {
                    capture(client, "01-cards", Stage.LOOK);
                }
            }
            case LOOK -> {
                StoryOriginCards.lookAtLot(client.gui.screen(), ORIGIN);
                stage = Stage.PAPER;
            }
            case PAPER -> {
                if (StoryOriginCards.lotPaperOpen(client.gui.screen())) {
                    capture(client, "01-paper", Stage.CHOOSE);
                }
            }
            case CHOOSE -> {
                StoryOriginCards.settleLot(client.gui.screen());
                stage = Stage.CHOSEN;
            }
            case CHOSEN -> chosen(client);
            case HIDDEN -> open(UiVersion.MODERN, Stage.HIDDEN_SHOT);
            case HIDDEN_SHOT -> window(client, "02-hidden", List.of(OriginGoals.hookKey(ORIGIN)), "", Stage.REVEAL);
            case REVEAL -> {
                client.gui.setScreen(null);
                if (onServer(client, GoalsFixture::reveal)) {
                    stage = Stage.REVEAL_BANNER;
                }
            }
            case REVEAL_BANNER -> banner(client, "screen.meridian_story.goal.revealed", OriginGoals.goalKey(ORIGIN),
                    "03-revealed", Stage.RUMOR);
            case RUMOR -> {
                if (!ScreenBanner.active() && onServer(client, GoalsFixture::hearRumor)) {
                    stage = Stage.RUMOR_BANNER;
                }
            }
            case RUMOR_BANNER -> banner(client, "screen.meridian_story.goal.banner",
                    OriginGoals.stageKey(ORIGIN, "rumor"), "04-banner", Stage.MODERN);
            case MODERN -> open(UiVersion.MODERN, Stage.MODERN_SHOT);
            case MODERN_SHOT -> window(client, "05-modern", revealedRows(), "taught", Stage.CLASSIC);
            case CLASSIC -> {
                client.gui.setScreen(null);
                open(UiVersion.CLASSIC, Stage.CLASSIC_SHOT);
            }
            case CLASSIC_SHOT -> window(client, "06-classic", revealedRows(), "taught", Stage.DONE);
            default -> { }
        }
    }

    private static List<String> revealedRows() {
        return List.of(OriginGoals.goalKey(ORIGIN), OriginGoals.stageKey(ORIGIN, "rumor"),
                OriginGoals.stageKey(ORIGIN, "duel"), "screen.meridian_story.goal.current");
    }

    private static boolean onServer(Minecraft client, java.util.function.Predicate<ServerPlayer> change) {
        var server = client.getSingleplayerServer();
        var id = client.player.getUUID();
        return server.submit(() -> change.test(server.getPlayerList().getPlayer(id))).join();
    }

    private void chosen(Minecraft client) {
        // 等签筒盖完印自己合上、服务端落定守墓人并发来目标基线（还没透露），再关掉盖印后接着开的界面。
        if (StoryOriginCards.lotsOpen(client.gui.screen())) {
            return;
        }
        var server = client.getSingleplayerServer();
        var id = client.player.getUUID();
        boolean chosen = server.submit(() -> {
            var player = server.getPlayerList().getPlayer(id);
            boolean keeper = Origins.chosen(player).filter(origin -> origin.id().toString().equals(ORIGIN))
                    .isPresent();
            if (keeper && !settled) {
                settled = true;
                var commands = server.getCommands();
                var source = server.createCommandSourceStack().withSuppressedOutput();
                commands.performPrefixedCommand(source, "gamerule spawn_monsters false");
                commands.performPrefixedCommand(source, "time set noon");
            }
            return keeper;
        }).join();
        var goals = StoryGoals.current();
        if (chosen && goals.present()) {
            check(goals.origin().equals(ORIGIN) && !goals.revealed() && goals.done().isEmpty(),
                    "选完出身的目标基线 " + goals);
            client.gui.setScreen(null);
            stage = Stage.HIDDEN;
        }
    }

    private void banner(Minecraft client, String title, String headline, String name, Stage next) {
        var shown = ScreenBanner.showing();
        if (shown.isEmpty()) {
            return;
        }
        check(key(shown.get().title()).equals(title) && key(shown.get().headline()).equals(headline),
                name + " 横幅不对 " + shown.get());
        if (++steady >= BANNER_SETTLE) {
            steady = 0;
            shoot(client, name, next);
        }
    }

    private void open(UiVersion version, Stage next) {
        if (ScreenBanner.active()) {
            return;
        }
        var runtime = InventoryUiClient.runtime();
        runtime.uiVersion(version);
        runtime.openWorkspace();
        runtime.open(JianghuModule.FEATURE, null);
        steady = 0;
        stage = next;
    }

    private void window(Minecraft client, String name, List<String> expected, String current, Stage next) {
        if (++steady < WINDOW_SETTLE) {
            return;
        }
        var rows = JianghuModule.shown().orElseThrow(() -> new IllegalStateException("江湖窗没开 " + name));
        var keys = rows.stream().map(OriginGoalsClientTest::key).toList();
        // 目标那一段在最上；紧跟着的下一行属于品德那一段，说明目标段没有多出行来。
        check(keys.size() > expected.size() && keys.subList(0, expected.size()).equals(expected)
                && keys.get(expected.size()).startsWith(SHEET_PREFIX), name + " 江湖窗的行 " + keys);
        if (!current.isEmpty()) {
            var now = (TranslatableContents) rows.get(expected.size() - 1).getContents();
            check(key((Component) now.getArgs()[0]).equals(OriginGoals.stageKey(ORIGIN, current)),
                    name + " 当前阶段不是 " + current);
        }
        steady = 0;
        shoot(client, name, next);
    }

    /** 一行字的语言键：打勾的那行是「✔ 」后面接一段可译文字。 */
    private static String key(Component text) {
        if (text.getContents() instanceof TranslatableContents translatable) {
            return translatable.getKey();
        }
        return text.getSiblings().stream().map(OriginGoalsClientTest::key).filter(found -> !found.isEmpty())
                .findFirst().orElse("");
    }

    private static void check(boolean ok, String why) {
        if (!ok) {
            throw new IllegalStateException(why);
        }
    }

    private void capture(Minecraft client, String name, Stage next) {
        if (++steady < SETTLE) {
            return;
        }
        steady = 0;
        shoot(client, name, next);
    }

    private void shoot(Minecraft client, String name, Stage next) {
        capturing = true;
        Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                image.writeToFile(Path.of("../origin-goals-" + name + ".png"));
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
