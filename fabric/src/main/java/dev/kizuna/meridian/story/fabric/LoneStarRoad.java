package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.server.CrisisHeat;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadTravel;
import dev.kizuna.meridian.story.server.StoryLine;
import dev.kizuna.meridian.story.server.StoryProgress;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.phys.Vec3;

final class LoneStarRoad {
    static final String LINE = "meridian_story:lone_star";
    static final String SCOUT = "meridian_story:road_scout";
    static final String PURSUIT = "meridian_story:road_pursuit";
    static final int SECOND = 20;
    static final int DRAW = 6 * 60 * SECOND;
    /** 两场路遇之间隔多久；规则本身在生人仓 {@link CrisisHeat#roadQuiet}，这里给测试拨钟用。 */
    static final long REST = CrisisHeat.ROAD_REST_TICKS;
    private static final int RADIUS = 64;
    private static final int TILE = 16;
    private static final int TILE_LIMIT = 4 * SECOND;
    private static final int MEMORY = 512;
    private static final int MAX_STEP = 12;
    static final int CM = 100;
    private static final int ROUNDING_CM = 2;
    private static final int CHANCE = 40;
    private static final int PERCENT = 100;
    private static final long DRAW_SALT = 0x9E3779B97F4A7C15L;
    private static final long FOOTMAN_SALT = ~DRAW_SALT;
    /** 路遇能不能来：开局在线满 10 分钟，之后离上一场（路遇或来犯）满两日。 */
    static boolean quiet(StoryStore.View view, long now) {
        return CrisisHeat.roadQuiet(now, view.crisis().getRoadSettledAt(), view.crisis().getSettledAt());
    }

    /** 蹲在篝火旁多久算坐下烤火。 */
    static final int SIT = 3 * SECOND;
    /** 篝火离脚下几格之内算「在火旁」，上下各一格。 */
    private static final int FIRESIDE = 2;
    private static final int FIRESIDE_HEIGHT = 1;
    private final Map<UUID, Step> previous = new HashMap<>();
    private final Map<UUID, Sitting> sitting = new HashMap<>();
    private final StoryStore store;

    LoneStarRoad(StoryStore store) {
        this.store = store;
    }

    private record Sitting(BlockPos fire, long since) { }

    /** 本人亲手放下的篝火认作宿地。右键篝火不认，留给原版烤东西。 */
    void placed(ServerPlayer player, BlockPos pos) {
        if (campable(player)) {
            camp(player, pos);
        }
    }

    /**
     * 在点着的篝火旁蹲着（潜行）满三秒算坐下烤火，认下这一堆。营地、村子里现成的、别人放的都算。
     * 每秒看一次：起身、走开或换了一堆火就从头算。
     */
    void fireside(ServerPlayer player) {
        Optional<BlockPos> fire = Optional.empty();
        if (campable(player) && player.isShiftKeyDown()) {
            fire = BlockPos.findClosestMatch(player.blockPosition(), FIRESIDE, FIRESIDE_HEIGHT,
                    pos -> CampfireBlock.isLitCampfire(player.level().getBlockState(pos)));
        }
        if (fire.isEmpty()) {
            sitting.remove(player.getUUID());
            return;
        }
        long now = player.level().getGameTime();
        var seat = sitting.get(player.getUUID());
        if (seat == null || !seat.fire().equals(fire.get())) {
            sitting.put(player.getUUID(), new Sitting(fire.get().immutable(), now));
        } else if (now - seat.since() >= SIT) {
            camp(player, seat.fire());
        }
    }

    private static boolean campable(ServerPlayer player) {
        // 宿地只在主世界认；创造、旁观不认。
        return player.level().dimension() == Level.OVERWORLD && player.isAlive()
                && !player.isCreative() && !player.isSpectator();
    }

    private void camp(ServerPlayer player, BlockPos pos) {
        // 同一堆火再认一次进度不变，不报；只有宿地真的换了一处才说一句。
        boolean changed = store.change(player, view -> {
            var camp = view.progress().getRoad().toBuilder().setCamp(pos.asLong()).build();
            return view.progress().toBuilder().setRoad(camp).build();
        });
        if (changed) {
            StoryChat.narrate(player, "story.meridian_story.road.camp");
        }
    }

    void leave(ServerPlayer player) {
        previous.remove(player.getUUID());
        sitting.remove(player.getUUID());
        RoadFootman.leave(player);
    }

    record Step(Vec3 feet, long cm, long tick) {
        static Step sample(ServerPlayer player) {
            var stats = player.getStats();
            long cm = (long) stats.getValue(Stats.CUSTOM.get(Stats.WALK_ONE_CM))
                    + stats.getValue(Stats.CUSTOM.get(Stats.SPRINT_ONE_CM))
                    + stats.getValue(Stats.CUSTOM.get(Stats.CROUCH_ONE_CM));
            return new Step(player.position(), cm, player.level().getGameTime());
        }

        boolean followed(Step old) {
            if (old == null || tick - old.tick != SECOND) {
                return false;
            }
            double distance = feet.subtract(old.feet).horizontalDistance();
            long walked = cm - old.cm;
            return distance >= 1 && distance <= MAX_STEP && walked >= distance * CM - ROUNDING_CM;
        }
    }

    void tick(ServerPlayer player, StoryStore.View view, StoryLine footman) {
        // 重登、换维或乘骑后第一点只作基线，避免把位置跳变算成行路。
        if (player.level().dimension() != Level.OVERWORLD
                || !player.isAlive() || player.isSpectator()) {
            if (previous.containsKey(player.getUUID()) || view.progress().hasRoad()) {
                leave(player);
            }
            return;
        }
        fireside(player);
        RoadFootman.tick(player, view);
        var road = view.progress().getRoad();
        if (player.isCreative() || !player.onGround() || player.isPassenger() || player.isInWater()
                || player.getAbilities().flying || CrisisSlot.occupied(view.crisis()) || !quiet(view, view.facts().ticks())
                || !outside(player, road)) {
            previous.remove(player.getUUID());
            return;
        }
        var step = Step.sample(player);
        var old = previous.put(player.getUUID(), step);
        if (step.followed(old)) {
            long tile = BlockPos.asLong(Math.floorDiv(player.getBlockX(), TILE), 0,
                    Math.floorDiv(player.getBlockZ(), TILE));
            boolean lone = StoryOrigins.roadTrouble(view.facts().origin());
            var progress = view.progress();
            var state = progress.getLinesMap().get(LINE);
            boolean legacy = lone && state != null && !progress.hasFootmanRoad() && road.getWaiting();
            String party = party(player, view);
            if (footman != null && (state == null || state.getEnding().isEmpty()
                    && (state.getChapter().equals("walk") || party.equals(PURSUIT)))) {
                Track track = legacy ? Track.LEGACY : Track.FOOTMAN;
                if (draw(player, view, tile, new Request(track, party, footman))) {
                    return;
                }
            }
            if (lone) {
                draw(player, view, tile, new Request(Track.FATE, FateRoad.party(view), footman));
            }
        }
    }

    static boolean outside(ServerPlayer player, RoadTravel road) {
        var level = player.level();
        var spawn = level.getRespawnData();
        var feet = player.blockPosition();
        if (spawn.dimension() == level.dimension() && near(feet, spawn.pos())) {
            return false;
        }
        var bed = player.getRespawnConfig();
        if (bed != null && bed.respawnData().dimension() == level.dimension() && near(feet, bed.respawnData().pos())) {
            return false;
        }
        if (!road.hasCamp()) {
            return true;
        }
        var camp = BlockPos.of(road.getCamp());
        return !near(feet, camp) || !level.getBlockState(camp).is(BlockTags.CAMPFIRES);
    }

    private static boolean near(BlockPos a, BlockPos b) {
        double dx = (double) a.getX() - b.getX();
        double dz = (double) a.getZ() - b.getZ();
        return dx * dx + dz * dz <= RADIUS * RADIUS;
    }

    enum Track { FOOTMAN, LEGACY, FATE }

    private record Request(Track track, String party, StoryLine footman) { }

    private boolean draw(ServerPlayer player, StoryStore.View view, long tile, Request request) {
        Track track = request.track();
        var before = view.progress().getRoad();
        if (track == Track.FOOTMAN) {
            before = view.progress().getFootmanRoad();
        }
        long last = Math.max(view.crisis().getRoadSettledAt(), view.crisis().getSettledAt());
        var base = before;
        if (last != before.getLastSettlement()) {
            base = before.toBuilder()
                    .setLastSettlement(last)
                    .clearWalkingTicks()
                    .clearCurrentSegment()
                    .clearSegmentTicks()
                    .build();
        }
        var advanced = credit(base, tile);
        if (!advanced.getWaiting() && advanced.getWalkingTicks() == base.getWalkingTicks()) {
            save(player, before, advanced, track);
            return false;
        }
        RoadTravel next;
        if (!before.getWaiting() && advanced.getWalkingTicks() >= DRAW) {
            // 通用路上事件也会占用轻场签号，新签总排在两边已用过的号之后。
            long draw = Math.max(before.getDraws(), view.crisis().getRoadRequest()) + 1;
            next = advanced.toBuilder()
                    .setDraws(draw)
                    .setWaiting(selected(player, draw, track, view))
                    .clearWalkingTicks()
                    .build();
        } else {
            next = advanced;
        }
        if (!before.equals(next) && !save(player, before, next, track) || !next.getWaiting()) {
            return false;
        }
        long ticket = Math.incrementExact(view.crisis().getRoadRequest());
        if (track == Track.LEGACY) {
            ticket = next.getDraws();
            if (ticket <= view.crisis().getRoadRequest()) {
                var consumed = next.toBuilder().clearWaiting().build();
                save(player, next, consumed, track);
                return true;
            }
        }
        if (!CrisisEncounters.requestRoad(player, request.party(), ticket)) {
            return true;
        }
        if (track != Track.FATE && !view.progress().containsLines(LINE)) {
            store.change(player, current -> {
                var state = StoryProgress.begin(request.footman().first(), current.facts().ticks());
                return current.progress().toBuilder().putLines(LINE, state).build();
            });
        }
        if (request.party().equals(FateRoad.HIRED)) {
            var pending = CrisisEncounters.current(player).orElseThrow().getPending();
            store.change(player, current -> {
                var progress = current.progress();
                var fate = progress.getFate().toBuilder()
                        .setHired(pending.getLeader())
                        .setRequest(pending.getRoadRequest())
                        .build();
                return progress.toBuilder().setFate(fate).build();
            });
        }
        var accepted = next.toBuilder().clearWaiting().clearWalkingTicks().build();
        save(player, next, accepted, track);
        return true;
    }

    static boolean selected(ServerPlayer player, long draw, Track track, StoryStore.View view) {
        int chance = CHANCE;
        if (track == Track.FATE) {
            chance = FateRoad.chance(view);
        }
        var id = player.getUUID();
        long seed = player.level().getSeed() ^ id.getMostSignificantBits() ^ id.getLeastSignificantBits();
        long salt = track == Track.FOOTMAN ? FOOTMAN_SALT : DRAW_SALT;
        return RandomSource.create(seed + draw * salt).nextInt(PERCENT) < chance;
    }

    static RoadTravel credit(RoadTravel road, long tile) {
        // 一个新网格只记首次连续穿行的脚程。再进同格不续算。
        var next = road.toBuilder();
        int used;
        if (road.hasCurrentSegment() && road.getCurrentSegment() == tile) {
            used = road.getSegmentTicks();
        } else {
            if (road.getSegmentsList().contains(tile)) {
                return next.clearCurrentSegment().clearSegmentTicks().build();
            }
            if (road.getSegmentsCount() >= MEMORY) {
                var history = road.getSegmentsList();
                next.clearSegments();
                next.addAllSegments(history.subList(1, history.size()));
            }
            next.addSegments(tile);
            next.setCurrentSegment(tile);
            used = 0;
        }
        if (used >= TILE_LIMIT) {
            return road;
        }
        return next.setSegmentTicks(used + SECOND)
                .setWalkingTicks(road.getWalkingTicks() + SECOND)
                .build();
    }

    private boolean save(ServerPlayer player, RoadTravel before, RoadTravel next, Track track) {
        return store.change(player, view -> {
            var progress = view.progress();
            if (track == Track.FOOTMAN) {
                if (!progress.getFootmanRoad().equals(before)) {
                    return progress;
                }
                return progress.toBuilder().setFootmanRoad(next).build();
            }
            if (!progress.getRoad().equals(before)) {
                return progress;
            }
            return progress.toBuilder().setRoad(next).build();
        });
    }

    static String party(ServerPlayer player, StoryStore.View view) {
        var state = view.progress().getLinesMap().get(LINE);
        if (state == null || !state.getEnding().isEmpty() || view.facts().opened() == 0) {
            return SCOUT;
        }
        String proof = switch (state.getChapter()) {
            case "night_escort" -> "escort_stub";
            case "night_solo" -> "road_token";
            default -> "";
        };
        var claim = state.getClaimsMap().get(proof);
        if (claim != null && !claim.getSpent()
                && new StoryLetters(player.getStringUUID(), LINE, proof, claim).carried(player) > 0) {
            return PURSUIT;
        }
        return SCOUT;
    }
}
