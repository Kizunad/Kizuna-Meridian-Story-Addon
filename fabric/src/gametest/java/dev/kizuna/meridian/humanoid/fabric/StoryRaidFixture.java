package dev.kizuna.meridian.humanoid.fabric;

import dev.kizuna.meridian.humanoid.protocol.pb.CrisisMessages.Pending;
import dev.kizuna.meridian.humanoid.server.CrisisRules;
import dev.kizuna.meridian.humanoid.server.HumanoidSpecies;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

/** 跳过随机地形与征兆等待，保留正式头目死亡、逃局、在线时钟与身体写回。 */
public final class StoryRaidFixture {
    private static final double WITNESS_HEAT = 4;
    private StoryRaidFixture() { }

    /** 照来犯真人那样生成一名游炁掠夺者（出生即认领身体、成为功法宿主），停住 AI 留在原地。 */
    public static Mob raider(GameTestHelper test, int x, int y, int z) {
        var position = Vec3.atBottomCenterOf(test.absolutePos(new BlockPos(x, y, z)));
        var selection = new HumanoidSpawns.Selection(HumanoidSpecies.PILLAGER, HumanoidTier.WANDERING_QI);
        Mob mob = HumanoidSpawns.spawn(test.getLevel(), selection, position,
                EntitySpawnReason.COMMAND);
        mob.setNoAi(true /* noAi */);
        return mob;
    }

    public static void arrive(ServerPlayer player, Mob leader, String feud) {
        arrive(player, leader, feud, "meridian_story:road_scout");
    }

    public static void arrive(ServerPlayer player, Mob leader, String feud, String party) {
        var pending = Pending.newBuilder()
                .setParty(party)
                .setFeud(feud)
                .setArrived(true /* arrived */)
                .setLeader(leader.getStringUUID())
                .addRaiders(leader.getStringUUID())
                .setLeaderSpecies("minecraft:pillager")
                .setLeaderTier("wandering_qi")
                .build();
        CrisisFabric.engine().update(player, record -> record.toBuilder().setPending(pending).build());
        CrisisRaiders.track(player.getUUID(), List.of(leader.getUUID()));
    }

    public static boolean watching(ServerPlayer player, String chapter, String feud) {
        return CrisisEncounters.current(player)
                .filter(record -> record.getFeudsList().stream()
                        .anyMatch(entry -> entry.getKey().equals(feud) && entry.getStarted()))
                .filter(record -> record.getWatchesMap().keySet().stream()
                        .anyMatch(key -> key.contains("|" + chapter + "|")))
                .isPresent();
    }

    public static void oldOrigin(ServerPlayer player) {
        CrisisFabric.engine().update(player, record -> record.toBuilder().clearWatches().clearFeuds().build());
    }

    public static void due(ServerPlayer player) {
        CrisisFabric.engine().update(player, record -> record.toBuilder()
                .setOnlineTicks(record.getFeuds(0).getDueAt())
                .build());
    }

    public static void nextOmen(ServerPlayer player) {
        CrisisFabric.engine().update(player, record -> {
            var pending = record.getPending();
            if (!record.hasPending() || pending.getNoteGiven() || pending.getOmensGiven() >= pending.getOmenAtCount()) {
                return record;
            }
            long when = pending.getOmenAt(pending.getOmensGiven());
            return record.toBuilder().setOnlineTicks(Math.max(when, record.getOnlineTicks())).build();
        });
    }

    /** 排上一场通用招敌，还没来人：征兆在 after 以后半天、两天，已给过一次；来人在 after 以后三天。返回排下的那一场。 */
    public static Pending schedule(ServerPlayer player, long after) {
        var engine = CrisisFabric.engine();
        long now = CrisisEncounters.current(player).orElseThrow().getOnlineTicks();
        long from = now + after;
        var pending = Pending.newBuilder()
                .setParty(engine.rules().genericParty())
                .setScheduledAt(now)
                .addOmenAt(from + CrisisRules.DAY_TICKS / 2)
                .addOmenAt(from + 2 * CrisisRules.DAY_TICKS)
                .setOmensGiven(1)
                .setStrikeAt(from + 3 * CrisisRules.DAY_TICKS)
                .build();
        engine.update(player, record -> record.toBuilder().setPending(pending).build());
        return pending;
    }

    public static void roadClock(ServerPlayer player, long now) {
        // 只前拨在线钟，冷却、完整场次和玩家自己的签号均取原记录。
        CrisisFabric.engine().update(player, record -> record.toBuilder().setOnlineTicks(now).build());
    }

    public static void heatDue(ServerPlayer player) {
        var rules = CrisisFabric.engine().rules();
        CrisisFabric.engine().update(player, record -> record.toBuilder()
                .setOnlineTicks(rules.frequency().protectionDays() * CrisisRules.DAY_TICKS)
                .setTrueQi(true /* trueQi */)
                .setHeat(rules.heat().threshold())
                .build());
    }

    public static void fallToLeader(ServerPlayer player, Mob leader) {
        // 沿死前伤害接线给出实际在追这名玩家的生物。
        CrisisFabric.engine().endings().dying(player, player.damageSources().mobAttack(leader));
    }

    public static void passDay(ServerPlayer player) {
        CrisisFabric.engine().update(player, record -> record.toBuilder()
                .setOnlineTicks(record.getOnlineTicks() + CrisisRules.DAY_TICKS)
                .setHeat(WITNESS_HEAT)
                .build());
    }
}
