package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.villager.fabric.FistMasterProfession;
import dev.kizuna.meridian.villager.fabric.VillagerFistBlocks;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** 最近的村子里总有一位拳师：没桩就立一根，村里有闲人先归他，没有就从外面来一位；桩只立在四面敞开的空草地上。 */
public final class VillageFistMasterGameTest {
    private static final int LIMIT = 2400;
    private static final int SIZE = 8;
    private static final int GROUND = 1;
    private static final int WALL = 4;
    private static final float AWAY = 135;
    private static final BlockPos CENTER = new BlockPos(3, GROUND + 1, 3);
    /** 只在自己这块场地里立桩、认桩。 */
    private static final VillageFistMaster.Reach PLOT = new VillageFistMaster.Reach(1, 3, 5);

    @GameTest(maxTicks = LIMIT, skyAccess = true)
    public void aMasterComesWhenNobodyCanTakeTheJob(GameTestHelper test) {
        floor(test);
        var person = visitor(test);
        var village = new VillageFistMaster(test.absolutePos(CENTER), PLOT);
        test.onEachTick(() -> village.tick(test.getLevel()));
        test.startSequence().thenWaitUntil(() -> {
            var masters = villagers(test).stream().filter(FistMasterProfession::is).toList();
            test.assertTrue(masters.size() == 1, "村里拳师数 " + masters.size() + "，桩 " + posts(test));
            var master = masters.getFirst();
            test.assertTrue(!master.isNoAi() && master.getCustomName() == null
                    && !master.entityTags().contains("meridian_humanoid.visitor"), "拳师到了还是来客，没在村里安家");
        }).thenExecuteAfter(VillageFistMaster.STEP * 5, () -> {
            // 过一阵职业没被原版撤掉，也没再来第二位、再立第二根。
            test.assertTrue(villagers(test).stream().filter(FistMasterProfession::is).count() == 1, "拳师的职业没留住");
            test.assertTrue(villagers(test).size() == 1 && posts(test).size() == 1,
                    "多来了人或多立了桩：" + villagers(test).size() + " 人，桩 " + posts(test));
            person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, skyAccess = true)
    public void anIdleVillagerTakesTheJobFirst(GameTestHelper test) {
        floor(test);
        var person = visitor(test);
        var local = test.spawn(EntityTypes.VILLAGER, CENTER);
        var village = new VillageFistMaster(test.absolutePos(CENTER), PLOT);
        test.onEachTick(() -> village.tick(test.getLevel()));
        test.startSequence().thenWaitUntil(() -> test.assertTrue(FistMasterProfession.is(local),
                "村里的闲人没当上拳师，桩 " + posts(test)))
                .thenExecuteAfter(VillageFistMaster.STEP, () -> {
                    test.assertTrue(villagers(test).equals(List.of(local)), "已经有人当拳师，还从外面请了人");
                    person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, skyAccess = true)
    public void aGuestLeftOverFromARestartSettlesDown(GameTestHelper test) {
        floor(test);
        var person = visitor(test);
        var village = new VillageFistMaster(test.absolutePos(CENTER), PLOT);
        // 停服前请来、还没安家的那位：带着来客标签，记事的对象已经换了新的。
        var left = HumanoidVisitors.arrive(test.getLevel(), test.absolutePos(CENTER.east(2)), village.guestId(),
                Component.literal("拳师"));
        test.assertTrue(left.isPresent(), "来客没放下");
        test.onEachTick(() -> village.tick(test.getLevel()));
        test.startSequence().thenWaitUntil(() -> test.assertTrue(!left.get().isNoAi()
                && left.get().getCustomName() == null && !left.get().entityTags().contains("meridian_humanoid.visitor"),
                "重开服以后那位还是没人管的来客")).thenExecute(person::close).thenSucceed();
    }

    @GameTest(skyAccess = true)
    public void theDummyKeepsOffRoadsFieldsAndWalls(GameTestHelper test) {
        floor(test);
        var level = test.getLevel();
        var spot = test.absolutePos(CENTER);
        test.assertTrue(VillageFistMaster.clearing(level, spot), "空草地上立不了桩");
        for (Block taken : List.of(Blocks.DIRT_PATH, Blocks.FARMLAND, Blocks.OAK_PLANKS, Blocks.WATER)) {
            test.setBlock(CENTER.below().east(), taken);
            test.assertTrue(!VillageFistMaster.clearing(level, spot), "挨着 " + taken + " 也立了桩");
            test.setBlock(CENTER.below().east(), Blocks.GRASS_BLOCK);
        }
        test.setBlock(CENTER.west(), Blocks.COBBLESTONE);
        test.assertTrue(!VillageFistMaster.clearing(level, spot), "贴着墙也立了桩");
        test.succeed();
    }

    private static StoryPlayer visitor(GameTestHelper test) {
        // 站在墙里的角上、背对场地：看不见桩和人出现。视线按头的朝向算，头也要转过去。
        var person = StoryPlayer.join(test, UUID.randomUUID());
        var corner = test.absolutePos(new BlockPos(1, GROUND + 1, 1));
        person.player().snapTo(corner.getX() + 0.5, corner.getY(), corner.getZ() + 0.5, AWAY, 0);
        person.player().setYHeadRot(AWAY);
        return person;
    }

    private static List<Villager> villagers(GameTestHelper test) {
        return test.getLevel().getEntitiesOfClass(Villager.class,
                new AABB(test.absolutePos(CENTER)).inflate(SIZE / 2.0), Villager::isAlive);
    }

    private static List<BlockPos> posts(GameTestHelper test) {
        return BlockPos.betweenClosedStream(0, GROUND, 0, SIZE - 1, SIZE - 1, SIZE - 1).map(BlockPos::immutable)
                .filter(pos -> test.getBlockState(pos).is(VillagerFistBlocks.woodenDummy())).toList();
    }

    private static void floor(GameTestHelper test) {
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                test.setBlock(new BlockPos(x, GROUND, z), Blocks.GRASS_BLOCK);
                // 四周砌墙：旁的场地里的玩家不算「有人看着」。
                for (int y = 1; y <= WALL && (x % (SIZE - 1) == 0 || z % (SIZE - 1) == 0); y++) {
                    test.setBlock(new BlockPos(x, GROUND + y, z), Blocks.STONE);
                }
            }
        }
    }
}
