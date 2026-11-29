package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/** 荒路客栈与路边藏货处的世界登记：模板、原点、版本和占用的案号。就近整块放置，不走世界生成。 */
final class RoadInns extends SavedData {
    static final Identifier INN = Identifier.parse("meridian_story:road_inn");
    static final Identifier CACHE = Identifier.parse("meridian_story:road_cache");
    static final int VERSION = 1;
    // road_inn 锚点：模板西北下角为原点，前厅朝 +Z。与 handoff 的 grey_models.py 同步。
    static final int INN_WIDTH = 23;
    static final int INN_HEIGHT = 13;
    static final int INN_DEPTH = 19;
    static final int GROUND = 4;
    static final BlockPos ENTRANCE_STEP = new BlockPos(7, 4, 18);
    static final BlockPos FRONT_DOOR = new BlockPos(7, 5, 17);
    static final BlockPos TABLE = new BlockPos(7, 5, 13);
    static final BlockPos BOWL = new BlockPos(7, 6, 13);
    static final BlockPos KEEPER = new BlockPos(7, 5, 12);
    static final BlockPos SEAT = new BlockPos(7, 5, 14);
    static final BlockPos WITNESS = new BlockPos(12, 5, 15);
    static final BlockPos STAFF_A = new BlockPos(3, 5, 14);
    static final BlockPos STAFF_B = new BlockPos(4, 5, 15);
    static final BlockPos BED = new BlockPos(19, 5, 13);
    static final BlockPos BACK_DOOR = new BlockPos(7, 5, 10);
    static final BlockPos YARD = new BlockPos(7, 5, 8);
    static final BlockPos SHED_DOOR = new BlockPos(16, 5, 5);
    static final BlockPos CAPTIVE = new BlockPos(19, 5, 4);
    static final BlockPos HATCH = new BlockPos(4, 4, 7);
    static final List<BlockPos> PACKS = List.of(new BlockPos(3, 1, 3), new BlockPos(6, 1, 3), new BlockPos(9, 1, 3));
    static final BlockPos RUT_START = new BlockPos(11, 4, 0);
    // 前厅：西半边屋内，人站的那一层。
    private static final BoundingBox FRONT_ROOM = new BoundingBox(1, 5, 11, 14, 8, 16);
    // road_cache 锚点：前缘（+Z）朝来路。
    static final int CACHE_SIZE = 7;
    static final int CACHE_HEIGHT = 4;
    static final BlockPos BUNDLE = new BlockPos(3, 1, 1);
    static final BlockPos STAND = new BlockPos(3, 1, 2);
    static final BlockPos RUT_END = new BlockPos(3, 0, 3);
    static final BlockPos APPROACH = new BlockPos(3, 1, 6);
    static final BlockPos BARREL = new BlockPos(5, 1, 3);
    private static final int REUSE = 192;
    private static final int PROBES = 8;
    private static final int DISTANCE = 36;
    private static final int LEVEL_LIMIT = 3;
    private static final int CACHE_NEAR = 12;
    private static final int CACHE_FAR = 28;
    private static final int CACHE_STEP = 4;
    private static final int CACHE_SWAY = 6;

    record Site(BlockPos origin, int version, String caseId) {
        static final Codec<Site> CODEC = RecordCodecBuilder.create(b -> b.group(
                BlockPos.CODEC.fieldOf("origin").forGetter(Site::origin),
                Codec.INT.fieldOf("template_version").forGetter(Site::version),
                Codec.STRING.fieldOf("case").forGetter(Site::caseId)
        ).apply(b, Site::new));

        BlockPos at(BlockPos local) {
            return origin.offset(local);
        }

        boolean inFrontRoom(BlockPos feet) {
            return FRONT_ROOM.isInside(feet.subtract(origin));
        }
    }

    private static final Codec<RoadInns> CODEC = RecordCodecBuilder.create(b -> b.group(
            Site.CODEC.listOf().fieldOf("inns").forGetter(data -> List.copyOf(data.inns.values())),
            Site.CODEC.listOf().optionalFieldOf("caches", List.of()).forGetter(data -> List.copyOf(data.caches.values()))
    ).apply(b, RoadInns::new));
    private static final SavedDataType<RoadInns> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:road_inns"), () -> new RoadInns(List.of(), List.of()), CODEC, null);
    private final Map<BlockPos, Site> inns = new HashMap<>();
    private final Map<BlockPos, Site> caches = new HashMap<>();

    private RoadInns(List<Site> inns, List<Site> caches) {
        inns.forEach(site -> this.inns.put(site.origin(), site));
        caches.forEach(site -> this.caches.put(site.origin(), site));
    }

    static RoadInns get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    Optional<Site> nearby(BlockPos feet) {
        return inns.values().stream().filter(site -> site.origin().closerThan(feet, REUSE))
                .min(Comparator.comparingDouble(site -> feet.distSqr(site.origin())));
    }

    Optional<Site> inn(long origin) {
        return Optional.ofNullable(inns.get(BlockPos.of(origin)));
    }

    Optional<Site> cache(long origin) {
        return Optional.ofNullable(caches.get(BlockPos.of(origin)));
    }

    void assign(Site site, String caseId) {
        inns.put(site.origin(), new Site(site.origin(), site.version(), caseId));
        setDirty();
    }

    void release(long origin, String caseId) {
        inn(origin).filter(site -> site.caseId().equals(caseId)).ifPresent(site -> assign(site, ""));
    }

    void releaseCache(long origin, String caseId) {
        var site = caches.get(BlockPos.of(origin));
        if (site != null && site.caseId().equals(caseId)) {
            caches.put(site.origin(), new Site(site.origin(), site.version(), ""));
            setDirty();
        }
    }

    /** 这一格是别的案（或已收场的案）登记的藏货包或地窖包袱。 */
    boolean claimedBySomeoneElse(BlockPos pos, String caseId) {
        boolean cache = caches.values().stream()
                .anyMatch(site -> site.at(BUNDLE).equals(pos) && !site.caseId().equals(caseId));
        boolean cellar = inns.values().stream()
                .anyMatch(site -> !site.caseId().equals(caseId) && PACKS.stream().anyMatch(pack -> site.at(pack).equals(pos)));
        return cache || cellar;
    }

    /** 玩家前方一圈找一块缓坡干地整平，放一座客栈并登记。 */
    Optional<Site> search(ServerLevel level, BlockPos feet) {
        for (int probe = 0; probe < PROBES; probe++) {
            double angle = Math.TAU * probe / PROBES;
            int x = feet.getX() + (int) Math.round(DISTANCE * Math.cos(angle)) - INN_WIDTH / 2;
            int z = feet.getZ() + (int) Math.round(DISTANCE * Math.sin(angle)) - INN_DEPTH / 2;
            var floor = survey(level, x, z, INN_WIDTH, INN_DEPTH);
            if (floor.isPresent()) {
                var origin = new BlockPos(x, floor.getAsInt() - GROUND, z);
                build(level, INN, origin, INN_HEIGHT);
                var site = new Site(origin, VERSION, "");
                inns.put(origin, site);
                setDirty();
                return Optional.of(site);
            }
        }
        return Optional.empty();
    }

    /** 顺着后院车辙往外找一块平地放藏货处，登记给本案。 */
    Optional<Site> placeCache(ServerLevel level, Site inn, String caseId) {
        var start = inn.at(RUT_START);
        for (int distance = CACHE_NEAR; distance <= CACHE_FAR; distance += CACHE_STEP) {
            for (int sway : new int[] {0, -CACHE_SWAY, CACHE_SWAY}) {
                int x = start.getX() + sway - APPROACH.getX();
                int z = start.getZ() - distance - APPROACH.getZ();
                var floor = survey(level, x, z, CACHE_SIZE, CACHE_SIZE);
                if (floor.isPresent()) {
                    var origin = new BlockPos(x, floor.getAsInt(), z);
                    build(level, CACHE, origin, CACHE_HEIGHT);
                    var site = new Site(origin, VERSION, caseId);
                    caches.put(origin, site);
                    setDirty();
                    return Optional.of(site);
                }
            }
        }
        return Optional.empty();
    }

    private static void build(ServerLevel level, Identifier template, BlockPos origin, int height) {
        // 模板连空气格整块落下；模板顶以上的树冠和土一并清掉，免得悬在屋顶上。
        var structure = level.getStructureManager().get(template).orElseThrow();
        var cells = ((GraveTemplateAccessor) structure).meridianStory$palettes().getFirst().blocks();
        var size = structure.getSize();
        for (int x = 0; x < size.getX(); x++) {
            for (int z = 0; z < size.getZ(); z++) {
                int top = level.getChunkAt(origin.offset(x, 0, z))
                        .getHeight(Heightmap.Types.WORLD_SURFACE, origin.getX() + x, origin.getZ() + z);
                for (int y = top; y >= origin.getY() + height; y--) {
                    var pos = new BlockPos(origin.getX() + x, y, origin.getZ() + z);
                    if (!level.getBlockState(pos).isAir() && level.getBlockEntity(pos) == null) {
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                }
            }
        }
        for (var cell : cells) {
            level.setBlock(origin.offset(cell.pos()), cell.state(), Block.UPDATE_CLIENTS);
        }
    }

    /**
     * 量一块地：地面取各列中位高，单列高差不超过三格；占地内不能有水、岩浆、冰、方块实体，也不碰原版结构。
     * 合格时返回地面高度，模板地面层落在这一层。
     */
    static OptionalInt survey(ServerLevel level, int west, int north, int width, int depth) {
        var border = level.getWorldBorder();
        if (!border.isWithinBounds(west, north) || !border.isWithinBounds(west + width, north + depth)) {
            return OptionalInt.empty();
        }
        int[] ground = new int[width * depth];
        for (int index = 0; index < ground.length; index++) {
            int x = west + index % width;
            int z = north + index / width;
            var pos = new BlockPos.MutableBlockPos(x, top(level, x, z), z);
            while (pos.getY() > level.getMinY() && cover(level.getBlockState(pos))) {
                if (!level.getFluidState(pos).isEmpty()) {
                    return OptionalInt.empty();
                }
                pos.move(0, -1, 0);
            }
            var state = level.getBlockState(pos);
            if (!state.getFluidState().isEmpty() || state.is(BlockTags.ICE)) {
                return OptionalInt.empty();
            }
            ground[index] = pos.getY();
        }
        int[] sorted = ground.clone();
        Arrays.sort(sorted);
        int floor = sorted[ground.length / 2];
        if (Arrays.stream(ground).anyMatch(y -> Math.abs(y - floor) > LEVEL_LIMIT)) {
            return OptionalInt.empty();
        }
        var box = new BoundingBox(west, floor - GROUND, north, west + width - 1, floor + INN_HEIGHT, north + depth - 1);
        for (int x = SectionPos.blockToSectionCoord(west); x <= SectionPos.blockToSectionCoord(west + width); x++) {
            for (int z = SectionPos.blockToSectionCoord(north); z <= SectionPos.blockToSectionCoord(north + depth); z++) {
                var chunk = level.getChunk(x, z);
                if (chunk.getBlockEntitiesPos().stream().anyMatch(box::isInside)
                        || level.structureManager().startsForStructure(chunk.getPos(), structure -> true).stream()
                                .anyMatch(start -> start.getBoundingBox().intersects(box))) {
                    return OptionalInt.empty();
                }
            }
        }
        return OptionalInt.of(floor);
    }

    private static int top(ServerLevel level, int x, int z) {
        return level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))
                .getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
    }

    private static boolean cover(BlockState state) {
        return state.isAir() || state.is(BlockTags.REPLACEABLE) || state.is(BlockTags.REPLACEABLE_BY_TREES)
                || state.is(BlockTags.LOGS) || state.is(BlockTags.FLOWERS);
    }
}
