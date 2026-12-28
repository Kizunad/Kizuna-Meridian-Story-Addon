package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.FameRules;
import dev.kizuna.meridian.story.server.FameRules.Visitor;
import dev.kizuna.meridian.story.server.RealmTalk;
import java.util.Comparator;
import java.util.Optional;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** 破境传开的游戏侧（G-081）：看着在线的人境界变没变；破了境，有人来掂量，钟边和相识的人说起。 */
final class Breakthroughs {
    private static final int INTERVAL = 100;
    private static final String RUMOR = "story.meridian_story.wuxia.rumor.breakthrough.";
    private static final int VARIANTS = 2;
    private static StoryStore store;

    private Breakthroughs() { }

    static void register(StoryStore progress) {
        store = progress;
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % INTERVAL == 0) {
                server.getPlayerList().getPlayers().forEach(Breakthroughs::look);
            }
        });
    }

    /** 看一眼此刻的境界；刚破了境的，隔一个在线日请一位挑战者来（没名气的，名单照留，有了名气才来）。 */
    static void look(ServerPlayer player) {
        boolean[] broke = new boolean[1];
        long[] now = new long[1];
        store.change(player, view -> {
            var record = view.progress().getFame();
            now[0] = view.facts().ticks();
            var next = RealmTalk.seen(record, view.facts().realm(), now[0]);
            broke[0] = RealmTalk.broke(record, next);
            return next == record ? view.progress() : view.progress().toBuilder().setFame(next).build();
        });
        if (broke[0]) {
            StoryEncounterDesk.invite(player, Visitor.CHALLENGER.key, now[0] + FameRules.DAY, "breakthrough");
        }
    }

    static boolean talked(ServerPlayer player) {
        return store != null && store.read(player)
                .filter(view -> RealmTalk.talked(view.progress().getFame(), view.facts().ticks())).isPresent();
    }

    /** 钟边说起的一位：在线的人里正被说起、破境最晚的那个；没有为空。 */
    static Optional<Component> rumor(MinecraftServer server) {
        return server.getPlayerList().getPlayers().stream().filter(Breakthroughs::talked)
                .max(Comparator.comparingLong(Breakthroughs::at))
                .map(player -> Component.translatable(RUMOR + (1 + Math.floorMod(at(player), VARIANTS)),
                        StoryFabric.nicknames.styled(player)));
    }

    private static long at(ServerPlayer player) {
        return store.read(player).map(view -> view.progress().getFame().getRealmAt()).orElse(0L);
    }
}
