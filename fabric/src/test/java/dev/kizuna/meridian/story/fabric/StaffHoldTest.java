package dev.kizuna.meridian.story.fabric;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 白蜡棍拿在手里要横过掌心、棍梢朝前：棍的剪辑都按挂点局部的棍梢 z = −18、棍根 z = 14 画。
 * 手里用哪个模型从物品定义里读，再用那个立体模型的上下两端和它的第三人称显示变换算出棍梢、棍根；
 * 换模型、改角度错了，或者物品栏不再用平面图标，就报红。
 */
public class StaffHoldTest {
    private static final Path ASSETS = Path.of("src/main/resources/assets/meridian_story");
    private static final String NAMESPACE = "meridian_story:";
    private static final float TIP = -18.0F;
    private static final float BUTT = 14.0F;
    private static final float SLACK = 1.5F;
    /** 模型坐标的中心，显示变换绕它转。 */
    private static final float CENTER = 8.0F;

    @Test
    public void rightHandHoldsStaffAcrossPalm() throws IOException {
        // 右手：按模型写的角度直接算。
        assertAlongShaft("thirdperson_righthand", 1);
    }

    @Test
    public void leftHandHoldsStaffAcrossPalm() throws IOException {
        // 左手：原版画左手时把 Y、Z 两个角和 X 位移反号。
        assertAlongShaft("thirdperson_lefthand", -1);
    }

    @Test
    public void inventoryKeepsFlatIcon() throws IOException {
        // 物品栏、地上、展示框、架子上仍是原来那张平面图标。
        for (String context : new String[] {"gui", "ground", "fixed", "on_shelf"}) {
            JsonObject icon = model(shownIn(context));
            assertEquals(context, "minecraft:item/generated", icon.get("parent").getAsString());
            assertEquals(context, NAMESPACE + "item/white_wax_staff",
                    icon.getAsJsonObject("textures").get("layer0").getAsString());
        }
    }

    private static void assertAlongShaft(String context, int mirror) throws IOException {
        // 立着的模型下端是棍根、上端是棍梢；两端都要落在杆轴上，前后不颠倒。
        JsonObject model = model(shownIn(context));
        assertTrue("手里的棍要是立体模型", model.has("elements"));
        JsonObject display = model.getAsJsonObject("display").getAsJsonObject(context);
        assertEnd(context + " 棍根", socket(display, mirror, end(model, "from", -1)), BUTT);
        assertEnd(context + " 棍梢", socket(display, mirror, end(model, "to", 1)), TIP);
    }

    private static String shownIn(String context) throws IOException {
        // 物品定义在这个显示场合选中的模型，没列到的场合走 fallback。
        JsonObject select = read("items/white_wax_staff.json").getAsJsonObject("model");
        assertEquals("minecraft:display_context", select.get("property").getAsString());
        for (var entry : select.getAsJsonArray("cases")) {
            JsonObject choice = entry.getAsJsonObject();
            for (var when : choice.getAsJsonArray("when")) {
                if (when.getAsString().equals(context)) {
                    return choice.getAsJsonObject("model").get("model").getAsString();
                }
            }
        }
        return select.getAsJsonObject("fallback").get("model").getAsString();
    }

    private static JsonObject model(String id) throws IOException {
        // 按模型 ID 读模型文件。
        assertTrue(id, id.startsWith(NAMESPACE));
        return read("models/" + id.substring(NAMESPACE.length()) + ".json");
    }

    private static JsonObject read(String file) throws IOException {
        // 读资源里的一份 JSON。
        return JsonParser.parseString(Files.readString(ASSETS.resolve(file))).getAsJsonObject();
    }

    private static Vector3f end(JsonObject model, String corner, int side) {
        // 最靠上（side = 1）或最靠下（−1）那一块的端面中心，换成离模型中心的距离。
        Vector3f found = null;
        for (var entry : model.getAsJsonArray("elements")) {
            JsonObject element = entry.getAsJsonObject();
            Vector3f middle = vector(element, "from").add(vector(element, "to")).mul(0.5F);
            middle.y = vector(element, corner).y;
            if (found == null || middle.y * side > found.y * side) {
                assertFalse("棍的两端不该是斜块", element.has("rotation"));
                found = middle;
            }
        }
        return found.sub(CENTER, CENTER, CENTER);
    }

    private static Vector3f socket(JsonObject display, int mirror, Vector3f point) {
        // 模型上的点 → 显示变换（缩放、转、移）→ 挂点局部（先绕 Y 转 180°，再绕 X 转 −90°）。
        Vector3f turn = vector(display, "rotation");
        Vector3f move = vector(display, "translation");
        point.mul(vector(display, "scale"));
        new Quaternionf().rotationXYZ((float) Math.toRadians(turn.x), (float) Math.toRadians(turn.y * mirror),
                (float) Math.toRadians(turn.z * mirror)).transform(point);
        point.add(move.x * mirror, move.y, move.z);
        return point.rotateY((float) Math.PI).rotateX((float) -Math.PI / 2);
    }

    private static Vector3f vector(JsonObject display, String key) {
        // 读显示变换里的三个数。
        JsonArray values = display.getAsJsonArray(key);
        return new Vector3f(values.get(0).getAsFloat(), values.get(1).getAsFloat(), values.get(2).getAsFloat());
    }

    private static void assertEnd(String name, Vector3f end, float along) {
        // 离杆轴（Y 向偏两像素的那条线）不超过 SLACK，沿轴的位置对得上剪辑用的棍长。
        assertTrue(name + " 不在杆轴上：" + end, Math.abs(end.x) < SLACK && Math.abs(end.y + 2) < SLACK);
        assertTrue(name + " 沿轴位置不对：" + end, Math.abs(end.z - along) < SLACK);
    }
}
