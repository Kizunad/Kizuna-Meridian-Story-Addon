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
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;

/**
 * 名声招来的访客（访客调度）：名气到档、到了日子、玩家在合适的地方又不忙，就从远处走来一位访客。
 * 到了以后开口说明来意，聊天栏给几个选项；玩家应、拒、不理各有结果，办完事一律走远、没人看见才消失。
 * 0.1.1 三位：挑战者（点到为止的切磋）、慕名的行商（好价卖一卷你没学过的卷）、赏金客（先喊话，可给钱了结，
 * 不给就接进来犯的轻场打一场，打到三成血以下会退走）。规则在 {@link FameRules}；设计见会话仓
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

    private static Predicate<ServerPlayer> bountyPosted = player -> true;

    enum Stage { WALKING, WAITING, SPARRING, FIGHTING, AFTER }

    private static final class Visit {
        private final Visitor visitor;
        private final UUID guest;
        private final int wave;
        private Stage stage = Stage.WALKING;
        private int since;
        private String nonce = "";
        private long revision;
        private long ticket;
        private int awaySince = -1;
        private boolean pressed;

        private Visit(Visitor visitor, UUID guest, int wave, int since) {
            this.visitor = visitor;
            this.guest = guest;
            this.wave = wave;
            this.since = since;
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
     * 传言纸、榜文那边登记「这名玩家的悬赏榜文贴出来没有」；赏金客只在贴出来以后来。
     * 没登记时当作已贴出（0.1.1 榜文还没做，先只看品德）。
     */
    public static void bountyNotice(Predicate<ServerPlayer> posted) {
        bountyPosted = posted;
    }

    /**
     * 别的剧情往这名玩家的待来名单里送一位访客：到了 earliest（本人在线刻）以后，下一次到期时优先抽它。
     * 同一位只留最早的一条。别的仓经 {@link dev.kizuna.meridian.story.api.StoryEncounters#invite} 送。
     */
    public boolean enqueue(ServerPlayer player, String visitor, long earliest, String context) {
        if (Visitor.of(visitor).isEmpty()) {
            return false;
        }
        return store.change(player, view -> fame(view.progress(), record -> {
            if (record.getFollowupsList().stream().anyMatch(next -> next.getVisitor().equals(visitor))) {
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
                if (visit != null && (visit.stage == Stage.FIGHTING || visit.stage == Stage.WALKING)) {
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
        Reading reading = FameRules.reading(view.progress().getWuxia());
        long online = view.facts().ticks();
        long seed = seed(player);
        FameRecord record = view.progress().getFame();
        FameRecord settled = FameRules.settle(record, reading, online, seed);
        if (!settled.equals(record)) {
            store.change(player, current -> fame(current.progress(), ignored -> settled));
        }
        Visitor wanted = forced.get(player.getUUID());
        if (wanted == null && !FameRules.due(settled, online)) {
            return;
        }
        if (busy(player, view)) {
            if (wanted == null) {
                store.change(player, current -> fame(current.progress(),
                        present -> FameRules.busy(present, reading, online)));
            }
            return;
        }
        Optional<Visitor> picked = Optional.ofNullable(wanted).or(() -> FameRules.pick(reading,
                ripe(settled, online), moment(player), seed));
        if (picked.isEmpty()) {
            return;
        }
        Visitor visitor = picked.get();
        UUID guestId = guestId(player, settled.getWave() + 1);
        var guest = HumanoidVisitors.approach(player, guestId, Component.translatable(PREFIX + visitor.key + ".name"),
                form(visitor, reading, settled));
        if (guest.isEmpty()) {
            // 找不到看不见又走得到的落脚点、或全服在路上的已满：下一次检查再试。
            return;
        }
        FameActs.cast(guest.get(), visitor);
        // 挑战者、赏金客会武，挨打还手；慕名的行商不会武，先求饶再跑（用户定类前按推荐）。
        StoryReactions.assign(guest.get(), visitor == Visitor.ADMIRER ? StoryReactions.PLEADER : StoryReactions.FIGHTER,
                "fame:" + guestId);
        forced.remove(player.getUUID());
        visits.put(player.getUUID(), new Visit(visitor, guestId, settled.getWave() + 1, now));
        store.change(player, current -> fame(current.progress(),
                present -> FameRules.arrived(present, visitor, reading, online, seed)));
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
        // 睡觉、开着界面、战斗中、有来犯在排或在场、别的仓正占着他、近处别的玩家正有访客：这一刻都不来人。
        if (engaged(player) || view.crisis().hasPending() || StoryEncounterDesk.occupied(player)) {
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
            case ADMIRER -> new HumanoidVisitors.Guest<>(EntityTypes.VILLAGER, null);
            case BOUNTY_HUNTER -> new HumanoidVisitors.Guest<>(EntityTypes.VINDICATOR,
                    reading.tier() == Tier.RENOWNED ? HumanoidTier.TRUE_QI : HumanoidTier.WANDERING_QI);
        };
    }

    static UUID guestId(ServerPlayer player, int wave) {
        String id = "fame/" + player.getUUID() + "/" + wave;
        return UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8));
    }

    private static long seed(ServerPlayer player) {
        return player.level().getServer().overworld().getSeed() ^ player.getUUID().getMostSignificantBits()
                ^ player.getUUID().getLeastSignificantBits();
    }

    // ---- 一位访客从到场到告辞 ----

    private void advance(ServerPlayer player, Visit visit, int now) {
        Mob guest = player.level().getEntity(visit.guest) instanceof Mob mob && mob.isAlive() ? mob : null;
        if (guest == null && visit.stage != Stage.FIGHTING) {
            retire(player, visit, StoryChat.gone(name(visit)));
            visits.remove(player.getUUID());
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
            case SPARRING -> spar.step(player, guest);
            case FIGHTING -> fighting(player, visit, guest);
            case AFTER -> waiting(player, visit, guest, now);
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
        FameActs.arrive(guest, visit.visitor);
        if (visit.visitor == Visitor.BOUNTY_HUNTER) {
            // 生成那一刻他的区块不一定能按 uuid 查到人，走到跟前再学。
            FameArms.study(guest);
        }
        visit.stage = Stage.WAITING;
        visit.since = now;
        StoryChat.narrate(player, PREFIX + visit.visitor.key + ".scene");
        speak(guest, player, visit.visitor.key + ".greeting");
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
                speak(guest, player, "bounty_hunter.press");
            }
        }
        boolean away = player.level() != guest.level() || player.distanceTo(guest) > AWAY;
        if (away && visit.awaySince < 0) {
            visit.awaySince = now;
        } else if (!away) {
            visit.awaySince = -1;
        }
        if (now - visit.since >= IGNORED_TICKS || away && now - visit.awaySince >= AWAY_TICKS) {
            speak(guest, player, visit.visitor.key + ".ignored");
            depart(player, visit, guest);
        }
    }

    private void offer(ServerPlayer player, Mob guest, Visit visit) {
        // 每次给出选项都换一张新票据；旧按钮按过期处理。
        visit.nonce = UUID.randomUUID().toString();
        visit.revision++;
        String key = PREFIX + visit.visitor.key + ".";
        Component row = switch (visit.visitor) {
            case CHALLENGER -> visit.stage == Stage.AFTER
                    ? buttons(visit, key, new int[] {TEACH, PART}, new String[] {"teach", "part"})
                    : buttons(visit, key, new int[] {ACCEPT, DECLINE}, new String[] {"accept", "decline"});
            case ADMIRER -> admirerRow(player, guest, visit, key);
            case BOUNTY_HUNTER -> hunterRow(player, visit, key);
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
        String key = PREFIX + visit.visitor.key + ".";
        return switch (visit.visitor) {
            case CHALLENGER -> challenger(player, visit, guest, selection, key);
            case ADMIRER -> admirer(player, visit, guest, selection, key);
            case BOUNTY_HUNTER -> hunter(player, visit, guest, selection, key);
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
        if (visit != null && visit.stage == Stage.FIGHTING
                && player.level().getEntity(visit.guest) instanceof Mob hunter) {
            hunter.clearHome();
        }
        if (visit != null && visit.stage != Stage.FIGHTING) {
            FameActs.drop(visit.guest);
            HumanoidApproaches.release(visit.guest);
            HumanoidVisitors.depart(player.level(), visit.guest);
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
        // 带一卷本人没学过、学得了的卷：同一位访客只备一次货。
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

    /** 拿得出手的卷：没学全、这具身体学得了的（只差前一卷的也算）；经脉没开、开不了的不算，到手是废纸。慕名行商和路过的江湖人都照它挑。 */
    public static List<TechniqueScrollItem> stockable(ServerPlayer player) {
        var service = TechniqueFabric.service();
        return TechniqueScrollItems.scrolls().values().stream()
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
        var record = store.read(player).map(view -> view.progress().getFame()).orElse(FameRecord.getDefaultInstance());
        var price = ScenePurse.copper(FameRules.bountyCopper(record));
        var pay = Component.translatable(key + "pay_hint",
                dev.kizuna.meridian.currency.CurrencyMod.catalog().format(price));
        return Component.empty()
                .append(StoryChat.button(key + "pay", pay, ChatFormatting.GOLD,
                        new StoryChat.Selection(visit.nonce, visit.revision, ACCEPT)))
                .append(" ")
                .append(StoryChat.button(key + "fight", Component.translatable(key + "fight_hint"),
                        ChatFormatting.RED, new StoryChat.Selection(visit.nonce, visit.revision, DECLINE)));
    }

    private Optional<Component> hunter(ServerPlayer player, Visit visit, Mob guest, StoryChat.Selection selection,
                                       String key) {
        if (visit.stage != Stage.WAITING) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        if (selection.option() == ACCEPT) {
            var record = store.read(player).map(view -> view.progress().getFame())
                    .orElse(FameRecord.getDefaultInstance());
            var money = CurrencyService.get(player.level().getServer());
            var operation = CurrencyService.operationId(player.getUUID(), visit.guest, ACTION, 2);
            try {
                if (money.receipt(operation).isEmpty()) {
                    money.settle(operation, money.quote(money.player(player), money.merchant(guest),
                            ScenePurse.copper(FameRules.bountyCopper(record))));
                }
            } catch (TradeRejected rejected) {
                StoryChat.retire(player.getUUID(), selection.nonce(), StoryChat.replaced());
                offer(player, guest, visit);
                return Optional.of(Component.translatable(key + "unaffordable"));
            }
            store.change(player, view -> fame(view.progress(), FameRules::paidOff));
            speak(guest, player, "bounty_hunter.paid");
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
        speak(guest, player, "bounty_hunter.strike");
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
            store.change(player, view -> fame(view.progress(), record -> FameRules.bountyRaised(record, true)));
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
            speak(guest, player, "bounty_hunter.repelled");
            store.change(player, view -> fame(view.progress(), record -> FameRules.bountyRaised(record, false)));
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
            Reading reading = FameRules.reading(view.get().progress().getWuxia());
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
