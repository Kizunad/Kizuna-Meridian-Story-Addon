package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.inventoryui.client.ClientRuntime;
import dev.kizuna.inventoryui.theme.ThemeTokens;
import dev.kizuna.meridian.story.fabric.client.JianghuSections.Row;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.component.UIComponents;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.container.UIContainers;
import io.wispforest.owo.ui.core.Color;
import io.wispforest.owo.ui.core.CursorStyle;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.Surface;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

/**
 * 「江湖」窗的正文：各节的行从上到下摆，两节之间一道细线。字少，不放说明。
 * 行的正文宽度固定（窗口被拉得更窄时按窗宽折），行数随各节的内容变，外框跟着内容走；风评轮盘占满剩下的地方，窗口拉大它也跟着大。
 */
final class JianghuPanel {
    static final int TEXT_WIDTH = 200;
    private static final int PADDING = 6;
    private static final int ROW_GAP = 3;
    private static final int LINE_SPACING = 1;
    private static final int RULE_HEIGHT = 1;
    private final ClientRuntime runtime;
    private final FlowLayout root;
    private List<Component> shown = List.of();
    private RumorWheelComponent wheel;
    private LabelComponent pressable;
    private String laidTheme;
    private Language laidLanguage;
    private int laidWidth;

    JianghuPanel(ClientRuntime runtime) {
        this.runtime = runtime;
        root = UIContainers.verticalFlow(Sizing.fill(), Sizing.fill());
        root.padding(Insets.of(PADDING));
        root.gap(ROW_GAP);
    }

    FlowLayout root() {
        return root;
    }

    /** 现在的几行字，从上到下，不含分隔线；轮盘算上全部风评词（含摆不下的）和底下那行。验收用。 */
    List<Component> shown() {
        return shown;
    }

    Optional<RumorWheelComponent> wheel() {
        return Optional.ofNullable(wheel);
    }

    /** 点得动的那一行；没有时为空。验收用。 */
    Optional<LabelComponent> pressable() {
        return Optional.ofNullable(pressable);
    }

    /** 标签的颜色和折行在摆的时候就定下了：摆完以后换过主题、界面语言或窗口宽度，就得重摆。 */
    boolean stale() {
        return !runtime.theme().equals(laidTheme) || Language.getInstance() != laidLanguage
                || textWidth() != laidWidth;
    }

    /** 正文折行的宽度：一般是固定的 TEXT_WIDTH；玩家把窗口拉得比它窄时，按窗里实际放得下的宽度折，免得字被右边截掉。 */
    private int textWidth() {
        int inner = root.width() - 2 * PADDING;
        return inner > 0 ? Math.min(TEXT_WIDTH, inner) : TEXT_WIDTH;
    }

    /** 照各节现在的内容重摆整页；行数很少，不做局部更新。返回正文要的高度。 */
    int update(List<JianghuSections.Section> sections) {
        root.clearChildren();
        laidTheme = runtime.theme();
        laidLanguage = Language.getInstance();
        wheel = null;
        pressable = null;
        laidWidth = textWidth();
        var texts = new ArrayList<Component>();
        var font = Minecraft.getInstance().font;
        int children = 0;
        int height = 2 * PADDING;
        for (JianghuSections.Section section : sections) {
            List<Row> rows = section.rows();
            var turning = section.wheel();
            if (rows.isEmpty() && turning.isEmpty()) {
                continue;
            }
            if (children > 0) {
                root.child(rule());
                children++;
                height += RULE_HEIGHT;
            }
            for (Row row : rows) {
                root.child(label(row, laidWidth));
                texts.add(row.text());
                children++;
                // 和标签自己折行一样按正文宽度量：每行一个行高，折出来的行之间加行距。
                int lines = Math.max(1, font.split(row.text(), laidWidth).size());
                height += lines * font.lineHeight + (lines - 1) * LINE_SPACING;
            }
            if (turning.isPresent()) {
                var view = turning.get();
                wheel = new RumorWheelComponent(runtime, view);
                root.child(wheel);
                view.words().forEach(word -> texts.add(RumorWheelComponent.word(word)));
                texts.add(view.foot());
                children++;
                height += RumorWheelComponent.HEIGHT;
            }
        }
        shown = List.copyOf(texts);
        return height + Math.max(0, children - 1) * ROW_GAP;
    }

    private LabelComponent label(Row row, int width) {
        LabelComponent label = UIComponents.label(row.text());
        label.color(Color.ofArgb(runtime.color(row.token())));
        label.shadow(false /* shadow */);
        label.lineSpacing(LINE_SPACING);
        label.maxWidth(width);
        row.press().ifPresent(press -> {
            pressable = label;
            label.cursorStyle(CursorStyle.HAND);
            label.mouseDown().subscribe((click, doubled) -> {
                press.run();
                return true;
            });
        });
        return label;
    }

    private FlowLayout rule() {
        // 两节之间的细线：用淡字的颜色，跟着主题走。
        FlowLayout rule = UIContainers.horizontalFlow(Sizing.fill(), Sizing.fixed(RULE_HEIGHT));
        rule.surface(Surface.flat(runtime.color(ThemeTokens.MUTED_TEXT)));
        return rule;
    }
}
