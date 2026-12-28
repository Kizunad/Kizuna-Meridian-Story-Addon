package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.RumorRules.Cadence;
import dev.kizuna.meridian.story.server.RumorRules.Side;
import dev.kizuna.meridian.story.server.RumorRules.Twist;
import dev.kizuna.meridian.story.server.RumorRules.Voice;
import dev.kizuna.meridian.story.server.RumorRules.Word;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.util.HashSet;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.Test;
import static org.junit.Assert.*;

public final class RumorRulesTest {
    private static final long SEED = RumorRules.seed(0x1234_5678_9ABC_DEF0L, 0x0FED_CBA9_8765_4321L);
    private static final long OTHER_SEED = RumorRules.seed(42L, 7L);
    private static final int ROLLS = 2_000;

    /** 一份账：开局取向一笔，再按给的分值各记一案；品德是全部之和。 */
    private static WuxiaJourney journey(String path, int opening, int... deltas) {
        var builder = WuxiaJourney.newBuilder().setPath(path).setAptitude(50);
        int morality = opening;
        builder.putLedger(WuxiaRules.OPENING + "/" + path, WuxiaEntry.newBuilder().setDelta(opening)
                .setReason(WuxiaRules.OPENING + "." + path).build());
        for (int i = 0; i < deltas.length; i++) {
            builder.putLedger("case" + i + "/act", WuxiaEntry.newBuilder().setDelta(deltas[i])
                    .setReason("case" + i + ".act").setNominal(deltas[i]).build());
            morality += deltas[i];
        }
        return builder.setMorality(Math.max(WuxiaRules.MORALITY_MIN, Math.min(WuxiaRules.MORALITY_MAX, morality)))
                .build();
    }

    @Test
    public void openingIsNotRenownAndBlankJourneyHasNoWords() {
        assertTrue("没选路没账也出词", RumorRules.words(WuxiaJourney.getDefaultInstance(), SEED).isEmpty());
        var kin = RumorRules.renown(journey("kin", 20));
        assertEquals("开局品德算成了名气", 0, kin.praise());
        assertEquals(0, kin.fame());
        var words = RumorRules.words(kin, SEED);
        assertEquals("刚选路时只有一个中性词", RumorRules.NEUTRAL_QUIET, words.size());
        assertEquals(Side.NEUTRAL, words.getFirst().side());
        assertFalse("中性词不该是重词", words.getFirst().heavy());
    }

    @Test
    public void smallDeedsGiveTwoNeutralWords() {
        var words = RumorRules.words(journey("sword", 0, 8, -6), SEED);
        assertEquals(RumorRules.NEUTRAL_STIRRED, words.size());
        assertTrue(words.stream().allMatch(word -> word.side() == Side.NEUTRAL));
    }

    @Test
    public void everyTwentyPointsAddsOneWordUpToSixPerSide() {
        var upright = RumorRules.renown(journey("sword", 0, 25, 20));
        assertEquals(Band.UPRIGHT, upright.band());
        assertEquals(2, upright.praiseWords());
        assertEquals(0, upright.blameWords());
        assertEquals(1, upright.fame());
        var famous = RumorRules.renown(journey("sword", 0, 30, 30, 30, 30, 30));
        assertEquals("每边至多六个词", RumorRules.MAX_WORDS_PER_SIDE, famous.praiseWords());
        assertEquals(Band.CHIVALROUS, famous.band());
        assertEquals(2, famous.fame());
        var words = RumorRules.words(famous, SEED);
        assertEquals(RumorRules.MAX_WORDS_PER_SIDE, words.size());
        assertTrue("六个词时前两个是重词", words.get(0).heavy() && words.get(1).heavy());
        assertFalse(words.get(2).heavy());
        assertEquals("同一个词出了两次", words.size(), new HashSet<>(words.stream().map(Word::id).toList()).size());
        assertTrue(words.stream().allMatch(word -> RumorRules.PRAISE.contains(word.id())));
    }

    @Test
    public void mixedRenownDrawsFromBothPools() {
        var mixed = RumorRules.renown(journey("sword", 0, 40, -45));
        assertEquals(Band.NEUTRAL, mixed.band());
        assertTrue("正负都不小、净值中立应算毁誉参半", mixed.mixed());
        assertEquals(1, mixed.fame());
        var words = RumorRules.words(mixed, SEED);
        assertEquals(List.of(Side.PRAISE, Side.PRAISE, Side.BLAME, Side.BLAME),
                words.stream().map(Word::side).toList());
        var lopsided = RumorRules.renown(journey("sword", 0, 20, -60));
        assertFalse("净值已偏邪，不算毁誉参半", lopsided.mixed());
        assertEquals(Band.CROOKED, lopsided.band());
    }

    @Test
    public void mixedThresholdIsAdjustable() {
        var mixed = RumorRules.renown(journey("sword", 0, 40, -45));
        assertTrue(mixed.mixed(2));
        assertFalse("每边只有两个词，门槛三个时不算", mixed.mixed(3));
        assertEquals("门槛小于 1 按 1 算", mixed.mixed(1), mixed.mixed(0));
        var empty = RumorRules.renown(journey("sword", 0));
        assertFalse("账是空的不算毁誉参半", empty.mixed(0));
    }

    @Test
    public void wordsStayStableWithinABandAndOnlyGrow() {
        var two = RumorRules.words(journey("sword", 0, 25, 20), SEED);
        var three = RumorRules.words(journey("sword", 0, 25, 20, 15, -5), SEED);
        assertEquals(Band.UPRIGHT, RumorRules.renown(journey("sword", 0, 25, 20, 15, -5)).band());
        assertEquals("同一段里重算换了词", two, RumorRules.words(journey("sword", 0, 25, 20), SEED));
        assertEquals("同段多攒只该往后添", two.stream().map(Word::id).toList(),
                three.stream().map(Word::id).toList().subList(0, 2));
        var otherPlayer = RumorRules.words(journey("sword", 0, 25, 20), OTHER_SEED);
        assertEquals(2, otherPlayer.size());
        // 跨段（偏正到侠义）换一批的顺序：只核对确实按段重排了，不要求每个词都换。
        var chivalrous = RumorRules.words(journey("sword", 0, 25, 20, 30), SEED);
        assertEquals(Band.CHIVALROUS, RumorRules.renown(journey("sword", 0, 25, 20, 30)).band());
        assertEquals(3, chivalrous.size());
    }

    @Test
    public void bandOrderDiffersAcrossBandsForSomeSeed() {
        // 跨段才换一批：在一批种子里，至少有人的排头词随段变了。
        boolean changed = false;
        for (long seed = 0; seed < 50 && !changed; seed++) {
            var upright = RumorRules.words(journey("sword", 0, 25, 20), seed);
            var chivalrous = RumorRules.words(journey("sword", 0, 25, 20, 20), seed);
            changed = !upright.getFirst().id().equals(chivalrous.getFirst().id());
        }
        assertTrue("跨段从来不换词", changed);
    }

    @Test
    public void papersOnlyCarryPoolWordsAndRespectVoices() {
        var praised = RumorRules.words(journey("sword", 0, 30, 30, 30), SEED);
        var blamed = RumorRules.words(journey("debt", -20, -30, -30, -30), SEED);
        var random = new SplittableRandom(3);
        int inaccurate = 0;
        int embellished = 0;
        for (int i = 0; i < ROLLS; i++) {
            var good = RumorRules.compose(praised, random).orElseThrow();
            assertNotEquals("好名声的纸不该是对头写的", Voice.RIVAL, good.voice());
            assertTrue(good.words().size() >= RumorRules.CLAIM_MIN && good.words().size() <= RumorRules.CLAIM_MAX);
            assertTrue(good.opener() >= 1 && good.opener() <= RumorRules.OPENERS);
            assertTrue(good.embellishment() >= 0 && good.embellishment() <= RumorRules.EMBELLISHMENTS);
            for (String word : good.words()) {
                assertTrue("纸上的词不在词池里：" + word,
                        RumorRules.PRAISE.contains(word) || RumorRules.BLAME.contains(word));
            }
            if (good.twist() == Twist.CROSSED) {
                assertEquals("张冠李戴应换成对面池的词", Side.BLAME, RumorRules.side(good.words().getLast()));
            } else {
                assertTrue("照实或说大的纸只说自己的褒词",
                        good.words().stream().allMatch(word -> RumorRules.side(word) == Side.PRAISE));
            }
            inaccurate += good.twist() == Twist.NONE ? 0 : 1;
            embellished += good.embellishment() > 0 ? 1 : 0;
            assertNotEquals("恶名的纸不该是受过恩的人写的", Voice.BENEFICIARY,
                    RumorRules.compose(blamed, random).orElseThrow().voice());
        }
        assertTrue("不准的纸太少或太多：" + inaccurate, inaccurate > ROLLS / 5 && inaccurate < ROLLS / 2);
        assertTrue("添油加醋太少或太多：" + embellished, embellished > ROLLS / 3 && embellished < ROLLS * 2 / 3);
    }

    @Test
    public void heavyWordsAreClaimedFirst() {
        var praised = RumorRules.words(journey("sword", 0, 30, 30, 30, 30, 30), SEED);
        var heavy = praised.stream().filter(Word::heavy).map(Word::id).toList();
        var random = new SplittableRandom(11);
        for (int i = 0; i < ROLLS; i++) {
            var paper = RumorRules.compose(praised, random).orElseThrow();
            // 张冠李戴换掉的是最后一个词，只看照实留下的那些：要么全是重词，要么重词都在。
            var kept = paper.twist() == Twist.CROSSED
                    ? paper.words().subList(0, paper.words().size() - 1) : paper.words();
            assertTrue("重词没先上纸 " + paper,
                    kept.stream().allMatch(heavy::contains) || kept.containsAll(heavy));
        }
    }

    @Test
    public void noPaperWithoutRenown() {
        var quiet = RumorRules.words(journey("kin", 20, 5), SEED);
        assertTrue(RumorRules.compose(quiet, new SplittableRandom(1)).isEmpty());
        assertTrue(RumorRules.compose(List.of(), new SplittableRandom(1)).isEmpty());
    }

    @Test
    public void cadenceHonoursFameCapAndCooldown() {
        long now = 100 * WuxiaRules.DAY;
        assertFalse("没名气也刷", Cadence.of(0).due(now, -1, 0, 0));
        var known = Cadence.of(1);
        assertTrue(known.due(now, -1, 0, 0));
        assertFalse("掷不中也刷", known.due(now, -1, 0, known.chance));
        assertFalse("城镇里已有一张还刷", known.due(now, -1, known.perTown, 0));
        assertFalse("冷却没过也刷", known.due(now, now - known.cooldown + 1, 0, 0));
        assertTrue(known.due(now, now - known.cooldown, 0, 0));
        var famous = Cadence.of(2);
        assertTrue("名满江湖时同城可躺两张", famous.due(now, -1, 1, 0));
        assertFalse(famous.due(now, -1, 2, 0));
        assertTrue("名气越大冷却越短", famous.cooldown < known.cooldown);
        assertTrue("名气越大越常见", famous.chance > known.chance);
    }

    @Test
    public void poolsAreDisjointAndSized() {
        var all = new HashSet<String>();
        all.addAll(RumorRules.PRAISE);
        all.addAll(RumorRules.BLAME);
        all.addAll(RumorRules.NEUTRAL);
        assertEquals("词池里有重复的键",
                RumorRules.PRAISE.size() + RumorRules.BLAME.size() + RumorRules.NEUTRAL.size(), all.size());
        assertTrue(RumorRules.PRAISE.size() >= RumorRules.MAX_WORDS_PER_SIDE + RumorRules.CLAIM_MAX);
        assertEquals(RumorRules.PRAISE.size(), RumorRules.BLAME.size());
    }

    @Test
    public void aboutOnePaperInThreeTellsTheLatestTrueDeed() {
        var journey = journey("sword", 0, 40, 40).toBuilder()
                .putLedger("a/1", dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry.newBuilder()
                        .setDelta(8).setReason("fallen.rescued").setAt(5).build())
                .putLedger("a/2", dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry.newBuilder()
                        .setDelta(10).setReason("escort_cart.returned").setAt(9).build())
                // 更近的两件：一件没配说法，一件分值太小，都不提。
                .putLedger("a/3", dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry.newBuilder()
                        .setDelta(20).setReason("passerby.odd").setAt(11).build())
                .putLedger("a/4", dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry.newBuilder()
                        .setDelta(2).setReason("debt.spared").setAt(12).build()).build();
        var words = RumorRules.words(RumorRules.renown(journey), 7);
        var random = new SplittableRandom(3);
        int told = 0;
        for (int i = 0; i < 900; i++) {
            var paper = RumorRules.compose(words, journey, random).orElseThrow();
            if (!paper.deed().isEmpty()) {
                told++;
                assertTrue(paper.deed(), paper.deed().matches("escort_cart\\.returned\\.[12]"));
                assertNotEquals("好事不会是对头写的", RumorRules.Voice.RIVAL, paper.voice());
                assertEquals(RumorRules.Twist.NONE, paper.twist());
            } else {
                assertFalse(paper.words().isEmpty());
            }
        }
        assertTrue("写真事的占 " + told + " / 900", told > 240 && told < 360);
        assertTrue(RumorRules.deed(journey("sword", 0, 40, 40)).isEmpty());
    }
}
