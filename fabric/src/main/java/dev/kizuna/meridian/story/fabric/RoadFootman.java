package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.server.StoryLine.Place;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.Level;

final class RoadFootman {
    private static final int CAMP_RADIUS = 12;
    private static final int SEARCH = 4;
    private static final String GUEST = "meridian_story.road_footman";

    private RoadFootman() { }

    private static final Map<UUID, Villager> guests = new HashMap<>();
    private static final Set<Villager> reloaded = new HashSet<>();
    // 脚夫在这一章、这一程被打死就不再补人；换了章或离开营地（没有落脚目标）后再来。
    private static final Map<UUID, String> fallen = new HashMap<>();
    // 请了还没露面的这一趟（玩家 → 来访编号）。每秒再请都用同一个编号，「等了多久」才接得上，
    // 等满 HumanoidVisitors.ENTER_HOLD 才会放宽范围找走来的地方；人来了、或这一趟不请了就放掉。
    private static final Map<UUID, UUID> calls = new HashMap<>();

    static void register() {
        // 存档中的旧演员可能随远处区块稍后回来。加载回调结束后再让失约的演员退场。
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Villager guest && guest.entityTags().contains(GUEST)) {
                reloaded.add(guest);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var guest : reloaded) {
                if (!guest.isRemoved() && !guests.containsValue(guest)) {
                    guest.discard();
                }
            }
            reloaded.clear();
        });
        // 吓跑回来的脚夫重新坐下烤火。
        HumanoidReactions.CHANGED.register((mob, phase, attacker) -> {
            if (phase == HumanoidReactions.Phase.FLEEING && mob.entityTags().contains(GUEST)) {
                mob.removeTag(SEATED);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            guests.clear();
            reloaded.clear();
            fallen.clear();
            calls.clear();
        });
    }

    static Villager visitor(ServerPlayer player) {
        var guest = guests.get(player.getUUID());
        if (guest == null || guest.isRemoved()) {
            return null;
        }
        return guest;
    }

    /** 这一章这一程被打死时记下的章名，没记为 null。 */
    static String fallen(ServerPlayer player) {
        return fallen.get(player.getUUID());
    }

    static void leave(ServerPlayer player) {
        calls.remove(player.getUUID());
        var guest = guests.remove(player.getUUID());
        if (guest != null && !guest.isRemoved()) {
            // 有人看得见时走远再消失，不当面不见（用户 12-15）。
            HumanoidVisitors.depart(player.level(), guest.getUUID());
        }
    }

    /** 到了火边、已坐下烤火的脚夫带这个标签。 */
    private static final String SEATED = "meridian_story.footman_seated";

    static void tick(ServerPlayer player, StoryStore.View view) {
        // 若上次换道后断线，按章节和原场号继续撤队。
        var state = view.progress().getLinesMap().get(LoneStarRoad.LINE);
        if (state == null) {
            return;
        }
        String chapter = state.getChapter();
        long diverted = view.progress().getRoad().getDivertedRequest();
        if (diverted > 0 && pursuit(view) && view.crisis().getPending().getRoadRequest() == diverted) {
            CrisisEncounters.leaveRoad(player, diverted);
            return;
        }
        var kept = guests.get(player.getUUID());
        // 一倒下就记上：死亡动画那 20 刻里若被换位收走，移除原因就成了 DISCARDED，认不出是被打死的。
        if (kept != null && (kept.isDeadOrDying() || kept.getRemovalReason() == Entity.RemovalReason.KILLED)) {
            guests.remove(player.getUUID());
            fallen.put(player.getUUID(), chapter);
        }
        var guest = visitor(player);
        if (guest != null && HumanoidVisitors.withdrawing(guest)) {
            // 走不到、或吓跑以后正在走远的：让他自己走掉，下一程另请。
            guests.remove(player.getUUID());
            guest = null;
        }
        BlockPos target = target(player, view, chapter);
        if (target == null || !state.getEnding().isEmpty() || !chapter.equals(fallen.get(player.getUUID()))) {
            fallen.remove(player.getUUID());
        }
        if (target == null || !state.getEnding().isEmpty()) {
            calls.remove(player.getUUID());
            if (guest != null) {
                leave(player);
            }
            return;
        }
        if (guest != null && (!HumanoidVisitors.ready(guest) || HumanoidReactions.busy(guest))) {
            // 还在走来的路上，或挨了打正在跑、在躲、在往回走：由他去。
            return;
        }
        if (guest != null && guest.blockPosition().closerThan(target, CAMP_RADIUS)
                || fallen.containsKey(player.getUUID())) {
            if (guest != null) {
                sit(player.level(), guest, target, player);
            }
            return;
        }
        if (guest != null) {
            leave(player);
        }
        arrive(player, view, target);
    }

    private static void arrive(ServerPlayer player, StoryStore.View view, BlockPos target) {
        var level = player.level();
        var feet = BlockPos.findClosestMatch(target, SEARCH, SEARCH,
                pos -> level.isLoaded(pos) && level.getBlockState(pos.below()).isSolid()
                        && !level.getBlockState(pos.below()).is(BlockTags.CAMPFIRES)
                        && level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir());
        // 从玩家看不见的地方走到营火边（落脚处没人看得见就当场在）。
        var visit = calls.computeIfAbsent(player.getUUID(), ignored -> UUID.randomUUID());
        feet.flatMap(pos -> HumanoidVisitors.enter(player, visit,
                Component.translatable("story.meridian_story.road.footman"), pos)).ifPresent(actor -> {
            actor.addTag(GUEST);
            StorySkins.dress(actor, "road_footman");
            // 不会武的脚夫挨打就跑，躲一阵（两分钟）再回火边。
            StoryReactions.assign(actor, StoryReactions.SHY, LoneStarRoad.LINE, feet.get());
            if (HumanoidVisitors.ready(actor)) {
                sit(level, actor, target, player);
            }
            guests.put(player.getUUID(), actor);
            // 下一趟（走不到、被打死、换了程）来的是另一个人，另起编号。
            calls.remove(player.getUUID());
            if (pursuit(view)) {
                // 走到跟前再开口引路，不隔着老远说话。
                StoryEntrances.whenReady(actor, mob -> {
                    if (player.isAlive() && !player.isRemoved()) {
                        HumanoidSpeech.SPOKE.invoker().spoke(mob, player,
                                Component.translatable("story.meridian_story.road.guide"));
                    }
                });
            }
        });
    }

    /** 借宿的脚夫到了营火边就坐下烤火，让开烟柱，气泡不被挡；追兵到时那一程在路上引路，站着。 */
    private static void sit(net.minecraft.server.level.ServerLevel level, Villager actor, BlockPos target,
                            ServerPlayer player) {
        if (actor.entityTags().contains(SEATED) || !level.getBlockState(target).is(BlockTags.CAMPFIRES)) {
            return;
        }
        actor.addTag(SEATED);
        StoryPoses.seat(level, actor, target, StoryPoses.clearSeat(level, actor, target, player.position()),
                StoryPoses.CAMPFIRE);
    }

    private static BlockPos target(ServerPlayer player, StoryStore.View view, String chapter) {
        var road = view.progress().getRoad();
        if (chapter.startsWith("night_") && pursuit(view)) {
            return player.blockPosition().relative(player.getDirection(), SEARCH);
        }
        if (!chapter.equals("walk") && road.hasCamp()) {
            var camp = BlockPos.of(road.getCamp());
            if (player.blockPosition().closerThan(camp, CAMP_RADIUS)
                    && player.level().getBlockState(camp).is(BlockTags.CAMPFIRES)) {
                return camp;
            }
        }
        return null;
    }

    private static boolean pursuit(StoryStore.View view) {
        var pending = view.crisis().getPending();
        return pending.getRoadRequest() > 0 && pending.getArrived() && pending.getParty().equals(LoneStarRoad.PURSUIT);
    }

    static boolean recipient(ServerPlayer player, StoryStore.View view, LivingEntity actor, Place place) {
        // 点击时再核对同一玩家、角色、营地或正在到场的那拨追兵。
        if (player.level().dimension() != Level.OVERWORLD || actor != visitor(player)) {
            return false;
        }
        if (place == Place.ROAD_GUIDE) {
            return pursuit(view);
        }
        var camp = target(player, view, "lodge");
        return camp != null && actor.blockPosition().closerThan(camp, CAMP_RADIUS);
    }
}
