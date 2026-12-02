package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 传功山洞：用户搭的第二版（50×35×56，自带山体，洞口朝东）。常驻，嵌进地形一次、登记进存档，之后就近复用。
 *
 * <p>站位按用户在模板上摆的标记（handoff/props-markers-20261130/markers.md），相对模板西北角、山脚那一层：
 * 洞口 (32,4,28)，进洞往西；老人坐在石榻 (12–13,5,28–29) 上 (13,6,29)，面朝东望着洞口；
 * 榻边的展示框 (13,6,30) 平放在磨制凝灰岩上，框里是这一案的青玉佩本物。
 *
 * <p>第一版（15×10×19，随包 mountain_retreat，可四向转着嵌坡）老档已放下的洞照旧认，坐标见 {@link Legacy}。
 */
final class MountainRetreats extends SavedData {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    static final Identifier TEMPLATE = Identifier.parse("meridian_story:heritage_cave");
    static final int VERSION = 2;
    static final BlockPos MOUTH = new BlockPos(32, 4, 28);
    /** 老人坐的那格：石榻上的地毯。 */
    static final BlockPos ELDER = new BlockPos(13, 6, 29);
    /** 榻边一格：老人先在这里落脚再坐上榻；来人站这里说话，夜里来的弟子也站这里。 */
    static final BlockPos BEDSIDE = new BlockPos(14, 6, 29);
    /** 榻后壁上那块錾纹石砖：玉佩丢了，到这里右键补领。 */
    static final BlockPos TABLE = new BlockPos(11, 7, 28);
    /** 婉拒以后札记留在榻头。 */
    static final BlockPos NOTES = new BlockPos(12, 6, 28);
    /** 展示框所在格，框面朝上，贴着下面那块磨制凝灰岩。 */
    static final BlockPos FRAME = new BlockPos(13, 6, 30);
    /** 石榻的一块平滑石，验洞完好用。 */
    private static final BlockPos BED = new BlockPos(13, 5, 29);
    /** 老人朝东（洞口）。 */
    static final float ELDER_YAW = Direction.EAST.toYRot();
    /** 这么远以内有山洞就复用。新洞只落在视距外的新地上，复用半径要盖得住（见 {@link HerbLedge}）。 */
    private static final int REUSE = 768;
    private static final int GRADE_LIMIT = 12;
    static final String CLAIM = "cave";
    /** 洞口到榻边的寻路预算。 */
    static final int WALK_BUDGET = 4096;

    /** 第一版山洞（随包 15×10×19）的坐标，老档已放下的照旧用。 */
    static final class Legacy {
        static final int VERSION = 1;
        static final BlockPos MOUTH = new BlockPos(7, 1, 0);
        static final BlockPos ELDER = new BlockPos(6, 1, 12);
        static final BlockPos TABLE = new BlockPos(5, 1, 12);

        private Legacy() { }
    }

    record Site(BlockPos mouth, Rotation direction, int version, String caseId) {
        static final Codec<Site> CODEC = RecordCodecBuilder.create(b -> b.group(
                BlockPos.CODEC.fieldOf("mouth").forGetter(Site::mouth),
                Codec.STRING.xmap(Rotation::valueOf, Rotation::name).fieldOf("rotation").forGetter(Site::direction),
                Codec.INT.fieldOf("template_version").forGetter(Site::version),
                Codec.STRING.fieldOf("case").forGetter(Site::caseId)
        ).apply(b, Site::new));

        boolean legacy() {
            return version == Legacy.VERSION;
        }

        /** 模板坐标 local 在世界里的格子；第一版按它自己的洞口和转向算。 */
        BlockPos at(BlockPos local) {
            if (legacy()) {
                return mouth.offset(local.subtract(Legacy.MOUTH).rotate(direction));
            }
            return mouth.offset(local.subtract(MOUTH));
        }

        BlockPos elder() {
            return at(legacy() ? Legacy.ELDER : ELDER);
        }

        /** 来人、弟子站的那格：第一版就是老人站的地方，第二版是榻边。 */
        BlockPos bedside() {
            return at(legacy() ? Legacy.ELDER : BEDSIDE);
        }

        BlockPos table() {
            return at(legacy() ? Legacy.TABLE : TABLE);
        }

        BlockPos notes() {
            return legacy() ? at(Legacy.TABLE).above() : at(NOTES);
        }

        Optional<BlockPos> frame() {
            return legacy() ? Optional.empty() : Optional.of(at(FRAME));
        }

        boolean walkable(ServerLevel level) {
            if (legacy()) {
                for (int depth = Legacy.MOUTH.getZ(); depth <= Legacy.ELDER.getZ(); depth++) {
                    if (!stands(level, at(Legacy.MOUTH.south(depth)))) {
                        return false;
                    }
                }
                return level.isLoaded(table()) && level.getBlockState(table()).is(Blocks.CHISELED_STONE_BRICKS)
                        && stands(level, at(Legacy.MOUTH.north())) && stands(level, elder());
            }
            return level.isLoaded(table()) && level.getBlockState(table()).is(Blocks.CHISELED_STONE_BRICKS)
                    && level.getBlockState(at(BED)).is(Blocks.SMOOTH_STONE)
                    && PropSites.stands(level, elder()) && PropSites.stands(level, bedside())
                    && PropSites.reachable(level, mouth, bedside(), WALK_BUDGET);
        }
    }

    private static final Codec<MountainRetreats> CODEC = RecordCodecBuilder.create(b -> b.group(
            Site.CODEC.listOf().fieldOf("sites").forGetter(data -> List.copyOf(data.byMouth.values())),
            UUIDUtil.CODEC.listOf().optionalFieldOf("departures", List.of())
                    .forGetter(data -> List.copyOf(data.departures))
    ).apply(b, MountainRetreats::new));
    private static final SavedDataType<MountainRetreats> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:mountain_retreats"), () -> new MountainRetreats(List.of(), List.of()),
            CODEC, null);
    private final Map<BlockPos, Site> byMouth = new HashMap<>();
    private final Set<UUID> departures;

    private MountainRetreats(List<Site> sites, List<UUID> departures) {
        sites.forEach(site -> byMouth.put(site.mouth(), site));
        this.departures = new HashSet<>(departures);
    }

    void depart(ServerLevel level, UUID actor) {
        if (level.getEntity(actor) != null) {
            HumanoidVisitors.depart(level, actor);
            if (departures.remove(actor)) {
                setDirty();
            }
        } else if (departures.add(actor)) {
            setDirty();
        }
    }

    void loaded(ServerLevel level, UUID actor) {
        if (departures.contains(actor)) {
            level.getServer().execute(() -> depart(level, actor));
        }
    }

    static MountainRetreats get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }

    /** 附近最近的一座新版山洞；老档第一版的洞只给进行中的旧案用，不再开新案。 */
    Optional<Site> nearby(BlockPos feet) {
        return byMouth.values().stream().filter(site -> !site.legacy() && site.mouth().closerThan(feet, REUSE))
                .min(Comparator.comparingDouble(site -> feet.distSqr(site.mouth())));
    }

    Site site(long mouth) {
        return byMouth.get(BlockPos.of(mouth));
    }

    void assign(Site site, String owner) {
        byMouth.put(site.mouth(), new Site(site.mouth(), site.direction(), site.version(), owner));
        setDirty();
    }

    void release(long mouth, String owner) {
        var site = site(mouth);
        if (site != null && site.caseId().equals(owner)) {
            assign(site, "");
        }
    }

    /** 附近没有山洞时，在玩家视距外的新地上嵌一座（{@link PropSites#commission}），落成后登记进存档。 */
    void search(ServerPlayer player) {
        var level = player.level();
        PropSites.commission(player, TEMPLATE, CLAIM, GRADE_LIMIT, origin -> {
            var site = get(level).register(level, origin);
            LOGGER.info("传功山洞落成 {}，洞口 {}", origin.toShortString(), site.mouth().toShortString());
        });
    }

    /** 老档迁移：登记过的山洞报给新地登记。第一版的洞按洞口四周 20 格估。 */
    void footprints(ServerLevel level, Footprints.Sink sink) {
        for (var site : byMouth.values()) {
            var box = site.legacy() ? new net.minecraft.world.level.levelgen.structure.BoundingBox(site.mouth()).inflatedBy(20)
                    : PropSites.footprint(level, TEMPLATE, site.mouth().subtract(MOUTH));
            sink.accept(CLAIM + "/" + site.mouth().subtract(site.legacy() ? BlockPos.ZERO : MOUTH).asLong(), box,
                    FreshGround.State.BUILT);
        }
    }

    /** 模板已落在 origin：登记，挂上空展示框。 */
    Site register(ServerLevel level, BlockPos origin) {
        var site = new Site(origin.offset(MOUTH), Rotation.NONE, VERSION, "");
        assign(site, "");
        hangFrame(level, site);
        return site;
    }

    private static void hangFrame(ServerLevel level, Site site) {
        site.frame().filter(pos -> frame(level, site).isEmpty()).ifPresent(pos -> {
            var frame = new ItemFrame(level, pos, Direction.UP);
            if (frame.survives()) {
                level.addFreshEntity(frame);
            }
        });
    }

    static Optional<ItemFrame> frame(ServerLevel level, Site site) {
        return site.frame().flatMap(pos -> level.getEntitiesOfClass(ItemFrame.class, new AABB(pos),
                frame -> frame.getPos().equals(pos)).stream().findFirst());
    }

    /** 开案时把这一案的玉佩放进空框；框不在或框里有别的东西就不放，玉佩照旧在老人身上。 */
    static boolean hangJade(ServerLevel level, Site site, ItemStack jade) {
        var frame = frame(level, site);
        if (frame.isEmpty() || !frame.get().getItem().isEmpty()) {
            return false;
        }
        frame.get().setItem(jade.copy(), false /* update neighbours */);
        return true;
    }

    /** 框里那枚是不是这一案的玉佩（老档的绿宝石玉佩也认）。 */
    static boolean framed(ServerLevel level, Site site, ItemStack jade) {
        return frame(level, site).filter(frame -> BequestGoods.same(frame.getItem(), jade)).isPresent();
    }

    /** 从框里取下这一案的玉佩，框留空。 */
    static ItemStack takeJade(ServerLevel level, Site site, ItemStack jade) {
        var frame = frame(level, site).filter(found -> BequestGoods.same(found.getItem(), jade));
        if (frame.isEmpty()) {
            return ItemStack.EMPTY;
        }
        var taken = frame.get().getItem().copy();
        frame.get().setItem(ItemStack.EMPTY, false /* update neighbours */);
        return taken;
    }

    static boolean stands(ServerLevel level, BlockPos pos) {
        return level.isLoaded(pos) && level.getBlockState(pos.below()).isSolid()
                && level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir();
    }

    private static final int PATH_BUDGET = 768;
    private static final int STEP_HEIGHT = 1;

    /** 第一版的寻路：只走平地和一格台阶。新版用 {@link PropSites#reachable}。 */
    static boolean reachable(ServerLevel level, BlockPos start, BlockPos goal) {
        var seen = new java.util.HashSet<BlockPos>();
        var queue = new java.util.PriorityQueue<BlockPos>(Comparator.comparingDouble(goal::distSqr));
        queue.add(start);
        seen.add(start);
        while (!queue.isEmpty() && seen.size() < PATH_BUDGET) {
            var pos = queue.remove();
            if (pos.equals(goal)) {
                return true;
            }
            for (var direction : Direction.Plane.HORIZONTAL) {
                var adjacent = pos.relative(direction);
                for (int dy = -STEP_HEIGHT; dy <= STEP_HEIGHT; dy++) {
                    var next = adjacent.above(dy);
                    if (stands(level, next) && (dy <= 0 || level.getBlockState(pos.above(2)).isAir())
                            && (dy >= 0 || level.getBlockState(adjacent.above()).isAir()) && seen.add(next)) {
                        queue.add(next);
                    }
                }
            }
        }
        return false;
    }
}
