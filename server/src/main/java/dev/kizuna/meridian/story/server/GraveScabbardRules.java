package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.config.TomlFile;
import java.nio.file.Path;

/** 剑鞘佩剑残血效果的配置与纯计算：什么时候触发、给多少、扣多少耐久、什么时候显裂口。 */
public final class GraveScabbardRules {
    public static final String FILE_NAME = "meridian-story-scabbard.toml";
    public static final long DAY_TICKS = 24_000;
    private static final int TICKS_PER_SECOND = 20;
    private static final double MAX_DURATION_SECONDS = 600;
    private static final double MAX_PEAK = 3;
    private static GraveScabbardRules configuredRules = defaults();
    private final double triggerHealthRatio;
    private final double combatWindowSeconds;
    private final double durationSeconds;
    private final double burstPeak;
    private final double recoveryPeak;
    private final double staminaRestoreRatio;
    private final double cooldownDays;
    private final double durabilityCostRatio;
    private final double crackRatio;
    private final double sharpenBase;

    private GraveScabbardRules(double[] values) {
        // 顺序同 parse；启动时固定。
        this.triggerHealthRatio = values[0];
        this.combatWindowSeconds = values[1];
        this.durationSeconds = values[2];
        this.burstPeak = values[3];
        this.recoveryPeak = values[4];
        this.staminaRestoreRatio = values[5];
        this.cooldownDays = values[6];
        this.durabilityCostRatio = values[7];
        this.crackRatio = values[8];
        this.sharpenBase = values[9];
    }

    public static GraveScabbardRules defaults() {
        // 无 Minecraft 宿主的测试沿用随包默认配置。
        return parse(TomlFile.resource(GraveScabbardRules.class, "/" + FILE_NAME));
    }

    public static GraveScabbardRules configured() {
        return configuredRules;
    }

    public static void configure(Path file) {
        // 首次启动写出可编辑配置，损坏配置明确拒绝启动。
        configuredRules = parse(TomlFile.readOrExport(file, GraveScabbardRules.class, "/" + FILE_NAME));
    }

    public static GraveScabbardRules parse(String text) {
        // 每项都校验范围，缺项拒绝。
        var data = TomlFile.parse(text, FILE_NAME);
        return new GraveScabbardRules(new double[] {
            number(data.get("trigger_health_ratio"), 0, 1),
            number(data.get("combat_window_seconds"), 1, Double.MAX_VALUE),
            number(data.get("duration_seconds"), 1, MAX_DURATION_SECONDS),
            number(data.get("burst_peak"), 1, MAX_PEAK),
            number(data.get("recovery_peak"), 1, MAX_PEAK),
            number(data.get("stamina_restore_ratio"), 0, 1),
            number(data.get("cooldown_days"), 0, Double.MAX_VALUE),
            number(data.get("durability_cost_ratio"), 0, 1),
            number(data.get("crack_ratio"), 0, 1),
            number(data.get("sharpen_base"), 0, 1),
        });
    }

    private static double number(Object value, double minimum, double maximum) {
        if (!(value instanceof Number number)) {
            throw new IllegalArgumentException(FILE_NAME + " 缺项或不是数字");
        }
        double result = number.doubleValue();
        if (!Double.isFinite(result) || result < minimum || result > maximum) {
            throw new IllegalArgumentException(FILE_NAME + " 数值越界：" + result);
        }
        return result;
    }

    /** 原版生命比例到没到触发线。 */
    public boolean lowHealth(float health, float maxHealth) {
        return maxHealth > 0 && health > 0 && health <= maxHealth * triggerHealthRatio;
    }

    /** 最近一次交手（tick）离现在还在不在「战斗中」的窗口里。 */
    public boolean inCombat(long lastExchangeTick, long nowTick) {
        return lastExchangeTick >= 0 && nowTick - lastExchangeTick <= combatWindowSeconds * TICKS_PER_SECOND;
    }

    /** 上次触发（在线 tick，没有触发过为负）到现在冷却过没有。 */
    public boolean cooled(long lastTriggerOnline, long nowOnline) {
        return lastTriggerOnline < 0 || nowOnline - lastTriggerOnline >= Math.round(cooldownDays * DAY_TICKS);
    }

    public long durationMillis() {
        return Math.round(durationSeconds * 1000);
    }

    public int durationTicks() {
        return (int) Math.round(durationSeconds * TICKS_PER_SECOND);
    }

    public double burstPeak() {
        return burstPeak;
    }

    public double recoveryPeak() {
        return recoveryPeak;
    }

    public double staminaRestoreRatio() {
        return staminaRestoreRatio;
    }

    public double sharpenBase() {
        return sharpenBase;
    }

    /** 一次触发要扣的耐久点数，向上取整、至少 1 点：五分之一时第五次一定扣到底（187 点的剑四舍五入成 37，五次只到 185）。 */
    public int durabilityCost(int maxDamage) {
        return Math.max(1, (int) Math.ceil(maxDamage * durabilityCostRatio));
    }

    /**
     * 触发扣耐久后的损耗值。扣到底时停在只剩 1 点，返回值等于 maxDamage − 1，由调用方记「将断」：
     * 剑不在触发的那一刻断，而在效果结束后的下一次挥击或受击时断。
     */
    public int damageAfterTrigger(int damage, int maxDamage) {
        return Math.min(maxDamage - 1, damage + durabilityCost(maxDamage));
    }

    /** 剩余耐久低于裂口线没有。 */
    public boolean cracked(int damage, int maxDamage) {
        return maxDamage > 0 && maxDamage - damage < maxDamage * crackRatio;
    }

    /** 回复的疲劳点数：各运动肌疲劳上限 × 比例，不超过它现有的疲劳。 */
    public double fatigueRelief(double fatigue, double fatigueCapacity) {
        return Math.min(Math.max(0, fatigue), fatigueCapacity * staminaRestoreRatio);
    }
}
