package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import dev.kizuna.playeranimation.mobs.MobIdlePoses;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 柴房里捆着手的旅人：坐着拧绳子（循环），松绑时先挣开手、站起来，放完再走，免得坐着滑出去。
 * 绳子是主手里的一件东西，跟着手骨走。动作库里还没有这几段时照旧只坐着，收场当场就走。
 */
final class BoundTraveler {
    static final String LOOP = "idle_traveler_bound";
    static final String ENTER = "idle_traveler_bound_enter";
    static final String EXIT = "idle_traveler_bound_exit";
    /** 坐下捆上 1.9 秒，挣开站起 2 秒，绳子在第 0.45 秒断开。 */
    static final int ENTER_TICKS = 38;
    static final int EXIT_TICKS = 40;
    static final int SNAP_TICKS = 9;
    private static final String SQUAT_ENTER = "idle_squat_enter";
    private static final String SQUAT = "idle_squat";
    private static final int SQUAT_TICKS = 12;
    static final String RESTING = "meridian_story.resting";
    /**
     * PA-Mobs 平和待机（MobIdlePoses）自己用的那条接力道。商人一律归它管，隔一阵就播一段站姿；各走各的道时两段同时在播，
     * 后播的站姿把坐姿整个盖住。同一条道上只有一段，被它接走了 {@link #keep} 看得出来，当刻补回。
     */
    private static final String LANE = "idle";
    /** 只指定垂手站：平和待机摆上它就一直歇着，不再隔一阵换姿态来抢。 */
    private static final String STILL = MobIdlePoses.CALM_PREFIX + "hands_down";
    static final String BOUND = "meridian_story.bound";
    /** 正在挣开、还没走：后面跟着案主。存档重载落在这两秒里，载入后凭它接着走。 */
    static final String LOOSED = "meridian_story.loosed.";
    private static final Identifier ROPE = Identifier.fromNamespaceAndPath("meridian_story", "bound_rope");
    /** 还在坐下去的：到哪一刻换成循环。 */
    private static final Map<UUID, Long> SITTING = new HashMap<>();
    private static final Map<UUID, Loosing> LOOSING = new HashMap<>();

    /** owner 为空：松了绑先蹲下缓脚，等案子收场再走。 */
    private record Loosing(Mob mob, UUID owner, long since) { }

    private BoundTraveler() { }

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> tick());
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Mob mob) {
                mob.entityTags().stream().filter(tag -> tag.startsWith(LOOSED)).findFirst().ifPresent(tag ->
                        level.getServer().execute(() -> {
                            if (!mob.isRemoved() && !LOOSING.containsKey(mob.getUUID())) {
                                depart(mob, UUID.fromString(tag.substring(LOOSED.length())));
                            }
                        }));
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            SITTING.clear();
            LOOSING.clear();
        });
    }

    static boolean loosing(Mob mob) {
        return LOOSING.containsKey(mob.getUUID());
    }

    static boolean roped(Mob mob) {
        return ROPE.equals(mob.getItemBySlot(hand(mob)).get(DataComponents.ITEM_MODEL));
    }

    /** 每刻问一次：到了柴房、没在求饶，就让他坐着；头一回捆上绳子，循环断了（重载、动作被收掉）补上。 */
    static void keep(Mob mob, boolean walkedIn) {
        if (!HumanoidVisitors.ready(mob) || HumanoidReactions.busy(mob) || loosing(mob)) {
            return;
        }
        if (mob.getPose() != Pose.SITTING) {
            HumanoidVisitors.restrain(mob);
        }
        if (!MobAnimationServer.hasAnimation(LOOP)) {
            return;
        }
        long now = mob.level().getGameTime();
        if (mob.addTag(BOUND)) {
            mob.addTag(STILL);
            rope(mob);
            if (walkedIn && MobAnimationServer.hasAnimation(ENTER)) {
                sit(mob, now);
                return;
            }
        }
        Long seated = SITTING.get(mob.getUUID());
        if (seated != null && now < seated) {
            if (!playing(mob, ENTER)) {
                // 刚停步，平和待机先摆了一下垂手站：从头坐。
                sit(mob, now);
            }
            return;
        }
        SITTING.remove(mob.getUUID());
        if (!playing(mob, LOOP)) {
            MobAnimationServer.playInLane(mob, LOOP, LANE);
        }
    }

    private static void sit(Mob mob, long now) {
        MobAnimationServer.playInLane(mob, ENTER, LANE);
        SITTING.put(mob.getUUID(), now + ENTER_TICKS);
    }

    private static boolean playing(Mob mob, String clip) {
        return MobAnimationServer.snapshot(mob).stream()
                .anyMatch(request -> request.getPlay().getAnimationId().equals(clip));
    }

    /** 松绑，站起来又蹲下去缓脚，人不走。每刻问也行；重载断了从断处接上。 */
    static void rest(Mob mob) {
        if (loosing(mob) || HumanoidReactions.busy(mob)) {
            return;
        }
        if (mob.entityTags().contains(BOUND)) {
            SITTING.remove(mob.getUUID());
            if (MobAnimationServer.hasAnimation(EXIT)) {
                HumanoidVisitors.halt(mob);
                MobAnimationServer.playInLane(mob, EXIT, LANE);
                LOOSING.put(mob.getUUID(), new Loosing(mob, null, mob.level().getGameTime()));
            } else {
                loosed(mob);
            }
            return;
        }
        if (!mob.entityTags().contains(RESTING) || !MobAnimationServer.hasAnimation(SQUAT)) {
            return;
        }
        Long squatting = SITTING.get(mob.getUUID());
        if (squatting != null && mob.level().getGameTime() < squatting) {
            return;
        }
        SITTING.remove(mob.getUUID());
        if (!playing(mob, SQUAT)) {
            MobAnimationServer.playInLane(mob, SQUAT, LANE);
        }
    }

    /** 绳子脱了、人站着：接着蹲下去。 */
    private static void loosed(Mob mob) {
        if (roped(mob)) {
            mob.setItemSlot(hand(mob), ItemStack.EMPTY);
        }
        mob.removeTag(BOUND);
        mob.addTag(RESTING);
        if (mob.getPose() == Pose.SITTING) {
            mob.setPose(Pose.STANDING);
        }
        if (MobAnimationServer.hasAnimation(SQUAT_ENTER)) {
            MobAnimationServer.playInLane(mob, SQUAT_ENTER, LANE);
            SITTING.put(mob.getUUID(), mob.level().getGameTime() + SQUAT_TICKS);
        }
    }

    /** 收场：捆着的先挣开再走，没捆着的当场走。 */
    static void leave(Mob mob, UUID owner) {
        var under = LOOSING.get(mob.getUUID());
        if (under != null) {
            if (under.owner() == null) {
                // 正在松绑、本来要蹲下：改成挣开就走。
                mob.addTag(LOOSED + owner);
                LOOSING.put(mob.getUUID(), new Loosing(mob, owner, under.since()));
            }
            return;
        }
        SITTING.remove(mob.getUUID());
        if (!mob.entityTags().contains(BOUND) || !MobAnimationServer.hasAnimation(EXIT)) {
            depart(mob, owner);
            return;
        }
        HumanoidVisitors.halt(mob);
        mob.addTag(LOOSED + owner);
        MobAnimationServer.playInLane(mob, EXIT, LANE);
        LOOSING.put(mob.getUUID(), new Loosing(mob, owner, mob.level().getGameTime()));
    }

    private static void tick() {
        for (var loosing : java.util.List.copyOf(LOOSING.values())) {
            var mob = loosing.mob();
            if (mob.isRemoved() || !mob.isAlive()) {
                // 卸载的凭标签在载入时接着走。
                LOOSING.remove(mob.getUUID());
                continue;
            }
            long spent = mob.level().getGameTime() - loosing.since();
            if (spent >= SNAP_TICKS && roped(mob)) {
                mob.setItemSlot(hand(mob), ItemStack.EMPTY);
            }
            if (spent >= EXIT_TICKS) {
                LOOSING.remove(mob.getUUID());
                if (loosing.owner() == null) {
                    loosed(mob);
                } else {
                    depart(mob, loosing.owner());
                }
            }
        }
    }

    private static void depart(Mob mob, UUID owner) {
        if (roped(mob)) {
            mob.setItemSlot(hand(mob), ItemStack.EMPTY);
        }
        for (var clip : java.util.List.of(ENTER, LOOP, EXIT, SQUAT_ENTER, SQUAT)) {
            if (playing(mob, clip)) {
                MobAnimationServer.stop(mob, clip);
            }
        }
        mob.removeTag(BOUND);
        mob.removeTag(STILL);
        mob.removeTag(RESTING);
        mob.removeTag(LOOSED + owner);
        if (mob.getPose() == Pose.SITTING) {
            mob.setPose(Pose.STANDING);
        }
        HumanoidVisitors.withdraw(mob, owner);
    }

    static void rope(Mob mob) {
        var rope = StolenGoods.foe(new ItemStack(Items.STRING), "inn_traveler");
        rope.set(DataComponents.ITEM_MODEL, ROPE);
        mob.setItemSlot(hand(mob), rope);
        mob.setDropChance(hand(mob), 0);
    }

    /** 模型挂在右手骨上：左撇子的右手是副手。 */
    private static EquipmentSlot hand(Mob mob) {
        return mob.getMainArm() == HumanoidArm.LEFT ? EquipmentSlot.OFFHAND : EquipmentSlot.MAINHAND;
    }
}
