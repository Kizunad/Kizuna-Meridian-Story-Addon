package dev.kizuna.meridian.story.fabric;

import dev.kizuna.backpack3d.api.NpcEquipment;
import dev.kizuna.meridian.humanoid.fabric.BirthOutfits;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeciesBirths;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import java.util.List;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/**
 * 换上整套甲以后难打多少：同一个玩家、同一把铁剑的伤害，量穿和不穿各要打几下才倒。随从多出一半以上就太硬了，
 * 要换轻一档的甲（orch 12-25）；头目和总镖头只记数。
 */
public final class StoryOutfitGameTest {
    /** 每种各打这么多人，取平均；命中部位随机，人少了看不准。 */
    private static final int SAMPLES = 60;
    private static final float IRON_SWORD = 6;
    private static final int MOST_HITS = 300;
    private static final double MOST_EXTRA = 1.5;
    private static final BlockPos SPOT = new BlockPos(2, 2, 2);
    /** 随从：出场时一来好几个。 */
    private static final List<String> FOLLOWERS = List.of("story_escort_guard", "story_bandit");
    /** 只记数：头目一场一个；官兵札甲（{@code soldier}）还没有人穿，先量出来定追兵穿哪套。 */
    private static final List<String> NOTED = List.of("story_escort_chief", "story_bandit_chief", "soldier");

    @GameTest(maxTicks = 400)
    public void followersTakeAtMostHalfAgainAsManyBlowsInTheirArmor(GameTestHelper test) {
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        double bare = blows(test, player, "");
        var table = new StringBuilder();
        for (String outfit : Stream.concat(NOTED.stream(), FOLLOWERS.stream()).toList()) {
            double worn = blows(test, player, outfit);
            table.append("%s %.2f 下，%.2f 倍；".formatted(outfit, worn, worn / bare));
            if (FOLLOWERS.contains(outfit)) {
                test.assertTrue(worn <= bare * MOST_EXTRA, outfit + " 太硬，不穿 " + bare + " 下：" + table);
            }
        }
        System.out.printf("[穿甲要多打几下] 不穿 %.2f 下；%s%n", bare, table);
        test.succeed();
    }

    /**
     * 平均几下打倒一个凡人；{@code outfit} 为空就是不穿。甲每下只挡几个百分点，会淹在命中部位的起伏里，
     * 所以不拿下数证明甲算进去了，改看挨打时甲有没有磨损。
     */
    private static double blows(GameTestHelper test, Player player, String outfit) {
        var level = test.getLevel();
        int total = 0;
        for (int i = 0; i < SAMPLES; i++) {
            var mob = EntityTypes.VINDICATOR.create(level, EntitySpawnReason.COMMAND);
            mob.setPos(Vec3.atBottomCenterOf(test.absolutePos(SPOT)));
            mob.setNoAi(true);
            HumanoidSpeciesBirths.birth(mob, HumanoidTier.MORTAL);
            if (!outfit.isEmpty()) {
                test.assertTrue(BirthOutfits.dressAs(mob, outfit) && NpcEquipment.worn(mob).size() == 4,
                        outfit + " 没穿齐四件");
            }
            test.assertTrue(level.addFreshEntity(mob), "挨打的人没生成");
            int hits = 0;
            boolean scuffed = outfit.isEmpty();
            while (!mob.isDeadOrDying() && hits < MOST_HITS) {
                mob.invulnerableTime = 0; // 只数下数，不等无敌时间
                mob.hurtServer(level, level.damageSources().playerAttack(player), IRON_SWORD);
                hits++;
                // 断气时会掉甲，只在还活着时看：有一件磨了耐久，或已经打碎。
                scuffed = scuffed || !mob.isDeadOrDying() && (NpcEquipment.worn(mob).size() < 4
                        || NpcEquipment.worn(mob).stream().anyMatch(piece -> piece.stack().isDamaged()));
            }
            test.assertTrue(scuffed, outfit + " 挨了 " + hits + " 下，甲一点没磨，没有算进受击");
            test.assertTrue(mob.isDeadOrDying(), outfit + " 打了 " + hits + " 下还没倒");
            total += hits;
            mob.discard();
        }
        level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(test.absolutePos(SPOT)).inflate(4)).forEach(item -> item.discard());
        return (double) total / SAMPLES;
    }
}
