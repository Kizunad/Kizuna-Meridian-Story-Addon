package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.shapes.CollisionContext;

final class RoadVenue extends SavedData {
    /**
     * 镖车的几处位置，按模板（未转向）相对锚点 {@link #CART_ANCHOR}（车身正中那一列的地面）记；
     * 世界里的位置用 {@link #at} 按这辆车的转向算。车头朝 -z，车尾朝 +z，劫匪从车尾外围上来。
     */
    static final BlockPos CRATE = new BlockPos(1, 3, -1);
    /** 坡上观望处：车身靠玩家那一侧（模板西侧）外三格。 */
    static final BlockPos BANK = new BlockPos(-7, 0, 0);
    /** 路口：车身另一侧（模板东侧）偏车头，失主、镖师在这里会合，悬赏告示也立在这里。 */
    static final BlockPos FORK = new BlockPos(7, 0, -4);
    static final BlockPos TABLE = new BlockPos(6, 0, 0);
    static final BlockPos POST = new BlockPos(-5, 1, 4);
    static final int PLATFORM = 4;
    static final int APPROACH = 8;
    /** 模板里锚点的位置：镖车 9×16×16，车身正中 (4,0,8)。 */
    static final BlockPos CART_ANCHOR = new BlockPos(4, 0, 8);
    /** 要平整、留净空的地：车身 9×16 连车尾外劫匪站的那片，共 9×23（模板 x 0–8、z 0–22）。 */
    private static final int CART_TAIL = 22;
    private static final String TURN = "@turn";
    /** 12-24 换模板以前的木擂，只用来认老档里已经搭好的那些，不再新搭。 */
    static final String RING_V1 = "village_ring_v1";
    private static final int RING_X = 9;
    private static final int RING_Z = 8;
    private static final int CLEARANCE = 3;
    private static final int REUSE_RADIUS = 14;
    private static final String VACANT = "";
    private static final String ARENA_TABLE = "leitai_table";
    private static final String PLACED = "placed";

    static void register() {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level instanceof ServerLevel server && get(server).reserved(server, hit.getBlockPos())) {
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, be) ->
                !(level instanceof ServerLevel server) || !get(server).reserved(server, pos));
    }

    private boolean reserved(ServerLevel level, BlockPos pos) {
        String cart = claims.entrySet().stream()
                .filter(e -> e.getKey().startsWith(EscortCart.KIND + "/") && !e.getKey().endsWith(TURN))
                .filter(e -> at(BlockPos.of(Long.parseLong(e.getKey().substring(EscortCart.KIND.length() + 1))),
                        EscortCart.KIND, CRATE).equals(pos))
                .map(Map.Entry::getValue).findFirst().orElse(null);
        String ring = claims.get(key(pos.subtract(TABLE), VillageRing.KIND));
        // 论剑观武台借出期间，台下那张签桌同样不许旁人翻动。
        String arena = LeitaiSites.get(level).stageWithTable(pos)
                .map(stage -> claims.get(key(stage.center(), VillageRing.KIND)))
                .orElse(null);
        return cart != null && !cart.isEmpty() || ring != null && !ring.isEmpty()
                || arena != null && !arena.isEmpty();
    }

    /** center 是论剑观武台的台心时，擂台就是那座石台，不另搭木擂。 */
    private static Optional<LeitaiStage> arena(ServerLevel level, BlockPos center, String kind) {
        if (!kind.equals(VillageRing.KIND)) {
            return Optional.empty();
        }
        return LeitaiSites.get(level).stageAt(center);
    }

    /** 庄家签桌的位置：木擂在擂台东侧，论剑观武台在看台前。 */
    static BlockPos table(ServerLevel level, BlockPos site) {
        return LeitaiSites.get(level).stageAt(site).map(LeitaiStage::table).orElseGet(() -> site.offset(TABLE));
    }

    /** 论剑观武台平时没有签桌：擂台事件开场时摆出一张，记下是这里摆的，归还场地时只收自己摆的。 */
    void setTable(ServerLevel level, BlockPos site) {
        var arena = arena(level, site, VillageRing.KIND);
        if (arena.isPresent() && arena.get().setTable(level)) {
            claims.put(tableKey(site), PLACED);
            setDirty();
        }
    }

    private static String tableKey(BlockPos center) {
        return ARENA_TABLE + "/" + center.asLong();
    }
    private static final Codec<RoadVenue> CODEC = Codec.unboundedMap(Codec.STRING, Codec.STRING)
            .xmap(RoadVenue::new, venue -> venue.claims);
    private static final SavedDataType<RoadVenue> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:road_venues"), () -> new RoadVenue(Map.of()), CODEC, null);
    private final Map<String, String> claims;

    private RoadVenue(Map<String, String> claims) {
        this.claims = new HashMap<>(claims);
    }

    static RoadVenue get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }

    private static List<StructureBlockInfo> cells(ServerLevel level, String kind) {
        return PropCells.cells(level, Identifier.fromNamespaceAndPath("meridian_story", kind));
    }

    /** 镖车按看车的人转向：模板西侧（车身靠观望处那一侧）朝着走来的人。 */
    static Rotation turn(BlockPos center, BlockPos viewer) {
        if (viewer == null) {
            return Rotation.NONE;
        }
        int dx = viewer.getX() - center.getX();
        int dz = viewer.getZ() - center.getZ();
        Direction toward;
        if (Math.abs(dx) > Math.abs(dz)) {
            toward = dx > 0 ? Direction.EAST : Direction.WEST;
        } else {
            toward = dz > 0 ? Direction.SOUTH : Direction.NORTH;
        }
        return PropCells.facing(Direction.WEST, toward);
    }

    private Rotation turn(BlockPos center, String kind) {
        var name = claims.get(key(center, kind) + TURN);
        return name == null ? Rotation.NONE : Rotation.valueOf(name);
    }

    /** 已搭的场地里，模板相对锚点的 local 位置在世界里的格子。 */
    BlockPos at(BlockPos center, String kind, BlockPos local) {
        return center.offset(local.rotate(turn(center, kind)));
    }

    /** 模板里朝 local 方向的东西，在这座已搭的场地里朝哪边。 */
    Direction facing(BlockPos center, String kind, Direction local) {
        return turn(center, kind).rotate(local);
    }

    private static BlockPos world(BlockPos center, String kind, Rotation rotation, BlockPos cell) {
        if (kind.equals(VillageRing.KIND)) {
            return center.offset(-RING_X, 0, -RING_Z).offset(cell);
        }
        return center.offset(cell.subtract(CART_ANCHOR).rotate(rotation));
    }

    Optional<BlockPos> nearbyRing(BlockPos approach) {
        String prefix = VillageRing.KIND + "/";
        return claims.entrySet().stream().filter(e -> e.getKey().startsWith(prefix))
                .map(e -> BlockPos.of(Long.parseLong(e.getKey().substring(prefix.length()))))
                .filter(pos -> pos.distSqr(approach) <= REUSE_RADIUS * REUSE_RADIUS)
                .min(java.util.Comparator.comparingDouble(approach::distSqr));
    }

    boolean available(ServerLevel level, BlockPos center, String kind) {
        return available(level, center, kind, null);
    }

    /** viewer 是走来的人站的格，镖车按它转向；擂台不转向。 */
    boolean available(ServerLevel level, BlockPos center, String kind, BlockPos viewer) {
        var rotation = kind.equals(VillageRing.KIND) ? Rotation.NONE : turn(center, viewer);
        String owner = claims.get(key(center, kind));
        var arena = arena(level, center, kind);
        if (arena.isPresent()) {
            return (owner == null || owner.isEmpty()) && arena.get().usable(level);
        }
        if (owner != null) {
            // 老档里空着的木擂是按旧模板搭的：和新旧哪一份逐格对得上都能接着用。
            return owner.isEmpty() && kind.equals(VillageRing.KIND)
                    && (stands(level, center, kind) || stands(level, center, RING_V1));
        }
        for (var floor : ground(center, kind, rotation)) {
            if (!level.isLoaded(floor) || !level.getBlockState(floor.below()).isSolid()) {
                return false;
            }
            for (int y = 0; y < CLEARANCE; y++) {
                var pos = floor.above(y);
                var state = level.getBlockState(pos);
                if (!state.canBeReplaced() || !state.getFluidState().isEmpty() || level.getBlockEntity(pos) != null) {
                    return false;
                }
            }
        }
        return cells(level, kind).stream().filter(cell -> laid(cell, kind)).allMatch(cell -> {
            var pos = world(center, kind, rotation, cell.pos());
            var state = level.getBlockState(pos);
            return level.isLoaded(pos) && state.canBeReplaced() && state.getFluidState().isEmpty()
                    && level.getBlockEntity(pos) == null
                    && level.isUnobstructed(cell.state().rotate(rotation), pos, CollisionContext.empty());
        });
    }

    /** 这里的木擂和 template 这一份模板逐格一样。 */
    private static boolean stands(ServerLevel level, BlockPos center, String template) {
        return cells(level, template).stream().allMatch(cell -> {
            var pos = world(center, VillageRing.KIND, Rotation.NONE, cell.pos());
            return level.isLoaded(pos) && level.getBlockState(pos).equals(cell.state());
        });
    }

    /**
     * 要平地、留三格净空的格子。擂台是模板占地；镖车是车身连车尾外劫匪那片（9×23），
     * 外加观望处和路口两格，人要站得住。
     */
    private static List<BlockPos> ground(BlockPos center, String kind, Rotation rotation) {
        var floor = new java.util.ArrayList<BlockPos>();
        if (kind.equals(VillageRing.KIND)) {
            var start = center.offset(-RING_X, 0, -RING_Z);
            var end = center.offset(RING_X, 0, RING_Z);
            BlockPos.betweenClosed(start, end).forEach(pos -> floor.add(pos.immutable()));
            return floor;
        }
        for (int x = 0; x <= 2 * CART_ANCHOR.getX(); x++) {
            for (int z = 0; z <= CART_TAIL; z++) {
                floor.add(world(center, kind, rotation, new BlockPos(x, 0, z)));
            }
        }
        floor.add(center.offset(BANK.rotate(rotation)));
        floor.add(center.offset(FORK.rotate(rotation)));
        return floor;
    }

    boolean place(ServerLevel level, BlockPos center, String kind, String owner) {
        return place(level, center, kind, owner, null);
    }

    boolean place(ServerLevel level, BlockPos center, String kind, String owner, BlockPos viewer) {
        if (!available(level, center, kind, viewer)) {
            return false;
        }
        var key = key(center, kind);
        if (!claims.containsKey(key) && arena(level, center, kind).isEmpty()) {
            var rotation = kind.equals(VillageRing.KIND) ? Rotation.NONE : turn(center, viewer);
            if (!kind.equals(VillageRing.KIND)) {
                claims.put(key + TURN, rotation.name());
            }
            for (var cell : cells(level, kind)) {
                if (laid(cell, kind)) {
                    PropCells.put(level, world(center, kind, rotation, cell.pos()), cell.state().rotate(rotation),
                            cell.nbt());
                }
            }
        }
        claims.put(key, owner);
        setDirty();
        return true;
    }

    void release(ServerLevel level, BlockPos center, String kind, String owner) {
        var key = key(center, kind);
        if (!claims.remove(key, owner)) {
            return;
        }
        if (kind.equals(VillageRing.KIND)) {
            claims.put(key, VACANT);
            if (claims.remove(tableKey(center)) != null) {
                arena(level, center, kind).ifPresent(stage -> stage.clearTable(level));
            }
        } else {
            // 只拆还和模板一样的格；容器空了或原样装着车上本来的东西才拆，玩家放进去的不动。
            // 先整批认出还没动过的格再拆：边拆边认的话，拆掉邻格会让栅栏、墙改了连接，就不认了。
            var rotation = turn(center, kind);
            var pristine = new java.util.ArrayList<BlockPos>();
            for (var cell : cells(level, kind)) {
                var pos = world(center, kind, rotation, cell.pos());
                if (!cell.state().isAir()
                        && PropCells.pristine(level, pos, cell.state().rotate(rotation), cell.nbt())) {
                    pristine.add(pos);
                }
            }
            for (var pos : pristine) {
                if (level.getBlockEntity(pos) instanceof Container box) {
                    box.clearContent();
                }
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
            claims.remove(key + TURN);
        }
        setDirty();
    }

    /** 擂台照旧连空气格一起落（清掉台面上的草）；镖车只落实格，模板里的空气不动地上的东西。 */
    private static boolean laid(StructureBlockInfo cell, String kind) {
        return kind.equals(VillageRing.KIND) || !cell.state().isAir();
    }

    private static String key(BlockPos center, String kind) {
        return kind + "/" + center.asLong();
    }
}
