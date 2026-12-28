package dev.kizuna.meridian.story.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import dev.kizuna.meridian.story.server.JianghuRumors.Item;
import dev.kizuna.meridian.story.server.JianghuRumors.Kind;
import dev.kizuna.meridian.story.server.JianghuRumors.Rumor;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.junit.Test;

public class JianghuRumorsTest {
    private static final long SEED = 20261204L;
    private static final String FEI = "meridian_story:fei_tingchao";
    private static final String GUAN = "meridian_story:guan_bosheng";
    private static final String HE = "meridian_story:he_dengcao";

    @Test
    public void onlyTheWinnerIsNamed() {
        for (Kind kind : Kind.values()) {
            var rumor = JianghuRumors.pick(List.of(new Item(FEI, kind, 100, "someone")), SEED, 100).getFirst();
            org.junit.Assert.assertEquals(kind == Kind.DEFEATED, rumor.names());
        }
        org.junit.Assert.assertFalse(
                JianghuRumors.pick(List.of(new Item(FEI, Kind.DEFEATED, 100)), SEED, 100).getFirst().names());
    }

    @Test
    public void nothingHappenedMeansNothingIsSaid() {
        assertEquals(List.of(), JianghuRumors.pick(List.of(), SEED, 100));
    }

    @Test
    public void onlyTheLastThirtyDaysAreStillTalkedAbout() {
        // 今天是第 100 日：第 71 日的事还在说（含今天共 30 日），第 70 日的不说了，明天的事更不会提前传开。
        var fresh = new Item(FEI, Kind.DEFEATED, 71);
        var stale = new Item(GUAN, Kind.DEFEATED, 70);
        var future = new Item(HE, Kind.DEFEATED, 101);

        List<Rumor> rumors = JianghuRumors.pick(List.of(fresh, stale, future), SEED, 100);

        assertEquals(List.of(fresh), rumors.stream().map(Rumor::item).toList());
    }

    @Test
    public void theSameDayInTheSameWorldAlwaysTellsTheSameRumors() {
        List<Item> items = busy();

        List<Rumor> first = JianghuRumors.pick(items, SEED, 100);
        var shuffled = new ArrayList<>(items);
        java.util.Collections.reverse(shuffled);

        assertEquals(JianghuRumors.LIMIT, first.size());
        assertEquals("同一天再点一次钟换了说法", first, JianghuRumors.pick(items, SEED, 100));
        assertEquals("挑哪几条不该看事情的先后摆法", first, JianghuRumors.pick(shuffled, SEED, 100));
    }

    @Test
    public void otherDaysAndOtherWorldsHearDifferentRumors() {
        List<Item> items = busy();
        var byDay = new HashSet<List<Rumor>>();
        var bySeed = new HashSet<List<Rumor>>();
        for (int step = 0; step < 20; step++) {
            byDay.add(JianghuRumors.pick(items, SEED, 100 + step));
            bySeed.add(JianghuRumors.pick(items, SEED + step, 100));
        }

        assertTrue("二十天里听到的总是同两条 " + byDay, byDay.size() > 3);
        assertTrue("二十个世界听到的总是同两条 " + bySeed, bySeed.size() > 3);
    }

    @Test
    public void oneDayNeverTellsTwoRumorsAboutTheSamePerson() {
        // 费听潮一个人出了四类事，关泊声一类：不管哪天，两条传闻说的都是两个人。
        var items = List.of(new Item(FEI, Kind.DEFEATED, 95), new Item(FEI, Kind.LEVEL_UP, 96),
                new Item(FEI, Kind.LEARNED, 97), new Item(FEI, Kind.SLAIN, 98), new Item(GUAN, Kind.PREVAILED, 99));
        for (long today = 99; today < 99 + JianghuRumors.FRESH_DAYS - 4; today++) {
            List<Rumor> rumors = JianghuRumors.pick(items, SEED, today);

            assertEquals(2, rumors.size());
            assertNotEquals(rumors.get(0).item().character(), rumors.get(1).item().character());
        }
    }

    @Test
    public void repeatedEventsOfOneKindCountOnceAndTheLatestIsKept() {
        var items = List.of(new Item(FEI, Kind.LEVEL_UP, 80), new Item(FEI, Kind.LEVEL_UP, 90),
                new Item(FEI, Kind.LEVEL_UP, 85));

        List<Rumor> rumors = JianghuRumors.pick(items, SEED, 100);

        assertEquals(1, rumors.size());
        assertEquals(90, rumors.getFirst().item().day());
    }

    @Test
    public void everyVariantIsReachableAndStaysInsideItsKind() {
        // 每一类事的每一种说法都挑得到，序号不越界；语言文件照这些键写。
        for (Kind kind : Kind.values()) {
            var seen = new HashSet<Integer>();
            for (long today = 0; today < 200; today++) {
                Rumor rumor = JianghuRumors.pick(List.of(new Item(FEI, kind, today)), SEED, today).getFirst();
                assertTrue(rumor.key(), rumor.variant() >= 1 && rumor.variant() <= kind.variants);
                assertEquals("rumor." + kind.key + "." + rumor.variant(), rumor.key());
                seen.add(rumor.variant());
            }
            assertEquals(kind + " 有说法从来挑不到 " + seen, kind.variants, seen.size());
        }
    }

    private static List<Item> busy() {
        return List.of(new Item(FEI, Kind.DEFEATED, 95), new Item(FEI, Kind.LEVEL_UP, 96),
                new Item(GUAN, Kind.PREVAILED, 97), new Item(HE, Kind.DISRUPTED, 98),
                new Item("meridian_story:ye_tingjiang", Kind.SLAIN, 99),
                new Item("meridian_story:chen_ke", Kind.LEARNED, 99));
    }

    @Test
    public void theWaitIsToldInThreeRoughSpans() {
        // 养伤还要几日（含今天）说成三档：只剩今天是「明日就行」，两三日是「还得几日」，再久是「多等些日子」。
        assertEquals("soon", JianghuRumors.wait(1));
        assertEquals("days", JianghuRumors.wait(2));
        assertEquals("days", JianghuRumors.wait(3));
        assertEquals("long", JianghuRumors.wait(4));
        assertEquals("long", JianghuRumors.wait(8));
    }
}
