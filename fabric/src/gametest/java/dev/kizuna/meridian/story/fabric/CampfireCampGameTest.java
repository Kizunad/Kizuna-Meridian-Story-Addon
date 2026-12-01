package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadTravel;
import dev.kizuna.meridian.story.server.StoryProgress;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;

/**
 * 认宿地两条路：自己放下一堆篝火自动认；现成点着的篝火旁蹲满三秒算坐下烤火。
 * 同一堆不重复提示，拆了就不算营地，右键篝火留给原版，创造模式不认。
 */
public final class CampfireCampGameTest {
    private static final int TIMEOUT = 900;
    private static final int SECOND = LoneStarRoad.SECOND;
    /** 离测试区和别的行路用例都远一点：出生点附近本来就算安全范围。 */
    private static final int AWAY = 704;
    private static final int SPACING = 64;
    private static final int LINGER = 5 * SECOND;
    private static final int SHORT = 2 * SECOND;
    /** 玩家碰撞箱半宽 0.3：站到 0.9 处已伸进东邻格。 */
    private static final double OFF_CENTRE = 0.9;
    private static final double HALF = 0.5;
    private static final String CAMP_LINE = "story.meridian_story.road.camp";

    @GameTest(maxTicks = TIMEOUT)
    public void placingACampfireMakesItYourCampOnce(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.LONE));
        var scene = new RoadScene(owner.player());
        var fire = new BlockPos[1];
        ready(test, owner).thenExecute(() -> {
            var player = owner.player();
            scene.ground(column(test, 0));
            player.setGameMode(GameType.CREATIVE);
            scene.camp();
            test.assertTrue(!road(owner).hasCamp() && lines(owner) == 0, "创造模式放的篝火也认了宿地");
            player.setGameMode(GameType.SURVIVAL);
            var placed = scene.camp();
            fire[0] = player.blockPosition().east();
            test.assertTrue(road(owner).getCamp() == fire[0].asLong(), "自己放的篝火没认作宿地 " + placed + " "
                    + player.level().getBlockState(fire[0]));
            test.assertTrue(lines(owner) == 1, "放火认宿地应报一句，实际 " + lines(owner));
            // 接着在同一堆旁蹲一会儿：宿地没换，不再报。
            player.setShiftKeyDown(true /* sneaking */);
        }).thenIdle(LINGER).thenExecute(() -> {
            var player = owner.player();
            player.setShiftKeyDown(false /* sneaking */);
            test.assertTrue(lines(owner) == 1, "同一堆火又报了一次，共 " + lines(owner));
            var road = road(owner);
            test.assertTrue(!LoneStarRoad.outside(player, road), "宿地旁还算在外行路");
            player.level().destroyBlock(fire[0], false /* drop */);
            test.assertTrue(LoneStarRoad.outside(player, road), "拆了篝火宿地还在");
            owner.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void sittingByALitFireForThreeSecondsMakesItYourCamp(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.LONE));
        var scene = new RoadScene(owner.player());
        var fire = new BlockPos[1];
        ready(test, owner).thenExecute(() -> {
            scene.ground(column(test, 1));
            // 灭着的火旁蹲着不算。
            fire[0] = lay(owner.player(), false /* lit */);
            owner.player().setShiftKeyDown(true /* sneaking */);
        }).thenIdle(LoneStarRoad.SIT + SHORT).thenExecute(() -> {
            test.assertTrue(!road(owner).hasCamp(), "灭着的篝火旁蹲着也认了宿地");
            // 点着的火旁站着不算。
            lay(owner.player(), true /* lit */);
            owner.player().setShiftKeyDown(false /* sneaking */);
        }).thenIdle(LoneStarRoad.SIT + SHORT).thenExecute(() -> {
            test.assertTrue(!road(owner).hasCamp(), "站在火旁没蹲也认了宿地");
            owner.player().setShiftKeyDown(true /* sneaking */);
        }).thenIdle(SHORT).thenExecute(() -> {
            test.assertTrue(!road(owner).hasCamp(), "蹲了不到三秒就认了宿地");
        }).thenWaitUntil(() -> test.assertTrue(road(owner).getCamp() == fire[0].asLong(), "蹲满三秒没认下这堆火"))
                .thenIdle(LINGER).thenExecute(() -> {
                    owner.player().setShiftKeyDown(false /* sneaking */);
                    test.assertTrue(lines(owner) == 1, "蹲火认宿地应只报一句，实际 " + lines(owner));
                    owner.close();
                }).thenSucceed();
    }

    /** 孤星客户端场景把玩家放在来人的小数坐标上：站在格子东侧也要放得下火、认得下宿地。 */
    @GameTest(maxTicks = TIMEOUT)
    public void campfireBesideAnOffCentrePlayerIsPlaced(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.LONE));
        var scene = new RoadScene(owner.player());
        ready(test, owner).thenExecute(() -> {
            var player = owner.player();
            scene.ground(column(test, 3));
            var feet = player.blockPosition();
            player.setPos(feet.getX() + OFF_CENTRE, player.getY(), feet.getZ() + HALF);
            var placed = scene.camp();
            var fire = scene.fireSpot();
            test.assertTrue(placed.consumesAction() && road(owner).getCamp() == fire.asLong(),
                    "站在格子东侧放的篝火没认作宿地 " + placed + " " + player.level().getBlockState(fire));
            owner.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void rightClickingACampfireIsLeftToVanilla(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.LONE));
        var scene = new RoadScene(owner.player());
        ready(test, owner).thenExecute(() -> {
            var player = owner.player();
            scene.ground(column(test, 2));
            var fire = lay(player, true /* lit */);
            scene.use(ItemStack.EMPTY, fire);
            var grilled = scene.use(new ItemStack(Items.BEEF), fire);
            var grill = (CampfireBlockEntity) player.level().getBlockEntity(fire);
            boolean roasting = grill.getItems().stream().anyMatch(stack -> stack.is(Items.BEEF));
            test.assertTrue(grilled.consumesAction() && roasting, "右键篝火没照原版把生肉放上去烤");
            test.assertTrue(!road(owner).hasCamp() && lines(owner) == 0, "右键篝火还认了宿地");
            owner.close();
        }).thenSucceed();
    }

    private static GameTestSequence ready(GameTestHelper test, StoryPlayer owner) {
        // 选完出身后等剧情第一次跑过这名玩家（孤星批命线开章），宿地才写得进进度。
        return PhysiqueGameTest.choose(test, owner, PhysiqueScene.LONE).thenWaitUntil(() -> test.assertTrue(
                owner.state(FateRoad.LINE).getChapter().equals("reading"), "等待剧情就绪"));
    }

    private static BlockPos column(GameTestHelper test, int index) {
        return test.absolutePos(BlockPos.ZERO).offset(AWAY + index * SPACING, 0, AWAY);
    }

    /** 现成的一堆篝火：直接摆进世界，不经玩家的手。 */
    private static BlockPos lay(ServerPlayer player, boolean lit) {
        var pos = player.blockPosition().east();
        var level = player.level();
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, lit));
        return pos;
    }

    private static RoadTravel road(StoryPlayer owner) {
        return new StoryBodies().read(owner.player()).map(StoryProgress::read)
                .map(Progress::getRoad).orElseThrow();
    }

    private static long lines(StoryPlayer owner) {
        return owner.chat().stream().filter(line -> line.getContents() instanceof TranslatableContents text
                && text.getKey().equals(CAMP_LINE)).count();
    }
}
