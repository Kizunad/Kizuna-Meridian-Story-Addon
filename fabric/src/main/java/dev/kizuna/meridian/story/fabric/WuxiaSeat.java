package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.humanoid.fabric.BirthOutfits;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.vanilla.fabric.LethalHitVeto;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric.DamageEvent;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;

/**
 * 第三席往上坐镇据点的人共用的一套：场地一个世界一处、定下就记进存档；有人走近他就在场；潜行右键交谈，只认紧邻的下一席、
 * 本在线日没打过；点了约战服务端复核后开场；场次只放内存，逐刻核对，胜负只认服务端结算后的伤害事实，收场只写一次。
 * 各席的打法（谁出手、什么算一着、什么算输）由子类定。台词键按 {@link #part} 拼：{@code <part>.terms}、
 * {@code refuse.<part>.*}、{@code <part>.bout.<收场>} 等。
 */
abstract class WuxiaSeat<M extends WuxiaSeat.Bout> implements LethalHitVeto {
    /** 本人走到这么近，他才在场地里现身。 */
    static final double ARRIVE = 48;
    /** 离开岗位这么远、又不在场次里，送回岗位。 */
    private static final double STRAY = 4;
    static final int SECOND = 20;
    static final int NEVER = Integer.MIN_VALUE / 2;

    /**
     * 一处据点的场地：坐镇的人、存档键、老世界从村钟往哪退、场地半径与上下高差。
     * 有江湖布局的世界取布局里那一处的中心，要等铺完；据点动工前挪了地方，场地跟着挪。没有布局的老世界、
     * 和那一处四周都没有新地而没放的，退到村钟边，不放建筑；退到钟边的一经定下不再变。
     */
    static final class Ground {
        final Master master;
        final String tag;
        final int arena;
        final int elevation;
        /** 老世界从村钟退多远（东为 x 正、南为 z 正）。 */
        private final Vec3i fallback;
        private final SavedDataType<Site> type;

        Ground(Master master, String id, Vec3i fallback, int arena, int elevation) {
            this.master = master;
            this.tag = "meridian_story." + id;
            this.fallback = fallback;
            this.arena = arena;
            this.elevation = elevation;
            this.type = new SavedDataType<>(Identifier.parse("meridian_story:" + id), Site::new, Site.CODEC, null);
        }

        /** 场地存档；布局那一处挪了或不放了，读的时候跟着改，原处坐着的人撤掉。 */
        private Site site(ServerLevel level) {
            var site = level.getServer().overworld().getDataStorage().computeIfAbsent(type);
            var before = site.center;
            if (site.follow(JianghuLayout.get(level), master.site, fallback)) {
                before.ifPresent(center -> retire(level, center));
            }
            return site;
        }

        private void retire(ServerLevel level, BlockPos center) {
            if (level.getServer().overworld().getEntity(identity(center)) instanceof Mob mob) {
                mob.discard();
            }
        }

        /** 这个人坐的是早先定的旧场地：场地挪走时他那一块没载入，等载入了再撤。 */
        private boolean outdated(ServerLevel level, Entity entity) {
            return center(level).filter(center -> !identity(center).equals(entity.getUUID())).isPresent();
        }

        /** 定下场地：已有就沿用；有江湖布局取布局里那一处；都没有时，给了村钟就照退法。定不下来为空。 */
        Optional<BlockPos> settle(ServerLevel level, Optional<BlockPos> bell) {
            var site = site(level);
            site.settle(JianghuLayout.get(level), master.site, fallback, bell);
            return site.center;
        }

        /** 测试与调试：把场地定在这里（覆盖已定的）。 */
        void assign(ServerLevel level, BlockPos center) {
            site(level).assign(center, false /* fromLayout */, Optional.empty());
        }

        Optional<BlockPos> center(ServerLevel level) {
            return site(level).center;
        }

        /** 定场地时用到的那口村钟（往上一席的退法从同一口钟算）；布局来的、测试定的可能没有。 */
        Optional<BlockPos> bell(ServerLevel level) {
            return site(level).bell;
        }

        /**
         * 往上一席的退法从哪口钟算：定场地时记下的那口；没记钟的老世界场地（第八段以前定的、测试定的）照退法倒推回钟。
         * 布局来的场地没有钟，往上一席也取布局。
         */
        Optional<BlockPos> origin(ServerLevel level) {
            var site = site(level);
            if (site.bell.isPresent() || site.layout) {
                return site.bell;
            }
            return site.center.map(center -> center.subtract(fallback));
        }

        /** 场地能用了：布局来的要等那一处铺完。 */
        boolean open(ServerLevel level) {
            var site = site(level);
            return site.center.isPresent() && (!site.layout || JianghuLayout.get(level).built(master.site));
        }

        /** 从 from 看场地在哪个方向、多远（江湖布局路标的写法：「东南约一千二百步」）；还定不下来时说不知哪一边。 */
        Component direction(ServerLevel level, BlockPos from) {
            return center(level).<Component>map(center -> Component.literal(JianghuPlan.bearing(from, center)
                    + JianghuPlan.paces(from, center))).orElseGet(() -> WuxiaRoad.text("side.unknown"));
        }

        UUID identity(BlockPos center) {
            String key = tag + "." + center.asLong() + "." + master.key;
            return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        }

        /** 坐镇的人此刻在场的那一个。 */
        Optional<Mob> actor(ServerLevel level) {
            return center(level).flatMap(center -> level.getEntity(identity(center)) instanceof Mob mob
                    && mob.isAlive() ? Optional.of(mob) : Optional.empty());
        }

        /** 他平时站的那一格：场地中心附近能站人的一格。 */
        Optional<BlockPos> post(ServerLevel level) {
            return center(level).flatMap(center -> FateSites.feet(level, center.above())
                    .or(() -> FateSites.feet(level, center)));
        }
    }

    /** 场地存档：中心那一格、是不是布局给的、老世界退法用的那口钟。 */
    static final class Site extends SavedData {
        private static final Codec<Site> CODEC = RecordCodecBuilder.create(builder -> builder.group(
                BlockPos.CODEC.optionalFieldOf("center").forGetter(site -> site.center),
                Codec.BOOL.optionalFieldOf("layout", false).forGetter(site -> site.layout),
                BlockPos.CODEC.optionalFieldOf("bell").forGetter(site -> site.bell)
        ).apply(builder, Site::new));
        private Optional<BlockPos> center;
        private boolean layout;
        private Optional<BlockPos> bell;

        Site() {
            this(Optional.empty(), false, Optional.empty());
        }

        private Site(Optional<BlockPos> center, boolean layout, Optional<BlockPos> bell) {
            this.center = center;
            this.layout = layout;
            this.bell = bell;
        }

        /** 第一次定场地，见 {@link Ground#settle}；那一处不放了、先前又没记下钟的，这回给了钟就退到钟边。 */
        void settle(JianghuLayout plan, String key, Vec3i fallback, Optional<BlockPos> from) {
            boolean dropped = plan.dropped(key);
            if (center.isPresent() && !(layout && dropped)) {
                return;
            }
            var planned = dropped ? Optional.<BlockPos>empty() : plan.anchor(key);
            if (planned.isPresent()) {
                assign(planned.get(), true /* fromLayout */, from);
            } else if (from.isPresent()) {
                assign(from.get().offset(fallback), false /* fromLayout */, from);
            }
        }

        /** 布局来的场地跟着布局：据点挪了就换到新中心，不放了就退到定场地时那口钟边。换了地方返回真。 */
        boolean follow(JianghuLayout plan, String key, Vec3i fallback) {
            if (!layout || center.isEmpty()) {
                return false;
            }
            var before = center;
            if (plan.dropped(key)) {
                settle(plan, key, fallback, bell);
            } else {
                plan.anchor(key).filter(at -> !before.equals(Optional.of(at)))
                        .ifPresent(at -> assign(at, true /* fromLayout */, bell));
            }
            return !before.equals(center);
        }

        Optional<BlockPos> center() {
            return center;
        }

        private void assign(BlockPos at, boolean fromLayout, Optional<BlockPos> from) {
            center = Optional.of(at.immutable());
            layout = fromLayout;
            bell = from.map(BlockPos::immutable);
            setDirty();
        }
    }

    /** 一张邀请：对着谁、列了哪些选项。 */
    private record Offer(UUID actor, List<String> options) { }

    /** 一场比试的公共部分：谁约谁、场地中心、第几刻、落了几着、收场和逐刻经过。 */
    static class Bout {
        final MinecraftServer server;
        final UUID challenger;
        final UUID master;
        final BlockPos post;
        private final int arena;
        private final int elevation;
        int ticks;
        int touches;
        Outcome outcome;
        /** 本人躲在他够不着的地方，这一场作罢。 */
        boolean evaded;
        /** 搅了这一场的场外玩家；不是玩家搅的为空。 */
        Optional<UUID> meddler = Optional.empty();
        /** 这一场用哪一档首胜规则：开场时按席主的成长等级定下，打到收场不变。 */
        final SeatRules.Tier tier;
        /** 这一场依次发生了什么（第几刻、哪件事），收场时留给测试查原因。 */
        final StringBuilder trail = new StringBuilder();

        Bout(ServerPlayer challenger, Mob master, BlockPos post, Ground ground) {
            this.server = challenger.level().getServer();
            this.challenger = challenger.getUUID();
            this.master = master.getUUID();
            this.post = post;
            this.arena = ground.arena;
            this.elevation = ground.elevation;
            this.tier = StorySeats.tier(server, ground.master, this.challenger);
        }

        void note(String what) {
            trail.append(ticks).append(' ').append(what).append("；");
        }

        boolean inside(Entity entity) {
            return entity.level().dimension() == Level.OVERWORLD && inside(entity.blockPosition());
        }

        /** 脚踩在这一格算不算还在场子里；席主自己挪步也按这一条，不然踩着边会被当成离了场。 */
        boolean inside(BlockPos feet) {
            long dx = (long) feet.getX() - post.getX();
            long dz = (long) feet.getZ() - post.getZ();
            return dx * dx + dz * dz <= (long) arena * arena && Math.abs(feet.getY() - post.getY()) <= elevation;
        }

        boolean pair(Entity target, Entity attacker) {
            UUID hurt = target.getUUID();
            UUID by = attacker == null ? null : attacker.getUUID();
            return hurt.equals(challenger) && master.equals(by) || hurt.equals(master) && challenger.equals(by);
        }

        Optional<ServerPlayer> player() {
            return Optional.ofNullable(server.getPlayerList().getPlayer(challenger));
        }

        Optional<Mob> mob() {
            if (server.overworld().getEntity(master) instanceof Mob mob && mob.isAlive()) {
                return Optional.of(mob);
            }
            return Optional.empty();
        }
    }

    final Ground ground;
    /** 台词键里的那一段：hall、terrace。 */
    final String part;
    final WuxiaRecord records;
    final Map<UUID, M> matches = new HashMap<>();
    private final PendingChoices<Offer> offers = new PendingChoices<Offer>().followSpeakers();
    private final Map<UUID, String> trails = new HashMap<>();
    // 这一趟被打死的席主：人都走开（场地 ARRIVE 内没人）再回来才重新到场。
    private final Set<UUID> fallen = new HashSet<>();
    // 刚载入的席主里坐着旧场地的：载入当中不能撤，下一次巡看再撤。
    private final Set<Entity> loaded = new HashSet<>();

    WuxiaSeat(WuxiaRecord records, Ground ground, String part) {
        this.records = records;
        this.ground = ground;
        this.part = part;
    }

    void register() {
        ServerLivingEntityEvents.ALLOW_DAMAGE.register(this::allow);
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity.entityTags().contains(ground.tag)) {
                fallen.add(entity.getUUID());
                StoryNotables.slain(entity, ground.master.key, source);
            }
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity.entityTags().contains(ground.tag)) {
                loaded.add(entity);
            }
        });
        VanillaDamageFabric.registerDamageObserver(this::observe);
        LethalHitVeto.register(this);
        // 比试里的这一下归比试判，不另起挨打反应；制胜那一下先记下结果才问到这里，也算比试里的。
        HumanoidReactions.STRUCK.register((mob, attacker, source) -> involving(mob)
                .filter(match -> match.outcome == null || match.pair(mob, attacker)).isPresent());
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            matches.clear();
            offers.clear();
        });
        UseEntityCallback.EVENT.register((user, level, hand, entity, hit) -> {
            // 他不开交易；潜行右键才是交谈。
            if (!(entity instanceof Mob actor) || !actor.entityTags().contains(ground.tag)) {
                return InteractionResult.PASS;
            }
            if (user instanceof ServerPlayer player && hand == InteractionHand.MAIN_HAND && !offered(player, actor)
                    && player.isShiftKeyDown()) {
                talk(player, actor);
            }
            return InteractionResult.SUCCESS;
        });
    }

    // ---- 各席的打法 ----

    /** 开一场：此刻人已在场地里、复核都过了。 */
    abstract M begin(ServerPlayer player, Mob actor, BlockPos post);

    /** 比试以外挨打怎么办：默认坐镇的会武的人还手、低血退走、隔日回岗；不寻路的剑客由子类改成就地还手。 */
    String reaction() {
        return StoryReactions.WARDEN;
    }

    /** 请他到场：默认生人来客；持剑的玩家体型来客由子类另请。 */
    Optional<? extends Mob> summon(ServerLevel level, BlockPos post, UUID identity, Component name) {
        return HumanoidVisitors.arrive(level, post, identity, name);
    }

    /** 两人之间的这一下让不让落：返回假时伤害不落（他接住、让开）。只在场次未收时问。 */
    boolean allowHit(M match, LivingEntity target, DamageSource source) {
        return true;
    }

    /** 两人之间的这一下已经由服务端结算：判一着、接住或打实。 */
    abstract void struck(M match, DamageEvent event);

    /** 这一下本来要命，被拦了下来；伤害观察已经先判过这一击。 */
    void spared(M match, LivingEntity target) { }

    /** 逐刻推进：已核过人在场、他在场，刻数已加一。 */
    abstract void advance(M match, ServerPlayer player, Mob actor);

    /** 收场时让他收住手上的架势。 */
    void ended(M match, Mob actor) { }

    /** 胜了他：他说完认输的话以后，给往上一席的方向。 */
    void won(ServerPlayer player, Mob actor) {
        records.read(player).ifPresent(journey -> WuxiaRoad.ahead(player, journey));
    }

    /** 他在场、没在比试时，每次巡看调一遍：手里的家伙、场地跟着世界上的事变的，在这里补。 */
    void attended(ServerLevel level, Mob actor) { }

    /** 这一场怎么写进本人的席次；默认胜了占他这一席。 */
    WuxiaJourney recorded(M match, WuxiaJourney journey, Outcome outcome, long day) {
        return WuxiaRules.finish(journey, ground.master, outcome, day);
    }

    /** 本人爬到够不着的地方躲着、这一场作罢时他说的那一句。 */
    String evading(M match) {
        return part + ".bout.evaded";
    }

    /** 收场时他说的那一句。 */
    String closing(M match, Outcome outcome) {
        return part + ".bout." + outcome.key;
    }

    /** 胜了他以后给什么：默认赠卷，再指往上一席。 */
    void rewarded(M match, ServerPlayer player, Mob actor) {
        WuxiaGifts.bestow(records, player, actor, ground.master);
        won(player, actor);
    }

    /** 已坐上这一席或更高的人来交谈时，他先说哪一句（键尾）。 */
    String seated(ServerPlayer player, WuxiaJourney journey) {
        return "seated";
    }

    /** 已坐上这一席或更高的人来交谈时，除了说不必再比，还能办的事（选项键）。 */
    List<String> seatedOptions(ServerPlayer player, WuxiaJourney journey) {
        return List.of();
    }

    /** 点了 {@link #seatedOptions} 里的一项：返回给本人的回话。 */
    Optional<Component> seatedPick(ServerPlayer player, Mob actor, String option) {
        return Optional.empty();
    }

    /** 不论坐没坐到这一席都能同他办的事（拜师、学剑）：选项键。他此刻在比试时不问。 */
    List<String> houseOptions(ServerPlayer player) {
        return List.of();
    }

    /** 这一项归不归师门那边管。 */
    boolean houses(String option) {
        return false;
    }

    /** 点了 {@link #houseOptions} 里的一项；认不得返回假。所选已经回显过。 */
    boolean housePick(ServerPlayer player, Mob actor, String option) {
        return false;
    }

    /** 自家弟子来说话：约不了的缘由不必每回都说，直接给能办的事。 */
    boolean familiar(ServerPlayer player) {
        return false;
    }

    /** 手里拿着东西右键他：递的是他认的东西就由他接过去，返回真。 */
    boolean offered(ServerPlayer player, Mob actor) {
        return false;
    }

    /** 他此刻正忙着别的（教人练剑）：不在岗位上比划新学的式。 */
    boolean occupied(Mob actor) {
        return false;
    }

    /** {@link #seatedOptions} 里点了就开场的那一项；没有时为空串。 */
    String seatedChallenge() {
        return "";
    }

    /** 应下 {@link #seatedChallenge} 时回话的键尾。 */
    String seatedAgreed() {
        return part + ".agreed";
    }

    /** 点了 {@link #seatedChallenge}：服务端复核后开场；不受理时给回话的键尾。 */
    Optional<String> openSeated(ServerPlayer player, Mob actor) {
        return Optional.of(part + ".busy");
    }

    // ---- 查询 ----

    String challenge() {
        return part + "_challenge";
    }

    boolean active(UUID challenger) {
        return matches.containsKey(challenger);
    }

    /** 他正离岗去办自己的事（白苇馆挂名牌），一会儿自己回来：不拉回岗位，也不接话、不开场。 */
    boolean away(Mob actor) {
        return false;
    }

    boolean engaged(UUID master) {
        return matches.values().stream().anyMatch(match -> match.master.equals(master));
    }

    /** 本场用的是哪一档首胜规则；不在场返回空。 */
    Optional<SeatRules.Tier> tier(UUID challenger) {
        return Optional.ofNullable(matches.get(challenger)).map(match -> match.tier);
    }

    /** 本场已落实几着；不在场返回空。 */
    Optional<Integer> touches(UUID challenger) {
        return Optional.ofNullable(matches.get(challenger)).map(match -> match.touches);
    }

    /** 这人上一场依次发生了什么（测试查原因用）。 */
    Optional<String> trail(UUID challenger) {
        return Optional.ofNullable(matches.get(challenger)).map(match -> match.trail.toString())
                .or(() -> Optional.ofNullable(trails.get(challenger)));
    }

    void leave(ServerPlayer player) {
        offers.leave(player);
        fell(player);
    }

    /** 倒下了：正打着的这一场作罢，列过的选项留着。 */
    void fell(ServerPlayer player) {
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

    /** 有人走近场地他就在场；离岗太远又不在场次里，送回岗位。 */
    private void attend(ServerLevel level) {
        loaded.stream().filter(entity -> ground.outdated(level, entity)).forEach(Entity::discard);
        loaded.clear();
        var center = ground.center(level);
        if (center.isEmpty() || !ground.open(level) || !level.isPositionEntityTicking(center.get())) {
            return;
        }
        boolean near = level.players().stream().anyMatch(player -> !player.isSpectator()
                && player.position().distanceTo(Vec3.atCenterOf(center.get())) <= ARRIVE);
        if (!near) {
            fallen.clear();
            return;
        }
        var post = ground.post(level);
        if (post.isEmpty() || !level.isPositionEntityTicking(post.get())) {
            return;
        }
        var present = ground.actor(level);
        if (present.isPresent()) {
            // 旧档里已经坐着的人也补上账本里的成长；账本没变时这一行只做一次比较。
            StoryNotables.embody(present.get(), ground.master.key);
            // 旧档里早就坐着、没走过 summon 的，也照人物配的那一件穿上；穿过一次就记下，打坏了不补。
            BirthOutfits.dressAs(present.get(), StorySkins.outfit(ground.master.key));
            if (HumanoidReactions.profileOf(present.get()).isEmpty()) {
                // 旧档里早就坐着的人也补上挨打的反应。
                StoryReactions.assign(present.get(), reaction(), ground.tag, post.get());
            }
            // 挨了打正在还手、退走、往回走的，先由他去，不送回岗位。
            if (!engaged(present.get().getUUID()) && !away(present.get())
                    && !HumanoidReactions.busy(present.get())) {
                attended(level, present.get());
                if (!post.get().closerToCenterThan(present.get().position(), STRAY)) {
                    hold(present.get(), post.get());
                }
                // 新近学成或升了一式的，有人走近时在岗位上比划一遍。
                if (!occupied(present.get())) {
                    StoryPractice.show(present.get(), ground.master.key);
                }
            }
            return;
        }
        if (level.getEntity(ground.identity(center.get())) != null
                || fallen.contains(ground.identity(center.get()))) {
            return;
        }
        // 坐镇的人本来就在岗位上：岗位此刻有人看得见就先不现身，等没人看着再在（不当面冒出来，用户 12-15）；
        // 一直被盯着就一直不现身（orch 12-16 20:14）。
        if (!HumanoidVisitors.clearToAppear(level, post.get(), ground.identity(center.get()))) {
            return;
        }
        var name = WuxiaRoad.text("name." + ground.master.key);
        summon(level, post.get(), ground.identity(center.get()), name).ifPresent(mob -> {
            mob.addTag(ground.tag);
            StorySkins.dress(mob, ground.master.key);
            StoryNotables.embody(mob, ground.master.key);
            StoryReactions.assign(mob, reaction(), ground.tag, post.get());
            hold(mob, post.get());
        });
    }

    // ---- 交谈 ----

    /** 潜行右键：没上榜的、越级的都不接；坐紧邻下一席的人，他先说一句，再给约战的选项。已坐上来的人另有能办的事。 */
    void talk(ServerPlayer player, Mob actor) {
        if (actor.level() != player.level() || !near(player, actor) || active(player.getUUID())) {
            return;
        }
        var snapshot = records.snapshot(player);
        if (snapshot.isEmpty()) {
            return;
        }
        var journey = snapshot.get().journey();
        if (away(actor)) {
            speak(actor, player, part + ".away");
            return;
        }
        RivalDuel.face(actor, player);
        if (journey.getPath().isEmpty() || !journey.getIntroduced()) {
            speak(actor, player, part + ".stranger");
            return;
        }
        StoryNotables.greet(player, actor, ground.master.key);
        var house = engaged(actor.getUUID()) ? List.<String>of() : houseOptions(player);
        int seat = journey.getSeat();
        if (seat != WuxiaRules.UNRANKED && seat <= ground.master.seat) {
            speak(actor, player, part + "." + seated(player, journey));
            var options = new java.util.ArrayList<>(seatedOptions(player, journey));
            if (WuxiaGifts.owed(player, journey, ground.master)) {
                options.add(WuxiaGifts.ASK);
            }
            options.addAll(house);
            if (!options.isEmpty()) {
                show(player, actor, options);
            }
            return;
        }
        var refusal = refusal(player, actor, snapshot.get());
        if (refusal.isPresent()) {
            if (house.isEmpty() || !familiar(player)) {
                speak(actor, player, "refuse." + refusal.get());
                StoryNotables.waitOut(player, actor, ground.master.key, refusal.get());
            } else {
                speak(actor, player, part + ".familiar");
            }
            if (!house.isEmpty()) {
                show(player, actor, house);
            }
            return;
        }
        speak(actor, player, part + ".terms");
        narrate(player, "terms." + part);
        var options = new java.util.ArrayList<>(List.of(challenge()));
        options.addAll(house);
        show(player, actor, options);
    }

    void show(ServerPlayer player, Mob actor, List<String> options) {
        String nonce = offers.put(player, actor.getStringUUID(), actor.getDisplayName(),
                new Offer(actor.getUUID(), List.copyOf(options)));
        var line = Component.empty();
        for (int i = 0; i < options.size(); i++) {
            var pick = new StoryChat.Selection(nonce, 0, i);
            line.append(StoryChat.button(WuxiaRoad.PREFIX + options.get(i), WuxiaRoad.text("hint." + options.get(i)),
                    ChatFormatting.AQUA, pick, WuxiaRoad.ACTION)).append("  ");
        }
        var later = new StoryChat.Selection(nonce, 0, StoryChat.LATER);
        player.sendSystemMessage(line.append(StoryChat.button(WuxiaRoad.PREFIX + "later",
                WuxiaRoad.text("hint.later"), ChatFormatting.GRAY, later, WuxiaRoad.ACTION)));
    }

    /** 不受理时给回话的键尾：越级、今日已打过、场地里正有一场。 */
    private Optional<String> refusal(ServerPlayer player, Mob actor, WuxiaRecord.Snapshot now) {
        if (now.journey().getSeat() != ground.master.requires()) {
            return Optional.of(part + ".unseated");
        }
        if (!WuxiaRules.challengeable(now.journey(), ground.master, now.day())) {
            return Optional.of(part + ".tomorrow");
        }
        if (StoryNotables.laidUp(player, ground.master.key)) {
            // 他在养伤：不开场，也不占这名玩家今天的那一场。
            return Optional.of(part + "." + StoryNotables.RESTING);
        }
        if (active(player.getUUID()) || engaged(actor.getUUID()) || away(actor) || !matches.isEmpty()) {
            return Optional.of(part + ".busy");
        }
        return Optional.empty();
    }

    /** 点了邀请里的一项：只认他最近给本人的一轮、人还在他跟前；没成的不用掉这一轮。约战由服务端重核席次与日子后开场。 */
    Optional<Component> choose(ServerPlayer player, StoryChat.Selection click) {
        var round = offers.find(player, click).orElse(null);
        if (round == null) {
            return Optional.empty();
        }
        var offer = round.offer();
        if (click.option() == StoryChat.LATER) {
            if (player.level().getEntity(offer.actor()) instanceof Mob actor) {
                // 他正做给你看的（横剑）也收了。
                StoryHandover.cut(actor, player);
            }
            return Optional.of(StoryChat.accepted(player, click, WuxiaRoad.text("later"),
                    WuxiaRoad.text("reply.later")));
        }
        if (player.isCreative()) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_creative"));
        }
        if (click.option() < 0 || click.option() >= offer.options().size()
                || !player.isAlive() || player.isSpectator()) {
            return Optional.of(StoryChat.unavailable());
        }
        // 真没了的人，名下的选项已经收走；找不到的只是离得太远没载入。
        if (!(player.level().getEntity(offer.actor()) instanceof Mob actor)) {
            return Optional.of(StoryChat.tooFar(round.name()));
        }
        if (!actor.isAlive()) {
            return Optional.of(StoryChat.gone(round.name()));
        }
        if (!near(player, actor)) {
            return Optional.of(StoryChat.tooFar(round.name()));
        }
        String option = offer.options().get(click.option());
        Component label = Component.translatable(WuxiaRoad.PREFIX + option);
        if (option.equals(WuxiaGifts.ASK)) {
            // 老档补给：服务端重核坐着这一席、还没拿过；先回显所选，再由他给卷。
            var journey = records.read(player);
            if (journey.isEmpty()) {
                return Optional.of(StoryChat.unavailable());
            }
            if (!WuxiaGifts.owed(player, journey.get(), ground.master)) {
                return Optional.of(StoryChat.changed());
            }
            var echoed = StoryChat.accepted(player, click, label, Component.empty());
            WuxiaGifts.bestow(records, player, actor, ground.master);
            return Optional.of(echoed);
        }
        if (!option.equals(challenge()) && !engaged(actor.getUUID()) && houses(option)) {
            // 先回显所选，再由他开口。
            var echoed = StoryChat.accepted(player, click, label, Component.empty());
            housePick(player, actor, option);
            return Optional.of(echoed);
        }
        boolean seated = option.equals(seatedChallenge());
        if (!seated && !option.equals(challenge())) {
            return seatedPick(player, actor, option)
                    .map(reply -> StoryChat.accepted(player, click, label, reply))
                    .or(() -> Optional.of(Component.translatable("screen.meridian_story.choice_unavailable")));
        }
        var refusal = seated ? openSeated(player, actor) : open(player, actor);
        if (refusal.isPresent()) {
            StoryNotables.waitOut(player, actor, ground.master.key, refusal.get());
            return Optional.of(WuxiaRoad.text("refuse." + refusal.get()));
        }
        return Optional.of(StoryChat.accepted(player, click, label,
                WuxiaRoad.text(seated ? seatedAgreed() : part + ".agreed")));
    }

    /** 服务端复核后开场；不受理时给回话的键尾。测试和调试也走这里。 */
    Optional<String> open(ServerPlayer player, Mob actor) {
        var now = records.snapshot(player);
        if (now.isEmpty()) {
            return Optional.of(part + ".unseated");
        }
        var refusal = refusal(player, actor, now.get());
        if (refusal.isPresent()) {
            return refusal;
        }
        var post = ground.post(player.level());
        if (post.isEmpty()) {
            return Optional.of(part + ".busy");
        }
        var match = begin(player, actor, post.get());
        if (!match.inside(player)) {
            return Optional.of(part + ".outside");
        }
        start(match, player, actor, part + ".bout.begin");
        return Optional.empty();
    }

    /** 复核都过了：场次记上，他站回岗位、面向本人，说开场那一句。 */
    void start(M match, ServerPlayer player, Mob actor, String line) {
        matches.put(match.challenger, match);
        StoryHandover.cut(actor);
        hold(actor, match.post);
        RivalDuel.face(actor, player);
        speak(actor, player, line);
    }

    static boolean near(ServerPlayer player, Mob actor) {
        return player.isAlive() && !player.isSpectator() && !player.isCreative()
                && actor.blockPosition().closerToCenterThan(player.position(), VillageEncounters.REACH);
    }

    // ---- 比试 ----

    private Optional<M> byMaster(UUID master) {
        return matches.values().stream().filter(match -> match.master.equals(master)).findFirst();
    }

    Optional<M> involving(Entity entity) {
        return Optional.ofNullable(matches.get(entity.getUUID())).or(() -> byMaster(entity.getUUID()));
    }

    private boolean allow(LivingEntity target, DamageSource source, float amount) {
        // 场上两人的剑带不到钟边看热闹的人：伤了他们，他们要还手，这一场就被自己搅了。
        if (target instanceof Mob mob && source.getEntity() != null && WuxiaVillage.seat(mob).isPresent()
                && involving(target).isEmpty() && involving(source.getEntity()).isPresent()) {
            return false;
        }
        var found = involving(target);
        if (found.isEmpty() || found.get().outcome != null || !found.get().pair(target, source.getEntity())) {
            return true;
        }
        return allowHit(found.get(), target, source);
    }

    private void observe(DamageEvent event) {
        // 两人之间的这一下交给各席的打法判；其余来源伤到任一方算搅场。
        var found = involving(event.target());
        if (found.isEmpty() || found.get().outcome != null) {
            return;
        }
        var match = found.get();
        if (!match.pair(event.target(), event.attacker())) {
            match.note("场外来的一下 " + event.source().type().msgId() + "，"
                    + (event.attacker() == null ? "没有人" : event.attacker().getName().getString()) + " 打 "
                    + event.target().getName().getString());
            match.outcome = Outcome.INTERRUPTED;
            match.meddler = StoryNotables.meddler(event.attacker());
            return;
        }
        struck(match, event);
    }

    @Override
    public boolean protects(Hit hit) {
        // 两人点到为止；胜负由伤害观察判，这里只保命。
        return involving(hit.target()).filter(match -> match.pair(hit.target(), hit.attacker())).isPresent();
    }

    @Override
    public void spared(Hit hit) {
        involving(hit.target()).filter(match -> match.outcome == null)
                .ifPresent(match -> spared(match, hit.target()));
    }

    private void step(M match) {
        var player = match.player().orElse(null);
        var master = match.mob();
        if (match.outcome != null) {
            settle(match, player, match.outcome);
            return;
        }
        if (player == null || !player.isAlive() || player.isSpectator() || !match.inside(player)) {
            match.note(player == null ? "本人不在了" : "本人出了场子 " + player.blockPosition());
            settle(match, player, Outcome.LEFT);
            return;
        }
        if (master.isPresent() && BoutEvasion.spoiled(master.get(), player, match.inside(master.get()))) {
            match.note("本人躲在够不着的地方");
            match.evaded = true;
            settle(match, player, Outcome.INTERRUPTED);
            return;
        }
        if (master.isEmpty() || !match.inside(master.get())) {
            match.note(master.map(mob -> "他出了场子 " + mob.blockPosition()).orElse("他不在了"));
            settle(match, player, Outcome.INTERRUPTED);
            return;
        }
        match.ticks++;
        RivalDuel.face(master.get(), player);
        advance(match, player, master.get());
    }

    static void hold(Mob master, BlockPos feet) {
        WuxiaBout.place(master, feet);
        HumanoidVisitors.restrain(master);
        master.setPose(Pose.STANDING);
    }

    /** 出手走生人来客的正式入口：贴身且看得见才打得中；打完立刻收住，不追人。 */
    static void strike(Mob master, ServerPlayer player) {
        RivalDuel.face(master, player);
        HumanoidVisitors.engage(master, player);
        HumanoidVisitors.restrain(master);
        master.setPose(Pose.STANDING);
    }

    private void settle(M match, ServerPlayer player, Outcome outcome) {
        // 先摘掉场次再落档。胜了照这一席记进席次存档；输、退、搅都记下日子，次日再约。
        matches.remove(match.challenger);
        match.note(outcome.key);
        trails.put(match.challenger, match.trail.toString());
        if (player != null) {
            records.change(player, (journey, day) -> Optional.of(recorded(match, journey, outcome, day)));
        }
        var master = match.mob();
        StoryNotables.settled(match.server, ground.master.key, match.challenger, outcome, master);
        match.meddler.ifPresent(meddler -> StoryNotables.disrupted(match.server, ground.master.key, meddler));
        master.ifPresent(mob -> {
            ended(match, mob);
            hold(mob, match.post);
        });
        if (player == null || !player.isAlive() || master.isEmpty()) {
            return;
        }
        speak(master.get(), player, match.evaded ? evading(match) : closing(match, outcome));
        if (outcome == Outcome.WON) {
            rewarded(match, player, master.get());
        }
    }

    static void speak(Mob actor, ServerPlayer player, String key, Object... args) {
        HumanoidSpeech.SPOKE.invoker().spoke(actor, player, WuxiaRoad.text(key, args));
    }

    static void narrate(ServerPlayer player, String key, Object... args) {
        player.sendSystemMessage(WuxiaRoad.text(key, args).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }
}
