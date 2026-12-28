package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.protocol.pb.BodyMessages.MeridianCondition;
import dev.kizuna.meridian.protocol.pb.BodyMessages.MeridianDefinition;
import dev.kizuna.meridian.protocol.pb.BodyMessages.MeridianOpeningStage;
import dev.kizuna.meridian.protocol.pb.BodyMessages.MeridianState;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.ModuleKind;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueDefinition;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueSlot;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * 师父教一式之前看弟子的经脉：只看这一式自己要用到、又要求开通的那几处，说得出哪里还没通。
 * 不用经脉的式没有门槛；境界、伤势、力气都不拦，使的时候功法自己会说。
 */
final class SectChannels {
    private static final String KEY = "sect.channel.";

    private SectChannels() { }

    /** 这一式要用、眼下却走不通的经脉，每处一两句；都通了或这一式不用经脉时为空。 */
    static List<Component> closed(BodySnapshot body, TechniqueDefinition form) {
        Map<String, MeridianState> states = body.getMeridianStatesList().stream()
                .collect(Collectors.toMap(MeridianState::getId, Function.identity()));
        var lines = new ArrayList<Component>();
        for (var slot : form.getSlotsList()) {
            if (slot.getModule() == ModuleKind.MERIDIAN && slot.getRequireOpened()) {
                describe(slot, body, states, lines);
            }
        }
        return lines;
    }

    private static void describe(TechniqueSlot slot, BodySnapshot body, Map<String, MeridianState> states,
                                 List<Component> lines) {
        var open = new ArrayList<Component>();
        var severed = new ArrayList<Component>();
        boolean unopened = false;
        for (var meridian : body.getStructure().getMeridiansList()) {
            if (!meridian.getTagsList().containsAll(slot.getTagsList())) {
                continue;
            }
            var state = states.get(meridian.getId());
            if (state.getCondition() == MeridianCondition.SEVERED) {
                severed.add(name(meridian));
            } else if (state.getOpening().getStage() == MeridianOpeningStage.OPENED) {
                open.add(name(meridian));
            } else {
                unopened = true;
            }
        }
        if (open.size() >= slot.getMinimumCount()) {
            return;
        }
        var group = group(slot);
        if (unopened) {
            lines.add(open.isEmpty() ? WuxiaRoad.text(KEY + "closed", group)
                    : WuxiaRoad.text(KEY + "partial", group, listed(open)));
        }
        if (!severed.isEmpty()) {
            lines.add(WuxiaRoad.text(KEY + "severed", group, listed(severed)));
        }
    }

    /** 手臂经脉、腿部经脉这类统称，用人体附属登记的名字。 */
    private static Component group(TechniqueSlot slot) {
        return slot.getTagsCount() == 1
                ? Component.translatable("meridian_tag." + slot.getTags(0).replace(':', '.'))
                : Component.translatable("tooltip.meridian_technique.scroll.any_meridian");
    }

    /** 十二正经按左右和本名写；别的脉（奇经）用身体模板里的名字。 */
    private static Component name(MeridianDefinition meridian) {
        String id = meridian.getId();
        for (String side : List.of("left", "right")) {
            if (id.startsWith(side + "_") && id.endsWith("_meridian")) {
                String channel = id.substring(side.length() + 1, id.length() - "_meridian".length());
                return WuxiaRoad.text(KEY + side, WuxiaRoad.text(KEY + "name." + channel));
            }
        }
        return Component.literal(meridian.getDisplayName());
    }

    private static Component listed(List<Component> names) {
        MutableComponent line = Component.empty();
        for (int index = 0; index < names.size(); index++) {
            if (index > 0) {
                line.append(WuxiaRoad.text(KEY + "and"));
            }
            line.append(names.get(index));
        }
        return line;
    }
}
