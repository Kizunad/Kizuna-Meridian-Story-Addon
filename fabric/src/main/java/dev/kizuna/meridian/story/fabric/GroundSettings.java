package dev.kizuna.meridian.story.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;

/**
 * 剧情建筑落地的随包配置：数据包里的一个文件，整合包可以用同名文件盖掉。
 * 管铺设每刻的时间上限和保底件数、地基往下最多补几格、占地四周清树的范围、门前清出的地面、地基边缘的过渡圈数，
 * 以及预先占下的地有人待过多久以内还照原处建（{@code fresh.visit_ticks}，刻）。
 */
record GroundSettings(double tickMillis, double softShare, int floorPieces, int foundationDepth, int treeMargin, int apronDepth,
                      int apronHalfWidth, int edgeBlend, int visitTicks) {
    static final Identifier FILE = Identifier.parse("meridian_story:meridian_story/site/ground.json");
    static final GroundSettings DEFAULT = new GroundSettings(2.0, 0.5, 64, 24, 3, 3, 1, 2, 200);
    private static volatile GroundSettings current = DEFAULT;

    static GroundSettings current() {
        return current;
    }

    /** 文件缺了用随包默认，写坏了报错并保留重载前的定义。 */
    static GroundSettings load(MinecraftServer server) {
        var file = server.getResourceManager().getResource(FILE);
        if (file.isEmpty()) {
            return DEFAULT;
        }
        try (var reader = file.get().openAsReader()) {
            var root = JsonParser.parseReader(reader).getAsJsonObject();
            var paving = root.getAsJsonObject("paving");
            return new GroundSettings(
                    paving.get("tick_millis").getAsDouble(),
                    paving.get("soft_share").getAsDouble(),
                    paving.get("floor_pieces").getAsInt(),
                    depth(root, "foundation", "max_depth"),
                    depth(root, "trees", "margin"),
                    depth(root, "door", "apron_depth"),
                    depth(root, "door", "apron_half_width"),
                    depth(root, "edge", "blend"),
                    // 这一节是后加的：照老样子写的同名文件没有它，用默认值。
                    root.has("fresh") ? depth(root, "fresh", "visit_ticks") : DEFAULT.visitTicks());
        } catch (IOException | RuntimeException invalid) {
            throw new IllegalArgumentException("剧情建筑落地配置 " + FILE, invalid);
        }
    }

    static void configure(GroundSettings settings) {
        current = settings;
    }

    private static int depth(JsonObject root, String section, String key) {
        return root.getAsJsonObject(section).get(key).getAsInt();
    }

    long tickNanos() {
        return Math.round(tickMillis * 1_000_000);
    }

    /** 铺设一刻里到了这个时刻就不再开新的一小件，留出一小件的余量不超上限。 */
    long softNanos() {
        return Math.round(tickMillis * softShare * 1_000_000);
    }
}
