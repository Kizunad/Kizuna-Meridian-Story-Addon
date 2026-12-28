package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.fabric.MeridianCommands;
import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameFollowup;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FameRecord;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import dev.kizuna.meridian.story.server.FameRules;
import dev.kizuna.meridian.story.server.FameRules.Moment;
import dev.kizuna.meridian.story.server.FameRules.Reading;
import dev.kizuna.meridian.story.server.FameRules.Tier;
import dev.kizuna.meridian.story.server.FameRules.Visitor;
import dev.kizuna.meridian.story.server.GrievanceRules;
import dev.kizuna.meridian.story.server.GrievanceRules.Ending;
import dev.kizuna.meridian.story.server.MerchantStanding.Leaning;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItem;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * 名声招来的访客（访客调度）：名气到档、到了日子、玩家在合适的地方又不忙，就从远处走来一位访客。
 * 到了以后开口说明来意，聊天栏给几个选项；玩家应、拒、不理各有结果，办完事一律走远、没人看见才消失。
 * 0.1.1 三位：挑战者（点到为止的切磋）、慕名的行商（好价卖一卷你没学过的卷）、赏金客（先喊话，可给钱了结，
 * 不给就接进来犯的轻场打一场，打到三成血以下会退走）。另有苦主：冲着账上某一案来讨说法，不进抽签，
 * 赶走他会去请一位赏金客（{@link GrievanceRules}）。规则在 {@link FameRules}；设计见会话仓
 * handoff/i5-c4-c8-work/fame-visitors/DESIGN.md。
 */
public final class FameVisits {
    static final String PREFIX = "story.meridian_story.fame.";
    /** 赏金客接进来犯轻场时用的队伍表（只用来认场，人是自己走来的这一位）。 */
    static final String BOUNTY_PARTY = "meridian_story:bounty_hunter";
    static final Identifier ACTION = Identifier.parse("meridian_story:fame");
    private static final int STEP = 20;
    /** 到了以后这么久没人理，算不理：至少等三分钟，给人读完再点的工夫；走前说一句告辞。 */
    static final int IGNORED_TICKS = 180 * 20;
    /** 赏金客喊完话等这么久，不给钱就动手；等到一半催一句。 */
    static final int HUNTER_PATIENCE = 60 * 20;
    /** 被找的人走开这么远、这么久，访客告辞。 */
    private static final double AWAY = 48;
    private static final int AWAY_TICKS = 60 * 20;
    /** 一下到了这么远（死后在远处重生、被传走）：访客身边那一片说卸载就卸载，当场送走，不等那一分钟。 */
    private static final double STRAYED = 128;
    /** 战斗中：16 格内有生物盯着玩家，或 10 秒内被生物打过。 */
    private static final double COMBAT_RADIUS = 16;
    private static final int HURT_RECENT = 10 * 20;
    /** 别的玩家的访客在这么近，这名玩家这一刻不来人。 */
    private static final double OTHER_VISIT = 64;
    /** 赏金客血量掉到三成以下就退走（算打退）。 */
    private static final float HUNTER_BREAKS = 0.3F;
    /** 白天：一天里第 1000–11000 刻。 */
    private static final long DAY_START = 1000;
    private static final long DAY_END = 11000;
    private static final long DAY_LENGTH = 24000;
    /** 慕名行商的卷：底价多少铜，再按正派店的价码规则、再打九折。 */
    static final long ADMIRER_SCROLL_COPPER = 120;
    static final int ADMIRER_DISCOUNT_PERMILLE = 900;
    private static final int PERMILLE = 1000;
    /** 切磋赢了入账的分。 */
    static final int SPAR_WON = 3;
    /** 挑战者输几次以后用哪一档出生。 */
    private static final int TRUE_QI_RANK = 3;

    /** 选项。 */
    static final int ACCEPT = 0;
    static final int DECLINE = 1;
    static final int TEACH = 2;
    static final int PART = 3;
    /** 苦主的几项；{@link #ACCEPT} 是赔钱，{@link #DECLINE} 是赶走。 */
    static final int ADMIT = 4;
    static final int GIVE_BACK = 5;
    /** 赔一卷书的价。 */
    static final int GRIEVANCE_COPPER = 120;
    /** 苦主挨了打，这么久还没跑起来就让他走开。 */
    private static final int FLED_GRACE = 40;
    /** 私下请来的赏金客另有一套话，不提榜文。 */
    static final String HIRED_VOICE = "hired_hunter";
    private static final String NO_CASE = "roadside/0";

    private static Predicate<ServerPlayer> bountyPosted = player -> false;

    enum Stage { WALKING, WAITING, SPARRING, FIGHTING, AFTER, FLED }

    /** 这一趟谁来、为哪一案来；照名气抽来的没有案。 */
    private record Call(Visitor visitor, String cause) { }

    private static final class Visit {
        private final Visitor visitor;
        private final UUID guest;
        /** 他是在哪个世界走来的：玩家之后可能去了别的世界，找他、送他都照这个。 */
        private final ResourceKey<Level> home;
        private final int wave;
        private Stage stage = Stage.WALKING;
        private int since;
        private String nonce = "";
        private long revision;
        private long ticket;
        private int awaySince = -1;
        private boolean pressed;
        /** 为哪一案来的：苦主是案号，私下请来的赏金客是待来名单里的上下文，其余为空。 */
        private final String cause;

        private Visit(Call call, UUID guest, ResourceKey<Level> home, int wave, int since) {
            this.home = home;
            this.visitor = call.visitor();
            this.cause = call.cause();
            this.guest = guest;
            this.wave = wave;
            this.since = since;
        }

        private boolean hired() {
            return visitor == Visitor.BOUNTY_HUNTER && !cause.isEmpty();
        }

        /** 他说的话在语言文件里的那一段。 */
        private String voice() {
            return hired() ? HIRED_VOICE : visitor.key;
        }
    }

    private final StoryStore store;
    private final FameSpar spar;
    private final Map<UUID, Visit> visits = new HashMap<>();
    private final Map<UUID, Visitor> forced = new HashMap<>();

    FameVisits(StoryStore store) {
        this.store = store;
        this.spar = new FameSpar(this::sparred);
    }

    /**
     * 榜文那边登记「榜上贴的是不是拿这名玩家的悬赏」（{@link FameBoards#wanted}）；照榜拿人的赏金客只在贴着时来。
     * 没登记时当作没贴。
     */
    public static void bountyNotice(Predicate<ServerPlayer> posted) {
        bountyPosted = posted;
    }

    /**
     * 别的剧情往这名玩家的待来名单里送一位访客：到了 earliest（本人在线刻）以后，下一次到期时优先抽它。
     * 同一位只留最早的一条。别的仓经 {@link dev.kizuna.meridian.story.api.StoryEncounters#invite} 送。
     */
    public boolean enqueue(ServerPlayer player, String visitor, long earliest, String context) {
        if (Visitor.of(visitor).filter(found -> !found.personal()).isEmpty() || context.startsWith(FameRules.HIRED)) {
            return false;
        }
        return store.change(player, view -> fame(view.progress(), record -> {
            if (record.getFollowupsList().stream().anyMatch(next -> next.getVisitor().equals(visitor)
                    && !FameRules.hired(next))) {
                return record;
            }
            return record.toBuilder().addFollowups(FameFollowup.newBuilder().setVisitor(visitor)
                    .setEarliest(earliest).setContext(context)).build();
        }));
    }

    void register() {
        spar.register();
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        ServerPlayerEvents.LEAVE.register(this::leave);
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayer player) {
                spar.abort(player);
            } else if (source.getEntity() instanceof ServerPlayer killer) {
                slain(killer, entity.getUUID());
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            visits.clear();
            forced.clear();
        });
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (player instanceof ServerPlayer owner && owner.isShiftKeyDown() && hand == InteractionHand.MAIN_HAND) {
                var visit = visits.get(owner.getUUID());
                if (visit != null && visit.guest.equals(entity.getUUID()) && visit.stage == Stage.WAITING
                        && entity instanceof Mob guest) {
                    FameActs.talk(guest, visit.visitor);
                    offer(owner, guest, visit);
                    return InteractionResult.SUCCESS;
                }
            }
            return InteractionResult.PASS;
        });
        registerCommand();
    }

    // ---- 调度 ----

    private void tick(MinecraftServer server) {
        if (server.getTickCount() % STEP != 0) {
            // 动手的那一位每刻都看：血掉到三成就得当刻退走，隔一秒再看会被一刀打死。
            // 走来的也每刻看：到了当刻就接上到场那一下，隔一会儿才接，中间会垂手站着、扁担歪倒。
            for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
                var visit = visits.get(player.getUUID());
                if (visit != null && (visit.stage == Stage.FIGHTING || visit.stage == Stage.WALKING
                        || gone(player, visit))) {
                    advance(player, visit, server.getTickCount());
                }
            }
            return;
        }
        int now = server.getTickCount();
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            var visit = visits.get(player.getUUID());
            if (visit != null) {
                advance(player, visit, now);
            } else {
                schedule(player, now);
            }
        }
    }

    private void schedule(ServerPlayer player, int now) {
        if (!player.isAlive() || player.isCreative() || player.isSpectator()) {
            return;
        }
        var found = store.read(player);
        if (found.isEmpty()) {
            return;
        }
        var view = found.get();
        Reading reading = FameRules.reading(Hearsay.known(view));
        long online = view.facts().ticks();
        long seed = seed(player);
        FameRecord record = view.progress().getFame();
        FameRecord settled = FameRules.settle(record, reading, online, seed);
        if (!settled.equals(record)) {
            store.change(player, current -> fame(current.progress(), ignored -> settled));
        }
        Visitor wanted = forced.get(player.getUUID());
        Optional<Call> called = wanted != null ? Optional.of(new Call(wanted, cause(wanted, view)))
                : called(player, view, settled, online, seed);
        if (called.isEmpty() && !FameRules.due(settled, online)) {
            return;
        }
        if (busy(player, view)) {
            if (called.isEmpty()) {
                store.change(player, current -> fame(current.progress(),
                        present -> FameRules.busy(present, reading, online)));
            }
            return;
        }
        Optional<Call> picked = called.or(() -> FameRules.pick(reading, ripe(settled, online), moment(player), seed)
                .map(visitor -> new Call(visitor, "")));
        if (picked.isEmpty()) {
            return;
        }
        Call call = picked.get();
        Visitor visitor = call.visitor();
        UUID guestId = call.cause().isEmpty() ? guestId(player, settled.getWave() + 1)
                : guestId(player, call.cause() + "@" + online);
        var guest = HumanoidVisitors.approach(player, guestId, Component.translatable(PREFIX + visitor.key + ".name"),
                form(visitor, reading, settled));
        if (guest.isEmpty()) {
            // 找不到看不见又走得到的落脚点、或全服在路上的已满：下一次检查再试。
            return;
        }
        FameActs.cast(guest.get(), visitor);
        // 挑战者、赏金客会武，挨打还手；慕名的行商不会武，先求饶再跑；苦主不会武，挨打就跑。
        StoryReactions.assign(guest.get(), switch (visitor) {
            case ADMIRER -> StoryReactions.PLEADER;
            case AGGRIEVED -> StoryReactions.FLEER;
            case CHALLENGER, BOUNTY_HUNTER -> StoryReactions.FIGHTER;
        }, "fame:" + guestId);
        forced.remove(player.getUUID());
        visits.put(player.getUUID(), new Visit(call, guestId, player.level().dimension(),
                settled.getWave() + 1, now));
        store.change(player, current -> fame(current.progress(), present -> {
            if (visitor == Visitor.AGGRIEVED) {
                return GrievanceRules.sent(present, online);
            }
            return call.cause().isEmpty() ? FameRules.arrived(present, visitor, reading, online, seed)
                    : FameRules.hiredSent(present, call.cause(), online);
        }));
    }

    /** 不等名气那一拨、为某一案专程来的：先是苦主，再是他请来的人；此刻的地方和时辰不合适就先不来。 */
    private Optional<Call> called(ServerPlayer player, StoryStore.View view, FameRecord record, long online, long seed) {
        var grievance = GrievanceRules.due(Hearsay.known(view), record, online, seed);
        var hired = FameRules.hiredDue(record, online);
        if (grievance.isEmpty() && hired.isEmpty()) {
            return Optional.empty();
        }
        var moment = moment(player);
        return grievance.filter(cause -> Visitor.AGGRIEVED.suits(moment))
                .map(cause -> new Call(Visitor.AGGRIEVED, cause))
                .or(() -> hired.filter(cause -> Visitor.BOUNTY_HUNTER.suits(moment))
                        .map(cause -> new Call(Visitor.BOUNTY_HUNTER, cause)));
    }

    /** 点名请来的苦主为哪一案：账上还没了结的头一案，没有就当一桩没有号的。 */
    private static String cause(Visitor wanted, StoryStore.View view) {
        return wanted != Visitor.AGGRIEVED ? "" : GrievanceRules.open(Hearsay.known(view),
                view.progress().getFame()).orElse(NO_CASE);
    }

    private static FameRecord ripe(FameRecord record, long online) {
        // 待来名单里还没到最早时刻的，这一拨不算。
        var ready = record.getFollowupsList().stream().filter(next -> next.getEarliest() <= online).toList();
        return record.toBuilder().clearFollowups().addAllFollowups(ready).build();
    }

    private Moment moment(ServerPlayer player) {
        long clock = player.level().getOverworldClockTime() % DAY_LENGTH;
        boolean daytime = clock >= DAY_START && clock <= DAY_END;
        return new Moment(FamePlaces.venue(player), daytime, bountyPosted.test(player));
    }

    private boolean busy(ServerPlayer player, StoryStore.View view) {
        // 睡觉、开着界面、战斗中、有来犯在排或在场、别的仓正占着他、近处别的玩家正有访客、遮着脸认不出来：这一刻都不来人。
        if (Faces.hidden(player) || engaged(player) || view.crisis().hasPending() || StoryEncounterDesk.occupied(player)) {
            return true;
        }
        for (Visit other : visits.values()) {
            if (player.level().getEntity(other.guest) instanceof Mob guest
                    && guest.distanceTo(player) <= OTHER_VISIT) {
                return true;
            }
        }
        return false;
    }

    /** 这名玩家跟前此刻有没有访客（走来的路上也算）。 */
    boolean hosting(UUID player) {
        return visits.containsKey(player);
    }

    /** 手上正有事：睡觉、开着界面、刚被打过、有生物正盯着他。 */
    static boolean engaged(ServerPlayer player) {
        if (player.isSleeping() || player.containerMenu != player.inventoryMenu) {
            return true;
        }
        if (player.getLastHurtByMob() != null && player.tickCount - player.getLastHurtByMobTimestamp() < HURT_RECENT) {
            return true;
        }
        var near = player.getBoundingBox().inflate(COMBAT_RADIUS);
        return !player.level().getEntitiesOfClass(Mob.class, near, mob -> mob.getTarget() == player).isEmpty();
    }

    private static HumanoidVisitors.Guest<? extends Mob> form(Visitor visitor, Reading reading, FameRecord record) {
        return switch (visitor) {
            case CHALLENGER -> new HumanoidVisitors.Guest<>(EntityTypes.VILLAGER,
                    record.getChallengerRank() >= TRUE_QI_RANK ? HumanoidTier.TRUE_QI
                            : record.getChallengerRank() > 0 ? HumanoidTier.WANDERING_QI : null);
            case ADMIRER, AGGRIEVED -> new HumanoidVisitors.Guest<>(EntityTypes.VILLAGER, null);
            case BOUNTY_HUNTER -> new HumanoidVisitors.Guest<>(EntityTypes.VINDICATOR,
                    reading.tier() == Tier.RENOWNED ? HumanoidTier.TRUE_QI : HumanoidTier.WANDERING_QI);
        };
    }

    static UUID guestId(ServerPlayer player, int wave) {
        return guestId(player, String.valueOf(wave));
    }

    private static UUID guestId(ServerPlayer player, String visit) {
        String id = "fame/" + player.getUUID() + "/" + visit;
        return UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8));
    }

    private static long seed(ServerPlayer player) {
        return player.level().getServer().overworld().getSeed() ^ player.getUUID().getMostSignificantBits()
                ^ player.getUUID().getLeastSignificantBits();
    }

    // ---- 一位访客从到场到告辞 ----

    private void advance(ServerPlayer player, Visit visit, int now) {
        if (visit.stage != Stage.FIGHTING && gone(player, visit)) {
            retire(player, visit, StoryChat.gone(name(visit)));
            visits.remove(player.getUUID());
            dismiss(player, visit);
            return;
        }
        Mob guest = find(player, visit).filter(Mob::isAlive).orElse(null);
        if (visit.visitor == Visitor.AGGRIEVED && visit.stage != Stage.FLED && guest.getLastHurtByMob() == player) {
            struck(player, visit, guest, now);
            return;
        }
        if (guest != null && HumanoidReactions.busy(guest)
                && (visit.stage == Stage.WALKING || visit.stage == Stage.WAITING || visit.stage == Stage.AFTER)) {
            // 走来路上、搭话时挨了打：正在还手、求饶、逃的，先由他去；收了手再接着等回话（逃走的人就此不在）。
            return;
        }
        switch (visit.stage) {
            case WALKING -> walking(player, visit, guest, now);
            case WAITING -> waiting(player, visit, guest, now);
            case SPARRING -> {
                if (spar.active(player.getUUID())) {
                    spar.step(player, guest);
                } else {
                    // 比到一半玩家死了：没比完，他告辞，不一直站着等。
                    speak(guest, player, "challenger.unfinished");
                    depart(player, visit, guest);
                }
            }
            case FIGHTING -> fighting(player, visit, guest);
            case AFTER -> waiting(player, visit, guest, now);
            case FLED -> {
                // 逃的路归类人那边派；一直没跑起来，或跑完站住了，就让他走开。
                if (now - visit.since >= FLED_GRACE && !HumanoidReactions.busy(guest)) {
                    visits.remove(player.getUUID());
                    if (!HumanoidVisitors.withdrawing(guest)) {
                        HumanoidVisitors.withdraw(guest, player.getUUID());
                    }
                }
            }
        }
    }

    private static ServerLevel home(ServerPlayer player, Visit visit) {
        return player.level().getServer().getLevel(visit.home);
    }

    private static Optional<Mob> find(ServerPlayer player, Visit visit) {
        return home(player, visit).getEntity(visit.guest) instanceof Mob guest ? Optional.of(guest) : Optional.empty();
    }

    /** 这一趟走不下去了：他不在了、死了，或者玩家去了别的世界、一下到了很远的地方。 */
    private static boolean gone(ServerPlayer player, Visit visit) {
        return find(player, visit).filter(guest -> guest.isAlive() && !strayed(player, guest)).isEmpty();
    }

    static boolean strayed(ServerPlayer player, Mob guest) {
        return player.level() != guest.level() || player.distanceTo(guest) > STRAYED;
    }

    /** 不告辞就送走：没人看见就当场离开，别的玩家看得见就走远。查不到人时他那一片可能正在卸载，也要送。 */
    private void dismiss(ServerPlayer player, Visit visit) {
        spar.abort(player);
        FameActs.drop(visit.guest);
        HumanoidApproaches.release(visit.guest);
        var guest = find(player, visit);
        guest.ifPresent(Mob::clearHome);
        if (guest.filter(mob -> !mob.isAlive() || HumanoidVisitors.withdrawing(mob)).isEmpty()) {
            HumanoidVisitors.depart(home(player, visit), visit.guest);
        }
    }

    private void walking(ServerPlayer player, Visit visit, Mob guest, int now) {
        var phase = HumanoidApproaches.phase(visit.guest);
        if (phase.isEmpty() || phase.get() == HumanoidApproaches.Phase.FAILED) {
            HumanoidApproaches.release(visit.guest);
            visits.remove(player.getUUID());
            if (phase.isEmpty() && !HumanoidVisitors.withdrawing(guest)) {
                // 路上挨了打、打完收了手的：这趟不来了，走开，不留在半路站着。
                HumanoidVisitors.withdraw(guest, player.getUUID());
            }
            return;
        }
        if (phase.get() != HumanoidApproaches.Phase.ARRIVED) {
            return;
        }
        HumanoidApproaches.release(visit.guest);
        FameActs.arrive(guest, visit.visitor, visit.hired() ? "talk" : "arrive");
        if (visit.hired()) {
            store.change(player, view -> fame(view.progress(), record -> FameRules.hiredCame(record, visit.cause)));
        }
        if (visit.visitor == Visitor.BOUNTY_HUNTER) {
            // 生成那一刻他的区块不一定能按 uuid 查到人，走到跟前再学。
            FameArms.study(guest);
        }
        visit.stage = Stage.WAITING;
        visit.since = now;
        StoryChat.narrate(player, PREFIX + visit.voice() + ".scene");
        // 有外号的，上门的人先叫外号；苦主只认得抢书的人，不讲这个。
        var nickname = visit.visitor == Visitor.AGGRIEVED ? Optional.<String>empty() : StoryFabric.nicknames.of(player);
        if (visit.visitor == Visitor.CHALLENGER && Breakthroughs.talked(player)) {
            // 刚破了境的，后辈先提这件事。
            HumanoidSpeech.SPOKE.invoker().spoke(guest, player,
                    Component.translatable(PREFIX + visit.voice() + ".greeting.breakthrough"));
            offer(player, guest, visit);
            return;
        }
        HumanoidSpeech.SPOKE.invoker().spoke(guest, player, nickname
                .map(key -> Component.translatable(PREFIX + visit.voice() + ".greeting.named", Nicknames.name(key)))
                .orElseGet(() -> Component.translatable(PREFIX + visit.voice() + ".greeting")));
        offer(player, guest, visit);
    }

    private void waiting(ServerPlayer player, Visit visit, Mob guest, int now) {
        FameActs.look(guest, player.position());
        if (visit.visitor == Visitor.BOUNTY_HUNTER && visit.stage == Stage.WAITING) {
            if (now - visit.since >= HUNTER_PATIENCE) {
                fight(player, visit, guest);
                return;
            }
            if (!visit.pressed && now - visit.since >= HUNTER_PATIENCE / 2) {
                visit.pressed = true;
                speak(guest, player, visit.voice() + ".press");
            }
        }
        boolean away = player.distanceTo(guest) > AWAY;
        if (away && visit.awaySince < 0) {
            visit.awaySince = now;
        } else if (!away) {
            visit.awaySince = -1;
        }
        if (now - visit.since >= IGNORED_TICKS || away && now - visit.awaySince >= AWAY_TICKS) {
            speak(guest, player, visit.voice() + ".ignored");
            if (visit.visitor == Visitor.AGGRIEVED) {
                close(player, visit, GrievanceRules.unanswered(visit.cause, seed(player)));
                FameActs.gesture(guest, visit.visitor, "relent");
            }
            depart(player, visit, guest);
        }
    }

    private void offer(ServerPlayer player, Mob guest, Visit visit) {
        // 每次给出选项都换一张新票据；旧按钮按过期处理。
        visit.nonce = UUID.randomUUID().toString();
        visit.revision++;
        String key = PREFIX + visit.voice() + ".";
        Component row = switch (visit.visitor) {
            case CHALLENGER -> visit.stage == Stage.AFTER
                    ? buttons(visit, key, new int[] {TEACH, PART}, new String[] {"teach", "part"})
                    : buttons(visit, key, new int[] {ACCEPT, DECLINE}, new String[] {"accept", "decline"});
            case ADMIRER -> admirerRow(player, guest, visit, key);
            case BOUNTY_HUNTER -> hunterRow(player, visit, key);
            case AGGRIEVED -> aggrievedRow(player, visit, key);
        };
        player.sendSystemMessage(row);
    }

    private static Component buttons(Visit visit, String key, int[] options, String[] labels) {
        var row = Component.empty();
        for (int i = 0; i < options.length; i++) {
            var selection = new StoryChat.Selection(visit.nonce, visit.revision, options[i]);
            row.append(StoryChat.button(key + labels[i], Component.translatable(key + labels[i] + "_hint"),
                    i == 0 ? ChatFormatting.GOLD : ChatFormatting.GRAY, selection));
            if (i + 1 < options.length) {
                row.append(" ");
            }
        }
        return row;
    }

    /** 聊天按钮点回来：票据只属于本人、只认当前这一张。 */
    Optional<Component> choose(ServerPlayer player, StoryChat.Selection selection) {
        var visit = visits.get(player.getUUID());
        if (visit == null || !visit.nonce.equals(selection.nonce())) {
            return Optional.empty();
        }
        if (selection.revision() != visit.revision
                || !(player.level().getEntity(visit.guest) instanceof Mob guest) || !guest.isAlive()) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        visit.nonce = "";
        String key = PREFIX + visit.voice() + ".";
        return switch (visit.visitor) {
            case CHALLENGER -> challenger(player, visit, guest, selection, key);
            case ADMIRER -> admirer(player, visit, guest, selection, key);
            case BOUNTY_HUNTER -> hunter(player, visit, guest, selection, key);
            case AGGRIEVED -> aggrieved(player, visit, guest, selection, key);
        };
    }

    /** 这一行没点就过去了：记下缘由，再点时说得清。点过的那行票据已经清空，不会走到这里。 */
    private static void retire(ServerPlayer player, Visit visit, Component reason) {
        if (!visit.nonce.isEmpty()) {
            StoryChat.retire(player.getUUID(), visit.nonce, reason);
            visit.nonce = "";
        }
    }

    private static Component name(Visit visit) {
        return Component.translatable(PREFIX + visit.visitor.key + ".name");
    }

    private void depart(ServerPlayer player, Visit visit, Mob guest) {
        // 告辞：前面排着的手势和告辞那一下做完，再背离玩家走远，没人看见才消失。
        retire(player, visit, StoryChat.gone(name(visit)));
        visits.remove(player.getUUID());
        UUID owner = player.getUUID();
        FameActs.leave(guest, visit.visitor, false /* yielded */, mob -> HumanoidVisitors.withdraw(mob, owner));
    }

    private void leave(ServerPlayer player) {
        // 下线：访客当场清走；切磋没比完。
        spar.abort(player);
        forced.remove(player.getUUID());
        var visit = visits.remove(player.getUUID());
        if (visit != null && visit.stage == Stage.FIGHTING) {
            find(player, visit).ifPresent(Mob::clearHome);
        } else if (visit != null) {
            dismiss(player, visit);
        }
    }

    // ---- 挑战者 ----

    private Optional<Component> challenger(ServerPlayer player, Visit visit, Mob guest,
                                           StoryChat.Selection selection, String key) {
        int option = selection.option();
        if (visit.stage == Stage.WAITING && option == ACCEPT) {
            visit.stage = Stage.SPARRING;
            FameActs.unsettle(guest, visit.visitor);
            speak(guest, player, "challenger.begin");
            spar.open(player, guest);
            return Optional.of(StoryChat.accepted(player, selection, Component.translatable(key + "accept"),
                    Component.empty()));
        }
        if (visit.stage == Stage.WAITING && option == DECLINE) {
            speak(guest, player, "challenger.declined");
            depart(player, visit, guest);
            return Optional.of(StoryChat.accepted(player, selection, Component.translatable(key + "decline"),
                    Component.empty()));
        }
        if (visit.stage == Stage.AFTER && (option == TEACH || option == PART)) {
            if (option == TEACH) {
                store.change(player, view -> fame(view.progress(),
                        record -> FameRules.owed(record, Visitor.CHALLENGER.key)));
                speak(guest, player, "challenger.taught");
            } else {
                speak(guest, player, "challenger.parted");
            }
            depart(player, visit, guest);
            String label = option == TEACH ? "teach" : "part";
            return Optional.of(StoryChat.accepted(player, selection, Component.translatable(key + label),
                    Component.empty()));
        }
        return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
    }

    private void sparred(ServerPlayer player, FameSpar.Result result) {
        var visit = visits.get(player.getUUID());
        if (visit == null || !(player.level().getEntity(visit.guest) instanceof Mob guest)) {
            return;
        }
        switch (result) {
            case WON -> {
                store.change(player, view -> deed(view, visit, "spar_won", SPAR_WON));
                speak(guest, player, "challenger.lost");
                FameActs.settle(guest, visit.visitor);
                FameActs.gesture(guest, visit.visitor, "concede");
                visit.stage = Stage.AFTER;
                visit.since = player.level().getServer().getTickCount();
                offer(player, guest, visit);
            }
            case LOST -> {
                store.change(player, view -> fame(view.progress(), FameRules::challengerRose));
                speak(guest, player, "challenger.won");
                FameActs.settle(guest, visit.visitor);
                FameActs.gesture(guest, visit.visitor, "triumph");
                depart(player, visit, guest);
            }
            case LEFT -> {
                speak(guest, player, "challenger.unfinished");
                depart(player, visit, guest);
            }
        }
    }

    // ---- 慕名的行商 ----

    private Component admirerRow(ServerPlayer player, Mob guest, Visit visit, String key) {
        stockScroll(player, guest);
        var price = admirerPrice(player);
        var goods = wares(guest).stream().findFirst();
        var row = Component.empty();
        if (goods.isPresent()) {
            var cost = Component.translatable(key + "buy_hint", goods.get().getHoverName(),
                    dev.kizuna.meridian.currency.CurrencyMod.catalog().format(price));
            row.append(StoryChat.button(key + "buy", cost, ChatFormatting.GOLD,
                    new StoryChat.Selection(visit.nonce, visit.revision, ACCEPT))).append(" ");
        }
        return row.append(StoryChat.button(key + "leave", Component.translatable(key + "leave_hint"),
                ChatFormatting.GRAY, new StoryChat.Selection(visit.nonce, visit.revision, DECLINE)));
    }

    static dev.kizuna.meridian.currency.Price admirerPrice(ServerPlayer player) {
        var verdict = MerchantStandings.judge(player, Leaning.UPRIGHT);
        long base = verdict.ask(ADMIRER_SCROLL_COPPER);
        return ScenePurse.copper((int) Math.max(1, base * ADMIRER_DISCOUNT_PERMILLE / PERMILLE));
    }

    private static void stockScroll(ServerPlayer player, Mob guest) {
        // 带一卷本人没学过、学得了的卷：同一位访客只备一次货。师门亲授的卷不在外面卖。
        if (!wares(guest).isEmpty()) {
            return;
        }
        var unknown = stockable(player);
        if (unknown.isEmpty()) {
            return;
        }
        var item = unknown.get(Math.floorMod(guest.getUUID().hashCode(), unknown.size()));
        MobInventories.open(guest).insert(new ItemStack(item));
    }

    /** 拿得出手的卷：没学全、这具身体学得了的（只差前一卷的也算）；经脉没开、开不了的不算，到手是废纸；师门亲授的卷不在外面流传，也不算。慕名行商和路过的江湖人都照它挑。 */
    public static List<TechniqueScrollItem> stockable(ServerPlayer player) {
        var service = TechniqueFabric.service();
        return TechniqueScrollItems.scrolls().values().stream()
                .filter(item -> !item.scroll().volume().getSectTaught())
                .filter(item -> switch (service.volumeAccess(player.getUUID(), item.scroll().volume().getId())) {
                    case LEARNABLE, PREREQUISITE -> true;
                    case KNOWN, BODY, UNAVAILABLE -> false;
                })
                .sorted(Comparator.comparing(item -> item.scroll().volume().getId()))
                .toList();
    }

    private static List<ItemStack> wares(Mob guest) {
        var money = CurrencyService.get(guest.level().getServer());
        return money.merchant(guest).contents().stream()
                .filter(stack -> stack.getItem() instanceof TechniqueScrollItem)
                .toList();
    }

    private Optional<Component> admirer(ServerPlayer player, Visit visit, Mob guest, StoryChat.Selection selection,
                                        String key) {
        if (selection.option() == ACCEPT) {
            var goods = wares(guest).stream().findFirst();
            if (goods.isEmpty()) {
                return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
            }
            var shown = goods.get().copy();
            var money = CurrencyService.get(player.level().getServer());
            var operation = CurrencyService.operationId(player.getUUID(), visit.guest, ACTION, 1);
            try {
                if (money.receipt(operation).isEmpty()) {
                    money.settle(operation, money.quote(money.player(player), money.merchant(guest),
                            admirerPrice(player), goods.get()));
                }
            } catch (TradeRejected rejected) {
                StoryChat.retire(player.getUUID(), selection.nonce(), StoryChat.replaced());
                offer(player, guest, visit);
                return Optional.of(Component.translatable(key + "unaffordable"));
            }
            store.change(player, view -> fame(view.progress(), record -> FameRules.owed(record, Visitor.ADMIRER.key)));
            speak(guest, player, "admirer.sold");
            FameActs.present(guest, shown);
            depart(player, visit, guest);
            return Optional.of(StoryChat.accepted(player, selection, Component.translatable(key + "buy"),
                    Component.empty()));
        }
        speak(guest, player, "admirer.farewell");
        depart(player, visit, guest);
        return Optional.of(StoryChat.accepted(player, selection, Component.translatable(key + "leave"),
                Component.empty()));
    }

    // ---- 赏金客 ----

    private Component hunterRow(ServerPlayer player, Visit visit, String key) {
        var price = hunterPrice(player, visit);
        var pay = Component.translatable(key + "pay_hint",
                dev.kizuna.meridian.currency.CurrencyMod.catalog().format(price));
        return Component.empty()
                .append(StoryChat.button(key + "pay", pay, ChatFormatting.GOLD,
                        new StoryChat.Selection(visit.nonce, visit.revision, ACCEPT)))
                .append(" ")
                .append(StoryChat.button(key + "fight", Component.translatable(key + "fight_hint"),
                        ChatFormatting.RED, new StoryChat.Selection(visit.nonce, visit.revision, DECLINE)));
    }

    /** 照榜来的按赏格要价；私下请来的按人家出的那笔要，和赏格无关。 */
    private dev.kizuna.meridian.currency.Price hunterPrice(ServerPlayer player, Visit visit) {
        if (visit.hired()) {
            return ScenePurse.copper(FameRules.HIRED_LEVEL * FameRules.BOUNTY_COPPER_PER_LEVEL);
        }
        var record = store.read(player).map(view -> view.progress().getFame()).orElse(FameRecord.getDefaultInstance());
        return ScenePurse.copper(FameRules.bountyCopper(record));
    }

    private Optional<Component> hunter(ServerPlayer player, Visit visit, Mob guest, StoryChat.Selection selection,
                                       String key) {
        if (visit.stage != Stage.WAITING) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        if (selection.option() == ACCEPT) {
            var money = CurrencyService.get(player.level().getServer());
            var operation = CurrencyService.operationId(player.getUUID(), visit.guest, ACTION, 2);
            try {
                if (money.receipt(operation).isEmpty()) {
                    money.settle(operation, money.quote(money.player(player), money.merchant(guest),
                            hunterPrice(player, visit)));
                }
            } catch (TradeRejected rejected) {
                StoryChat.retire(player.getUUID(), selection.nonce(), StoryChat.replaced());
                offer(player, guest, visit);
                return Optional.of(Component.translatable(key + "unaffordable"));
            }
            store.change(player, view -> fame(view.progress(), FameRules::paidOff));
            speak(guest, player, visit.voice() + ".paid");
            FameActs.pocket(guest);
            depart(player, visit, guest);
            return Optional.of(StoryChat.accepted(player, selection, Component.translatable(key + "pay"),
                    Component.empty()));
        }
        fight(player, visit, guest);
        return Optional.of(StoryChat.accepted(player, selection, Component.translatable(key + "fight"),
                Component.empty()));
    }

    private void fight(ServerPlayer player, Visit visit, Mob guest) {
        // 接进来犯的轻场：只盯这名玩家，胜逃负、撤走都照来犯的规矩。接不进去（已有来犯）就照不理告辞。
        retire(player, visit, StoryChat.changed());
        speak(guest, player, visit.voice() + ".strike");
        FameActs.unsettle(guest, visit.visitor);
        if (!CrisisEncounters.challenge(player, BOUNTY_PARTY, guest)) {
            depart(player, visit, guest);
            return;
        }
        visit.stage = Stage.FIGHTING;
        visit.ticket = CrisisEncounters.current(player).map(record -> record.getRoadRequest()).orElse(0L);
        // 和挑战者同法设活动范围：真元见底时只在圈里退，不在几格外干站、也不退远；出圈不判胜负（这不是切磋）。
        guest.setHomeTo(guest.blockPosition(), FameSpar.RING);
    }

    private void fighting(ServerPlayer player, Visit visit, Mob guest) {
        var pending = CrisisEncounters.current(player).filter(record -> record.hasPending()
                && record.getPending().getRoadRequest() == visit.ticket);
        if (guest == null || !guest.isAlive()) {
            // 打死了：赏格涨两档。来犯那边照常收场。
            raiseBounty(player, visit, true /* killed */);
            visits.remove(player.getUUID());
            return;
        }
        if (pending.isEmpty()) {
            // 来犯那边已经了结（玩家逃了、输了）：人已转成撤走，放开活动范围。
            guest.clearHome();
            visits.remove(player.getUUID());
            return;
        }
        if (guest.getHealth() <= guest.getMaxHealth() * HUNTER_BREAKS
                && CrisisEncounters.leaveRoad(player, visit.ticket)) {
            // 打退：他认栽退走，赏格涨一档。
            speak(guest, player, visit.voice() + ".repelled");
            raiseBounty(player, visit, false /* killed */);
            visits.remove(player.getUUID());
            // 站住做完认栽退走（连退两步）再走远：先停手、关掉 AI，免得撤退路径把他拖着走。
            UUID owner = player.getUUID();
            guest.setTarget(null);
            guest.clearHome();
            HumanoidVisitors.halt(guest);
            FameActs.settle(guest, visit.visitor);
            FameActs.leave(guest, visit.visitor, true /* yielded */, mob -> HumanoidVisitors.withdraw(mob, owner));
        }
    }

    private void raiseBounty(ServerPlayer player, Visit visit, boolean killed) {
        // 私下请来的和榜文无关，赏格不动。
        if (!visit.hired()) {
            store.change(player, view -> fame(view.progress(), record -> FameRules.bountyRaised(record, killed)));
        }
    }

    // ---- 苦主 ----

    private Component aggrievedRow(ServerPlayer player, Visit visit, String key) {
        var row = Component.empty();
        if (FallenCultivator.holding(player, caseNumber(visit)) >= 0) {
            row.append(option(visit, key, "give_back", Component.translatable(key + "give_back_hint"),
                    ChatFormatting.GOLD, GIVE_BACK)).append(" ");
        }
        var price = dev.kizuna.meridian.currency.CurrencyMod.catalog().format(ScenePurse.copper(GRIEVANCE_COPPER));
        return row.append(option(visit, key, "pay", Component.translatable(key + "pay_hint", price),
                        ChatFormatting.GOLD, ACCEPT)).append(" ")
                .append(option(visit, key, "admit", Component.translatable(key + "admit_hint"), ChatFormatting.GRAY,
                        ADMIT)).append(" ")
                .append(option(visit, key, "drive", Component.translatable(key + "drive_hint"), ChatFormatting.RED,
                        DECLINE));
    }

    private static Component option(Visit visit, String key, String label, Component hint, ChatFormatting color,
                                    int option) {
        return StoryChat.button(key + label, hint, color,
                new StoryChat.Selection(visit.nonce, visit.revision, option));
    }

    /** 路边那一案的场次号；不是路边的案子为 0，对不上任何一卷。 */
    private static long caseNumber(Visit visit) {
        String number = visit.cause.substring(visit.cause.lastIndexOf('/') + 1);
        return number.chars().allMatch(Character::isDigit) && !number.isEmpty() ? Long.parseLong(number) : 0;
    }

    private Optional<Component> aggrieved(ServerPlayer player, Visit visit, Mob guest, StoryChat.Selection selection,
                                          String key) {
        return switch (selection.option()) {
            case GIVE_BACK -> {
                int slot = FallenCultivator.holding(player, caseNumber(visit));
                if (slot < 0) {
                    StoryChat.retire(player.getUUID(), selection.nonce(), StoryChat.replaced());
                    offer(player, guest, visit);
                    yield Optional.of(Component.translatable(key + "missing"));
                }
                var scroll = player.getInventory().removeItem(slot, 1);
                MobInventories.open(guest).insert(scroll.copy());
                yield part(player, visit, guest, selection, key, "give_back", Ending.RETURNED,
                        () -> FameActs.take(guest, scroll));
            }
            case ACCEPT -> {
                var money = CurrencyService.get(player.level().getServer());
                var operation = CurrencyService.operationId(player.getUUID(), visit.guest, ACTION, 3);
                try {
                    if (money.receipt(operation).isEmpty()) {
                        money.settle(operation, money.quote(money.player(player), money.merchant(guest),
                                ScenePurse.copper(GRIEVANCE_COPPER)));
                    }
                } catch (TradeRejected rejected) {
                    StoryChat.retire(player.getUUID(), selection.nonce(), StoryChat.replaced());
                    offer(player, guest, visit);
                    yield Optional.of(Component.translatable(key + "unaffordable"));
                }
                yield part(player, visit, guest, selection, key, "pay", Ending.PAID,
                        () -> FameActs.take(guest, FameArms.cash()));
            }
            case ADMIT -> part(player, visit, guest, selection, key, "admit", Ending.ADMITTED,
                    () -> FameActs.gesture(guest, visit.visitor, "relent"));
            case DECLINE -> part(player, visit, guest, selection, key, "drive", Ending.DRIVEN,
                    () -> FameActs.driven(guest));
            default -> Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        };
    }

    /** 当面了结：入账、说一句、做收场那一下再走远。 */
    private Optional<Component> part(ServerPlayer player, Visit visit, Mob guest, StoryChat.Selection selection,
                                     String key, String label, Ending ending, Runnable gesture) {
        close(player, visit, ending);
        speak(guest, player, visit.voice() + "." + ending.act);
        gesture.run();
        depart(player, visit, guest);
        return Optional.of(StoryChat.accepted(player, selection, Component.translatable(key + label),
                Component.empty()));
    }

    /** 这一案了结：划掉、入账、要请人的把人排上，都在同一次写档里。 */
    private void close(ServerPlayer player, Visit visit, Ending ending) {
        store.change(player, view -> {
            long now = view.facts().ticks();
            var progress = fame(view.progress(),
                    record -> GrievanceRules.settle(record, visit.cause, ending, now, seed(player)));
            return GrievanceRules.deed(visit.cause, ending)
                    .flatMap(deed -> WuxiaRules.record(progress.getWuxia(), deed, now))
                    .map(journey -> progress.toBuilder().setWuxia(journey).build()).orElse(progress);
        });
    }

    /** 被找的人动手打他：路上、说话时都算，当场跑掉，照赶走算。 */
    private void struck(ServerPlayer player, Visit visit, Mob guest, int now) {
        retire(player, visit, StoryChat.changed());
        visit.stage = Stage.FLED;
        visit.since = now;
        HumanoidApproaches.release(visit.guest);
        FameActs.unsettle(guest, visit.visitor);
        FameActs.drop(visit.guest);
        speak(guest, player, visit.voice() + ".struck");
        close(player, visit, Ending.DRIVEN);
    }

    /** 被找的人打死了他：另入一笔，家里照样请人。 */
    private void slain(ServerPlayer killer, UUID dead) {
        var visit = visits.get(killer.getUUID());
        if (visit != null && visit.visitor == Visitor.AGGRIEVED && visit.guest.equals(dead)) {
            retire(killer, visit, StoryChat.gone(name(visit)));
            visits.remove(killer.getUUID());
            close(killer, visit, Ending.SLAIN);
        }
    }

    // ---- 存档 ----

    private static Progress fame(Progress progress, UnaryOperator<FameRecord> change) {
        return progress.toBuilder().setFame(change.apply(progress.getFame())).build();
    }

    private static Progress deed(StoryStore.View view, Visit visit, String act, int delta) {
        var progress = view.progress();
        var deed = new WuxiaRules.Deed("visit/" + visit.wave, act, delta, "fame." + act, "", false /* quiet */);
        var booked = WuxiaRules.record(progress.getWuxia(), deed, view.facts().ticks());
        return booked.map(journey -> progress.toBuilder().setWuxia(journey).build()).orElse(progress);
    }

    private static void speak(Mob guest, ServerPlayer player, String line) {
        HumanoidSpeech.SPOKE.invoker().spoke(guest, player, Component.translatable(PREFIX + line));
    }

    /** 测试和实拍用：这名玩家此刻的访客、阶段。 */
    Optional<UUID> guest(ServerPlayer player) {
        return Optional.ofNullable(visits.get(player.getUUID())).map(visit -> visit.guest);
    }

    /** 实拍排查用：此刻请不来人卡在哪一道（和 schedule、busy 同一套判断）。 */
    String gates(ServerPlayer player) {
        var view = store.read(player);
        var near = player.getBoundingBox().inflate(COMBAT_RADIUS);
        long hunting = player.level().getEntitiesOfClass(Mob.class, near, mob -> mob.getTarget() == player).size();
        return String.format(java.util.Locale.ROOT,
                "存档=%s 来犯记录=%s 活=%s 创造=%s 旁观=%s 点名=%s 在访=%s 睡=%s 界面=%s 来犯在排=%s 近挨打=%s 盯着的怪=%d 路上来客=%d",
                view.isPresent(), CrisisEncounters.current(player).isPresent(), player.isAlive(),
                player.isCreative(), player.isSpectator(),
                forced.get(player.getUUID()), visits.containsKey(player.getUUID()), player.isSleeping(),
                player.containerMenu.getClass().getSimpleName(),
                view.map(found -> found.crisis().hasPending()).orElse(null),
                player.getLastHurtByMob() != null
                        && player.tickCount - player.getLastHurtByMobTimestamp() < HURT_RECENT,
                hunting, HumanoidApproaches.walking());
    }

    /** 测试和调试用：这名玩家的访客记录。 */
    Optional<FameRecord> record(ServerPlayer player) {
        return store.read(player).map(view -> view.progress().getFame());
    }

    /** 测试和调试用：把下一拨的到期时刻改到此刻。 */
    boolean dueNow(ServerPlayer player) {
        return store.change(player, view -> fame(view.progress(),
                record -> record.toBuilder().setNextAt(Math.max(1, view.facts().ticks())).setDueSince(0).build()));
    }

    /** 测试用：当这位刚在上一拨来过。 */
    boolean waved(ServerPlayer player, Visitor visitor) {
        return store.change(player, view -> fame(view.progress(), record -> record.toBuilder()
                .setWave(record.getWave() + 1).putLastWave(visitor.key, record.getWave() + 1).build()));
    }

    /** 测试和实拍用：待来名单里的人都改到此刻就能来。 */
    boolean followupsNow(ServerPlayer player) {
        return store.change(player, view -> fame(view.progress(), record -> {
            var next = record.toBuilder().clearFollowups();
            record.getFollowupsList().forEach(followup -> next.addFollowups(followup.toBuilder().setEarliest(0)));
            return next.build();
        }));
    }

    /** 测试用：当前这张选项票据上的某一项。 */
    Optional<StoryChat.Selection> selection(ServerPlayer player, int option) {
        return Optional.ofNullable(visits.get(player.getUUID())).filter(visit -> !visit.nonce.isEmpty())
                .map(visit -> new StoryChat.Selection(visit.nonce, visit.revision, option));
    }

    /** 测试和调试指令用：下一次检查就请这位走来。 */
    void force(ServerPlayer player, Visitor visitor) {
        forced.put(player.getUUID(), visitor);
    }

    Optional<Stage> stage(ServerPlayer player) {
        return Optional.ofNullable(visits.get(player.getUUID())).map(visit -> visit.stage);
    }

    // ---- 调试指令 ----

    /**
     * /meridian debug fame visit &lt;访客&gt; [玩家]：不看名气、日子和场合，下一次检查就请这位走来（仍要不忙、找得到落脚点）。
     * /meridian debug fame status [玩家]：名气、档位、下一拨、赏格、人情。
     */
    private void registerCommand() {
        MeridianCommands.register(MeridianCommands.Branch.DEBUG, "fame", MeridianCommands.GAMEMASTER,
                (node, registry) -> {
                    var visit = Commands.literal("visit");
                    var who = Commands.argument("visitor", StringArgumentType.word()).suggests((context, builder) -> {
                        for (Visitor visitor : Visitor.values()) {
                            builder.suggest(visitor.key);
                        }
                        return builder.buildFuture();
                    });
                    MeridianCommands.optionalPlayers(who, (parent, targets) -> parent.executes(command ->
                            force(command.getSource(), StringArgumentType.getString(command, "visitor"),
                                    targets.resolve(command))));
                    node.then(visit.then(who));
                    var status = Commands.literal("status");
                    MeridianCommands.optionalPlayers(status, (parent, targets) -> parent.executes(command ->
                            status(command.getSource(), targets.resolve(command))));
                    node.then(status);
                });
    }

    private int force(CommandSourceStack source, String key, Collection<ServerPlayer> players) {
        var visitor = Visitor.of(key);
        if (visitor.isEmpty()) {
            source.sendFailure(Component.literal("没有这位访客：" + key));
            return 0;
        }
        players.forEach(player -> force(player, visitor.get()));
        source.sendSuccess(() -> Component.literal("下一次检查请 " + key + " 走来：" + players.size() + " 人"),
                false /* broadcastToOps */);
        return players.size();
    }

    private int status(CommandSourceStack source, Collection<ServerPlayer> players) {
        for (ServerPlayer player : players) {
            var view = store.read(player);
            if (view.isEmpty()) {
                source.sendFailure(Component.literal(player.getScoreboardName() + "：剧情记录还没接上"));
                continue;
            }
            Reading reading = FameRules.reading(Hearsay.known(view.get()));
            FameRecord record = view.get().progress().getFame();
            long now = view.get().facts().ticks();
            String line = player.getScoreboardName() + "：名气 " + reading.renown() + "（正 " + reading.good()
                    + "，负 " + reading.evil() + "）档 " + reading.tier().key + "，品德 " + reading.band().key
                    + "；第 " + record.getWave() + " 拨，下一拨 "
                    + (record.getNextAt() == 0 ? "未排" : (record.getNextAt() - now) / 20 + " 秒后")
                    + "；赏格 " + record.getBounty() + "；人情 " + record.getFavorsMap()
                    + Optional.ofNullable(visits.get(player.getUUID()))
                            .map(visit -> "；在场 " + visit.visitor.key + " " + visit.stage).orElse("");
            source.sendSuccess(() -> Component.literal(line), false /* broadcastToOps */);
        }
        return players.size();
    }

}
