package dev.kizuna.meridian.story.fabric;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntBinaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.stats.Stats;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelData;

/**
 * 离出生点最近的村子，和平常出身的开局落脚处。村子就是江湖布局的起点村（{@link JianghuPlan.Villages}，后台找，不载入区块）。
 *
 * <p>平常出身打小在村口长大，开局却可能在千步以外（走查 12-25：1467 格）。新角色选定这个出身时，村子离得远就把他本人送到村外
 * 一百来步的平地上，个人重生点也设在那里。世界出生点不动：剑冢、清江渡和整个江湖布局都按它选址，别的出身也从那里开局。
 * 找不到村子、落脚处一直没载入、村外四面都没有平地时照旧，只在「江湖」窗里给方向。</p>
 */
final class HomeVillage {
    /** 出生点离村子这么近就不挪。 */
    static final int NEAR = 300;
    /** 落脚处离村子中心多远：在村外，走几步就望得见。 */
    private static final int OUTSKIRTS = 120;
    private static final int SIDES = 8;
    private static final int SEARCH = 12;
    /** 落脚处四周要平：贴身一圈高低差不过两格，外圈八处至少六处不过四格。坑底、沟底、崖沿、孤柱都不算。 */
    private static final int BESIDE = 2;
    private static final int BESIDE_STEP = 2;
    private static final int AROUND = 6;
    private static final int AROUND_STEP = 4;
    private static final int AROUND_LEVEL = 6;
    private static final int TICKET_RADIUS = 2;
    /** 一面等区块载入最多等多久、总共最多等多久。 */
    private static final int SIDE_TICKS = 200;
    private static final int GIVE_UP = 1200;
    /** 等的时候自己走开了，就不再送。 */
    private static final double WANDERED = 32;
    /** 只送新角色：老玩家重选出身不动。 */
    private static final int NEWCOMER_TICKS = 20 * 60 * 10;
    private static final Map<UUID, Trip> TRIPS = new HashMap<>();

    /** 等着送的人：选定时站在哪、什么时候开始等、正在看村子的哪一面。 */
    private static final class Trip {
        private final BlockPos from;
        private final long began;
        private int side;
        private long sideBegan;

        private Trip(BlockPos from, long began) {
            this.from = from;
            this.began = began;
            this.sideBegan = began;
        }
    }

    private HomeVillage() { }

    /** 起点村的位置；布局没定好、或找遍了附近没有村子（布局退回用出生点）时为空。 */
    static Optional<BlockPos> of(ServerLevel level) {
        var spawn = level.getServer().overworld().getRespawnData().globalPos().pos();
        return JianghuLayout.get(level).anchor(JianghuPlan.START)
                .filter(village -> village.getX() != spawn.getX() || village.getZ() != spawn.getZ());
    }

    /** 选定平常出身：新角色才送。 */
    static void settle(ServerPlayer player) {
        if (player.level().dimension() == Level.OVERWORLD && player.getRespawnConfig() == null
                && player.getStats().getValue(Stats.CUSTOM.get(Stats.PLAY_TIME)) < NEWCOMER_TICKS) {
            TRIPS.put(player.getUUID(), new Trip(player.blockPosition(), player.level().getGameTime()));
        }
    }

    static void leave(ServerPlayer player) {
        TRIPS.remove(player.getUUID());
    }

    static void clear() {
        TRIPS.clear();
    }

    /** 每刻看一眼；没人在等时只是一次查表。 */
    static void tick(ServerPlayer player) {
        var trip = TRIPS.get(player.getUUID());
        if (trip == null) {
            return;
        }
        var level = player.level();
        long now = level.getGameTime();
        if (!player.isAlive() || player.isSpectator() || level.dimension() != Level.OVERWORLD
                || now - trip.began > GIVE_UP || !player.blockPosition().closerThan(trip.from, WANDERED)) {
            leave(player);
            return;
        }
        var layout = JianghuLayout.get(level);
        if (!layout.planned()) {
            return;
        }
        var village = of(level);
        if (village.isEmpty() || flat(village.get(), trip.from) <= NEAR) {
            leave(player);
            return;
        }
        var around = outskirts(village.get(), trip.from, trip.side);
        if (!loaded(level, around)) {
            // 加载票过一秒自己失效，等的时候续着；区块由原版在后台生成，不卡主线程。
            level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_SPAWN, ChunkPos.containing(around), TICKET_RADIUS);
            if (now - trip.sideBegan > SIDE_TICKS) {
                turn(player, trip, now);
            }
            return;
        }
        var feet = landing(level, around);
        if (feet.isEmpty()) {
            turn(player, trip, now);
            return;
        }
        leave(player);
        arrive(player, feet.get(), village.get());
    }

    private static void turn(ServerPlayer player, Trip trip, long now) {
        trip.side++;
        trip.sideBegan = now;
        if (trip.side >= SIDES) {
            leave(player);
        }
    }

    /** 把人送到，面朝村子，个人重生点设在这里；以后睡了床照原版改到床边。 */
    static void arrive(ServerPlayer player, BlockPos feet, BlockPos village) {
        float yaw = (float) Math.toDegrees(Math.atan2(feet.getX() - village.getX(), village.getZ() - feet.getZ()));
        player.stopRiding();
        player.teleportTo(player.level(), feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, Set.of(), yaw, 0,
                true /* resetCamera */);
        player.setRespawnPosition(new ServerPlayer.RespawnConfig(
                LevelData.RespawnData.of(player.level().dimension(), feet, yaw, 0), true /* forced */), false /* showMessage */);
        StoryChat.narrate(player, "story.meridian_story.start.village");
    }

    /** 村外第 side 面：先挑朝着原出生点的那一面，不行再绕着村子换。 */
    static BlockPos outskirts(BlockPos village, BlockPos from, int side) {
        double angle = Math.atan2(from.getZ() - village.getZ(), from.getX() - village.getX()) + Math.TAU * side / SIDES;
        return village.offset((int) Math.round(Math.cos(angle) * OUTSKIRTS), 0, (int) Math.round(Math.sin(angle) * OUTSKIRTS));
    }

    private static boolean loaded(ServerLevel level, BlockPos around) {
        for (int x = SectionPos.blockToSectionCoord(around.getX() - SEARCH - AROUND); x <= SectionPos.blockToSectionCoord(around.getX() + SEARCH + AROUND); x++) {
            for (int z = SectionPos.blockToSectionCoord(around.getZ() - SEARCH - AROUND); z <= SectionPos.blockToSectionCoord(around.getZ() + SEARCH + AROUND); z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 近旁最近的一格落脚处：脚下是露天的泥土、沙石地，四周是平地，不在水里，身子和头两格空着。 */
    static Optional<BlockPos> landing(ServerLevel level, BlockPos around) {
        for (var column : BlockPos.spiralAround(around, SEARCH, Direction.EAST, Direction.SOUTH)) {
            var feet = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
            var ground = level.getBlockState(feet.below());
            if ((ground.is(BlockTags.DIRT) || ground.is(BlockTags.SAND) || ground.is(BlockTags.BASE_STONE_OVERWORLD))
                    && open(level, feet) && open(level, feet.above()) && level.canSeeSky(feet)
                    && even(feet, (x, z) -> level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z))) {
                return Optional.of(feet.immutable());
            }
        }
        return Optional.empty();
    }

    /** 四周是不是平地。height 给出某一列露天地面上那一格的高度。 */
    static boolean even(BlockPos feet, IntBinaryOperator height) {
        int level = 0;
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                if (x == 0 && z == 0) {
                    continue;
                }
                int beside = height.applyAsInt(feet.getX() + x * BESIDE, feet.getZ() + z * BESIDE);
                if (Math.abs(beside - feet.getY()) > BESIDE_STEP) {
                    return false;
                }
                int around = height.applyAsInt(feet.getX() + x * AROUND, feet.getZ() + z * AROUND);
                if (Math.abs(around - feet.getY()) <= AROUND_STEP) {
                    level++;
                }
            }
        }
        return level >= AROUND_LEVEL;
    }

    private static boolean open(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.getCollisionShape(level, pos).isEmpty() && state.getFluidState().isEmpty();
    }

    private static double flat(BlockPos a, BlockPos b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }
}
