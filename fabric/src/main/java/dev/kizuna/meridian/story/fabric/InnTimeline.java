package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Place;
import dev.kizuna.meridian.timeline.server.Report;
import java.util.Optional;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

/**
 * 黑店和时间线的接头：在店里做的事直接记进事迹账，地点一律写客栈的位置，后面的关店、换掌柜、又有人陷进去都按这一处认。
 * 这几样都不动品德，不经品德账，免得一件事记两遍。
 */
final class InnTimeline {
    static final String TYPE = "meridian_story:road_inn.";
    static final String ROUTED = "routed";
    static final String FREED = "freed";
    static final String SLAIN = "keeper_slain";
    static final String REPORTED = "reported";
    static final String SLIPPED = "slipped_away";
    static final String WRONGED = "wronged";
    /** 后面的人认得出这两位：标签跟着人走，收场以后死在路上也算数。店家那个标签末尾是客栈原点。 */
    private static final String KEEPER_OF = "meridian_story.road_inn_keeper.";
    private static final String TRAVELER = "meridian_story.road_inn_traveler";
    private static final String SHUT = "meridian_story:inn_shut";
    private static final String HONEST = "meridian_story:inn_honest";
    private static final String TAKEN = "meridian_story:inn_taken";

    /** 一家店眼下的样子。几样同时有时，前面的盖过后面的。 */
    enum Look { HONEST, SHUT, TAKEN, USUAL }

    private InnTimeline() { }

    static void register() {
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof Mob mob) {
                died(mob);
            }
        });
    }

    static void keeper(Mob mob, BlockPos inn) {
        mob.addTag(KEEPER_OF + inn.asLong());
    }

    static void traveler(Mob mob) {
        mob.addTag(TRAVELER);
    }

    static Look look(ServerLevel level, RoadInns.Site site) {
        var server = level.getServer();
        var place = place(level, site.origin());
        if (Timeline.is(server, HONEST, place)) {
            return Look.HONEST;
        }
        if (Timeline.is(server, SHUT, place)) {
            return Look.SHUT;
        }
        return Timeline.is(server, TAKEN, place) ? Look.TAKEN : Look.USUAL;
    }

    /** 关着的店门口是哪一种光景：最近一件关了它的事是不是报给捕快。只查得到本人报的。 */
    static boolean reportedShut(ServerPlayer player, RoadInns.Site site) {
        String last = "";
        for (var deed : Timeline.deedsOf(player.level().getServer(), player.getUUID())) {
            var at = deed.getPlace();
            boolean here = at.getX() == site.origin().getX() && at.getZ() == site.origin().getZ();
            if (here && java.util.List.of(TYPE + ROUTED, TYPE + FREED, TYPE + SLAIN, TYPE + REPORTED)
                    .contains(deed.getType())) {
                last = deed.getType();
            }
        }
        return last.equals(TYPE + REPORTED);
    }

    /** 收场记哪一笔。店家死了的那一笔在他倒下时已经记过。 */
    static Optional<String> outcome(RoadsideCase c) {
        var inn = c.getInn();
        if (inn.getRescued()) {
            return Optional.of(FREED);
        }
        if (inn.getFallenList().contains(c.getActor())) {
            return Optional.empty();
        }
        if (inn.getFight().equals("won") || c.getStage().equals(BlackInn.CELLAR)) {
            return Optional.of(ROUTED);
        }
        if (c.getEnding().equals("innocent")) {
            return Optional.of(WRONGED);
        }
        boolean knew = inn.getStolen() || !inn.getFight().isEmpty() || switch (c.getStage()) {
            case BlackInn.KNIFE, BlackInn.SLIPPING, BlackInn.CAPTIVE, BlackInn.ANSWERING -> true;
            default -> false;
        };
        // 已经有人陷在里面的那几日，又走开一回不再另引一件：柴房里还是那个人。
        return knew && !inn.getTaken() ? Optional.of(SLIPPED) : Optional.empty();
    }

    static void closed(ServerPlayer player, RoadsideCase c) {
        outcome(c).ifPresent(act -> record(player, c, act));
    }

    /** 同一案同一件只记一次。 */
    static void record(ServerPlayer player, RoadsideCase c, String act) {
        String whom = switch (act) {
            case FREED -> c.getCastOrDefault(BlackInn.TRAVELER, "");
            case SLIPPED -> "";
            default -> c.getActor();
        };
        record(player, c.getActor(), act, whom, BlockPos.of(c.getInn().getInn()));
    }

    private static void record(ServerPlayer player, String keeper, String act, String whom, BlockPos inn) {
        var level = player.level().getServer().overworld();
        String key = "story/" + player.getStringUUID() + "/road_inn/" + keeper + "/" + act;
        Timeline.record(level.getServer(), Report.of(key, TYPE + act, player.getStringUUID(), whom, place(level, inn))
                .beside(Timeline.companions(player)));
    }

    private static void died(Mob mob) {
        var server = mob.level().getServer();
        if (server == null) {
            return;
        }
        String id = mob.getStringUUID();
        if (mob.entityTags().contains(TRAVELER)) {
            Timeline.died(server, id);
        }
        var inn = mob.entityTags().stream().filter(tag -> tag.startsWith(KEEPER_OF)).findFirst()
                .map(tag -> BlockPos.of(Long.parseLong(tag.substring(KEEPER_OF.length()))));
        if (inn.isEmpty()) {
            return;
        }
        // 先记他死了，再记这一笔：归他本人来的事不会再排上。
        Timeline.died(server, id);
        var killer = killer(mob);
        if (killer.isPresent()) {
            record(killer.get(), id, SLAIN, id, inn.get());
        } else if (BlackInn.playing(mob)) {
            // 戏里死在别的东西手上：店一样没人开了，只是不算玩家杀的。
            BlackInn.owner(mob).ifPresent(player -> record(player, id, ROUTED, id, inn.get()));
        }
    }

    private static Optional<ServerPlayer> killer(LivingEntity mob) {
        return mob.getKillCredit() instanceof ServerPlayer player ? Optional.of(player) : Optional.empty();
    }

    static Place place(ServerLevel level, BlockPos inn) {
        return Timeline.place(level.getServer().overworld(), inn, "");
    }
}
