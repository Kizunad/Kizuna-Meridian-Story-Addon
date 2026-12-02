package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import dev.kizuna.meridian.story.server.RoadsideRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 药崖：用户搭的采药崖（47×37×40，自带山体）。太大，不现搭现拆：像山洞那样常驻，嵌进地形一次，登记进存档，
 * 之后在附近行路时就近复用。并蒂凋零玫瑰开在崖顶那朵铃兰的格上，采完、收场再换回铃兰。
 *
 * <p>站位按用户在模板上摆的标记（handoff/props-markers-20261130/markers.md），相对模板西北角、崖脚那一层：
 * 花 (21,29,20)、崖脚 (22,0,37)、采药人 (26,21,24) 半崖、买家 (21,12,26) 下层台地、狼 (23,28,18) 崖顶花旁。
 *
 * <p>存档沿用原来的「格 → 案号」表；登记的崖另记一行 {@code ledge/<原点>} → 模板版本。
 * 第一版小药崖（7×4×7，随案现种）的旧行留着不动。
 */
final class HerbLedge extends SavedData {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    static final int VERSION = 2;
    static final Identifier TEMPLATE = Identifier.parse("meridian_story:herb_ledge");
    static final BlockPos FLOWER = new BlockPos(21, 29, 20);
    static final BlockPos FOOT = new BlockPos(22, 0, 37);
    static final BlockPos PARTNER = new BlockPos(26, 21, 24);
    static final BlockPos BUYER = new BlockPos(21, 12, 26);
    static final BlockPos WOLF = new BlockPos(23, 28, 18);
    /** 朝向（度，原版偏航：南 0、西 90、北 180、东 -90）：采药人朝西北望花，买家、狼朝南。 */
    static final float PARTNER_YAW = 135;
    static final float BUYER_YAW = 0;
    static final float WOLF_YAW = 0;
    /** 崖脚离玩家几格以内，才在这座崖上开场。 */
    static final int NEAR = 24;
    /**
     * 这么远以内已有药崖，就不另起一座。新崖只落在没生成过的地上，从视距外起找（视距 32 时五百多格），
     * 复用半径要盖得住，不然每次都嫌附近没有又去起新的。
     */
    private static final int REUSE = 768;
    private static final int GRADE_LIMIT = 12;
    static final String CLAIM = "herb_ledge";
    /** 起崖落空以后隔多久再试（刻）。 */
    private static final int RETRY = 1200;
    /** 路过的签里几签起一座崖。 */
    private static final int RAISE_ODDS = 3;
    /** 崖脚到花的寻路预算：崖高近 30 格，要绕到崖背上去。 */
    static final int CLIMB_BUDGET = 8192;
    private static final String LEDGE = "ledge/";
    private static final int MIDDAY_END = 12_000;
    static final Codec<HerbLedge> CODEC = Codec.unboundedMap(Codec.STRING, Codec.STRING)
            .xmap(HerbLedge::new, data -> data.owners);
    private static final SavedDataType<HerbLedge> TYPE = new SavedDataType<>(TEMPLATE,
            () -> new HerbLedge(Map.of()), CODEC, null);
    private final Map<String, String> owners;
    private long nextRaise;

    private HerbLedge(Map<String, String> owners) {
        this.owners = new HashMap<>(owners);
    }

    record Site(BlockPos origin, BlockPos foot, BlockPos flower, BlockPos partner, BlockPos buyer, BlockPos wolf) {
        /** 崖脚在模板外沿，落在整过的天然地上，就近找站得住的一格；其余都在崖身上，照标记。 */
        static Site of(ServerLevel level, BlockPos origin) {
            return new Site(origin, PropSites.settle(level, origin.offset(FOOT)), origin.offset(FLOWER),
                    origin.offset(PARTNER), origin.offset(BUYER), origin.offset(WOLF));
        }
    }

    static HerbLedge get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }

    private static String key(BlockPos pos) {
        return Long.toString(pos.asLong());
    }

    String owner(BlockPos pos) {
        return owners.get(key(pos));
    }

    private java.util.stream.Stream<BlockPos> ledges() {
        return owners.keySet().stream().filter(k -> k.startsWith(LEDGE))
                .map(k -> BlockPos.of(Long.parseLong(k.substring(LEDGE.length()))));
    }

    /** 离 feet 最近的一座登记过的药崖。 */
    Optional<Site> nearest(ServerLevel level, BlockPos feet) {
        return ledges().min(Comparator.comparingDouble(origin -> origin.offset(FOOT).distSqr(feet)))
                .map(origin -> Site.of(level, origin));
    }

    private boolean free(Site site) {
        String owner = owner(site.flower());
        return owner == null || owner.isEmpty();
    }

    static Optional<Site> find(ServerPlayer player, StoryStore.View view) {
        var level = player.level();
        if (!season(player, view)) {
            return Optional.empty();
        }
        return find(level, player.blockPosition());
    }

    private static boolean season(ServerPlayer player, StoryStore.View view) {
        var level = player.level();
        return Math.floorMod(level.getOverworldClockTime(), MountainEncounters.DAY) < MIDDAY_END
                && view.facts().ticks() >= view.progress().getRoadside()
                        .getRestByKindOrDefault(HerbHarvest.KIND, 0L);
    }

    /** 人走到一座药崖的崖脚附近、崖顶那朵花没人占、崖还完好时，就在这座崖上开场。 */
    static Optional<Site> find(ServerLevel level, BlockPos feet) {
        var ledges = get(level);
        return ledges.nearest(level, feet).filter(site -> site.foot().closerThan(feet, NEAR) && ledges.free(site)
                && intact(level, site));
    }

    static boolean intact(ServerLevel level, Site site) {
        var flower = level.getBlockState(site.flower());
        return level.isLoaded(site.flower()) && level.isLoaded(site.foot())
                && (flower.is(Blocks.LILY_OF_THE_VALLEY) || flower.isAir())
                && level.getBlockState(site.flower().below()).is(Blocks.MOSS_BLOCK)
                && PropSites.stands(level, site.foot());
    }

    /**
     * 山里、林子里的路上有几率起一座药崖：群系是山地、丘陵、林地或针叶林，这一签开事，再三签取一；
     * 附近没有、上午、休整期过了。只落在没生成过的新地上：从玩家视距外、朝向那一半往外找（{@link PropSites#commission}），
     * 找到就整地落崖、登记；人以后走到崖脚才开场。
     */
    boolean raise(ServerPlayer player, StoryStore.View view, long tile) {
        var level = player.level();
        long now = level.getGameTime();
        var biome = level.getBiome(player.blockPosition());
        boolean wild = biome.is(BiomeTags.IS_MOUNTAIN) || biome.is(BiomeTags.IS_HILL) || biome.is(BiomeTags.IS_FOREST)
                || biome.is(BiomeTags.IS_TAIGA);
        if (now < nextRaise || !wild || !season(player, view)
                || !RoadsideRules.opens(FallenCultivator.seed(player), tile)
                || Math.floorMod(Long.hashCode(tile), RAISE_ODDS) != 0
                || nearest(level, player.blockPosition()).filter(site -> site.foot()
                        .closerThan(player.blockPosition(), REUSE)).isPresent()) {
            return false;
        }
        nextRaise = now + RETRY;
        return PropSites.commission(player, TEMPLATE, CLAIM, GRADE_LIMIT, origin -> {
            get(level).register(origin);
            LOGGER.info("药崖落成 {}", origin.toShortString());
        });
    }

    /** 老档迁移：登记过的药崖报给新地登记。 */
    void footprints(ServerLevel level, Footprints.Sink sink) {
        ledges().forEach(origin -> sink.accept(CLAIM + "/" + origin.asLong(),
                PropSites.footprint(level, TEMPLATE, origin), FreshGround.State.BUILT));
    }

    void register(BlockPos origin) {
        owners.put(LEDGE + origin.asLong(), Integer.toString(VERSION));
        setDirty();
    }

    boolean plant(ServerLevel level, BlockPos flower, String owner) {
        var current = owner(flower);
        var site = ledges().filter(origin -> origin.offset(FLOWER).equals(flower)).findFirst()
                .map(origin -> Site.of(level, origin));
        if (current != null && !current.isEmpty() || site.isEmpty() || !intact(level, site.get())) {
            return false;
        }
        level.setBlock(flower, Blocks.WITHER_ROSE.defaultBlockState(), Block.UPDATE_ALL);
        owners.put(key(flower), owner);
        setDirty();
        return true;
    }

    boolean harvest(ServerLevel level, BlockPos flower, String owner) {
        if (!owner.equals(owner(flower)) || !level.getBlockState(flower).is(Blocks.WITHER_ROSE)) {
            return false;
        }
        level.setBlock(flower, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        return true;
    }

    /** 收场：剩下的并蒂玫瑰收走，崖顶那格换回铃兰，下一案还能在这座崖上开。 */
    void retire(ServerLevel level, BlockPos flower, String owner) {
        if (owner.equals(owner(flower))) {
            harvest(level, flower, owner);
            owners.put(key(flower), "");
            if (level.isLoaded(flower) && level.getBlockState(flower).isAir()
                    && level.getBlockState(flower.below()).is(Blocks.MOSS_BLOCK)) {
                level.setBlock(flower, Blocks.LILY_OF_THE_VALLEY.defaultBlockState(), Block.UPDATE_ALL);
            }
            setDirty();
        }
    }
}
