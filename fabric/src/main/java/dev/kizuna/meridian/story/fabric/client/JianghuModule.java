package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.inventoryui.client.ClientBindings;
import dev.kizuna.inventoryui.client.ClientModule;
import dev.kizuna.inventoryui.client.CompactProvider;
import dev.kizuna.inventoryui.client.CompactVariant;
import dev.kizuna.inventoryui.client.InventoryUiClient;
import dev.kizuna.inventoryui.registry.FrameworkCatalog;
import dev.kizuna.inventoryui.theme.ThemeTokens;
import dev.kizuna.inventoryui.window.UiWindowDefinition;
import dev.kizuna.inventoryui.window.UiWindowManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * E 背包里的「江湖」窗：本人在江湖上的几样事，一节一节往下摆（见 {@link JianghuSections}）。
 * 旧版从功能菜单打开，新版另在入口列有一格，收小以后是一行小窗。
 * 这个入口不设权限：没读过任何修炼卷、还没选取向的人也打得开，窗里照实写「取向未定」。
 */
public final class JianghuModule implements ClientModule {
    public static final String FEATURE = "meridian_story:jianghu";
    public static final String WINDOW = "meridian_story:jianghu_window";
    private static final int MIN_WIDTH = 160;
    private static final int MIN_HEIGHT = 60;
    private static final int WIDTH = JianghuPanel.TEXT_WIDTH + 16;
    private static final int HEIGHT = 96;
    /** 新版入口列排在最上：先看自己在江湖上走到哪了。 */
    private static final int ENTRY_ORDER = 5;
    private static final Identifier ENTRY_ICON = Identifier.fromNamespaceAndPath("meridian_story", "jianghu");
    private static final List<Open> OPEN = new ArrayList<>();
    private static final JianghuSheet SHEET = new JianghuSheet();

    /** 一扇开着的江湖窗和重摆它的动作。 */
    private record Open(JianghuPanel panel, Runnable fit) { }

    @Override
    public FrameworkCatalog.Module definition() {
        var window = new UiWindowDefinition(WINDOW, FEATURE, MIN_WIDTH, MIN_HEIGHT, WIDTH, HEIGHT,
                Set.of(UiWindowDefinition.Capability.WINDOW));
        return FrameworkCatalog.Module.of(FEATURE, Set.of("kiui:core"),
                new FrameworkCatalog.Window(window),
                new FrameworkCatalog.Feature(FEATURE, "江湖", "剧情", "meridian_story:jianghu", WINDOW));
    }

    @Override
    public void register(ClientBindings bindings) {
        // 不登记 featureAccess：入口对谁都开着。窗口开着时哪一节变了就重摆，关窗撤掉监听。
        JianghuSections.register(JianghuSections.SHEET_ORDER, SHEET);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            SHEET.poll();
            List.copyOf(OPEN).stream().filter(open -> open.panel().stale()).forEach(open -> open.fit().run());
        });
        bindings.entry(FEATURE, ENTRY_ORDER, ENTRY_ICON);
        bindings.compact(WINDOW, new SummaryLine());
        bindings.window(WINDOW, (runtime, window) -> {
            var panel = new JianghuPanel(runtime);
            var sections = JianghuSections.ordered();
            var key = window.key();
            Runnable fit = () -> runtime.fitContent(key, WIDTH, panel.update(sections));
            fit.run();
            var open = new Open(panel, fit);
            OPEN.add(open);
            var stops = sections.stream().map(section -> section.listen(fit)).toList();
            window.scope().addCleanup(() -> {
                stops.forEach(Runnable::run);
                OPEN.remove(open);
            });
            return panel.root();
        });
    }

    /** 开着的江湖窗里现在摆的字（取最先开的一扇），各节的行连在一起；验收用。 */
    public static Optional<List<Component>> shown() {
        return OPEN.stream().findFirst().map(open -> open.panel().shown());
    }

    /** 开着的江湖窗里那幅风评轮盘；还没选路时没有。验收用。 */
    public static Optional<RumorWheelComponent> wheel() {
        return OPEN.stream().findFirst().flatMap(open -> open.panel().wheel());
    }

    /** 开着的江湖窗里点得动的那一行在屏幕上的位置（取字的开头，{x, y}）；没有时为空。验收用。 */
    public static Optional<int[]> pressable() {
        return OPEN.stream().findFirst().flatMap(open -> open.panel().pressable())
                .map(label -> new int[] {label.x() + 4, label.y() + label.height() / 2});
    }

    /** 收小以后那一行：排在最上、眼下有话可说的那一节的摘要。 */
    static Optional<Component> summary() {
        return JianghuSections.ordered().stream().map(JianghuSections.Section::summary)
                .flatMap(Optional::stream).findFirst();
    }

    private static final class SummaryLine implements CompactProvider {
        private static final int WIDTH = 180;
        private static final int HEIGHT = 10;

        @Override
        public List<CompactVariant> variants() {
            return List.of(new CompactVariant("line", "feature.meridian_story.jianghu.title", WIDTH, HEIGHT));
        }

        @Override
        public void draw(GuiGraphicsExtractor graphics, UiWindowManager.WindowState window, String variant,
                         float delta) {
            var line = summary();
            if (line.isEmpty()) {
                return;
            }
            int color = InventoryUiClient.runtime().color(ThemeTokens.COMPACT_TEXT);
            graphics.text(Minecraft.getInstance().font, line.get(), 0, 1, color, true /* shadow */);
        }
    }
}
