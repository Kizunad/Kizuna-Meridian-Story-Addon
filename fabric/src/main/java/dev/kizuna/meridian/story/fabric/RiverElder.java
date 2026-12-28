package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RiverTread;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * 清江渡的踏水老人：本人头一回走到铺好的清江渡，他从远处走到石阶水边，背手站定，脚尖点下去，江水往两边分开，
 * 他从中间走过去，头也不回，水在身后合拢。每名玩家只见一回，见过记进剧情进度；踏江残页画的就是这一脚。
 *
 * <p>水道只画给看得见的玩家：服务端的江水一格不动，发给客户端的是「这几格是空气」，合拢时发回真的方块。
 * 所以服务器中途停了、人掉线了，世界里都不会留下一道沟；掉进沟里的玩家在服务端仍在水里，照样浮上来。</p>
 */
final class RiverElder {
    static final String CLIP = "river_elder_part";
    /** 站在水边等人时背手看水，循环。 */
    static final String IDLE = "idle_river_elder";
    /** 背手、点水两段走同一条接力道，后一段从前一段当时的姿势接过去。 */
    private static final String LANE = "river_elder";
    static final String NAME = "story.meridian_story.river.elder";
    private static final String GONE = "story.meridian_story.river.gone";
    private static final String TAG = "meridian_story.river_elder";
    /** 本人离石阶这么近，他才动身过来。 */
    static final double NEAR = 24;
    /** 他到了以后，等本人看得见他这么久（刻）；一直没人看就走开，下回再来。 */
    private static final int PATIENCE = 1200;
    private static final double WATCH = 32;
    /** 剪辑里脚尖点水的时刻、收势完可以走的时刻（刻）。 */
    static final int TOUCH = 32;
    static final int WALK = 60;
    private static final double STRIDE = 0.11;
    /** 水道比他先开这么远，在他身后这么远合上。 */
    private static final int LEAD = 7;
    private static final int TRAIL = 4;
    private static final double OPEN_SPEED = 0.6;
    /** 沟两格深、三格宽。 */
    private static final int DEPTH = 2;
    private static final int HALF = 1;
    /** 找方向：正对江面左右各偏多少度。 */
    private static final int TURN = 10;
    private static final int MAX_TURN = 70;
    private static final int SCAN = 48;
    /** 从石阶到水边最多隔几格。 */
    private static final int BANK = 3;
    /** 水面至少这么宽才演得开；水塘不演。 */
    static final int WIDE = 12;
    private static final int FARTHEST = 96;
    private static final int VISIBLE = 96;
    private static final int CLOSE_PER_TICK = 6;
    private static Show current;

    private RiverElder() { }

    private enum Phase { COMING, WAITING, PARTING, CROSSING, CLOSING }

    /** 他要走的一条线：从站位起、朝 heading；level 是水面那一格的高度。 */
    record Course(Vec3 from, Vec3 heading, int waterline, int length) {
        Vec3 at(double along) {
            return from.add(heading.scale(along));
        }

        float yaw() {
            return (float) Mth.wrapDegrees(Math.toDegrees(Mth.atan2(heading.z, heading.x)) - 90);
        }
    }

    private static final class Show {
        private final ServerLevel level;
        private final UUID visit = UUID.randomUUID();
        private final UUID player;
        private final Course course;
        private final StoryStore store;
        private Villager elder;
        private Phase phase = Phase.COMING;
        private int ticks;
        private double walked;
        private double opened;
        private double height;
        /** 画成空气的格子，按开的先后。 */
        private final Deque<BlockPos> trench = new ArrayDeque<>();
        private final Set<BlockPos> drawn = new HashSet<>();

        private Show(ServerLevel level, UUID player, Course course, StoryStore store) {
            this.level = level;
            this.player = player;
            this.course = course;
            this.store = store;
        }

        private void enter(Phase next) {
            phase = next;
            ticks = 0;
        }
    }

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(RiverElder::advance);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (current != null && current.elder != null) {
                current.elder.discard();
            }
            current = null;
        });
        // 上回开服存下来的老人不再认：没有哪一场在等他。
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity.entityTags().contains(TAG) && (current == null || current.elder != entity)) {
                level.getServer().execute(entity::discard);
            }
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                // 打他打不着，水也淹不着他；虚空和 /kill 照旧。
                !entity.entityTags().contains(TAG) || source.is(DamageTypeTags.BYPASSES_INVULNERABILITY));
    }

    /** 每秒每名玩家问一次：头一回到渡口、手上没有别的事，就请他过来。 */
    static void tick(ServerPlayer player, StoryStore.View view, StoryStore store) {
        var level = player.level();
        if (current != null || view.progress().getRiver().getElderSeen() || level != level.getServer().overworld()
                || player.isSpectator()) {
            return;
        }
        var site = QingjiangFerry.get(level).site();
        if (site.isEmpty() || player.position().distanceTo(site.get().center(QingjiangFerry.TOP)) > NEAR
                || StoryEncounterDesk.busy(player) || StoryChat.wuxia.visits.booked()
                || StoryChat.wuxia.visits.active(player.getUUID())) {
            return;
        }
        var step = site.get().at(QingjiangFerry.STEPS.getLast());
        var river = site.get().center(QingjiangFerry.STEPS.getLast().north())
                .subtract(site.get().center(QingjiangFerry.STEPS.getLast()));
        start(player, step, river, store);
    }

    /** 从 feet 朝江面 river 那一侧找得到够宽的水就开场；江面不够宽返回假。 */
    static boolean start(ServerPlayer player, BlockPos feet, Vec3 river, StoryStore store) {
        var level = player.level();
        if (current != null || !level.isPositionEntityTicking(feet)) {
            return false;
        }
        var course = course(level, Vec3.atBottomCenterOf(feet), river);
        if (course == null) {
            return false;
        }
        current = new Show(level, player.getUUID(), course, store);
        return true;
    }

    /** 正演着的那位；没有为空。 */
    static Villager elder() {
        return current == null ? null : current.elder;
    }

    static boolean parted(BlockPos pos) {
        return current != null && current.drawn.contains(pos);
    }

    static boolean playing() {
        return current != null;
    }

    private static Course course(ServerLevel level, Vec3 from, Vec3 river) {
        // 正对江面最好；桥、船、岸挡着就偏一点，取水面最长的那个方向，一样长取偏得少的。
        Course best = null;
        for (int turn = 0; turn <= MAX_TURN; turn += TURN) {
            for (int side : turn == 0 ? new int[] {1} : new int[] {1, -1}) {
                Vec3 heading = river.normalize().yRot((float) Math.toRadians(turn * side));
                var found = measure(level, from, heading);
                if (found != null && (best == null || found.length() > best.length())) {
                    best = found;
                }
            }
        }
        return best == null || best.length() < WIDE ? null : best;
    }

    private static Course measure(ServerLevel level, Vec3 from, Vec3 heading) {
        int feet = Mth.floor(from.y);
        OptionalInt line = OptionalInt.empty();
        int first = 0;
        while (first < BANK && line.isEmpty()) {
            first++;
            var at = from.add(heading.scale(first));
            line = RiverWaves.surface(level, Mth.floor(at.x), Mth.floor(at.z), feet + 1);
        }
        if (line.isEmpty()) {
            return null;
        }
        int along = first;
        while (along < SCAN && open(level, from.add(heading.scale(along)), heading, line.getAsInt())) {
            along++;
        }
        return new Course(from, heading, line.getAsInt(), along - first);
    }

    /** 这一处三格宽都是同一水面，上头两格没有东西挡着。 */
    private static boolean open(ServerLevel level, Vec3 at, Vec3 heading, int waterline) {
        for (var pos : row(at, heading, waterline)) {
            if (!level.isLoaded(pos) || !level.getFluidState(pos).is(FluidTags.WATER)) {
                return false;
            }
            for (int up = 1; up <= 2; up++) {
                var above = pos.above(up);
                if (!level.getFluidState(above).isEmpty()
                        || !level.getBlockState(above).getCollisionShape(level, above).isEmpty()) {
                    return false;
                }
            }
        }
        return true;
    }

    private static List<BlockPos> row(Vec3 at, Vec3 heading, int y) {
        // 斜着走时按半格取，免得沟边漏出一格水。
        var cells = new ArrayList<BlockPos>();
        for (double across = -HALF; across <= HALF; across += 0.5) {
            var pos = BlockPos.containing(at.x - heading.z * across, y, at.z + heading.x * across);
            if (!cells.contains(pos)) {
                cells.add(pos);
            }
        }
        return cells;
    }

    private static void advance(MinecraftServer server) {
        var show = current;
        if (show == null) {
            return;
        }
        show.ticks++;
        if (show.phase != Phase.COMING && show.phase != Phase.CLOSING && show.elder.isRemoved()) {
            // 区块卸了、被指令清了：只剩把水合上。
            show.enter(Phase.CLOSING);
        }
        switch (show.phase) {
            case COMING -> coming(show);
            case WAITING -> waiting(show);
            case PARTING -> parting(show);
            case CROSSING -> crossing(show);
            case CLOSING -> closing(show);
        }
    }

    private static ServerPlayer audience(Show show) {
        var player = show.level.getServer().getPlayerList().getPlayer(show.player);
        return player != null && player.level() == show.level && player.isAlive() ? player : null;
    }

    private static void coming(Show show) {
        var player = audience(show);
        boolean lost = show.elder != null && (show.elder.isRemoved() || HumanoidVisitors.withdrawing(show.elder));
        if (player == null || lost || show.ticks > PATIENCE) {
            leave(show);
            return;
        }
        if (show.elder == null) {
            var spot = BlockPos.containing(show.course.from());
            HumanoidVisitors.enter(player, show.visit, Component.translatable(NAME),
                    new HumanoidVisitors.Guest<>(EntityTypes.VILLAGER, null), spot).ifPresent(guest -> {
                show.elder = guest;
                guest.addTag(TAG);
                StorySkins.dress(guest, "river_elder");
            });
        } else if (HumanoidVisitors.ready(show.elder)) {
            HumanoidVisitors.halt(show.elder);
            MobAnimationServer.playInLane(show.elder, IDLE, LANE);
            show.enter(Phase.WAITING);
        }
    }

    private static void waiting(Show show) {
        // 面朝江面，背对来人；本人看得见他才演，免得白演一场。
        turn(show);
        var player = audience(show);
        if (player == null || show.ticks > PATIENCE) {
            leave(show);
            return;
        }
        if (show.ticks < 20 || player.distanceTo(show.elder) > WATCH || !player.hasLineOfSight(show.elder)
                || !facing(player, show.elder.position())) {
            return;
        }
        MobAnimationServer.playInLane(show.elder, CLIP, LANE);
        show.enter(Phase.PARTING);
    }

    private static boolean facing(ServerPlayer player, Vec3 at) {
        Vec3 toward = at.subtract(player.position()).multiply(1, 0, 1).normalize();
        return toward.dot(Vec3.directionFromRotation(0, player.getYRot())) > 0.4;
    }

    private static void leave(Show show) {
        // 没演成：人走开，不记见过，下回到渡口再来。
        if (show.elder != null && !show.elder.isRemoved()) {
            show.elder.removeTag(TAG);
            MobAnimationServer.stop(show.elder, IDLE);
            HumanoidVisitors.depart(show.level, show.visit);
        }
        current = null;
    }

    private static void parting(Show show) {
        turn(show);
        if (show.ticks < TOUCH) {
            return;
        }
        if (show.ticks == TOUCH) {
            var at = show.course.at(1);
            show.level.playSound(null, at.x, at.y, at.z, SoundEvents.TRIDENT_RIPTIDE_3.value(), SoundSource.NEUTRAL,
                    0.8F, 0.55F);
            var player = audience(show);
            if (player != null) {
                show.store.change(player, view -> view.progress().toBuilder()
                        .setRiver(seen(view.progress().getRiver())).build());
            }
        }
        part(show, LEAD);
        if (show.ticks >= WALK) {
            show.height = show.elder.getY();
            show.elder.setNoGravity(true);
            // 末帧会一直定着，不停就成了端着架势滑过江。
            MobAnimationServer.stop(show.elder, CLIP);
            show.enter(Phase.CROSSING);
        }
    }

    private static RiverTread seen(RiverTread river) {
        return river.toBuilder().setElderSeen(true).build();
    }

    private static void crossing(Show show) {
        show.walked += STRIDE;
        var at = show.course.at(show.walked);
        var next = BlockPos.containing(at.x, show.course.waterline(), at.z);
        boolean gone = show.walked >= FARTHEST
                || show.walked > SCAN / 2.0 && !HumanoidVisitors.seen(show.level, show.elder.blockPosition());
        if (gone || !show.level.isPositionEntityTicking(next)) {
            show.elder.discard();
            farewell(show);
            return;
        }
        double floor = floor(show, at);
        if (floor > show.course.waterline() + 1 && show.walked > BANK + 1) {
            ashore(show);
            return;
        }
        part(show, show.walked + LEAD);
        close(show, show.walked - TRAIL);
        // 下石阶、下到沟底都一点点落，不一格一格跳。
        show.height += Mth.clamp(floor - show.height, -0.15, 0.15);
        show.elder.setPos(at.x, show.height, at.z);
        show.elder.setDeltaMovement(Vec3.ZERO);
        show.elder.setAirSupply(show.elder.getMaxAirSupply());
        turn(show);
    }

    /** 他此刻脚下踩的高度：沟里踩沟底（底下还是水就踩在水面上），水外踩地面。 */
    private static double floor(Show show, Vec3 at) {
        int waterline = show.course.waterline();
        var pos = BlockPos.containing(at.x, waterline, at.z).mutable();
        for (int y = waterline + 2; y > waterline - DEPTH; y--) {
            pos.setY(y);
            double top = show.level.getBlockState(pos).getCollisionShape(show.level, pos)
                    .max(net.minecraft.core.Direction.Axis.Y);
            if (top > 0) {
                return y + top;
            }
        }
        return waterline - DEPTH + 0.9;
    }

    private static void ashore(Show show) {
        // 走到了对岸：上岸照平常人那样走远，没人看见才消失。
        var at = show.course.at(show.walked + 0.5);
        show.elder.setPos(at.x, floor(show, at), at.z);
        show.elder.setNoGravity(false);
        HumanoidVisitors.depart(show.level, show.visit);
        farewell(show);
    }

    private static void farewell(Show show) {
        var player = audience(show);
        if (player != null) {
            StoryChat.narrate(player, GONE);
        }
        show.enter(Phase.CLOSING);
    }

    private static void closing(Show show) {
        for (int index = 0; index < CLOSE_PER_TICK && !show.trench.isEmpty(); index++) {
            restore(show, show.trench.poll());
        }
        if (show.trench.isEmpty()) {
            current = null;
        }
    }

    private static void turn(Show show) {
        float yaw = show.course.yaw();
        show.elder.setYRot(yaw);
        show.elder.setYBodyRot(yaw);
        show.elder.setYHeadRot(yaw);
        show.elder.setXRot(0);
    }

    private static void part(Show show, double until) {
        // 沟往前开，一刻开半格多，两边溅起水。
        double before = show.opened;
        show.opened = Math.min(until, before + OPEN_SPEED);
        if (show.opened <= before) {
            return;
        }
        var at = show.course.at(show.opened);
        for (int down = 0; down < DEPTH; down++) {
            for (var pos : row(at, show.course.heading(), show.course.waterline() - down)) {
                if (!show.level.isLoaded(pos) || !show.level.getFluidState(pos).is(FluidTags.WATER)
                        || !show.level.getBlockState(pos).getCollisionShape(show.level, pos).isEmpty()
                        || !show.drawn.add(pos)) {
                    continue;
                }
                show.trench.add(pos);
                send(show.level, pos, new ClientboundBlockUpdatePacket(pos, Blocks.AIR.defaultBlockState()));
            }
        }
        for (int side : new int[] {-1, 1}) {
            double x = at.x - show.course.heading().z * side * (HALF + 0.6);
            double z = at.z + show.course.heading().x * side * (HALF + 0.6);
            show.level.sendParticles(ParticleTypes.SPLASH, x, show.course.waterline() + 1.05, z, 8, 0.2, 0.1, 0.2, 0.1);
        }
    }

    private static void close(Show show, double behind) {
        // 沟按开的先后合：离他身后够远的先合上。
        while (!show.trench.isEmpty()) {
            var pos = show.trench.peek();
            Vec3 offset = Vec3.atCenterOf(pos).subtract(show.course.from());
            if (offset.x * show.course.heading().x + offset.z * show.course.heading().z > behind) {
                return;
            }
            restore(show, show.trench.poll());
        }
    }

    private static void restore(Show show, BlockPos pos) {
        show.drawn.remove(pos);
        if (!show.level.isLoaded(pos)) {
            return;
        }
        send(show.level, pos, new ClientboundBlockUpdatePacket(show.level, pos));
        if (pos.getY() == show.course.waterline() && show.level.getRandom().nextInt(3) == 0) {
            show.level.sendParticles(ParticleTypes.SPLASH, pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 6,
                    0.3, 0.05, 0.3, 0.1);
            show.level.playSound(null, pos, SoundEvents.GENERIC_SPLASH, SoundSource.NEUTRAL, 0.15F, 0.7F);
        }
    }

    private static void send(ServerLevel level, BlockPos pos, Packet<?> packet) {
        for (var viewer : level.players()) {
            if (viewer.connection != null && viewer.blockPosition().closerThan(pos, VISIBLE)) {
                viewer.connection.send(packet);
            }
        }
    }
}
