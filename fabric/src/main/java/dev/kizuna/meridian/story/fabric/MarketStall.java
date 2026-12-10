package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.shapes.CollisionContext;

/**
 * 集市摊：用户搭的三座（面摊、药铺、兵刃货车摊，11×9~10×11）现搭现拆。三座一张变体表，按事件卖的东西挑；
 * 用户以后再加摊，只往 {@link Variant} 里加一行。
 *
 * <p>三座的摊主都站在模板 (4,4,3)，脚下是第 3 层木板地面；柜台在他南面一格那排 (3–5,4,4)；客人站柜台外 z≥6。
 * 模板第 0–3 层是摊子自带的地（3 层是地皮），落地时第 3 层换掉天然地皮、0–2 层不落；收场把换过的格还原成原来的样子。
 * 摊子正面朝模板南面，按走来的人转向，让正面朝着他。
 *
 * <p>老档第一版荒庙的鬼市还用随包旧摊 {@code market_stall}（7×5×5），见 {@link Legacy}。
 */
final class MarketStall extends SavedData {
    /** 摊上卖的东西，事件按它挑摊。 */
    enum Goods { FOOD, MEDICINE, WARES }

    /** 变体表：一座摊一行。 */
    enum Variant {
        NOODLE("stall_noodle", Goods.FOOD),
        APOTHECARY("stall_apothecary", Goods.MEDICINE),
        WAGON("stall_merchant_wagon", Goods.WARES);

        final Identifier id;
        final Goods goods;

        Variant(String path, Goods goods) {
            this.id = Identifier.fromNamespaceAndPath("meridian_story", path);
            this.goods = goods;
        }

        /** 卖这类东西的摊；表里没有合适的就按种子随便挑一座。 */
        static Variant pick(Goods goods, long seed) {
            var fitting = Arrays.stream(values()).filter(variant -> variant.goods == goods).toList();
            var pool = fitting.isEmpty() ? List.of(values()) : fitting;
            return pool.get(Math.floorMod(seed, pool.size()));
        }
    }

    /** 摊主站位（模板坐标，三座一样）。 */
    static final BlockPos KEEPER = new BlockPos(4, 4, 3);
    /** 柜台正中：摊主南面一格。 */
    static final BlockPos COUNTER = new BlockPos(4, 4, 4);
    /** 客人站位：柜台外正中。 */
    static final BlockPos CUSTOMER = new BlockPos(4, 4, 6);
    /** 模板第几层是地皮。 */
    static final int GROUND = 3;
    /**
     * 走来的人离摊主几格：正好够得着跟摊主说话（六格）。人站在摊前院子正中那条空道上（三座这一格都空着），
     * 前院外沿在他身后一格。
     */
    static final int SETBACK = 6;

    record Original(long pos, BlockState state) {
        static final Codec<Original> CODEC = RecordCodecBuilder.create(b -> b.group(
                Codec.LONG.fieldOf("pos").forGetter(Original::pos),
                BlockState.CODEC.fieldOf("state").forGetter(Original::state)
        ).apply(b, Original::new));
    }

    record Placement(Variant variant, Rotation rotation, List<Original> originals) {
        static final Codec<Placement> CODEC = RecordCodecBuilder.create(b -> b.group(
                Codec.STRING.xmap(Variant::valueOf, Variant::name).fieldOf("variant").forGetter(Placement::variant),
                Codec.STRING.xmap(Rotation::valueOf, Rotation::name).fieldOf("rotation")
                        .forGetter(Placement::rotation),
                Original.CODEC.listOf().fieldOf("originals").forGetter(Placement::originals)
        ).apply(b, Placement::new));
    }

    private static final Codec<MarketStall> CODEC = Codec.unboundedMap(Codec.STRING, Placement.CODEC)
            .xmap(MarketStall::new, stalls -> stalls.placed);
    private static final SavedDataType<MarketStall> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:market_stalls"), () -> new MarketStall(Map.of()), CODEC, null);
    private final Map<String, Placement> placed;

    private MarketStall(Map<String, Placement> placed) {
        this.placed = new HashMap<>(placed);
    }

    static MarketStall get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    private static String key(BlockPos site) {
        return Long.toString(site.asLong());
    }

    /** 让摊子正面（模板南面）朝着 toward 那一边的转法。 */
    static Rotation facing(Direction toward) {
        return PropCells.facing(Direction.SOUTH, toward);
    }

    static BlockPos world(BlockPos site, Rotation rotation, BlockPos local) {
        return site.offset(local.subtract(KEEPER).rotate(rotation));
    }

    Optional<Placement> placement(BlockPos site) {
        return Optional.ofNullable(placed.get(key(site)));
    }

    /** 已搭的摊上，模板坐标 local 在世界里的格子；没搭摊时按不转向算。 */
    BlockPos at(BlockPos site, BlockPos local) {
        return world(site, placement(site).map(Placement::rotation).orElse(Rotation.NONE), local);
    }

    /** 摊主朝哪边：摊子正面。 */
    Direction front(BlockPos site) {
        return placement(site).map(Placement::rotation).orElse(Rotation.NONE).rotate(Direction.SOUTH);
    }

    static BlockPos counter(ServerLevel level, BlockPos site) {
        return get(level).at(site, COUNTER);
    }

    /** 这块地能不能把这座摊搭在 site（摊主站位），正面朝 toward。 */
    static boolean fits(ServerLevel level, BlockPos site, Variant variant, Direction toward) {
        var rotation = facing(toward);
        if (get(level).placed.containsKey(key(site))) {
            return false;
        }
        for (var cell : PropCells.cells(level, variant.id)) {
            int layer = cell.pos().getY();
            if (layer < GROUND) {
                continue;
            }
            var pos = world(site, rotation, cell.pos());
            if (!level.isLoaded(pos) || level.isOutsideBuildHeight(pos) || level.getBlockEntity(pos) != null
                    || !level.getFluidState(pos).isEmpty()) {
                return false;
            }
            var state = level.getBlockState(pos);
            if (layer == GROUND) {
                // 地皮这层是临时道具不走新地规矩的唯一例外：只换天然地表（草、土、砂土、沙、砂砾），
                // 石头、土径、圆石这类常是玩家铺的，碰上就不搭；收场按记下的原样逐格换回。
                if (!replaceableGround(state)) {
                    return false;
                }
            } else if (!state.canBeReplaced() || !cell.state().isAir()
                    && !level.isUnobstructed(cell.state().rotate(rotation), pos, CollisionContext.empty())) {
                return false;
            }
        }
        return true;
    }

    /** 地皮层能换掉的天然地表。 */
    static boolean replaceableGround(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.SAND) || state.is(Blocks.RED_SAND) || state.is(Blocks.GRAVEL);
    }

    /** 搭摊：记下换掉的每一格原样，收场还原。 */
    static boolean place(ServerLevel level, BlockPos site, Variant variant, Direction toward) {
        if (!fits(level, site, variant, toward)) {
            return false;
        }
        var rotation = facing(toward);
        var originals = new ArrayList<Original>();
        var cells = PropCells.cells(level, variant.id);
        for (var cell : cells) {
            if (cell.pos().getY() < GROUND || cell.state().isAir() && cell.pos().getY() > GROUND) {
                continue;
            }
            var pos = world(site, rotation, cell.pos());
            var before = level.getBlockState(pos);
            if (!before.isAir()) {
                originals.add(new Original(pos.asLong(), before));
            }
        }
        // 先落地皮，再自下而上落摊身，按原作形状落，不回头重算邻格。
        for (var cell : cells) {
            if (cell.pos().getY() < GROUND || cell.state().isAir() && cell.pos().getY() > GROUND) {
                continue;
            }
            PropCells.put(level, world(site, rotation, cell.pos()), cell.state().rotate(rotation), cell.nbt());
        }
        var stalls = get(level);
        stalls.placed.put(key(site), new Placement(variant, rotation, List.copyOf(originals)));
        stalls.setDirty();
        return true;
    }

    /**
     * 收场拆摊：只拆还和模板一样的格（容器空了或原样装着摊上本来的东西），换回搭摊前的原样；
     * 被人动过的格留着。没有登记的 site 不动。
     */
    static void remove(ServerLevel level, BlockPos site) {
        var stalls = get(level);
        var placement = stalls.placed.remove(key(site));
        if (placement == null) {
            return;
        }
        stalls.setDirty();
        var originals = new HashMap<Long, BlockState>();
        placement.originals().forEach(original -> originals.put(original.pos(), original.state()));
        // 先整批认出还没动过的格，再自上而下换回原样，不让拆下的邻格改了栅栏、墙的连接。
        var pristine = new ArrayList<BlockPos>();
        for (var cell : PropCells.cells(level, placement.variant().id)) {
            if (cell.pos().getY() < GROUND || cell.state().isAir() && cell.pos().getY() > GROUND) {
                continue;
            }
            var pos = world(site, placement.rotation(), cell.pos());
            if (level.isLoaded(pos)
                    && PropCells.pristine(level, pos, cell.state().rotate(placement.rotation()), cell.nbt())) {
                pristine.add(pos);
            }
        }
        pristine.sort((a, b) -> Integer.compare(b.getY(), a.getY()));
        for (var pos : pristine) {
            if (level.getBlockEntity(pos) instanceof Container box) {
                box.clearContent();
            }
            var restored = originals.getOrDefault(pos.asLong(), Blocks.AIR.defaultBlockState());
            level.setBlock(pos, restored, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
        }
    }

    /** 摊子被掀：柜台那格扬一阵木屑。 */
    static void overturn(ServerLevel level, BlockPos site) {
        var counter = counter(level, site);
        var state = level.getBlockState(counter);
        if (!state.isAir()) {
            level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, counter, Block.getId(state));
        }
    }

    /** 第一版荒庙前的鬼市摊（随包 7×5×5）：摊主站在 site，柜台（云杉木板）在他北面一格。老档的旧庙照旧用。 */
    static final class Legacy {
        private static final Identifier TEMPLATE = Identifier.parse("meridian_story:market_stall");
        private static final int CENTER_X = 3;
        private static final int CENTER_Z = 2;

        private Legacy() { }

        enum Light {
            LANTERN, WHITE;

            BlockState state(StructureBlockInfo cell) {
                var original = cell.state();
                if (this == WHITE && original.is(Blocks.LANTERN)) {
                    return Blocks.SEA_LANTERN.defaultBlockState();
                }
                return original;
            }
        }

        static boolean place(ServerLevel level, BlockPos site, Light light) {
            var corner = site.offset(-CENTER_X, 0, -CENTER_Z);
            var cells = PropCells.cells(level, TEMPLATE);
            for (var cell : cells) {
                var pos = corner.offset(cell.pos());
                if (!level.isLoaded(pos) || !level.getBlockState(pos).isAir()
                        || !level.getBlockState(pos.atY(site.getY() - 1)).isSolid()
                        || !level.isUnobstructed(light.state(cell), pos, CollisionContext.empty())) {
                    return false;
                }
            }
            for (var cell : cells) {
                level.setBlock(corner.offset(cell.pos()), light.state(cell), Block.UPDATE_CLIENTS);
            }
            return true;
        }

        static void remove(ServerLevel level, BlockPos site, Light light) {
            var corner = site.offset(-CENTER_X, 0, -CENTER_Z);
            for (var cell : PropCells.cells(level, TEMPLATE)) {
                var pos = corner.offset(cell.pos());
                if (level.getBlockState(pos).equals(light.state(cell))
                        && !(level.getBlockEntity(pos) instanceof Container container && !container.isEmpty())) {
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
    }
}
