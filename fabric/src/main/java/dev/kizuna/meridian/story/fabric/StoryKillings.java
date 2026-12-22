package dev.kizuna.meridian.story.fabric;

import java.util.UUID;
import net.fabricmc.fabric.api.loot.v3.LootTableEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;

/**
 * 剧情人物被玩家杀了以后记品德的公开入口（用户 12-18 定的打死方案）：别的附属的人物（城镇掌柜）也从这里记。
 * 每个被杀的人一案，同一人只记一次；人物页上按 {@code story.meridian_story.wuxia.deed.<reason>} 列出这一笔。
 */
public final class StoryKillings {
    /**
     * 挂了这个标签的人物死时掉落表一律不出东西（技法卷轴之类），剧情另放的物品（玉佩、断刃）照旧。
     * 会换人再来的人物死前挂上，免得杀一回换一个、反复刷卷轴（用户 12-02：刷钱）。
     */
    public static final String NO_LOOT = "meridian_story.no_loot";

    static StoryStore store;

    private StoryKillings() { }

    static void register() {
        LootTableEvents.MODIFY_DROPS.register((table, context, drops) -> {
            if (context.getOptionalParameter(LootContextParams.THIS_ENTITY) instanceof Entity dead
                    && dead.entityTags().contains(NO_LOOT)) {
                drops.clear();
            }
        });
    }

    /**
     * 记一笔：{@code reason} 写「类别.slain_xxx」（如 {@code town_keeper.slain_keeper}），{@code delta} 是品德分（负数）。
     * 还没开局、存档读不到时不记。
     */
    public static void record(ServerPlayer killer, String reason, UUID victim, int delta) {
        if (store == null || reason.indexOf('.') <= 0) {
            return;
        }
        store.change(killer, view -> WuxiaDeeds.slain(view.progress(), reason, victim, delta, view.facts().ticks()));
    }
}
