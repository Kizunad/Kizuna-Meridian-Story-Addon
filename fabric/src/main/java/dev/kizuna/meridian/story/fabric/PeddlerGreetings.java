package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.peddler.PeddlerVisits;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * 行脚货郎开摊第一句按来客的品德段换称呼和语气：听过你名声的人才这样开口。
 * 只换这一句，货单和价钱不看品德；中立段（含还没开局的）用货郎自己那句寻常招呼。
 */
final class PeddlerGreetings {
    static final String KEY = "story.meridian_story.peddler.greeting.";

    private PeddlerGreetings() { }

    static void register() {
        PeddlerVisits.greeting(PeddlerGreetings::line);
    }

    private static Component line(ServerPlayer player) {
        var band = Band.of(MerchantStandings.morality(player));
        return Component.translatable(band == Band.NEUTRAL ? "merchant.meridian_peddler.greeting" : KEY + band.key);
    }
}
