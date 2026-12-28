package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.MerchantStanding;
import dev.kizuna.meridian.story.server.MerchantStanding.Leaning;
import dev.kizuna.meridian.story.server.MerchantStanding.Reputation;
import dev.kizuna.meridian.story.server.MerchantStanding.Verdict;
import java.util.OptionalInt;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.phys.AABB;

/**
 * 声望价码的公开入口：卖东西的 NPC（城镇商人、鬼市各摊、路过的医者、行商）都从这里问「给不给做、几成价、说哪档话」。
 * 品德读本人的江湖进度，没传开的坏事不算，所以可能比人物页上那个数好看；还没开局、身体一时读不到的，按中立的 0 算，不因为读不到就拒客。
 * 规则本身在 {@link MerchantStanding}，这里只负责把世界里的声望读出来。
 */
public final class MerchantStandings {
    private MerchantStandings() { }

    /** 外人眼里他此刻的品德，−100 到 +100：没传开的坏事不算（G-026）；遮着脸的当生人（G-059），和读不到时一样为 0。 */
    public static int morality(ServerPlayer player) {
        var road = StoryChat.wuxia;
        if (road == null || Faces.hidden(player)) {
            return 0;
        }
        return road.records.known(player).map(journey -> journey.getMorality()).orElse(0);
    }

    /** 只看品德：城镇里不在村子范围、对方也不是重要人物时用这个。 */
    public static Verdict judge(ServerPlayer player, Leaning leaning) {
        return MerchantStanding.judge(leaning, Reputation.of(morality(player)));
    }

    /** 品德加上在村里时的村子口碑、对重要人物时的人物好感（没有的留空）。 */
    public static Verdict judge(ServerPlayer player, Leaning leaning, OptionalInt gossip, OptionalInt affinity) {
        return MerchantStanding.judge(leaning, new Reputation(morality(player), gossip, affinity));
    }

    /**
     * 村子口碑：pos 周围 radius 格内原版村民对这位玩家的口碑（{@link Villager#getPlayerReputation}）取平均。
     * 附近没有村民就不算在村里，返回空。
     */
    public static OptionalInt gossip(ServerPlayer player, BlockPos pos, int radius) {
        var villagers = player.level().getEntitiesOfClass(Villager.class, new AABB(pos).inflate(radius));
        if (villagers.isEmpty()) {
            return OptionalInt.empty();
        }
        int total = 0;
        for (var villager : villagers) {
            total += villager.getPlayerReputation(player);
        }
        return OptionalInt.of(total / villagers.size());
    }
}
