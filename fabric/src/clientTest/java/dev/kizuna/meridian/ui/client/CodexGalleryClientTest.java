package dev.kizuna.meridian.ui.client;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.kizuna.inventoryui.client.scene.SceneChooserScreen;
import dev.kizuna.inventoryui.client.scene.ScenePane;
import dev.kizuna.inventoryui.client.scene.SceneProbe;
import dev.kizuna.inventoryui.client.scene.SceneScreen;
import dev.kizuna.inventoryui.client.scene.SceneTheme;
import dev.kizuna.inventoryui.scene.SceneDocument;
import dev.kizuna.inventoryui.scene.SceneFrame;
import dev.kizuna.meridian.combat.fabric.client.CombatSlotAccess;
import dev.kizuna.meridian.technique.fabric.TechniqueCodex;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import io.wispforest.owo.ui.container.ScrollContainer;
import io.wispforest.owo.ui.core.UIComponent;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

/**
 * 把装上的各功法包里写了立体示范的式，在功法谱里逐式放一遍：先让玩家学会这些书，翻到书页点开示范，隔几刻拍一帧
 * （{@code codex-gallery/<命名空间>-<式名>-0001.png} 起），核对每一帧都画出了东西、假人摆过招式、出现过按键提示。
 * 第一式装进第三槽，核对它的按键写的是第三槽的键；其余的不装，核对画面上没有具体的快捷栏键。
 * 整本学不会的书按卷学：云溪下卷要真炁，验收里的玩家是游炁，上卷照样学得会、照样在功法谱里放。
 * 尸修和猪灵两包的式只认它们自己的身体，玩家学不了、功法谱里也点不开：这些式改在单独一屏的示范里放，照样拍、照样核对。
 * 某一式有问题不中断，放完全部再一起报，{@code codex-gallery/summary.txt} 里每式一行。
 *
 * <p>功法放完接着验成书上的示范：照图书管理员那单交易的数据造一本《生人见闻录》放到手里，翻开，书页上该有「示范」按钮；
 * 点它列出六段，逐段点开拍一遍（{@code field-notes-<段名>-0001.png} 起），关掉一路退回书上。</p>
 *
 * <p>只放部分：{@code -PstoryGallery=meridian_undead,meridian_story:wind_thrust,books}，写命名空间、完整的式 ID，
 * 或者 {@code books}（成书上的示范）；不写就全放。</p>
 */
public final class CodexGalleryClientTest implements ClientModInitializer {
    private static final String SCENE = "codex-gallery";
    private static final Path FOLDER = Path.of("../codex-gallery");
    private static final int SETTLE = 12;
    private static final int BASE_TIMEOUT = 2400;
    private static final int FORM_TIMEOUT = 1200;
    /** 界面比例 2 时书页放得下整块示范。 */
    private static final int GUI_SCALE = 2;
    private static final int FILM_INTERVAL = 5;
    /** 这两包的式绑在尸身和猪灵的身体上，人学不了；别的书学不会就是问题。 */
    private static final Set<String> OTHER_BODIES = Set.of("meridian_undead", "meridian_piglin");
    private static final double MIN_DRAWN_SHARE = 0.03;
    private static final int EQUIPPED_SLOT = 3;
    private static final String EQUIPPED_KEY = "key.hotbar." + EQUIPPED_SLOT;
    private static final String HOTBAR_KEYS = "key.hotbar.";
    /** 筛选里写这个词，放成书上的示范。 */
    private static final String BOOKS = "books";
    private static final Identifier FIELD_NOTES_TRADE = Identifier.fromNamespaceAndPath("meridian_humanoid",
            "villager_trade/librarian/1/emerald_and_book_field_notes.json");
    private static final String BOOK_BUTTON = "kizuna_inventory_ui.scene.book";
    private static final String BOOK_FILE = "field-notes";
    private static final int FIELD_NOTES_SCENES = 6;

    private enum Stage { LEARN, SYNC, OPEN, SHOW, STEADY, FILM, CHECK, BOOK_GIVE, BOOK_OPEN, BOOK_LIST, BOOK_PLAY, DONE }

    /** learned 为假的式在功法谱里点不开，改在单独一屏里放。 */
    private record Form(String book, String technique, boolean learned) {
        String file() {
            return technique.replace(':', '-');
        }
    }

    private final List<Form> forms = new ArrayList<>();
    private final List<String> problems = new ArrayList<>();
    private final List<String> summary = new ArrayList<>();
    private final Set<String> keysSeen = new TreeSet<>();
    private Stage stage = Stage.LEARN;
    private int ticks;
    private int steady;
    private int current;
    private boolean toggled;
    private int frames;
    private int saved;
    private double leastShare = 1;
    private boolean posed;
    private boolean prompted;
    /** 正在放成书上的第几段；还在放功法时是 -1。 */
    private int bookScene = -1;
    private boolean bookGiven;
    private String bookTitle = "";

    @Override
    public void onInitializeClient() {
        if (SCENE.equals(System.getProperty("meridian.story.scene"))) {
            ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        }
    }

    private void tick(Minecraft client) {
        if (stage == Stage.DONE) {
            return;
        }
        try {
            if (++ticks > BASE_TIMEOUT + (forms.size() + FIELD_NOTES_SCENES) * FORM_TIMEOUT) {
                throw new IllegalStateException("等待超时 " + stage + "，正放到 " + describeCurrent());
            }
            if (client.player == null || client.getSingleplayerServer() == null || client.gui.overlay() != null) {
                return;
            }
            client.gui.toastManager().clear();
            advance(client);
        } catch (RuntimeException failure) {
            problems.add(failure.toString());
            finish(client);
        }
    }

    private void advance(Minecraft client) {
        switch (stage) {
            case LEARN -> learn(client);
            case SYNC -> sync();
            case OPEN -> open(client);
            case SHOW -> show(client);
            case STEADY -> steady(client);
            case FILM -> film(client);
            case CHECK -> check(client);
            case BOOK_GIVE -> giveBook(client);
            case BOOK_OPEN -> openBook(client);
            case BOOK_LIST -> listBook(client);
            case BOOK_PLAY -> playBook(client);
            default -> { }
        }
    }

    private void learn(Minecraft client) {
        // 目录里写了示范的式都算上；整本书一次学会（前置卷一并学）。整本学不会的书按卷学：
        // 境界不够只挡得住下卷，上卷玩家照样读得会、功法谱里看得到。哪一卷也学不会的式，改在单独一屏里放。
        Set<String> wanted = wanted();
        Map<String, List<String>> byBook = new LinkedHashMap<>();
        Map<String, List<String>> volumesOf = new LinkedHashMap<>();
        Map<String, String> volumeOf = new LinkedHashMap<>();
        for (var book : CodexMoments.catalog().books()) {
            for (var volume : book.volumes()) {
                volumesOf.computeIfAbsent(book.id(), id -> new ArrayList<>()).add(volume.id());
                for (var named : volume.techniques()) {
                    String technique = named.reference().getId();
                    if (CodexDemos.find(technique).isPresent() && chosen(wanted, technique)) {
                        byBook.computeIfAbsent(book.id(), id -> new ArrayList<>()).add(technique);
                        volumeOf.put(technique, volume.id());
                    }
                }
            }
        }
        if (byBook.isEmpty() && wanted.equals(Set.of(BOOKS))) {
            // 只验成书上的示范。
            stage = Stage.BOOK_GIVE;
            return;
        }
        if (byBook.isEmpty()) {
            throw new IllegalStateException("目录里没有一式写了示范");
        }
        var server = client.getSingleplayerServer();
        var player = client.player.getUUID();
        for (var entry : byBook.entrySet()) {
            String book = entry.getKey();
            String refusal = tryLearn(server, player, book);
            Set<String> closedVolumes = new LinkedHashSet<>();
            if (!refusal.isEmpty()) {
                // 按目录里的先后一卷一卷学，前置卷排在前面；学不会的卷记下来。
                for (String volume : volumesOf.get(book)) {
                    if (!tryLearn(server, player, volume).isEmpty()) {
                        closedVolumes.add(volume);
                    }
                }
            }
            List<String> closed = entry.getValue().stream()
                    .filter(technique -> closedVolumes.contains(volumeOf.get(technique)))
                    .toList();
            String namespace = book.substring(0, book.indexOf(':'));
            if (!closed.isEmpty() && !OTHER_BODIES.contains(namespace)) {
                problems.add("学不会《" + book + "》里的 " + closed + "，示范只在单独一屏里放了：" + refusal);
            }
            if (!closed.isEmpty()) {
                summary.add("《" + book + "》里的 " + closed + " 玩家学不了，功法谱里看不到示范：" + refusal);
            }
            entry.getValue().forEach(technique -> forms.add(new Form(book, technique, !closed.contains(technique))));
        }
        // 学得会的排前面：第一式要装槽，功法谱也只开一次。
        forms.sort(java.util.Comparator.comparing(form -> !form.learned()));
        if (!forms.getFirst().learned()) {
            throw new IllegalStateException("没有一本书学得会");
        }
        stage = Stage.SYNC;
    }

    private static String tryLearn(MinecraftServer server, UUID player, String id) {
        // 书和卷都用完整身份；学不会时把服务端的拒绝原因带回来。
        return server.submit(() -> {
            try {
                TechniqueFabric.service().learn(player, id);
                return "";
            } catch (RuntimeException failure) {
                return failure.toString();
            }
        }).join();
    }

    private static Set<String> wanted() {
        Set<String> wanted = new LinkedHashSet<>();
        for (String part : System.getProperty("meridian.story.gallery", "").split(",")) {
            if (!part.isBlank()) {
                wanted.add(part.trim());
            }
        }
        return wanted;
    }

    private static boolean chosen(Set<String> wanted, String technique) {
        // 没写筛选就全放；写了的按完整式 ID 或命名空间比。
        String namespace = technique.substring(0, technique.indexOf(':'));
        return wanted.isEmpty() || wanted.contains(technique) || wanted.contains(namespace);
    }

    private void sync() {
        // 等已学列表同步到客户端，再把第一式装进第三槽，其余的不装。
        var known = CodexProgress.current().known().keySet();
        if (!forms.stream().allMatch(form -> !form.learned() || known.contains(form.technique()))) {
            return;
        }
        var result = CombatSlotAccess.set(EQUIPPED_SLOT, forms.getFirst().technique());
        if (result.status() != CombatSlotAccess.Status.SAVED) {
            throw new IllegalStateException("装槽失败 " + result);
        }
        TechniqueCodex.OPEN.invoker().open();
        stage = Stage.OPEN;
    }

    private void open(Minecraft client) {
        // 界面比例调到 2，界面会重排一次，下一刻再接着做。
        if (!(client.gui.screen() instanceof CodexScreen)) {
            return;
        }
        if (client.options.guiScale().get() != GUI_SCALE) {
            client.options.guiScale().set(GUI_SCALE);
            client.resizeGui();
            return;
        }
        stage = Stage.SHOW;
    }

    private void show(Minecraft client) {
        // 翻到这一式所在的书，点开它的示范；点开后把书页滚到示范那里，等它画出第一帧。学不了的式单独开一屏。
        Form form = forms.get(current);
        if (!form.learned()) {
            if (!toggled) {
                toggled = true;
                var scene = CodexDemos.find(form.technique()).orElseThrow();
                // 单独一屏垫的是深色底板，配深色那一套；纸面那一套的墨色字只在功法谱的书页上看得清。
                client.gui.setScreen(new SceneScreen(CodexDemos.script(scene, form.technique()), SceneTheme.DARK,
                        null /* parent */));
                return;
            }
            if (pane(client).view().lastShot().isPresent()) {
                steady = 0;
                stage = Stage.STEADY;
            }
            return;
        }
        var panel = panel(client);
        panel.select(form.book());
        if (!toggled) {
            toggled = true;
            steady = 0;
            panel.toggleDemo(form.technique());
            return;
        }
        var demo = panel.demo();
        if (demo.isEmpty()) {
            throw new IllegalStateException(form.technique() + " 的书页上点不开示范（这一卷没学会，或者没有「示范」这一行）");
        }
        // 靠后的卷，示范排在书页看不到的地方：owo 不画滚动区以外的组件，不先滚过去就永远等不到第一帧。
        // 滚多少是照组件这会儿的位置算的，书页重排、上一次滚动都停稳了才算得准：等几刻滚一次，停稳再校一次。
        steady++;
        if (steady == SETTLE || steady == SETTLE * 2) {
            reveal(demo.get());
        }
        if (steady > FORM_TIMEOUT) {
            throw new IllegalStateException(form.technique() + " 的示范点开以后一直没画出来");
        }
        if (steady < SETTLE * 2 || demo.get().pane().view().lastShot().isEmpty()) {
            return;
        }
        steady = 0;
        stage = Stage.STEADY;
    }

    private static void reveal(UIComponent demo) {
        // 一卷里靠后的式，示范在书页下面，要滚过去才拍得到。
        for (var parent = demo.parent(); parent != null; parent = parent.parent()) {
            if (parent instanceof ScrollContainer<?> scroll) {
                scroll.scrollTo(demo);
                return;
            }
        }
    }

    private void steady(Minecraft client) {
        // 滚动停稳后从头放。
        if (++steady < SETTLE) {
            return;
        }
        pane(client).view().timeline().replay();
        frames = 0;
        saved = 0;
        leastShare = 1;
        posed = false;
        prompted = false;
        keysSeen.clear();
        stage = Stage.FILM;
    }

    private void film(Minecraft client) {
        // 隔几刻拍一帧拍到放完；每帧数示范画面里画上去的像素，记下假人摆没摆招式、按键提示写的是哪个键。
        String name = filmName();
        var pane = pane(client);
        var view = pane.view();
        SceneFrame frame = view.lastShot().orElseThrow().frame();
        posed |= frame.actors().values().stream().anyMatch(actor -> actor.stance().isPresent());
        prompted |= !frame.prompts().isEmpty();
        frame.prompts().forEach(prompt -> keysSeen.add(prompt.key()));
        if (ticks % FILM_INTERVAL == 0) {
            int index = ++frames;
            var area = pane.stageArea();
            int scale = client.getWindow().getGuiScale();
            Path file = FOLDER.resolve(String.format(Locale.ROOT, "%s-%04d.png", name, index));
            Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
                try (image) {
                    double share = SceneProbe.drawnShare(image, area, scale);
                    Files.createDirectories(FOLDER);
                    image.writeToFile(file);
                    client.execute(() -> {
                        saved++;
                        leastShare = Math.min(leastShare, share);
                    });
                } catch (IOException error) {
                    client.execute(() -> {
                        problems.add(error.toString());
                        finish(client);
                    });
                }
            });
        }
        if (view.timeline().finished()) {
            stage = Stage.CHECK;
        }
    }

    private void check(Minecraft client) {
        // 等拍下的帧都落盘再核对这一式；有问题记下来接着放下一式。
        if (saved < frames) {
            return;
        }
        if (bookScene >= 0) {
            checkBookScene(client);
            return;
        }
        Form form = forms.get(current);
        boolean equipped = current == 0;
        if (!posed && hasPose(form.technique())) {
            problems.add(form.technique() + "：假人从头到尾没摆过招式");
        }
        if (!prompted) {
            problems.add(form.technique() + "：没出现过按键提示");
        }
        if (leastShare < MIN_DRAWN_SHARE) {
            problems.add(form.technique() + "：有一帧画面是空的，画上去的像素只占 " + leastShare);
        }
        boolean numbered = keysSeen.stream().anyMatch(key -> key.startsWith(HOTBAR_KEYS));
        if (equipped && !keysSeen.contains(EQUIPPED_KEY)) {
            problems.add(form.technique() + "：装在第 " + EQUIPPED_SLOT + " 槽，按键提示却是 " + keysSeen);
        }
        if (!equipped && numbered) {
            problems.add(form.technique() + "：没装进槽，按键提示却写了具体的键 " + keysSeen);
        }
        summary.add(String.format(Locale.ROOT, "%s 帧=%d 最少像素=%.3f 摆招=%s 按键=%s", form.technique(), frames,
                leastShare, posed, keysSeen));
        current++;
        toggled = false;
        if (current < forms.size()) {
            stage = Stage.SHOW;
            return;
        }
        Set<String> wanted = wanted();
        if (wanted.isEmpty() || wanted.contains(BOOKS)) {
            client.gui.setScreen(null);
            stage = Stage.BOOK_GIVE;
            return;
        }
        finish(client);
    }

    private void giveBook(Minecraft client) {
        // 照交易数据里「给出」的那件物品原样造一本放到主手，等它同步到客户端。
        if (!bookGiven) {
            bookGiven = true;
            MinecraftServer server = client.getSingleplayerServer();
            var player = client.player.getUUID();
            String refusal = server.submit(() -> {
                try {
                    server.getPlayerList().getPlayer(player).setItemInHand(InteractionHand.MAIN_HAND, tradedBook(server));
                    return "";
                } catch (IOException | RuntimeException failure) {
                    return failure.toString();
                }
            }).join();
            if (!refusal.isEmpty()) {
                throw new IllegalStateException("造不出《生人见闻录》：" + refusal);
            }
            return;
        }
        ItemStack held = client.player.getMainHandItem();
        if (held.is(Items.WRITTEN_BOOK) && held.has(DataComponents.CUSTOM_DATA)) {
            client.gui.setScreen(new BookViewScreen(BookViewScreen.BookAccess.fromItem(held)));
            steady = 0;
            stage = Stage.BOOK_OPEN;
        }
    }

    private static ItemStack tradedBook(MinecraftServer server) throws IOException {
        var resource = server.getResourceManager().getResource(FIELD_NOTES_TRADE)
                .orElseThrow(() -> new IllegalStateException("没有这单交易 " + FIELD_NOTES_TRADE));
        try (var reader = resource.openAsReader()) {
            var gives = JsonParser.parseReader(reader).getAsJsonObject().get("gives");
            return ItemStack.CODEC.parse(server.registryAccess().createSerializationContext(JsonOps.INSTANCE), gives)
                    .getOrThrow();
        }
    }

    private void openBook(Minecraft client) {
        // 书页上该多出「示范」按钮：拍一张，再点它。
        if (++steady < SETTLE) {
            return;
        }
        Screen screen = client.gui.screen();
        if (!(screen instanceof BookViewScreen)) {
            throw new IllegalStateException("书没翻开：" + screen);
        }
        Button button = buttons(screen).stream()
                .filter(candidate -> candidate.getMessage().getContents() instanceof TranslatableContents label
                        && label.getKey().equals(BOOK_BUTTON))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("翻开《生人见闻录》，书页上没有「示范」按钮"));
        if (steady == SETTLE) {
            shoot(client, BOOK_FILE + "-book");
            return;
        }
        if (saved < frames) {
            return;
        }
        press(button);
        steady = 0;
        stage = Stage.BOOK_LIST;
    }

    private void listBook(Minecraft client) {
        // 列出各段的那一屏：第一次到这里拍一张、数按钮；每放完一段回到这里点下一段，全放完一路退回书上。
        if (++steady < SETTLE || saved < frames) {
            return;
        }
        Screen screen = client.gui.screen();
        if (!(screen instanceof SceneChooserScreen)) {
            throw new IllegalStateException("点「示范」没有列出各段：" + screen);
        }
        // 最后一个按钮是「返回」，前面每段一个。
        List<Button> buttons = buttons(screen);
        int scenes = buttons.size() - 1;
        if (bookScene < 0) {
            if (scenes != FIELD_NOTES_SCENES) {
                problems.add("《生人见闻录》列出了 " + scenes + " 段示范，应为 " + FIELD_NOTES_SCENES);
            }
            bookScene = 0;
            shoot(client, BOOK_FILE + "-list");
            return;
        }
        if (bookScene >= scenes) {
            screen.onClose();
            if (!(client.gui.screen() instanceof BookViewScreen)) {
                problems.add("从示范列表退出来没有回到书上：" + client.gui.screen());
            }
            finish(client);
            return;
        }
        bookTitle = buttons.get(bookScene).getMessage().getString();
        press(buttons.get(bookScene));
        steady = 0;
        stage = Stage.BOOK_PLAY;
    }

    private void playBook(Minecraft client) {
        // 这一段画出第一帧、停稳以后从头放，接着和功法的示范一样拍到放完。
        if (!(client.gui.screen() instanceof SceneScreen screen)) {
            throw new IllegalStateException("点了「" + bookTitle + "」没有打开示范：" + client.gui.screen());
        }
        if (screen.pane().view().lastShot().isEmpty()) {
            return;
        }
        stage = Stage.STEADY;
    }

    private void checkBookScene(Minecraft client) {
        // 成书上的示范没有按键、不摆招，只要求每一帧都画出了东西；看完关掉应该回到列表。
        if (leastShare < MIN_DRAWN_SHARE) {
            problems.add("《生人见闻录》「" + bookTitle + "」：有一帧画面是空的，画上去的像素只占 " + leastShare);
        }
        summary.add(String.format(Locale.ROOT, "生人见闻录「%s」 帧=%d 最少像素=%.3f", bookTitle, frames, leastShare));
        client.gui.screen().onClose();
        bookScene++;
        steady = 0;
        stage = Stage.BOOK_LIST;
    }

    private void shoot(Minecraft client, String name) {
        // 拍一张整屏的图；落盘以后 saved 才追上 frames，后面的步骤等它。
        frames++;
        Path file = FOLDER.resolve(name + ".png");
        Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                Files.createDirectories(FOLDER);
                image.writeToFile(file);
                client.execute(() -> saved++);
            } catch (IOException error) {
                client.execute(() -> {
                    problems.add(error.toString());
                    finish(client);
                });
            }
        });
    }

    private static List<Button> buttons(Screen screen) {
        // 按界面上摆的先后；后加的排在后面。
        List<Button> buttons = new ArrayList<>();
        for (var child : screen.children()) {
            if (child instanceof Button button) {
                buttons.add(button);
            }
        }
        return buttons;
    }

    private static void press(Button button) {
        button.onPress(new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0 /* modifiers */));
    }

    private String filmName() {
        if (bookScene >= 0) {
            return BOOK_FILE + "-" + (bookScene + 1);
        }
        return forms.get(current).file();
    }

    private static CodexPanel panel(Minecraft client) {
        if (!(client.gui.screen() instanceof CodexScreen screen)) {
            throw new IllegalStateException("功法谱被关掉了");
        }
        return screen.panel();
    }

    private ScenePane pane(Minecraft client) {
        // 正在放的那块示范：学得会的在功法谱书页上，学不了的和成书上的在单独一屏里。
        if (client.gui.screen() instanceof SceneScreen screen) {
            return screen.pane();
        }
        return panel(client).demo()
                .orElseThrow(() -> new IllegalStateException(describeCurrent() + " 的示范放到一半不见了"))
                .pane();
    }

    private static boolean hasPose(String technique) {
        // 没有全身动作的式（只在身上起个效果）不要求假人摆招。
        return CodexDemos.find(technique).orElseThrow().steps().stream()
                .flatMap(step -> step.actions().stream())
                .anyMatch(action -> action instanceof SceneDocument.Pose);
    }

    private String describeCurrent() {
        if (bookScene >= 0) {
            return "生人见闻录「" + bookTitle + "」";
        }
        return current < forms.size() ? forms.get(current).technique() : "（功法以外）";
    }

    private void finish(Minecraft client) {
        stage = Stage.DONE;
        String error = String.join("；", problems);
        try {
            Files.createDirectories(FOLDER);
            Files.writeString(FOLDER.resolve("summary.txt"), String.join("\n", summary) + "\n");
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
