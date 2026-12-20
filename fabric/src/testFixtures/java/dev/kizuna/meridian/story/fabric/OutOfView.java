package dev.kizuna.meridian.story.fabric;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 夹具开场时让玩家看不见站位：剧情人物只在没人看得见的站位当场就位，看得见就从远处走来（用户 12-15）。
 * 只测开场以后那一段的用例用这里备场；从视线外走来的那条路各有专测（名字带 walksIn 的用例）。
 */
final class OutOfView {
    /** 抬到多高：超过 48 格看得见距离再加余量。 */
    private static final int LIFT = 96;
    /** 抬头望天：和自己同高、比自己低的站位都不在视野里。 */
    static final float SKY = -90;
    private static final int YAW_STEP = 10;
    private static final float[] PITCHES = {0, SKY, 90, -45, 45};

    private OutOfView() { }

    /** {@code centre} 附近的玩家先抬到看不见的高处，做完 {@code open} 放回原地。 */
    static <T> T lifted(ServerLevel level, Vec3 centre, Supplier<T> open) {
        var stands = new LinkedHashMap<ServerPlayer, Vec3>();
        for (var someone : level.players()) {
            if (someone.position().distanceTo(centre) < LIFT) {
                stands.put(someone, someone.position());
                someone.teleportTo(someone.getX(), someone.getY() + LIFT, someone.getZ());
            }
        }
        try {
            return open.get();
        } finally {
            stands.forEach((someone, stand) -> {
                someone.teleportTo(stand.x, stand.y, stand.z);
                someone.setOnGround(true /* onGround */);
            });
        }
    }

    /** 原地转身，转到这几处站位一处也看不见为止；四面都有人挡不开就报错。 */
    static void turnAway(ServerPlayer player, Collection<BlockPos> spots) {
        for (float pitch : PITCHES) {
            for (int yaw = 0; yaw < 360; yaw += YAW_STEP) {
                player.setYRot(yaw);
                player.setYHeadRot(yaw);
                player.setXRot(pitch);
                if (spots.stream().noneMatch(spot -> sees(player, spot))) {
                    return;
                }
            }
        }
        throw new IllegalStateException("站在 " + player.blockPosition() + " 怎么转身都看得见 " + spots);
    }

    private static boolean sees(ServerPlayer player, BlockPos spot) {
        var feet = Vec3.atBottomCenterOf(spot);
        return sees(player, feet.add(0, 1.6, 0)) || sees(player, feet.add(0, 0.2, 0));
    }

    private static boolean sees(ServerPlayer player, Vec3 point) {
        var eye = player.getEyePosition();
        if (player.getViewVector(1).dot(point.subtract(eye)) < 0) {
            return false;
        }
        var sight = new ClipContext(eye, point, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player);
        return player.level().clip(sight).getType() == HitResult.Type.MISS;
    }
}
