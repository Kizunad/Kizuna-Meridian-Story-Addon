package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * 一口村钟和钟边暂聚的三位当事人。三人由村钟坐标定出固定身份，同村的玩家见到的是同一组人，各人进度各记各的。
 * 擂台沿用村外擂台的场地登记，约战时就近借一座，散场归还。
 */
record WuxiaVillage(BlockPos bell) {
    static final int STANDOFF = 3;
    private static final List<Integer> RING_DISTANCES = List.of(12, 18, 24, 32);
    private static final String SITE_TAG = "meridian_story.wuxia.";
    private static final String SEPARATOR = ".";

    /** 钟边的一位当事人：属于哪口钟、是谁。 */
    record Seat(WuxiaVillage village, Contact contact) { }

    /** 钟边几位挨打时互相照应的那一伙的记号。 */
    static String side(WuxiaVillage village) {
        return SITE_TAG + village.bell().asLong();
    }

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
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            fallen.clear();
            CALLED.clear();
            SENT.clear();
        });
    }

    static boolean fallen(UUID identity) {
        return fallen.containsKey(identity);
    }

    UUID identity(Contact contact) {
        String key = SITE_TAG + bell.asLong() + SEPARATOR + contact.key;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    Optional<Mob> actor(ServerLevel level, Contact contact) {
        // 已在撤走的（约下以后走开、送走时有人看着就背身走远）不再算在钟边。
        if (level.getEntity(identity(contact)) instanceof Mob mob && mob.isAlive() && !HumanoidVisitors.withdrawing(mob)) {
            return Optional.of(mob);
        }
        return Optional.empty();
    }

    /** 当事人平时站在钟的哪一侧；散场后也回到这里。 */
    Optional<BlockPos> post(ServerLevel level, Contact contact) {
        return FateSites.feet(level, bell.relative(side(contact), STANDOFF));
    }

    /** 敲钟叫人走到哪一步：都站到岗位了、还有人在来的路上、有一位的岗位找不到落脚处。 */
    enum Gathering { READY, COMING, NO_ROOM }

    /** 叫了人还没站齐的钟（钟 → 头一回叫的服务器刻）。 */
    private static final Map<BlockPos, Long> CALLED = new HashMap<>();
    /** 叫过走去站位的当事人（{@link #call}）：走完还没到就在原地开场，不再叫第二回。 */
    private static final java.util.Set<UUID> SENT = new java.util.HashSet<>();
    /**
     * 叫来的人在路上走了这么久（刻）还没到：人和岗位两头都没人看见时挪上岗位；有人看着就接着等他走，
     * 不当面挪（orch 12-16 20:14）。比走来的时限（TO_SPOT 1200）短：卡住的趁没人看时补上。
     */
    static final long GATHER_HOLD = 900;

    /**
     * 补齐不在场的当事人：钟边的人是敲钟叫来的，不在敲钟人眼前凭空出现（用户 12-15、orch 12-16）——
     * 岗位有人看着就从视线外（背后、屋后、远处）生成、走到岗位；没人看得见才当场站到位。去了清江渡的不在钟边补。
     * 在路上的人到了才算站齐；每刻再调一次推进，到 {@link #GATHER_HOLD} 还卡在路上的趁没人看时挪上岗位。
     */
    Gathering gather(ServerPlayer player, Predicate<UUID> away) {
        var level = player.level();
        long now = level.getServer().getTickCount();
        boolean overdue = now - CALLED.getOrDefault(bell, now) >= GATHER_HOLD;
        boolean coming = false;
        for (Contact contact : Contact.values()) {
            var identity = identity(contact);
            if (away.test(identity) || fallen.containsKey(identity)) {
                continue;
            }
            var post = post(level, contact);
            if (post.isEmpty()) {
                CALLED.remove(bell);
                return Gathering.NO_ROOM;
            }
            var present = actor(level, contact);
            if (present.isPresent()) {
                var walk = HumanoidApproaches.phase(identity);
                if (walk.isPresent() && walk.get() != HumanoidApproaches.Phase.ARRIVED) {
                    // 还在路上，或没走到正撤走：没到上限就等；到了上限、人和岗位两头都没人看见才挪上岗位，
                    // 有人看着就接着等他走（绝不当面挪，orch 12-16 20:14）。
                    if (!overdue || HumanoidVisitors.seen(level, present.get().blockPosition())
                            || HumanoidVisitors.seen(level, post.get())) {
                        coming = true;
                        continue;
                    }
                    HumanoidApproaches.release(identity);
                    HumanoidVisitors.restrain(present.get());
                    WuxiaBout.place(present.get(), post.get());
                } else if (walk.isPresent()) {
                    HumanoidApproaches.release(identity);
                }
                settle(present.get(), contact, post.get());
                continue;
            }
            if (level.getEntity(identity) != null) {
                // 刚离场的那一个还没清走：下一刻再叫。
                coming = true;
                continue;
            }
            // 没来的照旧从视线外走来；岗位一没人看着就当场站好。找不到地方就接着等，不当面站上去（orch 12-16 20:14）。
            Optional<? extends Mob> entered = HumanoidVisitors.enter(player, identity, name(contact), post.get());
            if (entered.isEmpty()) {
                coming = true;
                continue;
            }
            Mob mob = entered.get();
            mark(mob, contact);
            if (HumanoidApproaches.onTheWay(mob)) {
                coming = true;
                continue;
            }
            HumanoidApproaches.release(identity);
            settle(mob, contact, post.get());
        }
        if (coming) {
            CALLED.putIfAbsent(bell, now);
            return Gathering.COMING;
        }
        CALLED.remove(bell);
        return Gathering.READY;
    }

    /** 叫到别处的人走到哪儿算到了（格）。 */
    private static final double THERE = 2;

    /**
     * 把这位当事人叫到别处的 {@code feet}（清江渡的石阶、甲板）：不在玩家眼前凭空出现，也不当面瞬移——
     * 已经在场的，在那儿就算到；不在那儿时两头都没人看见才挪过去，否则等她（钟边离场的人走远消失后再叫）；
     * 不在场的照 {@link HumanoidVisitors#enter} 从视线外走来（找不到暗处就接着等，不当面站上去）。还没到时为空，发起方下一刻再叫。
     */
    Optional<Mob> call(ServerPlayer player, Contact contact, BlockPos feet) {
        var level = player.level();
        var identity = identity(contact);
        if (fallen.containsKey(identity)) {
            return Optional.empty();
        }
        var present = actor(level, contact);
        if (present.isPresent()) {
            var mob = present.get();
            var walk = HumanoidApproaches.phase(identity);
            if (walk.isPresent() && walk.get() != HumanoidApproaches.Phase.ARRIVED) {
                return Optional.empty();
            }
            HumanoidApproaches.release(identity);
            if (!feet.closerToCenterThan(mob.position(), THERE)) {
                if (HumanoidReactions.busy(mob)) {
                    // 正在走过去（或挨打在反应）：等他自己走到。
                    return Optional.empty();
                }
                if (!HumanoidVisitors.seen(level, mob.blockPosition()) && !HumanoidVisitors.seen(level, feet)) {
                    WuxiaBout.place(mob, feet);
                } else if (SENT.add(identity)) {
                    // 有人看着：走过去，不当面挪（回岗那套，有上限，走不到就地交还）。
                    settle(mob, contact, feet);
                    HumanoidReactions.walkHome(mob, feet);
                    return Optional.empty();
                }
                // 叫过一回、走完了还差几步（上限到了就地交还）：就在他站的地方开场，不许永远等。
            }
            SENT.remove(identity);
            mark(mob, contact);
            return Optional.of(mob);
        }
        if (level.getEntity(identity) != null) {
            return Optional.empty();
        }
        var entered = HumanoidVisitors.enter(player, identity, name(contact), feet);
        entered.ifPresent(mob -> mark(mob, contact));
        return entered.filter(mob -> !HumanoidApproaches.onTheWay(mob)).map(mob -> {
            HumanoidApproaches.release(identity);
            settle(mob, contact, feet);
            return (Mob) mob;
        });
    }

    private static Component name(Contact contact) {
        return Component.translatable(WuxiaRoad.PREFIX + "name." + contact.key);
    }

    /** 认人的标签、专属皮肤、账本里的成长：走在路上时就带上，路上挨打、被打死也认得出是谁。 */
    private void mark(Mob mob, Contact contact) {
        mob.addTag(SITE_TAG + bell.asLong() + SEPARATOR + contact.key);
        StorySkins.dress(mob, contact.key);
        StoryNotables.embody(mob, contact.key);
    }

    /** 站到岗位上的人（含旧档里已经站着的）补上皮肤、成长和挨打的反应：会武的，挨打还手，低血退走，隔日回钟边。 */
    private void settle(Mob mob, Contact contact, BlockPos post) {
        StorySkins.dress(mob, contact.key);
        StoryNotables.embody(mob, contact.key);
        if (HumanoidReactions.profileOf(mob).isEmpty()) {
            StoryReactions.assign(mob, StoryReactions.WARDEN, SITE_TAG + bell.asLong(), post);
        }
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
        if (present instanceof Mob mob && mob.isAlive() && !mob.isRemoved() && HumanoidVisitors.withdrawing(mob)
                && !level.isPositionEntityTicking(mob.blockPosition()) && !HumanoidVisitors.seen(level, mob.blockPosition())) {
            // 背身走远的那一副停在了不跑实体的地面上（玩家走开了，比如清江渡那头）：走不完也没人看得见，
            // 就算走掉了，清走后以同一身份回到岗位。
            mob.discard();
            present = null;
        }
        if (present instanceof Mob mob && mob.isAlive() && !mob.isRemoved()) {
            // 正背身走远的、此刻有人看得见的不拉回来：当面瞬移和当面冒出来一样不许（orch 12-16 20:14）。
            if (HumanoidVisitors.withdrawing(mob) || HumanoidVisitors.seen(level, mob.blockPosition())) {
                return Optional.empty();
            }
            WuxiaBout.place(mob, feet);
            // 旧档里已经站着的人也补上专属皮肤和账本里的成长。
            StorySkins.dress(mob, contact.key);
            StoryNotables.embody(mob, contact.key);
            return Optional.of(mob);
        }
        // 直接站到位：只给清江渡回来、岗位此刻没人看着时用（发起方先问过 clearToAppear）；敲钟叫人走 gather。
        if (present != null) {
            return Optional.empty();
        }
        var arrived = HumanoidVisitors.arrive(level, feet, identity(contact), name(contact));
        arrived.ifPresent(mob -> {
            mark(mob, contact);
            settle(mob, contact, feet);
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
