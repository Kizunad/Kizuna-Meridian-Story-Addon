package dev.kizuna.meridian.story.fabric;

import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import dev.kizuna.playeranimation.mobs.MobClipIndex;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * 当面做给一个人看的手势，和当面交出兵器：手势先播，到松手那一刻兵器才离手，整段播完才配上别的兵器。
 * 手势由这里直接起播，不走实体标签：PA-Mobs 的标签只认村民、灾厄村民这些原版人形，费听潮那种玩家体型的剑客不认，
 * 刚挨过打的人排着的手势还会作废；直接起播也才知道从哪一刻数起。
 * 这些剪辑停在末帧、自己不会结束，所以都由这里收：播完收；挨了打、看的人走远或不在了、宿主叫停，当场收，
 * 该交的当场交完，不丢东西。
 */
final class StoryHandover {
    private static final String CLIP = "gesture_";
    /** 地上那一把先放这么久才捡得起来，看得清是他放下的。 */
    private static final int LIE = 20;
    private static final double AHEAD = 0.9;
    /** 看的人比起手时又走远这么多，就不做给他看了。 */
    private static final double LEAVE = 8;

    /** 正在做的一段。 */
    private static final class Act {
        private final Mob actor;
        private final UUID viewer;
        private final ServerLevel level;
        private final String clip;
        private final long began;
        private final long until;
        private final double leash;
        private long at;
        /** 松手时调一次；只是手势、不交东西的为空，交过了也为空。 */
        private Consumer<Optional<ServerPlayer>> release;
        /** 整段收了以后重新配兵器；只是手势的为空。 */
        private Runnable rearm;
        private boolean struck;

        private Act(Mob actor, ServerPlayer viewer, String clip, int ticks) {
            this.actor = actor;
            this.viewer = viewer.getUUID();
            this.level = viewer.level();
            this.clip = clip;
            began = level.getGameTime();
            until = began + ticks;
            leash = actor.distanceTo(viewer) + LEAVE;
        }

        private boolean broken() {
            var player = level.getServer().getPlayerList().getPlayer(viewer);
            return struck || actor.isRemoved() || !actor.isAlive() || player == null || !player.isAlive()
                    || player.level() != level || player.distanceTo(actor) > leash;
        }
    }

    /** 做手势的人 → 他正在做的那一段；一人同时只做一段。 */
    private static final Map<UUID, Act> ACTS = new HashMap<>();

    private StoryHandover() { }

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> List.copyOf(ACTS.values()).forEach(StoryHandover::step));
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            var act = ACTS.get(entity.getUUID());
            // 让他认输的那一下和起手在同一刻，不算打断。
            if (act != null && source.getEntity() != null && act.level.getGameTime() > act.began) {
                act.struck = true;
            }
        });
        // 这两个时机都在存人、存区块之前。
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> List.copyOf(ACTS.values()).stream()
                .filter(act -> act.viewer.equals(handler.player.getUUID())).forEach(StoryHandover::end));
        ServerLifecycleEvents.SERVER_STOPPING.register(server ->
                List.copyOf(ACTS.values()).forEach(StoryHandover::end));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> ACTS.clear());
    }

    /** 做一段 {@code gesture_<名>}（玩家骨架版）给 viewer 看，做完自己收；剪辑还没进 PA 的索引就不播。 */
    static void play(Mob actor, String gesture, ServerPlayer viewer) {
        start(actor, gesture, viewer, 0);
    }

    private static Act start(Mob actor, String gesture, ServerPlayer viewer, int least) {
        cut(actor);
        String clip = CLIP + gesture;
        var act = new Act(actor, viewer, clip, Math.max(least, MobClipIndex.ticks(clip).orElse(0)));
        ACTS.put(actor.getUUID(), act);
        if (MobAnimationServer.hasAnimation(clip)) {
            MobAnimationServer.play(actor, clip);
        }
        return act;
    }

    /** 不做了：掐断他正在做的那一段，还没交的当场交完。 */
    static void cut(Mob actor) {
        var act = ACTS.get(actor.getUUID());
        if (act != null) {
            end(act);
        }
    }

    /** 同上，只掐做给 viewer 看的。 */
    static void cut(Mob actor, ServerPlayer viewer) {
        var act = ACTS.get(actor.getUUID());
        if (act != null && act.viewer.equals(viewer.getUUID())) {
            end(act);
        }
    }

    /**
     * 转向他，播手势，过 ticks 刻松手：手空出来，release 只调一次，对方在场就给他本人，死了或不在为空。
     * 剪辑松手以后是按空手做的，整段收了才调 rearm 配上别的兵器。该谁得的账由调用方在这之前记好。
     */
    static void begin(Mob giver, ServerPlayer taker, String gesture, int ticks,
                      Consumer<Optional<ServerPlayer>> release, Runnable rearm) {
        StoryPoses.face(giver, taker.position());
        var act = start(giver, gesture, taker, ticks);
        act.at = act.began + ticks;
        act.release = release;
        act.rearm = rearm;
    }

    /** 他正在交兵器：手里拿什么归这里管。 */
    static boolean busy(Mob giver) {
        var act = ACTS.get(giver.getUUID());
        return act != null && act.rearm != null;
    }

    private static void step(Act act) {
        long now = act.level.getGameTime();
        if (now >= act.until || act.broken()) {
            end(act);
        } else if (act.release != null && now >= act.at) {
            release(act);
        }
    }

    private static void end(Act act) {
        // 先摘掉再收：配兵器的时候问 busy 已经是假。
        if (!ACTS.remove(act.actor.getUUID(), act)) {
            return;
        }
        if (act.release != null) {
            release(act);
        }
        if (act.rearm != null) {
            act.rearm.run();
        }
        if (!act.actor.isRemoved() && MobAnimationServer.hasAnimation(act.clip)) {
            MobAnimationServer.stop(act.actor, act.clip);
        }
    }

    private static void release(Act act) {
        var release = act.release;
        act.release = null;
        act.actor.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        release.accept(Optional.ofNullable(act.level.getServer().getPlayerList().getPlayer(act.viewer))
                .filter(ServerPlayer::isAlive));
    }

    /**
     * 断了手也不脱手的一把，只给人物拿着，不给玩家。治伤附属让断手的人掉下兵器（缴械），认的是兵器组件，掉落率 0 也照掉；
     * 去掉组件，这一把就留在手里。
     */
    static ItemStack tied(ItemStack weapon) {
        weapon.remove(DataComponents.WEAPON);
        return weapon;
    }

    /** 他自己的兵器，搁在身前地上等他捡回去：谁都捡不走。宿主在配兵器时收掉；万一没收成，放久了自己没。 */
    static ItemEntity rest(ServerLevel level, Mob giver, ItemStack stack) {
        var rested = drop(level, giver, stack);
        rested.setNeverPickUp();
        return rested;
    }

    /** 放在他身前的地上，只有 owner 捡得起来；不会消失，也不怕火和爆炸。 */
    static ItemEntity lay(ServerLevel level, Mob giver, ItemStack stack, UUID owner) {
        var laid = drop(level, giver, stack);
        laid.setTarget(owner);
        laid.setPickUpDelay(LIE);
        laid.setUnlimitedLifetime();
        return laid;
    }

    private static ItemEntity drop(ServerLevel level, Mob giver, ItemStack stack) {
        var ahead = giver.position().add(Vec3.directionFromRotation(0, giver.getYRot()).scale(AHEAD));
        var feet = BlockPos.containing(ahead);
        var spot = level.getBlockState(feet).getCollisionShape(level, feet).isEmpty() ? ahead : giver.position();
        var dropped = new ItemEntity(level, spot.x, spot.y, spot.z, stack, 0, 0, 0);
        dropped.setInvulnerable(true);
        level.addFreshEntity(dropped);
        return dropped;
    }
}
