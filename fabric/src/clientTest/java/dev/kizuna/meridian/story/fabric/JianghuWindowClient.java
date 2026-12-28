package dev.kizuna.meridian.story.fabric;

import dev.kizuna.inventoryui.client.BackpackWindows;
import dev.kizuna.inventoryui.client.InventoryUiClient;
import dev.kizuna.inventoryui.theme.BuiltinThemes;
import dev.kizuna.inventoryui.window.UiWindowManager;
import dev.kizuna.inventoryui.workspace.IconStyle;
import dev.kizuna.inventoryui.workspace.UiVersion;
import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.fabric.client.ChatChoices;
import dev.kizuna.meridian.story.fabric.client.JianghuModule;
import dev.kizuna.meridian.story.fabric.client.RumorWheelComponent;
import dev.kizuna.meridian.story.server.OriginGoals;
import dev.kizuna.meridian.story.server.RumorRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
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
import org.lwjgl.glfw.GLFW;

/**
 * 「江湖」窗实拍：一个没读过任何修炼卷的平常出身。
 * 先核对检视的入口对他锁着、「江湖」的入口开着，打开 E 背包拍入口列和「取向未定」那一行；
 * 窗口留着不关，在聊天里点问剑与资质、收两桩旧案，窗里要自己换成风评轮盘；
 * 再换三种名声、悬停中心画、把窗口拉大各拍一张，核对窗里的词；新版、旧版各拍一张；新版再换水墨、物品两种图标风格各拍一张，看入口列里那一格；
 * 旧版另外四套主题各拍一张，最后换成英文，旧版缺省大小、旧版最窄、新版各拍一张。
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
    private static final String WORD = "story.meridian_story.rumor.word.";
    /** 旧版除墨玉以外的四套主题。 */
    private static final List<String> THEMES = List.of(BuiltinThemes.XUAN_PAPER.id(), BuiltinThemes.XUAN_HUANG.id(),
            BuiltinThemes.DARK.id(), BuiltinThemes.LIGHT.id());
    private static final int LARGE_WIDTH = 380;
    private static final int LARGE_HEIGHT = 220;
    private static final int SMALL_WIDTH = 160;
    private static final int SMALL_HEIGHT = 160;

    /** 拍给人看的三种名声：缘由键用正式的，分值照着要到的那一段给。 */
    private enum Fame {
        CHIVALROUS("06-chivalrous", Band.CHIVALROUS, Map.of("fallen.rescued", 40, "bequest.delivered", 40,
                "fallen.escorted", 40)),
        RUTHLESS("07-ruthless", Band.RUTHLESS, Map.of("peddler.killed", -50, "fallen.wrested", -40,
                "fallen.marked", -30)),
        CROOKED("11-crooked", Band.CROOKED, Map.of("peddler.killed", -40)),
        /** 两边都满六个词，缺省窗口摆不下，右下角要说还有几个。褒贬交错着记，免得品德先顶到头。 */
        CROWDED("12-crowded", Band.NEUTRAL, Map.of("bequest.delivered", 60, "fallen.marked", -60,
                "fallen.rescued", 60, "peddler.killed", -60)),
        MIXED("08-mixed", Band.NEUTRAL, Map.of("fallen.rescued", 60, "bequest.delivered", 50,
                "peddler.killed", -60, "fallen.wrested", -45));

        final String shot;
        final Band band;
        final Map<String, Integer> deeds;

        Fame(String shot, Band band, Map<String, Integer> deeds) {
            this.shot = shot;
            this.band = band;
            this.deeds = new TreeMap<>(deeds);
        }
    }

    private enum Stage { START, BACKPACK, UNSET, UNSET_SHOT, PATH, APTITUDE, DEEDS, MODERN, MODERN_SHOT, HOVER,
        HOVER_SHOT, WORD, WORD_SHOT, FAME, FAME_SHOT, LARGE, LARGE_SHOT, INK, INK_SHOT, ITEM, ITEM_SHOT, CLASSIC, CLASSIC_SHOT,
        THEME, THEME_SHOT, ENGLISH, ENGLISH_SHOT,
        SMALL, SMALL_SHOT, ENGLISH_MODERN, ENGLISH_MODERN_SHOT, DONE }

    private final ChatChoices choices = new ChatChoices(WuxiaRoad.ACTION);
    private Stage stage = Stage.START;
    private int ticks;
    private int steady;
    private boolean capturing;
    private int fame;
    private int theme;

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
            case UNSET_SHOT -> window(client, "01-unset", List.of(PREFIX + "sheet.choose"), Stage.PATH);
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
            case MODERN_SHOT -> window(client, "02-modern", chosen(client), Stage.HOVER);
            case HOVER -> {
                point(client, wheel().portraitX(), wheel().portraitY());
                stage = Stage.HOVER_SHOT;
            }
            case HOVER_SHOT -> window(client, "09-hover", chosen(client), Stage.WORD);
            case WORD -> {
                var spoke = wheel().layout().spokes().getFirst();
                point(client, (int) (wheel().x() + spoke.centerX()), (int) (wheel().y() + spoke.centerY()));
                stage = Stage.WORD_SHOT;
            }
            case WORD_SHOT -> window(client, "13-word-hover", chosen(client), Stage.FAME);
            case FAME -> {
                point(client, 1, 1);
                if (onServer(client, player -> renown(player, Fame.values()[fame]))) {
                    stage = Stage.FAME_SHOT;
                }
            }
            case FAME_SHOT -> {
                var now = Fame.values()[fame];
                boolean last = fame == Fame.values().length - 1;
                if (window(client, now.shot, chosen(client), last ? Stage.LARGE : Stage.FAME)) {
                    check(chosen(client).contains(PREFIX + "band." + now.band.key), now + " 没落在该在的品德段");
                    fame++;
                }
            }
            case LARGE -> {
                // 拉大：十二个词以内都该摆得下，右边多出最近三笔。
                resize(LARGE_WIDTH, LARGE_HEIGHT);
                stage = Stage.LARGE_SHOT;
            }
            case LARGE_SHOT -> {
                if (window(client, "10-large", chosen(client), Stage.INK)) {
                    check(wheel().large(), "拉大以后轮盘没跟着大");
                    check(wheel().layout().dropped().isEmpty(), "拉大以后还有词摆不下 " + wheel().layout().dropped());
                }
            }
            case INK -> restyle(client, IconStyle.INK, Stage.INK_SHOT);
            case INK_SHOT -> window(client, "04-ink", chosen(client), Stage.ITEM);
            case ITEM -> restyle(client, IconStyle.ITEM, Stage.ITEM_SHOT);
            case ITEM_SHOT -> window(client, "05-item", chosen(client), Stage.CLASSIC);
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
            case CLASSIC_SHOT -> window(client, "03-classic", chosen(client), Stage.THEME);
            case THEME -> {
                runtime.theme(THEMES.get(theme));
                stage = Stage.THEME_SHOT;
            }
            case THEME_SHOT -> {
                String id = THEMES.get(theme);
                boolean last = theme == THEMES.size() - 1;
                if (window(client, "14-theme-" + id.substring(id.indexOf(':') + 1), chosen(client),
                        last ? Stage.ENGLISH : Stage.THEME)) {
                    theme++;
                }
            }
            case ENGLISH -> {
                // 换语言要重载资源；载入遮罩没撤之前 tick 不往下走。
                runtime.theme(BuiltinThemes.INK_JADE.id());
                client.getLanguageManager().setSelected("en_us");
                client.options.languageCode = "en_us";
                client.reloadResourcePacks();
                stage = Stage.ENGLISH_SHOT;
            }
            case ENGLISH_SHOT -> window(client, "15-english", chosen(client), Stage.SMALL);
            case SMALL -> {
                // 缩到最窄：底下一行放不下整句，右边只剩个数，不能和段名叠着。
                resize(SMALL_WIDTH, SMALL_HEIGHT);
                stage = Stage.SMALL_SHOT;
            }
            case SMALL_SHOT -> window(client, "16-english-small", chosen(client), Stage.ENGLISH_MODERN);
            case ENGLISH_MODERN -> {
                // 新版的窗口标题走翻译键；旧版整版界面的标题和按钮都是框架里写死的中文。
                if (++steady == 1) {
                    client.gui.setScreen(null);
                    runtime.uiVersion(UiVersion.MODERN);
                    client.gui.setScreen(new InventoryScreen(client.player));
                }
                if (steady < SETTLE) {
                    return;
                }
                runtime.open(JianghuModule.FEATURE, null);
                steady = 0;
                stage = Stage.ENGLISH_MODERN_SHOT;
            }
            case ENGLISH_MODERN_SHOT -> {
                if (window(client, "17-english-modern", chosen(client), Stage.DONE)) {
                    check("Jianghu".equals(runtime.title(open())), "英文界面的窗口标题 " + runtime.title(open()));
                }
            }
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

    private static UiWindowManager.WindowState open() {
        return InventoryUiClient.runtime().workspace().windowBar().stream()
                .filter(state -> state.key().windowType().equals(JianghuModule.WINDOW)).findFirst()
                .orElseThrow(() -> new IllegalStateException("工作区里没有江湖窗"));
    }

    private static void resize(int width, int height) {
        check(InventoryUiClient.runtime().workspace().windows().resize(open().key(), Integer.toString(width),
                Integer.toString(height)), "江湖窗改不了大小");
    }

    private static RumorWheelComponent wheel() {
        return JianghuModule.wheel().orElseThrow(() -> new IllegalStateException("江湖窗里没有风评轮盘"));
    }

    /** 选了路以后窗里该有的：照服务端账本算出来的那几个风评词，再一行品德段。 */
    private static List<String> chosen(Minecraft client) {
        var server = client.getSingleplayerServer();
        var id = client.player.getUUID();
        var journey = server.submit(() -> StoryChat.wuxia.records.read(server.getPlayerList().getPlayer(id))).join()
                .orElseThrow(() -> new IllegalStateException("读不到江湖账"));
        var words = RumorRules.words(journey,
                RumorRules.seed(id.getMostSignificantBits(), id.getLeastSignificantBits()));
        check(!words.isEmpty(), "选了路还一个风评词都没有");
        return Stream.concat(words.stream().map(word -> WORD + word.id()),
                Stream.of(PREFIX + "band." + Band.of(journey.getMorality()).key)).toList();
    }

    /** 账本清空，照这种名声重记几笔。 */
    private static boolean renown(ServerPlayer player, Fame fame) {
        return StoryChat.wuxia.records.change(player, (journey, day) -> {
            var next = journey.toBuilder().clearLedger().clearRecent().clearStreaks().setMorality(0).build();
            for (var deed : fame.deeds.entrySet()) {
                next = WuxiaRules.record(next, new WuxiaRules.Deed("window", deed.getKey(), deed.getValue(),
                        deed.getKey(), "", false /* quiet */), day).orElseThrow();
            }
            return Optional.of(next);
        });
    }

    private static void point(Minecraft client, int x, int y) {
        long window = client.getWindow().handle();
        double scale = client.getWindow().getGuiScale();
        var callback = GLFW.glfwSetCursorPosCallback(window, null);
        GLFW.glfwSetCursorPosCallback(window, callback);
        callback.invoke(window, x * scale, y * scale);
    }

    private boolean window(Minecraft client, String name, List<String> expected, Stage next) {
        if (++steady < SETTLE) {
            return false;
        }
        var rows = JianghuModule.shown().orElseThrow(() -> new IllegalStateException("江湖窗没开 " + name));
        var keys = rows.stream().map(JianghuWindowClient::key).toList();
        // 平常出身的目标那一段排在品德上面：还没透露，只有来历一句和指向拳师的「起步」。
        var all = Stream.concat(GOAL_ROWS.stream(), expected.stream()).toList();
        check(keys.equals(all), name + " 江湖窗的行 " + keys);
        // 底下一行两段字叠着时这里直接报错。
        JianghuModule.wheel().ifPresent(RumorWheelComponent::footTexts);
        steady = 0;
        shoot(client, name, next);
        return true;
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
