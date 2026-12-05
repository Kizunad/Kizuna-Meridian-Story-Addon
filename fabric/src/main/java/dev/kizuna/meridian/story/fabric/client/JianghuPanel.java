package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.inventoryui.client.ClientRuntime;
import dev.kizuna.inventoryui.theme.ThemeTokens;
import dev.kizuna.meridian.story.fabric.client.JianghuSections.Row;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.component.UIComponents;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.container.UIContainers;
import io.wispforest.owo.ui.core.Color;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.Surface;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * 「江湖」窗的正文：各节的行从上到下摆，两节之间一道细线。字少，不放说明。
 * 正文宽度固定，行数随各节的内容变，外框跟着内容走。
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

    JianghuPanel(ClientRuntime runtime) {
        this.runtime = runtime;
        root = UIContainers.verticalFlow(Sizing.content(), Sizing.content());
        root.padding(Insets.of(PADDING));
        root.gap(ROW_GAP);
    }

    FlowLayout root() {
        return root;
    }

    /** 现在摆出来的几行字，从上到下，不含分隔线；验收用。 */
    List<Component> shown() {
        return shown;
    }

    /** 照各节现在的内容重摆整页；行数很少，不做局部更新。返回正文要的高度。 */
    int update(List<JianghuSections.Section> sections) {
        root.clearChildren();
        var texts = new ArrayList<Component>();
        var font = Minecraft.getInstance().font;
        int children = 0;
        int height = 2 * PADDING;
        for (JianghuSections.Section section : sections) {
            List<Row> rows = section.rows();
            if (rows.isEmpty()) {
                continue;
            }
            if (children > 0) {
                root.child(rule());
                children++;
                height += RULE_HEIGHT;
            }
            for (Row row : rows) {
                root.child(label(row));
                texts.add(row.text());
                children++;
                // 和标签自己折行一样按正文宽度量：每行一个行高，折出来的行之间加行距。
                int lines = Math.max(1, font.split(row.text(), TEXT_WIDTH).size());
                height += lines * font.lineHeight + (lines - 1) * LINE_SPACING;
            }
        }
        shown = List.copyOf(texts);
        return height + Math.max(0, children - 1) * ROW_GAP;
    }

    private LabelComponent label(Row row) {
        LabelComponent label = UIComponents.label(row.text());
        label.color(Color.ofArgb(runtime.color(row.token())));
        label.shadow(false /* shadow */);
        label.lineSpacing(LINE_SPACING);
        label.maxWidth(TEXT_WIDTH);
        return label;
    }

    private FlowLayout rule() {
        // 两节之间的细线：用淡字的颜色，跟着主题走。
        FlowLayout rule = UIContainers.horizontalFlow(Sizing.fixed(TEXT_WIDTH), Sizing.fixed(RULE_HEIGHT));
        rule.surface(Surface.flat(runtime.color(ThemeTokens.MUTED_TEXT)));
        return rule;
    }
}
