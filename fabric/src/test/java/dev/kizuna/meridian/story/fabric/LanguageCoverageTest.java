package dev.kizuna.meridian.story.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 源码和数据文件里点名的每一句话，语言文件里都要有：漏了的，玩家看到的是一串键名（首见陈恪那五句就这样漏过）。
 *
 * <p>三种写法都查：整条键（字面量、常量，或两样相加）；相加以后还要再接变量的，至少有一条键以它开头；
 * 只写键尾、由别处接上前缀的（{@code narrate(player, "first.scene")}），至少有一条键以它结尾。整个由变量拼的查不到。
 */
public class LanguageCoverageTest {
    private static final Path LANGUAGES = Path.of("src/main/resources/assets/meridian_story/lang");
    private static final Path DATA = Path.of("src/main/resources/data");
    private static final List<Path> SOURCES = List.of(Path.of("src/main/java"), Path.of("../server/src/main/java"));
    /** 带点、却不是文字键的字面量：原版物品译名、骨架名、本组声音库的声音名。 */
    private static final Set<String> NOT_TEXT = Set.of("filled_map.buried_treasure", "geometry.player.classic", "meridian.no_taunt",
            "town.bell.temple", "town.flint.strike", "ui.goal.done", "ui.goal.revealed", "ui.item.pickup",
            "ui.scroll.open", "weapon.scabbard.snap", "weapon.scabbard.surge");
    /** 镇名的词写在城镇附属里，没写的显示原名（带退回文字），不会露键名。 */
    private static final String TOWN_NAMES = "story.meridian_story.board.town.name.";
    /** 实体标签、别的附属的键：头两段里有附属编号。 */
    private static final Pattern FOREIGN = Pattern.compile("(?:\\w+\\.)?(?:meridian_|kizuna_)\\w+\\..*");
    private static final Pattern OWN = Pattern.compile("[a-z_.]+\\.meridian_story\\..*");
    private static final Pattern COMMENT = Pattern.compile("(?s)/\\*.*?\\*/|(?<![:\"])//[^\\n]*");
    private static final Pattern CONSTANT = Pattern.compile("static\\s+final\\s+String\\s+(\\w+)\\s*=\\s*([^;]+);");
    private static final String ATOM = "(?:\"[^\"\\n]*\"|(?:\\w+\\.)?[A-Z][A-Z_0-9]+\\b(?!\\s*[.(]))";
    private static final Pattern EXPRESSION = Pattern.compile("(" + ATOM + "(?:\\s*\\+\\s*" + ATOM + ")*)(\\s*\\+)?");
    private static final Pattern PART = Pattern.compile("\"([^\"]*)\"|(?:(\\w+)\\.)?(\\w+)");
    private static final Pattern TAIL = Pattern.compile("\"[a-z_0-9]+(?:\\.[a-z_0-9]+)+\"");
    /** 只有一个词的键尾，只在这几种说话的调用里认。 */
    private static final Pattern SPOKEN = Pattern.compile(
            "\\b(?:narrate|speak|say)\\([^;\"()]*\"([a-z_0-9]+)\"(?!\\s*\\+)");
    private static final Pattern DATA_KEY = Pattern.compile("\"([a-z_]+\\.meridian_story\\.[a-z_0-9.]+)\"");

    @Test
    public void bothLanguagesHoldTheSameKeys() throws IOException {
        assertEquals("中英两份的键不一样", keys("zh_cn"), keys("en_us"));
    }

    @Test
    public void everyNamedLineIsWritten() throws IOException {
        var keys = keys("zh_cn");
        var tails = new TreeSet<String>();
        for (String key : keys) {
            for (int dot = key.indexOf('.'); dot >= 0; dot = key.indexOf('.', dot + 1)) {
                tails.add(key.substring(dot + 1));
            }
        }
        var texts = sources();
        var constants = new HashMap<String, String>();
        texts.forEach((owner, text) -> {
            Matcher constant = CONSTANT.matcher(text);
            while (constant.find()) {
                constants.put(owner + "." + constant.group(1), constant.group(2).strip());
            }
        });
        var missing = new TreeMap<String, String>();
        int[] checked = new int[1];
        texts.forEach((owner, text) -> {
            Matcher found = EXPRESSION.matcher(text);
            while (found.find()) {
                String key = value(owner, found.group(1), constants, 0);
                if (key == null) {
                    continue;
                }
                boolean open = found.group(2) != null || key.endsWith(".");
                if (key.equals(TOWN_NAMES)) {
                    continue;
                }
                if (OWN.matcher(key).matches()) {
                    checked[0]++;
                    if (open ? keys.ceiling(key) == null || !keys.ceiling(key).startsWith(key) : !keys.contains(key)) {
                        missing.putIfAbsent(key, owner + ":" + line(text, found.start()));
                    }
                } else if (!open && TAIL.matcher(found.group(1)).matches() && !tails.contains(key)
                        && !keys.contains(key) && !NOT_TEXT.contains(key) && !FOREIGN.matcher(key).matches()) {
                    missing.putIfAbsent("…" + key, owner + ":" + line(text, found.start()));
                }
            }
            Matcher spoken = SPOKEN.matcher(text);
            while (spoken.find()) {
                if (!tails.contains(spoken.group(1))) {
                    missing.putIfAbsent("…" + spoken.group(1), owner + ":" + line(text, spoken.start()));
                }
            }
        });
        assertTrue("没扫到几条，扫描规则坏了：" + checked[0], checked[0] > 100);
        assertTrue("语言文件里没有这些，玩家会看到键名：" + missing, missing.isEmpty());
    }

    @Test
    public void everyKeyInDataIsWritten() throws IOException {
        var keys = keys("zh_cn");
        var missing = new TreeMap<String, String>();
        try (Stream<Path> files = Files.walk(DATA)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".json")).toList()) {
                Matcher key = DATA_KEY.matcher(Files.readString(file));
                while (key.find()) {
                    if (!keys.contains(key.group(1))) {
                        missing.putIfAbsent(key.group(1), DATA.relativize(file).toString());
                    }
                }
            }
        }
        assertTrue("语言文件里没有这些，玩家会看到键名：" + missing, missing.isEmpty());
    }

    private static TreeSet<String> keys(String language) throws IOException {
        return new TreeSet<>(JsonParser.parseString(Files.readString(LANGUAGES.resolve(language + ".json")))
                .getAsJsonObject().keySet());
    }

    /** 类名 → 去掉注释的源码；行数不变。 */
    private static Map<String, String> sources() throws IOException {
        var texts = new TreeMap<String, String>();
        for (Path root : SOURCES) {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    texts.put(file.getFileName().toString().replace(".java", ""), COMMENT.matcher(Files.readString(file))
                            .replaceAll(comment -> "\n".repeat((int) comment.group().chars()
                                    .filter(c -> c == '\n').count())));
                }
            }
        }
        return texts;
    }

    /** 字面量、常量相加的值；有认不出的一截就为空。 */
    private static String value(String owner, String expression, Map<String, String> constants, int depth) {
        var value = new StringBuilder();
        for (String piece : expression.strip().split("\\s*\\+\\s*")) {
            Matcher part = PART.matcher(piece);
            if (!part.matches()) {
                return null;
            }
            if (part.group(1) != null) {
                value.append(part.group(1));
                continue;
            }
            String home = part.group(2) == null ? owner : part.group(2);
            String constant = constants.get(home + "." + part.group(3));
            String inner = constant == null || depth > 4 ? null : value(home, constant, constants, depth + 1);
            if (inner == null) {
                return null;
            }
            value.append(inner);
        }
        return value.toString();
    }

    private static int line(String text, int offset) {
        return (int) text.substring(0, offset).chars().filter(c -> c == '\n').count() + 1;
    }
}
