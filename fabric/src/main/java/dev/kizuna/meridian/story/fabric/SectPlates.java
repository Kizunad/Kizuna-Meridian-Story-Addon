package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.phys.Vec3;

/**
 * 关泊声替新弟子挂名牌：院里有人看着、他又闲着时，从岗位走进讲堂，站到墙前挂上，退一步看看，再走回来。
 * 半路被打断、走不到，就先回去，隔一阵再来；弟子走远了，名牌由 {@link SectQuarters} 趁没人看见时挂。
 */
final class SectPlates {
    private static final double PACE = 0.65;
    private static final double AT_WALL = 0.2;
    private static final double AT_POST = 0.8;
    /** 寻路走到那一格的边上就算到了，站位却贴着墙；这么近时不再寻路，径直走过去。 */
    private static final double CLOSE = 1.2;
    /** 一趟最多走这么久。 */
    private static final int PATIENCE = 30 * 20;
    private static final int REPATH = 10;
    /** guan_hang_plate：牌子挂上的那一刻，和整段的长度。 */
    static final int HUNG = 26;
    private static final int DONE = 70;
    /** 站得离名牌那一格的正中这么远；脚下有架子就退一步。 */
    private static final double[] STAND = {0.55, 1.0};
    private static final int RETRY = 60 * 20;

    /** 哪一块名牌等着挂，挂上时叫谁去写。 */
    interface Roster {
        Optional<SectQuarters.Due> waiting(ServerLevel level);

        void hangFor(ServerLevel level, UUID pupil);
    }

    private enum Step { GO, HANG, BACK }

    private Step step;
    private UUID pupil;
    private int ticks;
    private int retryAt;
    /** 手里正拿着名牌的人。 */
    private Mob holder;

    /** 他正离岗去挂名牌。 */
    boolean away() {
        return step != null;
    }

    void clear() {
        letGo();
        step = null;
        retryAt = 0;
    }

    /** 他闲着：有等着挂的名牌就动身。 */
    void offer(Mob master, Roster quarters) {
        int now = master.level().getServer().getTickCount();
        if (step == null && now >= retryAt && master.level() instanceof ServerLevel level
                && !HumanoidReactions.busy(master) && !StoryPoses.gesturing(master)) {
            quarters.waiting(level).filter(due -> stand(level, master, due).isPresent()).ifPresent(due -> {
                pupil = due.pupil();
                step(Step.GO);
                master.setNoAi(false /* noAi */);
            });
        }
    }

    void tick(Mob master, BlockPos post, Roster quarters) {
        if (step == null || !(master.level() instanceof ServerLevel level)) {
            return;
        }
        if (HumanoidReactions.busy(master)) {
            // 挨了打：交给挨打的反应，打完由岗位那边领他回去。
            stop(level);
            return;
        }
        ticks++;
        switch (step) {
            case GO -> {
                var due = quarters.waiting(level).filter(open -> open.pupil().equals(pupil));
                var stand = due.flatMap(open -> stand(level, master, open));
                if (stand.isEmpty() || ticks > PATIENCE) {
                    step(Step.BACK);
                } else if (walk(master, stand.get(), AT_WALL)) {
                    var at = stand.get();
                    StoryPoses.halt(master);
                    master.setPos(at.x, at.y, at.z);
                    StoryPoses.face(master, Vec3.atBottomCenterOf(due.get().at()));
                    StoryPoses.gesture(master, "guan_hang_plate");
                    holder = master;
                    SectProps.show(master, EquipmentSlot.MAINHAND, SectProps.plate());
                    step(Step.HANG);
                }
            }
            case HANG -> {
                if (ticks == HUNG) {
                    letGo();
                    quarters.hangFor(level, pupil);
                } else if (ticks >= DONE) {
                    step(Step.BACK);
                    master.setNoAi(false /* noAi */);
                }
            }
            case BACK -> {
                if (walk(master, Vec3.atBottomCenterOf(post), AT_POST) || ticks > PATIENCE) {
                    // 走不回去的，岗位那边照离岗太远处理。
                    StoryPoses.halt(master);
                    stop(level);
                }
            }
        }
    }

    private void letGo() {
        if (holder != null) {
            SectProps.clear(holder);
        }
        holder = null;
    }

    private void stop(ServerLevel level) {
        letGo();
        step = null;
        retryAt = level.getServer().getTickCount() + RETRY;
    }

    private void step(Step next) {
        step = next;
        ticks = 0;
    }

    /** 朝那一点走一步；到了为真。村民自己的念头先压住，免得半路拐走。 */
    private boolean walk(Mob master, Vec3 to, double within) {
        master.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        if (master.position().distanceTo(to) <= within) {
            return true;
        }
        if (master.position().distanceTo(to) <= CLOSE) {
            master.getNavigation().stop();
            master.getMoveControl().setWantedPosition(to.x, to.y, to.z, PACE);
            return false;
        }
        if (ticks % REPATH == 1 || master.getNavigation().isDone()) {
            // 直接 moveTo 坐标的，离那一格还差一格就算到；要走进那一格。
            var navigation = master.getNavigation();
            navigation.moveTo(navigation.createPath(BlockPos.containing(to), 0 /* accuracy */), PACE);
        }
        return false;
    }

    /** 墙前站得下的一处，面朝墙。 */
    private static Optional<Vec3> stand(ServerLevel level, Mob master, SectQuarters.Due due) {
        var floor = Vec3.atBottomCenterOf(due.at().below());
        for (double away : STAND) {
            var at = floor.add(due.facing().getStepX() * away, 0, due.facing().getStepZ() * away);
            if (level.noCollision(master, master.getBoundingBox().move(at.subtract(master.position())))) {
                return Optional.of(at);
            }
        }
        return Optional.empty();
    }
}
