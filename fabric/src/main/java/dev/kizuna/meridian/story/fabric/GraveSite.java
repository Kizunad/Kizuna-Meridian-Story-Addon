package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.fabric.MeridianCommands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class GraveSite extends SavedData {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    static final Identifier TEMPLATE = Identifier.parse("meridian_story:sword_grave");
    static final BlockPos STONE = new BlockPos(12, 1, 10);
    static final BlockPos GUEST = new BlockPos(12, 1, 15);
    static final int WIDTH = 25;
    static final int DEPTH = 23;
    static final int HEIGHT = 8;
    // 单列最多削去或填起的格数，超过就算这块地高差太大。
    static final int GRADE_LIMIT = 8;
    private static final int COLUMNS = WIDTH * DEPTH;
    private static final int FIRST_RADIUS = 32;
    private static final int OUTER_RADIUS = 192;
    // 一轮比较的候选块数。每块正好压在 2×2 个区块上，一轮最多加载 64 个区块。
    private static final int ROUND = 16;
    private static final int CHUNK = 16;
    // 占地在 2×2 区块里的西北留边：东西 (32 - 25) / 2，南北 (32 - 23) / 2。外圈水检和结构留边都不出这四块。
    private static final int INSET_X = 3;
    private static final int INSET_Z = 4;
    private static final int STRUCTURE_MARGIN = 3;
    private static final int COLUMNS_PER_TICK = 48;
    private static final int BATCH = 128;
    private static final int VERSION = 1;
    private static final int RETRY_DELAY = 200;
    // 一轮落空后先隔 10 秒再量，之后每轮间隔翻倍，最长 20 分钟。
    private static final int FIRST_ROUND_DELAY = 200;
    private static final int LAST_ROUND_DELAY = 24000;
    private static final long SEQUENCE_SALT = 0x9E3779B9L;
    // 整地时可以清掉、量地面时跳过的天然覆盖物：草、花、灌木、雪层、树叶、原木和农作物以外的野生植物。
    private static final List<TagKey<Block>> COVER_TAGS = List.of(BlockTags.REPLACEABLE,
            BlockTags.REPLACEABLE_BY_TREES, BlockTags.REPLACEABLE_BY_MUSHROOMS, BlockTags.LOGS, BlockTags.FLOWERS);
    private static final Set<Block> COVER_BLOCKS = Set.of(Blocks.CACTUS, Blocks.SUGAR_CANE, Blocks.BAMBOO,
            Blocks.BAMBOO_SAPLING, Blocks.SWEET_BERRY_BUSH, Blocks.PUMPKIN, Blocks.MELON, Blocks.COCOA,
            Blocks.MOSS_CARPET, Blocks.PALE_HANGING_MOSS, Blocks.MUSHROOM_STEM);
    private static final Codec<GraveSite> CODEC = RecordCodecBuilder.create(builder -> builder.group(
            BlockPos.CODEC.optionalFieldOf("north_west").forGetter(site -> site.base),
            Codec.BOOL.fieldOf("complete").forGetter(site -> site.complete),
            Codec.intRange(VERSION, VERSION).fieldOf("template_version").forGetter(site -> VERSION),
            UUIDUtil.CODEC.optionalFieldOf("host").forGetter(site -> site.host),
            UUIDUtil.CODEC.optionalFieldOf("actor").forGetter(site -> site.actor)
    ).apply(builder, GraveSite::new));
    static final SavedDataType<GraveSite> TYPE = new SavedDataType<>(TEMPLATE, GraveSite::new, CODEC, null);
    private Optional<BlockPos> base;
    private boolean complete;
    private Optional<UUID> host;
    private Optional<UUID> actor;
    private int cursor;
    private int surveyed;
    private Plot best;
    private int roundDelay = FIRST_ROUND_DELAY;
    private long nextTick;
    private List<StructureBlockInfo> blocks;

    /** 选址结果：要么是一块可整的地，要么是不宜的原因。 */
    sealed interface Survey { }

    /** 可整的地：西北角落在冢底那一层，改动格数越少越好。 */
    record Plot(BlockPos origin, int earthwork) implements Survey { }

    record Unfit(String reason) implements Survey { }

    /** 候选环：出生点外 near–far 格。 */
    record Ring(BlockPos center, int near, int far) {
        static Ring around(ServerLevel level) {
            return new Ring(level.getRespawnData().globalPos().pos(), FIRST_RADIUS, OUTER_RADIUS);
        }

        BlockPos corner(long seed, int sequence) {
            // 候选点就近对齐到区块角，占地落在这个角四周的 2×2 区块里。
            var random = RandomSource.create(seed ^ Integer.toUnsignedLong(sequence) * SEQUENCE_SALT);
            double angle = random.nextDouble() * Math.TAU;
            int radius = random.nextIntBetweenInclusive(near, far);
            int x = center.getX() + (int) Math.round(Math.cos(angle) * radius);
            int z = center.getZ() + (int) Math.round(Math.sin(angle) * radius);
            int cornerX = Math.floorDiv(x + CHUNK / 2, CHUNK) * CHUNK;
            int cornerZ = Math.floorDiv(z + CHUNK / 2, CHUNK) * CHUNK;
            return new BlockPos(cornerX - CHUNK + INSET_X, center.getY(), cornerZ - CHUNK + INSET_Z);
        }
    }

    GraveSite() {
        this(Optional.empty(), false /* complete */, VERSION, Optional.empty(), Optional.empty());
    }

    private GraveSite(Optional<BlockPos> base, boolean complete, int version,
                      Optional<UUID> host, Optional<UUID> actor) {
        this.host = host;
        this.actor = actor;
        this.base = base;
        this.complete = complete;
    }

    static GraveSite get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    Optional<BlockPos> anchor() {
        return base.filter(ignored -> complete).map(pos -> pos.offset(STONE));
    }

    BlockPos guest() {
        return base.orElseThrow().offset(GUEST);
    }

    boolean receive(ServerLevel level, UUID owner, UUID visit) {
        // 重新打开世界时，离线玩家占用的席位也可释放，尚未结算的签仍随本人保存。
        if (host.isPresent() && level.getServer().getPlayerList().getPlayer(host.get()) == null) {
            release(level, host.get());
        }
        if (host.isPresent()) {
            return host.get().equals(owner) && actor.filter(visit::equals).isPresent();
        }
        host = Optional.of(owner);
        actor = Optional.of(visit);
        setDirty();
        return true;
    }

    void release(ServerLevel level, UUID owner) {
        if (host.filter(owner::equals).isEmpty()) {
            return;
        }
        level.getChunkAt(guest());
        actor.ifPresent(visit -> HumanoidVisitors.depart(level, visit));
        host = Optional.empty();
        actor = Optional.empty();
        setDirty();
    }

    void advance(ServerLevel level) {
        advance(level, Ring.around(level));
    }

    void advance(ServerLevel level, Ring ring) {
        long tick = level.getGameTime();
        if (complete || tick < nextTick) {
            return;
        }
        nextTick = tick + 1;
        if (base.isEmpty()) {
            scout(level, ring, tick);
            return;
        }
        build(level, tick);
    }

    private void scout(ServerLevel level, Ring ring, long tick) {
        // 一刻量一块，量满一轮取改动最少的一块；平整又没有植被的地当场就定。整轮落空就拉长间隔再来。
        var corner = ring.corner(level.getSeed(), surveyed++);
        var survey = survey(level, corner.getX(), corner.getZ());
        if (survey instanceof Plot plot && (best == null || plot.earthwork() < best.earthwork())) {
            best = plot;
        }
        boolean roundOver = surveyed % ROUND == 0;
        if (best != null && (roundOver || best.earthwork() == 0)) {
            LOGGER.info("剑冢定址 {}，整地改动 {} 格，共量 {} 块", best.origin().toShortString(), best.earthwork(), surveyed);
            claim(best.origin());
            return;
        }
        if (roundOver) {
            LOGGER.info("剑冢选址这一轮 {} 块都不宜，{} 刻后再试；最后一块 {}：{}", ROUND, roundDelay,
                    corner.toShortString(), survey);
            nextTick = tick + roundDelay;
            roundDelay = Math.min(roundDelay * 2, LAST_ROUND_DELAY);
        }
    }

    private void claim(BlockPos origin) {
        base = Optional.of(origin.immutable());
        cursor = 0;
        setDirty();
    }

    private void build(ServerLevel level, long tick) {
        // 先整地再落模板。重读存档后从头再整一遍，已平的列不再改动；只有方块实体会让施工停下等它移走。
        var origin = base.orElseThrow();
        if (cursor < COLUMNS) {
            int end = Math.min(cursor + COLUMNS_PER_TICK, COLUMNS);
            for (; cursor < end; cursor++) {
                if (!grade(level, origin.offset(cursor % WIDTH, 0, cursor / WIDTH))) {
                    nextTick = tick + RETRY_DELAY;
                    return;
                }
            }
            return;
        }
        var cells = template(level);
        int total = COLUMNS + cells.size();
        int end = Math.min(cursor + BATCH, total);
        for (; cursor < end; cursor++) {
            var cell = cells.get(cursor - COLUMNS);
            var pos = origin.offset(cell.pos());
            if (cell.state().equals(level.getBlockState(pos))) {
                continue;
            }
            if (level.getBlockEntity(pos) != null) {
                nextTick = tick + RETRY_DELAY;
                return;
            }
            level.setBlock(pos, cell.state(), Block.UPDATE_CLIENTS);
        }
        if (cursor == total) {
            complete = true;
            setDirty();
        }
    }

    private static boolean grade(ServerLevel level, BlockPos floor) {
        // 冢底以上清空到列顶；冢底以下的空洞和植被用泥土填实，最多填到限深。冢底这一格由模板地面替换。
        int top = level.getChunkAt(floor).getHeight(Heightmap.Types.WORLD_SURFACE, floor.getX(), floor.getZ());
        var pos = new BlockPos.MutableBlockPos();
        for (int y = top; y > floor.getY(); y--) {
            pos.set(floor.getX(), y, floor.getZ());
            if (level.getBlockState(pos).isAir()) {
                continue;
            }
            if (level.getBlockEntity(pos) != null) {
                return false;
            }
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        for (int depth = 1; depth <= GRADE_LIMIT; depth++) {
            pos.set(floor.getX(), floor.getY() - depth, floor.getZ());
            var state = level.getBlockState(pos);
            if (!cover(state)) {
                break;
            }
            if (level.getBlockEntity(pos) != null) {
                return false;
            }
            level.setBlock(pos, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        return true;
    }

    private List<StructureBlockInfo> template(ServerLevel level) {
        if (blocks == null) {
            var structure = level.getStructureManager().get(TEMPLATE).orElseThrow();
            var palettes = ((GraveTemplateAccessor) structure).meridianStory$palettes();
            blocks = palettes.getFirst().blocks().stream()
                    .sorted(Comparator.comparingInt(cell -> cell.pos().getY()))
                    .toList();
        }
        return blocks;
    }

    static void registerCommand() {
        MeridianCommands.register(MeridianCommands.Branch.DEBUG, "grave", MeridianCommands.GAMEMASTER,
                (node, registry) -> node.then(Commands.literal("reserve")
                        .then(Commands.argument("north_west", BlockPosArgument.blockPos())
                                .executes(context -> reserveAt(context.getSource(),
                                        BlockPosArgument.getLoadedBlockPos(context, "north_west"))))));
    }

    private static int reserveAt(CommandSourceStack source, BlockPos northWest) {
        // 冢址已定和地面不宜分开报；不宜时说清是哪一条不过。高度按整地取的冢底，不看参数里的 y。
        var level = source.getLevel();
        if (level != level.getServer().overworld()) {
            source.sendFailure(Component.literal("只能在主世界预留冢址"));
            return 0;
        }
        var site = get(level);
        if (site.base.isPresent()) {
            String state = site.complete ? "已建成" : "施工中";
            source.sendFailure(Component.literal("冢址已定：" + site.base.get().toShortString() + "，" + state));
            return 0;
        }
        return switch (site.reserve(level, northWest)) {
            case Unfit unfit -> {
                source.sendFailure(Component.literal("地面不宜：" + unfit.reason()));
                yield 0;
            }
            case Plot plot -> {
                String claimed = "已预留冢址 " + plot.origin().toShortString() + "，整地改动 " + plot.earthwork() + " 格";
                source.sendSuccess(() -> Component.literal(claimed), false /* broadcastToOps */);
                yield 1;
            }
        };
    }

    Survey reserve(ServerLevel level, BlockPos northWest) {
        if (base.isPresent()) {
            return new Unfit("冢址已定");
        }
        var survey = survey(level, northWest.getX(), northWest.getZ());
        if (survey instanceof Plot plot) {
            claim(plot.origin());
        }
        return survey;
    }

    static Survey survey(ServerLevel level, int west, int north) {
        // 冢底取各列地面的中位高。水、岩浆、冰、方块实体、原版结构和单列高差过大都直接排除，其余按改动格数比。
        var border = level.getWorldBorder();
        if (!border.isWithinBounds(west - 1, north - 1) || !border.isWithinBounds(west + WIDTH, north + DEPTH)) {
            return new Unfit("超出世界边界");
        }
        var chunks = chunks(level, west, north);
        int[] ground = new int[COLUMNS];
        for (int index = 0; index < COLUMNS; index++) {
            ground[index] = ground(level, west + index % WIDTH, north + index / WIDTH);
        }
        int[] sorted = ground.clone();
        Arrays.sort(sorted);
        int floor = sorted[COLUMNS / 2];
        if (level.isOutsideBuildHeight(floor - 1) || level.isOutsideBuildHeight(floor + HEIGHT)) {
            return new Unfit("冢底 y=" + floor + " 超出建筑高度");
        }
        int earthwork = 0;
        for (int index = 0; index < COLUMNS; index++) {
            var column = new BlockPos(west + index % WIDTH, floor, north + index / WIDTH);
            if (ground[index] - floor > GRADE_LIMIT) {
                return new Unfit("凸起过高：" + column.toShortString() + " 处地面 y=" + ground[index]);
            }
            var wet = soaked(level, column);
            if (wet.isPresent()) {
                return new Unfit("有水、岩浆或冰：" + wet.get().toShortString());
            }
            int filled = filled(level, column);
            if (filled > GRADE_LIMIT) {
                return new Unfit("凹处过深：" + column.toShortString() + " 以下超过 " + GRADE_LIMIT + " 格");
            }
            earthwork += cleared(level, column) + filled;
        }
        var seep = flank(level, west, north, floor);
        if (seep.isPresent()) {
            return new Unfit("紧邻占地有水、岩浆或冰：" + seep.get().toShortString());
        }
        var box = new BoundingBox(west, floor - GRADE_LIMIT, north,
                west + WIDTH - 1, floor + HEIGHT + GRADE_LIMIT, north + DEPTH - 1);
        var occupant = occupant(level, chunks, box);
        if (occupant.isPresent()) {
            return new Unfit(occupant.get());
        }
        return new Plot(new BlockPos(west, floor, north), earthwork);
    }

    private static List<LevelChunk> chunks(ServerLevel level, int west, int north) {
        // 占地连外圈一格所压的区块；对齐过的候选块正好四块。
        var chunks = new ArrayList<LevelChunk>();
        for (int x = SectionPos.blockToSectionCoord(west - 1); x <= SectionPos.blockToSectionCoord(west + WIDTH); x++) {
            for (int z = SectionPos.blockToSectionCoord(north - 1);
                 z <= SectionPos.blockToSectionCoord(north + DEPTH); z++) {
                chunks.add(level.getChunk(x, z));
            }
        }
        return chunks;
    }

    private static int ground(ServerLevel level, int x, int z) {
        // 从列顶往下跳过树、草、雪层和水，第一格实地就是这一列的地面。
        var pos = new BlockPos.MutableBlockPos(x, top(level, x, z), z);
        while (pos.getY() >= level.getMinY() && cover(level.getBlockState(pos))) {
            pos.move(0, -1, 0);
        }
        return pos.getY();
    }

    private static Optional<BlockPos> soaked(ServerLevel level, BlockPos floor) {
        // 从列顶查到填方底下垫着的那格实地：要清的、要填的和垫底的格子里都不能有水、岩浆或冰。
        int top = Math.max(top(level, floor.getX(), floor.getZ()), floor.getY());
        var pos = floor.mutable().setY(top);
        for (; pos.getY() >= floor.getY() - GRADE_LIMIT - 1; pos.move(0, -1, 0)) {
            var state = level.getBlockState(pos);
            if (wet(state)) {
                return Optional.of(pos.immutable());
            }
            if (pos.getY() < floor.getY() && !cover(state)) {
                break;
            }
        }
        return Optional.empty();
    }

    private static int cleared(ServerLevel level, BlockPos floor) {
        // 冢底以上的非空气格都要清掉：削下的土、树和植被都算。
        var pos = floor.mutable();
        int cells = 0;
        for (int y = top(level, floor.getX(), floor.getZ()); y > floor.getY(); y--) {
            if (!level.getBlockState(pos.setY(y)).isAir()) {
                cells++;
            }
        }
        return cells;
    }

    private static int filled(ServerLevel level, BlockPos floor) {
        // 冢底以下的空气和植被都要填实，直到碰到地面；最多数到限深加一格。
        var pos = floor.mutable().move(0, -1, 0);
        int cells = 0;
        while (cells <= GRADE_LIMIT && cover(level.getBlockState(pos))) {
            cells++;
            pos.move(0, -1, 0);
        }
        return cells;
    }

    private static Optional<BlockPos> flank(ServerLevel level, int west, int north, int floor) {
        // 占地外圈一格：削开的土壁旁边有水或岩浆会灌进冢里。
        var pos = new BlockPos.MutableBlockPos();
        for (int x = west - 1; x <= west + WIDTH; x++) {
            for (int z = north - 1; z <= north + DEPTH; z++) {
                boolean inside = x >= west && x < west + WIDTH && z >= north && z < north + DEPTH;
                if (inside) {
                    continue;
                }
                for (int y = top(level, x, z); y > floor; y--) {
                    if (wet(level.getBlockState(pos.set(x, y, z)))) {
                        return Optional.of(pos.immutable());
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<String> occupant(ServerLevel level, List<LevelChunk> chunks, BoundingBox box) {
        // 占地连上下整地范围：不压方块实体；原版结构的外框连留边都不能碰到。
        var margin = box.inflatedBy(STRUCTURE_MARGIN);
        var structures = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        for (var chunk : chunks) {
            for (var pos : chunk.getBlockEntitiesPos()) {
                if (box.isInside(pos)) {
                    var name = level.getBlockState(pos).getBlock().getName().getString();
                    return Optional.of("有方块实体：" + pos.toShortString() + " " + name);
                }
            }
            for (var start : level.structureManager().startsForStructure(chunk.getPos(), structure -> true)) {
                if (start.getBoundingBox().intersects(margin)) {
                    return Optional.of("压到原版结构：" + structures.getKey(start.getStructure()));
                }
            }
        }
        return Optional.empty();
    }

    private static int top(ServerLevel level, int x, int z) {
        // 区块未载入时高度图只给世界底，这里按区块取，会顺带载入。
        return level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))
                .getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
    }

    static boolean cover(BlockState state) {
        return state.isAir() || COVER_BLOCKS.contains(state.getBlock()) || COVER_TAGS.stream().anyMatch(state::is);
    }

    private static boolean wet(BlockState state) {
        return !state.getFluidState().isEmpty() || state.is(BlockTags.ICE);
    }
}
