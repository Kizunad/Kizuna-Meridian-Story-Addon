package dev.kizuna.meridian.story.fabric;

import java.util.Optional;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

/**
 * 命帖搜庙（{@link FateSites#temple}）认登记庙的几种情形（orch 12-07 定为缺陷）：最近那座的区块没载上，先载上再认；
 * 确实被拆了，注销登记、接着认下一座，一座都没有就另起。最后一条是负对照：完好且载着的庙照旧直接给。
 *
 * <p>各用例在自己的远处地段（相隔 2048 格，超过复用半径 768 的两倍）摆庙，玩家只在搜庙那一刻挪过去、搜完挪回，
 * 不在那边落脚，免得玩家把四周区块载起来。庙只摆认庙要看的两格：香案（深色橡木台阶板）和案上的烛。
 */
public final class TempleSearchGameTest {
    private static final BlockPos REGION = new BlockPos(-50_000, 120, 50_000);
    private static final int APART = 2048;
    /** 卸区块那条：庙在玩家地段东边这么远，在视距外、复用半径内。 */
    private static final int FAR = 600;
    private static final int NEAR = 40;
    private static final int UNLOAD_LIMIT = 1200;
    private static final int LIMIT = 400;

    @GameTest(maxTicks = UNLOAD_LIMIT)
    public void templeInAnUnloadedChunkIsLoadedAndReused(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test));
        var level = test.getLevel();
        var spot = spot(0);
        var altar = spot.east(FAR);
        raise(test, altar);
        test.startSequence()
                .thenWaitUntil(() -> test.assertTrue(!level.isLoaded(altar), "等庙所在的区块卸下 " + altar))
                .thenExecute(() -> {
                    var found = searchAt(person.player(), spot);
                    test.assertTrue(found.equals(Optional.of(altar)), "区块卸了的完好庙应照旧认出，实际 " + found);
                    test.assertTrue(TempleMarkets.get(level).site(altar) != null, "区块卸了的完好庙不该被注销");
                    person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void demolishedTempleIsForgottenAndAnotherIsRaised(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test));
        var level = test.getLevel();
        var spot = spot(1);
        var altar = spot.east(NEAR);
        raise(test, altar);
        demolish(test, altar);
        test.startSequence().thenExecute(() -> {
            var found = searchAt(person.player(), spot);
            // 认不出就另起一座：这一回先给空（命帖回「去处还没辨清」），新庙落成后登记。
            test.assertTrue(found.isEmpty(), "附近只有一座被拆的庙，这一回应给空、另起新庙，实际 " + found);
            test.assertTrue(TempleMarkets.get(level).site(altar) == null, "被拆的庙应注销登记 " + altar);
            test.assertTrue(FreshGround.working(level, FateSites.CLAIM), "被拆的庙注销后应另起一座");
            person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void demolishedNearestFallsBackToTheNextRegisteredTemple(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test));
        var level = test.getLevel();
        var spot = spot(2);
        var ruin = spot.east(NEAR);
        var standing = spot.west(NEAR * 3);
        raise(test, ruin);
        raise(test, standing);
        demolish(test, ruin);
        test.startSequence().thenExecute(() -> {
            var found = searchAt(person.player(), spot);
            test.assertTrue(found.equals(Optional.of(standing)), "最近那座被拆，应认下一座完好的 " + standing + "，实际 " + found);
            test.assertTrue(TempleMarkets.get(level).site(ruin) == null, "被拆的那座应注销登记 " + ruin);
            person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void standingLoadedTempleIsReusedAsIs(GameTestHelper test) {
        // 负对照：完好、区块也载着的庙，改动前后都直接给这一座，登记不动。
        var person = StoryPlayer.join(test, StoryPlayer.offered(test));
        var level = test.getLevel();
        var spot = spot(3);
        var altar = spot.east(NEAR);
        raise(test, altar);
        test.startSequence().thenExecute(() -> {
            var found = searchAt(person.player(), spot);
            test.assertTrue(found.equals(Optional.of(altar)), "完好的庙应直接给，实际 " + found);
            test.assertTrue(TempleMarkets.get(level).site(altar) != null, "完好的庙登记不该动");
            person.close();
        }).thenSucceed();
    }

    private static BlockPos spot(int index) {
        return REGION.east(index * APART);
    }

    /** 只摆认庙要看的两格并登记：香案在 altar 北邻，烛在香案上。 */
    private static void raise(GameTestHelper test, BlockPos altar) {
        var level = test.getLevel();
        level.setBlockAndUpdate(altar.north(), Blocks.DARK_OAK_SLAB.defaultBlockState());
        level.setBlockAndUpdate(altar.north().above(), Blocks.CANDLE.defaultBlockState());
        TempleMarkets.get(level).register(altar, TempleMarkets.VERSION);
        test.assertTrue(TempleMarkets.intact(level, altar, TempleMarkets.VERSION), "夹具庙没摆成 " + altar);
    }

    private static void demolish(GameTestHelper test, BlockPos altar) {
        var level = test.getLevel();
        level.setBlockAndUpdate(altar.north().above(), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(altar.north(), Blocks.AIR.defaultBlockState());
    }

    /** 玩家只在这一刻站到地段上搜庙，搜完挪回原处（不移区块跟踪，不在那边载区块）。 */
    private static Optional<BlockPos> searchAt(ServerPlayer player, BlockPos spot) {
        var home = player.position();
        player.setPos(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
        try {
            return FateSites.temple(player);
        } finally {
            player.setPos(home);
        }
    }
}
