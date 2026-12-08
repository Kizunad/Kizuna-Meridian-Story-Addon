package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.server.TechniqueCastEnded;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric.DamageEvent;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

/**
 * 第二席姜照砚坐镇山洞外石坪。场地、到场、约战与收场照 {@link WuxiaSeat}：有江湖布局的世界取布局里石坪的中心，
 * 没有布局的老世界退到定白苇馆的那口村钟东南。约战只认坐第三席的人；她不说规矩，开场只说一句等你先动。
 * <p>
 * 她的打法：她不先出手。你挥空一下、打一下或一式收势以后，{@link #LUNGE} 刻她抢一步贴身一掌。这一掌被你的守式或原版盾接住，
 * 接下来一小段窗口（首测 20 刻，随她的成长分档收紧，见 {@link SeatRules}）内你打中她，算一着「反抢」；三着反抢为胜。她那一掌打实算输。窗口以外打她，她侧身让开，伤害不落。
 * 手臂体力用 Human 现成的守式耐力：一直举着架子会被正式扣掉，耗尽就破防禁守，破防以后她下一次抢步就打得实。
 * 抢步看的是本人真实的挥手（客户端的挥手包，功法施放中的挥手被宿主拦下）和施放结束的回执；收起守式不算收势。
 */
final class WuxiaTerrace extends WuxiaSeat<WuxiaTerrace.Match> {
    /** 没有布局的老世界：退到村钟东南约 10 格（东、南各 7 格）。 */
    static final int FALLBACK = 7;
    /** 石坪半径与上下高差：出了这个范围算退出。 */
    static final int ARENA = 8;
    private static final int ELEVATION = 4;
    static final Ground GROUND = new Ground(Master.JIANG_ZHAOYAN, "wuxia_terrace",
            new Vec3i(FALLBACK, 0, FALLBACK), ARENA, ELEVATION);
    /**
     * 你收势以后隔这么久她抢一步出掌。设计稿写 10 刻；Human 的通用守式起架要 8 刻、收架后还要缓几刻，反抢以后 10 刻内
     * 架不起来，首测先放到 20 刻（待试玩再调）。
     */
    static final int LUNGE = 20;
    // 接住她一掌以后多久之内打中她算一着反抢：在 meridian-story-seats.toml 里按她的成长分档（首测 20 刻），开场时定下。
    /** 三着反抢为胜。 */
    static final int TOUCHES = 3;
    /** 她出掌以后这么久还没落到人身上（人退开了），算落空。 */
    private static final int REACH_GRACE = 2;
    /** 她那一掌落在哪、多重（原版血量，同生人来客的一击）。 */
    private static final String PALM_PART = "chest";
    private static final float PALM = 2.0F;
    /** 抢步贴到离本人这么近。 */
    private static final double CLOSE = 1.2;

    static final class Match extends WuxiaSeat.Bout {
        private int lungeAt = NEVER;
        private int reachBy = NEVER;
        private int openUntil = NEVER;
        /** 本人最近举过的守式；它结束时不算收势。 */
        private String guardCast = "";

        private Match(ServerPlayer challenger, Mob master, BlockPos post) {
            super(challenger, master, post, GROUND);
        }

        private boolean open() {
            return ticks <= openUntil;
        }
    }

    WuxiaTerrace(WuxiaRecord records) {
        super(records, GROUND, "terrace");
    }

    @Override
    void register() {
        super.register();
        TechniqueFabric.CAST_ENDED.register(this::castEnded);
    }

    /** 测试与调试：把石坪定在这里（覆盖已定的）。 */
    static void assign(net.minecraft.server.level.ServerLevel level, BlockPos center) {
        GROUND.assign(level, center);
    }

    /** 接住她一掌以后，反抢的窗口还开着。 */
    boolean window(UUID challenger) {
        var match = matches.get(challenger);
        return match != null && match.open();
    }

    /** 她已经定了要抢步（本人刚收势）。 */
    boolean poised(UUID challenger) {
        var match = matches.get(challenger);
        return match != null && match.lungeAt != NEVER;
    }

    // ---- 收势 ----

    /** 本人的主手真实挥了一下（挥空或打中都算），服务端收到挥手包以后调。 */
    void swung(ServerPlayer player) {
        Optional.ofNullable(matches.get(player.getUUID())).ifPresent(match -> prime(match, "挥手"));
    }

    private void castEnded(TechniqueCastEnded event) {
        // 一式收势：本人的施放结束了。收起守式不算，那是在等她。
        var match = matches.get(event.entityUuid());
        if (match != null && !event.castId().equals(match.guardCast)) {
            prime(match, "收势");
        }
    }

    private static void prime(Match match, String why) {
        // 她已经要抢、或者这一掌还没落定时，不另起一回。
        if (match.outcome != null || match.lungeAt != NEVER || match.reachBy != NEVER) {
            return;
        }
        match.note(why);
        match.lungeAt = match.ticks + LUNGE;
    }

    // ---- 打法 ----

    @Override
    Match begin(ServerPlayer player, Mob actor, BlockPos post) {
        return new Match(player, actor, post);
    }

    @Override
    boolean allowHit(Match match, LivingEntity target, DamageSource source) {
        // 窗口以外打她：她侧身让开，伤害不落，也不算一着。
        if (!target.getUUID().equals(match.master) || match.open()) {
            return true;
        }
        match.note("让开");
        return false;
    }

    @Override
    void struck(Match match, DamageEvent event) {
        if (event.target().getUUID().equals(match.challenger)) {
            // 她那一掌：被守式或原版盾接住就开反抢的窗口；打实算输。
            match.reachBy = NEVER;
            if (event.input().guarded().isEmpty()) {
                match.note("她打实");
                match.outcome = Outcome.STRUCK;
                return;
            }
            match.note("接住");
            match.openUntil = match.ticks + match.tier.ticks(SeatRules.WINDOW);
            match.player().ifPresent(player -> narrate(player, "terrace.caught"));
            return;
        }
        // 窗口里打中她：一着反抢，这一回的窗口用掉了。
        match.note("反抢");
        match.openUntil = NEVER;
        match.touches++;
        if (match.touches >= TOUCHES) {
            match.outcome = Outcome.WON;
            return;
        }
        match.player().ifPresent(player -> narrate(player, "terrace.touch", match.touches, TOUCHES));
    }

    @Override
    void advance(Match match, ServerPlayer player, Mob mob) {
        // 记下本人最近举过的那一式守式：收架的回执可能晚一两刻才到，到时仍认得出。
        TechniqueFabric.service().activeGuard(player.getUUID()).ifPresent(guard -> match.guardCast = guard.castId());
        if (match.reachBy != NEVER && match.ticks >= match.reachBy) {
            match.note("落空");
            match.reachBy = NEVER;
        }
        if (match.lungeAt == NEVER || match.ticks < match.lungeAt) {
            return;
        }
        match.lungeAt = NEVER;
        match.note(TechniqueFabric.service().activeGuard(player.getUUID()).isPresent() ? "抢步（架着）" : "抢步");
        match.reachBy = match.ticks + REACH_GRACE;
        close(mob, player, match);
        palm(mob, player);
    }

    /**
     * 贴身一掌：打在胸口正面（守式护得住的地方），剂量同生人来客的一击，走伤害的正式入口；够不着、看不见就落空。
     * 不用来客的随机部位，免得架子起了却被抽到腿上。
     */
    private static void palm(Mob mob, ServerPlayer player) {
        RivalDuel.face(mob, player);
        if (mob.isWithinMeleeAttackRange(player) && mob.hasLineOfSight(player)) {
            mob.swing(InteractionHand.MAIN_HAND);
            var source = player.damageSources().mobAttack(mob);
            VanillaDamageFabric.damageDirect(new VanillaDamageFabric.DirectDamage(player, source, PALM_PART,
                    VanillaDamageFabric.bodyHp(PALM)));
        }
        HumanoidVisitors.restrain(mob);
        mob.setPose(Pose.STANDING);
    }

    @Override
    void won(ServerPlayer player, Mob actor) {
        // 她认输以后指去榜首费听潮的河湾练武场：练武场这时定下（老世界从定石坪的那口钟算），方向从她脚下算。
        var level = player.level();
        WuxiaRiver.GROUND.settle(level, GROUND.origin(level));
        speak(actor, player, "terrace.next_seat", WuxiaRiver.GROUND.direction(level, actor.blockPosition()));
        super.won(player, actor);
    }

    /** 抢一步：贴到本人身前；贴过去会出石坪就原地出掌。 */
    private static void close(Mob mob, ServerPlayer player, Match match) {
        var from = player.position();
        var toward = mob.position().subtract(from).multiply(1, 0, 1);
        if (toward.lengthSqr() < 1.0E-4) {
            toward = player.getLookAngle().multiply(1, 0, 1);
        }
        if (toward.lengthSqr() < 1.0E-4) {
            return;
        }
        Vec3 at = from.add(toward.normalize().scale(CLOSE));
        var feet = BlockPos.containing(at);
        long dx = (long) feet.getX() - match.post.getX();
        long dz = (long) feet.getZ() - match.post.getZ();
        if (dx * dx + dz * dz > (long) ARENA * ARENA) {
            return;
        }
        mob.teleportTo(at.x, from.y, at.z);
    }
}
