package dev.kizuna.meridian.story.fabric;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.world.level.gamerules.GameRules;

/**
 * 测试世界不自然刷敌对生物。超平坦地表落在史莱姆区块里会一直刷史莱姆，入夜还会刷僵尸、骷髅；
 * 客户端实拍用的正是这里跑完 GameTest 留下的世界，游荡的敌对生物会打中摆好位置或冻结逐拍推进的玩家，
 * 判成僵直或外人插手。只关自然刷怪，用例和剧情自己生成的生物不受影响；规则随世界存档带进客户端实拍。
 */
public final class QuietTestWorld implements ModInitializer {
    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> server.overworld().getGameRules()
                .set(GameRules.SPAWN_MONSTERS, false /* value */, server));
    }
}
