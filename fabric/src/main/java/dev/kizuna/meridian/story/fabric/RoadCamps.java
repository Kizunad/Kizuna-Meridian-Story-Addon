package dev.kizuna.meridian.story.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

/** 原版放下方块之后的钩子接到剧情：本人亲手放下的篝火认作宿地。 */
public final class RoadCamps {
    static LoneStarRoad road;

    private RoadCamps() { }

    public static void placed(ServerPlayer player, BlockPos pos) {
        if (road != null) {
            road.placed(player, pos);
        }
    }
}
