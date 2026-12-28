package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.server.HumanoidSpecies;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.HearsayRules;
import dev.kizuna.meridian.story.server.HearsayRules.Sight;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.player.Player;

/**
 * 坏事有没有人看见的游戏侧（G-026）。写进度的那一刻统一看一眼四周，哪个仓记的账都算在内；
 * 商人、榜文、传言、访客问「外人知道的那本账」都从 {@link #known} 走。
 */
final class Hearsay {
    /** 这么近、看得见动手的人，才算看见。 */
    static final double SIGHT = 24;

    static final String KEY = "story.meridian_story.hearsay.";
    /** 隔这么久看一回有没有到日子传开的。 */
    private static final int INTERVAL = 200;

    private Hearsay() { }

    static void register(StoryStore store) {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % INTERVAL == 0) {
                server.getPlayerList().getPlayers().forEach(player -> spread(store, player));
            }
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!person(entity) || entity.level().getServer() == null) {
                return;
            }
            String dead = entity.getStringUUID();
            for (var player : entity.level().getServer().getPlayerList().getPlayers()) {
                store.change(player, view -> {
                    var journey = view.progress().getWuxia();
                    var next = HearsayRules.silenced(journey, dead, view.facts().ticks());
                    return next == journey ? view.progress() : view.progress().toBuilder().setWuxia(next).build();
                });
            }
        });
    }

    /** 到了日子的划成老账，告诉本人一声。 */
    static void spread(StoryStore store, ServerPlayer player) {
        // 传开的里头有认得出是他的，说「传开了」；全是遮着脸做的，只说外头在讲一个蒙面人。
        boolean[] named = new boolean[1];
        boolean out = store.change(player, view -> {
            var journey = view.progress().getWuxia();
            var next = HearsayRules.spread(journey, view.facts().ticks());
            named[0] = HearsayRules.known(next).getLedgerCount() > HearsayRules.known(journey).getLedgerCount();
            return next == journey ? view.progress() : view.progress().toBuilder().setWuxia(next).build();
        });
        if (out) {
            StoryChat.narrate(player, KEY + (named[0] ? "spread" : "spread_masked"));
        }
    }

    /** 坏事写进存档以后，告诉本人有没有人看见。 */
    static void tell(ServerPlayer player, Progress before, Progress after) {
        if (before.getWuxia() != after.getWuxia()) {
            HearsayRules.notice(before.getWuxia(), after.getWuxia())
                    .ifPresent(line -> StoryChat.narrate(player, KEY + line));
        }
    }

    /** 外人眼里的那本账。 */
    static WuxiaJourney known(StoryStore.View view) {
        return HearsayRules.known(view.progress().getWuxia(), view.facts().ticks());
    }

    /** 新记上的坏事定下传不传得出去；没有这样的账就原样返回。 */
    static Progress judged(ServerPlayer player, StoryStore.View view, Progress next) {
        var before = view.progress().getWuxia();
        var after = next.getWuxia();
        if (before == after || !HearsayRules.pending(before, after)) {
            return next;
        }
        return next.toBuilder().setWuxia(HearsayRules.judged(before, after, look(player), view.facts().ticks(),
                RumorPapers.seed(player.getUUID()))).build();
    }

    /** 四周还活着、醒着、看得见他的人：生人、村民、别的玩家。 */
    static Sight look(ServerPlayer player) {
        var seen = player.level().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(SIGHT),
                other -> other != player && other.isAlive() && !other.isSpectator() && !other.isSleeping()
                        && person(other) && other.distanceTo(player) <= SIGHT && other.hasLineOfSight(player));
        return new Sight(seen.stream().map(LivingEntity::getUUID).map(UUID::toString).toList(),
                player.level().isVillage(player.blockPosition()), Faces.unrecognised(player));
    }

    private static boolean person(LivingEntity entity) {
        return entity instanceof Player || entity instanceof AbstractVillager
                || HumanoidSpecies.fromEntityId(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString())
                        .filter(species -> species.brainManaged() && species.countsAsLiving()).isPresent();
    }
}
