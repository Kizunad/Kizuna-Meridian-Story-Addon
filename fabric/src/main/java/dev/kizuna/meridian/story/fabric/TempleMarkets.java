package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.currency.ParcelEscrow;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/** 每维单独登记庙址。原点在模板西北角，入口朝南。第一版前庭紧接南阶、开市现搭摊；第二版玄阴古庙南阶下自带两座摊棚。 */
final class TempleMarkets extends SavedData {
    enum Phase { CLOSED, OPEN, RETIRING }
    /**
     * 鬼市的摊：三座售货摊各卖一路货（见 {@link GhostGoods}），加一个收货人。role 定摊主的 UUID，旧档的「seller」「buyer」照旧，
     * 旧物摊接手原来灯下售货人没卖掉的货。
     */
    enum Stall {
        // 各摊主自己的皮肤、闲时动作、说话手势（用户 12-04：有角色特点的动作各自单做，不借）。
        WARES("seller", GhostGoods.Temper.FRANK, "ghost_oddsman", "lamp_tend", "sleeve_pinch"),
        BUYER("buyer", null, "seal_receiver", "seal_pouch", "condition"),
        BOOKS("books", GhostGoods.Temper.STUBBORN, "ghost_bookseller", "read_ground", "spine_tap"),
        MEDICINE("medicine", GhostGoods.Temper.SHREWD, "ghost_herbwife", "weigh_herbs", "sigh_count");

        final String role;
        final GhostGoods.Temper temper;
        final String skin;
        final String idle;
        final String gesture;

        Stall(String role, GhostGoods.Temper temper, String skin, String idle, String gesture) {
            this.role = role;
            this.temper = temper;
            this.skin = skin;
            this.idle = idle;
            this.gesture = gesture;
        }

        boolean sells() {
            return temper != null;
        }

        String key() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    record Layout(BlockPos origin, BlockPos end, String entrance, int version) {
        private static final BlockPos LEGACY_EXTENT = new BlockPos(12, 6, 12);
        private static final BlockPos EXTENT = new BlockPos(46, 21, 51);
        static final Codec<Layout> CODEC = RecordCodecBuilder.create(b -> b.group(
                BlockPos.CODEC.fieldOf("origin").forGetter(Layout::origin),
                BlockPos.CODEC.fieldOf("end").forGetter(Layout::end),
                Codec.STRING.fieldOf("entrance").forGetter(Layout::entrance),
                Codec.INT.fieldOf("template_version").forGetter(Layout::version)
        ).apply(b, Layout::new));

        static Layout fromAltar(BlockPos altar, int version) {
            var base = altar.subtract(altarOffset(version));
            return new Layout(base, base.offset(version == LEGACY ? LEGACY_EXTENT : EXTENT), "south", version);
        }

        boolean legacy() {
            return version == LEGACY;
        }
    }

    static BlockPos altarOffset(int version) {
        return version == LEGACY ? FateSites.LEGACY_ALTAR : FateSites.ALTAR;
    }

    /**
     * 一座庙的鬼市。{@code vacant}：摊主被打死的那一摊空到哪一夜（这一夜的天亮刻，含）为止（用户 12-18：空 3 夜）；
     * {@code successors}：这一摊换过几任摊主（0 是原来那位），新人新 UUID、新名字、新脸。
     */
    record Site(Layout layout, long dawn, Phase phase, List<UUID> banned, List<Long> dispersed,
                Map<String, Long> vacant, Map<String, Integer> successors) {
        private static final Codec<Site> CODEC = RecordCodecBuilder.create(b -> b.group(
                Layout.CODEC.fieldOf("temple").forGetter(Site::layout),
                Codec.LONG.fieldOf("dawn").forGetter(Site::dawn),
                Codec.STRING.xmap(Phase::valueOf, Phase::name).fieldOf("phase").forGetter(Site::phase),
                UUIDUtil.CODEC.listOf().fieldOf("refused").forGetter(Site::banned),
                Codec.LONG.listOf().fieldOf("dispersed").forGetter(Site::dispersed),
                Codec.unboundedMap(Codec.STRING, Codec.LONG).optionalFieldOf("vacant", Map.of())
                        .forGetter(Site::vacant),
                Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("successors", Map.of())
                        .forGetter(Site::successors)
        ).apply(b, Site::new));

        Site(Layout layout, long dawn, Phase phase, List<UUID> banned, List<Long> dispersed) {
            this(layout, dawn, phase, banned, dispersed, Map.of(), Map.of());
        }

        /** 换了 dawn、phase、拉黑名单，空摊和换人的记录照旧带着。 */
        Site with(long dawn, Phase phase, List<UUID> banned, List<Long> dispersed) {
            return new Site(layout, dawn, phase, banned, dispersed, vacant, successors);
        }

        /** 这一摊今夜空着：摊主被打死还没满 3 夜。 */
        boolean vacant(Stall stall) {
            return vacant.getOrDefault(stall.role, Long.MIN_VALUE) >= dawn;
        }

        /** 这一摊第几任摊主（0 是原来那位）。 */
        int generation(Stall stall) {
            return successors.getOrDefault(stall.role, 0);
        }

        /** 摊主死了：这一摊从下一夜起再空 {@code nights} 夜，之后换新人。 */
        Site slain(Stall stall, int nights) {
            var empty = new java.util.HashMap<>(vacant);
            empty.put(stall.role, dawn + (long) nights * MidnightMarket.DAY);
            var next = new java.util.HashMap<>(successors);
            next.put(stall.role, generation(stall) + 1);
            return new Site(layout, dawn, phase, banned, dispersed, Map.copyOf(empty), Map.copyOf(next));
        }

        BlockPos altar() {
            return layout.origin().offset(altarOffset(layout.version()));
        }

        /** 前庭：第一版是庙南十三格的空地；第二版是南阶下两摊之间的石板路。 */
        BlockPos yard() {
            return layout.legacy() ? altar().below().south(YARD_DISTANCE) : layout.origin().offset(YARD);
        }

        /** 这座庙摆得下哪几座摊：第二版四座；第一版旧庙前庭只放得下旧物、收货两座小摊和一处书摊地摊。 */
        List<Stall> stalls() {
            return layout.legacy() ? LEGACY_STALLS : List.of(Stall.values());
        }

        /**
         * 摊主站位。第二版：旧物摊在西边「旧货杂摊」棚里，药摊在东边「秘药杂符」棚里，书摊是南阶下西侧的地摊，
         * 收货人站在殿里香案西边。第一版：旧物、收货两座现搭的小摊在前庭东西各五格，书摊地摊在前庭正中偏南。
         */
        BlockPos stall(Stall stall) {
            if (layout.legacy()) {
                return switch (stall) {
                    case WARES -> yard().east(-LEGACY_OFFSET);
                    case BUYER, MEDICINE -> yard().east(LEGACY_OFFSET);
                    case BOOKS -> yard().south();
                };
            }
            return layout.origin().offset(switch (stall) {
                case WARES -> WARES_STALL;
                case MEDICINE -> MEDICINE_STALL;
                case BOOKS -> BOOKS_STALL;
                case BUYER -> BUYER_STALL;
            });
        }

        /** 来客站位：第一版在摊北三格（书摊北两格）；第二版在柜台外、地摊外或香案前。 */
        BlockPos front(Stall stall) {
            if (layout.legacy()) {
                return stall == Stall.BOOKS ? yard().north(2) : stall(stall).north(3);
            }
            return layout.origin().offset(switch (stall) {
                case WARES -> WARES_FRONT;
                case MEDICINE -> MEDICINE_FRONT;
                case BOOKS -> BOOKS_FRONT;
                case BUYER -> BUYER_FRONT;
            });
        }

        /** 摆货的几格（灯下的柜台或地摊）：货一件件摆在这几格顶上。 */
        List<BlockPos> counter(Stall stall) {
            var cells = new java.util.ArrayList<BlockPos>();
            if (layout.legacy()) {
                if (stall == Stall.BOOKS) {
                    var yard = yard();
                    return List.of(yard.west(), yard, yard.east(), yard.north());
                }
                for (int dx = -1; dx <= 2; dx++) {
                    cells.add(stall(stall).north().east(dx));
                }
                return cells;
            }
            switch (stall) {
                case WARES, MEDICINE -> {
                    var keeper = stall(stall);
                    for (int dx = stall == Stall.WARES ? -1 : -2; cells.size() < COUNTER_CELLS; dx++) {
                        cells.add(keeper.south().east(dx));
                    }
                }
                case BOOKS -> {
                    for (int dz = -1; dz < COUNTER_CELLS - 1; dz++) {
                        cells.add(stall(stall).east().south(dz));
                    }
                }
                case BUYER -> cells.add(altar().north());
            }
            return cells;
        }

        float facing(Stall stall) {
            if (layout.legacy()) {
                return FACE_NORTH;
            }
            return stall == Stall.BOOKS ? FACE_EAST : FACE_SOUTH;
        }

        float facing() {
            return layout.legacy() ? FACE_NORTH : FACE_SOUTH;
        }

        UUID merchant(Stall stall) {
            int generation = generation(stall);
            String key = altar().asLong() + "/" + stall.role;
            return id(generation == 0 ? key : key + "/" + generation);
        }

        UUID visit() {
            return id(altar().asLong() + "/" + dawn);
        }

        Mob actor(ServerLevel level, Stall stall) {
            if (level.getEntity(merchant(stall)) instanceof Mob mob && mob.entityTags().contains(TAG)) {
                return mob;
            }
            return null;
        }

        Site retiring(Optional<UUID> striker) {
            Set<UUID> refused = new HashSet<>(banned);
            striker.ifPresent(refused::add);
            var nights = new java.util.ArrayList<>(dispersed);
            if (striker.isPresent()) {
                nights.add(dawn);
            }
            return with(dawn, Phase.RETIRING, List.copyOf(refused), List.copyOf(nights));
        }
    }

    static final String TAG = "meridian_story.midnight_trader";
    /** 摊主身上一直带着的「哪座庙/哪一摊」标签，后接 {@code <香案坐标>/<摊>}。 */
    static final String KEEPER_OF = "meridian_story.midnight_keeper=";
    /** 接替的新摊主（还没有自己的闲时动作和手势：摆公共平和待机，不比手势）。 */
    static final String SUCCESSOR = "meridian_story.midnight_successor";
    /** 摊主被打死后那一摊空几夜（用户 12-18）。 */
    static final int VACANT_NIGHTS = 3;
    private static final float FACE_NORTH = 180.0F;
    private static final float FACE_SOUTH = 0.0F;
    private static final float FACE_EAST = -90.0F;
    private static final List<Stall> LEGACY_STALLS = List.of(Stall.WARES, Stall.BUYER, Stall.BOOKS);
    private static final int LEGACY_OFFSET = 5;
    /** 庙范围外再放宽这么多格找鬼市摆货（第一版前庭在庙南十三格外）。 */
    static final int YARD_REACH = 24;
    private static final int COUNTER_CELLS = 4;
    static final int LEGACY = 1;
    static final int VERSION = 2;
    // 玄阴古庙（第二版）：南阶下两座摊棚，西边「旧货杂摊」放旧物摊，东边「秘药杂符」放药摊，摊主站柜台后朝南；
    // 书摊是南阶下西侧的地摊，摊主朝东，货摆在他东面一列地上；收货人站在殿里香案西边，客人在他南面两格。
    private static final BlockPos YARD = new BlockPos(23, 1, 46);
    private static final BlockPos WARES_STALL = new BlockPos(15, 1, 44);
    private static final BlockPos MEDICINE_STALL = new BlockPos(31, 1, 44);
    private static final BlockPos BOOKS_STALL = new BlockPos(20, 1, 48);
    private static final BlockPos BUYER_STALL = new BlockPos(20, 6, 18);
    private static final BlockPos WARES_FRONT = new BlockPos(17, 1, 46);
    private static final BlockPos MEDICINE_FRONT = new BlockPos(29, 1, 46);
    private static final BlockPos BOOKS_FRONT = new BlockPos(22, 1, 48);
    private static final BlockPos BUYER_FRONT = new BlockPos(20, 6, 20);
    /** 这么远以内有庙就复用。新庙只落在视距外的新地上，复用半径要盖得住（见 {@link HerbLedge}）。 */
    private static final int REUSE = 768;
    private static final int YARD_DISTANCE = 13;
    private static final int HALF_WIDTH = 8;
    private static final int HALF_DEPTH = 2;
    private static final int HEIGHT = 5;
    // 庙址版本确定模板的方向、尺寸与香案偏移；以后生成的同版结构沿用此登记。
    private static final SavedDataType<TempleMarkets> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:temple_markets_v1"), () -> new TempleMarkets(List.of()),
            Site.CODEC.listOf().xmap(TempleMarkets::new, data -> List.copyOf(data.sites.values())), null);
    private final Map<BlockPos, Site> sites = new HashMap<>();
    private final Set<BlockPos> active = new HashSet<>();
    /** 上一次 {@link #open} 不开市的原因，只给测试和日志看。 */
    static String refusal = "";
    private static String arrival = "";
    /** 摊主已为这一夜摆好货的标记（后接 visit），补请时不重摆。 */
    private static final String STOCKED = "meridian_story.midnight_stocked.";
    private static final String COMING_LATER = "coming later";

    private TempleMarkets(List<Site> saved) {
        saved.forEach(this::index);
    }

    static TempleMarkets get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }

    static UUID id(String key) {
        return UUID.nameUUIDFromBytes(("meridian_story:midnight/" + key).getBytes(StandardCharsets.UTF_8));
    }

    private void index(Site site) {
        sites.put(site.altar(), site);
        if (site.phase() == Phase.CLOSED) {
            active.remove(site.altar());
        } else {
            active.add(site.altar());
        }
    }

    private void save(Site site) {
        index(site);
        setDirty();
    }

    Site site(BlockPos altar) {
        return sites.get(altar);
    }

    /** 老档迁移：登记过的庙报给新地登记。 */
    void footprints(Footprints.Sink sink) {
        int skirt = EmbeddedTemplate.SKIRT;
        for (var site : sites.values()) {
            var layout = site.layout();
            sink.accept(FateSites.CLAIM + "/" + layout.origin().asLong(), new net.minecraft.world.level.levelgen.structure
                    .BoundingBox(layout.origin().getX() - skirt, 0, layout.origin().getZ() - skirt,
                    layout.end().getX() + skirt, 0, layout.end().getZ() + skirt), FreshGround.State.BUILT);
        }
    }

    void register(BlockPos altar, int version) {
        if (!sites.containsKey(altar)) {
            save(new Site(Layout.fromAltar(altar, version), Long.MIN_VALUE, Phase.CLOSED, List.of(), List.of()));
        }
    }

    void adopt(ServerLevel level, BlockPos altar) {
        if (sites.containsKey(altar)) {
            return;
        }
        if (intact(level, altar, VERSION)) {
            register(altar, VERSION);
        } else if (intact(level, altar, LEGACY)) {
            register(altar, LEGACY);
        }
    }

    static boolean intact(ServerLevel level, Site site) {
        return intact(level, site.altar(), site.layout().version());
    }

    /** 香案还在：第一版是深色橡木台阶板上一盏灯笼；第二版是深色橡木台阶板香案上的蜡烛。 */
    static boolean intact(ServerLevel level, BlockPos altar, int version) {
        if (!level.isLoaded(altar) || !level.getBlockState(altar.north()).is(Blocks.DARK_OAK_SLAB)) {
            return false;
        }
        var top = level.getBlockState(altar.north().above());
        return version == LEGACY ? top.is(Blocks.LANTERN) : top.is(BlockTags.CANDLES);
    }

    Optional<BlockPos> nearby(BlockPos pos) {
        return sites.keySet().stream().filter(altar -> altar.closerThan(pos, REUSE))
                .min(Comparator.comparingDouble(pos::distSqr));
    }

    /** 复用半径内登记过的庙，近的在前。 */
    List<BlockPos> around(BlockPos pos) {
        return sites.keySet().stream().filter(altar -> altar.closerThan(pos, REUSE))
                .sorted(Comparator.comparingDouble(pos::distSqr)).toList();
    }

    /**
     * 注销一座已经拆掉的庙。只注销收市的：开着市或正在收市的，摊主还要按这条登记离场，等收完再说。
     * 新地登记（{@link Footprints}）不动：那片地照旧算有人用过。
     */
    boolean forget(BlockPos altar) {
        var site = sites.get(altar);
        if (site == null || site.phase() != Phase.CLOSED) {
            return false;
        }
        sites.remove(altar);
        active.remove(altar);
        setDirty();
        return true;
    }

    /** 开市前核前庭：第一版要有现搭两摊的平地；第二版核两摊之间的石板路和摊主、来客的站位都空着。 */
    static boolean room(ServerPlayer player, Site site) {
        var level = player.level();
        if (!site.layout().legacy()) {
            if (!FateSites.standable(level, site.yard())) {
                return false;
            }
            for (var stall : site.stalls()) {
                if (!FateSites.standable(level, site.stall(stall)) || !FateSites.standable(level, site.front(stall))) {
                    return false;
                }
            }
            return true;
        }
        var center = site.yard();
        var start = center.offset(-HALF_WIDTH, 0, -HALF_DEPTH - 1);
        var end = center.offset(HALF_WIDTH, 0, HALF_DEPTH);
        for (var floor : BlockPos.betweenClosed(start, end)) {
            if (!level.isLoaded(floor) || !level.getWorldBorder().isWithinBounds(floor)
                    || level.getServer().isUnderSpawnProtection(level, floor, player)
                    || !FateSites.naturalGround(level.getBlockState(floor.below()))
                    || !level.getFluidState(floor.below()).isEmpty()
                    || !level.structureManager().getAllStructuresAt(floor).isEmpty()) {
                return false;
            }
            for (int y = 0; y < HEIGHT; y++) {
                if (!level.getBlockState(floor.above(y)).isAir()) {
                    return false;
                }
            }
        }
        return true;
    }

    Site open(ServerPlayer player, Site old) {
        var level = player.level();
        long clock = level.getOverworldClockTime();
        long dawn = ParcelEscrow.nextDawn(clock);
        if (!MidnightMarket.trading(clock, dawn) || !old.equals(sites.get(old.altar()))) {
            refusal = "not trading or stale site";
            return null;
        }
        if (old.phase() == Phase.OPEN && old.dawn() == dawn) {
            return old;
        }
        if (old.phase() != Phase.CLOSED || old.dawn() >= dawn || !intact(level, old)
                || !room(player, old)) {
            refusal = "phase " + old.phase() + " dawn " + old.dawn() + "/" + dawn + " intact " + intact(level, old)
                    + " room " + room(player, old);
            return null;
        }
        var site = old.with(dawn, Phase.OPEN, old.banned(), old.dispersed());
        if (old.layout().legacy()) {
            // 第一版庙前没有摊，开市现搭、收市拆走；第二版庙自带摊棚，不搭不拆。
            if (!MarketStall.Legacy.place(level, site.stall(Stall.WARES), MarketStall.Legacy.Light.WHITE)) {
                refusal = "legacy wares stall";
                return null;
            }
            if (!MarketStall.Legacy.place(level, site.stall(Stall.BUYER), MarketStall.Legacy.Light.WHITE)) {
                MarketStall.Legacy.remove(level, site.stall(Stall.WARES), MarketStall.Legacy.Light.WHITE);
                refusal = "legacy buyer stall";
                return null;
            }
        }
        save(site);
        for (var stall : site.stalls()) {
            if (site.vacant(stall)) {
                // 摊主被打死还没满 3 夜：这一摊空着，市照开。
                continue;
            }
            if (!arrive(player, site, stall)) {
                refusal = "arrive " + stall + ": " + arrival;
                if (arrival.equals(COMING_LATER)) {
                    // 这位摊主一时找不到看不见的地方走来：市照开，这一摊先空着（摊前不接待），
                    // 玩家在近处时每秒补请一次（{@link #fill}）；摊位一没人看着就当场站好，一直被盯着就一直空着（orch 12-16 20:14）。
                    continue;
                }
                close(level, site, Optional.empty());
                return null;
            }
        }
        MarketSigns.chime(level, site);
        return site;
    }

    /** 补请的间隔（刻）。 */
    private static final int FILL_EVERY = 20;

    /**
     * 开着的市里还空着的摊（摊主找不到地方走来、走来的路上走不到撤了）：玩家在近处时补请一位，走来、到摊后再接待。
     * 已在场、已在路上的照认，不重摆货。由 {@link MidnightMarket} 对开着的市逐玩家每刻调。
     */
    static void fill(ServerPlayer player, Site site) {
        var level = player.level();
        if (level.getGameTime() % FILL_EVERY != 0) {
            return;
        }
        for (var stall : site.stalls()) {
            if (!site.vacant(stall) && site.actor(level, stall) == null
                    && level.isPositionEntityTicking(site.stall(stall))) {
                arrive(player, site, stall);
            }
        }
    }

    private static boolean arrive(ServerPlayer player, Site site, Stall stall) {
        var level = player.level();
        var form = new HumanoidVisitors.Guest<>(EntityTypes.WANDERING_TRADER, HumanoidTier.TRUE_QI);
        // 摊主从看不见的暗处走到摊后，不在眼前冒出来（用户 12-15）；摊位没人看得见就当场在。
        // 换过人的摊：新摊主新名字（待 Gemini）。
        int generation = site.generation(stall);
        String name = MidnightMarket.KEY + stall.role + (generation == 0 ? "" : ".successor");
        var guest = HumanoidVisitors.enter(player, site.merchant(stall), Component.translatable(name), form,
                site.stall(stall));
        if (guest.isEmpty()) {
            arrival = COMING_LATER;
            return false;
        }
        var actor = guest.get();
        if (actor.entityTags().contains(STOCKED + site.visit())) {
            // 上一回开市重试时已经请到、摆好货了。
            return true;
        }
        actor.addTag(TAG);
        // 散市摘掉 TAG 以后也认得这是哪座庙哪一摊的摊主：死了按这个空摊、换人。
        actor.addTag(KEEPER_OF + site.altar().asLong() + "/" + stall.role);
        if (generation > 0) {
            actor.addTag(SUCCESSOR);
        }
        StoryPoses.wear(actor, stall);
        // 三位卖货的不会武，先求饶再跑；收货的看场子，会还手。
        StoryReactions.assign(actor, stall.sells() ? StoryReactions.PLEADER : StoryReactions.FIGHTER,
                TAG + site.visit());
        StoryEntrances.whenReady(actor, mob -> {
            mob.setYRot(site.facing(stall));
            mob.setYHeadRot(site.facing(stall));
            mob.setYBodyRot(site.facing(stall));
            if (mob.entityTags().contains(SUCCESSOR)) {
                StoryPoses.successor(mob, stall);
            } else {
                StoryPoses.keeper(mob, stall);
            }
        });
        try {
            CurrencyService.get(level.getServer()).parcels().arrive(actor, site.visit());
            if (stall.sells() && !GhostGoods.stock(level, actor, site, stall)) {
                arrival = "nothing stocked";
                return false;
            }
            if (stall == Stall.BUYER) {
                GhostCounter.fund(actor);
            }
            actor.addTag(STOCKED + site.visit());
            return true;
        } catch (TradeRejected rejected) {
            arrival = "parcel rejected " + rejected.getMessage();
            return false;
        }
    }

    void tick(ServerLevel level) {
        long clock = level.getOverworldClockTime();
        MarketSigns.lamps(level, sites.values());
        for (var altar : Set.copyOf(active)) {
            var site = sites.get(altar);
            if (site.phase() == Phase.RETIRING || !MidnightMarket.trading(clock, site.dawn())) {
                close(level, site, Optional.empty());
            }
        }
    }

    /**
     * 摊主死了（用户 12-18）：那一夜的市照「挨打散市」走，这一摊从下一夜起空 {@link #VACANT_NIGHTS} 夜，之后来新摊主。
     * 返回死的是哪座庙的哪一摊；认不出的不动。
     */
    Optional<Stall> slain(Mob mob) {
        var marker = mob.entityTags().stream().filter(tag -> tag.startsWith(KEEPER_OF)).findFirst();
        if (marker.isEmpty()) {
            return Optional.empty();
        }
        String[] parts = marker.get().substring(KEEPER_OF.length()).split("/");
        var site = sites.get(BlockPos.of(Long.parseLong(parts[0])));
        var stall = java.util.Arrays.stream(Stall.values()).filter(s -> s.role.equals(parts[1])).findFirst();
        if (site == null || stall.isEmpty() || !site.merchant(stall.get()).equals(mob.getUUID())) {
            return Optional.empty();
        }
        save(site.slain(stall.get(), VACANT_NIGHTS));
        return stall;
    }

    void close(ServerLevel level, Site site, Optional<UUID> striker) {
        if (site.phase() == Phase.OPEN) {
            save(site.retiring(striker));
        }
        for (var stall : site.stalls()) {
            // 空着的摊（摊主被打死未满 3 夜）本就没人：不等它那块地跑起来，不然市一直收不掉。
            if (!site.vacant(stall) && !level.isPositionEntityTicking(site.stall(stall))
                    && site.actor(level, stall) == null) {
                return;
            }
        }
        GhostWares.clear(level, site);
        if (StoryChat.market != null) {
            StoryChat.market.counter.dispersed(site);
        }
        for (var stall : site.stalls()) {
            var actor = site.actor(level, stall);
            if (actor != null) {
                try {
                    CurrencyService.get(level.getServer()).parcels().depart(actor, site.visit());
                } catch (TradeRejected rejected) {
                    return;
                }
                if (striker.isPresent()) {
                    // 有人动手散的市：摊主们各自逃开，不当面消失（用户 12-15）。
                    // 逃开的人不再是这一摊的摊主：摘掉鬼市的标，市散了就不能再找他看货、算账。
                    actor.removeTag(TAG);
                    HumanoidReactions.forget(actor);
                    HumanoidVisitors.flee(actor, striker.get());
                } else {
                    HumanoidVisitors.depart(level, actor.getUUID());
                }
            }
            if (site.layout().legacy() && stall != Stall.BOOKS) {
                MarketStall.Legacy.remove(level, site.stall(stall), MarketStall.Legacy.Light.WHITE);
            }
        }
        var retiring = sites.get(site.altar());
        save(retiring.with(site.dawn(), Phase.CLOSED, retiring.banned(), retiring.dispersed()));
    }
}
