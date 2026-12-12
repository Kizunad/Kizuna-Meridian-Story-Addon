package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.server.RumorRules.Side;
import dev.kizuna.meridian.story.server.RumorRules.Word;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * 「江湖」窗里风评词的排布：中心一幅圆画，词从里到外、从重到轻往外摆。褒在上半圈，贬在下半圈，中性在左右两侧，
 * 不看颜色也分得出。只算位置，单位是界面像素；字宽由调用方量。摆不下的词不硬挤，记进 dropped。
 */
public final class RumorWheel {
    /** 重词放大的倍数。 */
    public static final float HEAVY_SCALE = 1.5f;
    /** 三档各自离中心多远：重、中、轻。 */
    private static final double[] REACH = {1.0, 1.5, 1.95};
    private static final double REACH_STEP = 13;
    private static final double DISC_GAP = 3;
    private static final double SIDE_GAP = 1.5;
    private static final double LINE_GAP = 1;
    /** 先按本档的圈摆，角度都占满了再一步步往外让。 */
    private static final int[] GROW = {0, 6, 12, 20};
    /** 一边词数到这么多，最末一个才算刚起头的轻词。 */
    private static final int LIGHT_FROM = 3;
    private static final int[] UPPER = {-90, -52, -128, -24, -156, -70, -110, -38, -142, -10, -170};
    private static final int[] SIDES = {0, 180, 14, 166, -14, -166};

    private RumorWheel() { }

    /** 词的轻重：重词大而靠里，轻词淡而在外圈。 */
    public enum Weight { HEAVY, PLAIN, FAINT }

    /** 摆好的一个词：左上角和占的宽高（已含放大）。 */
    public record Spoke(Word word, Weight weight, double x, double y, double width, double height) {
        public double centerX() {
            return x + width / 2;
        }

        public double centerY() {
            return y + height / 2;
        }

        boolean overlaps(Spoke other) {
            return x - SIDE_GAP < other.x + other.width + SIDE_GAP && other.x - SIDE_GAP < x + width + SIDE_GAP
                    && y - LINE_GAP < other.y + other.height + LINE_GAP && other.y - LINE_GAP < y + height + LINE_GAP;
        }
    }

    public record Layout(double centerX, double centerY, int disc, double stretch, List<Spoke> spokes,
                         List<Word> dropped) {
        public Layout {
            spokes = List.copyOf(spokes);
            dropped = List.copyOf(dropped);
        }

        /** 第 ring 道淡圈（0 起）的横、竖半径。 */
        public double ringY(int ring) {
            return disc / 2.0 + 7 + (REACH[ring] - 1) * REACH_STEP;
        }

        public double ringX(int ring) {
            return ringY(ring) * stretch;
        }
    }

    public static final int RINGS = REACH.length;

    /**
     * 在 width×height 的地方摆词，中心画直径 disc，横向拉长 stretch 倍。
     * textWidth 量一个词原大时的宽，lineHeight 是原大的字高。
     */
    public static Layout lay(List<Word> words, int width, int height, int disc, double stretch,
                             ToIntFunction<Word> textWidth, int lineHeight) {
        double cx = width / 2.0;
        double cy = height / 2.0;
        var spokes = new ArrayList<Spoke>();
        var dropped = new ArrayList<Word>();
        record Ranked(Word word, Weight weight) { }
        var ranked = words.stream().map(word -> new Ranked(word, weight(word, words)))
                .sorted(Comparator.comparing(Ranked::weight)).toList();
        for (Ranked next : ranked) {
            float scale = next.weight() == Weight.HEAVY ? HEAVY_SCALE : 1;
            double w = textWidth.applyAsInt(next.word()) * scale;
            double h = lineHeight * scale;
            Spoke spot = place(next.word(), next.weight(), w, h, cx, cy, width, height, disc, stretch, spokes);
            if (spot == null) {
                dropped.add(next.word());
            } else {
                spokes.add(spot);
            }
        }
        return new Layout(cx, cy, disc, stretch, spokes, dropped);
    }

    static Weight weight(Word word, List<Word> words) {
        if (word.side() == Side.NEUTRAL) {
            return Weight.FAINT;
        }
        if (word.heavy()) {
            return Weight.HEAVY;
        }
        var side = words.stream().filter(other -> other.side() == word.side()).toList();
        return side.size() >= LIGHT_FROM && side.getLast().equals(word) ? Weight.FAINT : Weight.PLAIN;
    }

    private static Spoke place(Word word, Weight weight, double w, double h, double cx, double cy, int width,
                               int height, int disc, double stretch, List<Spoke> taken) {
        for (int grow : GROW) {
            for (int degrees : word.side() == Side.NEUTRAL ? SIDES : UPPER) {
                double angle = Math.toRadians(word.side() == Side.BLAME ? -degrees : degrees);
                double ry = disc / 2.0 + DISC_GAP + h / 2 + (REACH[weight.ordinal()] - 1) * REACH_STEP + grow;
                double rx = ry * stretch + w / 2 * Math.abs(Math.cos(angle));
                var spoke = new Spoke(word, weight, cx + rx * Math.cos(angle) - w / 2,
                        cy + ry * Math.sin(angle) - h / 2, w, h);
                boolean inside = spoke.x >= 0 && spoke.y >= 0 && spoke.x + w <= width && spoke.y + h <= height;
                if (inside && clearOfDisc(spoke, cx, cy, disc) && taken.stream().noneMatch(spoke::overlaps)) {
                    return spoke;
                }
            }
        }
        return null;
    }

    private static boolean clearOfDisc(Spoke spoke, double cx, double cy, int disc) {
        double nearX = Math.clamp(cx, spoke.x, spoke.x + spoke.width);
        double nearY = Math.clamp(cy, spoke.y, spoke.y + spoke.height);
        return Math.hypot(nearX - cx, nearY - cy) >= disc / 2.0 + LINE_GAP;
    }
}
