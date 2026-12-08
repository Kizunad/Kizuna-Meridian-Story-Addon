package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * 一口村钟和钟边暂聚的三位当事人。三人由村钟坐标定出固定身份，同村的玩家见到的是同一组人，各人进度各记各的。
 * 擂台沿用村外擂台的场地登记，约战时就近借一座，散场归还。
 */
record WuxiaVillage(BlockPos bell) {
    private static final int STANDOFF = 3;
    private static final List<Integer> RING_DISTANCES = List.of(12, 18, 24, 32);
    private static final String SITE_TAG = "meridian_story.wuxia.";
    private static final String SEPARATOR = ".";

    /** 钟边的一位当事人：属于哪口钟、是谁。 */
    record Seat(WuxiaVillage village, Contact contact) { }

    static Direction side(Contact contact) {
        return switch (contact) {
            case FIGHTER -> Direction.NORTH;
            case WITNESS -> Direction.EAST;
            case CLERK -> Direction.SOUTH;
        };
    }

    boolean present(ServerLevel level) {
        // 论剑观武台里那口钟只是摆设，不是村钟。
        return level.dimension() == Level.OVERWORLD && level.isLoaded(bell) && level.isVillage(bell)
                && level.getBlockState(bell).is(Blocks.BELL) && !LeitaiSites.get(level).covers(bell);
    }

    /** 钟边被打死的人（身份 → 钟）：钟边 FALLEN_RADIUS 内都没人了才重新到场，免得原地再生、杀了刷钱。 */
    private static final Map<UUID, BlockPos> fallen = new HashMap<>();
    private static final int FALLEN_RADIUS = 48;
    private static final int FALLEN_CHECK = 20;

    static void register() {
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (entity instanceof Mob actor && seat(actor).isPresent()) {
                StoryLoot.strip(actor);
            }
            return true;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof Mob actor) {
                seat(actor).ifPresent(at -> {
                    fallen.put(actor.getUUID(), at.village().bell());
                    StoryNotables.slain(actor, at.contact().key, source);
                });
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % FALLEN_CHECK == 0) {
                var players = server.overworld().players();
                fallen.values().removeIf(bell -> players.stream()
                        .noneMatch(player -> player.blockPosition().closerThan(bell, FALLEN_RADIUS)));
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> fallen.clear());
    }

    static boolean fallen(UUID identity) {
        return fallen.containsKey(identity);
    }

    UUID identity(Contact contact) {
        String key = SITE_TAG + bell.asLong() + SEPARATOR + contact.key;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    Optional<Mob> actor(ServerLevel level, Contact contact) {
        if (level.getEntity(identity(contact)) instanceof Mob mob && mob.isAlive()) {
            return Optional.of(mob);
        }
        return Optional.empty();
    }

    /** 当事人平时站在钟的哪一侧；散场后也回到这里。 */
    Optional<BlockPos> post(ServerLevel level, Contact contact) {
        return FateSites.feet(level, bell.relative(side(contact), STANDOFF));
    }

    /** 补齐不在场的当事人；去了清江渡的人不在钟边补；有一位找不到落脚处就算没站齐。 */
    boolean assemble(ServerLevel level, Predicate<UUID> away) {
        for (Contact contact : Contact.values()) {
            if (away.test(identity(contact)) || fallen.containsKey(identity(contact))) {
                continue;
            }
            var present = actor(level, contact);
            if (present.isPresent()) {
                // 旧档里已经站着的人也补上专属皮肤和账本里的成长。
                StorySkins.dress(present.get(), contact.key);
                StoryNotables.embody(present.get(), contact.key);
                continue;
            }
            if (post(level, contact).flatMap(feet -> appear(level, contact, feet)).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 让这位当事人在 feet 现身：还在场就走过去（两处都已载入），已经离场就以同一身份重新到场，身体还是那一副。
     * 刚离场的那一个还没清走时先不现身，下一刻再试。
     */
    Optional<Mob> appear(ServerLevel level, Contact contact, BlockPos feet) {
        if (fallen.containsKey(identity(contact))) {
            return Optional.empty();
        }
        var present = level.getEntity(identity(contact));
        if (present instanceof Mob mob && mob.isAlive() && !mob.isRemoved()) {
            WuxiaBout.place(mob, feet);
            // 旧档里已经站着的人也补上专属皮肤和账本里的成长。
            StorySkins.dress(mob, contact.key);
            StoryNotables.embody(mob, contact.key);
            return Optional.of(mob);
        }
        if (present != null) {
            return Optional.empty();
        }
        var name = Component.translatable(WuxiaRoad.PREFIX + "name." + contact.key);
        var arrived = HumanoidVisitors.arrive(level, feet, identity(contact), name);
        arrived.ifPresent(mob -> {
            mob.addTag(SITE_TAG + bell.asLong() + SEPARATOR + contact.key);
            StorySkins.dress(mob, contact.key);
            StoryNotables.embody(mob, contact.key);
        });
        return arrived.map(mob -> mob);
    }

    /** 离开钟边：去清江渡前先从钟边走开，别处的人在这期间见不到她。 */
    void leave(ServerLevel level, Contact contact) {
        HumanoidVisitors.depart(level, identity(contact));
    }

    static Optional<Seat> seat(Mob actor) {
        return actor.entityTags().stream().filter(tag -> tag.startsWith(SITE_TAG)).findFirst().flatMap(tag -> {
            String rest = tag.substring(SITE_TAG.length());
            int split = rest.indexOf(SEPARATOR);
            if (split < 0) {
                return Optional.empty();
            }
            var village = new WuxiaVillage(BlockPos.of(Long.parseLong(rest.substring(0, split))));
            String key = rest.substring(split + 1);
            return Arrays.stream(Contact.values()).filter(contact -> contact.key.equals(key)).findFirst()
                    .filter(contact -> village.identity(contact).equals(actor.getUUID()))
                    .map(contact -> new Seat(village, contact));
        });
    }

    /**
     * 借一座擂台：村旁有论剑观武台、台上没人就上石台；否则钟边已有空擂就用，没有就沿四个方向由近及远找平地新搭。
     */
    Optional<BlockPos> ring(ServerLevel level, String owner) {
        var venues = RoadVenue.get(level);
        var arena = LeitaiSites.get(level).stageOfVillage(bell).map(LeitaiStage::center)
                .filter(center -> venues.place(level, center, VillageRing.KIND, owner));
        if (arena.isPresent()) {
            return arena;
        }
        var known = venues.nearbyRing(bell);
        if (known.isPresent()) {
            return known.filter(center -> venues.place(level, center, VillageRing.KIND, owner));
        }
        for (int distance : RING_DISTANCES) {
            for (var side : Direction.Plane.HORIZONTAL) {
                var probe = bell.relative(side, distance);
                if (!level.isLoaded(probe)) {
                    continue;
                }
                var center = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, probe);
                var nearby = venues.nearbyRing(center);
                if (nearby.isPresent()) {
                    return nearby.filter(pos -> venues.place(level, pos, VillageRing.KIND, owner));
                }
                if (venues.place(level, center, VillageRing.KIND, owner)) {
                    return Optional.of(center);
                }
            }
        }
        return Optional.empty();
    }
}
