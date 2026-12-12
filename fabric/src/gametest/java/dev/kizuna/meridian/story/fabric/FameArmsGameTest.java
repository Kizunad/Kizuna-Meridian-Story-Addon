package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.story.server.FameRules.Visitor;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.server.TechniqueService;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 赏金客带刀比空手重多少：每一档先后上三具空手、三具持刀的新身体（各自的 UUID，免得后一具带着前一具 30 秒的疲劳上场；
 * 同一档的身体真元各不相同，单比一具会把身体的差别算成刀的差别），各对一个站着不还手的尸壳打 30 秒，记实际落到血上的伤害。
 * 每具的数字和两边的平均写进日志（搜「赏金客 30 秒伤害」），每秒的手上物品、距离、正在放的式、真元占容也写进日志
 * （搜「赏金客逐秒」）。数字是给人看了定带不带刀的，不当门槛；断言只管学到刀法、两边各自总有打中的。
 */
public final class FameArmsGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story/test");
    private static final BlockPos HUNTER = new BlockPos(2, 1, 2);
    private static final BlockPos DUMMY = new BlockPos(5, 1, 5);
    private static final int ARENA = 8;
    private static final int WINDOW = 30 * 20;
    private static final int BODIES = 3;
    private static final int LIMIT = 2 * BODIES * (WINDOW + 2) + 400;
    private static final double DUMMY_HEALTH = 1024;
    /** 每个靶子挨的：{总伤害, 下数}。 */
    private static final Map<UUID, float[]> TAKEN = new HashMap<>();

    static {
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            var sum = TAKEN.get(entity.getUUID());
            if (sum != null) {
                sum[0] += taken;
                sum[1]++;
                entity.setHealth(entity.getMaxHealth());
            }
        });
    }

    @GameTest(maxTicks = LIMIT)
    public void saberAgainstBareHandsWanderingQi(GameTestHelper test) {
        compare(test, HumanoidTier.WANDERING_QI);
    }

    @GameTest(maxTicks = LIMIT)
    public void saberAgainstBareHandsTrueQi(GameTestHelper test) {
        compare(test, HumanoidTier.TRUE_QI);
    }

    private static void compare(GameTestHelper test, HumanoidTier tier) {
        for (int x = 0; x < ARENA; x++) {
            for (int z = 0; z < ARENA; z++) {
                test.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        var bare = new float[BODIES][2];
        var armed = new float[BODIES][2];
        var pair = new Mob[2];
        test.onEachTick(() -> {
            if (pair[0] != null && pair[0].isAlive() && pair[1] != null && pair[0].getTarget() != pair[1]) {
                pair[0].setTarget(pair[1]);
            }
            if (pair[0] != null && pair[1] != null && pair[0].tickCount % 20 == 0) {
                trace(tier, pair[0], pair[1]);
            }
        });
        var sequence = test.startSequence();
        for (boolean side : new boolean[] {false, true}) {
            for (int body = 0; body < BODIES; body++) {
                int index = body;
                boolean withSaber = side;
                sequence.thenExecute(() -> face(test, pair, tier, withSaber, index, (withSaber ? armed : bare)[index]))
                        .thenIdle(WINDOW)
                        .thenExecute(() -> clear(pair))
                        .thenIdle(2);
            }
        }
        sequence.thenExecute(() -> {
            for (int body = 0; body < BODIES; body++) {
                LOGGER.info("赏金客 30 秒伤害 {} 第 {} 具：空手 {}（{} 下），宽头钢刀 {}（{} 下）", tier, body + 1,
                        bare[body][0], (int) bare[body][1], armed[body][0], (int) armed[body][1]);
            }
            LOGGER.info("赏金客 30 秒伤害 {} 三具平均：空手 {}（{} 下），宽头钢刀 {}（{} 下）", tier,
                    String.format("%.2f", mean(bare, 0)), String.format("%.1f", mean(bare, 1)),
                    String.format("%.2f", mean(armed, 0)), String.format("%.1f", mean(armed, 1)));
            test.assertTrue(mean(bare, 1) > 0 && mean(armed, 1) > 0,
                    "有一边三具都一下没打中：空手 " + mean(bare, 1) + "，持刀 " + mean(armed, 1));
        }).thenSucceed();
    }

    private static double mean(float[][] runs, int column) {
        double total = 0;
        for (var run : runs) {
            total += run[column];
        }
        return total / runs.length;
    }

    private static void face(GameTestHelper test, Mob[] pair, HumanoidTier tier, boolean armed, int index,
                             float[] sum) {
        var level = test.getLevel();
        Husk dummy = test.spawn(EntityTypes.HUSK, DUMMY);
        dummy.setNoAi(true /* noAi */);
        dummy.setSilent(true /* silent */);
        dummy.getAttribute(Attributes.MAX_HEALTH).setBaseValue(DUMMY_HEALTH);
        dummy.setHealth((float) DUMMY_HEALTH);
        TAKEN.put(dummy.getUUID(), sum);
        var id = UUID.nameUUIDFromBytes(("fame-arms/" + tier + "/" + (armed ? "saber" : "bare") + "/" + index)
                .getBytes(StandardCharsets.UTF_8));
        var hunter = HumanoidVisitors.arrive(level, test.absolutePos(HUNTER), id, Component.literal("赏金客"),
                new HumanoidVisitors.Guest<>(EntityTypes.VINDICATOR, tier)).orElseThrow();
        FameActs.cast(hunter, Visitor.BOUNTY_HUNTER);
        if (armed) {
            FameArms.study(hunter);
            test.assertTrue(TechniqueFabric.service().known(id).stream()
                    .anyMatch(entry -> entry.technique().getId().equals("meridian_story:saber_cleave")), "没学到重脊刀法");
        } else {
            hunter.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        }
        hunter.setNoAi(false /* noAi */);
        hunter.setTarget(dummy);
        pair[0] = hunter;
        pair[1] = dummy;
    }

    /** 每秒一行：主手拿什么、离靶多远、正在放哪一式到了哪一段、真元占容、部位完好率、靶子累计挨了多少。 */
    private static void trace(HumanoidTier tier, Mob hunter, Mob dummy) {
        var seen = TechniqueFabric.service().observe(hunter.getUUID());
        String cast = seen.flatMap(TechniqueService.Observation::cast)
                .map(forecast -> forecast.active().getRequest().getTechnique().getId() + "/" + forecast.phase())
                .orElse("-");
        String body = seen.map(observation -> String.format("真元 %.2f 完好 %.2f", qiRatio(observation.body()),
                observation.body().partHpRatio())).orElse("没有身体");
        var sum = TAKEN.getOrDefault(dummy.getUUID(), new float[2]);
        LOGGER.info("赏金客逐秒 {} 第 {} 秒 {}：距离 {} 式 {} {} 靶伤 {}（{} 下）", tier, hunter.tickCount / 20,
                hunter.getMainHandItem().isEmpty() ? "空手" : BuiltInRegistries.ITEM.getKey(hunter.getMainHandItem().getItem()),
                String.format("%.2f", hunter.distanceTo(dummy)), cast, body, sum[0], (int) sum[1]);
    }

    private static double qiRatio(dev.kizuna.meridian.core.BodySnapshot body) {
        double capacity = body.structure().lumenVolume();
        if (capacity == 0) {
            return 0;
        }
        return body.meridianStates().stream().mapToDouble(state -> state.lumenQi().volume()).sum() / capacity;
    }

    private static void clear(Mob[] pair) {
        TAKEN.remove(pair[1].getUUID());
        pair[0].discard();
        pair[1].discard();
        pair[0] = null;
        pair[1] = null;
    }
}
