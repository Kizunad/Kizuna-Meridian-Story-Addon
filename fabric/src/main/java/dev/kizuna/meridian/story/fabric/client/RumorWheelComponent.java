package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.inventoryui.client.ClientRuntime;
import dev.kizuna.inventoryui.theme.ThemeTokens;
import dev.kizuna.meridian.story.server.RumorRules.Side;
import dev.kizuna.meridian.story.server.RumorRules.Word;
import dev.kizuna.meridian.story.server.RumorWheel;
import dev.kizuna.meridian.story.server.RumorWheel.Layout;
import dev.kizuna.meridian.story.server.RumorWheel.Spoke;
import dev.kizuna.meridian.story.server.RumorWheel.Weight;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import io.wispforest.owo.ui.base.BaseUIComponent;
import io.wispforest.owo.ui.core.Color;
import io.wispforest.owo.ui.core.OwoUIGraphics;
import io.wispforest.owo.ui.core.Sizing;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * 「江湖」窗的风评轮盘：中心一幅耳语画（品德五段各一幅），往外辐射出江湖上传你的词。
 * 跟着窗口大小重排；窗口拉大以后画也大一号，右边多一栏最近三笔。品德、资质的数字只在悬停中心画时出现；
 * 悬停一个词出它的一句说明；窄得放不下整句「还有几个词」时只写个数，悬停那里出整句。
 */
public final class RumorWheelComponent extends BaseUIComponent {
    /** 缺省窗口里轮盘（含底下一行）要的高度。 */
    static final int HEIGHT = 96;
    private static final int FOOT = 12;
    /** 底下一行：段名和「还有几个词」之间至少空这么多；右端让开窗口右下角拉伸用的小三角。 */
    private static final int FOOT_GAP = 6;
    private static final int GRIP = 6;
    private static final String ELLIPSIS = "…";
    private static final int DISC = 38;
    private static final double STRETCH = 2.0;
    /** 宽高都到这么大才算拉大了的窗口。 */
    private static final int LARGE_WIDTH = 312;
    private static final int LARGE_HEIGHT = 130;
    private static final int LARGE_DISC = 56;
    private static final double LARGE_STRETCH = 1.55;
    private static final int RECENT_WIDTH = 112;
    private static final int RECENT_INSET = 6;
    private static final int RECENT_GAP = 3;
    private static final String BULLET = "· ";
    private static final int TEXTURE = 128;
    private static final int RING_DOTS = 72;
    private static final int RING_ALPHA = 0x40;
    private static final int RULE_ALPHA = 0x60;
    private static final int SPOKE_ALPHA = 0x58;
    private static final int FAINT_SPOKE_ALPHA = 0x30;
    private static final int FAINT_ALPHA = 0xA0;
    private static final int OPAQUE = 0xFF;
    private static final int RGB = 0xFFFFFF;
    private static final int UNTINTED = 0xFFFFFFFF;
    /** 褒是暖金、贬是冷紫，不靠红绿分；深色面板用亮的一对，浅色面板用深的一对。 */
    private static final int PRAISE_ON_DARK = 0xF0C86A;
    private static final int BLAME_ON_DARK = 0xB98DF2;
    private static final int PRAISE_ON_LIGHT = 0x8A5A00;
    private static final int BLAME_ON_LIGHT = 0x5B34A8;
    private static final int MID_GREY = 128;

    /** 轮盘要摆的东西：词、品德段、毁誉参半与否、底下一行、悬停中心画的几行、最近几笔（由旧到新）和它的标题。 */
    public record View(List<Word> words, Band band, boolean mixed, Component foot, List<Component> hover, Component recentTitle,
                List<Component> recent) {
        public View {
            words = List.copyOf(words);
            hover = List.copyOf(hover);
            recent = List.copyOf(recent);
        }
    }

    private final ClientRuntime runtime;
    private final View view;
    private Layout layout;
    private int laidWidth = -1;
    private int laidHeight = -1;
    private Language laidLanguage;
    /** 眼下挂着的提示：指着词是它的说明，指着「还有几个词」是整句，别处是中心画的几行。 */
    private List<Component> told;

    RumorWheelComponent(ClientRuntime runtime, View view) {
        this.runtime = runtime;
        this.view = view;
        sizing(Sizing.fill(), Sizing.expand());
        told = view.hover();
        tooltip(told);
    }

    public static Component word(Word word) {
        return Component.translatable("story.meridian_story.rumor.word." + word.id());
    }

    /** 悬停一个词时的一句说明。 */
    public static Component hint(Word word) {
        return Component.translatable("story.meridian_story.rumor.word_hint." + word.id());
    }

    /** 中心画：按品德段一幅；毁誉参半另换一幅两人争执的。 */
    static Identifier portrait(Band band, boolean mixed) {
        String key = mixed ? "mixed" : band.key;
        return Identifier.fromNamespaceAndPath("meridian_story", "textures/gui/jianghu/whisper_" + key + ".png");
    }

    /** 中心画圆心在屏幕上的位置（界面像素）。 */
    public int portraitX() {
        return x + (int) Math.round(layout().centerX());
    }

    public int portraitY() {
        return y + (int) Math.round(layout().centerY());
    }

    /** 窗口够大、右边带最近三笔的样子。 */
    public boolean large() {
        return width >= LARGE_WIDTH && height >= LARGE_HEIGHT;
    }

    /** 轮盘占的宽：拉大以后右边让给最近三笔。 */
    private int wheelWidth() {
        return large() ? width - RECENT_WIDTH : width;
    }

    /** 眼下的排布；窗口大小或界面语言变了才重算。验收也从这里看摆下了哪些词。 */
    public Layout layout() {
        var language = Language.getInstance();
        if (layout == null || laidWidth != width || laidHeight != height || laidLanguage != language) {
            laidLanguage = language;
            laidWidth = width;
            laidHeight = height;
            int room = Math.max(1, height - FOOT);
            int disc = Math.min(large() ? LARGE_DISC : DISC, Math.min(room, width));
            Font font = Minecraft.getInstance().font;
            layout = RumorWheel.lay(view.words(), wheelWidth(), room, disc, large() ? LARGE_STRETCH : STRETCH,
                    word -> font.width(word(word)), font.lineHeight);
        }
        return layout;
    }

    @Override
    public void draw(OwoUIGraphics context, int mouseX, int mouseY, float partialTicks, float delta) {
        var lay = layout();
        int muted = runtime.color(ThemeTokens.MUTED_TEXT) & RGB;
        rings(context, lay, muted);
        for (Spoke spoke : lay.spokes()) {
            line(context, lay, spoke);
        }
        int disc = lay.disc();
        context.blit(RenderPipelines.GUI_TEXTURED, portrait(view.band(), view.mixed()), x + (int) Math.round(lay.centerX() - disc / 2.0),
                y + (int) Math.round(lay.centerY() - disc / 2.0), 0, 0, disc, disc, TEXTURE, TEXTURE, TEXTURE, TEXTURE,
                UNTINTED);
        for (Spoke spoke : lay.spokes()) {
            text(context, spoke);
        }
        foot(context, muted);
        if (large()) {
            recent(context, muted);
        }
    }

    /** 三道淡淡的圈，一点一点画，词从里往外落在圈上。 */
    private void rings(OwoUIGraphics context, Layout lay, int color) {
        int right = x + wheelWidth();
        int bottom = y + height - FOOT;
        for (int ring = 0; ring < RumorWheel.RINGS; ring++) {
            for (int dot = 0; dot < RING_DOTS; dot++) {
                double angle = 2 * Math.PI * dot / RING_DOTS;
                int dotX = x + (int) Math.round(lay.centerX() + lay.ringX(ring) * Math.cos(angle));
                int dotY = y + (int) Math.round(lay.centerY() + lay.ringY(ring) * Math.sin(angle));
                if (dotX >= x && dotX < right && dotY >= y && dotY < bottom) {
                    context.fill(dotX, dotY, dotX + 1, dotY + 1, argb(RING_ALPHA, color));
                }
            }
        }
    }

    private void line(OwoUIGraphics context, Layout lay, Spoke spoke) {
        double angle = Math.atan2(spoke.centerY() - lay.centerY(), spoke.centerX() - lay.centerX());
        double fromX = lay.centerX() + (lay.disc() / 2.0 + 1) * Math.cos(angle);
        double fromY = lay.centerY() + (lay.disc() / 2.0 + 1) * Math.sin(angle);
        double toX = Math.clamp(fromX, spoke.x(), spoke.x() + spoke.width());
        double toY = Math.clamp(fromY, spoke.y(), spoke.y() + spoke.height());
        int alpha = spoke.weight() == Weight.FAINT ? FAINT_SPOKE_ALPHA : SPOKE_ALPHA;
        context.drawLine(x + (int) Math.round(fromX), y + (int) Math.round(fromY), x + (int) Math.round(toX),
                y + (int) Math.round(toY), 1, Color.ofArgb(argb(alpha, color(spoke.word().side()))));
    }

    private void text(OwoUIGraphics context, Spoke spoke) {
        int color = argb(spoke.weight() == Weight.FAINT ? FAINT_ALPHA : OPAQUE, color(spoke.word().side()));
        float scale = spoke.weight() == Weight.HEAVY ? RumorWheel.HEAVY_SCALE : 1;
        var pose = context.pose();
        pose.pushMatrix();
        try {
            pose.translate(x + Math.round(spoke.x()), y + Math.round(spoke.y()));
            pose.scale(scale, scale);
            context.text(Minecraft.getInstance().font, word(spoke.word()), 0, 0, color, false /* shadow */);
        } finally {
            pose.popMatrix();
        }
    }

    /** 左下一行段名和取向；有摆不下的词时右下说一声。 */
    private void foot(OwoUIGraphics context, int color) {
        Font font = Minecraft.getInstance().font;
        int top = y + height - font.lineHeight;
        var line = footLine();
        context.text(font, line.left(), x, top, argb(OPAQUE, color), false /* shadow */);
        line.more().ifPresent(more -> context.text(font, more, x + line.moreX(), top, argb(FAINT_ALPHA, color),
                false /* shadow */));
    }

    /** 底下一行实际写的：左边的段名和取向，右边的「还有几个词」和它左端离轮盘左边多远。 */
    private record FootLine(String left, Optional<Component> more, int moreX) { }

    /** 两段放得下就写整句；放不下右边只写个数，还放不下就截短左边，两段永远不叠。 */
    private FootLine footLine() {
        Font font = Minecraft.getInstance().font;
        int room = wheelWidth();
        String left = view.foot().getString();
        int dropped = layout().dropped().size();
        if (dropped == 0) {
            return new FootLine(clip(font, left, room - GRIP), Optional.empty(), room);
        }
        var more = more(dropped);
        if (font.width(left) + FOOT_GAP + font.width(more) + GRIP > room) {
            more = Component.literal("+" + dropped);
        }
        int moreX = room - GRIP - font.width(more);
        return new FootLine(clip(font, left, moreX - FOOT_GAP), Optional.of(more), moreX);
    }

    private static String clip(Font font, String text, int room) {
        return font.width(text) <= room ? text
                : font.plainSubstrByWidth(text, Math.max(0, room - font.width(ELLIPSIS))) + ELLIPSIS;
    }

    /** 底下一行现在写的字，左右各一段；两段叠着就报错。验收用。 */
    public List<String> footTexts() {
        var line = footLine();
        if (line.more().isPresent() && Minecraft.getInstance().font.width(line.left()) > line.moreX()) {
            throw new IllegalStateException("轮盘底下两段字叠着 " + line);
        }
        return line.more().map(more -> List.of(line.left(), more.getString())).orElse(List.of(line.left()));
    }

    private boolean overMore(double mouseX, double mouseY) {
        var line = footLine();
        double atX = mouseX - x - line.moreX();
        return line.more().filter(more -> atX >= 0 && atX < Minecraft.getInstance().font.width(more)
                && mouseY >= y + height - FOOT && mouseY < y + height).isPresent();
    }

    static Component more(int dropped) {
        return Component.translatable("story.meridian_story.wuxia.sheet.more", dropped);
    }

    private void recent(OwoUIGraphics context, int color) {
        Font font = Minecraft.getInstance().font;
        int rule = x + wheelWidth();
        context.fill(rule, y, rule + 1, y + height, argb(RULE_ALPHA, color));
        int left = rule + RECENT_INSET;
        int top = y;
        context.text(font, view.recentTitle(), left, top, argb(OPAQUE, color), false /* shadow */);
        top += font.lineHeight + RECENT_GAP;
        for (Component deed : view.recent()) {
            // 点单独画，折下去的行和上一行的字对齐；句尾留给分值的空格去掉，免得凭空多折一行。
            String line = deed.getString().strip();
            int indent = 0;
            if (line.startsWith(BULLET)) {
                line = line.substring(BULLET.length());
                indent = font.width(BULLET);
                context.text(font, Component.literal(BULLET), left, top, runtime.color(ThemeTokens.TEXT),
                        false /* shadow */);
            }
            for (var part : font.split(Component.literal(line), RECENT_WIDTH - RECENT_INSET - indent)) {
                context.text(font, part, left + indent, top, runtime.color(ThemeTokens.TEXT), false /* shadow */);
                top += font.lineHeight;
            }
            top += RECENT_GAP;
        }
    }

    @Override
    public boolean shouldDrawTooltip(double mouseX, double mouseY) {
        // 指着词出那个词的说明，指着「还有几个词」出整句，指着中心画出数字，空处不出。提示内容只在换了指的东西时重摆。
        var lay = layout();
        var note = wordAt(mouseX, mouseY).map(RumorWheelComponent::hint)
                .or(() -> overMore(mouseX, mouseY) ? Optional.of(more(lay.dropped().size())) : Optional.empty());
        var tell = note.map(List::of).orElse(view.hover());
        if (!tell.equals(told)) {
            told = tell;
            tooltip(tell);
        }
        return super.shouldDrawTooltip(mouseX, mouseY) && (note.isPresent()
                || Math.hypot(mouseX - x - lay.centerX(), mouseY - y - lay.centerY()) <= lay.disc() / 2.0);
    }

    private Optional<Word> wordAt(double mouseX, double mouseY) {
        double atX = mouseX - x;
        double atY = mouseY - y;
        return layout().spokes().stream().filter(spoke -> atX >= spoke.x() && atX < spoke.x() + spoke.width()
                && atY >= spoke.y() && atY < spoke.y() + spoke.height()).findFirst().map(Spoke::word);
    }

    private int color(Side side) {
        boolean dark = bright(runtime.color(ThemeTokens.TEXT));
        return switch (side) {
            case PRAISE -> dark ? PRAISE_ON_DARK : PRAISE_ON_LIGHT;
            case BLAME -> dark ? BLAME_ON_DARK : BLAME_ON_LIGHT;
            case NEUTRAL -> runtime.color(ThemeTokens.MUTED_TEXT) & RGB;
        };
    }

    /** 正文是亮字，面板就是深色的；面板色本身可能半透明，不拿它判断。 */
    private static boolean bright(int argb) {
        return ((argb >> 16 & 0xFF) + (argb >> 8 & 0xFF) + (argb & 0xFF)) / 3 > MID_GREY;
    }

    private static int argb(int alpha, int rgb) {
        return alpha << 24 | rgb & RGB;
    }
}
