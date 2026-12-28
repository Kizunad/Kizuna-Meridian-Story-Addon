package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.api.StoryInns.Inn;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** {@link dev.kizuna.meridian.story.api.StoryInns} 的实现，别的仓不要直接用。 */
public final class StoryInnsDesk {
    private static boolean tended;

    private StoryInnsDesk() { }

    public static Optional<Inn> nearest(ServerLevel level, BlockPos from, int range) {
        return RoadInns.get(level).nearby(from).filter(site -> site.at(RoadInns.FRONT_DOOR).closerThan(from, range))
                .map(site -> new Inn(site.origin(), site.at(RoadInns.FRONT_DOOR), site.at(RoadInns.KEEPER),
                        site.at(RoadInns.SEAT), site.at(RoadInns.BED), site.at(RoadInns.SHED_DOOR)));
    }

    public static void tend() {
        tended = true;
    }

    static boolean tended() {
        return tended;
    }
}
