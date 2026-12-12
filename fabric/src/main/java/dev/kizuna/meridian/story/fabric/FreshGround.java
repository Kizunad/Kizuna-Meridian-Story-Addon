package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 剧情建筑只落在没生成过的地上（用户 12-02：「这些剧情带建筑的，只能在没有刷新过的地形里生成，不然会顶建筑」）。
 *
 * <p>一块地能用，要同时满足：
 * <ol>
 *   <li>占地连外扩 {@link #MARGIN} 格压到的每块区块，在这次量地之前没生成过（内存里没有到 FULL 的，磁盘上也没有到 FULL 的）；
 *       剧情自己量地时第一次生成出来的区块记在 {@link #story} 里，之后再量、再建都还算新地。</li>
 *   <li>这些区块的 InhabitedTime 是 0（玩家没在附近待过）；定址以后到开工之前有人走近过的，作废重选（{@link #touched}）。</li>
 *   <li>不压原版结构（村庄、Wild-Houses 都在原版结构系统里），也不压别的剧情建筑（全局登记 {@link #claims}）。</li>
 * </ol>
 * 都只在服务端刻里调；判断新地只读区块状态，不生成区块。
 */
final class FreshGround extends SavedData {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    /** 占地外每边至少留这么多格。 */
    static final int MARGIN = 8;
    /** 定址到开工之间，有人走到外框这么近就作废。 */
    static final int TOUCH = 16;
    /** 选址圈往外推的上限（格）。 */
    static final int MAX_RADIUS = 6000;
    private static final int VERSION = 1;
    private static final int WATCH_INTERVAL = 20;
    private static final String STATUS = "Status";
    private static final String INHABITED = "InhabitedTime";

    /** 一块区块：没生成过、剧情量地生成的而且没人去过、用过（生成过或有人去过）。 */
    enum Ground { FRESH, STORY, USED }

    /** 登记的一处：已定址未动土、施工中、已建成。 */
    enum State { RESERVED, BUILDING, BUILT }

    record Claim(BoundingBox box, State state, boolean touched) {
        static final Codec<Claim> CODEC = RecordCodecBuilder.create(b -> b.group(
                BoundingBox.CODEC.fieldOf("box").forGetter(Claim::box),
                Codec.STRING.xmap(State::valueOf, State::name).fieldOf("state").forGetter(Claim::state),
                Codec.BOOL.optionalFieldOf("touched", false).forGetter(Claim::touched)
        ).apply(b, Claim::new));
    }

    private static final Codec<FreshGround> CODEC = RecordCodecBuilder.create(b -> b.group(
            Codec.LONG.listOf().fieldOf("story").forGetter(data -> List.copyOf(data.story)),
            Codec.unboundedMap(Codec.STRING, Claim.CODEC).fieldOf("claims").forGetter(data -> data.claims),
            Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("voided", Map.of())
                    .forGetter(data -> data.voided),
            Codec.INT.fieldOf("version").forGetter(data -> data.version)
    ).apply(b, FreshGround::new));
    static final SavedDataType<FreshGround> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:fresh_ground"), FreshGround::new, CODEC, null);

    private final LongOpenHashSet story;
    private final Map<String, Claim> claims;
    /** 各点位连续作废了几次（定址后被人走近）；作废多了往更远处找。 */
    private final Map<String, Integer> voided;
    private int version;
    private boolean migrating;

    FreshGround() {
        this(List.of(), Map.of(), Map.of(), 0);
    }

    private FreshGround(List<Long> story, Map<String, Claim> claims, Map<String, Integer> voided, int version) {
        this.story = new LongOpenHashSet(story);
        this.claims = new HashMap<>(claims);
        this.voided = new HashMap<>(voided);
        this.version = version;
    }

    static FreshGround get(ServerLevel level) {
        var ground = level.getDataStorage().computeIfAbsent(TYPE);
        if (ground.version < VERSION && !ground.migrating) {
            // 老档第一次读：把已经建成、施工中的剧情建筑登记进来，给以后选址避让。
            ground.migrating = true;
            try {
                migrate(level, ground);
            } finally {
                ground.migrating = false;
            }
            ground.version = VERSION;
            ground.setDirty();
        }
        return ground;
    }

    private static void migrate(ServerLevel level, FreshGround ground) {
        var found = new ArrayList<Map.Entry<String, Claim>>();
        Footprints.existing(level, (key, box, state) -> found.add(Map.entry(key, new Claim(box, state, false))));
        for (var entry : found) {
            ground.claims.putIfAbsent(entry.getKey(), entry.getValue());
            if (entry.getValue().state() == State.RESERVED) {
                // 已定址未动土的：现在还没生成的区块记成剧情的；已生成的照旧算用过，开工前查不过就重选。
                ground.surveying(level, entry.getValue().box());
            }
        }
        if (!found.isEmpty()) {
            LOGGER.info("新地登记：{} 的老档登记了 {} 处已有的剧情建筑", level.dimension().identifier(), found.size());
        }
    }

    // ---- 区块是不是新地 ----

    /**
     * 区块里玩家待过多久。已载入的区块按 EMPTY 取到的是原版的 ImposterProtoChunk，它不转发 InhabitedTime，
     * 自己那份一直是 0（12-12 挪据点用例：原处有人去过也判成新地），要拆到里面那块 LevelChunk 上读。
     */
    static long inhabited(net.minecraft.world.level.chunk.ChunkAccess chunk) {
        return chunk instanceof net.minecraft.world.level.chunk.ImposterProtoChunk imposter
                ? imposter.getWrapped().getInhabitedTime() : chunk.getInhabitedTime();
    }

    /** 一块区块是不是新地。不生成区块：先看内存，再看磁盘上的 Status 和 InhabitedTime 两个字段。 */
    Ground ground(ServerLevel level, int x, int z) {
        long packed = ChunkPos.pack(x, z);
        var loaded = level.getChunkSource().getChunk(x, z, ChunkStatus.EMPTY, false /* load */);
        boolean full;
        long inhabited;
        if (loaded != null) {
            full = loaded.getPersistedStatus().isOrAfter(ChunkStatus.FULL);
            inhabited = inhabited(loaded);
        } else {
            var fields = new CollectFields(new FieldSelector(StringTag.TYPE, STATUS),
                    new FieldSelector(LongTag.TYPE, INHABITED));
            try {
                level.getChunkSource().chunkMap.chunkScanner().scanChunk(new ChunkPos(x, z), fields).join();
            } catch (RuntimeException failure) {
                LOGGER.warn("新地判断：读不出区块 {} {}，按用过算", x, z, failure);
                return Ground.USED;
            }
            if (!(fields.getResult() instanceof CompoundTag tag) || tag.isEmpty()) {
                return Ground.FRESH;
            }
            var status = ChunkStatus.byName(tag.getStringOr(STATUS, "minecraft:empty"));
            full = status.isOrAfter(ChunkStatus.FULL);
            inhabited = tag.getLongOr(INHABITED, 0L);
        }
        return judge(packed, full, inhabited);
    }

    private Ground judge(long packed, boolean full, long inhabited) {
        if (story.contains(packed)) {
            return inhabited == 0 ? Ground.STORY : Ground.USED;
        }
        // 没到 FULL 的半成品只是生成器给邻块备的，玩家进不去，也算新地。
        return full ? Ground.USED : Ground.FRESH;
    }

    /**
     * 不卡主线程的 {@link #unfit}（加上查过以后的 {@link #surveying}）：一步看一块，按租期分刻；
     * 不在内存里的区块，盘上那两个字段由后台读，读到了再看，不在主线程上等
     * （12-11 普查：大据点动工前一口气查几十块，一刻 CPU 19.7 ms、墙钟 54 ms，停在等读盘上）。
     */
    static final class Check {
        /** 最多提前让后台读这么多块。 */
        private static final int AHEAD = 32;
        /** 停下来超过这么多刻没接着查，就从头查：隔久了前面查过的那几块可能有人去过。 */
        private static final int STALE = 40;

        private record Scan(CollectFields fields, java.util.concurrent.CompletableFuture<Void> read) { }

        private final BoundingBox box;
        private final String except;
        private final List<ChunkPos> chunks;
        private final Map<Integer, Scan> scans = new HashMap<>();
        private final List<ChunkPos> untouched = new ArrayList<>();
        private int cursor = -1;
        private long steppedAt;
        private Optional<String> unfit;

        Check(BoundingBox box, String except) {
            this.box = box;
            this.except = except;
            this.chunks = chunks(box, MARGIN);
        }

        /** 推到租期用完、或要等后台读盘为止；查完返回真。lease 为 null 时等到查完（测试用）。 */
        boolean step(ServerLevel level, Paving.Lease lease) {
            var fresh = FreshGround.get(level);
            long now = level.getGameTime();
            if (unfit == null && now - steppedAt > STALE) {
                cursor = -1;
                scans.clear();
                untouched.clear();
            }
            steppedAt = now;
            while (unfit == null) {
                if (lease != null && lease.expired()) {
                    return false;
                }
                if (cursor < 0) {
                    var taken = fresh.overlap(box, except);
                    if (taken.isPresent()) {
                        unfit = Optional.of("压到别的剧情建筑：" + taken.get());
                    }
                    cursor = 0;
                } else if (cursor >= chunks.size()) {
                    unfit = Optional.empty();
                } else {
                    var ground = look(fresh, level, lease == null);
                    if (ground == null) {
                        return false;
                    }
                    var chunk = chunks.get(cursor++);
                    if (ground == Ground.USED) {
                        unfit = Optional.of("区块生成过或有人去过：" + chunk);
                    } else if (ground == Ground.FRESH) {
                        untouched.add(chunk);
                    }
                }
            }
            return true;
        }

        /** 看 cursor 那一块；还在后台读就给 null。 */
        private Ground look(FreshGround fresh, ServerLevel level, boolean wait) {
            var chunk = chunks.get(cursor);
            var source = level.getChunkSource();
            var future = source.getChunkFuture(chunk.x(), chunk.z(), ChunkStatus.EMPTY, false /* load */);
            if (!future.isDone()) {
                if (!wait) {
                    return null;
                }
                source.getChunk(chunk.x(), chunk.z(), ChunkStatus.EMPTY, false /* load */);
            }
            var loaded = future.isDone() ? future.join().orElse(null) : null;
            if (loaded != null) {
                return fresh.judge(chunk.pack(), loaded.getPersistedStatus().isOrAfter(ChunkStatus.FULL),
                        inhabited(loaded));
            }
            for (int i = cursor; i < Math.min(chunks.size(), cursor + AHEAD); i++) {
                if (!scans.containsKey(i)) {
                    var fields = new CollectFields(new FieldSelector(StringTag.TYPE, STATUS),
                            new FieldSelector(LongTag.TYPE, INHABITED));
                    scans.put(i, new Scan(fields, source.chunkScanner().scanChunk(chunks.get(i), fields)));
                }
            }
            var scan = scans.get(cursor);
            if (!wait && !scan.read().isDone()) {
                return null;
            }
            scans.remove(cursor);
            try {
                scan.read().join();
            } catch (RuntimeException failure) {
                LOGGER.warn("新地判断：读不出区块 {}，按用过算", chunk, failure);
                return Ground.USED;
            }
            if (!(scan.fields().getResult() instanceof CompoundTag tag) || tag.isEmpty()) {
                return fresh.judge(chunk.pack(), false /* full */, 0);
            }
            return fresh.judge(chunk.pack(),
                    ChunkStatus.byName(tag.getStringOr(STATUS, "minecraft:empty")).isOrAfter(ChunkStatus.FULL),
                    tag.getLongOr(INHABITED, 0L));
        }

        String progress() {
            return cursor + "/" + chunks.size() + " 块，后台读 " + scans.size() + (unfit == null ? "" : "，已定 " + unfit);
        }

        /** 查完以后问：不是新地的原因；是新地就为空。 */
        Optional<String> unfit() {
            return unfit;
        }
    }

    /** 查过是新地的这一处：还没生成过的区块记成剧情生成，同 {@link #surveying}，不再读一遍盘。 */
    void surveyed(Check check) {
        for (var chunk : check.untouched) {
            story.add(chunk.pack());
        }
        if (!check.untouched.isEmpty()) {
            setDirty();
        }
    }

    /** box 连外扩边压到的区块。 */
    static List<ChunkPos> chunks(BoundingBox box, int margin) {
        var list = new ArrayList<ChunkPos>();
        for (int x = (box.minX() - margin) >> 4; x <= (box.maxX() + margin) >> 4; x++) {
            for (int z = (box.minZ() - margin) >> 4; z <= (box.maxZ() + margin) >> 4; z++) {
                list.add(new ChunkPos(x, z));
            }
        }
        return list;
    }

    /**
     * 量地前的预查，不生成区块：占地连外扩边的区块都是新地，又不压别的剧情建筑（except 是自己的登记键，可为空）。
     * 不宜时给出原因。
     */
    Optional<String> unfit(ServerLevel level, BoundingBox box, String except) {
        var taken = overlap(box, except);
        if (taken.isPresent()) {
            return Optional.of("压到别的剧情建筑：" + taken.get());
        }
        for (var chunk : chunks(box, MARGIN)) {
            var ground = ground(level, chunk.x(), chunk.z());
            if (ground == Ground.USED) {
                return Optional.of("区块生成过或有人去过：" + chunk);
            }
        }
        return Optional.empty();
    }

    Optional<String> unfit(ServerLevel level, BoundingBox box) {
        return unfit(level, box, "");
    }

    /** 量地前调：这次要压到、现在还没生成过的区块记成剧情生成，量地时才把它们生成出来。 */
    void surveying(ServerLevel level, BoundingBox box) {
        boolean changed = false;
        for (var chunk : chunks(box, MARGIN)) {
            if (!story.contains(chunk.pack()) && ground(level, chunk.x(), chunk.z()) == Ground.FRESH) {
                story.add(chunk.pack());
                changed = true;
            }
        }
        if (changed) {
            setDirty();
        }
    }

    /**
     * 量地生成以后查原版结构：外扩边里各区块的结构引用（村庄、Wild-Houses 的柴家村和驿站都在里面），部件外框连留边都不能碰。
     * 外扩边上的区块只备到结构引用这一步（半成品，不算生成过）。
     */
    static Optional<String> structures(ServerLevel level, BoundingBox box) {
        var margin = box.inflatedBy(MARGIN, 0, MARGIN);
        var tall = new BoundingBox(margin.minX(), level.getMinY(), margin.minZ(), margin.maxX(), level.getMaxY(),
                margin.maxZ());
        var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        for (var chunk : chunks(box, MARGIN)) {
            var access = level.getChunk(chunk.x(), chunk.z(), ChunkStatus.STRUCTURE_REFERENCES);
            for (var reference : access.getAllReferences().entrySet()) {
                for (long start : reference.getValue()) {
                    var holder = level.getChunk(ChunkPos.getX(start), ChunkPos.getZ(start),
                            ChunkStatus.STRUCTURE_STARTS).getStartForStructure(reference.getKey());
                    if (holder == null || !holder.isValid()) {
                        continue;
                    }
                    boolean touched = holder.getPieces().stream()
                            .anyMatch(piece -> piece.getBoundingBox().intersects(tall));
                    if (touched) {
                        return Optional.of("压到原版结构：" + registry.getKey(reference.getKey()));
                    }
                }
            }
        }
        return Optional.empty();
    }

    /**
     * 不卡主线程的 {@link #structures}：外扩边的区块还没备到结构引用（或引用指向的起点区块还没备到结构起点）时，
     * 先向后台申请、给 null，下一刻再问；都备好了才给结果。铺设、选址的分刻活一律用这个
     * （12-06 实测藏货处选址一步 85 ms CPU，就是同步备外扩边区块）。
     */
    static Optional<String> structuresNow(ServerLevel level, BoundingBox box) {
        var source = level.getChunkSource();
        boolean waiting = false;
        var chunks = chunks(box, MARGIN);
        var accesses = new ArrayList<ChunkAccess>(chunks.size());
        for (var chunk : chunks) {
            var access = now(source, chunk.x(), chunk.z(), ChunkStatus.STRUCTURE_REFERENCES);
            if (access == null) {
                waiting = true;
            } else {
                accesses.add(access);
            }
        }
        if (waiting) {
            return null;
        }
        var margin = box.inflatedBy(MARGIN, 0, MARGIN);
        var tall = new BoundingBox(margin.minX(), level.getMinY(), margin.minZ(), margin.maxX(), level.getMaxY(),
                margin.maxZ());
        var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        for (var access : accesses) {
            for (var reference : access.getAllReferences().entrySet()) {
                for (long start : reference.getValue()) {
                    var origin = now(source, ChunkPos.getX(start), ChunkPos.getZ(start), ChunkStatus.STRUCTURE_STARTS);
                    if (origin == null) {
                        waiting = true;
                        continue;
                    }
                    var holder = origin.getStartForStructure(reference.getKey());
                    if (holder == null || !holder.isValid()) {
                        continue;
                    }
                    if (holder.getPieces().stream().anyMatch(piece -> piece.getBoundingBox().intersects(tall))) {
                        return Optional.of("压到原版结构：" + registry.getKey(reference.getKey()));
                    }
                }
            }
        }
        return waiting ? null : Optional.empty();
    }

    /** 区块已备到 status 就给出来，没备好就向后台申请（临时票，下一刻再问要续）并给 null，不在主线程上等。 */
    private static ChunkAccess now(net.minecraft.server.level.ServerChunkCache source, int x, int z, ChunkStatus status) {
        var future = source.getChunkFuture(x, z, status, true /* create */);
        if (!future.isDone()) {
            return null;
        }
        return future.join().orElse(null);
    }

    // ---- 加载票 ----

    /** 给 box 的区块申请临时加载票（每刻续），区块由原版在后台生成，不卡主线程。 */
    static void request(ServerLevel level, BoundingBox box) {
        for (var chunk : chunks(box, 0)) {
            level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_SPAWN, chunk, 0);
        }
    }

    /** box 压到的区块都已载入到 FULL。 */
    static boolean loaded(ServerLevel level, BoundingBox box) {
        for (var chunk : chunks(box, 0)) {
            if (!Paving.loaded(level, chunk.x(), chunk.z())) {
                return false;
            }
        }
        return true;
    }

    // ---- 全局登记 ----

    /** 横向上和别的登记重叠（各加外扩边）；高度不看，叠着的也算顶。 */
    Optional<String> overlap(BoundingBox box, String except) {
        var grown = box.inflatedBy(MARGIN, 0, MARGIN);
        for (var entry : claims.entrySet()) {
            var other = entry.getValue().box();
            if (!entry.getKey().equals(except) && grown.intersects(other.minX(), other.minZ(), other.maxX(),
                    other.maxZ())) {
                return Optional.of(entry.getKey());
            }
        }
        return Optional.empty();
    }

    /** 施工中的登记（重开世界后接着铺用）。 */
    List<Map.Entry<String, Claim>> building() {
        return claims.entrySet().stream().filter(entry -> entry.getValue().state() == State.BUILDING)
                .map(entry -> Map.entry(entry.getKey(), entry.getValue())).toList();
    }

    /** 全部登记，抄给 {@link dev.kizuna.meridian.story.api.StoryClaims}（按键排好，次序稳定）。 */
    List<dev.kizuna.meridian.story.api.StoryClaims.Claim> claims() {
        return claims.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry -> new dev.kizuna.meridian.story.api.StoryClaims.Claim(entry.getKey(), entry.getValue().box(),
                        dev.kizuna.meridian.story.api.StoryClaims.State.valueOf(entry.getValue().state().name())))
                .toList();
    }

    Optional<Claim> claim(String key) {
        return Optional.ofNullable(claims.get(key));
    }

    /** 定址：登记为已定址未动土。 */
    void reserve(String key, BoundingBox box) {
        claims.put(key, new Claim(box, State.RESERVED, false));
        setDirty();
    }

    /** 开工：已定址的转为施工中；没登记过的直接按施工中登记。 */
    void begin(String key, BoundingBox box) {
        claims.put(key, new Claim(box, State.BUILDING, false));
        voided.remove(key);
        setDirty();
    }

    void built(String key, BoundingBox box) {
        claims.put(key, new Claim(box, State.BUILT, false));
        voided.remove(key);
        setDirty();
    }

    void release(String key) {
        if (claims.remove(key) != null) {
            setDirty();
        }
    }

    /** 这处定址以后有人走近过：不能开工，要作废重选。 */
    boolean touched(String key) {
        var claim = claims.get(key);
        return claim != null && claim.state() == State.RESERVED && claim.touched();
    }

    /** 作废一处已定址未动土的登记，记一次作废；返回这一点位连续作废了几次。 */
    int discard(String key) {
        claims.remove(key);
        int times = voided.merge(key, 1, Integer::sum);
        setDirty();
        LOGGER.info("新地登记：{} 定址后有人走近，作废重选（第 {} 次）", key, times);
        return times;
    }

    /** 这一点位连续作废了几次。 */
    int voided(String key) {
        return voided.getOrDefault(key, 0);
    }

    /**
     * 剧情自己把玩家送到这处（比如出身就落在建筑旁）：这次走近不算数。
     * 已经被记成走近过的也一并清掉——送人之前就该先建好，这一条只给开工前那几刻用。
     */
    void escort(String key) {
        var claim = claims.get(key);
        if (claim != null && claim.touched()) {
            claims.put(key, new Claim(claim.box(), claim.state(), false));
            setDirty();
        }
    }

    private final Map<String, Long> exempt = new HashMap<>();

    /** 在 until 刻以前，有人在这处附近不算走近（剧情送人过去时用）。 */
    void exempt(String key, long until) {
        exempt.put(key, until);
    }

    /** 进行中的选址活：键是「维度|点位」，每个点位同时一件。只在内存里，重开服丢了就等下次再起。 */
    private static final Map<String, Job<?>> JOBS = new java.util.LinkedHashMap<>();

    private record Job<T>(ServerLevel level, String name, Scout<T> scout, java.util.function.Consumer<T> done) {
        /** 推一步；做完（选定或推到头）返回真。 */
        boolean step() {
            var found = scout.step(level);
            if (found.isPresent()) {
                done.accept(found.get());
                return true;
            }
            if (scout.exhausted()) {
                LOGGER.info("{} 选址圈推到头也没找到新地；最后一块：{}", name, scout.last());
                return true;
            }
            return false;
        }
    }

    /** 起一件选址活，每刻推一步，选定后在服务端刻里调 done；这个点位已在选时不起，返回假。 */
    static <T> boolean start(ServerLevel level, String name, Scout<T> scout, java.util.function.Consumer<T> done) {
        String key = level.dimension().identifier() + "|" + name;
        if (JOBS.containsKey(key)) {
            return false;
        }
        JOBS.put(key, new Job<>(level, name, scout, done));
        return true;
    }

    static boolean working(ServerLevel level, String name) {
        return JOBS.containsKey(level.dimension().identifier() + "|" + name);
    }

    static void register() {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var key : List.copyOf(JOBS.keySet())) {
                if (JOBS.get(key).step()) {
                    JOBS.remove(key);
                }
            }
            watch(server);
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(server -> JOBS.clear());
    }

    private static void watch(MinecraftServer server) {
        if (server.getTickCount() % WATCH_INTERVAL != 0) {
            return;
        }
        for (var level : server.getAllLevels()) {
            var data = level.getDataStorage().get(TYPE);
            if (data != null && !level.players().isEmpty()) {
                data.watch(level);
            }
        }
    }

    /** 已定址未动土的登记，有非旁观玩家走到外框 {@link #TOUCH} 格内就记成走近过。 */
    void watch(ServerLevel level) {
        long now = level.getGameTime();
        for (var entry : claims.entrySet()) {
            var claim = entry.getValue();
            if (claim.state() != State.RESERVED || claim.touched() || exempt.getOrDefault(entry.getKey(), -1L) > now) {
                continue;
            }
            var box = claim.box();
            boolean near = level.players().stream().filter(player -> !player.isSpectator()).anyMatch(player -> {
                var at = player.blockPosition();
                return at.getX() >= box.minX() - TOUCH && at.getX() <= box.maxX() + TOUCH
                        && at.getZ() >= box.minZ() - TOUCH && at.getZ() <= box.maxZ() + TOUCH;
            });
            if (near) {
                entry.setValue(new Claim(box, State.RESERVED, true));
                setDirty();
            }
        }
    }

    /** 测试用：把夹具占的区块记成剧情量地时生成的（夹具就是「剧情刚量过、还没人去过」的地）。 */
    void markStoryForTest(BoundingBox box) {
        for (var chunk : chunks(box, MARGIN)) {
            story.add(chunk.pack());
        }
        setDirty();
    }

    /** 测试用：这块区块记在剧情生成里。 */
    boolean storyGenerated(ChunkPos chunk) {
        return story.contains(chunk.pack());
    }

    /** 测试用：清掉登记（各测试互不影响）。 */
    void forgetForTest(String prefix) {
        claims.keySet().removeIf(key -> key.startsWith(prefix));
        voided.keySet().removeIf(key -> key.startsWith(prefix));
        setDirty();
    }

    // ---- 选址圈 ----

    /**
     * 往外推的候选圈：第 k 轮的候选半径在 [near + k·w/2, far + k·w/2] 里取（w = far − near，至少 32），封顶 {@link #MAX_RADIUS}。
     * heading 不为 NaN 时偏向这个方位（弧度）前后各 90°。
     */
    record Rings(BlockPos center, int near, int far, int perRound, double heading) {
        Rings(BlockPos center, int near, int far, int perRound) {
            this(center, near, far, perRound, Double.NaN);
        }

        int band(int sequence) {
            int width = Math.max(far - near, 32);
            return Math.min((sequence / perRound) * (width / 2), MAX_RADIUS - far);
        }

        boolean exhausted(int sequence) {
            return far + band(sequence) >= MAX_RADIUS && sequence / perRound > MAX_RADIUS / 16;
        }

        BlockPos at(long seed, int sequence) {
            var random = RandomSource.create(seed ^ Integer.toUnsignedLong(sequence) * 0x9E3779B9L);
            double angle = Double.isNaN(heading) ? random.nextDouble() * Math.TAU
                    : heading + (random.nextDouble() - 0.5) * Math.PI;
            int shift = band(sequence);
            int radius = random.nextIntBetweenInclusive(near + shift, Math.max(near, far) + shift);
            return new BlockPos(center.getX() + (int) Math.round(Math.cos(angle) * radius), center.getY(),
                    center.getZ() + (int) Math.round(Math.sin(angle) * radius));
        }
    }

    /**
     * 一件选址活（只在内存里）：每刻推一步。候选先预查（不生成区块），过了才记剧情生成、申请加载票，等区块在后台备好再量。
     * 量过的取 {@code pick} 块里分数最低的一块；pick 为 1 时量到就定。
     */
    static final class Scout<T> {
        /** 一刻最多预查几块候选。 */
        private static final int CHECKS = 24;
        /** 加载票申请了这么久还没备好，先放下这一块。 */
        private static final int LOAD_TIMEOUT = 600;
        private final Rings rings;
        private final long seed;
        private final Function<BlockPos, BoundingBox> footprint;
        private final Function<BlockPos, Optional<T>> survey;
        private final ToIntFunction<T> score;
        private final int pick;
        private int sequence;
        private BlockPos waiting;
        private int waited;
        private T best;
        private int fits;
        private String last = "";

        Scout(Rings rings, long seed, Function<BlockPos, BoundingBox> footprint, Function<BlockPos, Optional<T>> survey,
              ToIntFunction<T> score, int pick) {
            this.rings = rings;
            this.seed = seed;
            this.footprint = footprint;
            this.survey = survey;
            this.score = score;
            this.pick = pick;
        }

        /** 最后一块不宜的原因（日志用）。 */
        String last() {
            return last;
        }

        int surveyed() {
            return sequence;
        }

        boolean exhausted() {
            return rings.exhausted(sequence);
        }

        /** 推一步；选定了就给出结果（之后这件活作废）。 */
        Optional<T> step(ServerLevel level) {
            var fresh = get(level);
            if (waiting != null) {
                var box = footprint.apply(waiting);
                request(level, box);
                if (!loaded(level, box)) {
                    if (++waited >= LOAD_TIMEOUT) {
                        waiting = null;
                    }
                    return Optional.empty();
                }
                var near = structuresNow(level, box);
                if (near == null) {
                    if (++waited >= LOAD_TIMEOUT) {
                        waiting = null;
                    }
                    return Optional.empty();
                }
                var candidate = waiting;
                waiting = null;
                // 量地前再查一次：等区块的这些刻里可能有人走过去了，或别的点位先占了。
                var unfit = fresh.unfit(level, box).or(() -> near);
                if (unfit.isPresent()) {
                    last = unfit.get();
                    return Optional.empty();
                }
                var found = survey.apply(candidate);
                if (found.isPresent()) {
                    fits++;
                    if (best == null || score.applyAsInt(found.get()) < score.applyAsInt(best)) {
                        best = found.get();
                    }
                }
                if (best != null && (fits >= pick || score.applyAsInt(best) <= 0)) {
                    return Optional.of(best);
                }
                return Optional.empty();
            }
            for (int checked = 0; checked < CHECKS && !rings.exhausted(sequence); checked++) {
                var candidate = rings.at(seed, sequence++);
                var box = footprint.apply(candidate);
                if (!level.getWorldBorder().isWithinBounds(box.minX(), box.minZ())
                        || !level.getWorldBorder().isWithinBounds(box.maxX(), box.maxZ())) {
                    continue;
                }
                var unfit = fresh.unfit(level, box);
                if (unfit.isPresent()) {
                    last = unfit.get();
                    continue;
                }
                fresh.surveying(level, box);
                request(level, box);
                waiting = candidate;
                waited = 0;
                return Optional.empty();
            }
            if (best != null) {
                return Optional.of(best);
            }
            return Optional.empty();
        }
    }
}
