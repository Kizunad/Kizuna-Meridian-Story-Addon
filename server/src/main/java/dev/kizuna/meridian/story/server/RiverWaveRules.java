package dev.kizuna.meridian.story.server;

/**
 * 踏江残页两式推出来的浪：走多远、多快，推人推船多重。只算数，不碰世界。
 * 每个数都乘这一次施放的身体加成（两腿此刻的力量，练得壮、累了、伤了都在里头）。
 */
public final class RiverWaveRules {
    /** 浪头每刻走这么远（格）。 */
    public static final double SPEED = 0.6;
    /** 推浪那一道半边宽（格）。 */
    public static final double HALF_WIDTH = 1.6;
    /** 推浪近处这一段（占全长）里的人直接掀翻。 */
    private static final double TOPPLE_SHARE = 1.0 / 3;
    /** 浪走到尽头时还剩几成劲。 */
    private static final double SPENT = 0.4;
    /** 站在水里的人每刻保留的水平速度（原版水里的阻力）。 */
    private static final double WATER_KEEP = 0.8;
    /** 站在地上（浅水没过脚面）每刻保留的水平速度。 */
    private static final double GROUND_KEEP = 0.546;
    /** 空船浮在水面，每刻保留的速度（原版船的水面阻力）。 */
    private static final double BOAT_KEEP = 0.9;
    private static final double BOAT_METERS = 6;
    /** 船上每多坐一个人，推出去的距离按这个数往下折。 */
    private static final double RIDER_WEIGHT = 0.4;
    /** 圈浪只让船晃一晃。 */
    private static final double RING_ROCK = 0.12;

    private RiverWaveRules() { }

    /** 浪走多远；maximum 是目录里写的基准格数。 */
    public static double reach(double maximum, double bodyScale) {
        return maximum * bodyScale;
    }

    /** 浪走到 distance 处还剩几成劲，1 到 {@link #SPENT}。 */
    public static double strength(double distance, double reach) {
        double share = reach <= 0 ? 1 : Math.clamp(distance / reach, 0, 1);
        return 1 - (1 - SPENT) * share;
    }

    /** 推浪近处的人站得再稳也翻。 */
    public static boolean topples(double distance, double reach) {
        return distance <= reach * TOPPLE_SHARE;
    }

    /** 要把人在水里推出去 meters 格，这一刻该给多大的水平速度。 */
    public static double push(double meters, boolean afloat) {
        return meters * (1 - (afloat ? WATER_KEEP : GROUND_KEEP));
    }

    /** 推浪给小船的水平速度：腿越有力越快，走远了劲小，坐的人越多越慢。 */
    public static double boat(double bodyScale, double strength, int riders) {
        return BOAT_METERS * bodyScale * strength * (1 - BOAT_KEEP) / (1 + RIDER_WEIGHT * riders);
    }

    /** 圈浪晃小船的水平速度。 */
    public static double rock(double bodyScale, double strength) {
        return RING_ROCK * bodyScale * strength;
    }
}
