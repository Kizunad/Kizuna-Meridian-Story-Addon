package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Roadside;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import dev.kizuna.meridian.story.server.RoadsideRules;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

final class VenueScene {
    static final int GOOD = 15;
    static final int BAD = 90;
    private static final int WIDTH = 16;
    private static final int LIFT = 4;
    private final StoryStore store = new StoryStore();
    final MountainEncounters events = new MountainEncounters(store);
    final ServerPlayer player;
    final BlockPos center;

    VenueScene(ServerPlayer player, BlockPos column, int desiredRoll) {
        this(player, ground(player, column), desiredRoll, column);
        move(center.south(RoadVenue.APPROACH));
        // 抬头望天：后来的人（照应的镖师、认货的失主）站位和自己同高，不在视野里，当场就位。
        player.setXRot(OutOfView.SKY);
    }

    /** 场地已经在世界里（比如论剑观武台的石台）：不垫地、不挪人，只备好本人的签号。 */
    static VenueScene onSite(ServerPlayer player, BlockPos site, int desiredRoll) {
        return new VenueScene(player, site, desiredRoll, site);
    }

    /** 重登以后接着看同一处场地：只认本人，不动签号和场次。 */
    static VenueScene resumed(ServerPlayer player, BlockPos center) {
        return new VenueScene(player, center);
    }

    private VenueScene(ServerPlayer player, BlockPos center) {
        this.player = player;
        this.center = center;
        store.ready(player, "");
    }

    private VenueScene(ServerPlayer player, BlockPos center, int desiredRoll, BlockPos column) {
        this.player = player;
        this.center = center;
        store.ready(player, "");
        long number = 1;
        long seed = FallenCultivator.seed(player);
        while (RoadsideRules.roll(seed, number) != desiredRoll) {
            number++;
        }
        long before = number - 1;
        store.change(player, v -> {
            var road = v.progress().getRoadside().toBuilder().setCases(before).build();
            return v.progress().toBuilder().setRoadside(road).build();
        });
    }

    BlockPos prepareGround(BlockPos column) {
        return ground(player, column);
    }

    private static BlockPos ground(ServerPlayer player, BlockPos column) {
        var level = player.level();
        level.getChunkAt(column);
        var base = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column).above(LIFT);
        for (var pos : BlockPos.betweenClosed(base.offset(-WIDTH, -1, -WIDTH), base.offset(WIDTH, -1, WIDTH))) {
            level.getChunkAt(pos);
            level.setBlockAndUpdate(pos, Blocks.GRASS_BLOCK.defaultBlockState());
            for (int y = 1; y <= LIFT; y++) {
                level.setBlockAndUpdate(pos.above(y), Blocks.AIR.defaultBlockState());
            }
        }
        return base;
    }

    boolean enterRoad() {
        return enterRoad(FallenCultivator.tile(player.blockPosition()));
    }

    /** 按指定的路肩签号走一次开场，用例可以挑一个开场签。 */
    boolean enterRoad(long tile) {
        var view = store.read(player).orElseThrow();
        return events.encounter(player, view, tile);
    }

    void move(BlockPos pos) {
        player.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        player.level().getChunkSource().move(player);
        player.setOnGround(true /* onGround */);
    }

    RoadsideCase open(String kind) {
        return open(kind, center);
    }

    /** 在指定的场地坐标开场；论剑观武台的场地坐标是台心。 */
    RoadsideCase open(String kind, BlockPos site) {
        boolean opened = OutOfView.lifted(player.level(), net.minecraft.world.phys.Vec3.atCenterOf(site),
                () -> openInSight(kind, site));
        if (!opened) {
            throw new IllegalStateException("实景未开场 " + kind + " " + site);
        }
        return current();
    }

    /** 照正式规矩、按本人此刻的视线开场：看得见的站位，人从远处走来；有人找不到地方走来就整场不开。 */
    boolean openInSight(String kind, BlockPos site) {
        RoadShow show = events.cart;
        if (kind.equals(VillageRing.KIND)) {
            show = events.ring;
        }
        return show.open(player, store.read(player).orElseThrow().progress().getRoadside(), site);
    }

    /** 给走来的人备路：平台四边接坡，四周地面撑起来。 */
    void approachable() {
        WalkInGround.ramp(player.level(), center.below(), -WIDTH, WIDTH, -WIDTH, WIDTH, LIFT);
        WalkInGround.keep(player.level(), center);
    }

    StoryStore.View view() {
        return store.read(player).orElseThrow();
    }

    Roadside road() {
        return view().progress().getRoadside();
    }

    RoadsideCase current() {
        return store.read(player).orElseThrow().progress().getRoadside().getCurrent();
    }

    RoadsideCase history(RoadsideCase c) {
        return store.read(player).orElseThrow().progress().getRoadside().getMountainHistoryOrThrow(c.getActor());
    }

    Mob role(RoadsideCase c, String name) {
        return RoadShow.actor(player, c, name).orElseThrow();
    }

    void strike(RoadsideCase c, String name) {
        var actor = role(c, name);
        move(actor.blockPosition().north());
        AttackEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, actor, null);
    }

    /** 让 first、second 两种角色退出战圈；同一种有几个（guard、guard_2……）的一起退。 */
    void retreat(RoadsideCase c, String first, String second) {
        var away = center.east(MountainEncounters.AWAY);
        int[] row = {0};
        c.getCastMap().keySet().stream().sorted()
                .filter(name -> RoadShow.title(name).equals(first) || RoadShow.title(name).equals(second))
                .forEach(name -> role(c, name).snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(
                        away.south(row[0]++))));
        tick();
    }

    /** 已搭的镖车上，模板相对锚点的 local 位置在世界里的格子。 */
    BlockPos at(BlockPos local) {
        return EscortCart.at(player.level(), center, local);
    }

    boolean click(RoadsideCase c, int choice) {
        return events.choose(player, new StoryChat.Selection(c.getActor(), c.getNumber(), choice)).isPresent();
    }

    void tick() {
        var view = store.read(player).orElseThrow();
        events.tick(player, view, view.progress().getRoadside().getCurrent());
    }

    static ItemStack coins(String id, int count) {
        var item = BuiltInRegistries.ITEM.getValue(Identifier.fromNamespaceAndPath("meridian_currency", id));
        return new ItemStack(item, count);
    }
}
