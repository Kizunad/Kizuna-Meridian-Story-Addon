package dev.kizuna.meridian.story.api;

import dev.kizuna.meridian.story.fabric.PostedBoards;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * 看得到榜文的告示板。村钟旁、路亭里的由本仓自己立；别的仓的聚落（镇）模板里自带的告示板在这里登记，
 * 右键就和村钟旁那块一样看榜文。玩家自己放的告示板不登记，右键看不到。只在服务端主线程调。
 */
public final class NoticeBoards {
    private NoticeBoards() { }

    /**
     * 登记一块模板自带的告示板（方块要是本仓的告示板 {@code meridian_story:town_board}，上下半格都行）。
     * area 是它所在聚落的范围：范围里的村钟不再自动立牌，一座镇不会多出一块。同一块登记过返回 false。
     */
    public static boolean register(ServerLevel level, BlockPos at, BoundingBox area) {
        return PostedBoards.register(level, at, area);
    }

    /** 这一格右键能不能看榜文。 */
    public static boolean readable(ServerLevel level, BlockPos at) {
        return PostedBoards.readable(level, at);
    }
}
