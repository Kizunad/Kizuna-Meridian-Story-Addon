package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.currency.ParcelEscrow;
import dev.kizuna.meridian.currency.TradeRejected;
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
    enum Stall {
        RELICS(-5, "seller"), PARCELS(5, "buyer");
        final int offset;
        final String role;

        Stall(int offset, String role) {
            this.offset = offset;
            this.role = role;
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

    record Site(Layout layout, long dawn, Phase phase, List<UUID> banned, List<Long> dispersed) {
        private static final Codec<Site> CODEC = RecordCodecBuilder.create(b -> b.group(
                Layout.CODEC.fieldOf("temple").forGetter(Site::layout),
                Codec.LONG.fieldOf("dawn").forGetter(Site::dawn),
                Codec.STRING.xmap(Phase::valueOf, Phase::name).fieldOf("phase").forGetter(Site::phase),
                UUIDUtil.CODEC.listOf().fieldOf("refused").forGetter(Site::banned),
                Codec.LONG.listOf().fieldOf("dispersed").forGetter(Site::dispersed)
        ).apply(b, Site::new));

        BlockPos altar() {
            return layout.origin().offset(altarOffset(layout.version()));
        }

        /** 前庭：第一版是庙南十三格的空地；第二版是南阶下两摊之间的石板路。 */
        BlockPos yard() {
            return layout.legacy() ? altar().below().south(YARD_DISTANCE) : layout.origin().offset(YARD);
        }

        /** 摊主站位：第一版在前庭东西各五格现搭的摊里；第二版在庙自带的两座摊棚柜台后。 */
        BlockPos stall(Stall stall) {
            if (layout.legacy()) {
                return yard().east(stall.offset);
            }
            return layout.origin().offset(stall == Stall.RELICS ? RELICS_STALL : PARCELS_STALL);
        }

        /** 来客站位：第一版在摊北三格；第二版在柜台外靠石板路一侧。 */
        BlockPos front(Stall stall) {
            if (layout.legacy()) {
                return stall(stall).north(3);
            }
            return layout.origin().offset(stall == Stall.RELICS ? RELICS_FRONT : PARCELS_FRONT);
        }

        float facing() {
            return layout.legacy() ? FACE_NORTH : FACE_SOUTH;
        }

        UUID merchant(Stall stall) {
            return id(altar().asLong() + "/" + stall.role);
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
            return new Site(layout, dawn, Phase.RETIRING, List.copyOf(refused), List.copyOf(nights));
        }
    }

    static final String TAG = "meridian_story.midnight_trader";
    private static final float FACE_NORTH = 180.0F;
    private static final float FACE_SOUTH = 0.0F;
    static final int LEGACY = 1;
    static final int VERSION = 2;
    // 玄阴古庙（第二版）南阶下的两座摊棚：西边「旧货杂摊」卖旧物，东边「秘药杂符」收货。摊主站柜台后朝南。
    private static final BlockPos YARD = new BlockPos(23, 1, 46);
    private static final BlockPos RELICS_STALL = new BlockPos(15, 1, 44);
    private static final BlockPos PARCELS_STALL = new BlockPos(31, 1, 44);
    private static final BlockPos RELICS_FRONT = new BlockPos(17, 1, 46);
    private static final BlockPos PARCELS_FRONT = new BlockPos(29, 1, 46);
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
            for (var stall : Stall.values()) {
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
            return null;
        }
        if (old.phase() == Phase.OPEN && old.dawn() == dawn) {
            return old;
        }
        if (old.phase() != Phase.CLOSED || old.dawn() >= dawn || !intact(level, old)
                || !room(player, old)) {
            return null;
        }
        var site = new Site(old.layout(), dawn, Phase.OPEN, old.banned(), old.dispersed());
        if (old.layout().legacy()) {
            // 第一版庙前没有摊，开市现搭、收市拆走；第二版庙自带摊棚，不搭不拆。
            if (!MarketStall.Legacy.place(level, site.stall(Stall.RELICS), MarketStall.Legacy.Light.WHITE)) {
                return null;
            }
            if (!MarketStall.Legacy.place(level, site.stall(Stall.PARCELS), MarketStall.Legacy.Light.WHITE)) {
                MarketStall.Legacy.remove(level, site.stall(Stall.RELICS), MarketStall.Legacy.Light.WHITE);
                return null;
            }
        }
        save(site);
        for (var stall : Stall.values()) {
            if (!arrive(level, site, stall)) {
                close(level, site, Optional.empty());
                return null;
            }
        }
        return site;
    }

    private static boolean arrive(ServerLevel level, Site site, Stall stall) {
        var form = new HumanoidVisitors.Guest<>(EntityTypes.WANDERING_TRADER, HumanoidTier.TRUE_QI);
        var guest = HumanoidVisitors.arrive(level, site.stall(stall), site.merchant(stall),
                Component.translatable(MidnightMarket.KEY + stall.role), form);
        if (guest.isEmpty()) {
            return false;
        }
        var actor = guest.get();
        actor.addTag(TAG);
        StorySkins.dress(actor, stall == Stall.RELICS ? "ghost_oddsman" : "seal_receiver");
        actor.setYRot(site.facing());
        actor.setYHeadRot(site.facing());
        try {
            CurrencyService.get(level.getServer()).parcels().arrive(actor, site.visit());
            if (stall == Stall.RELICS) {
                return MarketOrders.stock(actor, site);
            }
            return true;
        } catch (TradeRejected rejected) {
            return false;
        }
    }

    void tick(ServerLevel level) {
        long clock = level.getOverworldClockTime();
        for (var altar : Set.copyOf(active)) {
            var site = sites.get(altar);
            if (site.phase() == Phase.RETIRING || !MidnightMarket.trading(clock, site.dawn())) {
                close(level, site, Optional.empty());
            }
        }
    }

    void close(ServerLevel level, Site site, Optional<UUID> striker) {
        if (site.phase() == Phase.OPEN) {
            save(site.retiring(striker));
        }
        for (var stall : Stall.values()) {
            if (!level.isPositionEntityTicking(site.stall(stall)) && site.actor(level, stall) == null) {
                return;
            }
        }
        for (var stall : Stall.values()) {
            var actor = site.actor(level, stall);
            if (actor != null) {
                try {
                    CurrencyService.get(level.getServer()).parcels().depart(actor, site.visit());
                } catch (TradeRejected rejected) {
                    return;
                }
                HumanoidVisitors.depart(level, actor.getUUID());
            }
            if (site.layout().legacy()) {
                MarketStall.Legacy.remove(level, site.stall(stall), MarketStall.Legacy.Light.WHITE);
            }
        }
        var retiring = sites.get(site.altar());
        save(new Site(site.layout(), site.dawn(), Phase.CLOSED, retiring.banned(), retiring.dispersed()));
    }
}
