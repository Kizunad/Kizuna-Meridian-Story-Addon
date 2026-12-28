package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.server.FameRules.Visitor;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import dev.kizuna.playeranimation.mobs.MobClipIndex;
import dev.kizuna.playeranimation.mobs.MobIdlePoses;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * 名声访客的动作（opus-npc-idle 的 24 段，接线说明见会话仓 handoff/i5-c4-c8-work/fame-visitors/WIRING.md）。
 *
 * <p>活计和手势都给 PA-Mobs 打标签（cookbook 第 3 节）；三位都演玩家骨架。PA 的时间线事件只在客户端，
 * 服务端换道具（货担落地、挑起，卷轴取出、交出）从这段手势的起播世界时间数 tick（WIRING.md 第 5 节）。
 * 起播时间读 {@link MobAnimationServer#snapshot} 里这段剪辑的请求；手势被挨打作废、迟迟不起播的，到点照样换，
 * 免得货担悬着。告辞的几段手势按顺序一 tick 点一个，全播完才放他走远。
 */
final class FameActs {
    static final String NAMESPACE = "kizuna_players_animation_mobs.";
    static final String SKELETON = NAMESPACE + "skeleton.player";
    static final String CALM = NAMESPACE + "calm";
    static final String IDLE = NAMESPACE + "idle.";
    static final String GESTURE = NAMESPACE + "gesture.";
    /** 扶担走：只右臂的覆盖层，走动期间剧情自己挂着（活计控制器走动时不播）。 */
    static final String CARRY = "idle_fame_admirer_carry";
    /** 道具在手势里换手的那一刻（从这段手势起播算，WIRING.md 第 5 节）。 */
    static final int ARRIVE_RELEASE = 38;
    /** 卸担起播几刻后收掉扶担走（淡入约三刻）。 */
    static final int CARRY_OVERLAP = 4;
    static final int PRESENT_GRAB = 25;
    static final int PRESENT_RELEASE = 66;
    static final int FAREWELL_GRAB = 21;
    /** 赏金客左手：亮榜这一段纸不穿身（17～31、65～75 刻榜文卷在手心里，只有展开的模型，不显示）；掂钱。 */
    static final int POSTER_SHOW = 32;
    static final int POSTER_STOW = 64;
    static final int CASH_SHOW = 13;
    static final int CASH_STOW = 38;
    /** 赏金客的刀一路提在手里，转敌对时从提刀站抬成战斗架势。 */
    static final String HUNTER_RAISE = "gesture_react_hunter_raise";
    private static final String SHOULDER = "fame_admirer_farewell";
    /** 掂钱入怀、认栽退走的末帧比基准往后挪了这么多（格）；播完把实体挪过去，免得跳回原处。 */
    static final double POCKET_BACK = 1.4 / 16;
    static final double YIELD_BACK = 2.6 / 16;
    /** 苦主接过东西：第几刻到他右手上、第几刻揣进怀里。 */
    static final int TAKE_GRAB = 12;
    static final int TAKE_STOW = 36;
    /** 苦主被赶走，踉跄退开的末帧比基准往后挪了这么多（格）。 */
    static final double DRIVEN_BACK = 4.4 / 16;
    /** PA-Mobs 挨打后按打斗算的时长（MobIdlePoses.HURT_COMBAT_TICKS）。 */
    private static final int HURT_COMBAT = 60;
    /** 到场那一下等活计摆好再做，最多等这么久（PA-Mobs 停步 20 刻起摆，进入段 11 刻）。 */
    private static final int WORK_LIMIT = 60;
    /** 告辞的几段手势无论如何最多等这么久就放人走。 */
    private static final int LEAVE_LIMIT = 30 * 20;
    /** 货担在地上时头最多偏离身子这么多度（身子不动，挑担时手才扣得回原处）。 */
    private static final float HEAD_SPAN = 60;
    private static final float DEGREES_PER_RADIAN = (float) (180 / Math.PI);
    private static final float FACING_OFFSET = 90;

    /** 一处要在某段手势起播后第几 tick 做的事。 */
    private static final class Cue {
        private final String clip;
        private final long since;
        private final int at;
        private final Consumer<Mob> action;
        /** 只在手势真播着时才做（手势落空就算了，免得没动作手里凭空多样东西）。 */
        private final boolean shown;

        private Cue(String clip, long since, int at, Consumer<Mob> action, boolean shown) {
            this.clip = clip;
            this.since = since;
            this.at = at;
            this.action = action;
            this.shown = shown;
        }
    }

    /** 一位访客正在走的戏：排着的手势、要换道具的时刻、播完以后要做的事。 */
    private static final class Act {
        private final Deque<String> gestures = new ArrayDeque<>();
        private final List<Cue> cues = new ArrayList<>();
        private long lastCalled = -1;
        private long notBefore;
        /** 到场手势等着接的活计循环：从 workSince 起播过、或等过了 {@link #WORK_LIMIT} 才点手势；不等为 null。 */
        private String work;
        private long workSince;
        private long leaveSince = -1;
        private Consumer<Mob> then;
        private Float body;
    }

    private static final Map<UUID, Act> ACTS = new HashMap<>();
    /** 访客最近一次挨打的世界时间（不论谁打的、打没打掉血）。 */
    private static final Map<UUID, Long> HURT = new HashMap<>();

    private FameActs() { }

    static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(FameActs::tick);
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (entity instanceof Mob && entity.entityTags().contains(SKELETON)) {
                HURT.put(entity.getUUID(), entity.level().getGameTime());
            }
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> HURT.remove(entity.getUUID()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            ACTS.clear();
            HURT.clear();
        });
    }

    static String work(Visitor visitor) {
        return "fame_" + visitor.key;
    }

    static String gestureClip(Visitor visitor, String act) {
        return "gesture_" + work(visitor) + "_" + act;
    }

    /** 本附属点名的 24 段剪辑（启动核对和 GameTest 用）。 */
    static List<String> clips() {
        var clips = new ArrayList<String>();
        for (Visitor visitor : Visitor.values()) {
            String idle = "idle_" + work(visitor);
            clips.add(idle + "_enter");
            clips.add(idle);
            clips.add(idle + "_exit");
            for (String act : acts(visitor)) {
                clips.add(gestureClip(visitor, act));
            }
        }
        clips.add(CARRY);
        return clips;
    }

    static List<String> acts(Visitor visitor) {
        return switch (visitor) {
            case CHALLENGER -> List.of("arrive", "talk", "concede", "triumph", "farewell");
            case BOUNTY_HUNTER -> List.of("arrive", "talk", "pocket", "yield", "farewell");
            case ADMIRER -> List.of("arrive", "talk", "present", "farewell");
            case AGGRIEVED -> List.of("arrive", "talk", "take", "relent", "driven");
        };
    }

    // ---- 剧情这边调的几处 ----

    /**
     * 刚生成、还在走来：各自的皮肤和玩家骨架；卫道士这类不是村民的要打 calm 才有平和待机；行商挑担走，赏金客提刀走。
     * 三位站着做的手势末帧都是自己活计循环的首帧：播完直接接着做活计，不在垂手站干站。
     */
    static void cast(Mob guest, Visitor visitor) {
        StorySkins.dress(guest, work(visitor));
        guest.addTag(MobIdlePoses.WORK_AFTER_GESTURE_TAG);
        if (!(guest instanceof AbstractVillager)) {
            guest.addTag(CALM);
        }
        if (visitor == Visitor.ADMIRER) {
            FamePack.carry(guest);
            MobAnimationServer.repeat(guest, CARRY);
        }
        if (visitor == Visitor.BOUNTY_HUNTER) {
            FameArms.arm(guest);
            HumanoidReactions.raises(guest, HUNTER_RAISE);
        }
    }

    /**
     * 走到了：先摆上自己的活计，再从活计里做到场那一下（首尾都在活计循环首帧）。行商例外：卸担的首帧是挑担站，
     * 到了就点，第 38 tick 货担落地，播完直接掸货。赏金客亮榜那一下左手举着榜文。
     */
    static void arrive(Mob guest, Visitor visitor) {
        arrive(guest, visitor, "arrive");
    }

    /** 同上，到场那一下换成他自己的另一段：私下请来的赏金客手里没有榜文，只隔空点人。 */
    static void arrive(Mob guest, Visitor visitor, String opening) {
        var act = act(guest);
        if (visitor == Visitor.ADMIRER) {
            // 扶担走留到卸担盖满了再收，中间不垂手。
            cue(guest, act, gestureClip(visitor, "arrive"), CARRY_OVERLAP, mob -> MobAnimationServer.stop(mob, CARRY));
            cue(guest, act, gestureClip(visitor, "arrive"), ARRIVE_RELEASE, FameActs::putDown);
        } else {
            act.work = "idle_" + work(visitor);
            act.workSince = guest.level().getGameTime();
        }
        if (visitor == Visitor.BOUNTY_HUNTER && opening.equals("arrive")) {
            String clip = gestureClip(visitor, "arrive");
            show(guest, act, clip, POSTER_SHOW, FameArms::showPoster);
            cue(guest, act, clip, POSTER_STOW, FameArms::stow);
        }
        guest.addTag(IDLE + work(visitor));
        act.gestures.add(work(visitor) + "_" + opening);
    }

    /** 玩家又来搭话（重给选项）：说话那一下。 */
    static void talk(Mob guest, Visitor visitor) {
        act(guest).gestures.add(work(visitor) + "_talk");
    }

    /** 一次性手势：挑战者认栽、得意。 */
    static void gesture(Mob guest, Visitor visitor, String name) {
        var act = act(guest);
        settleDown(guest, act);
        act.gestures.add(work(visitor) + "_" + name);
    }

    /** 打完回到原地：重新摆上活计（认栽、得意、认栽退走的首尾都在活计循环首帧）。 */
    static void settle(Mob guest, Visitor visitor) {
        guest.addTag(IDLE + work(visitor));
    }

    /** 切磋、动手前撤掉活计（打斗时控制器本来也会停，撤掉免得打完又摆回去）。 */
    static void unsettle(Mob guest, Visitor visitor) {
        var act = ACTS.get(guest.getUUID());
        if (act != null && act.work != null) {
            // 没等活计摆好就动手：到场那一下不做了，免得打完才报名。
            act.gestures.clear();
            act.work = null;
        }
        if (visitor == Visitor.BOUNTY_HUNTER) {
            // 亮到一半就动手：榜文收起来，后面的换手也不做了。
            if (act != null) {
                act.cues.clear();
            }
            FameArms.stow(guest);
        }
        guest.removeTag(IDLE + work(visitor));
    }

    /** 行商捧卷献货：第 25 tick 卷轴到他手上，第 66 tick 交出去（玩家那份已经由买卖进了背包）。 */
    static void present(Mob guest, ItemStack scroll) {
        var act = act(guest);
        String clip = gestureClip(Visitor.ADMIRER, "present");
        var shown = scroll.copyWithCount(1);
        cue(guest, act, clip, PRESENT_GRAB, mob -> {
            mob.setItemSlot(EquipmentSlot.MAINHAND, shown.copy());
            mob.setDropChance(EquipmentSlot.MAINHAND, 0F);
        });
        cue(guest, act, clip, PRESENT_RELEASE, mob -> mob.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY));
        act.gestures.add(work(Visitor.ADMIRER) + "_present");
    }

    /** 苦主接过还他的书、赔他的钱：双手接住看一眼，揣进怀里。 */
    static void take(Mob guest, ItemStack given) {
        var act = act(guest);
        settleDown(guest, act);
        String clip = gestureClip(Visitor.AGGRIEVED, "take");
        var shown = given.copyWithCount(1);
        show(guest, act, clip, TAKE_GRAB, mob -> {
            mob.setItemSlot(EquipmentSlot.MAINHAND, shown.copy());
            mob.setDropChance(EquipmentSlot.MAINHAND, 0F);
        });
        cue(guest, act, clip, TAKE_STOW, mob -> mob.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY));
        act.gestures.add(work(Visitor.AGGRIEVED) + "_take");
    }

    /** 苦主被赶走：连退两步，回手指一下；播完把人挪到退到的地方。 */
    static void driven(Mob guest) {
        var act = act(guest);
        settleDown(guest, act);
        String clip = gestureClip(Visitor.AGGRIEVED, "driven");
        show(guest, act, clip, length(clip), mob -> backOff(mob, DRIVEN_BACK));
        act.gestures.add(work(Visitor.AGGRIEVED) + "_driven");
    }

    /** 赏金客收钱：左手托着铜钱串掂两下、揣进怀里，最后退一步。 */
    static void pocket(Mob guest) {
        var act = act(guest);
        String clip = gestureClip(Visitor.BOUNTY_HUNTER, "pocket");
        show(guest, act, clip, CASH_SHOW, FameArms::showCash);
        cue(guest, act, clip, CASH_STOW, FameArms::stow);
        cue(guest, act, clip, length(clip), mob -> backOff(mob, POCKET_BACK));
        act.gestures.add(work(Visitor.BOUNTY_HUNTER) + "_pocket");
    }

    /**
     * 告辞：前面排着的手势做完，再做告辞那一下（行商第 21 tick 挑起货担），全播完撤掉活计、交给 {@code then} 走远。
     * 赏金客认栽退走（{@code yielded}）不再回头一瞥，退完两步就走。
     */
    static void leave(Mob guest, Visitor visitor, boolean yielded, Consumer<Mob> then) {
        var act = act(guest);
        settleDown(guest, act);
        if (yielded) {
            String clip = gestureClip(visitor, "yield");
            cue(guest, act, clip, length(clip), mob -> backOff(mob, YIELD_BACK));
            act.gestures.add(work(visitor) + "_yield");
        } else if (visitor != Visitor.AGGRIEVED) {
            // 苦主没有通用的告辞：接过东西、叹气作罢、踉跄退开，怎么收场由调用方先点好。
            if (visitor == Visitor.ADMIRER) {
                cue(guest, act, gestureClip(visitor, "farewell"), FAREWELL_GRAB, FameActs::pickUp);
            }
            act.gestures.add(work(visitor) + "_farewell");
        }
        act.leaveSince = guest.level().getGameTime();
        act.then = then;
    }

    /** 刚挨过打的 3 秒里 PA 按打斗算，排着的手势会作废：等这一阵过去再点。 */
    private static void settleDown(Mob guest, Act act) {
        Long hurt = HURT.get(guest.getUUID());
        if (hurt != null) {
            act.notBefore = Math.max(act.notBefore, hurt + HURT_COMBAT + 1);
        }
    }

    /** 这位是不是在做告辞的手势（还没开始走远）。 */
    static boolean leaving(Mob guest) {
        var act = ACTS.get(guest.getUUID());
        return act != null && act.then != null;
    }

    /** 下线、被清场：不做戏，道具收好。 */
    static void drop(UUID guest) {
        ACTS.remove(guest);
    }

    /** 测试用：这位还有没点出去的手势、没到的换手时刻。 */
    static boolean busy(Mob guest) {
        var act = ACTS.get(guest.getUUID());
        return act != null && (!act.gestures.isEmpty() || !act.cues.isEmpty() || act.then != null);
    }

    // ---- 每 tick ----

    private static void tick(MinecraftServer server) {
        for (var entry : List.copyOf(ACTS.entrySet())) {
            Mob guest = find(server, entry.getKey());
            if (guest == null || !guest.isAlive()) {
                ACTS.remove(entry.getKey());
                if (guest == null && entry.getValue().then != null) {
                    // 告辞的手势没做完，看他的人就走了、那一片正在卸载：不留他在那儿。
                    server.getAllLevels().forEach(level -> HumanoidVisitors.depart(level, entry.getKey()));
                }
                continue;
            }
            if (step(guest, entry.getValue())) {
                ACTS.remove(entry.getKey());
            }
        }
    }

    /** 推进一 tick；这位的戏演完了返回 true。 */
    private static boolean step(Mob guest, Act act) {
        long now = guest.level().getGameTime();
        if (act.work != null && (now >= act.workSince + WORK_LIMIT || started(guest, act.work, act.workSince) >= 0)) {
            act.work = null;
        }
        // 同一 tick 点的手势 PA 按名字排；要按排的先后播，一 tick 只点一个，等上一个被 PA 读走。
        // 挑担作别的末帧是挑担站：前面的手势播完、活计撤掉再点，免得播完闪回活计循环。
        boolean shouldering = SHOULDER.equals(act.gestures.peek());
        if (!act.gestures.isEmpty() && act.work == null && act.lastCalled < now && now >= act.notBefore
                && !(shouldering && MobIdlePoses.gesturing(guest))
                && guest.entityTags().stream().noneMatch(tag -> tag.startsWith(GESTURE))) {
            if (shouldering) {
                guest.removeTag(IDLE + work(Visitor.ADMIRER));
            }
            guest.addTag(GESTURE + act.gestures.poll());
            act.lastCalled = now;
        }
        // 手势没起播就落空了（挨打作废、剪辑缺了）：排着的都点完、PA 也不在播了，到点照样换道具，免得货担悬着。
        boolean idle = act.gestures.isEmpty() && act.lastCalled < now && !MobIdlePoses.gesturing(guest)
                && guest.entityTags().stream().noneMatch(tag -> tag.startsWith(GESTURE));
        for (Cue cue : List.copyOf(act.cues)) {
            long start = started(guest, cue.clip, cue.since);
            boolean due = start >= 0 ? now >= start + cue.at
                    : idle && now >= cue.since + cue.at || now >= cue.since + LEAVE_LIMIT;
            if (due) {
                act.cues.remove(cue);
                if (start >= 0 || !cue.shown) {
                    cue.action.accept(guest);
                }
            }
        }
        // 挨了打在跑、在走远的人不按落担的朝向站：每刻把身子拧回去，他就在原地打滑。
        if (act.body != null && !HumanoidReactions.busy(guest) && !HumanoidVisitors.withdrawing(guest)) {
            hold(guest, act.body);
        }
        if (act.then == null) {
            return act.gestures.isEmpty() && act.cues.isEmpty() && act.body == null;
        }
        boolean played = act.gestures.isEmpty() && act.cues.isEmpty() && act.lastCalled < now
                && guest.entityTags().stream().noneMatch(tag -> tag.startsWith(GESTURE))
                && !MobIdlePoses.gesturing(guest);
        if (played || now - act.leaveSince >= LEAVE_LIMIT) {
            act.cues.stream().filter(cue -> !cue.shown).forEach(cue -> cue.action.accept(guest));
            act.cues.clear();
            guest.entityTags().stream().filter(tag -> tag.startsWith(IDLE + "fame_")).toList()
                    .forEach(guest::removeTag);
            if (FamePack.isDown(guest)) {
                pickUp(guest);
            }
            if (guest.getMainHandItem().is(FamePack.PACK)) {
                MobAnimationServer.repeat(guest, CARRY);
            }
            act.then.accept(guest);
            return true;
        }
        return false;
    }

    /** 这段剪辑从 since 起的起播世界时间；还没起播返回 -1。 */
    private static long started(Mob guest, String clip, long since) {
        long found = -1;
        for (var request : MobAnimationServer.snapshot(guest)) {
            if (request.hasPlay() && request.getPlay().getAnimationId().equals(clip)
                    && request.getPlay().getStartTick() >= since) {
                found = Math.max(found, request.getPlay().getStartTick());
            }
        }
        return found;
    }

    private static void cue(Mob guest, Act act, String clip, int at, Consumer<Mob> action) {
        act.cues.add(new Cue(clip, Math.max(guest.level().getGameTime(), act.notBefore), at, action,
                false /* shown */));
    }

    /** 同 {@link #cue}，但手势没起播就不做：往手里拿东西用这个。 */
    private static void show(Mob guest, Act act, String clip, int at, Consumer<Mob> action) {
        act.cues.add(new Cue(clip, Math.max(guest.level().getGameTime(), act.notBefore), at, action,
                true /* shown */));
    }

    private static Act act(Mob guest) {
        return ACTS.computeIfAbsent(guest.getUUID(), id -> new Act());
    }

    private static int length(String clip) {
        return MobClipIndex.ticks(clip).orElse(0);
    }

    // ---- 货担、朝向 ----

    private static void putDown(Mob guest) {
        // 落地那一刻的身体朝向就是货担的朝向；担子在地上期间身子不转，头可以转。
        float body = guest.getYRot();
        guest.setYBodyRot(body);
        FamePack.putDown(guest, body);
        act(guest).body = body;
    }

    private static void pickUp(Mob guest) {
        FamePack.pickUp(guest);
        var act = ACTS.get(guest.getUUID());
        if (act != null) {
            act.body = null;
        }
    }

    /** 货担在地上：身子定在落担的朝向，头朝来人转、最多偏 60°。 */
    static void look(Mob guest, Vec3 target) {
        var act = ACTS.get(guest.getUUID());
        double dx = target.x - guest.getX();
        double dz = target.z - guest.getZ();
        float yaw = Mth.wrapDegrees((float) (Math.atan2(dz, dx) * DEGREES_PER_RADIAN) - FACING_OFFSET);
        if (act == null || act.body == null) {
            guest.setYRot(yaw);
            guest.setYBodyRot(yaw);
            guest.setYHeadRot(yaw);
            return;
        }
        float span = Mth.clamp(Mth.wrapDegrees(yaw - act.body), -HEAD_SPAN, HEAD_SPAN);
        guest.setYHeadRot(act.body + span);
    }

    static boolean packDown(Mob guest) {
        var act = ACTS.get(guest.getUUID());
        return act != null && act.body != null;
    }

    private static void hold(Mob guest, float body) {
        guest.setYRot(body);
        guest.setYBodyRot(body);
        float span = Mth.clamp(Mth.wrapDegrees(guest.getYHeadRot() - body), -HEAD_SPAN, HEAD_SPAN);
        guest.setYHeadRot(body + span);
    }

    /** 往身后（朝向的反方向）挪这么多格。 */
    private static void backOff(Mob guest, double back) {
        var forward = Vec3.directionFromRotation(0, guest.getYRot());
        guest.setPos(guest.getX() - forward.x * back, guest.getY(), guest.getZ() - forward.z * back);
    }

    private static Mob find(MinecraftServer server, UUID id) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.getEntity(id) instanceof Mob mob) {
                return mob;
            }
        }
        return null;
    }
}
