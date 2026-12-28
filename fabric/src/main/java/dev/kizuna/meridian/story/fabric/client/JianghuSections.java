package dev.kizuna.meridian.story.fabric.client;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import net.minecraft.network.chat.Component;

/**
 * 「江湖」窗里从上到下的几节：每节自己给几行字、收小以后的一行、内容变了的通知。
 * 排位小的在上；一节没有内容时返回空表，不占行也不画分隔。品德那一节排在 {@link #SHEET_ORDER}。
 */
public final class JianghuSections {
    /** 品德、取向和最近缘由那一节的排位；要排在它上面的节用更小的数。 */
    public static final int SHEET_ORDER = 50;
    private static final Map<Integer, Section> SECTIONS = new TreeMap<>();

    private JianghuSections() { }

    /** 一行字和它的颜色；颜色写界面框架的主题令牌（{@code ThemeTokens}），随主题换。press 有值时这一行点得动。 */
    public record Row(Component text, String token, Optional<Runnable> press) {
        public Row(Component text, String token) {
            this(text, token, Optional.empty());
        }
    }

    public interface Section {
        /** 现在要摆的几行，从上到下。 */
        List<Row> rows();

        /** 行下面再摆一幅风评轮盘；占窗口剩下的高度，所以至多一节给。没有就是空。 */
        default Optional<RumorWheelComponent.View> wheel() {
            return Optional.empty();
        }

        /** 窗口收小以后那一行；这一节眼下没什么可说时返回空，由排在后面的节来给。 */
        Optional<Component> summary();

        /** 内容变了就叫一次 changed；返回撤销登记的动作，关窗时调用。 */
        Runnable listen(Runnable changed);
    }

    /** 客户端初始化时登记一节；同一个排位只能登记一次。 */
    public static void register(int order, Section section) {
        if (SECTIONS.putIfAbsent(order, section) != null) {
            throw new IllegalArgumentException("江湖窗的排位已经有人占了：" + order);
        }
    }

    static List<Section> ordered() {
        return List.copyOf(SECTIONS.values());
    }
}
