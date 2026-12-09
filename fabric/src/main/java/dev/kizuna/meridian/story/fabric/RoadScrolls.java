package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.server.TechniqueService;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

/**
 * 拦路的散兵身上带着袖手拳上卷（用户 12-04 勾定，走查 4M）：平常出身和孤星开局不白给功法，上卷除了在拳师那里买，
 * 还能从路上拦你的人身上夺来。孤星线路上的两拨掠夺者（拦路散兵、批命后路上的散兵）到场后学会这一卷、拿它打你；
 * 打死他就在他倒下的地方掉一卷。你已经会了就不掉，免得刷卷。路边倒下的修士怀里本来就可能是这一卷（见
 * {@link FallenCultivator}），平常出身另有拳师那里买（Villager-Fist 的交易）。
 */
final class RoadScrolls {
    static final String VOLUME = "meridian_villager:outer";
    static final Identifier SCROLL = Identifier.parse("meridian_villager:outer_scroll");
    static final Set<String> PARTIES = Set.of(LoneStarRoad.SCOUT, FateRoad.STRAY);
    private static final int SETTLE = 20;
    private static final int GIVE_UP = 200;
    static final String BLOCK = "road_scout_block";
    static final String KNUCKLE = "baleful_stray_knuckle";
    /** 到了场的拦路头目 → 他拦的那个玩家。来犯在头目倒下的同一刻就结算、清掉那一场，所以自己记着。 */
    private final Map<UUID, UUID> leaders = new HashMap<>();
    private final Set<UUID> armed = new HashSet<>();

    void register() {
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            armed.remove(entity.getUUID());
            UUID owner = leaders.remove(entity.getUUID());
            if (owner != null && entity.level() instanceof ServerLevel level
                    && level.getServer().getPlayerList().getPlayer(owner) instanceof ServerPlayer player) {
                fell(player, entity, level);
            }
        });
        // 头目没被打死就走了（逃掉、收场）：不再记着。
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
            if (entity.isRemoved() && entity.getRemovalReason() != Entity.RemovalReason.KILLED) {
                leaders.remove(entity.getUUID());
                armed.remove(entity.getUUID());
            }
        });
    }

    /** 每刻：自己这一场拦路的头目到了场，就让他会这一卷。 */
    void tick(ServerPlayer owner, StoryStore.View view) {
        var leader = leader(owner, view);
        if (leader != null && leaders.put(leader.getUUID(), owner.getUUID()) == null) {
            // 到场头一刻：拦路散兵横跨一步拦住你，路上的散兵磕一磕拳头（12-04 动作表，剪辑由 opus-npc-acts 做）。
            StoryPoses.gesture(leader, view.crisis().getPending().getParty().equals(LoneStarRoad.SCOUT) ? BLOCK : KNUCKLE);
        }
        // 到场头一秒宿主可能还没接上，满一秒再教；教会了就不再试。
        if (leader == null || leader.tickCount < SETTLE || armed.contains(leader.getUUID())) {
            return;
        }
        if (knows(leader.getUUID())) {
            armed.add(leader.getUUID());
            return;
        }
        try {
            TechniqueFabric.service().learn(leader.getUUID(), VOLUME);
            armed.add(leader.getUUID());
        } catch (TechniqueService.NoHostException notHost) {
            // 宿主还没接上就下一秒再试；到场满一阵还不是宿主（例如别的附属换了物种）就算了：
            // 照样能掉卷，只是不会使。
            if (leader.tickCount >= GIVE_UP) {
                armed.add(leader.getUUID());
            }
        }
    }

    private static void fell(ServerPlayer owner, LivingEntity leader, ServerLevel level) {
        // 你已经会了就不掉。
        if (knows(owner.getUUID())) {
            return;
        }
        var scroll = new ItemEntity(level, leader.getX(), leader.getY(), leader.getZ(),
                new ItemStack(BuiltInRegistries.ITEM.getValue(SCROLL)));
        scroll.setDefaultPickUpDelay();
        level.addFreshEntity(scroll);
    }

    private static LivingEntity leader(ServerPlayer owner, StoryStore.View view) {
        var pending = view.crisis().getPending();
        if (!PARTIES.contains(pending.getParty()) || !pending.getArrived() || pending.getLeader().isEmpty()) {
            return null;
        }
        if (owner.level().getEntity(UUID.fromString(pending.getLeader())) instanceof LivingEntity leader
                && leader.isAlive()) {
            return leader;
        }
        return null;
    }

    /** 会这一卷：已学的式覆盖这卷的全部式。 */
    static boolean knows(UUID entity) {
        var service = TechniqueFabric.service();
        var volume = service.registry().findVolume(VOLUME);
        if (volume.isEmpty()) {
            return false;
        }
        var known = service.known(entity).stream().map(entry -> entry.technique().getId())
                .collect(Collectors.toSet());
        return volume.get().getTechniquesList().stream().allMatch(form -> known.contains(form.getId()));
    }
}
