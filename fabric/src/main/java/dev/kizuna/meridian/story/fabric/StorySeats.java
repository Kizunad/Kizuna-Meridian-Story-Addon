package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.notables.fabric.Notables;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;

/**
 * 五席的首胜规则用哪一档：席主的成长等级从江湖人物账本取，照 config/meridian-story-seats.toml 的表查，表的最后一档封顶。
 * 一场比试开场时问一次，这一场从头到尾用同一档。
 */
final class StorySeats {
    private static final String FILE = "meridian-story-seats.toml";
    /** 只给测试用：把某个应约人遇到的成长等级钉住，不动全服共用的账本。 */
    private static final Map<UUID, Integer> PINNED = new ConcurrentHashMap<>();
    private static SeatRules rules;

    private StorySeats() {
        // 纯静态。
    }

    static void load() {
        rules = SeatRules.load(FabricLoader.getInstance().getConfigDir().resolve(FILE));
    }

    /** 这名应约人此刻约这位席主，用哪一档规则。 */
    static SeatRules.Tier tier(MinecraftServer server, Master master, UUID challenger) {
        Integer pinned = PINNED.get(challenger);
        if (pinned != null) {
            return rules.tier(master, pinned);
        }
        return rules.tier(master, Notables.grade(server, StoryNotables.key(master.key)).orElse(0));
    }

    /** 这位席主的上限那一档。 */
    static SeatRules.Tier cap(Master master) {
        return rules.cap(master);
    }

    /** 只给测试用：这名应约人往后约哪位席主，都当席主的成长等级是 grade。 */
    static void pin(UUID challenger, int grade) {
        PINNED.put(challenger, grade);
    }

    static void unpin(UUID challenger) {
        PINNED.remove(challenger);
    }
}
