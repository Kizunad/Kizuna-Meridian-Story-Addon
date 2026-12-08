package dev.kizuna.meridian.story.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;

public class SeatRulesTest {
    @Test
    public void gradeZeroIsTheNumbersTheBoutsWereTunedWith() {
        // 第 0 档就是成长之前调好的那一套数，一个都不能变。
        SeatRules rules = SeatRules.defaults();

        assertEquals(30, rules.tier(Master.HE_DENGCAO, 0).ticks("punch_interval"));
        assertEquals(30, rules.tier(Master.YE_TINGJIANG, 0).ticks("strike_interval"));
        assertEquals(40, rules.tier(Master.YE_TINGJIANG, 0).ticks("haste"));
        assertEquals(30, rules.tier(Master.GUAN_BOSHENG, 0).ticks("chain"));
        assertEquals(40, rules.tier(Master.GUAN_BOSHENG, 0).ticks("strike_interval"));
        assertEquals(20, rules.tier(Master.JIANG_ZHAOYAN, 0).ticks("window"));
        assertEquals(20, rules.tier(Master.FEI_TINGCHAO, 0).ticks("window"));
    }

    @Test
    public void growthTightensTheNumbersOneTierAtATimeUpToTheCap() {
        SeatRules rules = SeatRules.defaults();

        assertEquals(28, rules.tier(Master.HE_DENGCAO, 1).ticks("punch_interval"));
        assertEquals(26, rules.tier(Master.HE_DENGCAO, 2).ticks("punch_interval"));
        assertEquals(24, rules.tier(Master.HE_DENGCAO, 3).ticks("punch_interval"));
        assertEquals(33, rules.tier(Master.GUAN_BOSHENG, 1).ticks("chain"));
        assertEquals(31, rules.tier(Master.GUAN_BOSHENG, 3).ticks("strike_interval"));
        assertEquals(52, rules.tier(Master.YE_TINGJIANG, 3).ticks("haste"));
        assertEquals(19, rules.tier(Master.JIANG_ZHAOYAN, 1).ticks("window"));
        assertEquals(18, rules.tier(Master.FEI_TINGCHAO, 2).ticks("window"));
        // 上限：成长等级再高也照最后一档，五席都是。
        for (Master master : Master.values()) {
            assertEquals(3, rules.cap(master).grade());
            assertEquals(rules.cap(master), rules.tier(master, 3));
            assertEquals(rules.cap(master), rules.tier(master, 4));
            assertEquals(rules.cap(master), rules.tier(master, 1_000_000));
            assertEquals("负的成长等级照 0 算", rules.tier(master, 0), rules.tier(master, -5));
        }
        assertEquals(17, rules.tier(Master.JIANG_ZHAOYAN, 99).ticks("window"));
        assertEquals(17, rules.tier(Master.FEI_TINGCHAO, 99).ticks("window"));
    }

    @Test
    public void tiersMayLeaveGapsAndTheLowerTierHoldsUntilTheNextStarts() {
        // 运营方可以把档拉开：0、5 两档，等级 1 至 4 还在第 0 档。
        String sparse = bundled().replace("""
                [[jiang_zhaoyan]]
                grade = 1
                window = 19
                [[jiang_zhaoyan]]
                grade = 2
                window = 18
                [[jiang_zhaoyan]]
                grade = 3
                window = 17
                """, """
                [[jiang_zhaoyan]]
                grade = 5
                window = 15
                """);
        SeatRules rules = SeatRules.parse(sparse);

        assertEquals(20, rules.tier(Master.JIANG_ZHAOYAN, 4).ticks("window"));
        assertEquals(15, rules.tier(Master.JIANG_ZHAOYAN, 5).ticks("window"));
        assertEquals(15, rules.tier(Master.JIANG_ZHAOYAN, 50).ticks("window"));
    }

    @Test
    public void firstLoadExportsTheDefaultsAndLaterLoadsKeepEdits() throws IOException {
        Path file = Files.createTempDirectory("story-seats").resolve("config").resolve("meridian-story-seats.toml");

        assertEquals(20, SeatRules.load(file).tier(Master.FEI_TINGCHAO, 0).ticks("window"));
        assertTrue("首次读取没有导出默认配置", Files.exists(file));
        Files.writeString(file, Files.readString(file).replace("punch_interval = 24", "punch_interval = 22"));
        assertEquals(22, SeatRules.load(file).cap(Master.HE_DENGCAO).ticks("punch_interval"));
    }

    @Test
    public void malformedTablesAreRejected() {
        String defaults = bundled();

        // 缺一席、多一席、缺键、多键、小数、越界、不从 0 起、不递增、问了这一席没有的数。
        assertThrows(IllegalArgumentException.class, () -> SeatRules.parse(defaults.replace("[[he_dengcao]]", "[[he]]")));
        assertThrows(IllegalArgumentException.class,
                () -> SeatRules.parse(defaults + "\n[[zhou_qianbei]]\ngrade = 0\nwindow = 20\n"));
        assertThrows(IllegalArgumentException.class,
                () -> SeatRules.parse(defaults.replace("strike_interval = 30\n", "")));
        assertThrows(IllegalArgumentException.class,
                () -> SeatRules.parse(defaults.replace("punch_interval = 30", "punch_interval = 30\ntouches = 2")));
        assertThrows(IllegalArgumentException.class,
                () -> SeatRules.parse(defaults.replace("punch_interval = 30", "punch_interval = 30.5")));
        assertThrows(IllegalArgumentException.class,
                () -> SeatRules.parse(defaults.replace("punch_interval = 30", "punch_interval = 0")));
        assertThrows(IllegalArgumentException.class, () -> SeatRules.parse(
                defaults.replace("[[he_dengcao]]\ngrade = 0", "[[he_dengcao]]\ngrade = 1")));
        assertThrows(IllegalArgumentException.class, () -> SeatRules.parse(
                defaults.replace("grade = 2\npunch_interval = 26", "grade = 1\npunch_interval = 26")));
        assertThrows(IllegalArgumentException.class,
                () -> SeatRules.defaults().tier(Master.HE_DENGCAO, 0).ticks("window"));
    }

    private static String bundled() {
        try (InputStream input = SeatRules.class.getResourceAsStream(SeatRules.DEFAULT_RESOURCE)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
