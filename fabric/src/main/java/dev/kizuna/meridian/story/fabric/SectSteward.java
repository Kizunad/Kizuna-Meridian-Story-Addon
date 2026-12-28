package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.server.SectRules;
import dev.kizuna.meridian.story.server.SectRules.Answer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;

/**
 * 白苇馆的执事：亲授的剑传了出去，过一两个在线日他从远处走来问话，给三个回法，听完走远。
 * 你忙着、不在主世界、天黑了，他就改个时候再来；没理他、走开了，也是改日再来，账不会就此了结。
 */
final class SectSteward {
    private static final int STEP = 20;
    static final int IGNORED = 90 * 20;
    private static final double AWAY = 48;
    private static final long DAY_START = 1000;
    private static final long DAY_END = 11000;
    /** 走来没走到、没人理：隔这么久（在线刻）再来。 */
    static final long AGAIN = MountainEncounters.DAY;
    private static final List<Answer> ANSWERS = List.of(Answer.ADMIT, Answer.LOST, Answer.DENY);

    private static final class Visit {
        private final UUID guest;
        private boolean arrived;
        private int since;
        private String nonce = "";

        private Visit(UUID guest) {
            this.guest = guest;
        }
    }

    private final SectRecords records;
    private final Map<UUID, Visit> visits = new HashMap<>();
    /** 听完回话、手上那一下（记账、摇头）还没做完的执事 → 他来问的玩家；做完才走，一走动手势就断了。 */
    private final Map<UUID, UUID> partings = new HashMap<>();

    SectSteward(SectRecords records) {
        this.records = records;
    }

    void register() {
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            visits.clear();
            partings.clear();
        });
        UseEntityCallback.EVENT.register((user, level, hand, entity, hit) -> {
            if (user instanceof ServerPlayer player && hand == InteractionHand.MAIN_HAND && player.isShiftKeyDown()) {
                var visit = visits.get(player.getUUID());
                if (visit != null && visit.arrived && visit.guest.equals(entity.getUUID())
                        && entity instanceof Mob steward) {
                    question(player, steward, visit);
                    return InteractionResult.SUCCESS;
                }
            }
            return InteractionResult.PASS;
        });
    }

    /** 他此刻在不在这名玩家跟前；测试用。 */
    Optional<UUID> waiting(UUID player) {
        return Optional.ofNullable(visits.get(player)).filter(visit -> visit.arrived).map(visit -> visit.guest);
    }

    /** 他问话时给的第几个回法；录像用。 */
    Optional<StoryChat.Selection> selection(UUID player, Answer answer) {
        return Optional.ofNullable(visits.get(player)).filter(visit -> visit.arrived && !visit.nonce.isEmpty())
                .map(visit -> new StoryChat.Selection(visit.nonce, 0, ANSWERS.indexOf(answer)));
    }

    private void tick(MinecraftServer server) {
        partings.entrySet().removeIf(parting -> {
            if (!(server.overworld().getEntity(parting.getKey()) instanceof Mob steward)) {
                // 查不到：那一片正在卸载的话人还在，送走。
                HumanoidVisitors.depart(server.overworld(), parting.getKey());
                return true;
            }
            if (!steward.isAlive()) {
                return true;
            }
            if (HumanoidReactions.busy(steward)) {
                SectProps.clear(steward);
                return false;
            }
            if (StoryPoses.gesturing(steward)) {
                return false;
            }
            SectProps.clear(steward);
            HumanoidVisitors.withdraw(steward, parting.getValue());
            return true;
        });
        boolean due = server.getTickCount() % STEP == 0;
        for (var player : List.copyOf(server.getPlayerList().getPlayers())) {
            var visit = visits.get(player.getUUID());
            if (!due) {
                // 人一下走远了要当刻送他走：隔一秒再看，他那一片可能已经卸载了。
                if (visit != null && (!(server.overworld().getEntity(visit.guest) instanceof Mob steward)
                        || FameVisits.strayed(player, steward))) {
                    advance(player, visit);
                }
                continue;
            }
            if (visit == null) {
                invite(player);
            } else {
                advance(player, visit);
            }
        }
    }

    private void invite(ServerPlayer player) {
        var now = records.read(player);
        if (now.isEmpty() || now.get().record().getStewardAt() == 0
                || now.get().ticks() < now.get().record().getStewardAt() || !free(player)) {
            return;
        }
        var level = player.level();
        var id = UUID.nameUUIDFromBytes(("sect_steward/" + player.getUUID() + "/" + now.get().ticks())
                .getBytes(StandardCharsets.UTF_8));
        HumanoidVisitors.approach(player, id, WuxiaRoad.text("sect.steward.name"),
                new HumanoidVisitors.Guest<>(EntityTypes.VILLAGER, null)).ifPresent(mob -> {
                    StorySkins.dress(mob, "baiwei_steward");
                    StoryReactions.assign(mob, StoryReactions.FLEER, "sect_steward:" + id);
                    visits.put(player.getUUID(), new Visit(id));
                });
    }

    private static boolean free(ServerPlayer player) {
        long clock = Math.floorMod(player.level().getOverworldClockTime(), MountainEncounters.DAY);
        return player.isAlive() && !player.isSpectator() && !player.isCreative()
                && player.level().dimension() == Level.OVERWORLD && clock >= DAY_START && clock <= DAY_END
                && !FameVisits.engaged(player) && !StoryEncounterDesk.occupied(player)
                && !StoryChat.fame.hosting(player.getUUID());
    }

    private void advance(ServerPlayer player, Visit visit) {
        // 他只在主世界来：玩家可能已经进了下界，不能按玩家此刻的世界找他。
        var overworld = player.level().getServer().overworld();
        if (!(overworld.getEntity(visit.guest) instanceof Mob steward)) {
            // 查不到：打跑了，或者那一片正在卸载。后一种人还在，送走。
            HumanoidApproaches.release(visit.guest);
            HumanoidVisitors.depart(overworld, visit.guest);
            postpone(player);
            return;
        }
        if (!steward.isAlive()) {
            HumanoidApproaches.release(visit.guest);
            postpone(player);
            return;
        }
        if (FameVisits.strayed(player, steward)) {
            // 玩家换了维度，或一下到了很远的地方（死后在远处重生）：他不留在原地，改日再来。
            HumanoidApproaches.release(visit.guest);
            HumanoidVisitors.depart(overworld, visit.guest);
            postpone(player);
            return;
        }
        if (HumanoidReactions.busy(steward)) {
            return;
        }
        if (!visit.arrived) {
            var phase = HumanoidApproaches.phase(visit.guest);
            if (phase.isEmpty() || phase.get() == HumanoidApproaches.Phase.FAILED) {
                HumanoidApproaches.release(visit.guest);
                if (!HumanoidVisitors.withdrawing(steward)) {
                    HumanoidVisitors.withdraw(steward, player.getUUID());
                }
                postpone(player);
            } else if (phase.get() == HumanoidApproaches.Phase.ARRIVED) {
                HumanoidApproaches.release(visit.guest);
                visit.arrived = true;
                question(player, steward, visit);
            }
            return;
        }
        visit.since += STEP;
        if (player.distanceTo(steward) > AWAY) {
            // 走开了，或死后在远处重生：那一片说卸载就卸载，慢慢走会留在那儿，没人看见就当场离开。
            WuxiaSeat.speak(steward, player, "sect.steward.ignored");
            HumanoidVisitors.depart(overworld, visit.guest);
            postpone(player);
        } else if (visit.since >= IGNORED) {
            WuxiaSeat.speak(steward, player, "sect.steward.ignored");
            HumanoidVisitors.withdraw(steward, player.getUUID());
            postpone(player);
        } else {
            StoryPoses.face(steward, player.position());
        }
    }

    private void postpone(ServerPlayer player) {
        visits.remove(player.getUUID());
        records.change(player, (record, now) -> record.getStewardAt() == 0 ? Optional.empty()
                : Optional.of(record.toBuilder().setStewardAt(now.ticks() + AGAIN).build()));
    }

    private void question(ServerPlayer player, Mob steward, Visit visit) {
        StoryPoses.face(steward, player.position());
        StoryPoses.gesture(steward, "steward_address");
        WuxiaSeat.speak(steward, player, "sect.steward.ask");
        visit.nonce = UUID.randomUUID().toString();
        var line = Component.empty();
        for (int i = 0; i < ANSWERS.size(); i++) {
            String key = "sect.steward." + name(ANSWERS.get(i));
            line.append(StoryChat.button(WuxiaRoad.PREFIX + key, WuxiaRoad.text(key + ".hint"), ChatFormatting.AQUA,
                    new StoryChat.Selection(visit.nonce, 0, i), WuxiaRoad.ACTION)).append("  ");
        }
        player.sendSystemMessage(line);
    }

    private static String name(Answer answer) {
        return answer.name().toLowerCase(java.util.Locale.ROOT);
    }

    Optional<Component> choose(ServerPlayer player, StoryChat.Selection click) {
        var visit = visits.get(player.getUUID());
        if (visit == null || visit.nonce.isEmpty() || !visit.nonce.equals(click.nonce())) {
            return Optional.empty();
        }
        var unavailable = Optional.<Component>of(Component.translatable("screen.meridian_story.choice_unavailable"));
        if (click.option() < 0 || click.option() >= ANSWERS.size()
                || !(player.level().getEntity(visit.guest) instanceof Mob steward) || !steward.isAlive()) {
            return unavailable;
        }
        if (!WuxiaSeat.near(player, steward)) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_too_far",
                    steward.getDisplayName()));
        }
        var answer = ANSWERS.get(click.option());
        boolean excused = records.read(player).filter(now -> now.record().getExcused()).isPresent();
        if (!records.change(player, (record, now) -> SectRules.answer(record, answer, now.day()))) {
            return unavailable;
        }
        visits.remove(player.getUUID());
        StoryChat.accepted(player, click, WuxiaRoad.text("sect.steward." + name(answer)), Component.empty());
        boolean believed = answer == Answer.ADMIT || answer == Answer.LOST && !excused;
        StoryPoses.gesture(steward, believed ? "steward_note" : "steward_doubt");
        SectProps.ledger(steward, believed);
        WuxiaSeat.speak(steward, player, "sect.steward.reply."
                + (answer == Answer.LOST && excused ? "lost_again" : name(answer)));
        partings.put(steward.getUUID(), player.getUUID());
        return Optional.of(Component.empty());
    }

    void leave(ServerPlayer player) {
        var visit = visits.remove(player.getUUID());
        if (visit != null) {
            HumanoidApproaches.release(visit.guest);
            HumanoidVisitors.depart(player.level().getServer().overworld(), visit.guest);
        }
        partings.entrySet().removeIf(parting -> {
            if (!parting.getValue().equals(player.getUUID())) {
                return false;
            }
            var overworld = player.level().getServer().overworld();
            if (overworld.getEntity(parting.getKey()) instanceof Mob steward) {
                SectProps.clear(steward);
            }
            HumanoidVisitors.depart(overworld, parting.getKey());
            return true;
        });
    }
}
