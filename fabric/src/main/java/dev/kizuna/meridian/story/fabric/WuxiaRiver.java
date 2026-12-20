package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastPractice;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.technique.server.TechniquePractice;
import dev.kizuna.meridian.technique.server.TechniqueService;
import dev.kizuna.meridian.technique.server.TechniqueState;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric.DamageEvent;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 第一席费听潮坐镇河湾练武场。场地、到场、约战与收场照 {@link WuxiaSeat}：有江湖布局的世界取布局里练武场的中心，
 * 没有布局的老世界退到村钟西南。约战只认坐第二席的人；约一次连打两场，同一在线日打完。
 * <p>
 * 他是持剑的玩家体型来客（陈恪那一类），学着寻隙剑谱里的两路剑式，按固定的三式组招：顿剑直刺、撤步回撩、顿剑直刺。
 * 每一式先退到起手处站定，再上前贴到够得着才出式（正式施放，打击由功法宿主结算）。
 * 第一场「见式」从 {@link #SEEN_DISTANCE} 格外起手，三式打完就换第二场，输赢都不动席次，只在记录里留下见过的节奏；
 * 第二场从 {@link #TRUE_DISTANCE} 格外起手，上前的路长，每一式的有效拍都晚一点到，照第一场的拍子躲的人会躲早。
 * <p>
 * 第二场里，他一式落下时被你化开——守式或原版盾接住（伤害结算里的守方事实），或错步躲开（功法服务记进你身体的有效闪避：
 * 你那一步的练招记录里记下了他）——之后一小段窗口（首测 20 刻，随他的成长分档收紧，见 {@link SeatRules}）内打中他算一着；三着为胜。他任一式打实你输。
 * 窗口以外打他，他让开，伤害不落。两场之间离场照常算退出。
 */
final class WuxiaRiver extends WuxiaSeat<WuxiaRiver.Match> {
    /** 没有布局的老世界：退到村钟西南（西、南各 7 格）。钟北三面有人，西 8 是白苇馆，东南是石坪。 */
    static final int FALLBACK = 7;
    /** 练武场半径与上下高差：他要从 6 格外起手，场子放大些。 */
    static final int ARENA = 10;
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story/wuxia");
    private static final int ELEVATION = 4;
    static final Ground GROUND = new Ground(Master.FEI_TINGCHAO, "wuxia_river",
            new Vec3i(-FALLBACK, 0, FALLBACK), ARENA, ELEVATION);
    static final String THRUST = "meridian_story:held_thrust";
    static final String LIFT = "meridian_story:back_lift";
    /** 固定三式组招。 */
    static final List<String> FORMS = List.of(THRUST, LIFT, THRUST);
    /** 第一场每式在这么远处起手。 */
    static final double SEEN_DISTANCE = 4;
    /** 第二场每式在这么远处起手。 */
    static final double TRUE_DISTANCE = 6;
    /** 贴到这么近才出式（两路剑式都够得着）。 */
    static final double REACH = 1.8;
    /** 贴近时差这么一点就算到了（浮点误差下停在够得着的边上，不再挪零点几毫米）。 */
    private static final double SLACK = 0.05;
    /** 上前时每刻走这么远。 */
    static final double STRIDE = 0.25;
    /**
     * 退到起手处以后站定这么久。错步冷却三秒、从收步算起，一式到下一式要留够这么长，每一式都错步才躲得过来；
     * 站定、上前、出式合起来一式约四秒。
     */
    static final int SETTLE = 36;
    /** 出式以后隔这么久才退下去起下一式（两路剑式起手加收势都在一秒内）。 */
    static final int FORM_TIME = 24;
    /** 两场之间歇这么久。 */
    static final int BREATHER = 40;
    // 化开以后多久之内打中他算一着：在 meridian-story-seats.toml 里按他的成长分档（首测 20 刻），开场时定下。
    /** 三着为胜。 */
    static final int TOUCHES = 3;
    /** 第一场、第二场。 */
    static final int SEEN = 1;
    static final int TRUE = 2;
    /** 剑式的档案等级照陈恪（第三项 NPC 起始等级）。 */
    private static final int PRACTICE_LEVEL = 4;

    private enum Step { RETREAT, ADVANCE, FORM }

    static final class Match extends WuxiaSeat.Bout {
        private int round = SEEN;
        private int form;
        private Step step = Step.RETREAT;
        private int stepAt;
        private int openUntil = NEVER;
        /** 已经认过的错步（按施放号），同一步只化开一次。 */
        private final Set<String> evasions = new HashSet<>();
        /** 他眼下这一式的施放号；收场时还在起手的就打断，不让收场以后还落一剑。 */
        private String formCast = "";
        private int seenLanded;
        private int seenParried;

        private Match(ServerPlayer challenger, Mob master, BlockPos post) {
            super(challenger, master, post, GROUND);
        }

        private boolean open() {
            return round == TRUE && ticks <= openUntil;
        }

        private double distance() {
            return round == SEEN ? SEEN_DISTANCE : TRUE_DISTANCE;
        }
    }

    WuxiaRiver(WuxiaRecord records) {
        super(records, GROUND, "river");
    }

    /** 测试与调试：把练武场定在这里（覆盖已定的）。 */
    static void assign(ServerLevel level, BlockPos center) {
        GROUND.assign(level, center);
    }

    /** 眼下是第几场；不在场返回空。 */
    Optional<Integer> round(UUID challenger) {
        return Optional.ofNullable(matches.get(challenger)).map(match -> match.round);
    }

    /** 化开以后的窗口还开着。 */
    boolean window(UUID challenger) {
        var match = matches.get(challenger);
        return match != null && match.open();
    }

    /** 他正上前、还没出式。测试按这个先起架。 */
    boolean advancing(UUID challenger) {
        var match = matches.get(challenger);
        return match != null && match.step == Step.ADVANCE;
    }

    /** 他眼下是第几式（0 起）、是不是刚出了式。测试按这个掐错步的时机。 */
    Optional<String> casting(UUID challenger) {
        var match = matches.get(challenger);
        if (match == null || match.step != Step.FORM) {
            return Optional.empty();
        }
        return Optional.of(FORMS.get(match.form));
    }

    // ---- 到场 ----

    @Override
    String reaction() {
        // 玩家体型的剑客不寻路：就地还手，不跑。
        return StoryReactions.DUELIST;
    }

    @Override
    Optional<? extends Mob> summon(ServerLevel level, BlockPos post, UUID identity, Component name) {
        // 玩家体型、持剑、学着两路剑式；物种照陈恪（大脑不接管，由比试驱动）。
        var form = new HumanoidVisitors.Guest<>(RivalSwordsman.type(), HumanoidTier.TRUE_QI);
        var arrived = HumanoidVisitors.arrive(level, post, identity, name, form);
        arrived.ifPresent(WuxiaRiver::equip);
        return arrived;
    }

    private static void equip(Mob master) {
        // 席位只在岗位实体在跑时请人，宿主照说接得上；万一认不出，这一场他不会剑也不崩服（12-10 陈恪那一次）。
        if (!StoryScrolls.hosted(master)) {
            LOGGER.warn("第一席费听潮 {} 到场时功法宿主还没认领，先不教剑", master.getUUID());
        } else {
            try {
                learnForms(master);
            } catch (TechniqueService.NoHostException lost) {
                LOGGER.warn("第一席费听潮 {} 学剑时功法宿主走了", master.getUUID());
            }
        }
        if (!master.getMainHandItem().is(Items.IRON_SWORD)) {
            master.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        }
    }

    private static void learnForms(Mob master) {
        var service = TechniqueFabric.service();
        var known = service.known(master.getUUID()).stream().map(entry -> entry.technique().getId()).toList();
        for (String id : List.of(THRUST, LIFT)) {
            if (!known.contains(id)) {
                service.learn(master.getUUID(), id);
            }
        }
        service.raisePractice(master.getUUID(), List.of(THRUST, LIFT), PRACTICE_LEVEL);
    }

    // ---- 打法 ----

    @Override
    Match begin(ServerPlayer player, Mob actor, BlockPos post) {
        return new Match(player, actor, post);
    }

    @Override
    boolean allowHit(Match match, LivingEntity target, DamageSource source) {
        // 打他只在第二场化开以后的窗口里落；别的时候他让开。
        if (!target.getUUID().equals(match.master) || match.open()) {
            return true;
        }
        match.note("让开");
        return false;
    }

    @Override
    void struck(Match match, DamageEvent event) {
        if (event.target().getUUID().equals(match.challenger)) {
            // 他一式落下：被守式或盾接住算化开；第二场打实算输，第一场只记下。
            if (event.input().guarded().isPresent()) {
                parried(match, "守住");
                return;
            }
            if (match.round == SEEN) {
                match.seenLanded++;
                match.note("见式落实");
                return;
            }
            match.note(TechniqueFabric.service().activeGuard(match.challenger).isPresent() ? "他打实（架着）" : "他打实");
            match.outcome = Outcome.STRUCK;
            return;
        }
        // 窗口里打中他：一着，这一回的窗口用掉了。
        match.note("打中");
        match.openUntil = NEVER;
        match.touches++;
        if (match.touches >= TOUCHES) {
            match.outcome = Outcome.WON;
            return;
        }
        match.player().ifPresent(player -> narrate(player, "river.touch", match.touches, TOUCHES));
    }

    private static void parried(Match match, String how) {
        if (match.round == SEEN) {
            match.seenParried++;
            match.note("见式" + how);
            return;
        }
        match.note(how + "化开");
        match.openUntil = match.ticks + match.tier.ticks(SeatRules.WINDOW);
        match.player().ifPresent(player -> narrate(player, "river.parried"));
    }

    @Override
    void advance(Match match, ServerPlayer player, Mob mob) {
        if (match.step == Step.FORM) {
            // 只在他一式起手到收完之间读身体：有效闪避在这一剑落空时裁定，下一次服务刻才写进身体。
            evaded(match, player);
        }
        if (match.outcome != null || match.ticks < match.stepAt) {
            return;
        }
        switch (match.step) {
            case RETREAT -> {
                retreat(mob, player, match);
                match.step = Step.ADVANCE;
                match.stepAt = match.ticks + SETTLE;
            }
            case ADVANCE -> {
                RivalDuel.face(mob, player);
                if (horizontal(mob.position(), player.position()) > REACH + SLACK) {
                    stride(mob, player);
                    return;
                }
                // 冷却没过就下一刻再出；出了式记下第几场第几式。
                var cast = cast(mob, FORMS.get(match.form));
                if (cast.isPresent()) {
                    match.formCast = cast.get();
                    match.note("第" + match.round + "场第" + (match.form + 1) + "式");
                    match.step = Step.FORM;
                    match.stepAt = match.ticks + FORM_TIME;
                }
            }
            case FORM -> next(match, player, mob);
        }
    }

    private void next(Match match, ServerPlayer player, Mob mob) {
        // 一式收完：三式打完了，第一场换第二场，第二场再起一组。
        match.form++;
        match.step = Step.RETREAT;
        match.stepAt = match.ticks;
        if (match.form < FORMS.size()) {
            return;
        }
        match.form = 0;
        if (match.round == SEEN) {
            match.note("见式完：落实 " + match.seenLanded + "，化开 " + match.seenParried);
            match.round = TRUE;
            match.stepAt = match.ticks + BREATHER;
            speak(mob, player, "river.seen");
        }
    }

    /** 错步的有效闪避：本人身体里那一步的练招记录记下了他（功法服务裁定、宿主提交的事实）。 */
    private static void evaded(Match match, ServerPlayer player) {
        var observed = TechniqueFabric.service().observe(player.getUUID());
        if (observed.isEmpty()) {
            return;
        }
        var progress = TechniqueState.read(observed.get().body());
        String master = match.master.toString();
        if (progress.hasActiveCast()) {
            var active = progress.getActiveCast();
            evaded(match, active.getRequest().getTechnique(), active.getRequest().getCastId(), active.getPractice(),
                    master);
        }
        if (progress.hasLastCast()) {
            var last = progress.getLastCast();
            evaded(match, last.getTechnique(), last.getCastId(), last.getPractice(), master);
        }
    }

    private static void evaded(Match match, TechniqueReference technique, String castId, CastPractice practice,
                               String master) {
        // 只认纯步法：守式接住他一剑也会在守式的练招记录里记下他，那一条由伤害结算的守方事实认过了。
        if (castId.isEmpty() || !practice.getOpponentUuidsList().contains(master) || !step(technique)
                || !match.evasions.add(castId)) {
            return;
        }
        parried(match, "错步");
    }

    private static boolean step(TechniqueReference technique) {
        return TechniqueFabric.service().registry().find(technique)
                .filter(definition -> TechniquePractice.kind(definition) == TechniquePractice.Kind.STEP).isPresent();
    }

    /** 退到起手处：从本人往他那边量出起手的远近；出了场子就换到朝场地中心那一边，再不行回岗位。 */
    private static void retreat(Mob mob, ServerPlayer player, Match match) {
        var from = player.position();
        var away = mob.position().subtract(from).multiply(1, 0, 1);
        var center = Vec3.atBottomCenterOf(match.post).subtract(from).multiply(1, 0, 1);
        for (var direction : List.of(away, center)) {
            if (direction.lengthSqr() < 1.0E-4) {
                continue;
            }
            var at = from.add(direction.normalize().scale(match.distance()));
            if (inside(match, at)) {
                mob.teleportTo(at.x, from.y, at.z);
                RivalDuel.face(mob, player);
                return;
            }
        }
        hold(mob, match.post);
        RivalDuel.face(mob, player);
    }

    private static boolean inside(Match match, Vec3 at) {
        double dx = at.x - (match.post.getX() + 0.5);
        double dz = at.z - (match.post.getZ() + 0.5);
        return dx * dx + dz * dz <= (double) ARENA * ARENA;
    }

    /** 上前一步：朝本人走 {@link #STRIDE} 格，不越过够得着的地方。 */
    private static void stride(Mob mob, ServerPlayer player) {
        var toward = player.position().subtract(mob.position()).multiply(1, 0, 1);
        double gap = toward.length();
        double step = Math.min(STRIDE, gap - REACH);
        if (step <= 0) {
            return;
        }
        var at = mob.position().add(toward.normalize().scale(step));
        mob.teleportTo(at.x, mob.getY(), at.z);
        RivalDuel.face(mob, player);
    }

    private static double horizontal(Vec3 a, Vec3 b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    @Override
    void ended(Match match, Mob actor) {
        if (!match.formCast.isEmpty()) {
            TechniqueFabric.service().interruptWarmup(actor.getUUID(), match.formCast);
        }
    }

    /** 正式施放一式：受理了返回施放号（冷却没过、身体不肯都算没出）。 */
    private static Optional<String> cast(Mob mob, String technique) {
        var service = TechniqueFabric.service();
        var observed = service.observe(mob.getUUID());
        if (observed.isEmpty()) {
            return Optional.empty();
        }
        var request = CastRequest.newBuilder()
                .setBodyId(observed.get().body().id().value())
                .setTechnique(TechniqueReference.newBuilder().setId(technique).setVersion(1))
                .setCastId(UUID.randomUUID().toString())
                .build();
        return service.cast(mob.getUUID(), request).hasBinding() ? Optional.of(request.getCastId()) : Optional.empty();
    }
}
