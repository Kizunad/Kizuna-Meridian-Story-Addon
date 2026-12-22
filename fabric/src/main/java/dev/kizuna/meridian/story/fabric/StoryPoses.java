package dev.kizuna.meridian.story.fabric;

import dev.kizuna.playeranimation.mobs.MobIdlePoses;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * 剧情演员的日常姿态：给 PA-Mobs 的姿态控制写实体标签（本仓不引用那边的类），火边的人按规格的距离坐到营火前。
 * 标签的意思见 PA-Mobs 的 docs/npc-poses-cookbook.md：idle.&lt;姿态&gt; 只摆这几种，idle.sleeves 抱袖，idle.talk 一次性的交谈打断，
 * grounded 交谈、交易不退出活计，gesture.&lt;名&gt; 一次性手势（按到达顺序排着播，不截断）。
 */
final class StoryPoses {
    static final String AKIMBO = "akimbo";
    static final String ARMS_CROSSED = "arms_crossed";
    static final String HANDS_BEHIND = "hands_behind";
    static final String LEAN_COUNTER = "lean_counter";
    static final String CAMPFIRE = "campfire";
    static final String PREFIX = "kizuna_players_animation_mobs.idle.";
    static final String SLEEVES = PREFIX + "sleeves";
    static final String TALK = PREFIX + "talk";
    static final String ACT = "kizuna_players_animation_mobs.gesture.";
    /** 坐在地上摆活计的（盘腿摆卦）：交谈、交易不起身。 */
    static final String GROUNDED = "kizuna_players_animation_mobs.grounded";
    /** 穿专属皮肤（玩家模型）的村民播玩家骨架版剪辑，不播 {@code _robed}（PA-Mobs 的约定）。 */
    static final String PLAYER_SKELETON = "kizuna_players_animation_mobs.skeleton.player";
    // 规格：火堆近面在演员中心前 10 px，营火方块中心再往前半格，共 18 px。
    static final double SEAT_DISTANCE = 18.0 / 16;
    /** 要让开烟柱的座位离营火中心这么远，比一般火边坐多一格；偏开「火 → 玩家」的角度按顺序试。 */
    static final double CLEAR_DISTANCE = SEAT_DISTANCE + 1;
    private static final int[] CLEAR_ANGLES = {105, 90, 75};
    private static final float DEGREES_PER_RADIAN = (float) (180 / Math.PI);
    private static final float FACING_OFFSET = 90;

    /** 弱引用：演员没了记录随之回收。 */
    private static final Map<Entity, List<String>> ACTED = new WeakHashMap<>();
    private static final Map<Entity, List<Cue>> CUES = new WeakHashMap<>();

    /** target 不为空的转身朝那里；gesture 为空的只转身。 */
    private record Cue(long at, String gesture, Vec3 target) { }

    private StoryPoses() { }

    /** 子夜鬼市摊主：自己的皮肤、手里的东西、自己的闲时动作。 */
    static void keeper(Mob actor, TempleMarkets.Stall stall) {
        wear(actor, stall);
        pose(actor, stall.idle);
        hold(actor, stall);
    }

    /** 公共平和待机池里袖手站的那一种（PA-Mobs MobIdlePoses）。 */
    static final String CALM_SLEEVES = MobIdlePoses.CALM_PREFIX + "sleeves";

    /**
     * 原摊主被打死后接这一摊的新人（用户 12-18）：群演池里的一张脸，摊上的东西照拿；原摊主那套闲时动作和手势是他本人的，
     * 新人不借，摆公共平和待机（袖手）。
     */
    static void successor(Mob actor, TempleMarkets.Stall stall) {
        wear(actor, stall);
        actor.addTag(CALM_SLEEVES);
        hold(actor, stall);
    }

    /**
     * 摊主的脸：一请到就穿上，走来的路上就是这张，不到了摊后才当面换脸。接替的人从群演池里挑，
     * 性别年纪跟这一摊的话走（药摊的话里是「她」「老身」，别的摊是「他」）。
     */
    static void wear(Mob actor, TempleMarkets.Stall stall) {
        if (!actor.entityTags().contains(TempleMarkets.SUCCESSOR)) {
            StorySkins.dress(actor, stall.skin);
        } else if (stall == TempleMarkets.Stall.MEDICINE) {
            StorySkins.dressPasserby(actor, "女", "老");
        } else {
            StorySkins.dressPasserby(actor, "男", null);
        }
    }

    private static void hold(Mob actor, TempleMarkets.Stall stall) {
        var held = switch (stall) {
            case WARES -> new ItemStack(Items.LANTERN);
            case BOOKS -> new ItemStack(Items.BOOK);
            case BUYER, MEDICINE -> ItemStack.EMPTY;
        };
        actor.setItemSlot(EquipmentSlot.MAINHAND, held);
        if (stall == TempleMarkets.Stall.BUYER) {
            actor.setItemSlot(EquipmentSlot.OFFHAND,
                    new ItemStack(Items.BUNDLE));
        }
        actor.setDropChance(EquipmentSlot.MAINHAND, 0);
        actor.setDropChance(EquipmentSlot.OFFHAND, 0);
    }

    /** 摊主开口（或袖里捏指）时比一个自己的手势。 */
    static void gesture(Entity actor, TempleMarkets.Stall stall) {
        if (actor.entityTags().contains(TempleMarkets.SUCCESSOR)) {
            return;
        }
        gesture(actor, stall.gesture);
    }

    static void pose(Entity actor, String... poses) {
        for (String pose : poses) {
            actor.addTag(PREFIX + pose);
        }
    }

    static void drop(Entity actor, String pose) {
        actor.removeTag(PREFIX + pose);
    }

    /** 摊主面朝柜台站着，靠柜台或叉腰。 */
    static void tend(Mob seller, BlockPos counter) {
        face(seller, Vec3.atBottomCenterOf(counter));
        pose(seller, LEAN_COUNTER, AKIMBO);
    }

    /** 坐在地上摆这一种活计，交谈、交易都不起身。 */
    static void ground(Entity actor, String pose) {
        actor.addTag(GROUNDED);
        pose(actor, pose);
    }

    /** 收起坐地的活计：播起身段，之后交谈照常打断。 */
    static void rise(Entity actor, String pose) {
        drop(actor, pose);
        actor.removeTag(GROUNDED);
    }

    /** 坐在火边的把手收进袖里，之后一直抱着袖。 */
    static void sleeves(Entity actor) {
        actor.addTag(SLEEVES);
    }

    /** 玩家搭话打断姿态：站着的退出，坐着的收手入袖。没摆姿态的演员不留标签。 */
    static void talk(Entity actor) {
        if (actor.entityTags().stream().anyMatch(tag -> tag.startsWith(PREFIX) && !tag.equals(TALK))) {
            actor.addTag(TALK);
        }
    }

    /** 坐到营火四邻里离演员最近、能落脚的一格，中心离火 18 px，面朝火；四邻都落不了脚就原地坐。 */
    static void seat(ServerLevel level, Mob actor, BlockPos fire) {
        seat(level, actor, fire, CAMPFIRE);
    }

    /** 同上，坐下摆的是 pose 这种火边坐（来客自己的坐姿）。 */
    static void seat(ServerLevel level, Mob actor, BlockPos fire, String pose) {
        var center = Vec3.atBottomCenterOf(fire);
        Optional<Direction> side = Direction.Plane.HORIZONTAL.stream()
                .filter(direction -> FateSites.standable(level, fire.relative(direction)))
                .min(Comparator.comparingDouble(direction ->
                        actor.position().distanceToSqr(Vec3.atBottomCenterOf(fire.relative(direction)))));
        if (side.isPresent()) {
            var step = side.get();
            actor.setPos(center.x + step.getStepX() * SEAT_DISTANCE, fire.getY(),
                    center.z + step.getStepZ() * SEAT_DISTANCE);
        }
        face(actor, center);
        pose(actor, pose);
    }

    /** 坐到 spot（{@link #clearSeat} 挑的）、面朝火；没挑出来就坐火边四邻。 */
    static void seat(ServerLevel level, Mob actor, BlockPos fire, Optional<Vec3> spot, String pose) {
        if (spot.isEmpty()) {
            seat(level, actor, fire, pose);
            return;
        }
        var at = spot.get();
        actor.setPos(at.x, at.y, at.z);
        face(actor, Vec3.atBottomCenterOf(fire));
        pose(actor, pose);
    }

    /**
     * 和玩家隔着火说话的人坐哪：火的斜对面、离火心 {@link #CLEAR_DISTANCE}。头顶气泡最宽约 3.1 格，营火的烟柱约 1.2 格粗；
     * 正对面坐着，烟柱就隔在玩家和气泡中间。玩家在火边三格内站着时，这个位置让整条气泡都落在烟柱外。
     * 两侧各试几个角度，坐得下的里挑离他近的；都坐不下返回空。
     */
    static Optional<Vec3> clearSeat(ServerLevel level, Mob actor, BlockPos fire, Vec3 player) {
        var center = Vec3.atBottomCenterOf(fire);
        var toPlayer = new Vec3(player.x - center.x, 0, player.z - center.z).normalize();
        if (toPlayer.lengthSqr() == 0) {
            return Optional.empty();
        }
        for (int angle : CLEAR_ANGLES) {
            Vec3 best = null;
            for (int turn : new int[] {angle, -angle}) {
                double radians = Math.toRadians(turn);
                var way = new Vec3(toPlayer.x * Math.cos(radians) - toPlayer.z * Math.sin(radians), 0,
                        toPlayer.x * Math.sin(radians) + toPlayer.z * Math.cos(radians));
                var at = center.add(way.scale(CLEAR_DISTANCE));
                if (FateSites.standable(level, BlockPos.containing(at))
                        && level.noCollision(actor, actor.getBoundingBox().move(at.subtract(actor.position())))
                        && (best == null || actor.distanceToSqr(at) < actor.distanceToSqr(best))) {
                    best = at;
                }
            }
            if (best != null) {
                return Optional.of(best);
            }
        }
        return Optional.empty();
    }

    /**
     * 坐在原地（石榻、床沿这类高处）：挪到 seat，按 yaw 朝向，摆 PA 的坐姿（与火边同一套坐下、坐着循环）。
     * 来客关着 AI，不会自己起身走开；坐姿标签随实体存档，读回来还是坐着。
     */
    static void sit(Mob actor, Vec3 seat, float yaw) {
        actor.setPos(seat.x, seat.y, seat.z);
        actor.setDeltaMovement(Vec3.ZERO);
        actor.setYRot(yaw);
        actor.setYBodyRot(yaw);
        actor.setYHeadRot(yaw);
        actor.setXRot(0);
        pose(actor, CAMPFIRE);
    }

    static void face(Mob actor, Vec3 target) {
        // 关了 AI 的来客不会自己转头，按水平方向同时设身、头和朝向。
        double dx = target.x - actor.getX();
        double dz = target.z - actor.getZ();
        float yaw = Mth.wrapDegrees((float) (Math.atan2(dz, dx) * DEGREES_PER_RADIAN) - FACING_OFFSET);
        actor.setYRot(yaw);
        actor.setYBodyRot(yaw);
        actor.setYHeadRot(yaw);
        actor.setXRot(0);
    }

    /**
     * 一次性的专属动作（PA-Mobs 的手势通道）：加 gesture.&lt;名&gt; 标签，PA-Mobs 读到就移除并播 gesture_&lt;名&gt;，
     * 播完接回原来的循环。算命人生火、拨火、侧耳，陈恪向碑行礼、约定都走这里。
     */
    static void gesture(Entity actor, String gesture) {
        actor.addTag(ACT + gesture);
        ACTED.computeIfAbsent(actor, ignored -> new ArrayList<>()).add(gesture);
    }

    /**
     * 过 delay 刻再做这个手势（一句话里接连几个动作：侧耳、念卦、推碗）。PA-Mobs 把手势按到达顺序排着播、不截断，
     * 同一刻到的按名字排，所以要分先后的至少隔一刻；要和台词对上的按台词的时刻排。
     */
    static void cue(Entity actor, String gesture, int delay) {
        CUES.computeIfAbsent(actor, ignored -> new ArrayList<>())
                .add(new Cue(actor.level().getGameTime() + delay, gesture, null));
    }

    /**
     * 过 delay 刻转身朝 target。手势期间 PA-Mobs 锁着朝向，所以要排在前一个手势播完之后，后一个手势要等身子转定。
     * 有 AI 的人等这几下做完再走动。
     */
    static void cueTurn(Mob actor, int delay, Vec3 target) {
        CUES.computeIfAbsent(actor, ignored -> new ArrayList<>())
                .add(new Cue(actor.level().getGameTime() + delay, "", target));
    }

    /** 还有没做完的排队手势（含最后转回来那一下）。 */
    static boolean busy(Entity actor) {
        return CUES.containsKey(actor);
    }

    private static void perform(Entity actor, Cue cue) {
        if (cue.target() != null && actor instanceof Mob mob) {
            face(mob, cue.target());
        }
        if (!cue.gesture().isEmpty()) {
            gesture(actor, cue.gesture());
        }
    }

    private static void stay(Entity actor, List<Cue> cues) {
        if (actor instanceof Mob mob && cues.stream().anyMatch(cue -> cue.target() != null)) {
            mob.getNavigation().stop();
            mob.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        }
    }

    /** 每刻把到点的手势写出去；演员没了就丢掉。 */
    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var iterator = CUES.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                var actor = entry.getKey();
                if (actor.isRemoved()) {
                    iterator.remove();
                    continue;
                }
                long now = actor.level().getGameTime();
                var due = entry.getValue().stream().filter(cue -> cue.at() <= now).toList();
                stay(actor, entry.getValue());
                due.forEach(cue -> perform(actor, cue));
                entry.getValue().removeAll(due);
                if (entry.getValue().isEmpty()) {
                    iterator.remove();
                }
            }
        });
    }

    /** 停住：关掉 AI，走着的那一步也停掉。没有 AI 的生物速度不会自己消，留着的话 PA-Mobs 一直当他在走，不坐也不做手势。 */
    static void halt(Mob actor) {
        actor.getNavigation().stop();
        actor.setNoAi(true /* noAi */);
        actor.setDeltaMovement(Vec3.ZERO);
    }

    /** 叫他做的手势还没做完，或还排着。 */
    static boolean gesturing(Mob actor) {
        return MobIdlePoses.gesturing(actor) || actor.entityTags().stream().anyMatch(tag -> tag.startsWith(ACT));
    }

    /** 这个演员做过的一次性手势，按先后。PA-Mobs 接到手势标签当刻就摘掉，核对时看这里。 */
    static List<String> acted(Entity actor) {
        return List.copyOf(ACTED.getOrDefault(actor, List.of()));
    }

}
