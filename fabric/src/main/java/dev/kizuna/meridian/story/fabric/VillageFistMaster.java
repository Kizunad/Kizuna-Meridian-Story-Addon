package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.villager.fabric.FistMasterProfession;
import dev.kizuna.meridian.villager.fabric.VillagerFistBlocks;
import dev.kizuna.meridian.villager.fabric.WoodenDummyBlock;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.npc.villager.VillagerType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

/**
 * 离出生点最近的村子（{@link HomeVillage}）里总有一位拳师。平常出身和孤星的「起步」都叫人去村里找他，
 * 可拳师要无业村民认领木人桩才有，而村子里原先没有桩（走查 12-25）。
 *
 * <p>有人走近村子、村中心一带都载入以后：没有桩就趁没人看着，在村中心附近的空地上立一根；桩没人认领，
 * 先留一会儿给村里的无业村民，等不到就请一位拳师从视线外走来，到桩前安家，从此是普通村民。
 * 桩让人挪到村里别处照样认；桩毁了、拳师死了，隔一天才再补，免得原地再生。只碰这一个村子。</p>
 */
final class VillageFistMaster {
    /** 离村中心多近、多远的空地可以立桩，和在多大范围里认已有的桩、找村民。 */
    record Reach(int nearest, int farthest, int look) {
        static final Reach VILLAGE = new Reach(5, 28, 48);
    }

    /** 每隔这么多刻看一眼。 */
    static final int STEP = 20;
    /** 有人离村中心这么近才动手。 */
    private static final int PLAYER_NEAR = 128;
    /** 村里有无业村民时，留给他们认领的时间。 */
    static final int LOCALS_FIRST = 600;
    /** 补过一次以后，隔一天才再补。 */
    private static final int AGAIN = 24_000;
    /** 起点村的位置是结构的起点，钟在它周围这么远以内。 */
    private static final int BELL_RANGE = 64;
    /** 一时找不到空地（都有人看着、都占满了），过这么久再找。 */
    private static final int LOOK_AGAIN = 200;
    private static final String VISITOR = "meridian_humanoid.visitor";
    private static final String NO_TAUNT = "meridian.no_taunt";

    private static VillageFistMaster home;

    private final BlockPos center;
    private final Reach reach;
    /** 立着桩、村里也有无业村民，从这一刻起等他们认领。 */
    private long waitingSince = -1;
    private long nextPost;
    private long nextMaster;
    /** 正请来的那一位，和他要认领的桩。 */
    private UUID visit;
    private BlockPos claimed;

    VillageFistMaster(BlockPos center, Reach reach) {
        this.center = center;
        this.reach = reach;
    }

    static void clear() {
        home = null;
    }

    /** 每 {@link #STEP} 刻看一次最近的村子；村子还没载入、附近没人时什么都不做。 */
    static void tickHome(ServerLevel level) {
        var village = HomeVillage.of(level);
        if (village.isEmpty() || nearest(level, village.get()).isEmpty()) {
            return;
        }
        if (home == null) {
            if (!around(level, village.get(), BELL_RANGE)) {
                return;
            }
            var bell = level.getPoiManager().findClosest(type -> type.is(PoiTypes.MEETING),
                    pos -> level.isLoaded(pos) && !LeitaiSites.get(level).covers(pos), surface(level, village.get()),
                    BELL_RANGE, PoiManager.Occupancy.ANY);
            home = new VillageFistMaster(bell.orElseGet(() -> surface(level, village.get())), Reach.VILLAGE);
        }
        home.tick(level);
    }

    void tick(ServerLevel level) {
        var player = nearest(level, center);
        if (player.isEmpty() || !around(level, center, reach.look())) {
            return;
        }
        long now = level.getGameTime();
        if (visit == null && strayGuest(level)) {
            // 他走在半路时停过服：接着送到，不丢下一位没人管的来客。
            visit = guestId();
            claimed = level.getPoiManager().findClosest(VillageFistMaster::jobSite, center, reach.look(),
                    PoiManager.Occupancy.ANY).orElse(center);
        }
        if (visit != null) {
            follow(level, player.get(), now);
            return;
        }
        var posts = level.getPoiManager().getInRange(VillageFistMaster::jobSite, center, reach.look(),
                PoiManager.Occupancy.ANY).toList();
        if (posts.isEmpty()) {
            if (now >= nextPost) {
                nextPost = now + (place(level).isPresent() ? AGAIN : LOOK_AGAIN);
            }
            return;
        }
        if (posts.stream().anyMatch(post -> !post.hasSpace())) {
            waitingSince = -1;
            return;
        }
        if (waitingSince < 0) {
            waitingSince = now;
        }
        if (now < nextMaster || idle(level) && now - waitingSince < LOCALS_FIRST) {
            return;
        }
        claimed = posts.stream().map(post -> post.getPos()).min(Comparator.comparingDouble(center::distSqr)).orElseThrow();
        // 编号由村子定，重开服认得回同一位；早先安了家的那位还占着这个编号时另起一个。
        visit = level.getEntity(guestId()) == null ? guestId() : UUID.randomUUID();
        follow(level, player.get(), now);
    }

    UUID guestId() {
        return UUID.nameUUIDFromBytes(("village_fist_master " + center.toShortString()).getBytes(StandardCharsets.UTF_8));
    }

    private boolean strayGuest(ServerLevel level) {
        return level.getEntity(guestId()) instanceof Villager guest && guest.isAlive()
                && guest.entityTags().contains(VISITOR) && HumanoidVisitors.ready(guest);
    }

    /** 请来的人：没请到就下回再试，路上等着，到了交给村子。 */
    private void follow(ServerLevel level, ServerPlayer player, long now) {
        if (level.getEntity(visit) instanceof Villager master) {
            if (HumanoidVisitors.withdrawing(master) || !master.isAlive()) {
                forget();
            } else if (HumanoidVisitors.ready(master)) {
                settle(level, master);
                nextMaster = now + AGAIN;
                forget();
            }
            return;
        }
        if (!jobSite(level, claimed)) {
            forget();
            return;
        }
        var entered = HumanoidVisitors.enter(player, visit, name(), front(level, claimed));
        entered.ifPresent(master -> dress(level, master));
    }

    private void forget() {
        HumanoidApproaches.release(visit);
        visit = null;
        claimed = null;
        waitingSince = -1;
    }

    /** 走来的路上就是拳师打扮；记着要去的桩，原版才不会当他丢了工作、撤掉职业。桩到了才真认领。 */
    private void dress(ServerLevel level, Villager master) {
        master.setVillagerData(master.getVillagerData().withProfession(level.registryAccess(), FistMasterProfession.KEY)
                .withType(level.registryAccess(), VillagerType.byBiome(level.getBiome(claimed))));
        master.getBrain().setMemory(MemoryModuleType.JOB_SITE, GlobalPos.of(level.dimension(), claimed));
    }

    /** 到了桩前：认领，不再是来客，从此照村民过日子。桩让村里人先认了，他就是个无业的新邻居。 */
    private void settle(ServerLevel level, Villager master) {
        boolean took = level.getPoiManager().take(VillageFistMaster::jobSite, (type, pos) -> pos.equals(claimed), claimed, 1)
                .isPresent();
        if (!took) {
            master.getBrain().eraseMemory(MemoryModuleType.JOB_SITE);
            master.setVillagerData(master.getVillagerData().withProfession(level.registryAccess(), VillagerProfession.NONE));
        }
        master.setCustomName(null);
        master.removeTag(VISITOR);
        master.removeTag(NO_TAUNT);
        master.refreshBrain(level);
        master.setNoAi(false /* noAi */);
    }

    /** 立一根桩：村中心附近最近的一块空地，桩臂朝着村中心。 */
    private Optional<BlockPos> place(ServerLevel level) {
        for (var column : BlockPos.spiralAround(center, reach.farthest(), Direction.EAST, Direction.SOUTH)) {
            if (column.distManhattan(center) < reach.nearest()) {
                continue;
            }
            var feet = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, column);
            if (clearing(level, feet) && !HumanoidVisitors.seen(level, feet)) {
                var facing = Direction.getApproximateNearest(center.getX() - feet.getX(), 0, center.getZ() - feet.getZ());
                level.setBlockAndUpdate(feet, VillagerFistBlocks.woodenDummy().defaultBlockState()
                        .setValue(WoodenDummyBlock.FACING, facing));
                return Optional.of(feet);
            }
        }
        return Optional.empty();
    }

    /** 桩和四周一圈都是平的露天草地、泥沙地：不挨墙，不占路和田，练拳的人四面都站得下。 */
    static boolean clearing(ServerLevel level, BlockPos feet) {
        if (LeitaiSites.get(level).covers(feet)) {
            return false;
        }
        for (var near : BlockPos.betweenClosed(feet.offset(-1, 0, -1), feet.offset(1, 0, 1))) {
            if (level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, near).getY() != feet.getY()
                    || !FateSites.naturalGround(level.getBlockState(near.below()))
                    || !bare(level.getBlockState(near)) || !bare(level.getBlockState(near.above()))) {
                return false;
            }
        }
        return true;
    }

    /** 空着，或者只长着一踩就没的草。 */
    private static boolean bare(BlockState state) {
        return state.isAir() || state.canBeReplaced() && state.getFluidState().isEmpty();
    }

    /** 拳师站在桩臂那一面；那一格站不了人就挑桩边别的一格。 */
    private static BlockPos front(ServerLevel level, BlockPos post) {
        var state = level.getBlockState(post);
        var front = post.relative(state.getValue(WoodenDummyBlock.FACING));
        return FateSites.standable(level, front) ? front
                : Direction.Plane.HORIZONTAL.stream().map(post::relative)
                        .filter(feet -> FateSites.standable(level, feet)).findFirst().orElse(front);
    }

    /** 村里有没有还没活干、认得了桩的大人。 */
    private boolean idle(ServerLevel level) {
        return !level.getEntitiesOfClass(Villager.class, new AABB(center).inflate(reach.look()),
                villager -> villager.isAlive() && !villager.isBaby() && !villager.isNoAi()
                        && !villager.entityTags().contains(VISITOR)
                        && villager.getVillagerData().profession().is(VillagerProfession.NONE)).isEmpty();
    }

    private static boolean jobSite(Holder<PoiType> type) {
        return type.is(FistMasterProfession.JOB_SITE);
    }

    private static boolean jobSite(ServerLevel level, BlockPos pos) {
        return level.getPoiManager().existsAtPosition(FistMasterProfession.JOB_SITE, pos);
    }

    private static Component name() {
        return Component.translatable("entity." + FistMasterProfession.ID.getNamespace() + ".villager."
                + FistMasterProfession.ID.getPath());
    }

    private static Optional<ServerPlayer> nearest(ServerLevel level, BlockPos spot) {
        return level.players().stream().filter(player -> player.isAlive() && !player.isSpectator()
                        && Math.hypot(player.getX() - spot.getX(), player.getZ() - spot.getZ()) < PLAYER_NEAR)
                .min(Comparator.comparingDouble(player -> player.blockPosition().distSqr(spot)));
    }

    private static BlockPos surface(ServerLevel level, BlockPos column) {
        return level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
    }

    /** 这一处往外 radius 格都载入了：不为看一眼去生成区块。 */
    private static boolean around(ServerLevel level, BlockPos spot, int radius) {
        for (int x = (spot.getX() - radius) >> 4; x <= (spot.getX() + radius) >> 4; x++) {
            for (int z = (spot.getZ() - radius) >> 4; z <= (spot.getZ() + radius) >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) {
                    return false;
                }
            }
        }
        return level.isPositionEntityTicking(spot);
    }
}
