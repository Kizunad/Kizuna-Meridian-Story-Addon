package dev.kizuna.meridian.story.fabric;

import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

/** 剧情演员姿态的核对：只看本仓写的标签、座位和朝向；标签怎么变成动作由 PA-Mobs 自己的 GameTest 管。 */
final class StoryPoseChecks {
    private static final double SEAT_TOLERANCE = 0.01;
    private static final float FACING_TOLERANCE = 1;
    private static final int FIRE_SEARCH = 3;
    /** 气泡最宽时的半宽（120 像素的行加两侧留白，每像素 0.025 格）和营火烟柱大致的半径，单位格。 */
    private static final double BUBBLE_HALF = 1.55;
    private static final double SMOKE_HALF = 0.6;
    private static final float FACING_OFFSET = 90;
    private static final double NEAR_SIDE = 46;

    private StoryPoseChecks() { }

    /** 演员被指定的姿态（去掉前缀；不含抱袖和一次性的交谈打断）。 */
    static Set<String> poses(Entity actor) {
        return actor.entityTags().stream()
                .filter(tag -> tag.startsWith(StoryPoses.PREFIX))
                .filter(tag -> !tag.equals(StoryPoses.SLEEVES) && !tag.equals(StoryPoses.TALK))
                .map(tag -> tag.substring(StoryPoses.PREFIX.length()))
                .collect(Collectors.toSet());
    }

    /** 坐在营火边摆的是 pose（例如算命人盘腿摆卦）：只指定了这一种，中心离火 18 px，面朝火。 */
    static void seatedAtFire(GameTestHelper test, Mob actor, String pose) {
        seatedAtFire(test, actor, pose, StoryPoses.SEAT_DISTANCE);
    }

    /**
     * 坐在营火斜对面、让开烟柱：公用火边坐，从玩家站的 {@code viewer} 看过去，烟柱中线离他头顶气泡的中线比
     * 气泡半宽加烟柱半径还远。
     */
    static void seatedClearOfSmoke(GameTestHelper test, Mob actor, Vec3 viewer) {
        var fire = seatedAtFire(test, actor, StoryPoses.CAMPFIRE, StoryPoses.CLEAR_DISTANCE);
        var toActor = actor.position().subtract(viewer).multiply(1, 0, 1);
        var toFire = fire.subtract(viewer).multiply(1, 0, 1);
        double along = toActor.dot(toFire);
        // 烟柱投到他那一远近上偏开多少格；在玩家背后的烟柱不算。
        double aside = along <= 0 ? Double.MAX_VALUE
                : toActor.length() * Math.abs(toActor.x * toFire.z - toActor.z * toFire.x) / along;
        test.assertTrue(aside > BUBBLE_HALF + SMOKE_HALF, "烟柱挡着气泡，只偏开 " + aside + " 格");
    }

    /**
     * 坐在 {@code viewer} 这一侧（四邻里最近的那格，偏开不过 45°）、中心离火 reach 格：烟柱在他身后，挡不到头顶的话。
     */
    static void seatedThisSideOfFire(GameTestHelper test, Mob actor, String pose, double reach, Vec3 viewer) {
        var fire = seatedAtFire(test, actor, pose, reach);
        var toActor = actor.position().subtract(fire).multiply(1, 0, 1).normalize();
        var toViewer = viewer.subtract(fire).multiply(1, 0, 1).normalize();
        double off = Math.toDegrees(Math.acos(Mth.clamp(toActor.dot(toViewer), -1, 1)));
        test.assertTrue(off < NEAR_SIDE, "没坐在玩家这一侧，偏开 " + off + "°");
    }

    /** 坐在营火边摆的是 pose，中心离火 reach 格，面朝火；返回火堆中心。 */
    static Vec3 seatedAtFire(GameTestHelper test, Mob actor, String pose, double reach) {
        var fire = BlockPos.findClosestMatch(actor.blockPosition(), FIRE_SEARCH, 1,
                pos -> actor.level().getBlockState(pos).is(BlockTags.CAMPFIRES));
        test.assertTrue(fire.isPresent(), "演员身边没有营火");
        var center = Vec3.atBottomCenterOf(fire.orElseThrow());
        double distance = actor.position().subtract(center).horizontalDistance();
        test.assertTrue(poses(actor).equals(Set.of(pose)), "火边的演员姿态不对，要 " + pose + "，实际 " + poses(actor));
        test.assertTrue(Math.abs(distance - reach) < SEAT_TOLERANCE,
                "离营火中心 " + distance + " 格，规格是 " + reach + " 格");
        facing(test, actor, center);
        return center;
    }

    static void facing(GameTestHelper test, Mob actor, Vec3 target) {
        double dx = target.x - actor.getX();
        double dz = target.z - actor.getZ();
        float expected = Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(dz, dx)) - FACING_OFFSET);
        float error = Math.abs(Mth.wrapDegrees(actor.getYRot() - expected));
        test.assertTrue(error < FACING_TOLERANCE, "没有面朝目标，偏了 " + error + "°");
    }
}
