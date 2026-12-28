package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReach;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;

/** 有胜负的场合：本人爬到对方够不着、也走不过去的地方躲着，躲满十二秒这一场就不算，不判谁赢。 */
final class BoutEvasion {
    /** 数到这么久（三秒）他才会退开守着；没到就出了场子，是别的缘故，照原来的规矩算。 */
    private static final int BACKED_OFF_TICKS = 60;

    private BoutEvasion() { }

    /**
     * 每刻问一次。inside 说对方还在不在场子里：他是因为够不着才退开守着的，这样退出了场子不算他输，也不算有人搅局。
     */
    static boolean spoiled(Mob opponent, ServerPlayer player, boolean inside) {
        int ticks = HumanoidReach.evaded(opponent, player);
        return ticks >= HumanoidReach.EVADED_TICKS || !inside && ticks >= BACKED_OFF_TICKS;
    }
}
