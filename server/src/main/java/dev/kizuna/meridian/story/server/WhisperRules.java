package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.util.List;

/**
 * 路人窃窃私语的规则：按品德段选哪一组神情、两人怎么站、哪一刻谁做哪个动作、多久来一回。
 * 只算数，不碰世界；和「江湖」窗中心那幅耳语画用同一套品德段。
 */
public final class WhisperRules {
    /** 多久看一次有没有人要嘀咕（刻）。 */
    public static final int INTERVAL = 40;
    /** 玩家离说的人在这个范围里才起头（格）。 */
    public static final double NEAR = 5;
    public static final double FAR = 12;
    /** 两个村民本来就离得不远才会凑到一起（格）。 */
    public static final double PARTNER = 6;
    /** 凑近以后两人相距（格）。 */
    public static final double GAP = 1.25;
    /** 身子朝着对方，再朝玩家那一侧外撇这么多度。 */
    public static final double OPEN_DEGREES = 30;
    /** 同一个村民两回之间至少隔这么多刻。 */
    public static final long VILLAGER_REST = 2400;
    /** 前后两个动作之间留的空（刻）：剪辑播完才接下一个。 */
    static final int BREATH = 4;
    /** 说的人比听的人晚这么多刻偷看。 */
    static final int PEEK_LAG = 8;
    private static final int PEEK = 32;
    /** 听的人比说的人晚这么多刻散开：两人用同一段剪辑，同刻起播像照镜子。 */
    static final int PART_LAG = 6;

    private WhisperRules() { }

    public enum Role { TELL, HEAR }

    /** 神情：夸、闲话、怕。length 是凑近说话那一段的刻数，说和听同长。 */
    public enum Mood {
        PRAISE("praise", 70), PLAIN("plain", 60), DREAD("dread", 70);

        public final String key;
        public final int length;

        Mood(String key, int length) {
            this.key = key;
            this.length = length;
        }

        public static Mood of(Band band) {
            return switch (band) {
                case CHIVALROUS, UPRIGHT -> PRAISE;
                case NEUTRAL -> PLAIN;
                case CROOKED, RUTHLESS -> DREAD;
            };
        }
    }

    /** 散开：平常地散，或慌忙散。 */
    public enum Part {
        CALM("whisper_part_calm", 36), HURRY("whisper_part_hurry", 28);

        public final String gesture;
        public final int length;

        Part(String gesture, int length) {
            this.gesture = gesture;
            this.length = length;
        }

        public static Part of(Band band) {
            return band == Band.RUTHLESS ? HURRY : CALM;
        }
    }

    /** 起播后第 at 刻，role 这个人做 gesture（PA-Mobs 的手势名，不带 gesture_ 前缀）。 */
    public record Cue(int at, Role role, String gesture) { }

    /** 一场的动作单；partAt 是说的人开始散开那一刻，length 是全部演完的刻数。 */
    public record Script(List<Cue> cues, int partAt, int length) {
        public Script {
            cues = List.copyOf(cues);
        }
    }

    /**
     * 凑近说话 → 听的人先偷看、说的人跟着偷看 → 先后散开。照 {@link #stance} 的站位，玩家在听的人左前方、
     * 说的人右前方，所以两人的偷看是两段剪辑。
     */
    public static Script script(Band band) {
        var mood = Mood.of(band);
        var part = Part.of(band);
        int hearerPeek = mood.length + BREATH;
        int tellerPeek = hearerPeek + PEEK_LAG;
        int partAt = tellerPeek + PEEK + BREATH;
        return new Script(List.of(
                new Cue(0, Role.TELL, "whisper_" + mood.key + "_tell"),
                new Cue(0, Role.HEAR, "whisper_" + mood.key + "_hear"),
                new Cue(hearerPeek, Role.HEAR, "whisper_peek"),
                new Cue(tellerPeek, Role.TELL, "whisper_peek_tell"),
                new Cue(partAt, Role.TELL, part.gesture),
                new Cue(partAt + PART_LAG, Role.HEAR, part.gesture)), partAt, partAt + PART_LAG + part.length);
    }

    /** 多久来一回（推荐值，列给用户定）：名气越大越常见。 */
    public enum Cadence {
        QUIET(0, WuxiaRules.DAY, 10), KNOWN(1, WuxiaRules.DAY / 4, 20), FAMOUS(2, WuxiaRules.DAY / 8, 30);

        public final int fame;
        /** 同一名玩家看到两回之间至少隔多少刻。 */
        public final long cooldown;
        /** 冷却过后每次检查起头的百分比。 */
        public final int chance;

        Cadence(int fame, long cooldown, int chance) {
            this.fame = fame;
            this.cooldown = cooldown;
            this.chance = chance;
        }

        public static Cadence of(int fame) {
            return fame <= 0 ? QUIET : fame == 1 ? KNOWN : FAMOUS;
        }

        /** last 是上一回的游戏刻，从没有过时传负数；roll 是 0 到 99 的一掷。 */
        public boolean due(long now, long last, int roll) {
            return (last < 0 || now - last >= cooldown) && roll < chance;
        }
    }

    /** 水平面上的一个点或方向。 */
    public record Flat(double x, double z) { }

    /** 两人的站位和朝向（朝向是单位向量）：从玩家看过去，说的人在左，听的人在右。 */
    public record Stance(Flat teller, Flat hearer, Flat tellerFacing, Flat hearerFacing) { }

    /** 说的人站在原地不动，听的人站到他右边（玩家看过去的右边）GAP 格处。玩家和说的人不能在同一点上。 */
    public static Stance stance(Flat player, Flat teller) {
        double dx = teller.x() - player.x();
        double dz = teller.z() - player.z();
        double distance = Math.hypot(dx, dz);
        if (distance == 0) {
            throw new IllegalArgumentException("玩家和说话的人站在同一点上");
        }
        double forwardX = dx / distance;
        double forwardZ = dz / distance;
        // 面朝 (x, z) 时右手边是 (-z, x)：朝南（+z）看，右边是西（-x）。
        double rightX = -forwardZ;
        double rightZ = forwardX;
        double side = Math.cos(Math.toRadians(OPEN_DEGREES));
        double open = Math.sin(Math.toRadians(OPEN_DEGREES));
        return new Stance(teller, new Flat(teller.x() + rightX * GAP, teller.z() + rightZ * GAP),
                new Flat(rightX * side - forwardX * open, rightZ * side - forwardZ * open),
                new Flat(-rightX * side - forwardX * open, -rightZ * side - forwardZ * open));
    }
}
