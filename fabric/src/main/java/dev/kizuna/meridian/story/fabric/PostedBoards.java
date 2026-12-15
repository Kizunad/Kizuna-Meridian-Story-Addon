package dev.kizuna.meridian.story.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** {@link dev.kizuna.meridian.story.api.NoticeBoards} 的实现：记进榜文牌的存档。 */
public final class PostedBoards {
    private PostedBoards() { }

    public static boolean register(ServerLevel level, BlockPos at, BoundingBox area) {
        return FameBoards.registerBoard(level, at, area);
    }

    public static boolean readable(ServerLevel level, BlockPos at) {
        return FameBoards.board(level, at);
    }
}
