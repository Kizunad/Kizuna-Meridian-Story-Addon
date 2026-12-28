package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Fact;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.vanilla.fabric.LethalHitVeto;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric.DamageEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;

/**
 * 第四席叶停桨在清江渡的石阶上应约（约下和她到场见 {@link WuxiaFerryVisits}，本人踏上石阶才开场）。她沿阶退步：来人逼近，她就顺着石阶退下一级，退步那一拍里出手只劈中空处；
 * 劈空后紧跟着再追一下，追得太急，把自己的身侧让了出来，她贴到身侧还一桨。退到水边无路可退、站定以后，
 * 亲手打中她才算赢；她那一桨打实算输（守式或原版盾接住不算）；离开石阶、离线、死亡算退出；旁人或环境伤到任一方算搅场。
 * 场次只在内存，逐刻核对，胜负只认服务端结算后的伤害事实，收场只写一次。复核办法照贺灯草的擂约。
 */
final class WuxiaFerryBout implements LethalHitVeto {
    /** 来人逼到这么近她就退一级：比原版近战够得着的距离略远，追着她走的人够不着她。 */
    static final double PRESS = 3.5;
    /** 退一级以后身形未定的一拍：这时出手只劈中空处。 */
    static final int MOVING = 20;
    private static final int NEVER = Integer.MIN_VALUE / 2;

    private static final class Match {
        private final MinecraftServer server;
        private final UUID challenger;
        private final UUID witness;
        private final WuxiaVillage village;
        private final QingjiangFerry.Site ferry;
        private int step;
        private int movingUntil;
        /** 劈空以后这么快又劈空一下算追得太急；站定以后来人贴在身前不出手，隔这么久她出一桨。开场时按她的成长定下。 */
        private final int haste;
        private final int strikeInterval;
        private int strikeAt;
        private int lastWhiff = NEVER;
        private boolean whiffed;
        private Outcome outcome;
        /** 应约人躲在她够不着的地方，这一场作罢。 */
        private boolean evaded;
        /** 搅了这一场的场外玩家；不是玩家搅的为空。 */
        private Optional<UUID> meddler = Optional.empty();
        private int ticks;

        private Match(ServerPlayer challenger, Mob witness, WuxiaVillage village, QingjiangFerry.Site ferry) {
            this.server = challenger.level().getServer();
            this.challenger = challenger.getUUID();
            this.witness = witness.getUUID();
            this.village = village;
            this.ferry = ferry;
            var tier = StorySeats.tier(server, Master.YE_TINGJIANG, this.challenger);
            this.haste = tier.ticks(SeatRules.HASTE);
            this.strikeInterval = tier.ticks(SeatRules.STRIKE_INTERVAL);
            this.strikeAt = strikeInterval;
        }

        private boolean moving() {
            return ticks < movingUntil;
        }

        private boolean cornered() {
            return step >= QingjiangFerry.STEPS.size() - 1;
        }

        private BlockPos feet() {
            return ferry.at(QingjiangFerry.STEPS.get(step));
        }

        private boolean pair(Entity target, Entity attacker) {
            UUID hurt = target.getUUID();
            UUID by = attacker == null ? null : attacker.getUUID();
            return hurt.equals(challenger) && witness.equals(by) || hurt.equals(witness) && challenger.equals(by);
        }
    }

    private final Map<UUID, Match> matches = new HashMap<>();
    private final WuxiaRecord records;
    private final WuxiaFerryVisits visits;

    WuxiaFerryBout(WuxiaRecord records, WuxiaFerryVisits visits) {
        this.records = records;
        this.visits = visits;
    }

    void register() {
        // 比试里的这一下归比试判，不另起挨打反应（不还手、不逃、不回岗）；制胜那一下先记下结果才问到这里，也算比试里的。
        dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.STRUCK.register((mob, attacker, source) ->
                involving(mob).filter(match -> match.outcome == null || match.pair(mob, attacker)).isPresent());
        ServerLivingEntityEvents.ALLOW_DAMAGE.register(this::allow);
        VanillaDamageFabric.registerDamageObserver(this::observe);
        LethalHitVeto.register(this);
        ServerTickEvents.END_SERVER_TICK.register(server -> List.copyOf(matches.values()).forEach(this::step));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> matches.clear());
    }

    boolean active(UUID challenger) {
        return matches.containsKey(challenger);
    }

    /** 本场算追得太急的时限、她贴身出桨的间隔（开场时按她的成长定下的那一档）；不在场返回空。 */
    Optional<Integer> haste(UUID challenger) {
        return Optional.ofNullable(matches.get(challenger)).map(match -> match.haste);
    }

    Optional<Integer> strikeInterval(UUID challenger) {
        return Optional.ofNullable(matches.get(challenger)).map(match -> match.strikeInterval);
    }

    boolean engaged(UUID witness) {
        return byWitness(witness).isPresent();
    }

    /** 石阶上正有一场。 */
    boolean anyActive() {
        return !matches.isEmpty();
    }

    /** 她此刻退到第几级（0 起）；不在场返回空。测试与实拍据此等她退到水边。 */
    Optional<Integer> step(UUID challenger) {
        return Optional.ofNullable(matches.get(challenger)).map(match -> match.step);
    }

    /** 她此刻是否已站定、不在退步的那一拍里。 */
    boolean settled(UUID challenger) {
        var match = matches.get(challenger);
        return match != null && !match.moving();
    }

    /**
     * 服务端复核后约下：本人正坐第五席、本在线日没和她打过、她没在养伤；她和石阶都没被别人约走、清江渡已经修好由 visits 再核。
     * 不受理时给回话的键尾。约下以后她先去清江渡，本人踏上石阶才开场。
     */
    Optional<String> open(ServerPlayer player, Mob witness, WuxiaVillage village) {
        var now = records.snapshot(player);
        if (now.isEmpty() || now.get().journey().getSeat() != Contact.WITNESS.requires) {
            return Optional.of("ferry.unseated");
        }
        if (!WuxiaRules.challengeable(now.get().journey(), Contact.WITNESS, now.get().day())) {
            return Optional.of("ferry.tomorrow");
        }
        if (StoryNotables.laidUp(player, Contact.WITNESS.key)) {
            // 她在养伤：不约，也不占这名玩家今天的那一场。
            return Optional.of("ferry." + StoryNotables.RESTING);
        }
        if (active(player.getUUID()) || engaged(witness.getUUID())) {
            return Optional.of("ferry.busy");
        }
        return visits.open(player, witness, village, WuxiaFerryVisits.Errand.DUEL);
    }

    /** 本人踏上石阶、她已在亭下平台：开场。 */
    boolean begin(ServerPlayer player, Mob witness, WuxiaVillage village, QingjiangFerry.Site ferry) {
        if (active(player.getUUID()) || engaged(witness.getUUID())
                || player.level().getEntity(witness.getUUID()) != witness) {
            return false;
        }
        var match = new Match(player, witness, village, ferry);
        matches.put(match.challenger, match);
        hold(witness, match.feet());
        RivalDuel.face(witness, player);
        narrate(player, "ferry.begin");
        speak(witness, player, "ferry.bout.begin");
        return true;
    }

    /** 应约人离线或死亡：已锁定的胜场照常记胜，其余算退出。 */
    void leave(ServerPlayer player) {
        var match = matches.get(player.getUUID());
        if (match != null) {
            settle(match, player, match.outcome == null ? Outcome.LEFT : match.outcome);
        }
    }

    private Optional<Match> byWitness(UUID witness) {
        return matches.values().stream().filter(match -> match.witness.equals(witness)).findFirst();
    }

    private Optional<Match> involving(Entity entity) {
        var own = matches.get(entity.getUUID());
        if (own != null) {
            return Optional.of(own);
        }
        return byWitness(entity.getUUID());
    }

    private boolean allow(LivingEntity target, DamageSource source, float amount) {
        // 她退步那一拍里应约人的这一下劈了空：伤害不落，留到本刻末尾再判是不是追得太急。
        var found = byWitness(target.getUUID());
        if (found.isEmpty() || found.get().outcome != null || !found.get().moving()) {
            return true;
        }
        var match = found.get();
        if (source.getEntity() == null || !source.getEntity().getUUID().equals(match.challenger)) {
            return true;
        }
        match.whiffed = true;
        return false;
    }

    private void observe(DamageEvent event) {
        // 她那一桨打实算输，被守式接住不算；她站定时应约人亲手打中她算赢；其余来源伤到任一方算搅场。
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
            if (event.input().guarded().isEmpty()) {
                match.outcome = Outcome.STRUCK;
            }
            return;
        }
        boolean byHand = event.source().getDirectEntity() == attacker;
        if (byHand && !match.moving() && match.ferry.onStair(target) && match.ferry.onStair(attacker)) {
            match.outcome = Outcome.WON;
        }
    }

    @Override
    public boolean protects(Hit hit) {
        // 石阶上两人点到为止；胜负由伤害观察判，这里只保命。
        return involving(hit.target()).filter(match -> match.pair(hit.target(), hit.attacker())).isPresent();
    }

    @Override
    public void spared(Hit hit) {
        // 致命一击被拦下时伤害观察已经先判过这一击。
    }

    private void step(Match match) {
        ServerPlayer player = match.server.getPlayerList().getPlayer(match.challenger);
        Mob witness = witness(match);
        if (match.outcome != null) {
            settle(match, player, match.outcome);
            return;
        }
        if (player == null || player.isSpectator() || !match.ferry.onStair(player)) {
            settle(match, player, Outcome.LEFT);
            return;
        }
        if (witness != null && BoutEvasion.spoiled(witness, player, match.ferry.onStair(witness))) {
            match.evaded = true;
            settle(match, player, Outcome.INTERRUPTED);
            return;
        }
        if (witness == null || !match.ferry.onStair(witness)) {
            settle(match, player, Outcome.INTERRUPTED);
            return;
        }
        match.ticks++;
        if (match.whiffed) {
            match.whiffed = false;
            boolean hasty = match.ticks - match.lastWhiff <= match.haste;
            match.lastWhiff = match.ticks;
            if (hasty) {
                narrate(player, "ferry.flank");
                counter(match, witness, player);
            } else {
                narrate(player, "ferry.whiff");
                retreat(match, witness);
            }
            return;
        }
        RivalDuel.face(witness, player);
        if (match.moving()) {
            return;
        }
        if (!match.cornered() && player.distanceTo(witness) <= PRESS) {
            retreat(match, witness);
        } else if (match.ticks >= match.strikeAt && witness.isWithinMeleeAttackRange(player)) {
            match.strikeAt = match.ticks + match.strikeInterval;
            strike(witness, player);
        }
    }

    private static void retreat(Match match, Mob witness) {
        // 顺阶退下一级；已在水边就原地一闪，同样算退步的一拍。
        if (!match.cornered()) {
            match.step++;
            hold(witness, match.feet());
        }
        match.movingUntil = match.ticks + MOVING;
        match.strikeAt = match.movingUntil + match.strikeInterval;
    }

    private static void counter(Match match, Mob witness, ServerPlayer player) {
        // 追得太急的人把身侧让了出来：她贴到来人身侧还一桨，再回到原来那一级。
        var level = player.level();
        var side = player.getDirection().getClockWise();
        var flank = player.blockPosition().relative(side);
        if (!FateSites.standable(level, flank)) {
            flank = player.blockPosition().relative(side.getOpposite());
        }
        if (FateSites.standable(level, flank)) {
            WuxiaBout.place(witness, flank);
        }
        strike(witness, player);
        hold(witness, match.feet());
        match.movingUntil = match.ticks + MOVING;
        match.strikeAt = match.movingUntil + match.strikeInterval;
    }

    private static void strike(Mob witness, ServerPlayer player) {
        // 出手走生人来客的正式入口：贴身且看得见才打得中；打完立刻收住，不追人。
        RivalDuel.face(witness, player);
        HumanoidVisitors.engage(witness, player);
        HumanoidVisitors.restrain(witness);
        witness.setPose(Pose.STANDING);
    }

    private static void hold(Mob witness, BlockPos feet) {
        WuxiaBout.place(witness, feet);
        HumanoidVisitors.restrain(witness);
        witness.setPose(Pose.STANDING);
    }

    private static Mob witness(Match match) {
        if (match.server.overworld().getEntity(match.witness) instanceof Mob mob && mob.isAlive()) {
            return mob;
        }
        return null;
    }

    private void settle(Match match, ServerPlayer player, Outcome outcome) {
        // 先摘掉场次再落档。胜了照第四席记，再听她亲口说船是何时漏的；这件事认船钉时听过的，不再推进。
        // 她在石阶上把话说完，过一会儿再回钟边。
        matches.remove(match.challenger);
        boolean learned = false;
        if (player != null) {
            records.change(player, (journey, day) -> Optional.of(WuxiaRules.finish(journey, Contact.WITNESS,
                    outcome, day)));
            if (outcome == Outcome.WON) {
                learned = records.change(player, (journey, day) -> WuxiaRules.learn(journey, Fact.LEAK));
            }
        }
        visits.settled(match.challenger);
        var witness = witness(match);
        StoryNotables.settled(match.server, Contact.WITNESS.key, match.challenger, outcome,
                Optional.ofNullable(witness));
        match.meddler.ifPresent(meddler -> StoryNotables.disrupted(match.server, Contact.WITNESS.key, meddler));
        if (witness == null) {
            return;
        }
        hold(witness, match.feet());
        if (player != null && player.isAlive()) {
            speak(witness, player, "ferry.bout." + (match.evaded ? "evaded" : outcome.key));
            if (outcome == Outcome.WON) {
                speak(witness, player, learned ? "ferry.account" : "ferry.account.again");
                WuxiaGifts.bestow(records, player, witness, WuxiaRules.Master.YE_TINGJIANG);
                boolean compared = learned && WuxiaFerryVisits.compare(records, player);
                // 坐上第四席：她指明第三席关泊声在白苇馆、从石阶这里往哪走多远（院子在这时定下：布局里的白苇馆，
                // 老世界退到她那口村钟西边）。旧案还没齐又没提醒翻抄件的，再指回她那份抄件。
                var level = player.level();
                WuxiaHall.settle(level, Optional.of(match.village));
                speak(witness, player, "ferry.next_seat", WuxiaHall.direction(level, match.feet()));
                records.read(player).filter(journey -> !compared && !WuxiaRules.caseRested(journey))
                        .ifPresent(journey -> narrate(player, "next.case"));
            }
        }
    }

    private static void speak(Mob actor, ServerPlayer player, String key, Object... args) {
        HumanoidSpeech.SPOKE.invoker().spoke(actor, player, Component.translatable(WuxiaRoad.PREFIX + key, args));
    }

    private static void narrate(ServerPlayer player, String key) {
        player.sendSystemMessage(Component.translatable(WuxiaRoad.PREFIX + key)
                .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }
}
