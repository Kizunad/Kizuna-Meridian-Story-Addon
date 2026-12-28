package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.sounds.MeridianSounds;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 孤星批命的盲眼算命人自己带火（用户 12-04 勾定，走查 4D）：不再要玩家生篝火。白天走到村边，他从你看不见的地方走来，
 * 在你前方几格的空地上蹲下生火，坐下摆卦，隔一阵拨一拨火；坐定以后你走近、看得见他，批命才开场。
 *
 * <p>状态记在他身上：火堆位置（{@link #HEARTH}）和坐定没有（{@link #SETTLED}），重登、重载照样接着演；
 * 生火那几秒和拨火的节拍只在内存里，断了就从生火重来。他收摊走人（被清走）时把自己的火收掉；死了火留着。</p>
 */
final class FateSeer {
    static final String HEARTH = "meridian_story.seer.hearth.";
    static final String SETTLED = "meridian_story.seer.settled";
    /** PA-Mobs 姿态名：盘腿坐在火边摆卦（进入段坐下铺布，循环摇钱、撒钱、摸钱，退出段收卦起身）。 */
    static final String DIVINE = "seer_divine";
    static final String KINDLE = "seer_kindle";
    static final String STOKE = "seer_stoke";
    static final String LISTEN = "seer_listen";
    /** 开口念卦语：拇指掐指节，四字一顿（剪辑由 opus-npc-acts 做，12-04 动作表）。 */
    static final String RECITE = "seer_recite";
    /** 要卦钱：摸到碗沿往你那边推。 */
    static final String NUDGE_BOWL = "seer_nudge_bowl";
    /** 收了卦钱摸骨相，碰到衣领里的布角手一抖（origin-goals 那句长线台词用）。 */
    static final String FEEL_COLLAR = "seer_feel_collar";
    /** 侧耳播完再念卦，念完再推碗（刻）：按 PA-Mobs 里侧耳 36 刻、念卦暂按 60 刻排。 */
    static final int RECITE_AFTER = 38;
    static final int NUDGE_AFTER = RECITE_AFTER + 62;
    /** 生火手势里第三下擦火在这一刻（刻），火在 {@link #LIGHT} 那一刻点着，{@link #KINDLED} 那一刻站起、坐下摆卦。 */
    static final int STRIKE = 56;
    static final int LIGHT = 64;
    static final int KINDLED = 90;
    /** 拨火的间隔（刻）。 */
    static final int STOKE_MIN = 300;
    static final int STOKE_MAX = 600;
    /** 走来的路上卡住这么久（刻）就直接挪到座位旁，免得一直不开场。 */
    static final int WALK_LIMIT = 30 * 20;
    private static final float WALK_SPEED = 0.5F;
    private static final int SECOND = 20;
    private static final double ARRIVED = 1.2;
    /**
     * 比火堆四邻那格中心再往外退这么多（格）：生火吹火时头前探到离脚 18 px，摆卦俯身时头到 14 px，
     * 不退就把脸和手伸进火里。身后那格被挡就不退。
     */
    static final double BACK_OFF = 0.5;
    /** 摆卦坐下时离火中心多远（格）：火边坐姿的 18 px 再退 {@link #BACK_OFF}。 */
    static final double SEAT = StoryPoses.SEAT_DISTANCE + BACK_OFF;
    private static final int[] HEARTH_DISTANCES = {7, 6, 8, 5, 9};
    private static final int[] HEARTH_ANGLES = {0, 30, -30, 60, -60, 90, -90};
    private static final int SPAWN_MIN = 18;
    private static final int SPAWN_MAX = 26;
    private static final int SPAWN_STEP = 2;
    private static final int SPAWN_ANGLES = 16;
    private static final int SURFACE = 3;
    private static final int TREE = 3;
    private static final double FIELD_OF_VIEW = 75;
    private static final float FULL_TURN = 360;
    private static final float HALF_TURN = 180;

    private record Kindling(long start, boolean struck) { }

    private final Map<UUID, Kindling> kindling = new HashMap<>();
    private final Map<UUID, Long> walking = new HashMap<>();
    private final Map<UUID, Long> nextStoke = new HashMap<>();

    void register() {
        // 被清走（付了卦钱、走开、换章）时把自己那堆火收掉；区块卸载、死亡不算。
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
            if (entity.getRemovalReason() == Entity.RemovalReason.DISCARDED) {
                douse(level, entity);
            }
            kindling.remove(entity.getUUID());
            walking.remove(entity.getUUID());
            nextStoke.remove(entity.getUUID());
        });
    }

    /** 找好火堆位置，在玩家看不见的地方请他出来，往火堆走；找不到合适的地方就这一次先不来。 */
    Optional<Mob> arrive(ServerPlayer player, Component name) {
        var level = player.level();
        var hearth = hearth(player);
        if (hearth.isEmpty()) {
            return Optional.empty();
        }
        var spawn = hidden(player, hearth.get());
        if (spawn.isEmpty()) {
            return Optional.empty();
        }
        var guest = HumanoidVisitors.arrive(level, spawn.get(), UUID.randomUUID(), name);
        if (guest.isEmpty()) {
            return Optional.empty();
        }
        Villager seer = guest.get();
        seer.addTag(HEARTH + hearth.get().asLong());
        // 他穿盲眼算命人的专属皮肤（FateScenes 给他穿），按玩家模型画，动作也播玩家骨架版。
        seer.addTag(StoryPoses.PLAYER_SKELETON);
        seer.setNoAi(false /* noAi */);
        walking.put(seer.getUUID(), level.getGameTime());
        return Optional.of(seer);
    }

    /** 每刻推一步：走来、生火、坐下摆卦、拨火。坐定了返回真，批命这才能开场。 */
    boolean settle(ServerPlayer owner, Mob seer) {
        if (seer.entityTags().contains(SETTLED)) {
            stoke(owner, seer);
            return true;
        }
        var hearth = hearth(seer);
        if (hearth.isEmpty()) {
            return false;
        }
        var level = (ServerLevel) seer.level();
        long now = level.getGameTime();
        var kindle = kindling.get(seer.getUUID());
        if (kindle == null) {
            walk(level, owner, seer, hearth.get(), now);
            return false;
        }
        long elapsed = now - kindle.start();
        if (!kindle.struck() && elapsed >= STRIKE) {
            level.playSound(null, hearth.get(), MeridianSounds.get("town.flint.strike"), SoundSource.NEUTRAL, 1, 1);
            kindling.put(seer.getUUID(), new Kindling(kindle.start(), true /* struck */));
        }
        if (elapsed >= LIGHT && level.getBlockState(hearth.get()).isAir()) {
            level.setBlockAndUpdate(hearth.get(), Blocks.CAMPFIRE.defaultBlockState());
        }
        if (elapsed >= KINDLED) {
            kindling.remove(seer.getUUID());
            sit(level, seer, hearth.get());
            seer.addTag(SETTLED);
            nextStoke.put(seer.getUUID(), now + interval(owner));
            return true;
        }
        return false;
    }

    /** 你走近、他听见脚步：手停下，侧耳朝你那边；接着掐指念卦语，再把碗推过来（开场旁白里的三件事）。 */
    static void listen(Mob seer) {
        StoryPoses.gesture(seer, LISTEN);
        StoryPoses.cue(seer, RECITE, RECITE_AFTER);
        StoryPoses.cue(seer, NUDGE_BOWL, NUDGE_AFTER);
    }

    /** 收了卦钱摸骨相、碰到衣领布角：给 origin-goals 那句长线台词配的动作，在说那句时调用。 */
    static void feelCollar(Mob seer) {
        StoryPoses.gesture(seer, FEEL_COLLAR);
    }

    /** 被打了、要还手：收起摆卦的姿态。 */
    static void rise(Mob seer) {
        StoryPoses.rise(seer, DIVINE);
    }

    private void walk(ServerLevel level, ServerPlayer owner, Mob seer, BlockPos hearth, long now) {
        // 坐在你这一侧，烟柱在他身后：隔着火坐，头顶的话会被烟挡住。你走动了，他还没到的话跟着换边。
        var seat = seat(level, hearth, owner.position());
        if (seat.isEmpty()) {
            return;
        }
        var out = Vec3.atLowerCornerOf(seat.get().subtract(hearth));
        var feet = Vec3.atBottomCenterOf(seat.get()).add(out.scale(roomBehind(level, hearth, seat.get()) ? BACK_OFF : 0));
        long since = walking.computeIfAbsent(seer.getUUID(), id -> now);
        boolean stuck = now - since >= WALK_LIMIT;
        if (seer.position().distanceToSqr(feet) <= ARRIVED * ARRIVED || stuck) {
            // 到了：停下，面朝火堆的地方，蹲下生火。
            walking.remove(seer.getUUID());
            seer.getNavigation().stop();
            seer.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            seer.setNoAi(true /* noAi */);
            seer.setDeltaMovement(Vec3.ZERO);
            seer.setPos(feet.x, feet.y, feet.z);
            StoryPoses.face(seer, Vec3.atBottomCenterOf(hearth));
            StoryPoses.gesture(seer, KINDLE);
            kindling.put(seer.getUUID(), new Kindling(now, false /* struck */));
            return;
        }
        if (seer.isNoAi()) {
            seer.setNoAi(false /* noAi */);
        }
        // 村民按大脑里的行走目标走；每秒补一次，免得被别的行为冲掉。
        if (now % SECOND == 0) {
            seer.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(seat.get(), WALK_SPEED, 0));
            seer.getNavigation().moveTo(feet.x, feet.y, feet.z, WALK_SPEED);
        }
    }

    private static void sit(ServerLevel level, Mob seer, BlockPos hearth) {
        // 比火边坐姿再退半格坐到火前（中心离火 26 px，身后被挡就 18 px），面朝火，盘腿摆卦。
        var center = Vec3.atBottomCenterOf(hearth);
        var away = seer.position().subtract(center).multiply(1, 0, 1);
        if (away.lengthSqr() > 0) {
            var spot = center.add(away.normalize().scale(seatReach(level, hearth, seer.position())));
            seer.setPos(spot.x, hearth.getY(), spot.z);
        }
        StoryPoses.face(seer, center);
        StoryPoses.ground(seer, DIVINE);
    }

    private void stoke(ServerPlayer owner, Mob seer) {
        long now = seer.level().getGameTime();
        long due = nextStoke.computeIfAbsent(seer.getUUID(), id -> now + interval(owner));
        if (now >= due) {
            StoryPoses.gesture(seer, STOKE);
            nextStoke.put(seer.getUUID(), now + interval(owner));
        }
    }

    private static int interval(ServerPlayer owner) {
        return owner.getRandom().nextIntBetweenInclusive(STOKE_MIN, STOKE_MAX);
    }

    static Optional<BlockPos> hearth(Entity seer) {
        return seer.entityTags().stream().filter(tag -> tag.startsWith(HEARTH)).findFirst()
                .map(tag -> BlockPos.of(Long.parseLong(tag.substring(HEARTH.length()))));
    }

    private static void douse(ServerLevel level, Entity seer) {
        if (!seer.entityTags().contains(SETTLED)) {
            return;
        }
        hearth(seer).filter(pos -> level.isLoaded(pos) && level.getBlockState(pos).is(BlockTags.CAMPFIRES))
                .ifPresent(pos -> level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState()));
    }

    /** 火堆：玩家前方 5–9 格、视线两侧 90° 以内的一格空地，先挑挨着树的，脚下是实地（不是水、不是火），旁边有一格坐得下。 */
    static Optional<BlockPos> hearth(ServerPlayer player) {
        var level = player.level();
        var origin = player.blockPosition();
        float facing = player.getYRot();
        Optional<BlockPos> open = Optional.empty();
        for (int angle : HEARTH_ANGLES) {
            for (int distance : HEARTH_DISTANCES) {
                double radians = Math.toRadians(facing + angle);
                int x = origin.getX() + (int) Math.round(-Mth.sin((float) radians) * distance);
                int z = origin.getZ() + (int) Math.round(Mth.cos((float) radians) * distance);
                var found = surface(level, new BlockPos(x, origin.getY(), z))
                        .filter(pos -> fireable(level, pos) && seat(level, pos, player.position()).isPresent());
                if (found.isPresent() && underTree(level, found.get())) {
                    return found;
                }
                open = open.isPresent() ? open : found;
            }
        }
        return open;
    }

    /** 离树干三格以内。开场旁白说他在树底下烤火，有树就挨着树；没有树的地方照旧用空地。 */
    private static boolean underTree(ServerLevel level, BlockPos pos) {
        return BlockPos.betweenClosedStream(pos.offset(-TREE, 0, -TREE), pos.offset(TREE, 1, TREE))
                .anyMatch(near -> level.isLoaded(near) && level.getBlockState(near).is(BlockTags.LOGS)
                        && level.getBlockState(near.above()).is(BlockTags.LOGS));
    }

    private static Optional<BlockPos> surface(ServerLevel level, BlockPos column) {
        for (int dy = SURFACE; dy >= -SURFACE; dy--) {
            var pos = column.above(dy);
            if (level.isLoaded(pos) && level.getBlockState(pos).isAir() && level.getBlockState(pos.below()).isSolid()) {
                return Optional.of(pos);
            }
        }
        return Optional.empty();
    }

    private static boolean fireable(ServerLevel level, BlockPos pos) {
        var ground = level.getBlockState(pos.below());
        return level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir()
                && ground.isSolid() && !ground.is(BlockTags.CAMPFIRES) && level.getFluidState(pos).isEmpty()
                && level.getFluidState(pos.below()).isEmpty();
    }

    /** 火堆四邻里能坐的一格：离 from 最近的那格（坐在你这一侧）；一样近的取身后有退的余地的。 */
    private static Optional<BlockPos> seat(ServerLevel level, BlockPos hearth, Vec3 from) {
        return Direction.Plane.HORIZONTAL.stream().map(hearth::relative)
                .filter(pos -> FateSites.standable(level, pos))
                .min(Comparator.comparingDouble((BlockPos pos) -> from.distanceToSqr(Vec3.atBottomCenterOf(pos)))
                        .thenComparing(pos -> !roomBehind(level, hearth, pos)));
    }

    /** 从 at 那一侧坐下摆卦时离火中心多远（格）：身后有余地就是 {@link #SEAT}，否则火边坐姿的 18 px。 */
    static double seatReach(ServerLevel level, BlockPos hearth, Vec3 at) {
        var away = at.subtract(Vec3.atBottomCenterOf(hearth));
        var seat = hearth.relative(Direction.getApproximateNearest(away.x, 0, away.z));
        return roomBehind(level, hearth, seat) ? SEAT : StoryPoses.SEAT_DISTANCE;
    }

    /** 座位那格再往外一格没挡着（脚下和头顶两格都是空的），人能往外退 {@link #BACK_OFF}。 */
    private static boolean roomBehind(ServerLevel level, BlockPos hearth, BlockPos seat) {
        var behind = seat.offset(seat.subtract(hearth));
        return level.isLoaded(behind) && level.getBlockState(behind).getCollisionShape(level, behind).isEmpty()
                && level.getBlockState(behind.above()).getCollisionShape(level, behind.above()).isEmpty();
    }

    /** 落脚点：离玩家 18–26 格，玩家看不见（在身后半边视野外，或视线被挡）；从身后正中往两边找。 */
    static Optional<BlockPos> hidden(ServerPlayer player, BlockPos hearth) {
        var level = player.level();
        var origin = player.blockPosition();
        List<Float> angles = new ArrayList<>();
        for (int step = 0; step <= SPAWN_ANGLES / 2; step++) {
            float offset = step * FULL_TURN / SPAWN_ANGLES;
            angles.add(HALF_TURN + offset);
            if (step != 0 && step != SPAWN_ANGLES / 2) {
                angles.add(HALF_TURN - offset);
            }
        }
        for (float angle : angles) {
            for (int distance = SPAWN_MIN; distance <= SPAWN_MAX; distance += SPAWN_STEP) {
                double radians = Math.toRadians(player.getYRot() + angle);
                int x = origin.getX() + (int) Math.round(-Mth.sin((float) radians) * distance);
                int z = origin.getZ() + (int) Math.round(Mth.cos((float) radians) * distance);
                var found = surface(level, new BlockPos(x, origin.getY(), z))
                        .filter(pos -> FateSites.standable(level, pos) && level.getFluidState(pos).isEmpty()
                                && !seen(player, Vec3.atBottomCenterOf(pos).add(0, 1, 0)));
                if (found.isPresent()) {
                    return found;
                }
            }
        }
        return Optional.empty();
    }

    /** 玩家眼睛看得见那一点：在视野正前方左右 75° 以内，并且中间没有方块挡着。 */
    static boolean seen(ServerPlayer player, Vec3 point) {
        var eye = player.getEyePosition();
        var look = player.getViewVector(1).multiply(1, 0, 1);
        var toward = point.subtract(eye).multiply(1, 0, 1);
        if (look.lengthSqr() == 0 || toward.lengthSqr() == 0) {
            return true;
        }
        double cosine = look.normalize().dot(toward.normalize());
        if (cosine < Math.cos(Math.toRadians(FIELD_OF_VIEW))) {
            return false;
        }
        var hit = player.level().clip(new ClipContext(eye, point, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE,
                player));
        return hit.getType() == HitResult.Type.MISS;
    }
}
