package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.humanoid.fabric.ZhenqiLearnerFixture;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollDrops;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItem;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * 真炁篇在生存里拿不拿得到：掉卷要死的那个人会这一卷，所以目录写了谁掉，学卷表里也得有谁会。
 *
 * <p>先对两张表，再真生一个人、照招敌头目的正式教法学卷、打死掉卷；最后算野外专打一种生人平均几个出一卷。</p>
 */
public final class ZhenqiSourceGameTest {
    private static final String PREFIX = "meridian_story:";
    private static final String SUFFIX = "_zhenqi";
    private static final int TIMEOUT = 200;
    private static final int LOOT_ROLLS = 4000;
    private static final int LAST_HURT_TICKS = 100;
    private static final int ROW = 6;
    private static final int BIRTHS = 20_000;
    // 专打这一种生人，平均最多打死几个就该出一卷真炁篇：按两三个游戏夜晚打得到的数目定。
    private static final Map<String, Integer> MOST_KILLS = Map.of("minecraft:vindicator", 30,
            "minecraft:evoker", 15, "minecraft:pillager", 60, "minecraft:illusioner", 60);

    @GameTest(maxTicks = TIMEOUT)
    public void everyChapterHasSomeoneWhoLearnsAndDropsIt(GameTestHelper test) {
        // 每一篇：目录里写的每个掉卷的物种，学卷表都让它学；至少有一个；并且在招敌战利品里算稀有卷。
        List<TechniqueScrollItem> chapters = chapters();
        test.assertFalse(chapters.isEmpty(), "一篇真炁篇都没找到");
        for (TechniqueScrollItem chapter : chapters) {
            String volume = volume(chapter);
            List<String> species = droppers(chapter);
            test.assertFalse(species.isEmpty(), volume + " 没有哪种生人会掉");
            for (String each : species) {
                test.assertTrue(ZhenqiLearnerFixture.listed(each, volume), each + " 该掉 " + volume + "，学卷表里却不学它");
            }
            test.assertTrue(ZhenqiLearnerFixture.rare(volume), volume + " 不算稀有卷，招敌的战利品挑不到它");
        }
        test.succeed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void eliteWhoLearnedTheChapterDropsItToAPlayer(GameTestHelper test) {
        // 每一篇各生一个开好两手一足的真炁生人，照精锐头目教卷后真的学会；玩家打死会掉，死因不是玩家不掉。
        List<Mob> mobs = new ArrayList<>();
        try (var actor = StoryPlayer.join(test, UUID.randomUUID())) {
            var meridians = new ArrayList<>(YunxiPracticeBody.HANDS);
            meridians.add(YunxiPracticeBody.FOOT);
            for (TechniqueScrollItem chapter : chapters()) {
                String species = droppers(chapter).getFirst();
                var cell = new BlockPos(1 + mobs.size() % ROW, 2, 1 + mobs.size() / ROW);
                Vec3 at = Vec3.atBottomCenterOf(test.absolutePos(cell));
                Mob mob = ZhenqiLearnerFixture.spawn(test.getLevel(), species, at, meridians);
                mobs.add(mob);
                ZhenqiLearnerFixture.teachAsElite(mob, species);
                test.assertTrue(new TechniqueScrollDrops.KnowsVolume(volume(chapter)).knows(mob),
                        species + " 当了精锐头目也没学会 " + volume(chapter));
                test.assertTrue(drops(test, mob, actor.player(), chapter) > 0, species + " 死了不掉 " + volume(chapter));
                test.assertTrue(drops(test, mob, null, chapter) == 0, "不是玩家打死的也掉 " + volume(chapter));
            }
            test.succeed();
        } finally {
            mobs.forEach(Mob::discard);
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void huntingOneKindPaysOffWithinAFewNights(GameTestHelper test) {
        // 按正式的出生比例、学卷抽法和掉率算：专打一种生人，平均打死几个出一卷真炁篇。抽两万个固定的 UUID，每次跑结果一样。
        List<TechniqueScrollItem> chapters = chapters();
        MOST_KILLS.forEach((species, most) -> {
            double sum = 0;
            for (int index = 0; index < BIRTHS; index++) {
                var entity = UUID.nameUUIDFromBytes((species + index).getBytes(StandardCharsets.UTF_8));
                sum += chance(species, ZhenqiLearnerFixture.bornKnowing(species, entity), chapters);
            }
            double kills = BIRTHS / (sum * ZhenqiLearnerFixture.trueQiShare(species));
            System.out.printf("真炁篇来路 %s 平均打死 %.1f 个出一卷%n", species, kills);
            test.assertTrue(kills <= most, species + " 平均要打死 " + kills + " 个才出一卷真炁篇，最多该是 " + most);
        });
        test.succeed();
    }

    private static double chance(String species, List<String> known, List<TechniqueScrollItem> chapters) {
        // 会这几卷的一个生人被打死，至少掉一卷真炁篇的机会；各卷各自掷。
        double none = 1;
        for (var drop : TechniqueScrollDrops.drops()) {
            if (chapters.contains(drop.scroll()) && drop.entityType().toString().equals(species)
                    && known.contains(volume(drop.scroll()))) {
                none *= 1 - drop.chance();
            }
        }
        return 1 - none;
    }

    private static List<TechniqueScrollItem> chapters() {
        // 本仓目录里所有真炁篇的卷轴；以后再添一套也自动查到。
        return TechniqueScrollItems.scrolls().values().stream()
                .filter(item -> volume(item).startsWith(PREFIX) && volume(item).endsWith(SUFFIX))
                .toList();
    }

    private static String volume(TechniqueScrollItem item) {
        return item.scroll().volume().getId();
    }

    private static List<String> droppers(TechniqueScrollItem chapter) {
        // 目录里写了会掉这一卷的物种。
        return TechniqueScrollDrops.drops().stream().filter(drop -> drop.scroll() == chapter)
                .map(drop -> drop.entityType().toString()).toList();
    }

    private static int drops(GameTestHelper test, Mob mob, ServerPlayer killer, TechniqueScrollItem chapter) {
        // 走原版掉落入口抽很多次，数掉了几卷；killer 为空就当不是玩家打死的。
        var level = test.getLevel();
        var source = killer == null ? level.damageSources().generic() : level.damageSources().playerAttack(killer);
        if (killer != null) {
            mob.setLastHurtByPlayer(killer, LAST_HURT_TICKS);
        }
        var table = mob.getType().getDefaultLootTable().orElseThrow();
        List<ItemStack> found = new ArrayList<>();
        for (int roll = 0; roll < LOOT_ROLLS; roll++) {
            mob.dropFromLootTable(level, source, killer != null, table, found::add);
        }
        return found.stream().filter(stack -> stack.is(chapter)).mapToInt(ItemStack::getCount).sum();
    }
}
