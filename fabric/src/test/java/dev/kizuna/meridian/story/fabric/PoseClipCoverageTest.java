package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.playeranimation.mobs.MobClipIndex;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * 本仓按名字调用的 NPC 动作和 PA 的剪辑表核对一遍：找不到剪辑时 PA-Mobs 只打一行 WARN，NPC 就干站着，所以缺了要在这里报红。
 *
 * <p>调用名从本仓源码里扫：经 {@link StoryPoses} 的 pose、ground、rise、seat、gesture、cue 、{@link StoryScrolls#hand}
 * 和 {@link StoryHandover} 的 play、begin
 * 传进去的字符串字面量和字符串常量（三元式两边都算）。递卷时按江湖榜高手的键拼出来的名字，按 {@link WuxiaRules.Master} 逐个补上。
 * 变量传进来的名字（来客登记的动作）不在这里查，由登记方查（Contributor-NPCs 登记时就核对）。
 *
 * <p>剧情演员穿玩家皮肤、播玩家骨架版；{@link #ROBED} 里那几处的演员是原版村民类，播 {@code _robed}。
 * 名字到剪辑 ID 的换算和 PA-Mobs 一样：
 * <ul>
 *   <li>手势 {@code gesture_<名>}；</li>
 *   <li>活计 {@code idle_<名>}；</li>
 *   <li>叉腰、抱臂、背手走平和姿态 {@code calm_*}。</li>
 * </ul>
 */
public class PoseClipCoverageTest {
    private static final Path SOURCES = Path.of("src/main/java");
    /**
     * 已知还没有剪辑的名字，0.1.2 补；补上一个就删一条（补上了还留着，这里也报红）。
     * 名字 → 谁在做。
     */
    private static final Map<String, String> PENDING = Map.ofEntries(
            // 遗命弟子穿玩家皮肤，PA 只有村民骨架版 gesture_bequest_disciple_scroll_robed。
            Map.entry("gesture_bequest_disciple_scroll", "遗命弟子·递卷（玩家骨架版），0.1.2"),
            // 五席里只有第五席何灯草还没有递卷动作。
            Map.entry("gesture_he_dengcao_scroll", "五席·何灯草·赠卷，0.1.2"));
    /**
     * 演员是原版村民类、播 {@code _robed} 的调用处（类名 → 演员）。PA-Mobs 只给换了玩家骨架的播玩家版，
     * 其余村民、流浪商人、女巫、灾厄村民播 {@code _robed}。
     */
    private static final Map<String, String> ROBED = Map.of(
            "RoadScrolls", "拦路头目：crisis_party 的 road_scout、baleful_road 头目都是 minecraft:pillager");
    /** 不按 {@code idle_<名>} 换算的活计：火边坐是 PA-Mobs 自带的那套，叉腰、抱臂、背手走平和姿态。 */
    private static final Map<String, String> SPECIAL = Map.of(
            StoryPoses.CAMPFIRE, "campfire_warm_loop",
            StoryPoses.AKIMBO, "calm_akimbo",
            StoryPoses.ARMS_CROSSED, "calm_arms_folded",
            StoryPoses.HANDS_BEHIND, "calm_hands_behind");
    private static final Pattern CONSTANT = Pattern.compile("static\\s+final\\s+String\\s+(\\w+)\\s*=\\s*\"([^\"]*)\"\\s*;");
    private static final Pattern CALL = Pattern.compile(
            "\\b(StoryPoses\\.(?:pose|ground|rise|seat|gesture|cue)|StoryScrolls\\.hand|StoryHandover\\.(?:play|begin))\\s*\\(");
    private static final Pattern TOKEN = Pattern.compile("\"([^\"]*)\"|\\b([A-Za-z_][\\w.]*)\\b");

    @Test
    public void everyNamedClipExists() throws IOException {
        var clips = new TreeMap<String, String>();
        scan(clips);
        for (var master : WuxiaRules.Master.values()) {
            clips.putIfAbsent("gesture_" + master.key + "_scroll", "WuxiaGifts 递卷·" + master.key);
        }
        assertTrue("没扫到任何调用名，扫描规则坏了", clips.size() > 10);
        var missing = new ArrayList<String>();
        var stale = new TreeSet<String>();
        clips.forEach((clip, where) -> {
            if (!MobClipIndex.has(clip) && !PENDING.containsKey(clip)) {
                missing.add(clip + "（" + where + "）");
            }
        });
        PENDING.keySet().stream().filter(MobClipIndex::has).forEach(stale::add);
        PENDING.keySet().stream().filter(clip -> !clips.containsKey(clip)).forEach(clip -> stale.add(clip + "（已不再调用）"));
        assertTrue("PA 里没有这些剪辑，NPC 会干站着：" + missing, missing.isEmpty());
        assertTrue("白名单里这些已经补上或不用了，删掉：" + stale, stale.isEmpty());
    }

    /** 扫本仓源码：剪辑 ID → 第一处调用。 */
    private static void scan(Map<String, String> clips) throws IOException {
        Map<String, String> texts = new HashMap<>();
        Map<String, String> constants = new HashMap<>();
        try (Stream<Path> files = Files.walk(SOURCES)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                String text = Files.readString(file);
                String owner = file.getFileName().toString().replace(".java", "");
                texts.put(owner, text);
                Matcher constant = CONSTANT.matcher(text);
                while (constant.find()) {
                    constants.put(owner + "." + constant.group(1), constant.group(2));
                }
            }
        }
        texts.forEach((owner, text) -> {
            Matcher call = CALL.matcher(text);
            while (call.find()) {
                String entry = call.group(1);
                List<String> args = arguments(text, call.end());
                String where = owner + ":" + line(text, call.start()) + " " + entry.substring(entry.indexOf('.') + 1);
                for (String name : names(entry, args, owner, constants)) {
                    clips.putIfAbsent(clip(entry, name) + (ROBED.containsKey(owner) ? "_robed" : ""), where);
                }
            }
        });
    }

    private static List<String> names(String entry, List<String> args, String owner, Map<String, String> constants) {
        List<String> picked = switch (entry) {
            case "StoryPoses.pose" -> args.subList(Math.min(1, args.size()), args.size());
            case "StoryPoses.seat" -> args.size() >= 4 ? List.of(args.getLast()) : List.of("StoryPoses.CAMPFIRE");
            case "StoryScrolls.hand" -> args.size() >= 4 ? List.of(args.get(3)) : List.of();
            case "StoryHandover.begin" -> args.size() >= 3 ? List.of(args.get(2)) : List.of();
            default -> args.size() >= 2 ? List.of(args.get(1)) : List.of();
        };
        var names = new ArrayList<String>();
        for (String argument : picked) {
            String expression = argument;
            // 拼出来的名字（a + "_scroll"）不在这里猜，另行补。
            if (expression.contains("+")) {
                continue;
            }
            // 三元式只看两个分支，条件里的常量不是动作名。
            int question = expression.indexOf('?');
            if (question >= 0) {
                expression = expression.substring(question + 1);
            }
            Matcher token = TOKEN.matcher(expression);
            while (token.find()) {
                if (token.group(1) != null) {
                    names.add(token.group(1));
                    continue;
                }
                String identifier = token.group(2);
                String value = constants.get(identifier.contains(".") ? identifier : owner + "." + identifier);
                if (value != null) {
                    names.add(value);
                }
            }
        }
        return names;
    }

    private static String clip(String entry, String name) {
        if (entry.equals("StoryPoses.gesture") || entry.equals("StoryPoses.cue") || entry.equals("StoryScrolls.hand")
                || entry.startsWith("StoryHandover.")) {
            return "gesture_" + name;
        }
        return SPECIAL.getOrDefault(name, "idle_" + name);
    }

    /** 从左括号后面起，按顶层逗号切开实参，到配对的右括号为止。 */
    private static List<String> arguments(String text, int from) {
        var args = new ArrayList<String>();
        int depth = 0;
        int start = from;
        boolean quoted = false;
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' && text.charAt(i - 1) != '\\') {
                quoted = !quoted;
            } else if (quoted) {
                continue;
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && depth > 0) {
                depth--;
            } else if (c == ')' || (c == ',' && depth == 0)) {
                args.add(text.substring(start, i).strip());
                start = i + 1;
                if (c == ')') {
                    break;
                }
            }
        }
        return args;
    }

    private static int line(String text, int offset) {
        return (int) text.substring(0, offset).chars().filter(c -> c == '\n').count() + 1;
    }
}
