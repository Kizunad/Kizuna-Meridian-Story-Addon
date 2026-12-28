package dev.kizuna.meridian.story.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.kizuna.meridian.human.fabric.HumanRevivalLines;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;

/**
 * 新玩家走查的几处开局修正：按出身发的盘缠（用户 12-04 定）、出身专属的复活虚弱句、
 * 取向和资质的悬停不再许诺没做的东西（D14）、心情低落的说明写清影响（D17）。
 */
public final class NewPlayerStartGameTest {
    private static final int LIMIT = 600;
    private static final int SILVER_FRAGMENT = 100;
    /** 每个出身开局带三份干粮（走查 12-25：孤星饿到 0）。 */
    private static final int RATIONS = 3;

    @GameTest(maxTicks = LIMIT)
    public void ordinaryStartsWithAHundredAndTwentyCoins(GameTestHelper test) {
        purse(test, PhysiqueScene.ORDINARY, 120);
    }

    @GameTest(maxTicks = LIMIT)
    public void graveKeeperStartsWithSixtyCoins(GameTestHelper test) {
        purse(test, GraveVisits.ORIGIN, 60);
    }

    @GameTest(maxTicks = LIMIT)
    public void loneStarStartsWithThirtyCoins(GameTestHelper test) {
        purse(test, PhysiqueScene.LONE, 30);
    }

    private static void purse(GameTestHelper test, String origin, int expected) {
        // 选定出身后身上的铜钱、碎银合起来正好这么多文，只给一次；复活句里带上这个出身的专属句。
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, origin));
        PhysiqueGameTest.chooseKeepingPurse(test, person, origin).thenExecute(() -> {
            var player = person.player();
            var inventory = player.getInventory();
            int value = inventory.countItem(item("copper_cash")) + SILVER_FRAGMENT * inventory.countItem(item("silver_fragment"));
            test.assertTrue(value == expected, origin + " 开局盘缠 " + value + " 文，应为 " + expected);
            int food = inventory.countItem(net.minecraft.world.item.Items.BREAD);
            test.assertTrue(food == RATIONS, origin + " 开局干粮 " + food + " 份，应为 " + RATIONS);
            var lines = HumanRevivalLines.candidates(player);
            String path = Identifier.parse(origin).getPath();
            for (String other : List.of("grave_keeper", "lone_star")) {
                // 看第二句：守墓人头一句说的是旧剑，剑还没到手就不出（GraveGameTest 核那一句）。
                boolean has = lines.contains("story.meridian_story.revival.weak." + other + ".2");
                test.assertTrue(has == other.equals(path), origin + " 的复活句候选里 " + other + " 的专属句" + (has ? "多了" : "少了"));
            }
            person.close();
        }).thenSucceed();
    }

    private static Item item(String path) {
        return BuiltInRegistries.ITEM.getValue(Identifier.fromNamespaceAndPath("meridian_currency", path));
    }

    @GameTest(maxTicks = LIMIT)
    public void pathAndAptitudeHintsPromiseOnlyWhatExists(GameTestHelper test) throws Exception {
        // D14：门课、白苇馆的沉桩托掌、灰栈的双拍截腕、三条线的结局都还没有，悬停不许提；五档资质各说各的。
        for (String locale : List.of("zh_cn", "en_us")) {
            var lang = lang(locale);
            List<String> keys = new java.util.ArrayList<>();
            for (String path : List.of("sword", "kin", "debt")) {
                keys.add("story.meridian_story.wuxia.preview." + path);
            }
            List<String> hints = new java.util.ArrayList<>();
            for (int aptitude : List.of(40, 45, 50, 55, 60)) {
                hints.add(lang.get("story.meridian_story.wuxia.hint.aptitude." + aptitude).getAsString());
                keys.add("story.meridian_story.wuxia.hint.aptitude." + aptitude);
            }
            for (String key : keys) {
                String text = lang.get(key).getAsString();
                for (String promise : List.of("门课", "白苇馆", "沉桩托掌", "灰栈", "双拍截腕", "同舟归里", "渡口偿命", "留擂传招")) {
                    test.assertTrue(!text.contains(promise), locale + " " + key + " 还许诺了「" + promise + "」：" + text);
                }
            }
            test.assertTrue(hints.stream().distinct().count() == hints.size(), locale + " 资质悬停有重复的句子");
            // D17：心情低落要说出影响有多大。
            String homesick = lang.get("effect.meridian_story.homesick.note").getAsString();
            test.assertTrue(locale.equals("en_us") ? homesick.contains("80") : homesick.contains("八成"),
                    locale + " 心情低落的说明没写影响多大：" + homesick);
        }
        test.succeed();
    }

    private static JsonObject lang(String locale) throws Exception {
        try (var in = NewPlayerStartGameTest.class.getResourceAsStream(
                "/assets/meridian_story/lang/" + locale + ".json")) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
