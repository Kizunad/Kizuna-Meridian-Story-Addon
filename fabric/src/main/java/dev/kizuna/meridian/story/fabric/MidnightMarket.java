package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.currency.ParcelEscrow;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.fabric.TempleMarkets.Phase;
import dev.kizuna.meridian.story.fabric.TempleMarkets.Site;
import dev.kizuna.meridian.story.fabric.TempleMarkets.Stall;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.MarketVisit;
import dev.kizuna.meridian.story.server.RoadsideRules;
import dev.kizuna.meridian.undead.fabric.NightVisits;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.level.Level;

final class MidnightMarket {
    static final String KEY = "story.meridian_story.midnight.";
    static final Identifier ACTION = Identifier.parse("meridian_story:midnight_market");
    static final int MIDNIGHT = 18_000;
    static final int DAY = 24_000;
    private static final int SEARCH_INTERVAL = 16;
    private static final int APPROACH = 10;
    private static final int VISITOR_DISTANCE = 8;
    private static final long COOLDOWN = 7L * DAY;
    private final Map<UUID, LoneStarRoad.Step> previous = new HashMap<>();
    private final Map<String, Integer> reminders = new HashMap<>();
    private final StoryStore store;
    final GhostCounter counter = new GhostCounter(this);
    final MarketSigns signs = new MarketSigns();

    MidnightMarket(StoryStore store) {
        this.store = store;
    }

    void register() {
        AttackEntityCallback.EVENT.register((p, level, hand, entity, hit) -> {
            if (p instanceof ServerPlayer player && entity instanceof Mob mob
                    && mob.entityTags().contains(TempleMarkets.TAG)
                    && VillageEncounters.near(player, mob)) {
                strike(player, mob);
            }
            // 能打伤打死（用户 12-18）：这一下照常落下去；挨打的反应由伤害回调起，动手照旧散市。
            return InteractionResult.PASS;
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, damage) -> {
            if (entity instanceof Mob mob && mob.entityTags().contains(TempleMarkets.TAG)
                    && source.getEntity() instanceof ServerPlayer player
                    && source.getDirectEntity() instanceof AbstractArrow) {
                strike(player, mob);
            }
            return true;
        });
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, damage) -> {
            // 摊上的货是寄卖的、收货人的封银包是别人的，都不掉；随身的钱也清掉（防刷钱）。
            if (entity instanceof Mob mob && keeper(mob)) {
                StoryLoot.strip(mob);
            }
            return true;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(entity instanceof Mob mob) || !keeper(mob)
                    || !(mob.level() instanceof net.minecraft.server.level.ServerLevel level)) {
                return;
            }
            // 那一摊空 3 夜后换新摊主（用户 12-18）；杀人的记一笔。
            TempleMarkets.get(level).slain(mob);
            if (source.getEntity() instanceof ServerPlayer killer) {
                store.change(killer, view -> WuxiaDeeds.slain(view.progress(), SLAIN_KEEPER, mob.getUUID(),
                        WuxiaDeeds.KILL_KEEPER, view.facts().ticks()));
            }
        });
        UseEntityCallback.EVENT.register((p, level, hand, entity, hit) -> {
            if (!(entity instanceof Mob mob) || !mob.entityTags().contains(TempleMarkets.TAG)) {
                return InteractionResult.PASS;
            }
            // 还在走向摊位的、挨了打正在反应的不接待。
            if (p instanceof ServerPlayer player && p.isShiftKeyDown() && VillageEncounters.near(player, mob)
                    && HumanoidVisitors.ready(mob) && !HumanoidReactions.busy(mob)) {
                store.read(player).ifPresent(view -> visitAt(player, view, mob));
            }
            return InteractionResult.SUCCESS;
        });
    }

    /** 人物页上「杀了鬼市摊主」那一笔的缘由键。 */
    static final String SLAIN_KEEPER = "midnight.slain_keeper";

    /** 是不是鬼市摊主（开着市的，或散市逃开的）。 */
    private static boolean keeper(Mob mob) {
        return mob.entityTags().stream().anyMatch(tag -> tag.startsWith(TempleMarkets.KEEPER_OF));
    }

    /** 潜行右键摊主：没接过邀请的先接上，再在这座摊前打招呼。 */
    private void visitAt(ServerPlayer player, StoryStore.View view, Mob mob) {
        var markets = TempleMarkets.get(player.level());
        markets.nearby(mob.blockPosition()).map(markets::site).filter(s -> isTrader(s, mob)).ifPresent(site -> {
            String key = key(player, site);
            if (!view.progress().containsMarketVisits(key)) {
                invite(player, view, site);
            }
            store.read(player).map(v -> v.progress().getMarketVisitsOrDefault(key, null))
                    .filter(visit -> !visit.getClosed())
                    .ifPresent(visit -> stallOf(site, mob).ifPresent(stall ->
                            counter.greet(player, key, visit, site, stall)));
        });
    }

    static Optional<Stall> stallOf(Site site, Mob mob) {
        return site.stalls().stream().filter(stall -> site.merchant(stall).equals(mob.getUUID())).findFirst();
    }

    private static boolean isTrader(Site site, Mob mob) {
        return site.phase() == Phase.OPEN && stallOf(site, mob).isPresent();
    }

    private void strike(ServerPlayer player, Mob mob) {
        var level = player.level();
        var markets = TempleMarkets.get(level);
        markets.nearby(mob.blockPosition()).map(markets::site).filter(s -> isTrader(s, mob))
                .filter(s -> trading(level.getOverworldClockTime(), s.dawn())).ifPresent(site -> {
                    markets.close(level, site, Optional.of(player.getUUID()));
                    StoryChat.narrate(player, KEY + "strike");
                });
    }

    static boolean trading(long clock, long dawn) {
        return Math.floorMod(clock, DAY) >= MIDNIGHT && ParcelEscrow.nextDawn(clock) == dawn;
    }

    private static boolean free(StoryStore.View view) {
        var road = view.progress().getRoadside();
        return !CrisisSlot.occupied(view.crisis()) && !road.hasCurrent() && road.getInquiryTicket() == 0;
    }

    private enum Movement { WALKING, STILL }

    private Movement movement(ServerPlayer player, StoryStore.View view) {
        if (player.level().dimension() != Level.OVERWORLD || !player.isAlive() || player.isSpectator()
                || player.isCreative() || !player.onGround() || player.isPassenger() || player.isInWater()
                || player.getAbilities().flying || !free(view)) {
            previous.remove(player.getUUID());
            return Movement.STILL;
        }
        var step = LoneStarRoad.Step.sample(player);
        if (step.followed(previous.put(player.getUUID(), step))) {
            return Movement.WALKING;
        }
        return Movement.STILL;
    }

    void leave(ServerPlayer player) {
        previous.remove(player.getUUID());
        counter.forget(player.getUUID());
        signs.forget(player.getUUID());
        store.read(player).ifPresent(v -> v.progress().getMarketVisitsMap().keySet().forEach(reminders::remove));
    }

    void tick(ServerPlayer player, StoryStore.View view) {
        var level = player.level();
        var overworld = level.getServer().overworld();
        var markets = TempleMarkets.get(overworld);
        var fate = view.progress().getFate();
        if (fate.hasTemple()) {
            markets.adopt(overworld, BlockPos.of(fate.getTemple()));
        }
        var motion = movement(player, view);
        for (var entry : view.progress().getMarketVisitsMap().entrySet()) {
            follow(player, entry.getKey(), entry.getValue(), motion);
        }
        approach(player, markets);
        hearsay(player, view, markets);
        long clock = level.getOverworldClockTime();
        if (motion != Movement.WALKING || Math.floorMod(clock, DAY) < MIDNIGHT
                || view.facts().ticks() < view.progress().getMarketRestUntil()) {
            return;
        }
        var feet = player.blockPosition();
        var nearby = markets.nearby(feet);
        if (nearby.isEmpty()) {
            // 每处新路段稳定抽签，只有走到合格网格才试放完整前庭。
            long tile = FallenCultivator.tile(feet);
            if (RoadsideRules.opens(level.getSeed(), tile) && Math.floorMod(view.facts().ticks() / LoneStarRoad.SECOND,
                    SEARCH_INTERVAL) == 0) {
                FateSites.placeTemple(player);
            }
            return;
        }
        var site = markets.site(nearby.get());
        if (!site.yard().closerThan(feet, APPROACH) || site.banned().contains(player.getUUID())) {
            return;
        }
        var opened = markets.open(player, site);
        if (opened != null && !view.progress().containsMarketVisits(key(player, opened))) {
            invite(player, view, opened);
        }
    }

    /** 鬼市指路：村里的传闻和夜里货郎的话（{@link MarketSigns}）；只在主世界。 */
    private void hearsay(ServerPlayer player, StoryStore.View view, TempleMarkets markets) {
        if (player.level().dimension() != Level.OVERWORLD || player.isSpectator() || player.isCreative()) {
            return;
        }
        long now = view.facts().ticks();
        // 路上的事还没了结时不传：近旁那个村民可能正在逃命，叫住他说话他就跑不到了。
        if (!view.progress().getRoadside().hasCurrent()
                && MarketSigns.rumor(player, markets, now, view.progress().getMarketRumorAt())) {
            store.change(player, v -> v.progress().toBuilder().setMarketRumorAt(now).build());
        }
        signs.peddler(player, markets);
    }

    /** 本夜开着的那一案：走近哪座摊就由摊前对话打招呼。 */
    private void approach(ServerPlayer player, TempleMarkets markets) {
        var view = store.read(player).orElse(null);
        if (view == null || player.isCreative() || player.isSpectator()) {
            return;
        }
        markets.nearby(player.blockPosition()).map(markets::site).filter(site -> site.phase() == Phase.OPEN)
                .ifPresent(site -> {
                    TempleMarkets.fill(player, site);
                    String key = key(player, site);
                    var visit = view.progress().getMarketVisitsOrDefault(key, null);
                    if (visit != null && trading(player.level().getOverworldClockTime(), site.dawn())
                            && !site.banned().contains(player.getUUID())) {
                        counter.tick(player, key, visit, site);
                    }
                });
    }

    static String key(ServerPlayer player, Site site) {
        return TempleMarkets.id(player.getStringUUID() + "/" + site.visit()).toString();
    }

    void invite(ServerPlayer player, StoryStore.View view, Site site) {
        if (player.isSpectator() || player.isCreative() || !free(view) || site.banned().contains(player.getUUID())
                || site.phase() != Phase.OPEN || !trading(player.level().getOverworldClockTime(), site.dawn())
                || !site.yard().closerThan(player.blockPosition(), APPROACH)) {
            return;
        }
        String key = key(player, site);
        var visit = view.progress().getMarketVisitsOrDefault(key, null);
        if (visit == null) {
            if (view.progress().getMarketRestUntil() > view.facts().ticks()) {
                return;
            }
            // 脏不脏、封银真假都按买到、卖出的那件货定，开案时只记庙和夜。
            var fresh = MarketVisit.newBuilder()
                    .setAltar(site.altar().asLong())
                    .setDawn(site.dawn())
                    .build();
            if (update(player, key, null, fresh)) {
                StoryChat.narrate(player, KEY + "opening");
            }
        }
    }

    /** 问了来路或问了姓：当夜被赶，消息传到别的摊。 */
    void shun(ServerPlayer player, String key) {
        change(player, key, visit -> visit.toBuilder().setShunned(true).build());
    }

    /** 买下一件：脏货要招来亡灵的，本案记下夜访。 */
    void bought(ServerPlayer player, String key, boolean haunted) {
        change(player, key, visit -> visit.toBuilder().setBought(true).setCursed(visit.getCursed() || haunted)
                .build());
    }

    /**
     * 老人托付的玉佩或老人的行李卖给了收货人：这一案按背约收场。交佩、补佩都走不通；村口的弟子不再等，
     * 照「归咎」那条路找上门，同伴跟着来。
     */
    void betray(ServerPlayer player, String actor) {
        var changed = store.change(player, v -> {
            var road = v.progress().getRoadside();
            var c = road.getMountainHistoryOrDefault(actor, null);
            // 老人或弟子已死在玩家手里：玉佩是赃物，照卖，案子已经按害命走过了，不再改成背约。
            if (c == null || !c.hasBequest() || c.getBequest().getSold() || c.getBequest().getDelivered()
                    || c.getBequest().getElderSlain() || c.getBequest().getDiscipleSlain()) {
                return v.progress();
            }
            var terms = c.getBequest().toBuilder().setSold(true).setOverdue(true).build();
            var next = c.toBuilder().setBequest(terms).setEnding(LastRequest.SOLD)
                    .setReturnParty(LastRequest.ACCUSER)
                    .setReturnAt(v.facts().ticks() + LastRequest.BETRAYAL)
                    .clearTicket()
                    .build();
            return v.progress().toBuilder().setRoadside(road.toBuilder().putMountainHistory(actor, next)).build();
        });
        if (!changed) {
            return;
        }
        store.read(player).map(v -> v.progress().getRoadside().getMountainHistoryOrDefault(actor, null))
                .filter(c -> c.getBequest().getSold() && !c.getDisciple().isEmpty()).ifPresent(c -> {
                    var level = player.level().getServer().overworld();
                    MountainRetreats.get(level).depart(level, UUID.fromString(c.getDisciple()));
                    StoryChat.narrate(player, LastRequest.KEY + "sold");
                });
    }

    void sold(ServerPlayer player, String key) {
        change(player, key, visit -> visit.toBuilder().setSold(true).build());
    }

    /** 收货人报了价：记下包上写的碎银数和真假，卖出前可以换一件再报。 */
    boolean quoteParcel(ServerPlayer player, String key, int silver, boolean paper) {
        return change(player, key, visit -> visit.getSold() ? visit
                : visit.toBuilder().setSilverFragments(silver).setPaper(paper).build());
    }

    private boolean change(ServerPlayer player, String key, java.util.function.UnaryOperator<MarketVisit> edit) {
        var visit = store.read(player).map(v -> v.progress().getMarketVisitsOrDefault(key, null)).orElse(null);
        if (visit == null || visit.getClosed()) {
            return false;
        }
        var after = edit.apply(visit);
        return after.equals(visit) || update(player, key, visit, after);
    }

    private boolean update(ServerPlayer player, String key, MarketVisit before, MarketVisit after) {
        return store.change(player, v -> {
            if (!java.util.Objects.equals(v.progress().getMarketVisitsOrDefault(key, null), before)) {
                return v.progress();
            }
            if (before == null && (!free(v) || v.progress().getMarketRestUntil() > v.facts().ticks()
                    || v.progress().getMarketVisitsMap().values().stream().anyMatch(visit -> !visit.getClosed()))) {
                return v.progress();
            }
            var next = v.progress().toBuilder().putMarketVisits(key, after);
            if (before != null && !before.getClosed() && after.getClosed()
                    && !dispersed(player, after)) {
                next.setMarketRestUntil(v.facts().ticks() + COOLDOWN);
            }
            return next.build();
        });
    }

    private static boolean dispersed(ServerPlayer player, MarketVisit visit) {
        var market = TempleMarkets.get(player.level().getServer().overworld()).site(BlockPos.of(visit.getAltar()));
        return market != null && market.dispersed().contains(visit.getDawn());
    }

    private void follow(ServerPlayer player, String key, MarketVisit visit, Movement motion) {
        boolean visitPending = visit.getCursed() && visit.getBought() && switch (visit.getPursuit()) {
            case "WON", "ESCAPED", "LOST" -> false;
            default -> true;
        };
        if (visit.getClosed() && !visitPending && (!visit.getSold() || visit.getOpened())) {
            return;
        }
        var level = player.level().getServer().overworld();
        var site = TempleMarkets.get(level).site(BlockPos.of(visit.getAltar()));
        var orders = new MarketOrders(player, key, visit);
        var after = reconcile(player, site, visit, orders);
        if (!after.equals(visit)) {
            if (update(player, key, visit, after) && after.getClosed() && !after.getBought() && !after.getSold()
                    && !dispersed(player, visit) && level.getOverworldClockTime() >= visit.getDawn()) {
                StoryChat.narrate(player, KEY + "dawn");
            }
            return;
        }
        if (!visit.getParcelRequest().isEmpty()) {
            finishParcel(player, key, visit, orders).ifPresent(player::sendSystemMessage);
            return;
        }
        if (visit.getSold() && !visit.getOpened()) {
            remind(player, key, visit, orders);
        }
        if (visitPending && (visit.getClosed()
                || site != null && !site.yard().closerThan(player.blockPosition(), APPROACH))) {
            pursue(player, key, visit, orders, motion);
        }
    }

    private MarketVisit reconcile(ServerPlayer player, Site site, MarketVisit visit, MarketOrders orders) {
        long clock = player.level().getServer().overworld().getOverworldClockTime();
        var next = visit.toBuilder();
        if (!visit.getClosed()) {
            if (!visit.getSold() && orders.sold()) {
                next.setSold(true /* sold */);
            }
            if (site == null || site.phase() != Phase.OPEN || site.dawn() != visit.getDawn()
                    || !trading(clock, visit.getDawn())) {
                next.setClosed(true /* closed */);
            }
        }
        return next.build();
    }

    private void remind(ServerPlayer player, String key, MarketVisit visit, MarketOrders orders) {
        int action = MarketOrders.REISSUE;
        if (orders.carriesParcel()) {
            if (player.level().getServer().overworld().getOverworldClockTime() < visit.getDawn()) {
                reminders.remove(key);
                return;
            }
            action = MarketOrders.OPEN;
        }
        if (!Integer.valueOf(action).equals(reminders.put(key, action))) {
            orders.remind(action);
        }
    }

    private void pursue(ServerPlayer player, String key, MarketVisit visit, MarketOrders orders, Movement motion) {
        var ticket = orders.ticket();
        var status = NightVisits.status(player, ticket);
        if (status == NightVisits.Status.WAITING) {
            if (motion != Movement.WALKING || !orders.carriesRelic()) {
                return;
            }
            var ahead = player.blockPosition().relative(player.getDirection().getOpposite(), VISITOR_DISTANCE);
            var feet = FateSites.feet(player.level(), ahead);
            if (feet.isEmpty()) {
                return;
            }
            status = NightVisits.request(player, ticket, feet.get());
        }
        if (status != NightVisits.Status.WAITING && !status.name().equals(visit.getPursuit())) {
            var next = visit.toBuilder().setPursuit(status.name()).build();
            if (update(player, key, visit, next) && status == NightVisits.Status.PRESENT
                    && visit.getPursuit().isEmpty()) {
                StoryChat.narrate(player, KEY + "scratching");
            }
        }
    }

    Optional<Component> choose(ServerPlayer player, StoryChat.Selection choice) {
        var view = store.read(player).orElse(null);
        if (view == null || !player.isAlive() || player.isSpectator()) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        if (player.isCreative()) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_creative"));
        }
        var visit = view.progress().getMarketVisitsOrDefault(choice.nonce(), null);
        if (visit == null) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        var orders = new MarketOrders(player, choice.nonce(), visit);
        try {
            if (choice.option() == MarketOrders.OPEN || choice.option() == MarketOrders.REISSUE) {
                return redeem(player, choice, visit, orders);
            }
            return trade(player, choice, visit, view);
        } catch (TradeRejected rejected) {
            return Optional.of(MarketOrders.text("unavailable"));
        }
    }

    private Optional<Component> trade(ServerPlayer player, StoryChat.Selection choice, MarketVisit visit,
                                      StoryStore.View view) {
        var level = player.level();
        var market = Component.translatable("screen.meridian_story.choice_market");
        if (visit.getClosed()) {
            return Optional.of(StoryChat.gone(market));
        }
        if (level.dimension() != Level.OVERWORLD || !free(view)) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        if (!trading(level.getOverworldClockTime(), visit.getDawn())) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_wrong_time", market));
        }
        var site = TempleMarkets.get(level).site(BlockPos.of(visit.getAltar()));
        if (site == null || site.phase() != Phase.OPEN || site.dawn() != visit.getDawn()
                || site.banned().contains(player.getUUID())) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        int index = choice.option() / GhostCounter.STALL_BASE;
        if (index < 0 || index >= TempleMarkets.Stall.values().length) {
            return Optional.of(Component.translatable("screen.meridian_story.expired"));
        }
        var stall = TempleMarkets.Stall.values()[index];
        var actor = site.actor(level, stall);
        if (actor == null || !site.stalls().contains(stall)) {
            return Optional.of(StoryChat.gone(Component.translatable(KEY + stall.role)));
        }
        if (!HumanoidVisitors.ready(actor) || HumanoidReactions.busy(actor)) {
            // 摊主不在摊后（走在路上、挨打在反应）：这一下不成，摊上的东西照旧。
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        if (!VillageEncounters.near(player, actor)) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_too_far",
                    Component.translatable(KEY + stall.role)));
        }
        return counter.choose(player, choice, visit, site, actor);
    }

    private Optional<Component> redeem(ServerPlayer player, StoryChat.Selection choice, MarketVisit visit,
                                       MarketOrders orders) {
        if (!visit.getSold() || visit.getOpened() || !visit.getParcelRequest().isEmpty()
                || choice.revision() != visit.getSerial()) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        String request = choice.option() == MarketOrders.REISSUE ? "reissue" : "open";
        var pending = visit.toBuilder().setParcelRequest(request).build();
        if (!update(player, choice.nonce(), visit, pending)) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        return finishParcel(player, choice.nonce(), pending, orders)
                .map(reply -> StoryChat.accepted(player, choice, marketLabel(choice), reply));
    }

    private static Component marketLabel(StoryChat.Selection choice) {
        return Component.translatable(KEY + (choice.option() == MarketOrders.OPEN ? "open" : "reissue"));
    }

    private Optional<Component> finishParcel(ServerPlayer player, String key, MarketVisit visit, MarketOrders orders) {
        var next = visit.toBuilder().clearParcelRequest();
        String line;
        try {
            if (visit.getParcelRequest().equals("reissue")) {
                orders.reissue();
                next.setSerial(Math.incrementExact(visit.getSerial()));
                line = "replacement";
            } else {
                orders.open();
                next.setOpened(true /* opened */);
                line = visit.getPaper() ? "paper" : "silver";
            }
        } catch (TradeRejected rejected) {
            line = "unavailable";
        }
        if (update(player, key, visit, next.build())) {
            reminders.remove(key);
            return Optional.of(MarketOrders.text(line));
        }
        return Optional.empty();
    }
}
