package dev.kizuna.meridian.story.api;

import dev.kizuna.meridian.story.fabric.TownNewsData;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * 新起的镇：别的仓（路网推算出镇址以后）在这里报一声，玩家就能在游戏里听说它在哪个方向——榜文翻到第二页是一句
 * 「听说某边新起了一座镇」（文字待 Gemini，现在是平实稿）。只说方向、不说距离数字。只在服务端主线程调。
 */
public final class TownNews {
    private TownNews() { }

    /** 一座镇：key 是报信方自己的编号（同一编号再报会顶掉旧的），name 是镇名，at 是镇心。 */
    public record Town(String key, String name, BlockPos at) { }

    /** 报一座镇；和记着的完全一样返回 false。 */
    public static boolean announce(ServerLevel level, String key, String name, BlockPos at) {
        return TownNewsData.get(level).put(new Town(key, name, at));
    }

    /** 记着的全部镇，按报来的先后。 */
    public static List<Town> all(ServerLevel level) {
        return TownNewsData.get(level).towns();
    }
}
