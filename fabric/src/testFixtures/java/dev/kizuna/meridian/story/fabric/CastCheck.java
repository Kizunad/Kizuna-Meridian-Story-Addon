package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

/**
 * 逐人验收（任务书 V012-G 三、验证）：每位剧情人物一条 GameTest，用这里两样——
 * {@link #spawnedUnseen} 核他进世界那一刻没有玩家看得见（远处走来、或站位本来就没人看得见），
 * {@link #hit} 打他一下，照他挂的配置在 {@link #REACT_TICKS} 刻内动起来（求饶、逃、还手），不再站着。
 */
final class CastCheck {
    /** 挨打以后几刻内要进入反应。 */
    static final int REACT_TICKS = 40;

    /** 人进世界那一刻：在哪、最近的玩家多远、有没有玩家看得见。 */
    record Spawn(Vec3 at, double nearest, boolean seen) { }

    private static final Map<UUID, Spawn> SPAWNS = new ConcurrentHashMap<>();
    private static final Map<UUID, List<HumanoidReactions.Phase>> PHASES = new ConcurrentHashMap<>();

    static {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Mob mob) {
                // 只记头一次进世界（区块卸了再载入不算登场）。
                SPAWNS.computeIfAbsent(mob.getUUID(), id -> {
                    var nearest = level.getNearestPlayer(mob, -1);
                    return new Spawn(mob.position(), nearest == null ? Double.MAX_VALUE : nearest.distanceTo(mob),
                            HumanoidVisitors.seen(level, mob.blockPosition()));
                });
            }
        });
        HumanoidReactions.CHANGED.register((mob, phase, attacker) -> phases(mob).add(phase));
    }

    private CastCheck() { }

    /** 测试开头调一次，在剧情请人之前把监听挂上。 */
    static void watch() { }

    /** 他进世界那一刻没有玩家看得见。 */
    static void spawnedUnseen(GameTestHelper test, Mob mob, String who) {
        var spawn = SPAWNS.get(mob.getUUID());
        test.assertTrue(spawn != null, who + "进世界时没记到（监听挂晚了？）");
        test.assertTrue(!spawn.seen(), who + "当着玩家的面冒出来：生成在 " + spawn.at() + "，最近的玩家相距 "
                + String.format("%.1f", spawn.nearest()));
    }

    static Spawn spawn(Mob mob) {
        return SPAWNS.get(mob.getUUID());
    }

    /**
     * 核他挂的是 {@code profile}，打他一下，{@link #REACT_TICKS} 刻内照配置进入反应，之后跑 {@code then}。
     * 求饶后逃的再打一下要逃。
     */
    static void hit(GameTestHelper test, ServerPlayer player, Mob mob, String profile, String who, Runnable then) {
        var expected = HumanoidReactions.profile(profile).orElseThrow(() -> new AssertionError("没登记 " + profile));
        var actual = HumanoidReactions.profileOf(mob);
        test.assertTrue(actual.filter(expected::equals).isPresent(),
                who + "挂的反应不是 " + profile + "：" + actual.orElse(null));
        int before = phases(mob).size();
        strike(player, mob);
        var first = switch (expected.kind()) {
            case FIGHT -> HumanoidReactions.Phase.FIGHTING;
            case FLEE -> HumanoidReactions.Phase.FLEEING;
            case PLEAD, PLEAD_THEN_FLEE, GUARD_PLEAD -> HumanoidReactions.Phase.PLEADING;
        };
        long start = test.getTick();
        test.runAfterDelay(REACT_TICKS, () -> {
            var seen = since(mob, before);
            test.assertTrue(seen.contains(first), who + "挨打 " + REACT_TICKS + " 刻内没" + label(first) + "：反应 "
                    + seen + "，忙 " + HumanoidReactions.busy(mob) + "，目标 " + mob.getTarget() + "（自第 " + start
                    + " 刻）");
            if (first == HumanoidReactions.Phase.FIGHTING) {
                test.assertTrue(mob.getTarget() == player, who + "还手没盯上打他的人：" + mob.getTarget());
            }
            if (expected.kind() == HumanoidReactions.Kind.PLEAD_THEN_FLEE
                    || expected.kind() == HumanoidReactions.Kind.GUARD_PLEAD) {
                int again = phases(mob).size();
                strike(player, mob);
                test.runAfterDelay(REACT_TICKS, () -> {
                    test.assertTrue(since(mob, again).contains(HumanoidReactions.Phase.FLEEING),
                            who + "求过饶再挨打没逃：" + since(mob, again));
                    then.run();
                });
                return;
            }
            then.run();
        });
    }

    /**
     * 这一下同时让剧情收场的人（抖出假签的庄家、被搜走行李的老人）：打一下，{@link #REACT_TICKS} 刻内正在撤走，
     * 并且已经挪开 {@code moved} 格，不站着。四周地面要先撑起来（{@link WalkInGround}），不然实体不跑。
     */
    static void hitAndLeaves(GameTestHelper test, ServerPlayer player, Mob mob, String who, double moved,
                             Runnable then) {
        var from = mob.position();
        strike(player, mob);
        test.runAfterDelay(REACT_TICKS, () -> {
            double gone = mob.position().distanceTo(from);
            test.assertTrue(mob.isRemoved() || HumanoidVisitors.withdrawing(mob) && gone >= moved, who + "挨打 "
                    + REACT_TICKS + " 刻内没走开：在撤 " + HumanoidVisitors.withdrawing(mob) + "，挪了 " + gone
                    + " 格，关 AI " + mob.isNoAi());
            then.run();
        });
    }

    /** 走着又挨了打以后，{@link #REACT_TICKS} 刻内至少挪开这么多格。 */
    private static final double RAN = 3;

    /**
     * 头一下让剧情从容收场的人（坏签的黑店掌柜）：先照 {@link #hitAndLeaves} 走开，且是走不是逃；
     * 走着再挨一下就得跑起来，不许边挨打边踱步（orch 12-20）。
     */
    static void hitLeavesThenFlees(GameTestHelper test, ServerPlayer player, Mob mob, String who, double moved,
                                   Runnable then) {
        hitAndLeaves(test, player, mob, who, moved, () -> {
            test.assertTrue(!mob.isRemoved() && !HumanoidVisitors.fleeing(mob), who + "头一下就逃了或没了，没有从容走开");
            strike(player, mob);
            test.assertTrue(HumanoidVisitors.fleeing(mob), who + "走着又挨了打，没改成逃");
            var from = mob.position();
            test.runAfterDelay(REACT_TICKS, () -> {
                double gone = mob.position().distanceTo(from);
                test.assertTrue(mob.isRemoved() || HumanoidVisitors.fleeing(mob) && gone >= RAN, who + "走着又挨打 "
                        + REACT_TICKS + " 刻内没跑开：只挪了 " + gone + " 格，人在 " + mob.blockPosition());
                then.run();
            });
        });
    }

    /** 剧情自己接手还手的人（寻仇少年这类，没挂通用配置）：打一下，{@link #REACT_TICKS} 刻内盯上打他的人。 */
    static void hitAndTargeted(GameTestHelper test, ServerPlayer player, Mob mob, String who, Runnable then) {
        strike(player, mob);
        test.runAfterDelay(REACT_TICKS, () -> {
            test.assertTrue(mob.getTarget() == player && !mob.isNoAi(), who + "挨打 " + REACT_TICKS
                    + " 刻内没还手：目标 " + mob.getTarget() + "，关 AI " + mob.isNoAi());
            then.run();
        });
    }

    private static String label(HumanoidReactions.Phase phase) {
        return switch (phase) {
            case FIGHTING -> "还手";
            case FLEEING -> "逃";
            case PLEADING -> "求饶";
            default -> phase.name();
        };
    }

    private static List<HumanoidReactions.Phase> since(Mob mob, int from) {
        var all = List.copyOf(phases(mob));
        return all.subList(Math.min(from, all.size()), all.size());
    }

    private static List<HumanoidReactions.Phase> phases(Mob mob) {
        return PHASES.computeIfAbsent(mob.getUUID(), id -> java.util.Collections.synchronizedList(new ArrayList<>()));
    }

    /**
     * 玩家照真打那样近身打一下：先过各剧情的近身回调（和收包时一样），回调放行才走原版近身攻击。
     * 剧情拦下近身的（掀桌、散市、比试……）也得让人有反应，这里不替它补。
     */
    static void strike(ServerPlayer player, Mob mob) {
        mob.invulnerableTime = 0;
        var result = AttackEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND,
                mob, null);
        if (result == InteractionResult.PASS) {
            player.attack(mob);
        }
    }
}
