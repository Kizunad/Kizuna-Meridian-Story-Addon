package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidTempo;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WagerRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastPractice;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueFailure;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.technique.server.TechniquePractice;
import dev.kizuna.meridian.technique.server.TechniqueService;
import dev.kizuna.meridian.technique.server.TechniqueState;
import dev.kizuna.meridian.technique.server.TechniqueTempo;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric.DamageEvent;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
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
 * <p>
 * 坐上榜首满 {@link WagerRules#SETTLED_DAYS} 个在线日、坠星还在他腰间时，他当面提一回赌剑（{@link #raise}）：剑对席位，
 * 打到一方认输为止。不接也不催，想比了自己找他。这一场（{@link Match#wager}）不分场次、不退回起手处，他绕着走、
 * 抢进来出式；挨了一剑，紧跟着的一剑就照寻隙剑谱的错步让开，从侧面还一式、再跟一记平砍（{@link #slip}），还空了就露着。两边都是真伤，谁先掉到 {@link WagerRules#YIELD}、或者先挨上要命的一下，谁认输；走出场子、下线算认输，被人搅了作废。
 * 输了席位归他，从约战打起；赢了剑归本人，他往后用寻常铁剑，场边添两只灯笼（{@link RiverLanterns}）。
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
    /** 赌剑里撤步回撩要贴到这么近才出：他先退八分再撩，剑只够 1.8 格，贴到一格还会差一线。 */
    private static final double LIFT_REACH = 0.8;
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

    /** 约赌的选项键。 */
    static final String WAGER = "river_wager";
    /** 走到这么近，他开口提赌剑。 */
    private static final double RAISE = 6;
    /** 赌剑时血不满这么多不开场：带着伤上来，胜负作不得数。 */
    private static final float SOUND = 0.8F;
    /** 赌剑时他绕着走多远、走多久、每刻走几格；抢进来每刻走几格。 */
    private static final double PACE_DISTANCE = 3.5;
    private static final int PACE_MIN = 10;
    private static final int PACE_SPREAD = 16;
    private static final double PACE_STRIDE = 0.16;
    private static final double RUSH = 0.34;
    /** 出完一式不退、紧跟下一式的机会。 */
    private static final float CHAIN = 0.45F;
    /** 挨了这么多下，紧跟着再来的一剑就让开；两下隔得比 {@link #PRESSED} 久的不算连着。 */
    private static final int PRESS = 1;
    /** 还手落了空，人收不回来：接下来这么多下他让不开。躲过他那一剑，就是你的空当。 */
    private static final int EXPOSED = 2;
    /** 错步还的一式出手以后隔这么久再跟一记平砍；这么久之内贴不上去就算了。两样都按他手脚此刻的快慢算。 */
    private static final int FOLLOW = 11;
    /** 刚挨过一下的人这么多刻里再挨几乎不掉血（原版的受击间隔）：跟的那一记等它过去再落。 */
    private static final int HURT_GAP = 11;
    private static final int FOLLOW_CHASE = 6;
    private static final int PRESSED = 30;
    /** 让的时候横跨这么多刻；跨完以后最多再追这么多刻，还够不着就不还这一剑了。两样都按他腿脚此刻的快慢算。 */
    private static final int SLIP_TIME = 5;
    private static final int SLIP_CHASE = 10;
    /** 一式被身体回绝（没力气、伤了）以后，这么久不再指望它。 */
    private static final int SPENT = 100;
    /** 两式都使不出时，错步以后只还一记平砍；隔这么久才有下一记，按他手臂此刻的快慢算。 */
    private static final int CUT_TIME = 24;
    /** 平砍要贴到多近：寻常近战两人中心隔一格四左右就够不着了。 */
    private static final double CUT_REACH = 1.1;
    /** 空手的攻击力（和玩家的底数一样），剑的加成叠在上面。 */
    private static final double BARE_HAND = 1;
    /** 错步避锋：让开用的就是剑谱里这一步，不经施放，只借它的腿脚快慢和剪辑。 */
    private static final String STEP_FORM = "meridian_story:side_step";
    private static final String STEP_CLIP = "xunxi_side_step_";
    private static final SoundEvent STEP_SOUND = SoundEvent.createVariableRangeEvent(
            Identifier.parse("meridian_story:technique.side_step"));
    /** 他看见坠星在你手上，多近、隔多久才看你一眼。 */
    private static final double GLANCE = 7;
    /** 交剑那段动作到第几刻松手（1.62 秒）。 */
    static final int YIELD_RELEASE = 33;

    private enum Step { RETREAT, PACE, ADVANCE, SLIP, FORM }

    /** 今天已经看过谁一眼：玩家 → 世界日。不存盘。 */
    private final Map<UUID, Long> glanced = new HashMap<>();
    private final StoryBodies bodies = new StoryBodies();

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
        /** 这一场是赌剑。 */
        private final boolean wager;
        /** 赌剑时绕向哪一边（1 左、−1 右），每回换。 */
        private int side = 1;
        /** 连着挨了几下、上一下在第几刻。 */
        private int pressed;
        private int hitAt = NEVER;
        /** 还手落空以后还有几下让不开；这一剑的还手打实了没有。 */
        private int exposed;
        private int landedAt = NEVER;
        /** 眼下这一段出手是平砍：砍完收剑时照样让得开；出剑式时不行。 */
        private boolean cutting;
        /** 错步还的一式之后，跟的那一记平砍从第几刻起出；不跟为 {@link #NEVER}。 */
        private int followAt = NEVER;
        /** 侧着身：到这一刻为止打他都落空。只从错步起、到还手那一剑的起手过完。 */
        private int slipUntil = NEVER;
        /** 横跨到第几刻为止、眼下在播的错步剪辑。 */
        private int strideUntil = NEVER;
        private String slipClip = "";
        private String lastForm = "";
        /** 上一回出式被身体回绝的由头，同一个由头只记一次。 */
        private String refusal = "";
        /** 被身体回绝的式，到第几刻为止不再指望。 */
        private final Map<String, Integer> spent = new HashMap<>();
        /** 下一记平砍最早在第几刻。 */
        private int cutAt = NEVER;

        private Match(ServerPlayer challenger, Mob master, BlockPos post, boolean wager) {
            super(challenger, master, post, GROUND);
            this.wager = wager;
            this.step = wager ? Step.PACE : Step.RETREAT;
        }

        private boolean open() {
            return !wager && round == TRUE && ticks <= openUntil;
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

    /** 赌剑时他正错步让开、还没还手。测试按这个躲。 */
    boolean slipping(UUID challenger) {
        var match = matches.get(challenger);
        return match != null && match.step == Step.SLIP;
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
        gird(master);
    }

    /** 坠星还没被人赢走就佩坠星，赢走了佩寻常铁剑；身上这把不掉落。 */
    private static void gird(Mob master) {
        if (StoryHandover.busy(master)) {
            // 剑正往人手里递，整段做完再换。
            return;
        }
        boolean gone = StoryDivine.taken(master.level().getServer(), StoryDivine.FALLING_STAR);
        ItemStack sword = gone ? new ItemStack(Items.IRON_SWORD) : StoryDivine.carried(StoryDivine.FALLING_STAR);
        if (!master.getMainHandItem().is(sword.getItem())) {
            master.setItemSlot(EquipmentSlot.MAINHAND, sword);
        }
        master.setDropChance(EquipmentSlot.MAINHAND, 0F);
    }

    @Override
    void attended(ServerLevel level, Mob actor) {
        if (!actor.getMainHandItem().isEmpty()) {
            // 空着手是铁剑被人打掉了：掉一次，等他下回到场再佩，不当场补。
            gird(actor);
        }
        var server = level.getServer();
        if (StoryDivine.taken(server, StoryDivine.FALLING_STAR)) {
            GROUND.center(level).ifPresent(center -> RiverLanterns.hang(level, center));
            glance(level, actor);
            return;
        }
        // 他只当着面提一回；有人正在场上比就等下一回。
        if (matches.isEmpty()) {
            level.players().stream().filter(player -> near(player, actor, RAISE)).findFirst()
                    .ifPresent(player -> raise(player, actor));
        }
    }

    private static boolean near(ServerPlayer player, Mob actor, double reach) {
        return player.isAlive() && !player.isSpectator() && !player.isCreative()
                && player.distanceToSqr(actor) <= reach * reach && actor.hasLineOfSight(player);
    }

    /** 坠星在你身上，你从他跟前过：他停下来看一眼，每人每个世界日一回。 */
    private void glance(ServerLevel level, Mob actor) {
        long today = level.getGameTime() / WuxiaRules.DAY;
        for (var player : level.players()) {
            if (near(player, actor, GLANCE) && StoryDivine.bears(player, StoryDivine.FALLING_STAR)
                    && !Long.valueOf(today).equals(glanced.put(player.getUUID(), today))) {
                RivalDuel.face(actor, player);
                narrate(player, "river.glance");
                return;
            }
        }
    }

    // ---- 赌剑：约 ----

    /** 此刻能不能同他赌：坐满了日子、今天没赌过，坠星还在他那里。 */
    private boolean stakes(ServerPlayer player, WuxiaJourney journey, long day) {
        return WagerRules.ready(journey, day)
                && !StoryDivine.taken(player.level().getServer(), StoryDivine.FALLING_STAR);
    }

    /** 他当面提一回：解剑、说条件、给选项。一人只提一次，提过、不够日子、他在养伤都返回假。 */
    boolean raise(ServerPlayer player, Mob actor) {
        var now = records.snapshot(player);
        if (now.isEmpty() || !stakes(player, now.get().journey(), now.get().day())
                || StoryNotables.laidUp(player, ground.master.key)
                || !records.change(player, WagerRules::raise)) {
            return false;
        }
        lay(player, actor);
        return true;
    }

    /** 解下坠星横过来给你看清楚，说条件，列出选项。 */
    private void lay(ServerPlayer player, Mob actor) {
        RivalDuel.face(actor, player);
        StoryHandover.play(actor, "fei_tingchao_lay_sword", player);
        narrate(player, "terms.river_wager");
        speak(actor, player, "river.wager.terms");
        show(player, actor, List.of(WAGER));
    }

    @Override
    void talk(ServerPlayer player, Mob actor) {
        if (actor.level() == player.level() && near(player, actor) && !active(player.getUUID())
                && raise(player, actor)) {
            return;
        }
        super.talk(player, actor);
    }

    @Override
    String seated(ServerPlayer player, WuxiaJourney journey) {
        // 提过以后他不再催：你自己找来，他只问一句。
        return seatedOptions(player, journey).isEmpty() ? "seated" : "wager.again";
    }

    @Override
    List<String> seatedOptions(ServerPlayer player, WuxiaJourney journey) {
        return records.snapshot(player).filter(now -> stakes(player, now.journey(), now.day())).isPresent()
                ? List.of(WAGER) : List.of();
    }

    @Override
    String seatedChallenge() {
        return WAGER;
    }

    @Override
    String seatedAgreed() {
        return "river.wager.agreed";
    }

    @Override
    Optional<String> openSeated(ServerPlayer player, Mob actor) {
        return wager(player, actor);
    }

    /** 服务端复核后开赌；不受理时给回话的键尾。测试也走这里。 */
    Optional<String> wager(ServerPlayer player, Mob actor) {
        var now = records.snapshot(player);
        if (now.isEmpty() || !stakes(player, now.get().journey(), now.get().day())) {
            return Optional.of("river.wager.closed");
        }
        if (StoryNotables.laidUp(player, ground.master.key)) {
            return Optional.of("river." + StoryNotables.RESTING);
        }
        if (!matches.isEmpty()) {
            return Optional.of("river.busy");
        }
        if (player.getHealth() < player.getMaxHealth() * SOUND) {
            return Optional.of("river.wager.wounded");
        }
        var post = ground.post(player.level());
        if (post.isEmpty()) {
            return Optional.of("river.busy");
        }
        var match = new Match(player, actor, post.get(), true /* wager */);
        if (!match.inside(player)) {
            return Optional.of("river.outside");
        }
        // 上一回的伤早养好了：他满血上场。
        bodies.mend(actor, "meridian_story:river_wager");
        gird(actor);
        start(match, player, actor, "river.wager.begin");
        return Optional.empty();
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
        return new Match(player, actor, post, false /* wager */);
    }

    // ---- 赌剑：收场 ----

    @Override
    WuxiaJourney recorded(Match match, WuxiaJourney journey, Outcome outcome, long day) {
        return match.wager ? WagerRules.finish(journey, outcome, day) : super.recorded(match, journey, outcome, day);
    }

    @Override
    String evading(Match match) {
        return match.wager ? "river.wager.evaded" : super.evading(match);
    }

    @Override
    String closing(Match match, Outcome outcome) {
        return match.wager ? "river.wager." + outcome.key : super.closing(match, outcome);
    }

    @Override
    void rewarded(Match match, ServerPlayer player, Mob actor) {
        if (!match.wager) {
            super.rewarded(match, player, actor);
            return;
        }
        // 先记账领剑，再从他手上递过来；账上已经有主（不该走到这里）就只收场。
        var sword = StoryDivine.claim(player, StoryDivine.FALLING_STAR, StoryNotables.FEI_TINGCHAO);
        if (sword.isEmpty()) {
            LOGGER.warn("坠星已经有主，{} 赌赢了没有剑可给", player.getUUID());
            return;
        }
        var level = player.level();
        StoryHandover.begin(actor, player, "fei_tingchao_yield_sword", YIELD_RELEASE, taker -> {
            taker.ifPresentOrElse(winner -> {
                StoryScrolls.give(winner, sword.get());
                narrate(winner, "river.wager.given");
            }, () -> StoryHandover.lay(level, actor, sword.get(), player.getUUID()));
        }, () -> {
            actor.setItemSlot(EquipmentSlot.MAINHAND, StoryDivine.spare(StoryDivine.FALLING_STAR));
            actor.setDropChance(EquipmentSlot.MAINHAND, 0F);
        });
    }

    @Override
    boolean allowHit(Match match, LivingEntity target, DamageSource source) {
        if (match.wager) {
            return !target.getUUID().equals(match.master) || !slips(match);
        }
        // 打他只在第二场化开以后的窗口里落；别的时候他让开。
        if (!target.getUUID().equals(match.master) || match.open()) {
            return true;
        }
        match.note("让开");
        return false;
    }

    /**
     * 赌剑时这一剑他让不让得开。寻常的一剑照挨，出式出到一半挨了照样断；挨了 {@link #PRESS} 下，紧跟着再来的一剑，
     * 只要他还得了手（有一式缓过来了，或者还能平砍）就错步让开。还不了手、或者刚还空了一剑时他只能硬接，那是你抢攻的空当。
     */
    private static boolean slips(Match match) {
        if (match.ticks <= match.slipUntil) {
            return true;
        }
        var mob = match.mob();
        if ((match.step == Step.FORM && !match.cutting) || match.pressed < PRESS || !pressed(match) || match.exposed > 0 || mob.isEmpty()
                || (ready(match, mob.get()).isEmpty() && !cuts(match))) {
            return false;
        }
        slip(match, mob.get());
        return true;
    }

    private static boolean pressed(Match match) {
        return match.ticks - match.hitAt <= PRESSED;
    }

    /** 错步让开：横跨一步，接着从侧面还一式。腿脚慢了，跨得久、追得久，动作也跟着慢。 */
    private static void slip(Match match, Mob mob) {
        // 剪辑播得比原速快会被动作库拒收，这里封顶在原速。
        double tempo = Math.min(TechniqueTempo.UNHINDERED, StoryPractice.tempo(mob, STEP_FORM));
        match.side = -match.side;
        match.pressed = 0;
        match.landedAt = NEVER;
        match.step = Step.SLIP;
        match.strideUntil = match.ticks + slowed(SLIP_TIME, tempo);
        match.slipUntil = match.strideUntil + slowed(SLIP_CHASE, tempo);
        match.note("错步让开");
        match.slipClip = STEP_CLIP + (match.side > 0 ? "left" : "right")
                + (mob.getMainArm() == HumanoidArm.LEFT ? "_off" : "");
        MobAnimationServer.playFrom(mob, match.slipClip, mob.level().getGameTime(), (float) tempo);
        mob.level().playSound(null, mob.getX(), mob.getY(), mob.getZ(), STEP_SOUND, SoundSource.NEUTRAL, 0.7F, 1);
    }

    private static int slowed(int ticks, double tempo) {
        return (int) Math.ceil(ticks / tempo);
    }

    /** 收掉错步的剪辑：他接着出式，或者这一场收了。 */
    private static void straighten(Match match, Mob mob) {
        if (!match.slipClip.isEmpty()) {
            MobAnimationServer.stop(mob, match.slipClip);
            match.slipClip = "";
        }
    }

    /** 真伤已经落下：谁先掉到认输的线谁输。 */
    private static void weigh(Match match, LivingEntity target) {
        if (target.getHealth() > target.getMaxHealth() * WagerRules.YIELD) {
            return;
        }
        concede(match, target);
    }

    private static void concede(Match match, LivingEntity target) {
        boolean mine = target.getUUID().equals(match.master);
        match.note(mine ? "他认输" : "本人认输");
        match.outcome = mine ? Outcome.WON : Outcome.STRUCK;
    }

    @Override
    void spared(Match match, LivingEntity target) {
        // 要害先见底时全身的血还高着，等它掉到线上就永远分不出胜负：要命的一下就算输。
        if (match.wager) {
            concede(match, target);
        }
    }

    @Override
    void struck(Match match, DamageEvent event) {
        if (match.wager) {
            boolean mine = event.target().getUUID().equals(match.master);
            match.note((mine ? "打中他" : event.input().guarded().isPresent() ? "守住" : "他打实")
                    + String.format(Locale.ROOT, "(%.2f→%.2f，血%.1f)", event.input().rawDamage(),
                    event.input().damageAfterEffects(), event.target().getHealth()));
            if (!mine) {
                match.landedAt = match.ticks;
            }
            if (mine) {
                match.exposed = Math.max(0, match.exposed - 1);
                match.pressed = pressed(match) ? match.pressed + 1 : 1;
                match.hitAt = match.ticks;
            }
            return;
        }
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
        if (match.wager) {
            contest(match, player, mob);
            return;
        }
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
                    approach(match, mob, player, STRIDE, REACH);
                    return;
                }
                // 冷却没过就下一刻再出；出了式记下第几场第几式。
                var cast = cast(match, mob, FORMS.get(match.form));
                if (cast.isPresent()) {
                    match.formCast = cast.get();
                    match.note("第" + match.round + "场第" + (match.form + 1) + "式");
                    match.step = Step.FORM;
                    match.stepAt = match.ticks + FORM_TIME;
                }
            }
            case FORM -> next(match, player, mob);
            case PACE, SLIP -> throw new IllegalStateException("只有赌剑才绕着走、让开");
        }
    }

    /** 赌剑的一刻：先看两边的血；让开时横走；绕一阵、抢进来出一式，出完或者紧跟一式，或者退开再绕。 */
    private void contest(Match match, ServerPlayer player, Mob mob) {
        weigh(match, mob);
        if (match.outcome == null) {
            weigh(match, player);
        }
        if (match.outcome != null) {
            return;
        }
        double legs = StoryPractice.tempo(mob, STEP_FORM);
        switch (match.step) {
            case PACE -> {
                circle(match, mob, player, PACE_DISTANCE, PACE_STRIDE * legs);
                if (match.ticks >= match.stepAt) {
                    match.step = Step.ADVANCE;
                }
            }
            case ADVANCE -> {
                if (pressed(match)) {
                    // 正挨着打，起手只会被打断：接着走，等让得开的那一剑。
                    match.step = Step.PACE;
                    match.stepAt = match.ticks + PACE_MIN;
                    return;
                }
                if (closing(match, mob, player, RUSH * legs)) {
                    return;
                }
                if (spent(match, THRUST) && spent(match, LIFT) && cuts(match)) {
                    cut(match, mob, player);
                    return;
                }
                strike(match, mob).ifPresent(form -> match.followAt = NEVER);
            }
            case SLIP -> {
                if (match.ticks <= match.strideUntil) {
                    circle(match, mob, player, REACH, RUSH * legs);
                    return;
                }
                if (match.ticks > match.slipUntil) {
                    // 你退开了，或者身体不肯：这一剑不还了。
                    straighten(match, mob);
                    match.exposed = EXPOSED;
                    match.step = Step.PACE;
                    match.stepAt = match.ticks + PACE_MIN;
                    return;
                }
                if (closing(match, mob, player, RUSH * legs)) {
                    return;
                }
                if (onlyCuts(match, mob)) {
                    straighten(match, mob);
                    cut(match, mob, player);
                    return;
                }
                strike(match, mob).ifPresent(form -> {
                    straighten(match, mob);
                    // 人还侧着，这一剑的起手里打他照样落空；起手过完就打得着了。
                    match.slipUntil = match.ticks + warmup(mob, form) + 1;
                    match.followAt = match.ticks + warmup(mob, form)
                            + slowed(FOLLOW, StoryPractice.tempo(mob, form));
                });
            }
            case FORM -> {
                if (follows(match, mob, player, RUSH * legs) || match.ticks < match.stepAt) {
                    return;
                }
                boolean chain = mob.getRandom().nextFloat() < CHAIN;
                match.side = mob.getRandom().nextBoolean() ? 1 : -1;
                match.step = chain ? Step.ADVANCE : Step.PACE;
                match.stepAt = match.ticks + PACE_MIN + mob.getRandom().nextInt(PACE_SPREAD);
            }
            case RETREAT -> throw new IllegalStateException("赌剑不退回起手处");
        }
    }

    /** 赌剑里出一式，出了返回是哪一式；都没缓过来、身体不肯都算没出。 */
    private static Optional<String> strike(Match match, Mob mob) {
        var form = ready(match, mob);
        var cast = form.flatMap(id -> cast(match, mob, id));
        if (cast.isEmpty()) {
            return Optional.empty();
        }
        match.formCast = cast.get();
        match.lastForm = form.get();
        match.note("出" + form.get().substring(form.get().indexOf(':') + 1));
        match.step = Step.FORM;
        match.cutting = false;
        match.stepAt = match.ticks + FORM_TIME;
        return form;
    }

    /** 错步还的那一式打实了，再贴上去跟一记平砍；落空就不跟了，人也露着。还在跟返回真。 */
    private static boolean follows(Match match, Mob mob, ServerPlayer player, double pace) {
        if (match.followAt == NEVER || match.ticks < match.followAt) {
            return match.followAt != NEVER;
        }
        if (match.landedAt == NEVER) {
            match.followAt = NEVER;
            match.exposed = EXPOSED;
            match.note("还空了");
            return false;
        }
        if (match.ticks < match.landedAt + HURT_GAP) {
            return true;
        }
        if (horizontal(mob.position(), player.position()) <= CUT_REACH + SLACK) {
            cut(match, mob, player);
            return true;
        }
        if (match.ticks > Math.max(match.followAt, match.landedAt + HURT_GAP) + slowed(FOLLOW_CHASE, StoryPractice.tempo(mob, STEP_FORM))) {
            match.followAt = NEVER;
            return false;
        }
        approach(match, mob, player, pace, CUT_REACH);
        return true;
    }

    private static boolean spent(Match match, String form) {
        return match.ticks < match.spent.getOrDefault(form, NEVER);
    }

    /** 平砍缓过来了。 */
    private static boolean cuts(Match match) {
        return match.ticks >= match.cutAt;
    }

    /** 眼下只能平砍：两式都没缓过来，或者都被身体回绝了。 */
    private static boolean onlyCuts(Match match, Mob mob) {
        return cuts(match) && ready(match, mob).isEmpty();
    }

    /** 两式都使不出，或者一式打实了再跟一记，只平砍一剑：和寻常持剑的人一样挥，伤害、快慢都由手臂此刻的肌肉定。 */
    private static void cut(Match match, Mob mob, ServerPlayer player) {
        RivalDuel.face(mob, player);
        match.note("平砍");
        match.slipUntil = NEVER;
        match.followAt = NEVER;
        match.formCast = "";
        match.step = Step.FORM;
        match.cutting = true;
        match.stepAt = match.ticks + HumanoidTempo.attackInterval(mob, CUT_TIME);
        match.cutAt = match.stepAt;
        mob.swing(InteractionHand.MAIN_HAND);
        if (mob.isWithinMeleeAttackRange(player) && mob.hasLineOfSight(player)) {
            // 他是村民的身子，没有攻击力这项属性，doHurtTarget 用不了：照手里这把剑自己的攻击力算。
            double edge = mob.getMainHandItem()
                    .getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY)
                    .compute(Attributes.ATTACK_DAMAGE, BARE_HAND, EquipmentSlot.MAINHAND);
            player.hurtServer(player.level(), player.damageSources().mobAttack(mob), (float) edge);
        }
    }

    /** 眼下缓过来了的一式：先挑和上一式不同的，头一式随他。 */
    private static Optional<String> ready(Match match, Mob mob) {
        var observed = TechniqueFabric.service().observe(mob.getUUID());
        if (observed.isEmpty()) {
            return Optional.empty();
        }
        var body = observed.get().body();
        var cooldowns = TechniqueState.read(body).getCooldownsMap();
        if (match.lastForm.isEmpty()) {
            // 头一式先定下来：上前要按这一式走多近，不能每刻换主意。
            match.lastForm = mob.getRandom().nextBoolean() ? THRUST : LIFT;
        }
        String first = match.lastForm.equals(THRUST) ? LIFT : THRUST;
        return List.of(first, first.equals(THRUST) ? LIFT : THRUST).stream()
                .filter(form -> !spent(match, form)
                        && cooldowns.getOrDefault(form, 0L) <= body.settledAt().elapsedMillis()).findFirst();
    }

    /** 这一式的起手有几刻：功法按他手臂此刻的快慢起手，这里照同一个倍率。 */
    private static int warmup(Mob mob, String form) {
        long millis = TechniqueFabric.service().registry().findLatest(form).orElseThrow().getPhases().getWarmupMillis();
        return slowed((int) Math.ceilDiv(millis, 1000 / SECOND), StoryPractice.tempo(mob, form));
    }

    /** 绕着本人横走一步，同时把远近慢慢收放到 distance；出了场子就换一边。 */
    private static void circle(Match match, Mob mob, ServerPlayer player, double distance, double step) {
        var out = mob.position().subtract(player.position()).multiply(1, 0, 1);
        if (out.lengthSqr() < 1.0E-4) {
            return;
        }
        var away = out.normalize();
        double gap = Math.clamp(distance - out.length(), -step, step);
        var at = mob.position().add(away.cross(new Vec3(0, match.side, 0)).scale(step)).add(away.scale(gap));
        if (!match.inside(BlockPos.containing(at)) || !mob.level().noCollision(mob, mob.getBoundingBox().move(at.subtract(mob.position())))) {
            match.side = -match.side;
            return;
        }
        mob.teleportTo(at.x, mob.getY(), at.z);
        RivalDuel.face(mob, player);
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
            if (match.inside(BlockPos.containing(at.x, from.y, at.z))) {
                mob.teleportTo(at.x, from.y, at.z);
                RivalDuel.face(mob, player);
                return;
            }
        }
        hold(mob, match.post);
        RivalDuel.face(mob, player);
    }

    /** 上前一步：朝本人走 pace 格，不越过够得着的地方。正前方有东西挡着就横走绕开，不往墙里、柱子里挤。 */
    private static void approach(Match match, Mob mob, ServerPlayer player, double pace, double reach) {
        var toward = player.position().subtract(mob.position()).multiply(1, 0, 1);
        double gap = toward.length();
        double step = Math.min(pace, gap - reach);
        if (step <= 0) {
            return;
        }
        var forward = toward.normalize().scale(step);
        if (!mob.level().noCollision(mob, mob.getBoundingBox().move(forward))) {
            circle(match, mob, player, gap, step);
            return;
        }
        var at = mob.position().add(forward);
        mob.teleportTo(at.x, mob.getY(), at.z);
        RivalDuel.face(mob, player);
    }

    /** 赌剑里上前，走到下一式够得着的地方；还没到返回真。 */
    private static boolean closing(Match match, Mob mob, ServerPlayer player, double pace) {
        double reach = REACH;
        if (onlyCuts(match, mob)) {
            reach = CUT_REACH;
        } else if (ready(match, mob).filter(LIFT::equals).isPresent()) {
            reach = LIFT_REACH;
        }
        if (horizontal(mob.position(), player.position()) <= reach + SLACK) {
            return false;
        }
        approach(match, mob, player, pace, reach);
        return true;
    }

    private static double horizontal(Vec3 a, Vec3 b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    @Override
    void ended(Match match, Mob actor) {
        straighten(match, actor);
        if (!match.formCast.isEmpty()) {
            TechniqueFabric.service().interruptWarmup(actor.getUUID(), match.formCast);
        }
    }

    /** 正式施放一式：受理了返回施放号（冷却没过、身体不肯都算没出）。 */
    private static Optional<String> cast(Match match, Mob mob, String technique) {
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
        var outcome = service.cast(mob.getUUID(), request);
        if (outcome.hasBinding()) {
            match.refusal = "";
            return Optional.of(request.getCastId());
        }
        if (match.wager && outcome.getFailure() != TechniqueFailure.STAGGERED
                && outcome.getFailure() != TechniqueFailure.COOLING_DOWN
                && outcome.getFailure() != TechniqueFailure.ALREADY_CASTING) {
            match.spent.put(technique, match.ticks + SPENT);
        }
        String refusal = outcome.getReason().toString();
        if (!refusal.equals(match.refusal)) {
            match.refusal = refusal;
            match.note("出不了" + technique.substring(technique.indexOf(':') + 1) + " " + refusal);
        }
        return Optional.empty();
    }
}
