package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.tomlj.Toml;
import org.tomlj.TomlArray;
import org.tomlj.TomlParseResult;
import org.tomlj.TomlTable;

/**
 * meridian-story-seats.toml：江湖榜五席的首胜规则，按席主的成长等级分档。
 *
 * <p>席主变强以后首胜跟着难一些，但有上限：每席一张表，成长等级超过最后一档的照最后一档算。
 * 动的只是留给应约人还手的时间，着数不变。成长等级由江湖人物账本给，这里只查表，不碰世界。</p>
 */
public final class SeatRules {
    public static final String DEFAULT_RESOURCE = "/meridian-story-seats.toml";
    /** 贺灯草两拳之间隔多久。 */
    public static final String PUNCH_INTERVAL = "punch_interval";
    /** 叶停桨、关泊声：来人贴在身前不出手，隔多久出一下。 */
    public static final String STRIKE_INTERVAL = "strike_interval";
    /** 叶停桨：劈空以后多快又劈空一下算追得太急。 */
    public static final String HASTE = "haste";
    /** 关泊声：上一下落定以后多快又来一下算连击。 */
    public static final String CHAIN = "chain";
    /** 姜照砚、费听潮：接住或化开以后多久之内打中算一着。 */
    public static final String WINDOW = "window";
    private static final String GRADE = "grade";
    private static final int MAX_GRADE = 1_000;
    private static final int MAX_TICKS = 1_200;
    /** 每席表里除了 grade 以外要写哪些数；每一档都要写全，不认识的键拒绝。 */
    private static final Map<Master, List<String>> FIELDS = fields();

    private final Map<Master, List<Tier>> tiers;

    private SeatRules(Map<Master, List<Tier>> tiers) {
        this.tiers = tiers;
    }

    /** 一档：从哪一级成长等级起算，这一档各项规则数（刻）。 */
    public record Tier(int grade, Map<String, Integer> numbers) {
        public Tier {
            numbers = Map.copyOf(numbers);
        }

        /** 这一档里某一项规则数；席主没有这一项是写代码的人问错了。 */
        public int ticks(String field) {
            Integer value = numbers.get(field);
            if (value == null) {
                throw new IllegalArgumentException("这一席的首胜规则里没有这一项：" + field);
            }
            return value;
        }
    }

    private static Map<Master, List<String>> fields() {
        var fields = new EnumMap<Master, List<String>>(Master.class);
        fields.put(Master.HE_DENGCAO, List.of(PUNCH_INTERVAL));
        fields.put(Master.YE_TINGJIANG, List.of(STRIKE_INTERVAL, HASTE));
        fields.put(Master.GUAN_BOSHENG, List.of(CHAIN, STRIKE_INTERVAL));
        fields.put(Master.JIANG_ZHAOYAN, List.of(WINDOW));
        fields.put(Master.FEI_TINGCHAO, List.of(WINDOW));
        return fields;
    }

    /** 这位席主在这个成长等级上用哪一档：起算等级不超过它的最高一档；负数照 0 算。 */
    public Tier tier(Master master, int grade) {
        Tier chosen = tiers.get(master).getFirst();
        for (Tier tier : tiers.get(master)) {
            if (tier.grade() <= grade) {
                chosen = tier;
            }
        }
        return chosen;
    }

    /** 这位席主的最后一档，也就是成长的上限。 */
    public Tier cap(Master master) {
        return tiers.get(master).getLast();
    }

    public static SeatRules load(Path path) {
        // 首次启动导出可编辑默认值；以后读取已有配置，不重写运营方的调整。
        try {
            if (!Files.exists(path)) {
                Files.createDirectories(path.toAbsolutePath().getParent());
                try (InputStream input = SeatRules.class.getResourceAsStream(DEFAULT_RESOURCE)) {
                    if (input == null) {
                        throw new IllegalStateException("缺少默认配置 " + DEFAULT_RESOURCE);
                    }
                    Files.copy(input, path);
                }
            }
            return parse(Files.readString(path));
        } catch (IOException failure) {
            throw new IllegalStateException("读不了五席首胜规则：" + path, failure);
        }
    }

    public static SeatRules defaults() {
        // 单测和没有配置目录的调用方直接读包内默认值。
        try (InputStream input = SeatRules.class.getResourceAsStream(DEFAULT_RESOURCE)) {
            if (input == null) {
                throw new IllegalStateException("缺少默认配置 " + DEFAULT_RESOURCE);
            }
            return parse(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException failure) {
            throw new IllegalStateException("读不了默认配置 " + DEFAULT_RESOURCE, failure);
        }
    }

    public static SeatRules parse(String text) {
        // 五席都要有表；不认识的席、不认识的键、缺的键、不从 0 起或不递增的档都拒绝，免得写错了还以为生效。
        TomlParseResult config = Toml.parse(text);
        if (config.hasErrors()) {
            throw new IllegalArgumentException("五席首胜规则格式不对：" + config.errors());
        }
        var tiers = new EnumMap<Master, List<Tier>>(Master.class);
        for (Master master : Master.values()) {
            tiers.put(master, List.copyOf(table(config, master)));
        }
        for (String key : config.keySet()) {
            if (tiers.keySet().stream().noneMatch(master -> master.key.equals(key))) {
                throw new IllegalArgumentException("五席首胜规则里有不认识的席主：" + key);
            }
        }
        return new SeatRules(tiers);
    }

    private static List<Tier> table(TomlParseResult config, Master master) {
        String missing = "五席首胜规则缺 " + master.key + " 的表（写成 [[" + master.key + "]] 一档一段）";
        if (!config.isArray(master.key)) {
            throw new IllegalArgumentException(missing);
        }
        TomlArray rows = config.getArray(master.key);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException(missing);
        }
        var tiers = new ArrayList<Tier>();
        for (int index = 0; index < rows.size(); index++) {
            if (!(rows.get(index) instanceof TomlTable row)) {
                throw new IllegalArgumentException(missing);
            }
            Tier tier = tier(master, row);
            int expected = tiers.isEmpty() ? 0 : tiers.getLast().grade() + 1;
            if (tiers.isEmpty() && tier.grade() != 0) {
                throw new IllegalArgumentException(master.key + " 的第一档要从成长等级 0 起：" + tier.grade());
            }
            if (tier.grade() < expected) {
                throw new IllegalArgumentException(master.key + " 各档的 grade 要一档比一档高：" + tier.grade());
            }
            tiers.add(tier);
        }
        return tiers;
    }

    private static Tier tier(Master master, TomlTable row) {
        List<String> fields = FIELDS.get(master);
        for (String key : row.keySet()) {
            if (!key.equals(GRADE) && !fields.contains(key)) {
                throw new IllegalArgumentException(master.key + " 的首胜规则里有不认识的键：" + key);
            }
        }
        var numbers = new HashMap<String, Integer>();
        for (String field : fields) {
            numbers.put(field, whole(master, row, field, 1, MAX_TICKS));
        }
        return new Tier(whole(master, row, GRADE, 0, MAX_GRADE), numbers);
    }

    private static int whole(Master master, TomlTable row, String key, int minimum, int maximum) {
        // 整数且在范围内；缺键、写成小数或字符串都拒绝。
        if (!row.isLong(key)) {
            throw new IllegalArgumentException(master.key + " 的首胜规则 " + key + " 要写整数：" + row.get(key));
        }
        long value = row.getLong(key);
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(
                    master.key + " 的首胜规则 " + key + " 要在 " + minimum + " 到 " + maximum + " 之间：" + value);
        }
        return (int) value;
    }
}
