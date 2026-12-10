package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.CrisisArrival;
import dev.kizuna.meridian.humanoid.server.CrisisRules;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadTravel;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.phys.Vec3;

/**
 * 场合「夜里的篝火」（{@link StoryCast#NIGHT_CAMPFIRE}）：玩家夜里在野外认下的宿地（亲手放的篝火、或蹲在火边三秒认下的）旁边
 * 待满半分钟，每夜抽一次签：登记了这一场合的来客按各自几率、间隔天数挑一位，从火光外暗处走来，在火的另一面坐下说一句，
 * 玩家搭话（对他按使用键）每次一句，玩家走远或火灭了他道别走开，天亮前不见；附近来了敌对的东西或有人动手，他先溜。
 *
 * <p>剧情事件优先：孤星线的借宿脚夫在场、或正有来袭的人时不抽。见面次数记在玩家身上（存档、死后保留），按次数换台词分组。
 */
final class NightCampfire {
    private static final int SECOND = 20;
    /** 在火边待满这么久才抽签（按每秒一次的剧情心跳计）。 */
    static final int SETTLE = 30;
    /** 离宿地火堆几格以内算「在火边」。 */
    private static final int FIRESIDE = 3;
    /** 玩家离火超过这么远，来客道别走开。 */
    private static final int AWAY = 16;
    /** 道别的话这么远以内才说给他听。 */
    private static final int HEARING = 32;
    /** 来客从火光外多远的暗处走来。 */
    private static final int APPROACH_MIN = 9;
    private static final int APPROACH_MAX = 14;
    private static final int ANGLES = 16;
    /** 走来走去的时限，超时直接坐下或直接退场。 */
    private static final int WALK_LIMIT = 15;
    private static final double ARRIVED = 1.8;
    private static final float WALK_SPEED = 0.6F;
    private static final float FLEE_SPEED = 1.0F;
    /** 这么近以内有敌对的东西就溜。 */
    private static final int DANGER = 10;
    private static final long DAY = CrisisRules.DAY_TICKS;
    private static final long DRAW_SALT = 0x2545F4914F6CDD1DL;
    /** 篝火来客的实体标签（群演、绑定的角色不打）。 */
    static final String GUEST = "meridian_story.night_guest";

    /** 头一回见面站着打量、玩家走开时坐着送客、见势不对起身后猫腰溜：等手势做完再走下一步（秒，比剪辑略长）。 */
    private static final int SIZE_UP_WAIT = 3;
    private static final int WAVE_WAIT = 2;
    private static final int SLINK_WAIT = 3;
    /** 坐着隔多久随机做一次闲时手势（秒）。 */
    private static final int IDLE_GESTURE_MIN = 18;
    private static final int IDLE_GESTURE_SPREAD = 20;

    enum Phase { WALKING_IN, SIZING_UP, SEATED, WAVING, SLINKING, LEAVING }

    /** 一次来访：谁、哪处场合、第几组台词、火在哪、走到哪一步、说过几句。 */
    static final class Visit {
        final ServerPlayer player;
        final StoryCast.WalkOn walkOn;
        final StoryCast.Occasion occasion;
        final int number;
        final Mob actor;
        final BlockPos fire;
        final BlockPos exit;
        Phase phase = Phase.WALKING_IN;
        int since;
        int talked;
        int nextIdle;
        int lastIdle = -1;

        Visit(ServerPlayer player, StoryCast.WalkOn walkOn, StoryCast.Occasion occasion, int number, Mob actor,
              BlockPos fire, BlockPos exit) {
            this.player = player;
            this.walkOn = walkOn;
            this.occasion = occasion;
            this.number = number;
            this.actor = actor;
            this.fire = fire;
            this.exit = exit;
        }

        int group() {
            return occasion.group(number);
        }
    }

    /** 见过几次、上回是哪一夜。 */
    record Seen(int count, long night) {
        static final Codec<Seen> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("count").forGetter(Seen::count),
                Codec.LONG.fieldOf("night").forGetter(Seen::night)).apply(instance, Seen::new));
    }

    /** 玩家身上记的来客见面次数：来客 ID → 见过几次、上回哪一夜。存档，死后保留。 */
    static final AttachmentType<Map<String, Seen>> SEEN = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(StorySkins.NAMESPACE, "walk_on_seen"),
            builder -> builder.persistent(Codec.unboundedMap(Codec.STRING, Seen.CODEC)).copyOnDeath());

    private static final Map<UUID, Visit> visits = new HashMap<>();
    private static final Map<UUID, Integer> settled = new HashMap<>();
    /** 这一夜已经抽过签的玩家：玩家 → 第几夜。 */
    private static final Map<UUID, Long> drawn = new HashMap<>();
    private static final Set<Mob> reloaded = new HashSet<>();
    /** 测试用：这些玩家眼里一直是夜里（不去改全服时辰，免得和别的测试互相拨表）。 */
    static final Set<UUID> NIGHT_FOR_TESTS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private NightCampfire() { }

    static void register() {
        if (SEEN == null) {
            throw new IllegalStateException("来客见面记录没有登记");
        }
        // 存档里留下的来客（上回关服时还在火边的）随区块回来时一律退场，下一夜重新抽。
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Mob mob && mob.entityTags().contains(GUEST)) {
                reloaded.add(mob);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            // 来访一经开始就自己按秒往下走（走来、坐下、走开），不等剧情进度的心跳，换了谁的火也一样。
            if (server.getTickCount() % SECOND == 0) {
                for (var visit : java.util.List.copyOf(visits.values())) {
                    follow(visit.player, visit);
                }
            }
            for (var mob : reloaded) {
                if (!mob.isRemoved() && visits.values().stream().noneMatch(v -> v.actor == mob)) {
                    mob.discard();
                }
            }
            reloaded.clear();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            visits.clear();
            settled.clear();
            drawn.clear();
            reloaded.clear();
        });
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (!(entity instanceof Mob mob) || !mob.entityTags().contains(GUEST)) {
                return InteractionResult.PASS;
            }
            // 来客身子是村民：一律接住，免得弹出交易界面。只有这位玩家的来客、坐定以后才答话。
            if (player instanceof ServerPlayer owner && hand == InteractionHand.MAIN_HAND) {
                var visit = visits.get(owner.getUUID());
                if (visit != null && visit.actor == mob) {
                    talk(owner, visit);
                }
            }
            return InteractionResult.SUCCESS;
        });
    }

    static Optional<Mob> visitor(ServerPlayer player) {
        var visit = visits.get(player.getUUID());
        return visit == null || visit.actor.isRemoved() ? Optional.empty() : Optional.of(visit.actor);
    }

    static Optional<Visit> visit(ServerPlayer player) {
        return Optional.ofNullable(visits.get(player.getUUID()));
    }

    static int seen(ServerPlayer player, String id) {
        var seen = player.getAttachedOrElse(SEEN, Map.of()).get(id);
        return seen == null ? 0 : seen.count();
    }

    private static boolean dark(ServerPlayer player) {
        return NIGHT_FOR_TESTS.contains(player.getUUID())
                || CrisisArrival.nightfall(player.level().getOverworldClockTime());
    }

    static long night(long clock) {
        // 正午到次日正午算一夜，一夜一个号。
        return Math.floorDiv(clock + DAY / 2, DAY);
    }

    static void leave(ServerPlayer player) {
        settled.remove(player.getUUID());
        var visit = visits.remove(player.getUUID());
        if (visit != null && !visit.actor.isRemoved()) {
            visit.actor.discard();
        }
    }

    /** 剧情心跳（每秒一次）：没有来访时看要不要抽签。来访本身在服务端刻里自己走。 */
    static void tick(ServerPlayer player, StoryStore.View view) {
        if (visits.containsKey(player.getUUID())) {
            return;
        }
        var fire = fireside(player, view);
        if (fire.isEmpty() || RoadFootman.visitor(player) != null || view.crisis().hasPending()) {
            settled.remove(player.getUUID());
            return;
        }
        int sat = settled.merge(player.getUUID(), 1, Integer::sum);
        long night = night(player.level().getOverworldClockTime());
        if (sat < SETTLE || Long.valueOf(night).equals(drawn.get(player.getUUID()))) {
            return;
        }
        drawn.put(player.getUUID(), night);
        pick(player, night).ifPresent(walkOn -> arrive(player, fire.get(), walkOn));
    }

    /** 玩家此刻在不在夜里野外自己宿地的火边：主世界、生存、入夜、宿地火点着、离出生点和床远、不在村里。 */
    static Optional<BlockPos> fireside(ServerPlayer player, StoryStore.View view) {
        var level = player.level();
        var road = view.progress().getRoad();
        if (level.dimension() != Level.OVERWORLD || !player.isAlive() || player.isCreative() || player.isSpectator()
                || !dark(player) || !road.hasCamp()) {
            return Optional.empty();
        }
        var fire = BlockPos.of(road.getCamp());
        if (!level.isLoaded(fire) || !CampfireBlock.isLitCampfire(level.getBlockState(fire))
                || !player.blockPosition().closerThan(fire, FIRESIDE)
                || !LoneStarRoad.outside(player, RoadTravel.getDefaultInstance()) || level.isVillage(fire)) {
            return Optional.empty();
        }
        return Optional.of(fire);
    }

    /** 这一夜来不来、来哪位：登记了这一场合的按 ID 排，过了间隔天数的各掷一次几率，第一个中的来。 */
    static Optional<StoryCast.WalkOn> pick(ServerPlayer player, long night) {
        var seen = player.getAttachedOrElse(SEEN, Map.<String, Seen>of());
        var id = player.getUUID();
        long seed = player.level().getSeed() ^ id.getMostSignificantBits() ^ id.getLeastSignificantBits()
                ^ night * DRAW_SALT;
        for (var walkOn : StoryCast.at(StoryCast.NIGHT_CAMPFIRE)) {
            var occasion = walkOn.at(StoryCast.NIGHT_CAMPFIRE).orElseThrow();
            var last = seen.get(walkOn.id());
            if (last != null && night - last.night() < occasion.restDays()) {
                continue;
            }
            if (RandomSource.create(seed ^ walkOn.id().hashCode()).nextInt(100) < occasion.chance()) {
                return Optional.of(walkOn);
            }
        }
        return Optional.empty();
    }

    /** 叫这位来客到这堆火来（抽中时；测试和命令也走这里）。来不了（四周没有落脚处）返回空。 */
    static Optional<Mob> arrive(ServerPlayer player, BlockPos fire, StoryCast.WalkOn walkOn) {
        leave(player);
        var level = player.level();
        var occasion = walkOn.at(StoryCast.NIGHT_CAMPFIRE).orElseThrow(() ->
                new IllegalArgumentException(walkOn.id() + " 没登记夜里的篝火"));
        var start = darkSpot(level, fire, player);
        if (start.isEmpty()) {
            return Optional.empty();
        }
        var actor = HumanoidVisitors.arrive(level, start.get(), UUID.randomUUID(), walkOn.displayName());
        if (actor.isEmpty()) {
            return Optional.empty();
        }
        Villager mob = actor.get();
        StoryCast.dress(mob, walkOn);
        mob.addTag(GUEST);
        mob.addTag(StoryPoses.PLAYER_SKELETON);
        hold(mob, walkOn.actions().held());
        int number = seen(player, walkOn.id()) + 1;
        var visit = new Visit(player, walkOn, occasion, number, mob, fire.immutable(), start.get());
        visits.put(player.getUUID(), visit);
        StoryChat.narrate(player, occasion.key(visit.group(), "arrive"));
        walk(mob, Vec3.atBottomCenterOf(fire), WALK_SPEED);
        return Optional.of(mob);
    }

    /** 火光外的暗处：离火 9–14 格一圈里能落脚的，挑最暗的，一样暗挑背着玩家那面的。 */
    private static Optional<BlockPos> darkSpot(ServerLevel level, BlockPos fire, ServerPlayer player) {
        Optional<BlockPos> best = Optional.empty();
        double bestScore = Double.MAX_VALUE;
        var away = Vec3.atCenterOf(fire).subtract(player.position()).normalize();
        for (int radius = APPROACH_MIN; radius <= APPROACH_MAX; radius++) {
            for (int a = 0; a < ANGLES; a++) {
                double angle = 2 * Math.PI * a / ANGLES;
                int x = fire.getX() + (int) Math.round(Math.cos(angle) * radius);
                int z = fire.getZ() + (int) Math.round(Math.sin(angle) * radius);
                for (int dy = 3; dy >= -3; dy--) {
                    var pos = new BlockPos(x, fire.getY() + dy, z);
                    if (!level.isLoaded(pos) || !FateSites.standable(level, pos)) {
                        continue;
                    }
                    double facing = Math.cos(angle) * away.x + Math.sin(angle) * away.z;
                    double score = level.getMaxLocalRawBrightness(pos) * 4 - facing - radius * 0.01;
                    if (score < bestScore) {
                        bestScore = score;
                        best = Optional.of(pos);
                    }
                    break;
                }
            }
        }
        return best;
    }

    private static void walk(Mob mob, Vec3 target, float speed) {
        mob.setNoAi(false /* noAi */);
        if (mob instanceof Villager villager) {
            villager.getBrain().setMemory(MemoryModuleType.WALK_TARGET,
                    new WalkTarget(BlockPos.containing(target), speed, 1));
        }
        mob.getNavigation().moveTo(target.x, target.y, target.z, speed);
    }

    private static void follow(ServerPlayer player, Visit visit) {
        var mob = visit.actor;
        var level = player.level();
        if (mob.isRemoved() || !mob.isAlive() || mob.level() != level || player.isRemoved()) {
            if (!mob.isRemoved()) {
                mob.discard();
            }
            visits.remove(player.getUUID(), visit);
            return;
        }
        visit.since++;
        if (visit.phase == Phase.LEAVING) {
            if (visit.since >= WALK_LIMIT || mob.position().closerThan(Vec3.atBottomCenterOf(visit.exit), ARRIVED)) {
                mob.discard();
                visits.remove(player.getUUID(), visit);
            } else {
                walk(mob, Vec3.atBottomCenterOf(visit.exit), visit.talked < 0 ? FLEE_SPEED : WALK_SPEED);
            }
            return;
        }
        if (!dark(player)) {
            // 天亮了：人已经不见。玩家还在火边就看见他走了的痕迹。
            if (player.blockPosition().closerThan(visit.fire, AWAY)) {
                StoryChat.narrate(player, visit.occasion.key(visit.group(), "gone"));
            }
            mob.discard();
            visits.remove(player.getUUID(), visit);
            return;
        }
        if (visit.phase == Phase.SLINKING) {
            if (visit.since >= SLINK_WAIT) {
                go(visit, true);
            }
            return;
        }
        if (danger(level, mob)) {
            flee(player, visit);
            return;
        }
        if (visit.phase == Phase.WAVING) {
            if (visit.since >= WAVE_WAIT) {
                go(visit, false);
            }
            return;
        }
        boolean lit = level.isLoaded(visit.fire) && CampfireBlock.isLitCampfire(level.getBlockState(visit.fire));
        if (!lit || !player.blockPosition().closerThan(visit.fire, AWAY)) {
            if (visit.phase == Phase.SEATED) {
                if (player.blockPosition().closerThan(visit.fire, HEARING)) {
                    say(player, visit, visit.occasion.key(visit.group(), "leave"));
                }
                // 坐着抬葫芦虚晃一下（送客又像留人），做完再起身走。
                var wave = visit.walkOn.actions().leave();
                if (!wave.isEmpty()) {
                    StoryPoses.gesture(mob, wave);
                    visit.phase = Phase.WAVING;
                    visit.since = 0;
                    return;
                }
            }
            go(visit, false);
            return;
        }
        switch (visit.phase) {
            case WALKING_IN -> {
                boolean near = mob.position().closerThan(Vec3.atBottomCenterOf(visit.fire), ARRIVED + 1);
                if (near || visit.since >= WALK_LIMIT) {
                    sizeUp(player, visit);
                } else {
                    walk(mob, Vec3.atBottomCenterOf(visit.fire), WALK_SPEED);
                }
            }
            case SIZING_UP -> {
                if (visit.since >= SIZE_UP_WAIT) {
                    sit(player, visit);
                }
            }
            case SEATED -> idle(visit);
            default -> { }
        }
    }

    /** 头一回见面：走到火边先站住，面朝玩家歪头打量一遍，再坐。以后来连打量都省了。 */
    private static void sizeUp(ServerPlayer player, Visit visit) {
        var arrive = visit.walkOn.actions().arrive();
        if (visit.group() != 1 || arrive.isEmpty()) {
            sit(player, visit);
            return;
        }
        var mob = visit.actor;
        mob.getNavigation().stop();
        mob.setNoAi(true /* noAi */);
        StoryPoses.face(mob, player.position());
        StoryPoses.gesture(mob, arrive);
        visit.phase = Phase.SIZING_UP;
        visit.since = 0;
    }

    /** 坐着隔一阵做一个闲时手势，不连着重复同一个。 */
    private static void idle(Visit visit) {
        var idle = visit.walkOn.actions().idle();
        if (idle.isEmpty() || visit.since < visit.nextIdle) {
            return;
        }
        var random = visit.actor.getRandom();
        int pick = random.nextInt(idle.size());
        if (idle.size() > 1 && pick == visit.lastIdle) {
            pick = (pick + 1 + random.nextInt(idle.size() - 1)) % idle.size();
        }
        visit.lastIdle = pick;
        StoryPoses.gesture(visit.actor, idle.get(pick));
        visit.nextIdle = visit.since + IDLE_GESTURE_MIN + random.nextInt(IDLE_GESTURE_SPREAD);
    }

    /** 主手拿上来客自己的东西（不掉落）；空串空手。 */
    private static void hold(Mob mob, String held) {
        if (held.isEmpty()) {
            return;
        }
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(Identifier.parse(held));
        mob.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new net.minecraft.world.item.ItemStack(item));
        mob.setDropChance(net.minecraft.world.entity.EquipmentSlot.MAINHAND, 0);
    }

    private static boolean danger(ServerLevel level, Mob mob) {
        // 有人动了手（挨了打），或附近来了敌对的东西。
        if (mob.getLastHurtByMob() != null || mob.getHealth() < mob.getMaxHealth()) {
            return true;
        }
        return !level.getEntitiesOfClass(Mob.class, mob.getBoundingBox().inflate(DANGER),
                other -> other instanceof Enemy && other.isAlive()).isEmpty();
    }

    private static void sit(ServerPlayer player, Visit visit) {
        var mob = visit.actor;
        mob.getNavigation().stop();
        mob.setNoAi(true /* noAi */);
        var fireside = visit.walkOn.actions().fireside();
        StoryPoses.seat(player.level(), mob, visit.fire, fireside.isEmpty() ? StoryPoses.CAMPFIRE : fireside);
        if (!fireside.isEmpty()) {
            // 坐着搭话不起身，只做手势。
            mob.addTag(StoryPoses.GROUNDED);
        }
        visit.phase = Phase.SEATED;
        visit.since = 0;
        visit.nextIdle = IDLE_GESTURE_MIN / 2 + mob.getRandom().nextInt(IDLE_GESTURE_SPREAD);
        long night = night(player.level().getOverworldClockTime());
        var seen = new HashMap<>(player.getAttachedOrElse(SEEN, Map.<String, Seen>of()));
        seen.put(visit.walkOn.id(), new Seen(visit.number, night));
        player.setAttached(SEEN, Map.copyOf(seen));
        say(player, visit, visit.occasion.key(visit.group(), "greet"));
    }

    /** 玩家搭话：这一组的搭话按顺序说（多次以后那组从第几次见面起轮换），说完了打个哈欠岔开。 */
    private static void talk(ServerPlayer player, Visit visit) {
        if (visit.phase != Phase.SEATED) {
            return;
        }
        var gestures = visit.walkOn.actions().talk();
        if (gestures.isEmpty()) {
            StoryPoses.talk(visit.actor);
        } else {
            StoryPoses.gesture(visit.actor, gestures.get(Math.floorMod(visit.talked, gestures.size())));
        }
        int count = visit.occasion.groups().get(visit.group() - 1).talk();
        if (visit.talked >= count) {
            say(player, visit, visit.occasion.any("busy"));
            return;
        }
        int offset = visit.group() == visit.occasion.groups().size() ? visit.number : 0;
        int n = Math.floorMod(offset + visit.talked, count) + 1;
        visit.talked++;
        say(player, visit, visit.occasion.key(visit.group(), "talk." + n));
    }

    private static void flee(ServerPlayer player, Visit visit) {
        if (player.blockPosition().closerThan(visit.fire, HEARING)) {
            say(player, visit, visit.occasion.any("flee"));
            StoryChat.narrate(player, visit.occasion.any("flee_narr"));
        }
        visit.talked = -1;
        var slink = visit.walkOn.actions().flee();
        if (slink.isEmpty() || visit.phase == Phase.WALKING_IN) {
            go(visit, true);
            return;
        }
        // 撤掉活计（挨打就是快版起身），站起来拍衣摆、猫腰，做完再跑。
        dropIdle(visit.actor);
        visit.actor.setNoAi(true /* noAi */);
        StoryPoses.gesture(visit.actor, slink);
        visit.phase = Phase.SLINKING;
        visit.since = 0;
    }

    private static void dropIdle(Mob mob) {
        for (String tag : Set.copyOf(mob.entityTags())) {
            if (tag.startsWith(StoryPoses.PREFIX) || tag.equals(StoryPoses.GROUNDED)) {
                mob.removeTag(tag);
            }
        }
    }

    private static void go(Visit visit, boolean running) {
        var mob = visit.actor;
        dropIdle(mob);
        visit.phase = Phase.LEAVING;
        visit.since = 0;
        walk(mob, Vec3.atBottomCenterOf(visit.exit), running ? FLEE_SPEED : WALK_SPEED);
    }

    private static void say(ServerPlayer player, Visit visit, String key) {
        HumanoidSpeech.SPOKE.invoker().spoke(visit.actor, player, Component.translatable(key));
    }
}
