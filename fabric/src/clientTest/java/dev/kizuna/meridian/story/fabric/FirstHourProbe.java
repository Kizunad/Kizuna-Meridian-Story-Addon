package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.villager.fabric.FistMasterProfession;
import java.util.Comparator;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** 开局实拍读服务端的口子：离起点村多远，村里的木人桩和拳师在哪。 */
public final class FirstHourProbe {
    private static final int REACH = 96;
    private static final int VIEW = 7;
    private static final int NEAR = 4;

    private FirstHourProbe() { }

    public static double villageAway(ServerPlayer player) {
        return HomeVillage.of(player.level()).map(village -> Math.hypot(village.getX() - player.getX(),
                village.getZ() - player.getZ())).orElse(Double.MAX_VALUE);
    }

    public static Optional<BlockPos> village(ServerPlayer player) {
        return HomeVillage.of(player.level());
    }

    /** 村里最近的木人桩。 */
    public static Optional<BlockPos> dummy(ServerPlayer player) {
        return player.level().getPoiManager().findClosest(type -> type.is(FistMasterProfession.JOB_SITE),
                player.blockPosition(), REACH, PoiManager.Occupancy.ANY);
    }

    /** 已经在村里安家的拳师。 */
    public static Optional<Villager> master(ServerPlayer player) {
        return player.level().getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(REACH),
                        villager -> FistMasterProfession.is(villager) && !villager.isNoAi()).stream()
                .min(Comparator.comparingDouble(player::distanceToSqr));
    }

    /** 桩旁边看得见桩的露天落脚处，离桩四格以上；同时看得见拳师、又没贴着他的优先，再挑近的。 */
    public static Optional<BlockPos> viewpoint(ServerPlayer player, BlockPos post, Villager master) {
        var level = player.level();
        return BlockPos.betweenClosedStream(post.offset(-VIEW, 0, -VIEW), post.offset(VIEW, 0, VIEW))
                .map(at -> level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at))
                .filter(at -> Math.abs(at.getY() - post.getY()) <= 1)
                .filter(at -> level.getBlockState(at).getCollisionShape(level, at).isEmpty()
                        && level.getBlockState(at.above()).getCollisionShape(level, at.above()).isEmpty())
                .filter(at -> at.distSqr(post) >= NEAR * NEAR && clear(player, eye(player, at), Vec3.atCenterOf(post), post))
                .min(Comparator.<BlockPos, Boolean>comparing(at ->
                                master.distanceToSqr(Vec3.atBottomCenterOf(at)) < NEAR * NEAR
                                        || !clear(player, eye(player, at), master.getEyePosition(), post))
                        .thenComparingDouble(at -> at.distSqr(post)));
    }

    private static Vec3 eye(ServerPlayer player, BlockPos at) {
        return Vec3.atBottomCenterOf(at).add(0, player.getEyeHeight(), 0);
    }

    /** 视线中途没有别的方块；打在木人桩自己身上也算看得见。 */
    private static boolean clear(ServerPlayer player, Vec3 from, Vec3 to, BlockPos post) {
        var hit = player.level().clip(new ClipContext(from, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(post)
                || hit.getBlockPos().equals(post.above());
    }
}
