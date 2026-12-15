package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.api.JianghuSites;
import dev.kizuna.meridian.story.api.NoticeBoards;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * 别的仓（镇）登记的告示板：登记过的右键看得到榜文，玩家自己放的看不到；镇的范围里的村钟不再自动立牌。
 * 还有江湖布局的快照：别的线程读到的和主线程读的是同一份。榜文牌记录存在世界存档里，和村钟旁那条用例同一环境，跑完抹掉自己的记录。
 */
public final class TownNoticeGameTest {
    @GameTest(environment = "meridian_story_test:fame_board")
    public void registeredTownBoardsReadAndQuietTheBellsInside(GameTestHelper test) {
        var level = test.getLevel();
        var registered = test.absolutePos(new BlockPos(1, 1, 1));
        var homemade = test.absolutePos(new BlockPos(3, 1, 1));
        TownBoardBlock.place(level, registered, Direction.SOUTH);
        TownBoardBlock.place(level, homemade, Direction.SOUTH);
        var town = new BoundingBox(registered.getX() - 90, registered.getY() - 10, registered.getZ() - 90,
                registered.getX() + 90, registered.getY() + 30, registered.getZ() + 90);
        var posted = FameBoards.Posted.get(level);
        try {
            test.assertTrue(NoticeBoards.register(level, registered.above(), town), "登记上半格也应当记成这块板");
            test.assertFalse(NoticeBoards.register(level, registered, town), "同一块板不该记两次");
            test.assertTrue(NoticeBoards.readable(level, registered), "登记过的告示板右键应当看得到榜文");
            test.assertTrue(NoticeBoards.readable(level, registered.above()), "登记过的告示板上半格也应当看得到");
            test.assertFalse(NoticeBoards.readable(level, homemade), "玩家自己放的告示板不该看得到榜文");
            var board = posted.boards.stream().filter(one -> one.at().equals(registered)).findFirst().orElseThrow();
            var farBell = registered.offset(80, 0, -80);
            test.assertTrue(board.covers(farBell), "镇范围里的钟（离板 80 格）不该再自动立牌");
            test.assertFalse(board.covers(registered.offset(200, 0, 0)), "镇外的钟照常立牌");
        } finally {
            posted.boards.removeIf(one -> one.at().equals(registered));
            posted.setDirty();
        }
        test.succeed();
    }

    @GameTest
    public void layoutSnapshotMatchesTheMainThreadRead(GameTestHelper test) {
        var level = test.getLevel();
        JianghuSitesReader.publish(level);
        var here = JianghuSites.of(level);
        var there = CompletableFuture.supplyAsync(JianghuSites::snapshot).join();
        test.assertTrue(here.equals(there), "别的线程读到的快照应当和主线程读的一样：" + here.isPresent() + " / " + there.isPresent());
        test.succeed();
    }
}
