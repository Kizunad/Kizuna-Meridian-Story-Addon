package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
        return level.dimension() == Level.OVERWORLD && level.isLoaded(bell) && level.isVillage(bell)
                && level.getBlockState(bell).is(Blocks.BELL);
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

    /** 补齐不在场的当事人；有一位找不到落脚处就算没站齐。 */
    boolean assemble(ServerLevel level) {
        for (Contact contact : Contact.values()) {
            if (actor(level, contact).isPresent()) {
                continue;
            }
            var name = Component.translatable(WuxiaRoad.PREFIX + "name." + contact.key);
            var arrived = post(level, contact).flatMap(feet ->
                    HumanoidVisitors.arrive(level, feet, identity(contact), name));
            if (arrived.isEmpty()) {
                return false;
            }
            arrived.get().addTag(SITE_TAG + bell.asLong() + SEPARATOR + contact.key);
        }
        return true;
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

    /** 借村外一座擂台：钟边已有空擂就用，没有就沿四个方向由近及远找平地新搭。 */
    Optional<BlockPos> ring(ServerLevel level, String owner) {
        var venues = RoadVenue.get(level);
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
