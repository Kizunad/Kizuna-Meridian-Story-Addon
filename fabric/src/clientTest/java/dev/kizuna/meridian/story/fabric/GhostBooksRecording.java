package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 鬼市四本书翻开的样子：中文、英文各一遍，每本拿在手上右键打开，截一张（ghost-book-&lt;语言&gt;-&lt;书&gt;）。
 * 每本只有一页，写长了原版直接截掉，所以再用真字体数一遍折行，超过一页就失败；行数和物品显示名记进 ghost-books.txt。
 */
public final class GhostBooksRecording implements FabricClientGameTest {
    static final String SCENE = "ghost-books";
    private static final List<String> LANGUAGES = List.of("zh_cn", "en_us");
    private static final int TIMEOUT = 1200;
    private static final int SETTLE = 10;
    /** 原版书页的文字区（BookViewScreen 的 TEXT_WIDTH、TEXT_HEIGHT）。 */
    private static final int PAGE_WIDTH = 114;
    private static final int PAGE_HEIGHT = 128;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        var report = new StringBuilder();
        boolean fits = true;
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            host.runCommand("gamerule spawn_monsters false");
            host.runCommand("time set noon");
            begin(context, host);
            for (var language : LANGUAGES) {
                speak(context, language);
                for (var book : GhostRelics.BOOKS) {
                    int lines = read(context, host, book, language);
                    String name = context.computeOnClient(client -> client.player.getMainHandItem()
                            .getHoverName().getString());
                    report.append(language).append('\t').append(id(book)).append('\t').append(lines).append(" 行\t")
                            .append(name).append('\n');
                    fits &= lines <= context.computeOnClient(client -> PAGE_HEIGHT / client.font.lineHeight);
                }
            }
            Files.writeString(Path.of("ghost-books.txt"), report);
            isTrue(fits, "有书页超出一页：\n%s", report);
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** 落定平常出身，出身卡片不再弹出来挡住书页。 */
    private static void begin(ClientGameTestContext context, TestServerContext host) {
        int ticks = 0;
        while (!host.computeOnServer(server -> CrisisEncounters.current(player(server)).isPresent())) {
            isTrue(ticks++ < TIMEOUT, "%d 刻内玩家的身体没就绪", TIMEOUT);
            context.waitTick();
        }
        host.runOnServer(server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "meridian debug origin set " + player(server).getScoreboardName() + " meridian_story:ordinary"));
        context.waitTicks(SETTLE);
        context.runOnClient(client -> client.gui.setScreen(null));
    }

    private static void speak(ClientGameTestContext context, String language) {
        var reload = context.computeOnClient(client -> {
            client.getLanguageManager().setSelected(language);
            client.options.languageCode = language;
            return client.reloadResourcePacks();
        });
        context.waitFor(client -> reload.isDone() && client.gui.overlay() == null, TIMEOUT);
        reload.join();
    }

    /** 拿到手上右键翻开、截图，返回这一页折成几行。 */
    private static int read(ClientGameTestContext context, TestServerContext host, Item book, String language) {
        host.runOnServer(server -> player(server).setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(book)));
        context.waitFor(client -> client.player.getMainHandItem().is(book), TIMEOUT);
        context.runOnClient(client -> client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND));
        context.waitFor(client -> client.gui.screen() instanceof BookViewScreen, TIMEOUT);
        context.waitTicks(SETTLE);
        context.takeScreenshot("ghost-book-" + language + "-" + id(book));
        int lines = context.computeOnClient(client -> {
            var pages = client.player.getMainHandItem().get(DataComponents.WRITTEN_BOOK_CONTENT)
                    .getPages(false /* filtered */);
            isTrue(pages.size() == 1, "%s 不是一页", id(book));
            return client.font.split(pages.getFirst(), PAGE_WIDTH).size();
        });
        context.runOnClient(client -> client.gui.setScreen(null));
        context.waitTicks(SETTLE);
        return lines;
    }

    private static String id(Item book) {
        return BuiltInRegistries.ITEM.getKey(book).getPath();
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }
}
