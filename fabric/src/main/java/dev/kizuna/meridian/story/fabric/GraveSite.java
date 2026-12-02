package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.fabric.MeridianCommands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.story.fabric.EmbeddedTemplate.Plot;
import dev.kizuna.meridian.story.fabric.EmbeddedTemplate.Survey;
import dev.kizuna.meridian.story.fabric.EmbeddedTemplate.Unfit;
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
    // 第二版是用户搭的「养父的剑冢」：41×21×36 自带山体，墓碑在山腰石台上朝西，碑前点着灰蜡烛。
    // STONE 是碑身中间那块錾制深板岩（站立高度），GUEST 是碑前五格的石台。
    static final BlockPos STONE = new BlockPos(20, 6, 17);
    static final BlockPos GUEST = new BlockPos(15, 6, 17);
    static final int WIDTH = 41;
    static final int DEPTH = 36;
    static final int HEIGHT = 21;
    // 第一版（25×8×23 平地冢）的碑和来客站位；老档已建成的照旧用。
    static final BlockPos LEGACY_STONE = new BlockPos(12, 1, 10);
    static final BlockPos LEGACY_GUEST = new BlockPos(12, 1, 15);
    private static final int LEGACY = 1;
    private static final int FIRST_RADIUS = 48;
    private static final int OUTER_RADIUS = 192;
    // 一轮比较的候选块数。每块连坡脚压在 3×3 个区块上，一轮最多加载 144 个区块。
    private static final int ROUND = 16;
    private static final int[] LIMITS = {EmbeddedTemplate.GRADE_LIMIT, 12, 16, 20};
    private static final int CHUNK = 16;
    // 占地在 3×3 区块里的西北留边：东西 (48 - 41) / 2，南北 (48 - 36) / 2。坡脚和外圈水检都不出这九块。
    private static final int INSET_X = 3;
    private static final int INSET_Z = 6;
    // 施工跟着守冢逻辑每 20 刻推一步：一步整 384 列、落 1024 格，新冢约 13 步（十几秒）建完。
    private static final int COLUMNS_PER_STEP = 384;
    private static final int BATCH = 1024;
    private static final int VERSION = 2;
    private static final int RETRY_DELAY = 200;
    // 一轮落空后先隔 10 秒再量，之后每轮间隔翻倍，最长 20 分钟。
    private static final int FIRST_ROUND_DELAY = 200;
    private static final int LAST_ROUND_DELAY = 24000;
    private static final long SEQUENCE_SALT = 0x9E3779B9L;
    private static final Codec<GraveSite> CODEC = RecordCodecBuilder.create(builder -> builder.group(
            BlockPos.CODEC.optionalFieldOf("north_west").forGetter(site -> site.base),
            Codec.BOOL.fieldOf("complete").forGetter(site -> site.complete),
            Codec.intRange(LEGACY, VERSION).fieldOf("template_version").forGetter(site -> site.version),
            UUIDUtil.CODEC.optionalFieldOf("host").forGetter(site -> site.host),
            UUIDUtil.CODEC.optionalFieldOf("actor").forGetter(site -> site.actor)
    ).apply(builder, GraveSite::new));
    static final SavedDataType<GraveSite> TYPE = new SavedDataType<>(TEMPLATE, GraveSite::new, CODEC, null);
    private Optional<BlockPos> base;
    private boolean complete;
    private int version;
    private Optional<UUID> host;
    private Optional<UUID> actor;
    private int cursor;
    private int surveyed;
    private Plot best;
    private int roundDelay = FIRST_ROUND_DELAY;
    private long nextTick;

    /** 候选环：出生点外 near–far 格。 */
    record Ring(BlockPos center, int near, int far) {
        static Ring around(ServerLevel level) {
            return new Ring(level.getRespawnData().globalPos().pos(), FIRST_RADIUS, OUTER_RADIUS);
        }

        BlockPos corner(long seed, int sequence) {
            var random = RandomSource.create(seed ^ Integer.toUnsignedLong(sequence) * SEQUENCE_SALT);
            double angle = random.nextDouble() * Math.TAU;
            int radius = random.nextIntBetweenInclusive(near, far);
            int x = center.getX() + (int) Math.round(Math.cos(angle) * radius);
            int z = center.getZ() + (int) Math.round(Math.sin(angle) * radius);
            // 候选点所在区块当中心，占地连坡脚落在它四周的 3×3 区块里。
            int chunkX = Math.floorDiv(x, CHUNK);
            int chunkZ = Math.floorDiv(z, CHUNK);
            return new BlockPos((chunkX - 1) * CHUNK + INSET_X, center.getY(), (chunkZ - 1) * CHUNK + INSET_Z);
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
        this.version = version;
        if (version == LEGACY && !complete) {
            // 第一版没建完的老档：旧模板已换掉，弃掉旧址按新冢重新选；已整过的那片地留着不管。
            LOGGER.info("旧剑冢未建完 {}，按新冢重新选址", base.map(BlockPos::toShortString).orElse("未定址"));
            this.base = Optional.empty();
            this.version = VERSION;
            setDirty();
        }
    }

    static GraveSite get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    Optional<BlockPos> anchor() {
        return base.filter(ignored -> complete).map(pos -> pos.offset(version == LEGACY ? LEGACY_STONE : STONE));
    }

    BlockPos guest() {
        return base.orElseThrow().offset(version == LEGACY ? LEGACY_GUEST : GUEST);
    }

    int version() {
        return version;
    }

    @Override
    public String toString() {
        return "GraveSite[" + base.map(BlockPos::toShortString).orElse("未定址") + (complete ? " 已建成" : " 施工中")
                + " 版本 " + version + " 席位 " + host + " 来客 " + actor + "]";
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

    /** 席位上正候着这位来客时给出冢主。 */
    Optional<UUID> hosting(UUID visit) {
        return actor.filter(visit::equals).flatMap(ignored -> host);
    }

    void release(ServerLevel level, UUID owner) {
        if (host.filter(owner::equals).isEmpty()) {
            return;
        }
        // 先让出席位再收走来客，收走时的移除事件就不当成他在场被清掉。
        var visit = actor;
        host = Optional.empty();
        actor = Optional.empty();
        setDirty();
        level.getChunkAt(guest());
        visit.ifPresent(guest -> HumanoidVisitors.depart(level, guest));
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
        // 真实地形上 41×36 的山体难得一块全在 8 格削填内：每落空一轮放宽一档，先挑平缓的，实在没有再认陡些的。
        int limit = LIMITS[Math.min(surveyed / ROUND, LIMITS.length - 1)];
        var corner = ring.corner(level.getSeed(), surveyed++);
        var survey = shape(level).survey(level, corner.getX(), corner.getZ(), limit);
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
            LOGGER.info("剑冢选址这一轮 {} 块按削填 {} 格都不宜，{} 刻后再试；最后一块 {}：{}", ROUND, limit, roundDelay,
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
        var shape = shape(level);
        var columns = shape.columns();
        if (cursor < columns.size()) {
            int end = Math.min(cursor + COLUMNS_PER_STEP, columns.size());
            for (; cursor < end; cursor++) {
                if (!shape.grade(level, origin, columns.get(cursor))) {
                    nextTick = tick + RETRY_DELAY;
                    return;
                }
            }
            return;
        }
        var cells = shape.cells();
        int total = columns.size() + cells.size();
        int end = Math.min(cursor + BATCH, total);
        for (; cursor < end; cursor++) {
            if (!EmbeddedTemplate.place(level, origin, cells.get(cursor - columns.size()))) {
                nextTick = tick + RETRY_DELAY;
                return;
            }
        }
        if (cursor == total) {
            complete = true;
            setDirty();
            LOGGER.info("剑冢建成 {}，第 {} 刻", origin.toShortString(), tick);
        }
    }

    static EmbeddedTemplate shape(ServerLevel level) {
        var shape = EmbeddedTemplate.of(level, TEMPLATE);
        if (shape.width != WIDTH || shape.depth != DEPTH || shape.height != HEIGHT) {
            throw new IllegalStateException("剑冢模板尺寸 " + shape.width + "×" + shape.height + "×" + shape.depth
                    + " 与代码里的 " + WIDTH + "×" + HEIGHT + "×" + DEPTH + " 不符");
        }
        return shape;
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
        return shape(level).survey(level, west, north);
    }

    static boolean cover(BlockState state) {
        return EmbeddedTemplate.cover(state);
    }
}
