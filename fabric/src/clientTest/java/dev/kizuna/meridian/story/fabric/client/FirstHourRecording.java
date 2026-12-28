package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.inventoryui.client.InventoryUiClient;
import dev.kizuna.inventoryui.workspace.UiVersion;
import dev.kizuna.meridian.origin.fabric.client.StoryOriginCards;
import dev.kizuna.meridian.story.fabric.FirstHourProbe;
import dev.kizuna.meridian.story.fabric.PhysiqueScene;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ActiveTextCollector.ClickableStyleFinder;
import net.minecraft.client.gui.components.ChatComponent.DisplayMode;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.levelgen.Heightmap;
import org.lwjgl.glfw.GLFW;

/**
 * 平常出身的开局实拍（{@code -PstoryScene=first-hour}）：真实主世界、走查用的那颗种子（最近的村子在 1467 格外）。
 * 选完出身聊天框自己打开问去向，答了才摆功法签；人落在村外；江湖窗里有「去向未定」和村子的方向，点开能补选；
 * 离开几十步倒下，本子还在身上，江湖窗指着遗落之物，走回去那一行就没了；
 * 最后进村，木人桩边有拳师，二十文买得到第一卷。
 * 每刻一帧存进 {@code -PstoryFramesDir}，steps.tsv 记每一段从哪一帧起。
 */
public final class FirstHourRecording implements FabricClientGameTest {
    private static final String SCENE = "first-hour";
    private static final String SEED = "120401";
    private static final String TEXT = "story.meridian_story.";
    private static final int LOTS_WAIT = 2400;
    private static final int WAIT = 600;
    private static final int LOOK = 50;
    private static final int CHAT_X = 8;
    private static final int CHAT_REACH = 320;
    private static final int LATER = 3;
    private static final int NEAR_VILLAGE = 170;
    private static final int AWAY = 60;
    private static final int MASTER_WAIT = 3000;
    private static final String FIST_SCROLL = "meridian_villager:outer_scroll";
    private final List<String> steps = new ArrayList<>();
    private ClientGameTestContext context;
    private TestServerContext host;
    private Path out;
    private int frame;

    @Override
    public void runTest(ClientGameTestContext game) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        context = game;
        out = Path.of(System.getProperty("meridian.story.frames", "../first-hour")).toAbsolutePath();
        try {
            Files.createDirectories(out);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        context.runOnClient(client -> InventoryUiClient.runtime().uiVersion(UiVersion.MODERN));
        try (var world = context.worldBuilder().setUseConsistentSettings(false).adjustSettings(settings -> {
            settings.setSeed(SEED);
            settings.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
            settings.setDifficulty(Difficulty.PEACEFUL);
        }).create()) {
            host = world.getServer();
            context.runOnClient(client -> {
                client.options.renderDistance().set(6);
                client.options.broadcastOptions();
            });
            play();
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            try {
                Files.write(out.resolve("steps.tsv"), steps);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }
    }

    private void play() {
        until("没有出身签", LOTS_WAIT, client -> StoryOriginCards.lotsIdle(client.gui.screen()));
        step("选平常出身");
        roll(LOOK);
        context.runOnClient(client -> StoryOriginCards.lookAtLot(client.gui.screen(), PhysiqueScene.ORDINARY));
        filmUntil("签文没摊开", client -> StoryOriginCards.lotPaperOpen(client.gui.screen()));
        roll(LOOK);
        context.runOnClient(client -> StoryOriginCards.settleLot(client.gui.screen()));

        filmUntil("选完出身聊天框没自己打开", client -> client.gui.screen() instanceof ChatScreen);
        step("先问去向");
        filmUntil("聊天里没有去向", client -> options(client).size() == LATER + 1);
        roll(LOOK);
        check(client -> client.gui.screen() instanceof ChatScreen, "去向还没答，聊天框就被盖住了");
        step("改日再谈");
        press(LATER);

        filmUntil("答了以后没摆功法签", client -> StoryOriginCards.lotsIdle(client.gui.screen()));
        step("再摆功法签");
        roll(LOOK);
        String volume = context.computeOnClient(client -> StoryOriginCards.lotIds(client.gui.screen()).getFirst());
        context.runOnClient(client -> StoryOriginCards.lookAtLot(client.gui.screen(), volume));
        filmUntil("功法签没摊开", client -> StoryOriginCards.lotPaperOpen(client.gui.screen()));
        roll(LOOK);
        context.runOnClient(client -> StoryOriginCards.settleLot(client.gui.screen()));
        filmUntil("选定以后没弹卷轴", client -> client.gui.screen() != null
                && !StoryOriginCards.lotsOpen(client.gui.screen()));
        roll(LOOK);
        screen(null);

        step("落在村外");
        for (int waited = 0; waited < LOTS_WAIT && villageAway() > NEAR_VILLAGE; waited++) {
            context.waitTick();
        }
        require(villageAway() <= NEAR_VILLAGE, "没送到村外，离村子 " + villageAway() + " 格");
        steps.add("# 离村子 " + villageAway() + " 格，个人重生点 " + host.computeOnServer(server -> {
            var config = player(server).getRespawnConfig();
            return config == null ? "没设" : config.respawnData().pos().toShortString();
        }));
        context.waitTicks(LOOK * 2);
        roll(LOOK);

        step("江湖窗：去向未定、村子方向");
        jianghu();
        requireRow("wuxia.sheet.choose", true);
        requireRow("bearings.village", true);
        roll(LOOK * 2);
        step("点去向未定");
        mouse(context.computeOnClient(client -> JianghuModule.pressable().orElseThrow()));
        filmUntil("点了没有重新列去向", client -> client.gui.screen() instanceof ChatScreen
                && options(client).size() == LATER + 1);
        roll(LOOK);
        press(0);
        filmUntil("没列资质", client -> options(client).size() > LATER + 1);
        roll(LOOK);
        press(0);
        roll(LOOK);
        step("江湖窗：去向已定");
        jianghu();
        requireRow("wuxia.sheet.choose", false);
        roll(LOOK);
        screen(null);

        step("走开几十步倒下");
        var home = host.computeOnServer(server -> player(server).position());
        host.runOnServer(server -> {
            var player = player(server);
            int x = player.getBlockX() + AWAY;
            int z = player.getBlockZ();
            player.level().getChunk(x >> 4, z >> 4);
            player.teleportTo(x + 0.5, player.level().getHeight(Heightmap.Types.MOTION_BLOCKING, x, z), z + 0.5);
        });
        context.waitTicks(LOOK);
        var fell = host.computeOnServer(server -> player(server).position());
        host.runOnServer(server -> player(server).kill(player(server).level()));
        filmUntil("没倒下", client -> client.gui.screen() instanceof DeathScreen);
        roll(LOOK);
        context.runOnClient(client -> client.player.respawn());
        filmUntil("没复活", client -> client.player != null && client.player.isAlive()
                && !(client.gui.screen() instanceof DeathScreen));
        var back = host.computeOnServer(server -> player(server).position());
        require(back.distanceTo(home) < 16, "没在村外复活：" + back + "，应在 " + home);
        for (String book : List.of("meridian_progression:fragment_scroll", "meridian_technique:technique_codex")) {
            require(host.computeOnServer(server -> player(server).getInventory()
                    .countItem(BuiltInRegistries.ITEM.getValue(Identifier.parse(book)))) == 1, "复活以后身上没有 " + book);
        }
        step("复活：江湖窗指着遗落之物");
        context.waitTicks(LOOK);
        jianghu();
        requireRow("bearings.left", true);
        roll(LOOK * 2);
        screen(null);
        step("走回去：那一行没了");
        host.runOnServer(server -> player(server).teleportTo(fell.x + 3, fell.y, fell.z));
        context.waitTicks(LOOK);
        jianghu();
        requireRow("bearings.left", false);
        roll(LOOK);
        screen(null);
        fistMaster();
    }

    /** 进村：最近的村子里有木人桩和拳师，开局的钱够学第一卷。 */
    private void fistMaster() {
        step("进村找拳师");
        host.runOnServer(server -> {
            var player = player(server);
            var village = FirstHourProbe.village(player).orElseThrow();
            player.level().getChunk(village);
            player.teleportTo(village.getX() + 0.5, player.level().getHeight(Heightmap.Types.MOTION_BLOCKING,
                    village.getX(), village.getZ()), village.getZ() + 0.5);
        });
        for (int waited = 0; waited < MASTER_WAIT && !masterHome(); waited += 20) {
            context.waitTicks(20);
        }
        require(masterHome(), "村里没有拳师，木人桩 " + host.computeOnServer(server -> FirstHourProbe.dummy(player(server))));
        host.runOnServer(server -> {
            var player = player(server);
            var master = FirstHourProbe.master(player).orElseThrow();
            var post = FirstHourProbe.dummy(player).orElseThrow();
            steps.add("# 木人桩 " + post.toShortString() + "，拳师 " + master.blockPosition().toShortString());
            // 站到看得见桩的地方，能同时看见拳师更好；镜头对着两者中间。
            var stand = FirstHourProbe.viewpoint(player, post, master)
                    .orElseThrow(() -> new IllegalStateException("木人桩边没有看得见它的落脚处"));
            steps.add("# 站在 " + stand.toShortString());
            player.teleportTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
            player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                    net.minecraft.world.phys.Vec3.atCenterOf(post).add(master.getEyePosition()).scale(0.5));
        });
        context.waitTicks(LOOK);
        roll(LOOK * 3);
        step("二十文学第一卷");
        host.runOnServer(server -> {
            var player = player(server);
            var master = FirstHourProbe.master(player).orElseThrow();
            player.teleportTo(master.getX() + 1.5, master.getY(), master.getZ());
            player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, master.getEyePosition());
            // 倒下时掉的钱没去捡：照平常出身开局的二十文铜钱给回来。
            player.getInventory().add(new net.minecraft.world.item.ItemStack(BuiltInRegistries.ITEM.getValue(
                    Identifier.parse("meridian_currency:copper_cash")), 20));
            master.mobInteract(player, net.minecraft.world.InteractionHand.MAIN_HAND);
        });
        filmUntil("拳师没打开买卖", client -> client.gui.screen()
                instanceof net.minecraft.client.gui.screens.inventory.MerchantScreen);
        roll(LOOK);
        host.runOnServer(server -> {
            var player = player(server);
            var menu = (net.minecraft.world.inventory.MerchantMenu) player.containerMenu;
            var offers = menu.getOffers();
            int scroll = -1;
            for (int index = 0; index < offers.size(); index++) {
                if (BuiltInRegistries.ITEM.getKey(offers.get(index).getResult().getItem()).toString().equals(FIST_SCROLL)) {
                    scroll = index;
                }
            }
            require(scroll >= 0, "拳师不卖第一卷");
            menu.setSelectionHint(scroll);
            menu.tryMoveItems(scroll);
            menu.broadcastChanges();
        });
        roll(LOOK);
        host.runOnServer(server -> player(server).containerMenu.quickMoveStack(player(server), 2));
        roll(LOOK);
        require(host.computeOnServer(server -> player(server).getInventory()
                .countItem(BuiltInRegistries.ITEM.getValue(Identifier.parse(FIST_SCROLL)))) == 1, "二十文没买到第一卷");
        screen(null);
    }

    private boolean masterHome() {
        return host.computeOnServer(server -> FirstHourProbe.master(player(server)).isPresent());
    }

    private double villageAway() {
        return host.computeOnServer(server -> FirstHourProbe.villageAway(player(server)));
    }

    /** 打开背包和里面的江湖窗，等它摆好。 */
    private void jianghu() {
        context.runOnClient(client -> client.gui.setScreen(new InventoryScreen(client.player)));
        roll(10);
        context.runOnClient(client -> InventoryUiClient.runtime().open(JianghuModule.FEATURE, null));
        roll(25);
    }

    private void requireRow(String key, boolean present) {
        var rows = context.computeOnClient(client -> JianghuModule.shown().orElse(List.of()).stream()
                .map(Component::getString).toList());
        String word = context.computeOnClient(client -> Component.translatable(TEXT + key, "\u0000").getString()
                .split("\u0000")[0]);
        steps.add("# 江湖窗：" + rows);
        require(rows.stream().anyMatch(row -> row.startsWith(word)) == present,
                "江湖窗里" + (present ? "没有" : "还有") + "「" + word + "」：" + rows);
    }

    /** 聊天最靠下那排剧情选项，从左到右；同一项只记头一处。 */
    private static List<int[]> options(Minecraft client) {
        int height = client.getWindow().getGuiScaledHeight();
        for (int y = height - 1; y > 0; y -= 3) {
            var spots = new ArrayList<int[]>();
            ClickEvent last = null;
            for (int x = CHAT_X; x < CHAT_REACH; x += 4) {
                var finder = new ClickableStyleFinder(client.font, x, y);
                client.gui.hud.getChat().captureClickableText(finder, height, client.gui.hud.getGuiTicks(),
                        DisplayMode.FOREGROUND);
                var event = finder.result() == null ? null : finder.result().getClickEvent();
                if (event instanceof ClickEvent.Custom click && click.id().toString().equals("meridian_story:wuxia")
                        && !event.equals(last)) {
                    spots.add(new int[] {x + 2, y});
                    last = event;
                }
            }
            if (!spots.isEmpty()) {
                return spots;
            }
        }
        return List.of();
    }

    private void press(int index) {
        context.runOnClient(client -> click(client, options(client).get(index)));
    }

    /** 用真鼠标点：背包窗口的点击挂在鼠标事件上，直接调界面的 mouseClicked 到不了窗口。 */
    private void mouse(int[] at) {
        double[] cursor = context.computeOnClient(client -> {
            var window = client.getWindow();
            return new double[] {(at[0] + 0.5) * window.getScreenWidth() / window.getGuiScaledWidth(),
                    (at[1] + 0.5) * window.getScreenHeight() / window.getGuiScaledHeight()};
        });
        context.getInput().setCursorPos(cursor[0], cursor[1]);
        roll(10);
        context.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
    }

    private static void click(Minecraft client, int[] at) {
        var event = new MouseButtonEvent(at[0], at[1], new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0));
        require(client.gui.screen() != null && client.gui.screen().mouseClicked(event, false), "没点着");
    }

    private void screen(Screen next) {
        context.runOnClient(client -> client.gui.setScreen(next));
        context.waitTicks(3);
    }

    private void until(String missing, int most, Predicate<Minecraft> ready) {
        for (int waited = 0; waited < most; waited++) {
            if (context.computeOnClient(ready::test)) {
                return;
            }
            context.waitTick();
        }
        fail(missing);
    }

    private void filmUntil(String missing, Predicate<Minecraft> ready) {
        for (int waited = 0; waited < WAIT; waited++) {
            if (context.computeOnClient(ready::test)) {
                return;
            }
            roll(1);
        }
        fail(missing);
    }

    private void fail(String missing) {
        require(false, missing + "，开着的是 " + context.computeOnClient(client -> String.valueOf(client.gui.screen())));
    }

    private void check(Predicate<Minecraft> held, String wrong) {
        require(context.computeOnClient(held::test), wrong);
    }

    private static void require(boolean held, String wrong) {
        if (!held) {
            throw new IllegalStateException(wrong);
        }
    }

    private void step(String name) {
        steps.add(frame + "\t" + name);
        System.out.println("FIRST_HOUR " + frame + " " + name);
    }

    private void roll(int ticks) {
        for (int tick = 0; tick < ticks; tick++) {
            context.waitTick();
            Path file = out.resolve(String.format("%05d.png", frame++));
            context.runOnClient(client -> ClientFrames.capture(client, file, 1280, 720));
        }
    }

    private static ServerPlayer player(net.minecraft.server.MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }
}
