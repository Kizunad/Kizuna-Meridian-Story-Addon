package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.human.fabric.HumanInheritance;
import dev.kizuna.meridian.humanoid.fabric.HumanoidDonations;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.story.fabric.BequestGoods.Gift;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Bequest;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import dev.kizuna.meridian.story.server.RoadsideRules;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class LastRequest {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    static final String KIND = "bequest";
    static final String KEY = MountainEncounters.PREFIX + KIND + ".";
    static final int ACCEPT = 0;
    static final int DECLINE = 1;
    static final int DELIVER = 2;
    static final int REPLACE = 3;
    static final int STUDY = 4;
    static final int DUSK = 12000;
    static final int NIGHT = 16000;
    static final long REST = 8 * MountainEncounters.DAY;
    static final long TERM = 5 * MountainEncounters.DAY;
    static final long RETURN = 3 * MountainEncounters.DAY;
    static final String FUNDED = "receiving";
    /** 玉佩或行李卖到了鬼市：背约收场。 */
    static final String SOLD = "sold";
    /** 卖掉以后弟子和同伴过多久找上门。 */
    static final long BETRAYAL = MountainEncounters.DAY;
    static final String ENEMY = "meridian_story:bequest_enemy";
    static final String ACCUSER = "meridian_story:bequest_accuser";
    /** 弟子被玩家杀了：同门隔一天找上门（用户 12-18）。 */
    static final String KIN = "meridian_story:bequest_kin";
    /** 弟子死了（不是玩家杀的），老人改托玩家：收场「代为送还」。 */
    static final String ENTRUSTED = "entrusted";
    static final String SLAIN = WuxiaDeeds.SLAIN;
    static final String SLAIN_DISCIPLE = KIND + ".slain_disciple";
    /** 同门补到村口的间隔（一日）。 */
    static final long SUCCESSION = MountainEncounters.DAY;
    static final String TAG = "meridian_story.bequest_actor";
    private static final int PEACEFUL = 65;
    private static final int NOTES = 60;
    private static final int LOOT = 50;
    private static final int CHEST_DAMAGE = 4;
    /** 洞口到村口的寻路预算：新洞在山腰，下山要绕。 */
    private static final int GATE_BUDGET = 4096;
    private final MountainEncounters events;
    private final StoryStore store;
    private final Set<UUID> receiving = new HashSet<>();
    private final Set<UUID> failed = new HashSet<>();
    final BequestPromise promise;
    final CaveTribute tribute;

    LastRequest(MountainEncounters events, StoryStore store) {
        this.events = events;
        this.store = store;
        promise = new BequestPromise(store);
        tribute = new CaveTribute(store);
    }

    static Component text(String suffix, Object... args) {
        return Component.translatable(KEY + suffix, args);
    }

    void register() {
        promise.register();
        tribute.register();
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents.ENTITY_LOAD.register((actor, level) -> {
            if (actor.entityTags().contains(TAG)) {
                MountainRetreats.get(level).loaded(level, actor.getUUID());
            }
        });
        UseEntityCallback.EVENT.register((user, level, hand, target, hit) -> {
            if (!(target instanceof Mob mob) || !mob.entityTags().contains(TAG)) {
                return InteractionResult.PASS;
            }
            if (user instanceof ServerPlayer player && player.isShiftKeyDown()
                    && MountainEncounters.near(player, mob)) {
                events.current(player).filter(c -> c.getActor().equals(mob.getStringUUID()))
                        .ifPresent(c -> {
                            mob.addTag(GREETED);
                            offer(player, c);
                        });
                promise.atDisciple(player, mob);
            }
            return InteractionResult.SUCCESS;
        });
        AttackEntityCallback.EVENT.register((user, level, hand, target, hit) -> {
            if (!(target instanceof Mob mob) || !mob.entityTags().contains(TAG)) {
                return InteractionResult.PASS;
            }
            if (user instanceof ServerPlayer player && MountainEncounters.near(player, mob)) {
                attack(player, mob);
            }
            // 能打伤打死（用户 12-18）：这一下照常落下去，挨打的反应（老人求饶、弟子还手）由伤害回调起。
            return InteractionResult.PASS;
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity.entityTags().contains(TAG) && entity instanceof Mob mob
                    && source.getEntity() instanceof ServerPlayer player
                    && source.getDirectEntity() instanceof Projectile arrow && arrow.getOwner() == player) {
                attack(player, mob);
            }
            return true;
        });
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (entity instanceof Mob mob && mob.entityTags().contains(TAG)) {
                dropJade(mob);
                StoryLoot.strip(mob);
            }
            return true;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register(this::died);
    }

    /** 老人身上揣着的这一案玉佩落在尸身旁（钱和别的随身物照旧清掉）：玩家能拿走，只是交不出去了。 */
    private void dropJade(Mob mob) {
        if (!(mob.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            return;
        }
        for (var player : level.getServer().getPlayerList().getPlayers()) {
            var found = bequestOf(player, mob.getStringUUID());
            if (found.isPresent() && found.get().getActor().equals(mob.getStringUUID())) {
                var jade = BequestGoods.take(mob, Gift.JADE.stack(found.get()));
                if (!jade.isEmpty()) {
                    mob.spawnAtLocation(level, jade);
                }
                return;
            }
        }
    }

    /** 这名玩家名下、老人或弟子是这个人的那一案：先看进行中的，再看收了场的。 */
    private Optional<RoadsideCase> bequestOf(ServerPlayer player, String id) {
        return store.read(player).flatMap(view -> {
            var road = view.progress().getRoadside();
            if (road.hasCurrent() && road.getCurrent().hasBequest() && involves(road.getCurrent(), id)) {
                return Optional.of(road.getCurrent());
            }
            return road.getMountainHistoryMap().values().stream()
                    .filter(c -> c.hasBequest() && involves(c, id)).findFirst();
        });
    }

    private static boolean involves(RoadsideCase c, String id) {
        return c.getActor().equals(id) || c.getDisciple().equals(id);
    }

    /**
     * 老人或弟子死了（用户 12-18 定的打死方案）。玩家亲手杀的：老人这一案以「害命」收场，弟子被杀记一笔，
     * 交佩都不再算，隔一天有人找上门。不是玩家杀的：老人走了按「人不在了」收场；弟子死了老人改托玩家，
     * 隔一天同门走到村口接替收佩。
     */
    private void died(LivingEntity entity, net.minecraft.world.damagesource.DamageSource source) {
        if (!entity.entityTags().contains(TAG) || !(entity.level() instanceof net.minecraft.server.level.ServerLevel)) {
            return;
        }
        var killer = source.getEntity() instanceof ServerPlayer p && !p.isSpectator() ? p : null;
        String id = entity.getStringUUID();
        for (var player : entity.level().getServer().getPlayerList().getPlayers()) {
            var found = bequestOf(player, id);
            if (found.isEmpty()) {
                continue;
            }
            var c = found.get();
            boolean byOwner = killer == player;
            boolean current = events.current(player).filter(open -> open.getActor().equals(c.getActor())).isPresent();
            if (c.getActor().equals(id)) {
                elderDied(player, c, current, byOwner);
            } else {
                discipleDied(player, c, current, byOwner);
            }
            if (killer != null && !byOwner) {
                // 别人名下这一案的人被这名玩家杀了：照样记他一笔，案子按不是本人杀的走。
                boolean elder = c.getActor().equals(id);
                StoryKillings.record(killer, elder ? KIND + "." + SLAIN : SLAIN_DISCIPLE, entity.getUUID(),
                        elder ? WuxiaDeeds.KILL_ELDER : WuxiaDeeds.KILL_DISCIPLE);
            }
            return;
        }
        if (killer != null) {
            // 找不到是谁名下的（主人下线了）：照样记杀人的这一笔。
            boolean elder = !entity.entityTags().contains(KIN_TAG);
            StoryKillings.record(killer, elder ? KIND + "." + SLAIN : SLAIN_DISCIPLE, entity.getUUID(),
                    elder ? WuxiaDeeds.KILL_ELDER : WuxiaDeeds.KILL_DISCIPLE);
        }
    }

    /** 挂在弟子（和接替的同门）身上，主人下线时也认得出这是弟子不是老人。 */
    static final String KIN_TAG = "meridian_story.bequest_kin";

    private void elderDied(ServerPlayer player, RoadsideCase c, boolean current, boolean byOwner) {
        if (current) {
            if (!byOwner) {
                events.end(player, c, "gone", "", 0);
                return;
            }
            var slain = c.toBuilder().setBequest(c.getBequest().toBuilder().setElderSlain(true)).build();
            String party = c.getBequest().getDiscipleSlain() ? KIN : ACCUSER;
            events.end(player, slain, SLAIN, party, BETRAYAL);
            return;
        }
        if (!byOwner) {
            return;
        }
        long now = store.read(player).map(v -> v.facts().ticks()).orElse(0L);
        boolean waiting = BequestPromise.owed(c);
        store.change(player, view -> {
            var road = view.progress().getRoadside();
            var before = road.getMountainHistoryOrDefault(c.getActor(), null);
            if (before == null || before.getBequest().getElderSlain()) {
                return view.progress();
            }
            var next = before.toBuilder().setBequest(before.getBequest().toBuilder().setElderSlain(true));
            if (before.getReturnParty().isEmpty() && !before.getBequest().getDelivered()) {
                next.setReturnParty(before.getBequest().getDiscipleSlain() ? KIN : ACCUSER)
                        .setReturnAt(view.facts().ticks() + BETRAYAL)
                        .clearTicket();
            }
            var saved = view.progress().toBuilder()
                    .setRoadside(road.toBuilder().putMountainHistory(c.getActor(), next.build())).build();
            return WuxiaDeeds.slain(saved, KIND + "." + SLAIN, UUID.fromString(c.getActor()), WuxiaDeeds.KILL_ELDER,
                    view.facts().ticks());
        });
        if (waiting && now > 0) {
            // 村口等着收佩的弟子不再等，回去叫人。
            var level = player.level().getServer().overworld();
            MountainRetreats.get(level).depart(level, UUID.fromString(c.getDisciple()));
        }
        StoryChat.narrate(player, KEY + "slain.after");
    }

    private void discipleDied(ServerPlayer player, RoadsideCase c, boolean current, boolean byOwner) {
        store.change(player, view -> {
            var road = view.progress().getRoadside();
            long now = view.facts().ticks();
            RoadsideCase before = current ? road.getCurrent() : road.getMountainHistoryOrDefault(c.getActor(), null);
            if (before == null || !before.getActor().equals(c.getActor())
                    || !before.getDisciple().equals(c.getDisciple())) {
                return view.progress();
            }
            var terms = before.getBequest().toBuilder();
            var next = before.toBuilder();
            if (byOwner) {
                terms.setDiscipleSlain(true).clearSuccessorAt();
                if (!current && before.getReturnParty().isEmpty() && !before.getBequest().getDelivered()) {
                    next.setReturnParty(KIN).setReturnAt(now + BETRAYAL).clearTicket();
                }
            } else if (current || BequestPromise.owed(before)) {
                terms.setSuccessorAt(now + SUCCESSION);
                if (current) {
                    terms.setProxy(true);
                }
            }
            var after = next.setBequest(terms).build();
            var roadside = current ? road.toBuilder().setCurrent(after)
                    : road.toBuilder().putMountainHistory(c.getActor(), after);
            var saved = view.progress().toBuilder().setRoadside(roadside).build();
            if (byOwner) {
                saved = WuxiaDeeds.slain(saved, SLAIN_DISCIPLE, UUID.fromString(c.getDisciple()),
                        WuxiaDeeds.KILL_DISCIPLE, now);
            }
            return saved;
        });
    }

    /**
     * 老人本来就在洞里（orch 12-16）：人离老人还有这么远、隔着山体看不见榻边时就把老人和弟子放好，
     * 人走进洞时老人已经坐在榻上；走到跟前（{@link MountainEncounters#REACH}）老人才开口。
     */
    static final int PLACE_REACH = 56;
    /** 放好了还没碰面：人走开这么远（离洞口）才算错过，悄悄收场。碰面以后照旧按 {@link MountainEncounters#AWAY}。 */
    static final int UNMET_AWAY = PLACE_REACH + 40;
    /** 老人已经对这名玩家开过口。 */
    static final String GREETED = "meridian_story.bequest_greeted";

    boolean approach(ServerPlayer player, StoryStore.View view) {
        var level = player.level();
        var time = Math.floorMod(level.getOverworldClockTime(), MountainEncounters.DAY);
        if (time < DUSK || time >= NIGHT || view.facts().ticks()
                < view.progress().getRoadside().getRestByKindOrDefault(KIND, 0L)) {
            return false;
        }
        if (RoadsideRules.inherited(view.progress().getRoadside())) {
            // 传功的老人一辈子只遇一回：了过这一案的人再进洞，榻上空着。
            return false;
        }
        var retreats = MountainRetreats.get(level);
        var feet = player.blockPosition();
        var nearby = retreats.nearby(feet);
        if (nearby.isEmpty()) {
            if (RoadsideRules.opens(FallenCultivator.seed(player), FallenCultivator.tile(feet))
                    && FateSites.gate(player).isPresent()) {
                retreats.search(player);
            }
            return false;
        }
        var site = nearby.get();
        if (!site.caseId().isEmpty() || !site.elder().closerThan(feet, PLACE_REACH) || !site.walkable(level)) {
            return false;
        }
        // 平常这时人还在洞外，隔着山体看不见榻边；读档、传送进洞正看着榻边的，等他转开视线再放，
        // 一直看着就一直不放，绝不当面冒出来（orch 12-16 20:14，取代先前的推迟上限）。
        if (!HumanoidVisitors.clearToAppear(level, site.bedside(), KIND + ":" + site.mouth().asLong())) {
            return false;
        }
        return FateSites.gate(player).flatMap(gate -> FateSites.feet(level, gate))
                .filter(gate -> PropSites.reachable(level, site.mouth(), gate, GATE_BUDGET))
                .map(gate -> open(player, view, site, gate)).orElse(false);
    }

    private boolean open(ServerPlayer player, StoryStore.View view, MountainRetreats.Site site, BlockPos gate) {
        var road = view.progress().getRoadside();
        var terms = Bequest.newBuilder()
                .setGate(gate.asLong())
                .setSerial(1)
                .build();
        var c = MountainEncounters.scene(player, road, KIND, site.mouth())
                .setDisciple(UUID.randomUUID().toString())
                .setBequest(terms)
                .build();
        var level = player.level();
        var elderId = UUID.fromString(c.getActor());
        var discipleId = UUID.fromString(c.getDisciple());
        var form = new HumanoidVisitors.Guest<>(EntityTypes.VILLAGER, HumanoidTier.TRUE_QI);
        // 新版山洞：老人先在榻边落脚（石榻上铺着地毯，落不了脚），再坐上榻、面朝洞口。
        var elder = HumanoidVisitors.arrive(level, site.bedside(), elderId, text("elder"), form);
        if (elder.isEmpty()) {
            return false;
        }
        var host = elder.get();
        StorySkins.dress(host, "cave_elder");
        // 弟子从外头走来。
        var disciple = HumanoidVisitors.enter(player, discipleId, text("disciple"), gate);
        disciple.ifPresent(mob -> StorySkins.dress(mob, "village_disciple"));
        // 这一案的玉佩放进榻边的展示框；框不在或被占了，照旧揣在老人身上。
        boolean framed = MountainRetreats.hangJade(level, site, Gift.JADE.stack(c));
        if (disciple.isEmpty() || !BequestGoods.stock(host, c, !framed) || !events.open(player, road, c)) {
            if (framed) {
                MountainRetreats.takeJade(level, site, Gift.JADE.stack(c));
            }
            HumanoidVisitors.depart(level, elderId);
            HumanoidVisitors.depart(level, discipleId);
            return false;
        }
        host.addTag(TAG);
        // 别人那一案留在榻上的灵牌先收起来，等榻空了再摆回去。
        CaveTribute.clear(level, site);
        if (site.legacy()) {
            host.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                    net.minecraft.world.phys.Vec3.atCenterOf(site.mouth().above()));
            host.setYHeadRot(host.getYRot());
            host.setYBodyRot(host.getYRot());
        } else {
            StoryPoses.sit(host, net.minecraft.world.phys.Vec3.atBottomCenterOf(site.elder()), MountainRetreats.ELDER_YAW);
        }
        disciple.get().addTag(TAG);
        disciple.get().addTag(KIN_TAG);
        StoryReactions.assign(host, StoryReactions.HELPLESS, KIND + ":" + c.getNumber());
        StoryReactions.assign(disciple.get(), StoryReactions.FIGHTER, KIND + ":" + c.getNumber());
        MountainRetreats.get(level).assign(site, c.getActor());
        greet(player, c);
        return true;
    }

    /** 人走到老人跟前、老人还没对他开过口：开口。 */
    private void greet(ServerPlayer player, RoadsideCase c) {
        elder(player, c).filter(host -> !host.entityTags().contains(GREETED))
                .filter(host -> MountainEncounters.near(player, host)).ifPresent(host -> {
                    host.addTag(GREETED);
                    offer(player, c);
                });
    }

    /** 放好了的老人有没有对人开过口；老人不在（卸载、离场）按开过算，照旧按走开收场。 */
    static boolean greeted(ServerPlayer player, RoadsideCase c) {
        return elder(player, c).map(host -> host.entityTags().contains(GREETED)).orElse(true);
    }

    static Optional<Mob> elder(ServerPlayer player, RoadsideCase c) {
        return MountainEncounters.actor(player, c.getActor());
    }

    static boolean eligible(ServerPlayer player, RoadsideCase c) {
        var operation = UUID.fromString(c.getActor());
        return jadeAtHand(player, c) && HumanInheritance.preview(player, operation, new HumanoidDonations(operation)).isPresent();
    }

    /** 这一案的玉佩还在：老人身上、榻边框里，或者已经在玩家手里（没说话先摘下来的，先拿着，等老人开口再认）。 */
    static boolean jadeAtHand(ServerPlayer player, RoadsideCase c) {
        var jade = Gift.JADE.stack(c);
        var site = MountainRetreats.get(player.level()).site(c.getSite());
        return elder(player, c).filter(actor -> BequestGoods.carries(actor, jade)).isPresent()
                || site != null && MountainRetreats.framed(player.level(), site, jade)
                || BequestGoods.slot(player, jade) >= 0;
    }

    void offer(ServerPlayer player, RoadsideCase c) {
        if (!c.getStage().equals(MountainEncounters.OPEN)) {
            return;
        }
        // 弟子死在村口（不是玩家杀的），老人改托玩家把玉佩送回门派（用户 12-18；对白待 Gemini）。
        StoryChat.narrate(player, KEY + (c.getBequest().getProxy() ? "opening.entrust" : "opening"));
        if (BequestGoods.slot(player, Gift.JADE.stack(c)) >= 0) {
            StoryChat.narrate(player, KEY + "taken");
        }
        var choices = Component.empty();
        if (eligible(player, c)) {
            var gate = BlockPos.of(c.getBequest().getGate());
            choices.append(MountainEncounters.button(c, KEY + "accept", ACCEPT,
                    text("accept.cost", gate.toShortString()))).append("  ");
        }
        choices.append(MountainEncounters.button(c, KEY + "decline", DECLINE, text("decline.cost")));
        player.sendSystemMessage(choices);
        player.sendSystemMessage(text("attack"));
    }

    Optional<Component> choose(ServerPlayer player, RoadsideCase c, int option) {
        var elder = elder(player, c).filter(actor -> MountainEncounters.near(player, actor));
        if (player.isCreative() || elder.isEmpty() || !c.getStage().equals(MountainEncounters.OPEN)) {
            return Optional.empty();
        }
        if (option == ACCEPT && eligible(player, c) && player.getInventory().getFreeSlot() >= 0) {
            var pending = c.toBuilder().setStage(FUNDED).build();
            if (events.update(player, c, pending)) {
                receive(player, pending);
                return Optional.of(Component.empty());
            }
        } else if (option == DECLINE && decline(player, c, elder.get())) {
            return Optional.of(Component.empty());
        }
        return Optional.empty();
    }

    private void receive(ServerPlayer player, RoadsideCase c) {
        UUID id = UUID.fromString(c.getActor());
        if (!receiving.add(id)) {
            return;
        }
        var donor = new HumanoidDonations(id);
        var server = player.level().getServer();
        HumanInheritance.accept(player, id, donor).whenCompleteAsync((receipt, error) -> {
            receiving.remove(id);
            if (error != null && failed.add(id)) {
                // 案子还停在「受功中」，下次轮到它会再受理一遍，同一案只报头一次；悄悄返回的话分不清是写盘慢还是出错。
                LOGGER.error("传功 {} 没收到回执，等下次再受理", id, error);
            }
            if (error != null || server.getPlayerList().getPlayer(player.getUUID()) != player
                    || events.current(player).filter(c::equals).isEmpty()) {
                return;
            }
            if (receipt.isEmpty()) {
                if (elder(player, c).isPresent() && donor.lookup(id)
                        .filter(dev.kizuna.meridian.server.BodyExports::pending).isEmpty()) {
                    events.update(player, c, c.toBuilder().setStage(MountainEncounters.OPEN).build());
                }
                return;
            }
            var paid = receipt.get();
            var terms = c.getBequest().toBuilder()
                    .setMeridian(paid.getTarget())
                    .setCreditedQi(paid.getCreditedQi())
                    .setFundingDigest(paid.getFundingDigest())
                    .build();
            var next = c.toBuilder()
                    .setStage("paid")
                    .setBequest(terms)
                    .build();
            if (events.update(player, c, next)) {
                handOver(player, next);
            }
        }, server);
    }

    private void handOver(ServerPlayer player, RoadsideCase c) {
        var jade = Gift.JADE.stack(c);
        var elder = elder(player, c).filter(actor -> MountainEncounters.near(player, actor));
        if (BequestGoods.slot(player, jade) < 0 && !fromFrame(player, c, jade)
                && (elder.isEmpty() || !BequestGoods.give(player, elder.get(), jade))) {
            return;
        }
        String ending = c.getBequest().getProxy() ? ENTRUSTED : "accepted";
        String party = "";
        if (c.getRoll() >= PEACEFUL) {
            ending = "marked";
            party = ENEMY;
        }
        events.end(player, c, ending, party, 0);
    }

    /** 老人叫玩家把榻边框里那枚取下来带走：框留空。 */
    private static boolean fromFrame(ServerPlayer player, RoadsideCase c, net.minecraft.world.item.ItemStack jade) {
        var level = player.level();
        var site = MountainRetreats.get(level).site(c.getSite());
        int vacant = player.getInventory().getFreeSlot();
        if (site == null || vacant < 0 || !MountainRetreats.framed(level, site, jade)) {
            return false;
        }
        var taken = MountainRetreats.takeJade(level, site, jade);
        if (taken.isEmpty()) {
            return false;
        }
        player.getInventory().setItem(vacant, BequestGoods.upgrade(taken));
        return true;
    }

    boolean tick(ServerPlayer player, RoadsideCase c) {
        switch (c.getStage()) {
            case FUNDED -> receive(player, c);
            case "paid" -> handOver(player, c);
            default -> {
                boolean met = greeted(player, c);
                int away = met ? MountainEncounters.AWAY : UNMET_AWAY;
                if (player.level().dimension() != Level.OVERWORLD || !player.isAlive()
                        || !BlockPos.of(c.getSite()).closerThan(player.blockPosition(), away)) {
                    // 没碰上面就走了的，不说「回到榻边人不在了」。
                    events.end(player, c, met ? "gone" : "unmet", "", 0);
                } else if (!met) {
                    greet(player, c);
                }
            }
        }
        return true;
    }

    private boolean decline(ServerPlayer player, RoadsideCase c, Mob elder) {
        if (c.getRoll() < NOTES) {
            return BequestGoods.give(player, elder, Gift.NOTES.stack(c)) && events.end(player, c, "notes_given", "", 0);
        }
        var stack = BequestGoods.take(elder, Gift.NOTES.stack(c));
        if (stack.isEmpty()) {
            return false;
        }
        var note = elder.spawnAtLocation(player.level(), stack);
        if (note == null) {
            dev.kizuna.meridian.inventory.MobInventories.open(elder).insert(stack);
            return false;
        }
        var site = MountainRetreats.get(player.level()).site(c.getSite());
        if (site != null) {
            note.setPos(net.minecraft.world.phys.Vec3.atBottomCenterOf(site.notes()));
            note.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        }
        note.setNeverPickUp();
        note.setUnlimitedLifetime();
        var left = c.toBuilder().setGiftItem(note.getStringUUID()).build();
        return events.end(player, left, "notes_left", "", RETURN);
    }

    private void attack(ServerPlayer player, Mob mob) {
        if (!player.isAlive() || player.isSpectator() || player.isCreative()) {
            return;
        }
        events.current(player).filter(c -> KIND.equals(c.getKind()) && c.getActor().equals(mob.getStringUUID())
                && MountainEncounters.OPEN.equals(c.getStage())).ifPresent(c -> {
            if (c.getRoll() < LOOT) {
                if (BequestGoods.give(player, mob, Gift.BUNDLE.stack(c))) {
                    events.end(player, c, "looted", "", 0);
                }
            } else {
                var hit = new VanillaDamageFabric.DirectDamage(player, player.damageSources().mobAttack(mob),
                        "chest", CHEST_DAMAGE);
                var result = VanillaDamageFabric.damageDirect(hit);
                if (result.isPresent() && result.get().health().getDamageResolution().getLossesCount() > 0) {
                    events.end(player, c, "struck", "", 0);
                }
            }
        });
    }

    void close(ServerPlayer player, RoadsideCase c) {
        if (c.getBequest().getDue() > 0) {
            promise.retirePaid(player, c);
            return;
        }
        retire(player, c);
    }

    static void retire(ServerPlayer player, RoadsideCase c) {
        var level = player.level().getServer().overworld();
        var sites = MountainRetreats.get(level);
        // 剧情收场：框里若还挂着这一案的玉佩，跟着老人一起走，框留空，不补。老人被杀的，玉佩留在框里。
        var site = sites.site(c.getSite());
        if (site != null && !c.getBequest().getElderSlain()) {
            MountainRetreats.takeJade(level, site, Gift.JADE.stack(c));
        }
        sites.depart(level, UUID.fromString(c.getActor()));
        if (c.getBequest().getDue() == 0 && !c.getEnding().equals("notes_left")) {
            sites.depart(level, UUID.fromString(c.getDisciple()));
        }
        if (!c.getEnding().equals("notes_left")) {
            MountainRetreats.get(level).release(c.getSite(), c.getActor());
        }
    }
}
