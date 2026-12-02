package dev.kizuna.meridian.story.fabric;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** 老档迁移：各点位已有的剧情建筑（建成的、施工中的、已定址的），逐个报给新地登记。 */
final class Footprints {
    private Footprints() { }

    @FunctionalInterface
    interface Sink {
        void accept(String key, BoundingBox box, FreshGround.State state);
    }

    static void existing(ServerLevel level, Sink sink) {
        if (level == level.getServer().overworld()) {
            GraveSite.get(level).footprints(sink);
            RoadInns.get(level).footprints(sink);
            LeitaiSites.get(level).footprints(sink);
            JianghuLayout.get(level).footprints(sink);
            QingjiangFerry.get(level).footprints(sink);
        }
        HerbLedge.get(level).footprints(level, sink);
        MountainRetreats.get(level).footprints(level, sink);
        TempleMarkets.get(level).footprints(sink);
    }
}
