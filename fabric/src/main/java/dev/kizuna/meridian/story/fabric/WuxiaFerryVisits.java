package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Fact;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

/**
 * 船娘去清江渡：同去认船钉，或在石阶上应约第四席。约下以后她先从钟边走开；本人走到清江渡附近，她才在那边现身——
 * 认船钉在小舢板上等，约战在亭下平台等。认船钉：本人走到船上那只木桶跟前，她取出留着的船钉，说出船离岸前就进了水；
 * 这件事在石阶上胜她时听过的不再推进。约战：本人踏上石阶就开场，交给 {@link WuxiaFerryBout}。
 * 十分钟内没去、本人离线，她都回钟边；话说完在那边多站五秒再回。钟边那一块没载入时，等载入了再回到岗位。
 * 她不跨越未载入的区块挪动：离开钟边是走开，在清江渡是以同一身份现身，身体还是那一副。
 */
final class WuxiaFerryVisits {
    enum Errand { NAILS, DUEL }

    /** 约下以后等本人十分钟。 */
    static final int WAIT = 12_000;
    /** 话说完以后在清江渡多站一会儿，气泡还看得见。 */
    static final int LINGER = 100;
    /** 本人走到清江渡这么近，她才在那边现身。 */
    static final double ARRIVE = 48;
    /** 走到木桶这么近才算到了跟前。 */
    static final double REACH = 4.5;
    private static final int SECOND = 20;
    /**
     * 收场时离钟边岗位这么近（格）才沿回岗那一套走回去；再远（清江渡多半在别处的江边）走不回来，
     * 也不能一路走着占着实体：照离场走开，钟边载入、岗位没人看着时回到岗位。
     */
    static final double WALK_HOME = 48;

    private static final class Visit {
        private final UUID player;
        private final UUID witness;
        private final WuxiaVillage village;
        private final Errand errand;
        private long until;
        private boolean lingering;
        private boolean dueling;

        private Visit(UUID player, UUID witness, WuxiaVillage village, Errand errand, long until) {
            this.player = player;
            this.witness = witness;
            this.village = village;
            this.errand = errand;
            this.until = until;
        }
    }

    private final Map<UUID, Visit> visits = new HashMap<>();
    private final Map<UUID, WuxiaVillage> homes = new HashMap<>();
    private final Map<UUID, String> endings = new HashMap<>();
    private final WuxiaRecord records;
    private WuxiaFerryBout bouts;

    WuxiaFerryVisits(WuxiaRecord records) {
        this.records = records;
    }

    void register(WuxiaFerryBout bout) {
        bouts = bout;
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            visits.clear();
            homes.clear();
        });
    }

    /** 本人约下了她，还没办完。 */
    boolean active(UUID player) {
        var visit = visits.get(player);
        return visit != null && !visit.lingering;
    }

    /** 这人上一回同她约的事为什么收了、在第几刻（测试查原因用）。 */
    Optional<String> ending(UUID player) {
        return Optional.ofNullable(endings.get(player));
    }

    Optional<Errand> errand(UUID player) {
        return Optional.ofNullable(visits.get(player)).filter(visit -> !visit.lingering).map(visit -> visit.errand);
    }

    /** 她离了清江渡、正等钟边岗位没人看着时回去（测试查卡在哪用）。 */
    boolean homing(UUID witness) {
        return homes.containsKey(witness);
    }

    /** 她这会儿在清江渡、或正往那边去：钟边不补她，别人也约不到她。 */
    boolean away(UUID witness) {
        return visits.values().stream().anyMatch(visit -> visit.witness.equals(witness));
    }

    /** 石阶已经有人约下了：一处清江渡同一时间只开一场。 */
    boolean booked() {
        return visits.values().stream().anyMatch(visit -> visit.errand == Errand.DUEL && !visit.lingering);
    }

    /** 服务端复核后约下：清江渡已经修好，本人手上没有别的约，她没被别人约走；石阶约战还要石阶空着。不受理时给回话的键尾。 */
    Optional<String> open(ServerPlayer player, Mob witness, WuxiaVillage village, Errand errand) {
        var level = player.level();
        if (QingjiangFerry.get(level).site().isEmpty()) {
            return Optional.of("ferry.unbuilt");
        }
        if (errand == Errand.NAILS) {
            var journey = records.read(player);
            if (journey.isEmpty() || !journey.get().getFerry().getAsked()
                    || WuxiaRules.knows(journey.get(), Fact.LEAK)) {
                return Optional.of("nails.known");
            }
        }
        String busy = errand == Errand.NAILS ? "nails.busy" : "ferry.busy";
        if (active(player.getUUID()) || away(witness.getUUID())
                || errand == Errand.DUEL && (booked() || bouts.anyActive())) {
            return Optional.of(busy);
        }
        homes.remove(witness.getUUID());
        visits.put(player.getUUID(), new Visit(player.getUUID(), witness.getUUID(), village, errand,
                level.getGameTime() + WAIT));
        village.leave(level, Contact.WITNESS);
        return Optional.empty();
    }

    /** 石阶上收场：她在那边把话说完，过一会儿回钟边。 */
    void settled(UUID player) {
        var visit = visits.get(player);
        if (visit != null) {
            visit.dueling = false;
            visit.lingering = true;
            visit.until = 0;
        }
    }

    /** 本人离线：她不再等，回钟边。 */
    void leave(ServerPlayer player) {
        var visit = visits.get(player.getUUID());
        if (visit != null) {
            finish(player.level().getServer().overworld(), visit, "left");
        }
    }

    private void tick(MinecraftServer server) {
        var level = server.overworld();
        long now = level.getGameTime();
        if (now % SECOND == 0) {
            regroup(level);
        }
        for (var visit : List.copyOf(visits.values())) {
            step(server, level, visit, now);
        }
    }

    private void step(MinecraftServer server, ServerLevel level, Visit visit, long now) {
        if (visit.lingering) {
            if (visit.until == 0) {
                visit.until = now + LINGER;
            } else if (now >= visit.until) {
                finish(level, visit, "linger");
            }
            return;
        }
        if (visit.dueling) {
            return;
        }
        var player = server.getPlayerList().getPlayer(visit.player);
        var site = QingjiangFerry.get(level).site();
        if (player == null || site.isEmpty()) {
            finish(level, visit, player == null ? "offline" : "unbuilt");
            return;
        }
        if (now >= visit.until) {
            finish(level, visit, "waited");
            narrate(player, visit.errand == Errand.NAILS ? "nails.waited" : "ferry.waited");
            return;
        }
        var feet = site.get().at(visit.errand == Errand.NAILS ? QingjiangFerry.DECK
                : QingjiangFerry.STEPS.getFirst());
        // 方块载入了不等于实体能用：刚回到还没卸掉的区块时实体分区要过几刻才可用，这时现身的她查不到，一开场就被判搅场。
        if (player.level() != level || player.isSpectator() || !level.isPositionEntityTicking(feet)
                || player.position().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(feet)) > ARRIVE) {
            return;
        }
        // 挨了打正在还手、退走、往回走的，先由她去，不拉回石阶。
        if (visit.village.actor(level, Contact.WITNESS).filter(HumanoidReactions::busy).isPresent()) {
            return;
        }
        // 她从远处走来（视线外生成），走到石阶/甲板才开场；不在本人眼前凭空出现（用户 12-15）。
        var witness = visit.village.call(player, Contact.WITNESS, feet);
        if (witness.isEmpty()) {
            return;
        }
        HumanoidVisitors.restrain(witness.get());
        witness.get().setPose(Pose.STANDING);
        RivalDuel.face(witness.get(), player);
        if (visit.errand == Errand.DUEL) {
            if (site.get().onStair(player) && bouts.begin(player, witness.get(), visit.village, site.get())) {
                visit.dueling = true;
            }
            return;
        }
        if (player.position().distanceTo(site.get().center(QingjiangFerry.NAILS)) > REACH) {
            return;
        }
        boolean learned = records.change(player, (journey, day) -> WuxiaRules.learn(journey, Fact.LEAK));
        speak(witness.get(), player, learned ? "nails.account" : "nails.again");
        if (learned) {
            compare(records, player);
            // 头一回听她说完才记；再去一趟只是重说一遍。
            StoryNotables.befriended(player, Contact.WITNESS.key, StoryNotables.NAILS_FAVOR);
        }
        visit.lingering = true;
        visit.until = now + LINGER;
    }

    private void finish(ServerLevel level, Visit visit, String why) {
        // 在场又能落回岗位就直接走回去；钟边没载入就先离场，等钟边载入了再回到岗位。
        visits.remove(visit.player);
        endings.put(visit.player, visit.errand + " " + why + " @" + level.getGameTime());
        var mob = level.getEntity(visit.witness) instanceof Mob found && found.isAlive() ? found : null;
        var post = level.isPositionEntityTicking(visit.village.bell()) ? visit.village.post(level, Contact.WITNESS)
                : Optional.<net.minecraft.core.BlockPos>empty();
        if (mob != null && post.isPresent()
                && mob.position().distanceTo(Vec3.atBottomCenterOf(post.get())) <= WALK_HOME) {
            // 自己走回钟边，不当面瞬移（orch 12-16）：沿用挨打回岗那一套，两头没人看见才当场回去，走不到就地交还。
            HumanoidVisitors.restrain(mob);
            mob.setPose(Pose.STANDING);
            if (HumanoidReactions.profileOf(mob).isEmpty()) {
                StoryReactions.assign(mob, StoryReactions.WARDEN, WuxiaVillage.side(visit.village), post.get());
            }
            HumanoidReactions.walkHome(mob, post.get());
            return;
        }
        // 清江渡离钟边远（远过走回去的上限）：有人看着就背身走远、没人看见才走掉，钟边岗位没人看着时她再回到岗位。
        HumanoidVisitors.depart(level, visit.witness);
        homes.put(visit.witness, visit.village);
    }

    private void regroup(ServerLevel level) {
        for (var entry : List.copyOf(homes.entrySet())) {
            var village = entry.getValue();
            if (!level.isPositionEntityTicking(village.bell()) || !village.present(level)) {
                continue;
            }
            if (village.actor(level, Contact.WITNESS).isPresent()) {
                homes.remove(entry.getKey());
                continue;
            }
            // 她「本来就该在」岗位上：岗位有人看着就等，没人看着那一刻才回到岗位，不当着人凭空出现（orch 12-16 20:14）。
            var back = village.post(level, Contact.WITNESS)
                    .filter(feet -> HumanoidVisitors.clearToAppear(level, feet, entry.getKey()))
                    .flatMap(feet -> village.appear(level, Contact.WITNESS, feet));
            back.ifPresent(mob -> {
                HumanoidVisitors.restrain(mob);
                mob.setPose(Pose.STANDING);
                homes.remove(entry.getKey());
            });
        }
    }

    /** 刚确认船何时漏、身上带着有效抄件：提醒本人翻开抄件对一对。 */
    static boolean compare(WuxiaRecord records, ServerPlayer player) {
        boolean due = records.read(player).filter(journey -> !WuxiaRules.knows(journey, Fact.ALTERED_LINE))
                .filter(journey -> WuxiaCopy.carried(player, journey.getFerry().getCopySerial()) > 0)
                .isPresent();
        if (due) {
            narrate(player, "leak.compare");
        }
        return due;
    }

    private static void speak(Mob actor, ServerPlayer player, String key) {
        HumanoidSpeech.SPOKE.invoker().spoke(actor, player, Component.translatable(WuxiaRoad.PREFIX + key));
    }

    private static void narrate(ServerPlayer player, String key) {
        player.sendSystemMessage(Component.translatable(WuxiaRoad.PREFIX + key)
                .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }
}
