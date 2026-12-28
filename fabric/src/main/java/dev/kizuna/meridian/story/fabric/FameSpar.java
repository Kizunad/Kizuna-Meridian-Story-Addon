package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.vanilla.fabric.LethalHitVeto;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric.DamageEvent;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

/**
 * 挑战者的切磋：点到为止。双方谁先亲手打中对方三下谁赢；切磋中谁也死不了（致命一击被拦下）。
 * 不借擂台，就地比：开打时以挑战者站的地方为圈心、半径 {@link #RING} 画圈，挑战者设活动范围不往圈外退。
 * 挑战者自己出了圈算他认输（玩家赢）；玩家自己出了圈、走开 16 格以上、有第三方伤到任一方、任一方不在了、玩家躲在他够不着的地方，都算没比完。
 */
final class FameSpar implements LethalHitVeto {
    /** 打中几下分胜负。 */
    static final int HITS = 3;
    /** 走开这么远算不比了。 */
    private static final double WALK_OFF = 16;
    /** 切磋圈半径（格），也是挑战者的活动范围。 */
    static final int RING = 12;
    /** 实体中心越过圈边这么多才算出圈：撤退目的地在圈内，走到时身子可能探出半格。 */
    static final double RING_SLACK = 1.5;
    /** 挑战者两次出手之间的刻数。 */
    private static final int STRIKE_INTERVAL = 30;

    enum Result { WON, LOST, LEFT }

    private static final class Bout {
        private final UUID player;
        private final UUID challenger;
        private final BlockPos center;
        private int landed;
        private int taken;
        private int ticks;
        private Result result;

        private Bout(UUID player, UUID challenger, BlockPos center) {
            this.player = player;
            this.challenger = challenger;
            this.center = center;
        }

        private boolean outside(LivingEntity entity) {
            // 水平距离，和活动范围一样不看高低。
            double dx = entity.getX() - (center.getX() + 0.5);
            double dz = entity.getZ() - (center.getZ() + 0.5);
            return Math.sqrt(dx * dx + dz * dz) > RING + RING_SLACK;
        }

        private boolean pair(LivingEntity target, LivingEntity attacker) {
            if (attacker == null) {
                return false;
            }
            UUID hurt = target.getUUID();
            UUID by = attacker.getUUID();
            return hurt.equals(player) && by.equals(challenger) || hurt.equals(challenger) && by.equals(player);
        }
    }

    private final Map<UUID, Bout> bouts = new HashMap<>();
    private final BiConsumer<ServerPlayer, Result> ended;

    FameSpar(BiConsumer<ServerPlayer, Result> ended) {
        this.ended = ended;
    }

    void register() {
        VanillaDamageFabric.registerDamageObserver(this::observe);
        LethalHitVeto.register(this);
        // 切磋里的这一下归切磋判，不另起挨打反应。
        dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.STRUCK.register((mob, attacker, source) ->
                involving(mob).filter(bout -> bout.pair(mob, attacker)).isPresent());
    }

    boolean active(UUID player) {
        return bouts.containsKey(player);
    }

    void open(ServerPlayer player, Mob challenger) {
        BlockPos center = challenger.blockPosition();
        bouts.put(player.getUUID(), new Bout(player.getUUID(), challenger.getUUID(), center));
        // 真气见底时 Humanoid 照评估撤退；设了活动范围，撤退只在圈里找退路（不然退出 16 格比试就作废）。
        challenger.setHomeTo(center, RING);
        // 先站着收了活计、摆开架势；到头一次出手（engage）才放开 AI，不然村民一开 AI 就自己走开。
    }

    /** 每刻：挑战者朝玩家出手；有结果就收场。 */
    void step(ServerPlayer player, Mob challenger) {
        Bout bout = bouts.get(player.getUUID());
        if (bout == null) {
            return;
        }
        if (bout.result == null && (!challenger.isAlive() || !player.isAlive()
                || bout.outside(player) || player.distanceTo(challenger) > WALK_OFF)) {
            bout.result = Result.LEFT;
        }
        if (bout.result == null && BoutEvasion.spoiled(challenger, player, !bout.outside(challenger))) {
            bout.result = Result.LEFT;
        }
        if (bout.result == null && bout.outside(challenger)) {
            // 用户 12-13 定：挑战者自己出圈算他认输。玩家出圈在上面先判，挑战者追出去不算。
            bout.result = Result.WON;
        }
        if (bout.result != null) {
            bouts.remove(player.getUUID());
            challenger.clearHome();
            HumanoidVisitors.restrain(challenger);
            challenger.setPose(net.minecraft.world.entity.Pose.STANDING);
            ended.accept(player, bout.result);
            return;
        }
        if (++bout.ticks % STRIKE_INTERVAL == 0) {
            HumanoidVisitors.engage(challenger, player);
        }
    }

    /** 玩家下线、死了：没比完。 */
    void abort(ServerPlayer player) {
        Bout bout = bouts.remove(player.getUUID());
        if (bout != null && player.level().getEntity(bout.challenger) instanceof Mob challenger) {
            challenger.clearHome();
        }
    }

    private Optional<Bout> involving(LivingEntity entity) {
        UUID id = entity.getUUID();
        var own = bouts.get(id);
        if (own != null) {
            return Optional.of(own);
        }
        return bouts.values().stream().filter(bout -> bout.challenger.equals(id)).findFirst();
    }

    private void observe(DamageEvent event) {
        var found = involving(event.target());
        if (found.isEmpty() || found.get().result != null) {
            return;
        }
        Bout bout = found.get();
        if (!bout.pair(event.target(), event.attacker())) {
            bout.result = Result.LEFT;
            return;
        }
        boolean byHand = event.source().getDirectEntity() == event.attacker();
        if (!byHand) {
            return;
        }
        if (event.target().getUUID().equals(bout.player)) {
            if (event.input().guarded().isEmpty() && ++bout.taken >= HITS) {
                bout.result = Result.LOST;
            }
        } else if (++bout.landed >= HITS) {
            bout.result = Result.WON;
        }
    }

    @Override
    public boolean protects(Hit hit) {
        // 切磋的两人互打不致死；胜负由伤害观察判。
        return involving(hit.target()).filter(bout -> bout.pair(hit.target(), hit.attacker())).isPresent();
    }

    @Override
    public void spared(Hit hit) {
        // 致命一击被拦下时伤害观察已经先记过这一下。
    }
}
