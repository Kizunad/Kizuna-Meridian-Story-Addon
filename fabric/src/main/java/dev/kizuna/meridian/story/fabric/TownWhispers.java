package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.RumorRules;
import dev.kizuna.meridian.story.server.WhisperRules;
import dev.kizuna.meridian.story.server.WhisperRules.Cadence;
import dev.kizuna.meridian.story.server.WhisperRules.Flat;
import dev.kizuna.meridian.story.server.WhisperRules.Role;
import dev.kizuna.meridian.story.server.WhisperRules.Script;
import dev.kizuna.meridian.story.server.WhisperRules.Stance;
import dev.kizuna.playeranimation.mobs.MobIdlePoses;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * 路人窃窃私语：玩家在村子里走近时，两个离得不远的村民偶尔凑到一起咬耳朵，偷看他一眼再散开。
 * 神情按品德段走，和「江湖」窗中心那幅耳语画同一套。只是表演：不拦路、不出字、不改村民声望；
 * 有人搭话、有人挨打、玩家走远就散。动作走 PA-Mobs 的手势通道，规则和时刻在 {@link WhisperRules}。
 */
final class TownWhispers {
    /** 正在嘀咕的村民身上的记号；随实体存档，读回来发现是上次没演完的就清掉。 */
    static final String TAG = "meridian_story.whispering";
    /** PA-Mobs：指定垂手站。两人都先收回垂手站，同一刻打的手势才会同一刻起播。 */
    static final String HANDS_DOWN = "kizuna_players_animation_mobs.calm.hands_down";
    private static final String POSES = "kizuna_players_animation_mobs.";
    private static final int PERCENT = 100;
    private static final float WALK_SPEED = 0.5F;
    /** 离站位这么近就算到了，剩下的一点由 {@link #settle} 挪平。 */
    private static final double ARRIVED = 0.3;
    /** 离站位这么近改成直走：寻路只走到方格中间、半格内就算到，离点上最远约 1.35 格。 */
    private static final double DIRECT = 1.5;
    private static final int WALK_LIMIT = 160;
    /** 到位以后先站定这么久再开口：够最长的一段平和姿态收回垂手站。 */
    static final int SETTLE = 40;
    private static final float TURN = 12;
    private static final double EASE = 0.03;
    /** 玩家离得比这还远就散；离得比这还近就不说了，直接散开。 */
    private static final double LOST = 20;
    private static final double CAUGHT = 2.5;
    /** 玩家至少大致朝着那边（夹角余弦）。 */
    private static final double IN_VIEW = 0.5;
    /** 附近这么近有人挨打就散。 */
    private static final double BRAWL = 8;
    /** 打断时各退小半步。 */
    private static final double STEP_BACK = 0.12;
    private static final int BACK_TICKS = 2;
    private static final float DEGREES_PER_RADIAN = (float) (180 / Math.PI);

    enum Phase { WALKING, SETTLING, WHISPERING }

    /** 一场：谁在看、谁说谁听、站哪儿、演到哪一刻。 */
    static final class Scene {
        final UUID player;
        final ServerLevel level;
        final Villager teller;
        final Villager hearer;
        final Stance stance;
        final Script script;
        Phase phase = Phase.WALKING;
        int since;
        boolean caught;

        Scene(ServerPlayer player, Villager teller, Villager hearer, Stance stance, Script script) {
            this.player = player.getUUID();
            level = player.level();
            this.teller = teller;
            this.hearer = hearer;
            this.stance = stance;
            this.script = script;
        }

        boolean has(Entity entity) {
            return entity == teller || entity == hearer;
        }

        Villager actor(Role role) {
            return role == Role.TELL ? teller : hearer;
        }
    }

    private record StepBack(Villager villager, Vec3 push, int left) { }

    private final StoryStore store;
    private final List<Scene> scenes = new ArrayList<>();
    private final List<StepBack> backs = new ArrayList<>();
    private final Map<UUID, Long> heard = new HashMap<>();
    private final Map<UUID, Long> rested = new HashMap<>();

    TownWhispers(StoryStore store) {
        this.store = store;
    }

    void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            advance();
            if (server.getTickCount() % WhisperRules.INTERVAL == 0) {
                var random = new SplittableRandom(server.overworld().getRandom().nextLong());
                server.getPlayerList().getPlayers().forEach(player -> tick(player, random));
            }
        });
        UseEntityCallback.EVENT.register((player, level, hand, target, hit) -> {
            if (!level.isClientSide()) {
                interrupt(target);
            }
            return InteractionResult.PASS;
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) ->
                List.copyOf(scenes).stream().filter(scene -> scene.level == entity.level()
                        && scene.teller.distanceTo(entity) <= BRAWL).forEach(this::breakOff));
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Villager villager && villager.entityTags().contains(TAG)) {
                release(villager);
            }
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) ->
                List.copyOf(scenes).stream().filter(scene -> scene.has(entity)).forEach(this::end));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            List.copyOf(scenes).forEach(this::end);
            backs.clear();
            heard.clear();
            rested.clear();
        });
    }

    // ---- 起头 ----

    /** 一次检查：在村子里、江湖上记得他、冷却过了、掷中、眼前有合适的两个人，才起一场。 */
    Optional<Scene> tick(ServerPlayer player, SplittableRandom random) {
        var level = player.level();
        if (level.dimension() != Level.OVERWORLD || player.isSpectator() || !player.isAlive()
                || Faces.hidden(player) || scene(player).isPresent() || !level.isVillage(player.blockPosition())) {
            return Optional.empty();
        }
        var journey = store.read(player).map(Hearsay::known);
        if (journey.isEmpty()) {
            return Optional.empty();
        }
        var renown = RumorRules.renown(journey.get());
        long now = level.getGameTime();
        if (!renown.known() || !Cadence.of(renown.fame()).due(now, heard.getOrDefault(player.getUUID(), -1L),
                random.nextInt(PERCENT))) {
            return Optional.empty();
        }
        var scene = cast(player, WhisperRules.script(renown.band()));
        scene.ifPresent(found -> {
            heard.put(player.getUUID(), now);
            begin(found);
        });
        return scene;
    }

    /** 眼前挑两个人：离玩家近的先当说的人，身边最近的、右手边那一格站得下的当听的人。 */
    private Optional<Scene> cast(ServerPlayer player, Script script) {
        var level = player.level();
        var idle = level.getEntitiesOfClass(Villager.class,
                player.getBoundingBox().inflate(WhisperRules.FAR + WhisperRules.PARTNER), this::free);
        idle.sort(Comparator.comparingDouble(villager -> villager.distanceToSqr(player)));
        for (var teller : idle) {
            double distance = teller.distanceTo(player);
            if (distance < WhisperRules.NEAR || distance > WhisperRules.FAR || !seen(player, teller)) {
                continue;
            }
            var stance = WhisperRules.stance(flat(player.position()), flat(teller.position()));
            var spot = BlockPos.containing(stance.hearer().x(), teller.getY(), stance.hearer().z());
            if (!FateSites.standable(level, spot)) {
                continue;
            }
            var hearer = idle.stream().filter(other -> other != teller
                            && other.distanceTo(teller) <= WhisperRules.PARTNER
                            && Math.abs(other.getY() - teller.getY()) < 1)
                    .min(Comparator.comparingDouble(other -> other.distanceToSqr(teller)));
            if (hearer.isPresent()) {
                return Optional.of(new Scene(player, teller, hearer.get(), stance, script));
            }
        }
        return Optional.empty();
    }

    /** 闲着的寻常村民：大人、醒着、没在买卖、没受惊，也不是剧情里的人（身上带剧情或姿态记号的都不动）。 */
    private boolean free(Villager villager) {
        if (!villager.isAlive() || villager.isBaby() || villager.isSleeping() || villager.isNoAi()
                || villager.isPassenger() || villager.isInWater() || !villager.onGround()
                || villager.getTradingPlayer() != null || alarmed(villager)) {
            return false;
        }
        long now = villager.level().getGameTime();
        Long last = rested.get(villager.getUUID());
        if (last != null && now - last < WhisperRules.VILLAGER_REST) {
            return false;
        }
        return villager.entityTags().stream().noneMatch(tag -> tag.contains("meridian")
                || tag.startsWith(POSES) && !tag.equals(StoryPoses.PLAYER_SKELETON));
    }

    private static boolean alarmed(Villager villager) {
        var brain = villager.getBrain();
        return villager.hurtTime > 0 || brain.isActive(Activity.PANIC) || brain.isActive(Activity.HIDE)
                || brain.isActive(Activity.RAID) || brain.isActive(Activity.PRE_RAID);
    }

    private static boolean seen(ServerPlayer player, Villager villager) {
        var toward = villager.getEyePosition().subtract(player.getEyePosition()).normalize();
        return toward.dot(player.getViewVector(1)) >= IN_VIEW && player.hasLineOfSight(villager);
    }

    private void begin(Scene scene) {
        scenes.add(scene);
        long now = scene.level.getGameTime();
        for (var villager : List.of(scene.teller, scene.hearer)) {
            villager.addTag(TAG);
            villager.addTag(HANDS_DOWN);
            rested.put(villager.getUUID(), now);
        }
    }

    // ---- 演 ----

    void advance() {
        for (var back : List.copyOf(backs)) {
            backs.remove(back);
            // 被搭话留住的人停着 AI，推不动，也不该推：速度会留在身上。
            if (back.villager.isAlive() && !back.villager.isRemoved() && !back.villager.isNoAi()) {
                back.villager.setDeltaMovement(back.push.x, back.villager.getDeltaMovement().y, back.push.z);
                if (back.left > 1) {
                    backs.add(new StepBack(back.villager, back.push, back.left - 1));
                }
            }
        }
        for (var scene : List.copyOf(scenes)) {
            step(scene);
        }
    }

    private void step(Scene scene) {
        var player = scene.level.getServer().getPlayerList().getPlayer(scene.player);
        if (player == null || player.level() != scene.level || !player.isAlive()
                || player.distanceTo(scene.teller) > LOST || !ready(scene.teller) || !ready(scene.hearer)) {
            breakOff(scene);
            return;
        }
        hold(scene.teller);
        switch (scene.phase) {
            case WALKING -> walk(scene);
            case SETTLING -> {
                hold(scene.hearer);
                settle(scene);
                if (scene.since >= SETTLE) {
                    enter(scene, Phase.WHISPERING);
                    cue(scene);
                    return;
                }
            }
            case WHISPERING -> {
                hold(scene.hearer);
                whisper(scene, player);
                return;
            }
        }
        scene.since++;
    }

    private static boolean ready(Villager villager) {
        return villager.isAlive() && !villager.isRemoved() && !villager.isSleeping() && !villager.isPassenger()
                && villager.getTradingPlayer() == null && !alarmed(villager);
    }

    /** 听的人走过去：远的走寻路，到跟前改成直走到点上；走不到就作罢。 */
    private void walk(Scene scene) {
        var spot = scene.stance.hearer();
        var hearer = scene.hearer;
        double left = Math.hypot(spot.x() - hearer.getX(), spot.z() - hearer.getZ());
        turn(scene.teller, scene.stance.tellerFacing());
        if (left <= ARRIVED) {
            hold(hearer);
            enter(scene, Phase.SETTLING);
            return;
        }
        if (scene.since >= WALK_LIMIT) {
            breakOff(scene);
            return;
        }
        forget(hearer);
        if (left > DIRECT) {
            if (hearer.getNavigation().isDone()) {
                // 按坐标寻路走到隔壁一格就算到了；这里要走进那一格。
                var block = BlockPos.containing(spot.x(), scene.teller.getY(), spot.z());
                hearer.getNavigation().moveTo(hearer.getNavigation().createPath(block, 0), WALK_SPEED);
            }
        } else {
            hearer.getNavigation().stop();
            hearer.getMoveControl().setWantedPosition(spot.x(), scene.teller.getY(), spot.z(), WALK_SPEED);
        }
    }

    /** 站定：把最后那一点点距离挪平，两人慢慢转到位。 */
    private static void settle(Scene scene) {
        var spot = scene.stance.hearer();
        var hearer = scene.hearer;
        double dx = Mth.clamp(spot.x() - hearer.getX(), -EASE, EASE);
        double dz = Mth.clamp(spot.z() - hearer.getZ(), -EASE, EASE);
        if (dx != 0 || dz != 0) {
            hearer.setPos(hearer.getX() + dx, hearer.getY(), hearer.getZ() + dz);
        }
        turn(scene.teller, scene.stance.tellerFacing());
        turn(hearer, scene.stance.hearerFacing());
    }

    private void whisper(Scene scene, ServerPlayer player) {
        scene.since++;
        turn(scene.teller, scene.stance.tellerFacing());
        turn(scene.hearer, scene.stance.hearerFacing());
        if (!scene.caught && scene.since < scene.script.partAt()
                && Math.min(player.distanceTo(scene.teller), player.distanceTo(scene.hearer)) < CAUGHT) {
            // 人都走到跟前了：不再偷看，手上这一段做完就散开。
            scene.caught = true;
        }
        if (scene.caught && scene.since < scene.script.partAt() && between(scene)) {
            scene.since = scene.script.partAt();
        }
        cue(scene);
        if (scene.since >= scene.script.length()) {
            end(scene);
        }
    }

    /** 此刻正好有人要开始偷看：这是能插进来散开、又不截断动作的空当。 */
    private static boolean between(Scene scene) {
        return scene.script.cues().stream().filter(cue -> cue.at() > 0).mapToInt(WhisperRules.Cue::at).min()
                .orElse(0) == scene.since;
    }

    private static void cue(Scene scene) {
        scene.script.cues().stream().filter(cue -> cue.at() == scene.since)
                .forEach(cue -> StoryPoses.gesture(scene.actor(cue.role()), cue.gesture()));
    }

    private static void enter(Scene scene, Phase phase) {
        scene.phase = phase;
        scene.since = 0;
    }

    /** 站住：把村民自己想去的地方、想看的东西都清掉。不关 AI，中途存档、卸载也不会留下不会动的人。 */
    private static void hold(Villager villager) {
        villager.getNavigation().stop();
        villager.getMoveControl().setWait();
        forget(villager);
    }

    private static void forget(Villager villager) {
        villager.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        villager.getBrain().eraseMemory(MemoryModuleType.LOOK_TARGET);
        villager.getBrain().eraseMemory(MemoryModuleType.INTERACTION_TARGET);
    }

    private static void turn(Villager villager, Flat facing) {
        float wanted = (float) (Math.atan2(facing.z(), facing.x()) * DEGREES_PER_RADIAN) - 90;
        float yaw = Mth.approachDegrees(villager.getYRot(), wanted, TURN);
        villager.setYRot(yaw);
        villager.setYBodyRot(yaw);
        villager.setYHeadRot(yaw);
        villager.setXRot(0);
    }

    // ---- 散 ----

    /** 搭话的是正在嘀咕的人：立刻散开，搭话照常进行。 */
    void interrupt(Entity target) {
        List.copyOf(scenes).stream().filter(scene -> scene.has(target)).forEach(this::breakOff);
    }

    /**
     * 中途散开：手上的动作当场停下，各退小半步；还没开口的不用退。动作要在这里就停，不能靠退那一步：搭话排在后面接手，
     * 当刻就停了那人的 AI、把他转向玩家，手势不停的话脸会一直锁在同伴那边，问候也要等咬完耳朵才做。
     */
    private void breakOff(Scene scene) {
        if (!scenes.contains(scene)) {
            return;
        }
        if (scene.phase == Phase.WHISPERING) {
            MobIdlePoses.cut(scene.teller);
            MobIdlePoses.cut(scene.hearer);
            var apart = scene.hearer.position().subtract(scene.teller.position()).multiply(1, 0, 1).normalize()
                    .scale(STEP_BACK);
            backs.add(new StepBack(scene.teller, apart.reverse(), BACK_TICKS));
            backs.add(new StepBack(scene.hearer, apart, BACK_TICKS));
        }
        end(scene);
    }

    private void end(Scene scene) {
        if (scenes.remove(scene)) {
            release(scene.teller);
            release(scene.hearer);
        }
    }

    private static void release(Villager villager) {
        villager.removeTag(TAG);
        villager.removeTag(HANDS_DOWN);
    }

    Optional<Scene> scene(ServerPlayer player) {
        return scenes.stream().filter(scene -> scene.player.equals(player.getUUID())).findFirst();
    }

    /** 验收用：清掉某人和这两个村民的冷却。 */
    void forget(ServerPlayer player, Villager... villagers) {
        heard.remove(player.getUUID());
        for (var villager : villagers) {
            rested.remove(villager.getUUID());
        }
    }

    private static Flat flat(Vec3 position) {
        return new Flat(position.x, position.z);
    }
}
