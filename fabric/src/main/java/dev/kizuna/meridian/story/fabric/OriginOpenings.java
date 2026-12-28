package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.OriginGoals;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.server.TechniqueService;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.server.level.ServerPlayer;

/** 「江湖」窗目标一节里「起步」几行的判定：读本人已学的功法、剑冢记录和开了几条经脉，做成的一步收起。 */
final class OriginOpenings {
    /** 村里拳师卖的袖手拳上卷。 */
    static final String OUTER_FIST = "meridian_villager:outer";

    private OriginOpenings() { }

    /** 这个出身还没做成的起步，按先后。 */
    static List<String> open(ServerPlayer player, StoryStore.View view) {
        var steps = OriginGoals.openings(view.facts().origin());
        if (steps.isEmpty()) {
            return List.of();
        }
        return steps.stream().filter(step -> !done(player, view, step)).toList();
    }

    private static boolean done(ServerPlayer player, StoryStore.View view, String step) {
        return switch (step) {
            case OriginGoals.FIST -> covers(player, OUTER_FIST);
            case OriginGoals.SWEEP -> view.progress().getGrave().getFirstSwept();
            case OriginGoals.BREATHE -> view.facts().opened() > 0;
            default -> throw new IllegalArgumentException("没有判定的起步：" + step);
        };
    }

    /** 一卷里的每一式都在本人已学列表里才算会这卷；没有这卷或卷里没有式都算不会。 */
    static boolean covers(ServerPlayer player, String volume) {
        var service = TechniqueFabric.service();
        Set<TechniqueReference> known = service.known(player.getUUID()).stream()
                .map(TechniqueService.KnownEntry::technique)
                .collect(Collectors.toSet());
        return service.registry().findVolume(volume)
                .filter(found -> !found.getTechniquesList().isEmpty() && known.containsAll(found.getTechniquesList()))
                .isPresent();
    }
}
