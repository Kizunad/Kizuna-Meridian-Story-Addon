package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Fact;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.BlockedAttackSource;
import dev.kizuna.meridian.vanilla.fabric.BlockedAttackBridge.BlockedAttackEvent;
import dev.kizuna.meridian.vanilla.fabric.BlockedAttackBridge;
import dev.kizuna.meridian.vanilla.fabric.LethalHitVeto;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric.DamageEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

/**
 * 贺灯草的擂约：应约人、贺灯草、借来的擂台和这一场是否已经格住过他的来拳。
 * 场次只在内存，胜负只认服务端结算后的事实：他的拳被守式接住或被原版盾挡下，之后应约人亲手打中他才算赢；
 * 拳没挡住打实算输，下擂、离线、死亡算退出，旁人或环境伤到任一方算被搅场。逐刻核对，收场只写一次。
 */
final class WuxiaBout implements LethalHitVeto {
    /** 擂台上下高差：踩着台面跳起来仍算在台上。 */
    private static final int HEIGHT = 3;

    /** 一场收场；应约人仍在线时带上本人。 */
    record Ended(UUID challenger, Optional<ServerPlayer> player, Outcome outcome) { }

    @FunctionalInterface
    interface Listener {
        void ended(Ended ended);
    }

    static final Event<Listener> ENDED = EventFactory.createArrayBacked(Listener.class, listeners -> ended -> {
        for (Listener listener : listeners) {
            listener.ended(ended);
        }
    });

    private static final class Match {
        private final MinecraftServer server;
        private final UUID challenger;
        private final UUID fighter;
        private final WuxiaVillage village;
        private final BlockPos ring;
        private boolean parried;
        private Outcome outcome;
        /** 应约人躲在他够不着的地方，这一场作罢。 */
        private boolean evaded;
        /** 搅了这一场的场外玩家；不是玩家搅的为空。 */
        private Optional<UUID> meddler = Optional.empty();
        /** 两拳之间隔多久：首测留一拍半，格住以后有工夫还手；他成长以后这一档会短一些，开场时定下。 */
        private final int punchInterval;
        private int ticks;

        private Match(ServerPlayer challenger, Mob fighter, WuxiaVillage village, BlockPos ring) {
            this.server = challenger.level().getServer();
            this.challenger = challenger.getUUID();
            this.punchInterval = StorySeats.tier(server, Master.HE_DENGCAO, this.challenger)
                    .ticks(SeatRules.PUNCH_INTERVAL);
            this.fighter = fighter.getUUID();
            this.village = village;
            this.ring = ring;
        }

        private boolean onStage(Entity entity) {
            int height = entity.blockPosition().getY() - ring.getY();
            return entity.isAlive() && height <= HEIGHT && VillageRing.onStage(entity, ring);
        }

        private boolean pair(Entity target, Entity attacker) {
            UUID hurt = target.getUUID();
            UUID by = attacker == null ? null : attacker.getUUID();
            return hurt.equals(challenger) && fighter.equals(by) || hurt.equals(fighter) && challenger.equals(by);
        }
    }

    private final Map<UUID, Match> matches = new HashMap<>();
    private final WuxiaRecord records;

    WuxiaBout(WuxiaRecord records) {
        this.records = records;
    }

    void register() {
        // 比试里的这一下归比试判，不另起挨打反应（不还手、不逃、不回岗）；制胜那一下先记下结果才问到这里，也算比试里的。
        dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.STRUCK.register((mob, attacker, source) ->
                involving(mob).filter(match -> match.outcome == null || match.pair(mob, attacker)).isPresent());
        BlockedAttackBridge.registerObserver(this::blocked);
        VanillaDamageFabric.registerDamageObserver(this::observe);
        LethalHitVeto.register(this);
        ServerTickEvents.END_SERVER_TICK.register(server -> List.copyOf(matches.values()).forEach(this::step));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> matches.clear());
    }

    boolean active(UUID challenger) {
        return matches.containsKey(challenger);
    }

    /** 本场两拳之间隔多久（开场时按他的成长定下的那一档）；不在场返回空。 */
    Optional<Integer> punchInterval(UUID challenger) {
        return Optional.ofNullable(matches.get(challenger)).map(match -> match.punchInterval);
    }

    boolean engaged(UUID fighter) {
        return matches.values().stream().anyMatch(match -> match.fighter.equals(fighter));
    }

    /**
     * 服务端复核后开场：本人见过首站、还没占席、本在线日没和他打过，他此刻没在别的擂上、没在养伤，村外借得到擂台。
     * 不受理时返回贺灯草那句回话的键尾。
     */
    Optional<String> open(ServerPlayer player, Mob fighter, WuxiaVillage village) {
        if (active(player.getUUID()) || engaged(fighter.getUUID())) {
            return Optional.of("busy");
        }
        boolean ready = records.snapshot(player)
                .filter(now -> WuxiaRules.challengeable(now.journey(), Contact.FIGHTER, now.day()))
                .isPresent();
        if (!ready) {
            return Optional.of("tomorrow");
        }
        if (StoryNotables.laidUp(player, Contact.FIGHTER.key)) {
            // 他在养伤：不开场，也不占这名玩家今天的那一场。
            return Optional.of(StoryNotables.RESTING);
        }
        var ring = village.ring(player.level(), owner(player.getUUID()));
        if (ring.isEmpty()) {
            return Optional.of("no_ring");
        }
        var match = new Match(player, fighter, village, ring.get());
        matches.put(match.challenger, match);
        // 面对面隔一步站定：他头一拳不用先走过来，应约人也来得及举盾或起架。
        place(player, ring.get().above().west());
        place(fighter, ring.get().above());
        HumanoidVisitors.restrain(fighter);
        fighter.setPose(Pose.STANDING);
        RivalDuel.face(fighter, player);
        return Optional.empty();
    }

    /** 应约人离线或死亡：已锁定的胜场照常记胜，其余算退出。 */
    void leave(ServerPlayer player) {
        var match = matches.get(player.getUUID());
        if (match != null) {
            settle(match, player, outcomeOr(match, Outcome.LEFT));
        }
    }

    private static Outcome outcomeOr(Match match, Outcome otherwise) {
        if (match.outcome == null) {
            return otherwise;
        }
        return match.outcome;
    }

    private Optional<Match> involving(Entity entity) {
        UUID id = entity.getUUID();
        var own = matches.get(id);
        if (own != null) {
            return Optional.of(own);
        }
        return matches.values().stream().filter(match -> match.fighter.equals(id)).findFirst();
    }

    private void blocked(BlockedAttackEvent event) {
        // 原版盾挡在伤害早退前发生，只能从阻挡事实里认：挡下的是贺灯草打向应约人的这一拳。
        if (event.source() != BlockedAttackSource.SHIELD || event.target() == null) {
            return;
        }
        var match = matches.get(event.target().getUUID());
        if (match != null && match.outcome == null && match.fighter.equals(event.attacker().getUUID())
                && match.onStage(event.target()) && match.onStage(event.attacker())) {
            match.parried = true;
        }
    }

    private void observe(DamageEvent event) {
        // 他的拳被守式接住算格住，打实算输；格住后应约人亲手打中他算赢，先手抢攻不算；其余来源伤到任一方算搅场。
        var found = involving(event.target());
        if (found.isEmpty() || found.get().outcome != null) {
            return;
        }
        var match = found.get();
        LivingEntity target = event.target();
        LivingEntity attacker = event.attacker();
        if (!match.pair(target, attacker)) {
            match.outcome = Outcome.INTERRUPTED;
            match.meddler = StoryNotables.meddler(attacker);
            return;
        }
        if (target.getUUID().equals(match.challenger)) {
            if (event.input().guarded().isPresent()) {
                match.parried = true;
            } else {
                match.outcome = Outcome.STRUCK;
            }
            return;
        }
        boolean byHand = event.source().getDirectEntity() == attacker;
        if (match.parried && byHand && match.onStage(target) && match.onStage(attacker)) {
            match.outcome = Outcome.WON;
        }
    }

    @Override
    public boolean protects(Hit hit) {
        // 擂上两人互打点到为止；胜负由随后的伤害观察判，这里只保命。
        return involving(hit.target()).filter(match -> match.pair(hit.target(), hit.attacker())).isPresent();
    }

    @Override
    public void spared(Hit hit) {
        // 致命一击被拦下时伤害观察已经先判过这一击。
    }

    private void step(Match match) {
        ServerPlayer player = match.server.getPlayerList().getPlayer(match.challenger);
        Mob fighter = fighter(match);
        if (match.outcome != null) {
            settle(match, player, match.outcome);
            return;
        }
        if (player == null || player.isSpectator() || !match.onStage(player)) {
            settle(match, player, Outcome.LEFT);
            return;
        }
        if (fighter != null && BoutEvasion.spoiled(fighter, player, match.onStage(fighter))) {
            match.evaded = true;
            settle(match, player, Outcome.INTERRUPTED);
            return;
        }
        if (fighter == null || !match.onStage(fighter)) {
            settle(match, player, Outcome.INTERRUPTED);
            return;
        }
        RivalDuel.face(fighter, player);
        if (++match.ticks % match.punchInterval == 0) {
            HumanoidVisitors.engage(fighter, player);
        }
    }

    private static Mob fighter(Match match) {
        ServerLevel level = match.server.overworld();
        if (level.getEntity(match.fighter) instanceof Mob mob && mob.isAlive()) {
            return mob;
        }
        return null;
    }

    private void settle(Match match, ServerPlayer player, Outcome outcome) {
        // 先摘掉场次再落档、送他回钟边，监听方不会再看到这一场。
        matches.remove(match.challenger);
        var level = match.server.overworld();
        boolean wasRested = player == null || WuxiaRoad.rested(records, player);
        if (player != null) {
            records.change(player, (journey, day) ->
                    Optional.of(WuxiaRules.finish(journey, Contact.FIGHTER, outcome, day)));
            if (outcome == Outcome.WON) {
                // 胜后他亲口说出扶他画押的那只手；由船娘引见时听过的，这里不再推进。
                records.change(player, (journey, day) -> WuxiaRules.learn(journey, Fact.SIGNER_HAND));
            }
        }
        var fighter = fighter(match);
        StoryNotables.settled(match.server, Contact.FIGHTER.key, match.challenger, outcome,
                Optional.ofNullable(fighter));
        match.meddler.ifPresent(meddler -> StoryNotables.disrupted(match.server, Contact.FIGHTER.key, meddler));
        if (fighter != null) {
            HumanoidVisitors.restrain(fighter);
            fighter.setPose(Pose.STANDING);
            match.village.post(level, Contact.FIGHTER).ifPresent(feet -> place(fighter, feet));
            if (player != null && player.isAlive()) {
                var line = Component.translatable(WuxiaRoad.PREFIX + "bout."
                        + (match.evaded ? "evaded" : outcome.key));
                HumanoidSpeech.SPOKE.invoker().spoke(fighter, player, line);
            }
        }
        if (player != null && player.isAlive()) {
            // 先走完村口那条线（认船钉、读抄件）再上擂的人，这一手正好补齐三件事。
            WuxiaRoad.rest(records, player, wasRested);
        }
        RoadVenue.get(level).release(level, match.ring, VillageRing.KIND, owner(match.challenger));
        ENDED.invoker().ended(new Ended(match.challenger, Optional.ofNullable(player), outcome));
    }

    private static String owner(UUID challenger) {
        return "wuxia/" + challenger;
    }

    static void place(Entity entity, BlockPos feet) {
        Vec3 at = Vec3.atBottomCenterOf(feet);
        entity.teleportTo(at.x, at.y, at.z);
    }
}
