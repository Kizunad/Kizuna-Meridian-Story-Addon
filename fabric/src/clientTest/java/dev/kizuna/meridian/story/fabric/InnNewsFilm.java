package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * 客栈后事的两段短片，都留着聊天栏（话就在那儿）：-PstoryInnFilm=asked 柴房里的人问你是听见了还是路过，答实话，他静一阵再走；
 * -PstoryInnFilm=shut 店关了，走到门口拍门没人应。每刻在服务端走一步，截图由 {@link RoadInnClientTest} 管。
 */
final class InnNewsFilm {
    static final String ASKED = "asked";
    static final String SHUT = "shut";
    /** 都按游戏刻算（一张截图要好几刻）：搭话前先看他捆着坐这么久；问完等这么久再答；答完再拍这么久，盖过静的那一阵和走出门。 */
    private static final int BOUND = 60;
    private static final int THINK = 100;
    private static final int AFTER = 420;
    /** 这段没有活物，按帧算，合成时一帧当一刻：从门外这么远走过来、一帧走多少格、拍了门再停几帧（聊天十秒就淡掉，不能久）。 */
    private static final double FROM = 9;
    private static final double PACE = 0.13;
    private static final int LINGER = 25;
    /** 正式逻辑到门口这么久还没拍门，就替它走一步。 */
    private static final int KNOCK_WAIT = 15;
    private static final int SETTLE = 100;
    private static final int NOON = 6000;
    private static final int NIGHT_VISION = 20 * 60;
    private static final int BAD = 99;

    private enum Step { TELL, WAIT_NEWS, OPEN, READY, PLAY, DONE }

    private final InnScene scene;
    private final String what;
    private Step step = Step.TELL;
    private int clock;
    private boolean knocked;
    private int since;
    private long rolledAt;
    private boolean asked;
    private boolean answered;
    /** 镜头站哪、看哪：每刻都按这个摆，挨不着碰撞和惯性。 */
    private Vec3 feet = Vec3.ZERO;
    private Vec3 target = Vec3.ZERO;

    InnNewsFilm(InnScene scene, String what) {
        this.scene = scene;
        this.what = what;
    }

    boolean rolling() {
        return step == Step.PLAY;
    }

    boolean done() {
        return step == Step.DONE;
    }

    Vec3 feet() {
        return feet;
    }

    Vec3 target() {
        return target;
    }

    /** 客户端收到了拍门那句。 */
    void knocked() {
        knocked = true;
    }

    void tick(ServerPlayer player) {
        clock++;
        switch (step) {
            case TELL -> tell(player);
            case WAIT_NEWS -> {
                var look = InnTimeline.look(player.level(), scene.site);
                if (look == (what.equals(ASKED) ? InnTimeline.Look.TAKEN : InnTimeline.Look.SHUT)) {
                    next(what.equals(ASKED) ? Step.OPEN : Step.READY);
                }
            }
            case OPEN -> open(player);
            case READY -> ready(player);
            case PLAY -> {
                if (what.equals(ASKED)) {
                    ask();
                } else {
                    knock(player);
                }
            }
            default -> { }
        }
    }

    private void next(Step to) {
        step = to;
        clock = 0;
    }

    /** 头一回的结局直接记上：夜里溜了没声张，或者把店家打跑了。然后走出去收场。 */
    private void tell(ServerPlayer player) {
        var c = scene.current();
        InnTimeline.record(player, c, what.equals(ASKED) ? InnTimeline.SLIPPED : InnTimeline.ROUTED);
        scene.move(scene.site.at(RoadInns.ENTRANCE_STEP).south(4));
        scene.tick();
        if (scene.view().progress().getRoadside().hasCurrent()) {
            throw new IllegalStateException("走出前厅没有收场");
        }
        for (var id : List.of(c.getActor(), c.getCastOrThrow(BlackInn.TRAVELER), c.getCastOrThrow(BlackInn.GUEST))) {
            scene.actor(id).ifPresent(Entity::discard);
        }
        if (what.equals(ASKED)) {
            command(player, "meridian debug timeline advance 4");
        }
        next(Step.WAIT_NEWS);
    }

    private void open(ServerPlayer player) {
        scene.move(scene.site.at(RoadInns.SEAT));
        if (scene.loaded() && (scene.view().progress().getRoadside().hasCurrent() || scene.meet())) {
            next(Step.READY);
        }
    }

    private void ready(ServerPlayer player) {
        if (what.equals(SHUT)) {
            command(player, "time set " + NOON);
            approach(0);
            if (clock > SETTLE) {
                next(Step.PLAY);
            }
            return;
        }
        var c = scene.current();
        if (c.getStage().equals(BlackInn.CAPTIVE)) {
            if (clock > SETTLE) {
                next(Step.PLAY);
            }
            return;
        }
        var traveler = scene.actor(c.getCastOrThrow(BlackInn.TRAVELER)).filter(HumanoidVisitors::ready);
        if (scene.actor(c.getActor()).filter(HumanoidVisitors::ready).isEmpty() || traveler.isEmpty()) {
            return;
        }
        // 坏签：里头真陷着人，掀桌也一定是放人那一支。
        scene.roll(BAD);
        scene.attack(scene.keeper());
        if (!scene.current().getStage().equals(BlackInn.CAPTIVE)) {
            throw new IllegalStateException("掀桌后没进放人那一支：" + scene.current().getStage());
        }
        command(player, "time set " + NOON);
        player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, NIGHT_VISION, 0, false /* ambient */,
                false /* visible */));
        // 柴房东南角：人和门都在画面里，又不挡他的路（和松绑那段同一个机位）。
        var door = Vec3.atBottomCenterOf(scene.site.at(RoadInns.SHED_DOOR));
        var captive = Vec3.atBottomCenterOf(scene.site.at(RoadInns.CAPTIVE));
        feet = captive.add(1.8, 0, 2.2);
        target = captive.lerp(door, 0.45).add(0, 0.7, 0);
        clock = 0;
    }

    private void ask() {
        long now = scene.player.level().getGameTime();
        if (rolledAt == 0) {
            rolledAt = now;
        }
        long at = now - rolledAt;
        if (!asked && at >= BOUND) {
            asked = true;
            scene.talk(scene.actor(scene.current().getCastOrThrow(BlackInn.TRAVELER)).orElseThrow());
        } else if (asked && !answered && at >= BOUND + THINK) {
            answered = true;
            if (!scene.choose(BlackInn.KNEW)) {
                throw new IllegalStateException("说实话没受理");
            }
        } else if (answered) {
            scene.tick();
        }
        if (at > BOUND + THINK + AFTER) {
            if (InnTimeline.look(scene.player.level(), scene.site) != InnTimeline.Look.SHUT) {
                throw new IllegalStateException("放了人店没关");
            }
            next(Step.DONE);
        }
    }

    private void knock(ServerPlayer player) {
        int walk = (int) Math.ceil((FROM - 1) / PACE);
        approach(Math.min(clock, walk) * PACE);
        if (clock < walk) {
            return;
        }
        if (knocked) {
            if (++since > LINGER) {
                next(Step.DONE);
            }
        } else if (clock == walk + KNOCK_WAIT) {
            scene.events.inn.approach(player, scene.view());
        } else if (clock > walk + KNOCK_WAIT * 2) {
            throw new IllegalStateException("到了门口没有拍门");
        }
    }

    /** 沿门前正对着走，眼睛看着门。 */
    private void approach(double walked) {
        var step = Vec3.atBottomCenterOf(scene.site.at(RoadInns.ENTRANCE_STEP));
        var door = Vec3.atBottomCenterOf(scene.site.at(RoadInns.FRONT_DOOR));
        feet = step.add(0, 0, FROM - walked);
        target = door.add(0, 1.4, 0);
    }

    private static void command(ServerPlayer player, String line) {
        var server = player.level().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), line);
    }
}
