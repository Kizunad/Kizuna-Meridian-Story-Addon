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
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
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
    // 占地连外扩边离出生点还有三十来格：玩家出生、选出身时站在出生点附近，不会把开局定下的冢址走近作废。
    private static final int FIRST_RADIUS = 64;
    private static final int OUTER_RADIUS = 192;
    /** 连续作废这么多次以后，选址圈每次再往外推一圈。 */
    private static final int VOID_PUSH = 2;
    private static final int PUSH = 128;
    /** 开局最多量这么多块。 */
    private static final int OPENING_SURVEYS = 8;
    /** 开局一块候选等区块最多等这么多刻，过了换下一块。 */
    private static final int OPENING_TIMEOUT = 600;
    static final String KEY = "grave";
    // 每量这么多块候选，选址圈往外推半圈、削填上限放宽一档。每块连坡脚压在 3×3 个区块上。
    private static final int ROUND = 16;
    /** 近处量到这么多块合适的就从里面挑整地最少的。 */
    private static final int PICK = 3;
    /** 看过这么多块候选以后，有一块合适的就定，不再为了更平整的地越找越远。 */
    private static final int PATIENCE = 32;
    /** 守墓人在线时每秒续一次，断了这么多刻就停。 */
    private static final int WANTED = 40;
    private static final int[] LIMITS = {EmbeddedTemplate.GRADE_LIMIT, 12, 16, 20};
    private static final int CHUNK = 16;
    // 占地在 3×3 区块里的西北留边：东西 (48 - 41) / 2，南北 (48 - 36) / 2。坡脚和外圈水检都不出这九块。
    private static final int INSET_X = 3;
    private static final int INSET_Z = 6;
    // 施工每刻推一步，按时间限（见 Paving）：整地一列、落一格查一次表，到时就留到下一刻。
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
            UUIDUtil.CODEC.optionalFieldOf("actor").forGetter(site -> site.actor),
            // 老档没有这一项：老代码定址的下一刻就动工，有冢址的都算已开工。
            Codec.BOOL.optionalFieldOf("started", true).forGetter(site -> site.started)
    ).apply(builder, GraveSite::new));
    static final SavedDataType<GraveSite> TYPE = new SavedDataType<>(TEMPLATE, GraveSite::new, CODEC, null);
    private Optional<BlockPos> base;
    private boolean complete;
    private int version;
    private Optional<UUID> host;
    private Optional<UUID> actor;
    private boolean started;
    /** 新地登记的键：存档里的那一座是 {@link #KEY}；测试各用各的，不碰正式那一座的登记。 */
    private String key = KEY;
    private int cursor;
    /** 只记日志：选址走了几刻；施工以来等区块、排在别处后面没分到额度、真正动了工的各几刻。 */
    private int scoutedTicks;
    private int waitedChunks;
    private int waitedTurn;
    private int workedTicks;
    private FreshGround.Scout<Plot> scout;
    private long wantedUntil = Long.MIN_VALUE;
    private int roundDelay = FIRST_ROUND_DELAY;
    private long nextTick;

    /** 候选环：出生点外 near–far 格。 */
    record Ring(BlockPos center, int near, int far) {
        static Ring around(ServerLevel level) {
            return new Ring(level.getRespawnData().globalPos().pos(), FIRST_RADIUS, OUTER_RADIUS);
        }

        /** 往外推的候选圈：圈满一轮没找到新地就往外一圈。 */
        FreshGround.Rings rings(int voided) {
            int push = voided >= VOID_PUSH ? (voided - VOID_PUSH + 1) * PUSH : 0;
            return new FreshGround.Rings(center, near + push, far + push, ROUND);
        }

        /** 候选点所在区块当中心，占地连坡脚落在它四周的 3×3 区块里。 */
        static BlockPos corner(BlockPos candidate) {
            int chunkX = Math.floorDiv(candidate.getX(), CHUNK);
            int chunkZ = Math.floorDiv(candidate.getZ(), CHUNK);
            return new BlockPos((chunkX - 1) * CHUNK + INSET_X, candidate.getY(), (chunkZ - 1) * CHUNK + INSET_Z);
        }
    }

    /** 西北角在 corner 的冢连坡脚的占地（高度不看）。 */
    static BoundingBox footprint(BlockPos corner) {
        int skirt = EmbeddedTemplate.SKIRT;
        return new BoundingBox(corner.getX() - skirt, 0, corner.getZ() - skirt, corner.getX() + WIDTH + skirt - 1, 0,
                corner.getZ() + DEPTH + skirt - 1);
    }

    private BoundingBox footprint() {
        var corner = base.orElseThrow();
        if (version == LEGACY) {
            return new BoundingBox(corner.getX() - EmbeddedTemplate.SKIRT, 0, corner.getZ() - EmbeddedTemplate.SKIRT,
                    corner.getX() + 25 + EmbeddedTemplate.SKIRT - 1, 0, corner.getZ() + 23 + EmbeddedTemplate.SKIRT - 1);
        }
        return footprint(corner);
    }

    /** 老档迁移：已有冢址的登记进新地登记（建成的、施工中的）。 */
    void footprints(Footprints.Sink sink) {
        if (base.isPresent()) {
            sink.accept(key, footprint(), complete ? FreshGround.State.BUILT
                    : started ? FreshGround.State.BUILDING : FreshGround.State.RESERVED);
        }
    }

    GraveSite() {
        this(Optional.empty(), false /* complete */, VERSION, Optional.empty(), Optional.empty(), false);
    }

    /** 测试用：新地登记用自己的键。 */
    GraveSite(String key) {
        this();
        this.key = key;
    }

    String key() {
        return key;
    }

    /** 测试用：从存档读出来的冢换一个新地登记键。 */
    void rekey(String next) {
        key = next;
    }

    private GraveSite(Optional<BlockPos> base, boolean complete, int version,
                      Optional<UUID> host, Optional<UUID> actor, boolean started) {
        this.started = base.isPresent() && started;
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
            this.started = false;
            setDirty();
        }
    }

    static GraveSite get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    Optional<BlockPos> anchor() {
        return base.filter(ignored -> complete).map(pos -> pos.offset(version == LEGACY ? LEGACY_STONE : STONE));
    }

    /** 冢址已经定死（动了土，不会再作废重选）时碑的位置，不必等盖完；给路引和「江湖」窗指路用。 */
    Optional<BlockPos> located() {
        return base.filter(ignored -> started || complete)
                .map(pos -> pos.offset(version == LEGACY ? LEGACY_STONE : STONE));
    }

    /** 有守墓人在线：接下来 {@link #WANTED} 刻里每刻推一步选址和施工。 */
    void want(ServerLevel level) {
        wantedUntil = level.getGameTime() + WANTED;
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
        visit.ifPresent(guest -> RivalVisit.dismiss(level, guest));
    }

    void advance(ServerLevel level) {
        advance(level, Ring.around(level));
    }

    void advance(ServerLevel level, Ring ring) {
        long tick = level.getGameTime();
        if (complete || opening != null || tick < nextTick) {
            return;
        }
        nextTick = tick + 1;
        var fresh = FreshGround.get(level);
        if (base.isPresent() && !started) {
            // 定址后到开工之间有人走近过（可能动过那块地），作废重选；没有就开工。
            // 登记不在了（老档、或存档对不上）也按没动土重选。
            if (fresh.touched(key) || fresh.claim(key).isEmpty()) {
                String why = fresh.touched(key) ? "有人走近过" : "新地登记里没有它";
                if (fresh.touched(key)) {
                    fresh.discard(key);
                }
                LOGGER.info("剑冢冢址 {} 还没动土，{}，按新地重新选址", base.get().toShortString(), why);
                base = Optional.empty();
                setDirty();
            } else {
                started = true;
                fresh.begin(key, footprint());
                setDirty();
            }
        }
        if (base.isEmpty()) {
            scout(level, ring, tick);
            return;
        }
        build(level, tick);
    }

    private void scout(ServerLevel level, Ring ring, long tick) {
        // 一刻推一步：候选先查是不是新地（不生成区块），是了才申请加载票，等区块在后台备好再量。
        // 近处取改动最少的一块；平整又没有植被的地当场就定。真实地形上 41×36 的山体难得一块全在 8 格削填内：
        // 量得越多放宽一档，先挑平缓的，实在没有再认陡些的。附近都是生成过的地就往外推，推远以后有一块合适的就定。
        scoutedTicks++;
        if (scout == null) {
            var rings = ring.rings(FreshGround.get(level).voided(key));
            var counter = new int[1];
            scout = new FreshGround.Scout<>(rings, level.getSeed() ^ SEQUENCE_SALT,
                    candidate -> footprint(Ring.corner(candidate)),
                    candidate -> {
                        int limit = LIMITS[Math.min(counter[0]++ / ROUND, LIMITS.length - 1)];
                        var corner = Ring.corner(candidate);
                        return shape(level).survey(level, corner.getX(), corner.getZ(), limit) instanceof Plot plot
                                ? Optional.of(plot) : Optional.empty();
                    }, Plot::earthwork, PICK, PATIENCE);
        }
        var found = scout.step(level);
        if (found.isPresent()) {
            LOGGER.info("剑冢定址 {}，整地改动 {} 格，共看 {} 块候选，选址 {} 刻", found.get().origin().toShortString(),
                    found.get().earthwork(), scout.surveyed(), scoutedTicks);
            scout = null;
            claim(level, found.get().origin());
            return;
        }
        if (scout.exhausted()) {
            LOGGER.info("剑冢选址圈推到头也没找到合适的新地，{} 刻后再试；最后一块：{}", roundDelay, scout.last());
            scout = null;
            nextTick = tick + roundDelay;
            roundDelay = Math.min(roundDelay * 2, LAST_ROUND_DELAY);
        }
    }

    private void claim(ServerLevel level, BlockPos origin) {
        base = Optional.of(origin.immutable());
        started = false;
        cursor = 0;
        FreshGround.get(level).reserve(key, footprint(origin));
        setDirty();
    }

    /** 开局定址的活；只在内存里，定完或放弃就清掉。没定完就关服的，重开后按开局以后的选址走。 */
    private Opening opening;

    static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(GraveSite::opening);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var level = server.overworld();
            var site = level.getDataStorage().get(TYPE);
            if (site != null) {
                site.stepOpening(level);
                // 选址、施工都是每刻一小步的活，不能跟着每秒一次的剧情推进走（12-25 走查：919 步拖了十五分钟）。
                if (level.getGameTime() <= site.wantedUntil) {
                    site.advance(level);
                }
            }
        });
    }

    /**
     * 新世界开局、玩家进来之前：在出生点外的候选圈里挑好候选（这时圈里还都是新地，第 1 条 b 款天然满足），
     * 之后每刻推一步，区块由原版在后台备，不在服务端线程上等（12-20：高负载机器上同步量地超过 60 秒，专用服被看门狗判崩）。
     * 定下就登记成已定址未动土；守冢人出身的人等定完址就开工。都不宜就留给开局以后往外找。
     */
    private static void opening(MinecraftServer server) {
        var level = server.overworld();
        if (level.getGameTime() != 0 || !server.getPlayerList().getPlayers().isEmpty()) {
            return;
        }
        var site = get(level);
        if (site.base.isPresent() || site.complete) {
            return;
        }
        site.open(level, Ring.around(level));
    }

    /** 起开局定址（见 {@link #opening}）：当场只挑候选、登记成剧情要生成的地，不取区块。 */
    void open(ServerLevel level, Ring ring) {
        opening = new Opening(level, ring);
    }

    /** 开局定址推一步；没在定址时什么都不做。 */
    void stepOpening(ServerLevel level) {
        if (opening != null && (base.isPresent() || opening.step(level))) {
            opening = null;
        }
    }

    boolean opening() {
        return opening != null;
    }

    /** 开局定址：一次只备一块候选的区块，免得和玩家进服抢生成；量过的里取整地改动最少的。 */
    private final class Opening {
        private final List<BlockPos> corners = new ArrayList<>();
        private int cursor;
        private int waited;
        private int surveyed;
        private int steps;
        private Plot best;

        Opening(ServerLevel level, Ring ring) {
            // 候选要在玩家进来之前认定是新地：单机里玩家随后就到，视距里的区块很快都生成了。
            var fresh = FreshGround.get(level);
            var rings = ring.rings(0);
            var border = level.getWorldBorder();
            for (int sequence = 0; corners.size() < OPENING_SURVEYS && sequence < ROUND * 4; sequence++) {
                var corner = Ring.corner(rings.at(level.getSeed() ^ SEQUENCE_SALT, sequence));
                var box = footprint(corner);
                if (corners.contains(corner) || !border.isWithinBounds(box.minX(), box.minZ())
                        || !border.isWithinBounds(box.maxX(), box.maxZ()) || fresh.unfit(level, box).isPresent()) {
                    continue;
                }
                fresh.surveying(level, box);
                corners.add(corner);
            }
        }

        /** 推一步；定了址或候选都看完了返回真。 */
        boolean step(ServerLevel level) {
            steps++;
            if (!StoryTemplates.ready(TEMPLATE)) {
                return false;
            }
            if (cursor < corners.size()) {
                var corner = corners.get(cursor);
                var box = footprint(corner);
                if (!usable(level, box)) {
                    next();
                    return false;
                }
                boolean loaded = Paving.ready(level, box);
                var structure = loaded ? FreshGround.structuresNow(level, box) : null;
                if (structure == null) {
                    if (++waited >= OPENING_TIMEOUT) {
                        next();
                    }
                    return false;
                }
                next();
                surveyed++;
                if (structure.isEmpty()
                        && shape(level).survey(level, corner.getX(), corner.getZ(), LIMITS[1]) instanceof Plot plot
                        && (best == null || plot.earthwork() < best.earthwork())) {
                    best = plot;
                }
                if (cursor < corners.size() && (best == null || best.earthwork() > 0)) {
                    return false;
                }
            }
            if (best != null && usable(level, footprint(best.origin()))) {
                LOGGER.info("剑冢开局定址 {}，整地改动 {} 格，量了 {} 块，{} 刻", best.origin().toShortString(),
                        best.earthwork(), surveyed, steps);
                claim(level, best.origin());
            } else {
                LOGGER.info("剑冢开局量了 {} 块都不宜，{} 刻，留给开局以后往外找", surveyed, steps);
            }
            return true;
        }

        private void next() {
            cursor++;
            waited = 0;
        }

        /**
         * 候选开服时已认定是新地，这里只看之后有没有人走近、有没有被别的剧情建筑占去：同定址以后的规矩。
         * 不看 InhabitedTime：玩家站在出生点，128 格内的区块就都有了。
         */
        private boolean usable(ServerLevel level, BoundingBox box) {
            return !FreshGround.near(level, box) && FreshGround.get(level).overlap(box, key).isEmpty();
        }
    }

    Optional<BlockPos> base() {
        return base;
    }

    boolean started() {
        return started;
    }

    private Groundwork.TreeSweep trees;
    private boolean treesFelled;

    private void build(ServerLevel level, long tick) {
        // 先整地再落模板。重读存档后从头再整一遍，已平的列不再改动；只有方块实体会让施工停下等它移走。
        // 每刻按时间限铺：做一列、落一格查一次表，到时就留到下一刻接着做。
        var origin = base.orElseThrow();
        // 先备好占地、收坡圈和四周树冠伸得到的区块（加载票续上，等后台生成），铺设步里不取区块、不生成区块。
        int margin = GroundSettings.current().treeMargin();
        if (!Paving.ready(level, Groundwork.hold(footprint()))) {
            waitedChunks++;
            nextTick = tick + 1;
            return;
        }
        var shape = shape(level);
        var columns = shape.columns();
        var cells = shape.cells();
        int total = columns.size() + cells.size();
        int before = cursor;
        boolean felling = cursor == 0 && !treesFelled;
        var lease = Paving.lease(level.getServer());
        try {
            // 整地前先把占地外扩 margin 格里的树整棵砍掉，同药崖、山洞（PropSites）：整地削列会削掉树干或树冠，留半截树。
            // 只记在内存里：重读存档后从头整地时再砍一遍，已经砍掉的找不到树，很快过去。
            if (felling) {
                if (trees == null) {
                    trees = new Groundwork.TreeSweep(footprint(), margin);
                }
                if (!trees.step(level, lease)) {
                    nextTick = tick + 1;
                    return;
                }
                trees = null;
                treesFelled = true;
            }
            while (cursor < total && (!lease.expired()
                    || cursor > columns.size() && Paving.holds(cells.get(cursor - columns.size() - 1), cells.get(cursor - columns.size())))) {
                boolean done = cursor < columns.size() ? shape.grade(level, origin, columns.get(cursor))
                        : EmbeddedTemplate.place(level, origin, cells.get(cursor - columns.size()));
                if (!done) {
                    nextTick = tick + RETRY_DELAY;
                    return;
                }
                cursor++;
            }
        } finally {
            lease.close();
            if (cursor > before || felling) {
                workedTicks++;
            } else {
                waitedTurn++;
            }
        }
        if (cursor == total) {
            complete = true;
            FreshGround.get(level).built(key, footprint());
            setDirty();
            LOGGER.info("剑冢建成 {}，第 {} 刻；动工 {} 刻，等区块 {} 刻，排队 {} 刻", origin.toShortString(), tick,
                    workedTicks, waitedChunks, waitedTurn);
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
        return reserve(level, northWest, EmbeddedTemplate.GRADE_LIMIT);
    }

    /** 同 {@link #reserve(ServerLevel, BlockPos)}，单列削填上限由调用方给（选址放宽后的档）。 */
    Survey reserve(ServerLevel level, BlockPos northWest, int limit) {
        if (base.isPresent()) {
            return new Unfit("冢址已定");
        }
        var survey = shape(level).survey(level, northWest.getX(), northWest.getZ(), limit);
        if (survey instanceof Plot plot) {
            // 调试指令指定的地：不查新地，直接开工。
            base = Optional.of(plot.origin());
            started = true;
            cursor = 0;
            FreshGround.get(level).begin(key, footprint(plot.origin()));
            setDirty();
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
