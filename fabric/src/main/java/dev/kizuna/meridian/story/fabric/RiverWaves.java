package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.RiverWaveRules;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.world.TechniqueAfflictions;
import dev.kizuna.meridian.technique.fabric.world.TechniqueShoveScope;
import dev.kizuna.meridian.technique.fabric.world.TechniqueWorldImpulses;
import dev.kizuna.meridian.technique.fabric.world.TechniqueWorldSteps;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.EffectIntent;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.ImpulseDirection;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.Quantity;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.Shove;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.ShoveKind;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.Unit;
import dev.kizuna.meridian.technique.server.EffectHandling;
import dev.kizuna.meridian.technique.server.TechniqueCastEnded;
import dev.kizuna.meridian.technique.server.TechniqueEffectEvent;
import dev.kizuna.meridian.technique.server.TechniqueService.Stagger;
import dev.kizuna.meridian.technique.server.TechniqueService.StaggerKind;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * 踏江残页两式在水面推出来的浪，认领目录里的 {@code block_work}：{@link #RING} 一圈往外滚，{@link #PUSH} 一道往前走。
 *
 * <p>浪只沿连着的水面走：隔着岸、墙、断开的水洼过不去。浪头扫到谁才算谁，一道浪每个人只挨一回；
 * 不伤血，只动脚下——圈浪让人站不稳、小船晃一晃，推浪近处掀翻人、远处推着人退，小船和漂着的东西顺浪走。
 * 施放者脚边没有水就没有浪，那一脚照样由目录里的 {@code limb_strike} 结算。</p>
 */
final class RiverWaves {
    static final String RING = "meridian_story:river_ring";
    static final String PUSH = "meridian_story:river_push";
    /** 落脚点往前这么远找水：脚在岸边、栈桥边也踩得到。 */
    private static final double[] AHEAD = {0.6, 0, 1.3};
    private static final double SHORE = 1.6;
    /** 水面高低差一格以内算连着（小瀑布、潮头）。 */
    private static final int RISE = 1;
    private static final int LOOK_DOWN = 3;
    private static final Direction[] SIDES = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
    /** 人、船的脚在水面上这么高以内才被浪碰到。 */
    private static final double SKIM = 0.6;
    private static final Shove TRIP = Shove.newBuilder().setKind(ShoveKind.SHOVE_TRIP).setDownMillis(1200).build();
    private static final Shove DRIVE = Shove.newBuilder().setKind(ShoveKind.SHOVE_PUSH)
            .setDistance(Quantity.newBuilder().setValue(3).setUnit(Unit.METER)).build();
    private static final long TOPPLE_MILLIS = 1000;
    private static final double MAX_PUSH = 1.2;
    private static final double LIFT = 0.12;
    private static final double SPRAY = 0.25;
    /** 浪头的白沫；颗粒小、散得快，看得出浪走到哪了。 */
    private static final DustParticleOptions FOAM = new DustParticleOptions(0xEAF6FF, 0.8F);
    private static final List<Wave> WAVES = new ArrayList<>();
    /** 已经起过浪的施放：周期效果的第二次推进、整批重投都不再起。 */
    private static final Set<String> RAISED = new HashSet<>();
    private static MinecraftServer server;

    private RiverWaves() { }

    /** 一道正在走的浪。cells：连着的水面，柱坐标 → 水面那一格的高度。 */
    private static final class Wave {
        private final LivingEntity caster;
        private final ServerLevel level;
        private final Vec3 source;
        /** 推浪的方向；圈浪为零向量。 */
        private final Vec3 heading;
        private final double reach;
        private final double scale;
        private final Map<Long, Integer> cells;
        private final Set<UUID> struck = new HashSet<>();
        private double front;

        private Wave(LivingEntity caster, Vec3 source, Vec3 heading, double reach, double scale,
                     Map<Long, Integer> cells) {
            this.caster = caster;
            this.level = (ServerLevel) caster.level();
            this.source = source;
            this.heading = heading;
            this.reach = reach;
            this.scale = scale;
            this.cells = cells;
        }

        private boolean pushing() {
            return heading.lengthSqr() > 0;
        }
    }

    static void register() {
        TechniqueFabric.EFFECT_HANDLER.register(RiverWaves::handle);
        TechniqueFabric.CAST_ENDED.register(RiverWaves::ended);
        ServerTickEvents.END_SERVER_TICK.register(RiverWaves::tick);
        ServerLifecycleEvents.SERVER_STARTED.register(started -> server = started);
        ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
            WAVES.clear();
            RAISED.clear();
            server = null;
        });
    }

    /** 处理器只拿得到施放者的 UUID，在各维度里找回本人。 */
    private static LivingEntity living(UUID id) {
        if (server == null) {
            return null;
        }
        for (var level : server.getAllLevels()) {
            if (level.getEntity(id) instanceof LivingEntity found) {
                return found;
            }
        }
        return null;
    }

    private static void ended(TechniqueCastEnded event) {
        RAISED.remove(event.castId());
    }

    private static EffectHandling handle(TechniqueEffectEvent event) {
        EffectIntent intent = event.intent();
        String processor = intent.hasBlockWork() ? intent.getBlockWork().getProcessorId() : "";
        if (!processor.equals(RING) && !processor.equals(PUSH)) {
            return EffectHandling.notApplicable();
        }
        if (!RAISED.add(intent.getCastId())) {
            return EffectHandling.handled();
        }
        LivingEntity caster = living(event.entityUuid());
        if (caster != null) {
            double maximum = intent.getBlockWork().getMaximumDistance().getValue();
            raise(caster, processor.equals(PUSH), maximum, TechniqueAfflictions.bodyScale(intent));
        }
        // 脚边没有水也照样收下：这一脚已经踢出去了，不能因为没有水就把整式判成失败。
        return EffectHandling.handled();
    }

    /** 起一道浪；脚没踩实（游着水、跳在半空）、脚边没有水返回假。 */
    static boolean raise(LivingEntity caster, boolean pushing, double maximum, double scale) {
        if (!caster.onGround()) {
            return false;
        }
        var level = caster.level();
        Vec3 forward = Vec3.directionFromRotation(0, caster.getYRot());
        for (double ahead : AHEAD) {
            Vec3 at = caster.position().add(forward.scale(ahead));
            var surface = surface(level, Mth.floor(at.x), Mth.floor(at.z), Mth.floor(at.y) + 1);
            if (surface.isEmpty() || Math.abs(surface.getAsInt() + 1 - caster.getY()) > SHORE) {
                continue;
            }
            Vec3 source = new Vec3(at.x, surface.getAsInt() + 1, at.z);
            double reach = RiverWaveRules.reach(maximum, scale);
            Vec3 heading = pushing ? forward : Vec3.ZERO;
            var wave = new Wave(caster, source, heading, reach, scale, connected(level, source, heading, reach));
            WAVES.add(wave);
            sound(wave);
            return true;
        }
        return false;
    }

    /** 从 fromY 往下找水面那一格：它是水、上面不是水。没载入、没有水为空。 */
    static OptionalInt surface(Level level, int x, int z, int fromY) {
        var pos = new BlockPos.MutableBlockPos(x, fromY, z);
        if (!level.isLoaded(pos) || level.getFluidState(pos).is(FluidTags.WATER)) {
            return OptionalInt.empty();
        }
        for (int down = 1; down <= LOOK_DOWN; down++) {
            pos.setY(fromY - down);
            if (level.getFluidState(pos).is(FluidTags.WATER)) {
                return OptionalInt.of(pos.getY());
            }
        }
        return OptionalInt.empty();
    }

    /** 从落脚那一柱起，沿连着的水面铺开；推浪只取往前那一道里的。 */
    private static Map<Long, Integer> connected(Level level, Vec3 source, Vec3 heading, double reach) {
        var cells = new HashMap<Long, Integer>();
        var queue = new ArrayDeque<BlockPos>();
        var start = BlockPos.containing(source.x, source.y - 1, source.z);
        cells.put(column(start.getX(), start.getZ()), start.getY());
        queue.add(start);
        while (!queue.isEmpty()) {
            var here = queue.poll();
            for (var side : SIDES) {
                int x = here.getX() + side.getStepX();
                int z = here.getZ() + side.getStepZ();
                if (cells.containsKey(column(x, z))
                        || distance(source, heading, new Vec3(x + 0.5, 0, z + 0.5)) > reach) {
                    continue;
                }
                var next = surface(level, x, z, here.getY() + RISE + 1);
                if (next.isPresent() && Math.abs(next.getAsInt() - here.getY()) <= RISE) {
                    cells.put(column(x, z), next.getAsInt());
                    queue.add(new BlockPos(x, next.getAsInt(), z));
                }
            }
        }
        return cells;
    }

    private static long column(int x, int z) {
        return BlockPos.asLong(x, 0, z);
    }

    /** 浪头走到 at 要走多远；不在推浪那一道里的给无穷远。 */
    private static double distance(Vec3 source, Vec3 heading, Vec3 at) {
        double x = at.x - source.x;
        double z = at.z - source.z;
        if (heading.lengthSqr() == 0) {
            return Math.hypot(x, z);
        }
        double along = x * heading.x + z * heading.z;
        double across = Math.abs(x * heading.z - z * heading.x);
        if (along < -1 || across > RiverWaveRules.HALF_WIDTH) {
            return Double.POSITIVE_INFINITY;
        }
        return Math.max(0, along);
    }

    private static void tick(MinecraftServer ticking) {
        WAVES.removeIf(wave -> {
            // 起浪的人没了、换了世界，浪就散了。
            if (!wave.caster.isAlive() || wave.caster.isRemoved() || wave.caster.level() != wave.level) {
                return true;
            }
            double before = wave.front;
            wave.front = Math.min(wave.reach, before + RiverWaveRules.SPEED);
            sweep(wave);
            spray(wave, before);
            return wave.front >= wave.reach;
        });
    }

    private static void sweep(Wave wave) {
        var area = AABB.ofSize(wave.source, 2 * wave.front + 2, 4, 2 * wave.front + 2);
        for (Entity entity : wave.level.getEntities(wave.caster, area, RiverWaves::moved)) {
            double distance = distance(wave.source, wave.heading, entity.position());
            Integer surface = wave.cells.get(column(entity.getBlockX(), entity.getBlockZ()));
            if (distance > wave.front || surface == null || !touches(entity, surface + 1)
                    || !wave.struck.add(entity.getUUID())) {
                continue;
            }
            double strength = RiverWaveRules.strength(distance, wave.reach);
            if (entity instanceof LivingEntity living) {
                stagger(wave, living, distance, strength);
            } else {
                carry(wave, entity, strength);
            }
        }
    }

    /** 浪推得动的：活人活物、小船木筏、漂着的东西。坐在船上的人跟船走，不单独算。 */
    private static boolean moved(Entity entity) {
        if (entity.isSpectator() || entity.isPassenger() || entity.noPhysics) {
            return false;
        }
        if (entity instanceof Player player && player.getAbilities().flying) {
            return false;
        }
        return entity instanceof LivingEntity || entity instanceof AbstractBoat || entity instanceof ItemEntity;
    }

    private static boolean touches(Entity entity, double waterline) {
        // 站在水里或浮在水面；潜在水底、站在桥上的不算。
        return entity.getY() <= waterline + SKIM && entity.getBoundingBox().maxY >= waterline - SKIM;
    }

    private static void stagger(Wave wave, LivingEntity target, double distance, double strength) {
        if (target instanceof Player player && wave.caster instanceof Player caster && !caster.canHarmPlayer(player)) {
            return;
        }
        if (!wave.pushing()) {
            // 圈浪：腿伤的、蹲着的坐进水里，站得稳的晃一下。
            TechniqueShoveScope.settle(wave.caster, target, TRIP, wave.scale);
            return;
        }
        drive(wave, target, strength);
        if (RiverWaveRules.topples(distance, wave.reach)) {
            long millis = Math.round(TOPPLE_MILLIS * wave.scale);
            TechniqueFabric.service().stagger(target.getUUID(), new Stagger(millis, 0.5, StaggerKind.DOWN));
        } else {
            TechniqueShoveScope.settle(wave.caster, target, TRIP, wave.scale);
        }
    }

    private static void drive(Wave wave, LivingEntity target, double strength) {
        // 远近照站位那一套（体型比、对方站得稳不稳），方向顺着浪，不撞进墙里。
        double meters = strength * TechniqueShoveScope.meters(wave.caster, target, DRIVE, wave.scale);
        double room = TechniqueWorldSteps.clearance(target, wave.heading, meters);
        if (room <= 0) {
            return;
        }
        double speed = Math.min(MAX_PUSH, RiverWaveRules.push(room, target.isInWater()));
        TechniqueWorldImpulses.apply(target, ImpulseDirection.FORWARD, wave.heading.scale(speed));
    }

    private static void carry(Wave wave, Entity floating, double strength) {
        Vec3 away = floating.position().subtract(wave.source).multiply(1, 0, 1).normalize();
        double speed = RiverWaveRules.rock(wave.scale, strength);
        if (wave.pushing()) {
            away = wave.heading;
            speed = RiverWaveRules.boat(wave.scale, strength, floating.getPassengers().size());
        }
        floating.setDeltaMovement(floating.getDeltaMovement().add(away.x * speed, LIFT * strength, away.z * speed));
        // 有人划着的船位置由他的客户端算，速度要发给他才推得动。
        floating.hurtMarked = true;
    }

    private static void spray(Wave wave, double before) {
        wave.cells.forEach((packed, surface) -> {
            double x = BlockPos.getX(packed) + 0.5;
            double z = BlockPos.getZ(packed) + 0.5;
            double distance = distance(wave.source, wave.heading, new Vec3(x, 0, z));
            if (distance <= before && before > 0 || distance > wave.front) {
                return;
            }
            Vec3 out = wave.pushing() ? wave.heading
                    : new Vec3(x - wave.source.x, 0, z - wave.source.z).normalize();
            double strength = RiverWaveRules.strength(distance, wave.reach);
            // 浪头：一排贴着水面的白沫，越远越矮。
            wave.level.sendParticles(FOAM, x, surface + 1 + 0.3 * strength, z, 9, 0.3, 0.14 * strength, 0.3, 0);
            wave.level.sendParticles(ParticleTypes.SPLASH, x, surface + 1.05, z, 5, 0.3, 0, 0.3, 0);
            // 数量填 0 时三个散布值当速度用：水花顺着浪的方向溅。竖向必须填 0，不然原版水花不认这个方向。
            for (int drop = 0; drop < 2; drop++) {
                double jitter = wave.level.getRandom().nextDouble() - 0.5;
                wave.level.sendParticles(ParticleTypes.SPLASH, x + jitter * 0.8, surface + 1.05, z - jitter * 0.8, 0,
                        out.x * SPRAY * strength, 0, out.z * SPRAY * strength, 1);
            }
        });
    }

    private static void sound(Wave wave) {
        var at = wave.source;
        var event = wave.pushing() ? SoundEvents.TRIDENT_RIPTIDE_1.value() : SoundEvents.PLAYER_SPLASH_HIGH_SPEED;
        wave.level.playSound(null, at.x, at.y, at.z, event, SoundSource.PLAYERS, 0.7F, wave.pushing() ? 0.75F : 0.9F);
    }
}
