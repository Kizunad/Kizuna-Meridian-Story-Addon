package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.api.StoryClaims;
import java.util.List;
import net.minecraft.server.level.ServerLevel;

/** {@link StoryClaims} 的实现：把新地登记里的占地抄成只读的记录，不改登记。 */
public final class StoryClaimsReader {
    private StoryClaimsReader() { }

    public static List<StoryClaims.Claim> read(ServerLevel level) {
        return FreshGround.get(level).claims();
    }
}
