package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.EndActiveRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.vanilla.fabric.LethalHitVeto;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric.DamageEvent;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * 第三席关泊声坐镇白苇馆。场地一个世界一处、定下就记进存档（{@code meridian_story:wuxia_hall}）：有江湖布局的世界取布局里白苇馆的中心
 * （馆中练武的院子），没有布局的老世界退回第一次问到他的那口村钟西边。有人走近场地他就在场，平时站在院子当中。
 * <p>
 * 约战照第四席的规矩：只认紧邻的下一席（坐第四席），本在线日没和他打过；到场先由他把收手规矩说定，本人点头才开场。
 * 他的打法：来人落在他身上的一下他认，随即起格挡（通用守式，正式施放）；紧接着再来的那一下——连击的末拍——他接住，
 * 接住以后还一掌。架子还没进施放时连着来的那一下同样算接住、伤害不落；进了施放却没架着（刚起架、角度偏了）的也照样算接住。
 * 隔开了再打，他收架，下一下又是新的一着。
 * 三着落实算赢；他那一掌打实算输（守式或原版盾接住不算）；出了院子、离线、死亡算退出；旁人或环境伤到任一方算搅场。
 * 场次只在内存，逐刻核对，胜负只认服务端结算后的伤害事实，收场只写一次。复核办法照叶停桨的石阶。
 */
final class WuxiaHall implements LethalHitVeto {
    /** 关泊声的江湖布局据点键。 */
    static final String SITE = Master.GUAN_BOSHENG.site;
    /** 没有布局的老世界：退到村钟西边这么远（钟边北、东、南三面站着三位当事人）。 */
    static final int FALLBACK = 8;
    /** 院子半径与上下高差：出了这个范围算退出。 */
    static final int ARENA = 7;
    private static final int ELEVATION = 4;
    /** 本人走到这么近，他才在院子里现身。 */
    static final double ARRIVE = 48;
    /** 上一下落定以后这么快又来一下，算连击；末拍他接住。 */
    static final int CHAIN = 30;
    /** 三着落实为胜。 */
    static final int TOUCHES = 3;
    /** 接住末拍以后隔这么久还一掌。 */
    static final int COUNTER_DELAY = 6;
    /** 贴在他身前不动手，隔这么久他出一掌。 */
    static final int STRIKE_INTERVAL = 40;
    /** 离开岗位这么远、又不在场次里，送回岗位。 */
    private static final double STRAY = 4;
    private static final int SECOND = 20;
    private static final int LIFETIME = 600;
    private static final int NEVER = Integer.MIN_VALUE / 2;
    private static final String TAG = "meridian_story.wuxia_hall";
    private static final String CHALLENGE = "hall_challenge";
    private static final String GUARD = "meridian_basic_techniques:guard";

    /** 场地存档：院子中心那一格（布局给的是据点中心，退法给的是钟西那一格）和它从哪来。 */
    static final class Site extends SavedData {
        private static final Codec<Site> CODEC = RecordCodecBuilder.create(builder -> builder.group(
                BlockPos.CODEC.optionalFieldOf("center").forGetter(site -> site.center),
                Codec.BOOL.optionalFieldOf("layout", false).forGetter(site -> site.layout)
        ).apply(builder, Site::new));
        private static final SavedDataType<Site> TYPE = new SavedDataType<>(
                Identifier.parse("meridian_story:wuxia_hall"), Site::new, CODEC, null);
        private Optional<BlockPos> center;
        private boolean layout;

        Site() {
            this(Optional.empty(), false);
        }

        private Site(Optional<BlockPos> center, boolean layout) {
            this.center = center;
            this.layout = layout;
        }

        static Site get(ServerLevel level) {
            return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
        }

        Optional<BlockPos> center() {
            return center;
        }

        boolean fromLayout() {
            return layout;
        }

        void assign(BlockPos at, boolean fromLayout) {
            center = Optional.of(at.immutable());
            layout = fromLayout;
            setDirty();
        }
    }

    private record Offer(String nonce, UUID actor, long expires) { }

    private static final class Match {
        private final MinecraftServer server;
        private final UUID challenger;
        private final UUID master;
        private final BlockPos post;
        private int ticks;
        private int lastBeat = NEVER;
        private int touches;
        private int counterAt = NEVER;
        private int strikeAt = STRIKE_INTERVAL;
        private boolean guarding;
        private Outcome outcome;
        /** 这一场依次发生了什么（第几刻、哪件事），收场时留给测试查原因。 */
        private final StringBuilder trail = new StringBuilder();

        private void note(String what) {
            trail.append(ticks).append(' ').append(what).append("；");
        }

        private Match(ServerPlayer challenger, Mob master, BlockPos post) {
            this.server = challenger.level().getServer();
            this.challenger = challenger.getUUID();
            this.master = master.getUUID();
            this.post = post;
        }

        private boolean chained() {
            return ticks - lastBeat <= CHAIN;
        }

        private boolean inside(Entity entity) {
            var feet = entity.blockPosition();
            long dx = (long) feet.getX() - post.getX();
            long dz = (long) feet.getZ() - post.getZ();
            return entity.level().dimension() == net.minecraft.world.level.Level.OVERWORLD
                    && dx * dx + dz * dz <= (long) ARENA * ARENA && Math.abs(feet.getY() - post.getY()) <= ELEVATION;
        }

        private boolean pair(Entity target, Entity attacker) {
            UUID hurt = target.getUUID();
            UUID by = attacker == null ? null : attacker.getUUID();
            return hurt.equals(challenger) && master.equals(by) || hurt.equals(master) && challenger.equals(by);
        }
    }

    private final Map<UUID, Match> matches = new HashMap<>();
    private final Map<UUID, Offer> offers = new HashMap<>();
    private final Map<UUID, String> trails = new HashMap<>();
    private final WuxiaRecord records;

    WuxiaHall(WuxiaRecord records) {
        this.records = records;
    }

    void register() {
        ServerLivingEntityEvents.ALLOW_DAMAGE.register(this::allow);
        VanillaDamageFabric.registerDamageObserver(this::observe);
        LethalHitVeto.register(this);
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            matches.clear();
            offers.clear();
        });
        UseEntityCallback.EVENT.register((user, level, hand, entity, hit) -> {
            // 他不开交易；潜行右键才是交谈。
            if (!(entity instanceof Mob actor) || !actor.entityTags().contains(TAG)) {
                return InteractionResult.PASS;
            }
            if (user instanceof ServerPlayer player && hand == InteractionHand.MAIN_HAND && player.isShiftKeyDown()) {
                talk(player, actor);
            }
            return InteractionResult.SUCCESS;
        });
    }

    // ---- 场地 ----

    /**
     * 定下白苇馆的院子：存档里已有就沿用；有江湖布局取布局里白苇馆那一处；都没有时，给了村钟就退到钟西 {@link #FALLBACK} 格。
     * 一经定下不再变。定不下来为空（没布局、也不知道是哪口钟）。
     */
    static Optional<BlockPos> settle(ServerLevel level, Optional<WuxiaVillage> village) {
        var site = Site.get(level);
        if (site.center().isPresent()) {
            return site.center();
        }
        var planned = JianghuLayout.get(level).anchor(SITE);
        if (planned.isPresent()) {
            site.assign(planned.get(), true /* fromLayout */);
        } else if (village.isPresent()) {
            site.assign(village.get().bell().relative(Direction.WEST, FALLBACK), false /* fromLayout */);
        }
        return site.center();
    }

    /** 测试与调试：把院子定在这里（覆盖已定的）。 */
    static void assign(ServerLevel level, BlockPos center) {
        Site.get(level).assign(center, false /* fromLayout */);
    }

    /** 院子能用了：布局来的要等白苇馆铺完。 */
    static boolean open(ServerLevel level) {
        var site = Site.get(level);
        return site.center().isPresent() && (!site.fromLayout() || JianghuLayout.get(level).built(SITE));
    }

    /** 从 from 看白苇馆在哪个方向、多远（江湖布局路标的写法：「东南约一千二百步」）；还定不下来时说不知哪一边。 */
    static Component direction(ServerLevel level, BlockPos from) {
        return Site.get(level).center()
                .<Component>map(center -> Component.literal(JianghuPlan.bearing(from, center)
                        + JianghuPlan.paces(from, center)))
                .orElseGet(() -> WuxiaRoad.text("side.unknown"));
    }

    static UUID identity(BlockPos center) {
        String key = TAG + "." + center.asLong() + "." + Master.GUAN_BOSHENG.key;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    /** 关泊声此刻在场的那一个。 */
    static Optional<Mob> actor(ServerLevel level) {
        return Site.get(level).center().flatMap(center -> level.getEntity(identity(center)) instanceof Mob mob
                && mob.isAlive() ? Optional.of(mob) : Optional.empty());
    }

    /** 他平时站的那一格：院子中心附近能站人的一格。 */
    static Optional<BlockPos> post(ServerLevel level) {
        return Site.get(level).center().flatMap(center -> FateSites.feet(level, center.above())
                .or(() -> FateSites.feet(level, center)));
    }

    boolean active(UUID challenger) {
        return matches.containsKey(challenger);
    }

    boolean engaged(UUID master) {
        return matches.values().stream().anyMatch(match -> match.master.equals(master));
    }

    /** 本场已落实几着；不在场返回空。 */
    Optional<Integer> touches(UUID challenger) {
        return Optional.ofNullable(matches.get(challenger)).map(match -> match.touches);
    }

    /** 他此刻架着格挡（正在等连击的末拍）。 */
    boolean guarding(UUID challenger) {
        var match = matches.get(challenger);
        return match != null && match.guarding;
    }

    /** 这人上一场依次发生了什么（测试查原因用）。 */
    Optional<String> trail(UUID challenger) {
        return Optional.ofNullable(matches.get(challenger)).map(match -> match.trail.toString())
                .or(() -> Optional.ofNullable(trails.get(challenger)));
    }

    void leave(ServerPlayer player) {
        offers.remove(player.getUUID());
        var match = matches.get(player.getUUID());
        if (match != null) {
            settle(match, player, match.outcome == null ? Outcome.LEFT : match.outcome);
        }
    }

    private void tick(MinecraftServer server) {
        var level = server.overworld();
        if (server.getTickCount() % SECOND == 0) {
            attend(level);
        }
        for (var match : List.copyOf(matches.values())) {
            step(match);
        }
    }

    /** 有人走近院子他就在场；离岗太远又不在场次里，送回岗位。 */
    private void attend(ServerLevel level) {
        var center = Site.get(level).center();
        if (center.isEmpty() || !open(level) || !level.isPositionEntityTicking(center.get())) {
            return;
        }
        boolean near = level.players().stream().anyMatch(player -> !player.isSpectator()
                && player.position().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(center.get())) <= ARRIVE);
        if (!near) {
            return;
        }
        var post = post(level);
        if (post.isEmpty() || !level.isPositionEntityTicking(post.get())) {
            return;
        }
        var present = actor(level);
        if (present.isPresent()) {
            if (!engaged(present.get().getUUID())
                    && !post.get().closerToCenterThan(present.get().position(), STRAY)) {
                hold(present.get(), post.get());
            }
            return;
        }
        if (level.getEntity(identity(center.get())) != null) {
            return;
        }
        var name = WuxiaRoad.text("name." + Master.GUAN_BOSHENG.key);
        HumanoidVisitors.arrive(level, post.get(), identity(center.get()), name).ifPresent(mob -> {
            mob.addTag(TAG);
            StorySkins.dress(mob, Master.GUAN_BOSHENG.key);
            hold(mob, post.get());
        });
    }

    // ---- 交谈 ----

    /** 潜行右键关泊声：没上榜的、越级的都不接；坐第四席的人，他先把收手规矩说定，再给约战的选项。 */
    void talk(ServerPlayer player, Mob actor) {
        if (actor.level() != player.level() || !near(player, actor) || active(player.getUUID())) {
            return;
        }
        var snapshot = records.snapshot(player);
        if (snapshot.isEmpty()) {
            return;
        }
        var journey = snapshot.get().journey();
        RivalDuel.face(actor, player);
        if (journey.getPath().isEmpty() || !journey.getIntroduced()) {
            speak(actor, player, "hall.stranger");
            return;
        }
        int seat = journey.getSeat();
        if (seat != WuxiaRules.UNRANKED && seat < Master.GUAN_BOSHENG.seat + 1) {
            speak(actor, player, "hall.seated");
            return;
        }
        var refusal = refusal(player, actor, snapshot.get());
        if (refusal.isPresent()) {
            speak(actor, player, "refuse." + refusal.get());
            return;
        }
        speak(actor, player, "hall.terms");
        narrate(player, "terms.hall");
        var offer = new Offer(UUID.randomUUID().toString(), actor.getUUID(), player.level().getGameTime() + LIFETIME);
        offers.put(player.getUUID(), offer);
        var pick = new StoryChat.Selection(offer.nonce(), 0, 0);
        var later = new StoryChat.Selection(offer.nonce(), 0, StoryChat.LATER);
        player.sendSystemMessage(Component.empty()
                .append(StoryChat.button(WuxiaRoad.PREFIX + CHALLENGE, WuxiaRoad.text("hint." + CHALLENGE),
                        ChatFormatting.AQUA, pick, WuxiaRoad.ACTION)).append("  ")
                .append(StoryChat.button(WuxiaRoad.PREFIX + "later", WuxiaRoad.text("hint.later"),
                        ChatFormatting.GRAY, later, WuxiaRoad.ACTION)));
    }

    /** 不受理时给回话的键尾：越级、今日已打过、院子里正有一场。 */
    private Optional<String> refusal(ServerPlayer player, Mob actor, WuxiaRecord.Snapshot now) {
        if (now.journey().getSeat() != Master.GUAN_BOSHENG.requires()) {
            return Optional.of("hall.unseated");
        }
        if (!WuxiaRules.challengeable(now.journey(), Master.GUAN_BOSHENG, now.day())) {
            return Optional.of("hall.tomorrow");
        }
        if (active(player.getUUID()) || engaged(actor.getUUID()) || !matches.isEmpty()) {
            return Optional.of("hall.busy");
        }
        return Optional.empty();
    }

    /** 点了约战：只认本人最近一张、未过期、人还在他跟前；服务端重核席次与日子后开场。 */
    Optional<Component> choose(ServerPlayer player, StoryChat.Selection click) {
        var offer = offers.get(player.getUUID());
        if (offer == null || !offer.nonce().equals(click.nonce())) {
            return Optional.empty();
        }
        offers.remove(player.getUUID());
        var level = player.level();
        if (level.getGameTime() >= offer.expires()) {
            return Optional.empty();
        }
        if (click.option() == StoryChat.LATER) {
            return Optional.of(WuxiaRoad.text("reply.later"));
        }
        if (click.option() != 0 || !(level.getEntity(offer.actor()) instanceof Mob actor) || !near(player, actor)) {
            return Optional.empty();
        }
        var refusal = open(player, actor);
        return Optional.of(refusal.map(key -> WuxiaRoad.text("refuse." + key))
                .orElseGet(() -> WuxiaRoad.text("hall.agreed")));
    }

    /** 服务端复核后开场；不受理时给回话的键尾。测试和调试也走这里。 */
    Optional<String> open(ServerPlayer player, Mob actor) {
        var now = records.snapshot(player);
        if (now.isEmpty()) {
            return Optional.of("hall.unseated");
        }
        var refusal = refusal(player, actor, now.get());
        if (refusal.isPresent()) {
            return refusal;
        }
        var post = post(player.level());
        if (post.isEmpty()) {
            return Optional.of("hall.busy");
        }
        var match = new Match(player, actor, post.get());
        if (!match.inside(player)) {
            return Optional.of("hall.outside");
        }
        matches.put(match.challenger, match);
        hold(actor, post.get());
        RivalDuel.face(actor, player);
        speak(actor, player, "hall.bout.begin");
        return Optional.empty();
    }

    private static boolean near(ServerPlayer player, Mob actor) {
        return player.isAlive() && !player.isSpectator() && !player.isCreative()
                && actor.blockPosition().closerToCenterThan(player.position(), VillageEncounters.REACH);
    }

    // ---- 比试 ----

    private Optional<Match> byMaster(UUID master) {
        return matches.values().stream().filter(match -> match.master.equals(master)).findFirst();
    }

    private Optional<Match> involving(Entity entity) {
        return Optional.ofNullable(matches.get(entity.getUUID())).or(() -> byMaster(entity.getUUID()));
    }

    private boolean allow(LivingEntity target, DamageSource source, float amount) {
        // 连击的末拍来时架子还没进施放：他照样接住，伤害不落。架子已在施放里的交给守式结算，在伤害观察里认。
        var found = byMaster(target.getUUID());
        if (found.isEmpty() || found.get().outcome != null) {
            return true;
        }
        var match = found.get();
        if (source.getEntity() == null || !source.getEntity().getUUID().equals(match.challenger)
                || !match.chained() || TechniqueFabric.service().activeGuard(match.master).isPresent()) {
            return true;
        }
        match.note("架未起稳接住");
        caught(match);
        return false;
    }

    private void observe(DamageEvent event) {
        // 他那一掌打实算输，被守式接住不算；本人落在他身上：被守式接住是末拍被接，落实了算一着；其余来源伤到任一方算搅场。
        var found = involving(event.target());
        if (found.isEmpty() || found.get().outcome != null) {
            return;
        }
        var match = found.get();
        LivingEntity target = event.target();
        if (!match.pair(target, event.attacker())) {
            match.outcome = Outcome.INTERRUPTED;
            return;
        }
        if (target.getUUID().equals(match.challenger)) {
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
        var player = match.server.getPlayerList().getPlayer(match.challenger);
        if (player != null) {
            narrate(player, "hall.touch", match.touches, TOUCHES);
        }
        if (!match.guarding) {
            match.guarding = true;
            master(match).ifPresent(WuxiaHall::raise);
        }
    }

    private static void caught(Match match) {
        // 末拍被接住：这一串连击到此为止，他稍停一下还一掌。
        match.lastBeat = NEVER;
        match.counterAt = match.ticks + COUNTER_DELAY;
        var player = match.server.getPlayerList().getPlayer(match.challenger);
        if (player != null) {
            narrate(player, "hall.caught");
        }
    }

    @Override
    public boolean protects(Hit hit) {
        // 院子里两人点到为止；胜负由伤害观察判，这里只保命。
        return involving(hit.target()).filter(match -> match.pair(hit.target(), hit.attacker())).isPresent();
    }

    @Override
    public void spared(Hit hit) {
        // 致命一击被拦下时伤害观察已经先判过这一击。
    }

    private void step(Match match) {
        ServerPlayer player = match.server.getPlayerList().getPlayer(match.challenger);
        var master = master(match);
        if (match.outcome != null) {
            settle(match, player, match.outcome);
            return;
        }
        if (player == null || !player.isAlive() || player.isSpectator() || !match.inside(player)) {
            settle(match, player, Outcome.LEFT);
            return;
        }
        if (master.isEmpty() || !match.inside(master.get())) {
            settle(match, player, Outcome.INTERRUPTED);
            return;
        }
        match.ticks++;
        var mob = master.get();
        RivalDuel.face(mob, player);
        if (match.counterAt != NEVER) {
            if (match.ticks >= match.counterAt) {
                match.note("还手");
                match.counterAt = NEVER;
                match.guarding = false;
                lower(mob);
                strike(mob, player);
                match.strikeAt = match.ticks + STRIKE_INTERVAL;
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
            match.strikeAt = match.ticks + STRIKE_INTERVAL;
            match.note("出掌");
            strike(mob, player);
        }
    }

    private static Optional<Mob> master(Match match) {
        if (match.server.overworld().getEntity(match.master) instanceof Mob mob && mob.isAlive()) {
            return Optional.of(mob);
        }
        return Optional.empty();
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

    private static void strike(Mob master, ServerPlayer player) {
        // 出手走生人来客的正式入口：贴身且看得见才打得中；打完立刻收住，不追人。
        RivalDuel.face(master, player);
        HumanoidVisitors.engage(master, player);
        HumanoidVisitors.restrain(master);
        master.setPose(Pose.STANDING);
    }

    private static void hold(Mob master, BlockPos feet) {
        WuxiaBout.place(master, feet);
        HumanoidVisitors.restrain(master);
        master.setPose(Pose.STANDING);
    }

    private void settle(Match match, ServerPlayer player, Outcome outcome) {
        // 先摘掉场次再落档。胜了照第三席记进席次存档；输、退、搅都记下日子，次日再约。
        matches.remove(match.challenger);
        match.note(outcome.key);
        trails.put(match.challenger, match.trail.toString());
        if (player != null) {
            records.change(player, (journey, day) -> Optional.of(WuxiaRules.finish(journey, Master.GUAN_BOSHENG,
                    outcome, day)));
        }
        var master = master(match);
        master.ifPresent(mob -> {
            lower(mob);
            hold(mob, match.post);
        });
        if (player == null || !player.isAlive() || master.isEmpty()) {
            return;
        }
        speak(master.get(), player, "hall.bout." + outcome.key);
        if (outcome == Outcome.WON) {
            records.read(player).ifPresent(journey -> WuxiaRoad.ahead(player, journey));
        }
    }

    private static void speak(Mob actor, ServerPlayer player, String key) {
        HumanoidSpeech.SPOKE.invoker().spoke(actor, player, WuxiaRoad.text(key));
    }

    private static void narrate(ServerPlayer player, String key, Object... args) {
        player.sendSystemMessage(WuxiaRoad.text(key, args).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }
}
