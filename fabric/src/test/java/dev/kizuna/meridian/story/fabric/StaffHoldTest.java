package dev.kizuna.meridian.story.fabric;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * 白蜡棍拿在手里要横过掌心、棍梢朝前：棍的剪辑都按挂点局部的棍梢 z = −18、棍根 z = 14 画。
 * 棍的贴图从左下斜到右上，原版矛的手持贴图是另一条对角线，照抄矛的显示角度棍就顺着小臂竖过来，差整整 90 度。
 * 这里用贴图两角和模型的第三人称显示变换算出两端，换图或改角度错了就报红。
 */
public class StaffHoldTest {
    private static final Path ASSETS = Path.of("src/main/resources/assets/meridian_story");
    private static final float TIP = -18.0F;
    private static final float BUTT = 14.0F;
    private static final float SLACK = 1.5F;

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

    private static void assertAlongShaft(String context, int mirror) throws IOException {
        // 左下角是棍根、右上角是棍梢；两端都要落在杆轴上，前后不颠倒。
        BufferedImage icon = ImageIO.read(ASSETS.resolve("textures/item/white_wax_staff.png").toFile());
        int last = icon.getWidth() - 1;
        assertTrue("棍的贴图要从左下斜到右上", opaque(icon, 0, last) && opaque(icon, last, 0)
                && !opaque(icon, 0, 0) && !opaque(icon, last, last));
        String model = Files.readString(ASSETS.resolve("models/item/white_wax_staff.json"));
        JsonObject display = JsonParser.parseString(model).getAsJsonObject().getAsJsonObject("display")
                .getAsJsonObject(context);
        assertEnd(context + " 棍根", socket(display, mirror, -8), BUTT);
        assertEnd(context + " 棍梢", socket(display, mirror, 8), TIP);
    }

    private static boolean opaque(BufferedImage icon, int x, int y) {
        // 这一格有没有画东西。
        return icon.getRGB(x, y) >>> 24 != 0;
    }

    private static Vector3f socket(JsonObject display, int mirror, float corner) {
        // 贴图角点（离中心 corner 像素）→ 显示变换（缩放、转、移）→ 挂点局部（先绕 Y 转 180°，再绕 X 转 −90°）。
        Vector3f turn = vector(display, "rotation");
        Vector3f move = vector(display, "translation");
        Vector3f point = new Vector3f(corner, corner, 0).mul(vector(display, "scale"));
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
