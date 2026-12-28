package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Fact;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.EndActiveRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric.DamageEvent;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

/**
 * 第三席关泊声坐镇白苇馆。场地、到场、约战与收场照 {@link WuxiaSeat}：有江湖布局的世界取布局里白苇馆的中心
 * （馆中练武的院子），没有布局的老世界退回第一次问到他的那口村钟西边。约战只认坐第四席的人，到场先由他把收手规矩说定。
 * <p>
 * 他的打法：来人落在他身上的一下他认，随即起格挡（通用守式，正式施放）；紧接着再来的那一下——连击的末拍——他接住，
 * 接住以后还一掌。架子还没进施放时连着来的那一下同样算接住、伤害不落；进了施放却没架着（刚起架、角度偏了）的也照样算接住。
 * 隔开了再打，他收架，下一下又是新的一着。三着落实算赢；他那一掌打实算输（守式或原版盾接住不算）。
 * <p>
 * 胜过他的人身上带着叶停桨给的那份口供抄件，再来交谈可以出示：他认出那一行是自己改的，记一件已确认的案情，只记一次。
 */
final class WuxiaHall extends WuxiaSeat<WuxiaHall.Match> {
    /** 没有布局的老世界：退到村钟西边这么远（钟边北、东、南三面站着三位当事人）。 */
    static final int FALLBACK = 8;
    /** 院子半径与上下高差：出了这个范围算退出。 */
    static final int ARENA = 7;
    private static final int ELEVATION = 4;
    static final Ground GROUND = new Ground(Master.GUAN_BOSHENG, "wuxia_hall",
            new Vec3i(-FALLBACK, 0, 0), ARENA, ELEVATION);
    // 上一下落定以后多快又来一下算连击（末拍他接住）、贴在他身前不动手隔多久他出一掌：
    // 这两个数在 meridian-story-seats.toml 里按他的成长分档，开场时定下，见 Match。
    /** 三着落实为胜。 */
    static final int TOUCHES = 3;
    /** 接住末拍以后隔这么久还一掌。 */
    static final int COUNTER_DELAY = 6;
    /** 胜过他的人出示抄件的选项。 */
    static final String SHOW_COPY = "show_copy";
    private static final String GUARD = "meridian_basic_techniques:guard";

    static final class Match extends WuxiaSeat.Bout {
        private int lastBeat = NEVER;
        private int counterAt = NEVER;
        private final int chain = tier.ticks(SeatRules.CHAIN);
        private final int strikeInterval = tier.ticks(SeatRules.STRIKE_INTERVAL);
        private int strikeAt = strikeInterval;
        private boolean guarding;

        private Match(ServerPlayer challenger, Mob master, BlockPos post) {
            super(challenger, master, post, GROUND);
        }

        private boolean chained() {
            return ticks - lastBeat <= chain;
        }
    }

    final SectHouse house;

    WuxiaHall(WuxiaRecord records, SectRecords sect) {
        super(records, GROUND, "hall");
        house = new SectHouse(sect, this);
    }

    // ---- 师门 ----

    @Override
    void register() {
        super.register();
        house.register();
    }

    @Override
    void leave(ServerPlayer player) {
        super.leave(player);
        house.leave(player);
    }

    @Override
    List<String> houseOptions(ServerPlayer player) {
        return house.options(player);
    }

    @Override
    boolean houses(String option) {
        return SectHouse.OPTIONS.contains(option);
    }

    @Override
    boolean housePick(ServerPlayer player, Mob actor, String option) {
        house.pick(player, actor, option);
        return true;
    }

    @Override
    boolean familiar(ServerPlayer player) {
        return house.member(player);
    }

    @Override
    boolean offered(ServerPlayer player, Mob actor) {
        return house.present(player, actor);
    }

    @Override
    boolean occupied(Mob actor) {
        return house.teaching(actor.getUUID());
    }

    @Override
    boolean away(Mob actor) {
        return house.plates.away();
    }

    @Override
    public boolean protects(Hit hit) {
        return super.protects(hit) || house.protects(hit.target(), hit.attacker());
    }

    // ---- 场地（WuxiaRoad、清江渡和测试用） ----

    /** 定下白苇馆的院子：存档里已有就沿用；有江湖布局取布局里那一处；都没有时，给了村钟就退到钟西。一经定下不再变。 */
    static Optional<BlockPos> settle(ServerLevel level, Optional<WuxiaVillage> village) {
        return GROUND.settle(level, village.map(WuxiaVillage::bell));
    }

    /** 测试与调试：把院子定在这里（覆盖已定的）。 */
    static void assign(ServerLevel level, BlockPos center) {
        GROUND.assign(level, center);
    }

    /** 院子能用了：布局来的要等白苇馆铺完。 */
    static boolean open(ServerLevel level) {
        return GROUND.open(level);
    }

    /** 从 from 看白苇馆在哪个方向、多远。 */
    static Component direction(ServerLevel level, BlockPos from) {
        return GROUND.direction(level, from);
    }

    /** 关泊声此刻在场的那一个。 */
    static Optional<Mob> actor(ServerLevel level) {
        return GROUND.actor(level);
    }

    /** 他平时站的那一格。 */
    static Optional<BlockPos> post(ServerLevel level) {
        return GROUND.post(level);
    }

    /** 他此刻架着格挡（正在等连击的末拍）。 */
    boolean guarding(UUID challenger) {
        var match = matches.get(challenger);
        return match != null && match.guarding;
    }

    // ---- 打法 ----

    @Override
    Match begin(ServerPlayer player, Mob actor, BlockPos post) {
        // 有人约比试：正在上的课先散，散场再接着教。
        house.dismiss(player.level().getServer());
        return new Match(player, actor, post);
    }

    @Override
    boolean allowHit(Match match, LivingEntity target, DamageSource source) {
        // 连击的末拍来时架子还没进施放：他照样接住，伤害不落。架子已在施放里的交给守式结算，在伤害观察里认。
        if (!target.getUUID().equals(match.master) || !match.chained()
                || TechniqueFabric.service().activeGuard(match.master).isPresent()) {
            return true;
        }
        match.note("架未起稳接住");
        caught(match);
        return false;
    }

    @Override
    void struck(Match match, DamageEvent event) {
        // 他那一掌打实算输，被守式接住不算；本人落在他身上：被守式接住是末拍被接，落实了算一着。
        if (event.target().getUUID().equals(match.challenger)) {
            match.note(event.input().guarded().isEmpty() ? "他打实" : "他被守住");
            if (event.input().guarded().isEmpty()) {
                match.outcome = Outcome.STRUCK;
            }
            return;
        }
        if (event.input().guarded().isPresent()) {
            match.note("守式接住");
            caught(match);
            return;
        }
        if (match.chained()) {
            // 架子在施放里了却没接着（刚起架、角度偏了）：连击的末拍照样算他接住，不算一着。
            match.note("末拍接住");
            caught(match);
            return;
        }
        match.note("落实");
        match.touches++;
        match.lastBeat = match.ticks;
        if (match.touches >= TOUCHES) {
            match.outcome = Outcome.WON;
            return;
        }
        match.player().ifPresent(player -> narrate(player, "hall.touch", match.touches, TOUCHES));
        if (!match.guarding) {
            match.guarding = true;
            match.mob().ifPresent(WuxiaHall::raise);
        }
    }

    private static void caught(Match match) {
        // 末拍被接住：这一串连击到此为止，他稍停一下还一掌。
        match.lastBeat = NEVER;
        match.counterAt = match.ticks + COUNTER_DELAY;
        match.player().ifPresent(player -> narrate(player, "hall.caught"));
    }

    @Override
    void advance(Match match, ServerPlayer player, Mob mob) {
        if (match.counterAt != NEVER) {
            if (match.ticks >= match.counterAt) {
                match.note("还手");
                match.counterAt = NEVER;
                match.guarding = false;
                lower(mob);
                strike(mob, player);
                match.strikeAt = match.ticks + match.strikeInterval;
            }
            return;
        }
        if (match.guarding && !match.chained()) {
            // 隔开了：收架，下一下又是新的一着。
            match.note("收架");
            match.guarding = false;
            lower(mob);
        }
        if (!match.guarding && match.ticks >= match.strikeAt && mob.isWithinMeleeAttackRange(player)) {
            match.strikeAt = match.ticks + match.strikeInterval;
            match.note("出掌");
            strike(mob, player);
        }
    }

    @Override
    void ended(Match match, Mob actor) {
        lower(actor);
    }

    @Override
    void won(ServerPlayer player, Mob actor) {
        // 他认输以后指去第二席姜照砚的石坪：石坪这时定下（老世界从定白苇馆的那口钟算），方向从他脚下算。
        var level = player.level();
        WuxiaTerrace.GROUND.settle(level, GROUND.origin(level));
        speak(actor, player, "hall.next_seat", WuxiaTerrace.GROUND.direction(level, actor.blockPosition()));
        super.won(player, actor);
    }

    private static void raise(Mob master) {
        // 起格挡走正式施放：通用守式人人天生会，宿主没受理就只靠接住那一下的判定，不另造效果。
        var service = TechniqueFabric.service();
        var observed = service.observe(master.getUUID());
        if (observed.isEmpty() || service.activeGuard(master.getUUID()).isPresent()) {
            return;
        }
        var request = CastRequest.newBuilder()
                .setBodyId(observed.get().body().id().value())
                .setTechnique(TechniqueReference.newBuilder().setId(GUARD).setVersion(1))
                .setCastId(UUID.randomUUID().toString())
                .build();
        service.cast(master.getUUID(), request);
    }

    private static void lower(Mob master) {
        var service = TechniqueFabric.service();
        service.activeGuard(master.getUUID()).ifPresent(guard -> service.endActive(master.getUUID(),
                EndActiveRequest.newBuilder().setBodyId(guard.bodyId()).setCastId(guard.castId()).build()));
    }

    // ---- 认字 ----

    @Override
    List<String> seatedOptions(ServerPlayer player, WuxiaJourney journey) {
        // 胜过他、身上带着最近补认的那份抄件、他还没认过：多一个「出示抄件」。
        if (WuxiaRules.knows(journey, Fact.ALTERED_BY)
                || WuxiaCopy.carried(player, journey.getFerry().getCopySerial()) == 0) {
            return List.of();
        }
        return List.of(SHOW_COPY);
    }

    @Override
    Optional<Component> seatedPick(ServerPlayer player, Mob actor, String option) {
        // 服务端重核：手里那份还算数、席次还在，他认出自己改过的那一行；同一件事只记一次。
        var before = records.read(player);
        if (!option.equals(SHOW_COPY) || before.isEmpty()) {
            return Optional.empty();
        }
        int serial = WuxiaCopy.carried(player, before.get().getFerry().getCopySerial());
        boolean wasRested = WuxiaRules.caseRested(before.get());
        if (!records.change(player, (journey, day) -> WuxiaRules.recognizeCopy(journey, serial))) {
            return Optional.empty();
        }
        speak(actor, player, "hall.copy.recognized");
        narrate(player, "copy.recognized");
        // 同一件事只认一次（上面的 change 把关）。
        StoryNotables.befriended(player, Master.GUAN_BOSHENG.key, StoryNotables.COPY_FAVOR);
        WuxiaRoad.rest(records, player, wasRested);
        // 旁白已经按先后说完，点击结果由席位选择入口统一回显。
        return Optional.of(Component.empty());
    }
}
