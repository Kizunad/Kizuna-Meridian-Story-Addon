package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Mob;

/**
 * 剧情人物从远处走到站位以后才做的事（摆姿势、开口报选项）：人不在玩家眼前凭空出现（用户 12-15），
 * 请来的时候他可能还在路上（{@link HumanoidVisitors#enter}），到了这里再接着演。
 *
 * <p>只在内存里：服务器重开时还在路上的人按走来的规矩撤走，剧情照「人不在」处理。服务端主线程读写。</p>
 */
final class StoryEntrances {
    private static final int STEP = 5;
    private static final List<Pending> PENDING = new ArrayList<>();

    private record Pending(Mob mob, Consumer<Mob> then) { }

    private StoryEntrances() { }

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % STEP != 0 || PENDING.isEmpty()) {
                return;
            }
            for (var pending : List.copyOf(PENDING)) {
                var mob = pending.mob();
                if (mob.isRemoved() || !mob.isAlive() || HumanoidVisitors.withdrawing(mob)) {
                    PENDING.remove(pending);
                } else if (HumanoidVisitors.ready(mob)) {
                    PENDING.remove(pending);
                    pending.then().accept(mob);
                }
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> PENDING.clear());
        // 人还在走过来时右键他：不开任何一场的对话、买卖、菜单（各场自己的右键都在这之后注册），
        // 只提示一句他还在路上；他照走，到了站位由各场 whenReady 接着演。挨打照常反应（不拦左键）。
        UseEntityCallback.EVENT.register((user, level, hand, target, hit) -> {
            if (level.isClientSide() || !(target instanceof Mob mob) || HumanoidVisitors.ready(mob)
                    || HumanoidVisitors.withdrawing(mob) || !mob.isAlive()) {
                return InteractionResult.PASS;
            }
            if (user instanceof ServerPlayer player) {
                player.sendOverlayMessage(Component.translatable(ON_THE_WAY, mob.getDisplayName()));
            }
            return InteractionResult.SUCCESS;
        });
    }

    static final String ON_THE_WAY = "story.meridian_story.entrance.on_the_way";

    /** 人已经到了就当场做；还在路上就等他到了再做，走不到（撤走、死了）就不做。 */
    static void whenReady(Mob mob, Consumer<Mob> then) {
        if (HumanoidVisitors.ready(mob)) {
            then.accept(mob);
        } else {
            PENDING.add(new Pending(mob, then));
        }
    }
}
