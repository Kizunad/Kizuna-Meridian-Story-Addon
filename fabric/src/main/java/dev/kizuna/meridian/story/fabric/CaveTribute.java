package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.fabric.mixin.FameItemDisplayInvoker;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * 传功的老人走了以后，石榻上立着他的灵牌；玉佩送到了的，弟子隔八天回洞里上一回香。
 * 灵牌、弟子都趁榻边没人看得见时放好，人走进洞时已经在那里；人到跟前弟子才上香，说一句，走远。
 */
final class CaveTribute {
    static final Item TABLET = GraveItems.register("spirit_tablet", properties -> new Item(properties.stacksTo(1)));
    static final Item INCENSE = GraveItems.register("incense_sticks", properties -> new Item(properties.stacksTo(16)));
    static final String TABLET_TAG = "meridian_story.cave_tablet";
    static final String INCENSE_TAG = "meridian_story.cave_incense";
    static final String MOURNER_TAG = "meridian_story.cave_mourner";
    /** 送到玉佩以后头一回上香隔多久，往后每回隔多久。 */
    static final long FIRST = MountainEncounters.DAY;
    static final long EVERY = 8 * MountainEncounters.DAY;
    /** 走到这么近他才上香。 */
    private static final double MEET = 7;
    private static final String RITE = "pupil_offer_incense";
    /** {@link #RITE}：香插进炉里的那一刻，和整段的长度。 */
    static final int PLANTED = 74;
    private static final int DONE = 100;
    private static final int STEP = 20;
    /** 灵牌和香炉摆在一张小供案上；香炉靠榻边，离人身前十三个像素，炉灰离地十三个像素，都照 pupil_offer_incense 松手的位置。 */
    private static final double CENSER = 3.0 / 16;
    private static final double CENSER_TOP = 13.0 / 16;
    private static final List<String> LINES = List.of("tribute.jade", "tribute.quiet", "tribute.spring");

    private static final class Rite {
        private final UUID mourner;
        private final MountainRetreats.Site site;
        private int ticks = -1;

        private Rite(UUID mourner, MountainRetreats.Site site) {
            this.mourner = mourner;
            this.site = site;
        }
    }

    private final StoryStore store;
    private final Map<UUID, Rite> rites = new HashMap<>();

    CaveTribute(StoryStore store) {
        this.store = store;
    }

    /** 只为在注册表冻结前登记两样东西。 */
    static void initialize() { }

    void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var player : List.copyOf(server.getPlayerList().getPlayers())) {
                var rite = rites.get(player.getUUID());
                if (rite != null) {
                    if (!advance(player, rite)) {
                        rites.remove(player.getUUID());
                    }
                } else if (server.getTickCount() % STEP == 0 && player.level().dimension() == Level.OVERWORLD
                        && player.isAlive() && !player.isSpectator()) {
                    visit(player);
                }
            }
            rites.entrySet().removeIf(open -> {
                if (server.getPlayerList().getPlayer(open.getKey()) != null) {
                    return false;
                }
                HumanoidVisitors.depart(server.overworld(), open.getValue().mourner);
                return true;
            });
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> rites.clear());
        // 停服时还在洞里的弟子，读回来没人认领，就让他走。
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity.entityTags().contains(MOURNER_TAG)
                    && rites.values().stream().noneMatch(rite -> rite.mourner.equals(entity.getUUID()))) {
                level.getServer().execute(() -> HumanoidVisitors.depart(level, entity.getUUID()));
            }
        });
    }

    /** 老人受了托付以后安然走的（不是玩家杀的）。 */
    static boolean mourned(RoadsideCase c) {
        return c.hasBequest() && c.getBequest().getDue() > 0 && !c.getBequest().getElderSlain();
    }

    /** 玉佩送到了、弟子还在世：他会回来上香。 */
    static boolean remembered(RoadsideCase c) {
        return mourned(c) && c.getBequest().getDelivered() && !c.getBequest().getDiscipleSlain();
    }

    private void visit(ServerPlayer player) {
        var view = store.read(player);
        if (view.isEmpty()) {
            return;
        }
        long now = view.get().facts().ticks();
        for (var c : view.get().progress().getRoadside().getMountainHistoryMap().values()) {
            if (!mourned(c)) {
                continue;
            }
            if (remembered(c) && c.getBequest().getTributeAt() == 0) {
                schedule(player, c, now + FIRST);
                continue;
            }
            var level = player.level();
            var site = MountainRetreats.get(level).site(c.getSite());
            if (site == null || site.legacy() || !site.elder().closerThan(player.blockPosition(), LastRequest.PLACE_REACH)
                    || !site.caseId().isEmpty() || !site.walkable(level)
                    || !HumanoidVisitors.clearToAppear(level, site.elder(), "tribute:" + c.getActor())) {
                continue;
            }
            enshrine(level, site);
            boolean busy = view.get().progress().getRoadside().hasCurrent() || CrisisSlot.occupied(view.get().crisis());
            if (remembered(c) && now >= c.getBequest().getTributeAt() && !busy
                    && HumanoidVisitors.clearToAppear(level, site.bedside(), "mourner:" + c.getActor())) {
                arrive(player, c, site);
                return;
            }
        }
    }

    private void schedule(ServerPlayer player, RoadsideCase c, long at) {
        store.change(player, view -> {
            var road = view.progress().getRoadside();
            var saved = road.getMountainHistoryOrDefault(c.getActor(), null);
            if (saved == null) {
                return view.progress();
            }
            var next = saved.toBuilder().setBequest(saved.getBequest().toBuilder().setTributeAt(at)).build();
            return view.progress().toBuilder().setRoadside(road.toBuilder().putMountainHistory(c.getActor(), next)).build();
        });
    }

    /** 石榻上立灵牌和香炉，已经有了就不再放；上一回的香燃尽了，收掉。 */
    static void enshrine(ServerLevel level, MountainRetreats.Site site) {
        shown(level, site, INCENSE_TAG).forEach(Display.ItemDisplay::discard);
        if (shown(level, site, TABLET_TAG).isEmpty()) {
            // 模型底面在方格底，物品显示以方格中心为原点，抬半格。
            show(level, Vec3.atBottomCenterOf(site.elder()).add(0, 0.5, 0), TABLET, TABLET_TAG);
        }
    }

    /** 榻上又要坐人：灵牌和香都收起来。 */
    static void clear(ServerLevel level, MountainRetreats.Site site) {
        shown(level, site, INCENSE_TAG).forEach(Display.ItemDisplay::discard);
        shown(level, site, TABLET_TAG).forEach(Display.ItemDisplay::discard);
    }

    static List<Display.ItemDisplay> shown(ServerLevel level, MountainRetreats.Site site, String tag) {
        return level.getEntitiesOfClass(Display.ItemDisplay.class, new AABB(site.elder()).inflate(1),
                display -> display.entityTags().contains(tag));
    }

    private static void show(ServerLevel level, Vec3 at, Item item, String tag) {
        var display = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.EVENT);
        if (display == null) {
            return;
        }
        display.setPos(at.x, at.y, at.z);
        display.getSlot(0).set(new ItemStack(item));
        ((FameItemDisplayInvoker) (Object) display).meridianStory$setItemTransform(ItemDisplayContext.NONE);
        display.addTag(tag);
        level.addFreshEntity(display);
    }

    private void arrive(ServerPlayer player, RoadsideCase c, MountainRetreats.Site site) {
        var level = player.level();
        var id = UUID.nameUUIDFromBytes((c.getActor() + "/tribute/" + c.getBequest().getTributeAt())
                .getBytes(StandardCharsets.UTF_8));
        HumanoidVisitors.arrive(level, site.bedside(), id, LastRequest.text("mourner")).ifPresent(mob -> {
            // 当初村口那位弟子还是原来那身；半路换了同门接佩的，来的是同门。
            if (UUID.fromString(c.getDisciple()).version() == 4) {
                StorySkins.dress(mob, "village_disciple");
            } else {
                StorySkins.dressPasserby(mob, null, "壮");
            }
            mob.addTag(MOURNER_TAG);
            StoryReactions.assign(mob, StoryReactions.FIGHTER, "cave_mourner:" + id);
            HumanoidVisitors.halt(mob);
            StoryPoses.face(mob, Vec3.atBottomCenterOf(site.elder()));
            mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(INCENSE));
            mob.setDropChance(EquipmentSlot.MAINHAND, 0);
            rites.put(player.getUUID(), new Rite(id, site));
        });
    }

    /** 他在等人、在上香；这一回完了为假。 */
    private boolean advance(ServerPlayer player, Rite rite) {
        var level = player.level().getServer().overworld();
        if (!(level.getEntity(rite.mourner) instanceof Mob mob) || !mob.isAlive() || HumanoidReactions.busy(mob)) {
            // 被打死、打跑：这一回算过去了，隔八天再说。
            finish(player, rite);
            return false;
        }
        if (rite.ticks < 0) {
            if (player.level() != level || !rite.site.elder().closerThan(player.blockPosition(), LastRequest.UNMET_AWAY)) {
                // 没进洞就走开了：人悄悄回去，下次路过还在。
                HumanoidVisitors.depart(level, rite.mourner);
                return false;
            }
            if (player.distanceTo(mob) <= MEET && player.hasLineOfSight(mob)) {
                rite.ticks = 0;
                MobAnimationServer.play(mob, RITE);
            }
            return true;
        }
        rite.ticks++;
        if (rite.ticks == PLANTED) {
            mob.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            plant(level, rite.site);
        }
        if (rite.ticks < DONE) {
            return true;
        }
        // 上完香要走，先收了动作，免得末帧盖在走路上。
        MobAnimationServer.stop(mob, RITE);
        StoryPoses.face(mob, player.position());
        long serial = store.read(player).map(view -> view.facts().ticks() / EVERY).orElse(0L);
        StoryChat.narrate(player, LastRequest.KEY + LINES.get((int) Math.floorMod(serial, LINES.size())));
        finish(player, rite);
        HumanoidVisitors.withdraw(mob, player.getUUID());
        return false;
    }

    private void finish(ServerPlayer player, Rite rite) {
        store.read(player).ifPresent(view -> view.progress().getRoadside().getMountainHistoryMap().values().stream()
                .filter(c -> c.hasBequest() && c.getSite() == rite.site.mouth().asLong() && remembered(c)).findFirst()
                .ifPresent(c -> schedule(player, c, view.facts().ticks() + EVERY)));
    }

    /** 线香的模型从方格中心往上长，摆在哪一点，底端就在哪一点。 */
    private static void plant(ServerLevel level, MountainRetreats.Site site) {
        var toward = Vec3.atBottomCenterOf(site.bedside()).subtract(Vec3.atBottomCenterOf(site.elder())).normalize();
        show(level, Vec3.atBottomCenterOf(site.elder()).add(toward.scale(CENSER)).add(0, CENSER_TOP, 0), INCENSE,
                INCENSE_TAG);
    }

    /** 他此刻在不在洞里；测试用。 */
    Optional<UUID> mourner(UUID player) {
        return Optional.ofNullable(rites.get(player)).map(rite -> rite.mourner);
    }
}
