package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.human.server.HumanTechniqueAnimations;
import dev.kizuna.meridian.human.server.HumanTechniqueAnimations.CastHand;
import dev.kizuna.meridian.notables.fabric.Notables;
import dev.kizuna.meridian.notables.protocol.pb.NotableMessages.Event;
import dev.kizuna.meridian.story.server.JianghuGreeting;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.Hand;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.HandSide;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.PresentationEffect;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueDefinition;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueEffect;
import dev.kizuna.meridian.technique.server.TechniqueBinder;
import dev.kizuna.meridian.technique.server.TechniqueTempo;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;

/**
 * 练新式：入了江湖人物册的人新近学成或升了一式，有人走近时他在岗位上把那一式比划一遍。
 *
 * <p>播的是那一式自己的动作剪辑，只播动作，不走施放、不出伤害。快慢照这具身体此刻使这一式的节奏取
 * （和正式施放同一条路：绑定的组织里最慢的一块），受了伤、累了就慢，伤到使不出来就不比划。
 * 式没有自己的剪辑的不比划，不借别的式的：目录里没给这一式写表现效果、表现写的是别家的通用片段、
 * 或者动作库还没交付这一段，都算没有。剪辑到位以后这里不用改。</p>
 */
final class StoryPractice {
    /** 有人走到这么近他才比划。 */
    static final double RANGE = 16;
    /** 同一个人两回比划之间至少隔这么久（刻）。 */
    static final int EVERY = 20 * 40;
    private static final Map<UUID, Long> LAST = new ConcurrentHashMap<>();

    private StoryPractice() {
        // 纯静态。
    }

    /** 这一式此刻在这具身体上怎么播：哪段剪辑、从哪一刻算起、多快。 */
    record Clip(String animation, long startTick, float rate) {
    }

    /** 他新近学成或升级的是哪一式：近一段日子账本里记下的最后一件；没有为空。 */
    static Optional<String> form(MinecraftServer server, String character) {
        return Notables.recent(server, StoryNotables.key(character), JianghuGreeting.GROWN_DAYS).stream()
                .filter(event -> event.getKind() == Event.Kind.LEARNED || event.getKind() == Event.Kind.LEVEL_UP)
                .reduce((earlier, later) -> later)
                .map(Event::getSubject);
    }

    /** 这一式自己的表现：目录里给它写了表现效果，而且写的是本式所在附属的片段；借别家通用片段的不算。 */
    static Optional<PresentationEffect> own(TechniqueDefinition definition) {
        String namespace = definition.getId().substring(0, definition.getId().indexOf(':') + 1);
        return definition.getEffectsList().stream()
                .filter(TechniqueEffect::hasPresentation)
                .map(TechniqueEffect::getPresentation)
                .filter(presentation -> presentation.getId().startsWith(namespace))
                .findFirst();
    }

    /** 这具身体此刻使这一式有多快（功法起手用的同一个倍率）；眼下使不出、读不到身体时按原速。 */
    static double tempo(Mob actor, String formId) {
        var service = TechniqueFabric.service();
        var definition = service.registry().findLatest(formId);
        var observed = service.observe(actor.getUUID());
        if (definition.isEmpty() || observed.isEmpty()) {
            return TechniqueTempo.UNHINDERED;
        }
        HandSide side = actor.getMainArm() == HumanoidArm.LEFT ? HandSide.LEFT : HandSide.RIGHT;
        var bound = TechniqueBinder.bind(observed.get().body(), definition.get(), Hand.MAIN_HAND, side);
        return bound.hasBinding()
                ? TechniqueTempo.multiplier(observed.get().body(), bound.getBinding().getSlotsList())
                : TechniqueTempo.UNHINDERED;
    }

    /** 这具身体此刻比划这一式播什么；式没有自己的剪辑、动作库里没有这一段、身体眼下使不出这一式，都为空。 */
    static Optional<Clip> clip(Mob actor, String formId) {
        var service = TechniqueFabric.service();
        var definition = service.registry().findLatest(formId);
        var observed = service.observe(actor.getUUID());
        if (definition.isEmpty() || observed.isEmpty()) {
            return Optional.empty();
        }
        var presentation = own(definition.get());
        if (presentation.isEmpty()) {
            return Optional.empty();
        }
        var direction = new HumanTechniqueAnimations.Direction(actor.getYRot(), 0, 0);
        String animation = HumanTechniqueAnimations.resolve(presentation.get().getId(), direction, CastHand.MAIN);
        if (!MobAnimationServer.hasAnimation(animation)) {
            return Optional.empty();
        }
        HandSide side = actor.getMainArm() == HumanoidArm.LEFT ? HandSide.LEFT : HandSide.RIGHT;
        var bound = TechniqueBinder.bind(observed.get().body(), definition.get(), Hand.MAIN_HAND, side);
        if (!bound.hasBinding()) {
            return Optional.empty();
        }
        double tempo = TechniqueTempo.multiplier(observed.get().body(), bound.getBinding().getSlotsList());
        var playback = HumanTechniqueAnimations.playback(actor.level().getGameTime(),
                presentation.get().getStartMillis(), 0 /* latenessMillis */, tempo);
        return Optional.of(new Clip(animation, playback.startTick(), playback.rate()));
    }

    /**
     * 他在岗位上、不在场次里时每秒问一次：有人在近处、离上一回够久、他新近有学成或升级的式，就比划一遍。
     * 比划了返回真。
     */
    static boolean show(Mob actor, String character) {
        long now = actor.level().getGameTime();
        Long last = LAST.get(actor.getUUID());
        if (last != null && now - last < EVERY) {
            return false;
        }
        boolean watched = actor.level().players().stream()
                .anyMatch(player -> !player.isSpectator() && player.distanceTo(actor) <= RANGE);
        if (!watched) {
            return false;
        }
        var clip = form(actor.level().getServer(), character).flatMap(form -> clip(actor, form));
        if (clip.isEmpty()) {
            return false;
        }
        MobAnimationServer.playFrom(actor, clip.get().animation(), clip.get().startTick(), clip.get().rate());
        LAST.put(actor.getUUID(), now);
        return true;
    }
}
