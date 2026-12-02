package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadTravel;
import dev.kizuna.meridian.story.server.StoryProgress;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 集市摊换成用户的三座（面摊、药铺、兵刃货车摊）：每座按两个朝向各搭一次，摊主站在柜台后、面朝街，
 * 柜台在他正前方，客人站得住；收场以后地面还原成搭摊前的样子。面摊自带篝火：在火旁蹲满三秒认作宿地，
 * 摊子收走、火没了就不算。
 */
public final class MarketStallGameTest {
    private static final int TIMEOUT = 600;
    private static final BlockPos REGION = new BlockPos(-9000, 0, 12000);
    private static final int SPACING = 48;
    private static final int PAD = 10;
    private static final int TALL = 12;
    private static final int SIT = LoneStarRoad.SIT + 2 * LoneStarRoad.SECOND;

    /** 一块平地：草皮下面垫土，上面清空；返回站在草皮上的那一格。 */
    private static BlockPos pad(ServerLevel level, BlockPos column) {
        level.getChunkAt(column);
        var feet = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                column);
        for (int x = -PAD; x <= PAD; x++) {
            for (int z = -PAD; z <= PAD; z++) {
                var floor = feet.offset(x, -1, z);
                level.getChunkAt(floor);
                level.setBlockAndUpdate(floor.below(), Blocks.DIRT.defaultBlockState());
                level.setBlockAndUpdate(floor, Blocks.GRASS_BLOCK.defaultBlockState());
                for (int y = 1; y <= TALL; y++) {
                    level.setBlockAndUpdate(floor.above(y), Blocks.AIR.defaultBlockState());
                }
            }
        }
        // 留一丛矮草，核收场后照原样长回来。
        level.setBlockAndUpdate(feet.south(5), Blocks.SHORT_GRASS.defaultBlockState());
        return feet;
    }

    private static Map<BlockPos, BlockState> snapshot(ServerLevel level, BlockPos feet) {
        var states = new HashMap<BlockPos, BlockState>();
        for (var pos : BlockPos.betweenClosed(feet.offset(-PAD, -2, -PAD), feet.offset(PAD, TALL, PAD))) {
            states.put(pos.immutable(), level.getBlockState(pos));
        }
        return states;
    }

    @GameTest(maxTicks = TIMEOUT)
    public void threeStallsKeepKeeperBehindCounterAndRestoreGround(GameTestHelper test) {
        var level = test.getLevel();
        int lane = 0;
        for (var variant : MarketStall.Variant.values()) {
            for (var toward : new Direction[] {Direction.SOUTH, Direction.WEST}) {
                var feet = pad(level, REGION.east(SPACING * lane++));
                var before = snapshot(level, feet);
                String name = variant + "→" + toward;
                test.assertTrue(MarketStall.fits(level, feet, variant, toward), name + " 平地搭不下");
                test.assertTrue(MarketStall.place(level, feet, variant, toward), name + " 没搭成");
                test.assertTrue(!MarketStall.place(level, feet, variant, toward), name + " 同一处搭了两座");
                var stalls = MarketStall.get(level);
                test.assertTrue(stalls.front(feet) == toward, name + " 摊子正面没朝街");
                test.assertTrue(PropSites.stands(level, feet)
                        && level.getBlockState(feet.below()).is(net.minecraft.tags.BlockTags.PLANKS),
                        name + " 摊主脚下不是木板地面：" + level.getBlockState(feet.below()));
                var counter = MarketStall.counter(level, feet);
                test.assertTrue(counter.equals(feet.relative(toward)) && !level.getBlockState(counter).isAir(),
                        name + " 柜台不在摊主正前方：" + counter + " " + level.getBlockState(counter));
                var customer = stalls.at(feet, MarketStall.CUSTOMER);
                test.assertTrue(customer.equals(feet.relative(toward, 3)) && PropSites.stands(level, customer),
                        name + " 柜台外客人站不住：" + customer);
                var keeper = HumanoidVisitors.arrive(level, feet, UUID.randomUUID(), Component.literal("摊主"),
                        EntityTypes.WANDERING_TRADER);
                test.assertTrue(keeper.isPresent(), name + " 摊主落不了脚");
                StoryPoses.tend(keeper.get(), counter);
                float yaw = net.minecraft.util.Mth.wrapDegrees(keeper.get().getYRot() - toward.toYRot());
                test.assertTrue(Math.abs(yaw) < 1, name + " 摊主没面朝柜台外的街：" + keeper.get().getYRot());
                keeper.get().discard();
                MarketStall.remove(level, feet);
                for (var entry : before.entrySet()) {
                    test.assertTrue(level.getBlockState(entry.getKey()).equals(entry.getValue()), name
                            + " 收场后没还原：" + entry.getKey().toShortString() + " " + level.getBlockState(entry.getKey())
                            + " 原为 " + entry.getValue());
                }
                test.assertTrue(stalls.placement(feet).isEmpty(), name + " 收场后还登记着");
            }
        }
        test.succeed();
    }

    /**
     * 地皮层是临时道具的例外：只换草、土、砂土、沙、砂砾，拆了逐格换回原样；石头、土径、圆石（常是玩家铺的）一格就不搭。
     */
    @GameTest(maxTicks = TIMEOUT)
    public void groundLayerOnlyTakesNaturalSurfaceAndRestoresEachCell(GameTestHelper test) {
        var level = test.getLevel();
        var natural = List.of(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.COARSE_DIRT, Blocks.SAND, Blocks.RED_SAND,
                Blocks.GRAVEL);
        var feet = pad(level, REGION.east(SPACING * 9));
        int i = 0;
        for (var pos : BlockPos.betweenClosed(feet.offset(-PAD, -1, -PAD), feet.offset(PAD, -1, PAD))) {
            level.setBlockAndUpdate(pos, natural.get(i++ % natural.size()).defaultBlockState());
        }
        var before = snapshot(level, feet);
        for (var paved : List.of(Blocks.STONE, Blocks.DIRT_PATH, Blocks.COBBLESTONE)) {
            var floor = feet.below();
            var was = level.getBlockState(floor);
            level.setBlockAndUpdate(floor, paved.defaultBlockState());
            test.assertTrue(!MarketStall.fits(level, feet, MarketStall.Variant.NOODLE, Direction.SOUTH),
                    "地皮层压着 " + paved + " 还说能搭");
            level.setBlockAndUpdate(floor, was);
        }
        test.assertTrue(MarketStall.place(level, feet, MarketStall.Variant.NOODLE, Direction.SOUTH), "天然地表上没搭成");
        test.assertTrue(level.getBlockState(feet.below()).is(net.minecraft.tags.BlockTags.PLANKS), "地皮层没换上木板");
        MarketStall.remove(level, feet);
        for (var entry : before.entrySet()) {
            test.assertTrue(level.getBlockState(entry.getKey()).equals(entry.getValue()), "收场后没逐格还原："
                    + entry.getKey().toShortString() + " " + level.getBlockState(entry.getKey()) + " 原为 " + entry.getValue());
        }
        test.succeed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void noodleStallFireCampsAndLapsesWhenStallLeaves(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.LONE));
        var site = new BlockPos[1];
        PhysiqueGameTest.choose(test, owner, PhysiqueScene.LONE).thenWaitUntil(() -> test.assertTrue(
                owner.state(FateRoad.LINE).getChapter().equals("reading"), "等待剧情就绪")).thenExecute(() -> {
            var player = owner.player();
            var level = player.level();
            new RoadScene(player).ground(REGION.east(SPACING * 8));
            var feet = pad(level, player.blockPosition());
            test.assertTrue(MarketStall.place(level, feet, MarketStall.Variant.NOODLE, Direction.SOUTH), "面摊没搭成");
            site[0] = feet;
            var fire = MarketStall.get(level).at(feet, new BlockPos(4, 4, 1));
            test.assertTrue(CampfireBlock.isLitCampfire(level.getBlockState(fire)), "面摊的篝火不在或没点着");
            player.teleportTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
            player.setShiftKeyDown(true /* sneaking */);
        }).thenIdle(SIT).thenExecute(() -> {
            var player = owner.player();
            player.setShiftKeyDown(false /* sneaking */);
            var fire = MarketStall.get(player.level()).at(site[0], new BlockPos(4, 4, 1));
            var road = road(owner);
            test.assertTrue(road.getCamp() == fire.asLong(), "在面摊篝火旁蹲满三秒没认作宿地");
            test.assertTrue(!LoneStarRoad.outside(player, road), "面摊篝火旁还算在外行路");
            MarketStall.remove(player.level(), site[0]);
            test.assertTrue(!player.level().getBlockState(fire).is(Blocks.CAMPFIRE), "收摊后篝火还在");
            test.assertTrue(LoneStarRoad.outside(player, road(owner)), "摊子收走、火没了，宿地还算数");
            owner.close();
        }).thenSucceed();
    }

    private static RoadTravel road(StoryPlayer owner) {
        return new StoryBodies().read(owner.player()).map(StoryProgress::read)
                .map(Progress::getRoad).orElseThrow();
    }
}
