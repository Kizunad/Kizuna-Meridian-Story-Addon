package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/**
 * 白苇馆的弟子名册：谁睡弟子房哪张床、名牌挂讲堂墙上第几格。
 * 弟子房不在馆的模板里：头一个人拜师以后，等没人看得见时放进馆内西北角的空院，新老世界走同一条路。
 * 玩家在那块地上放过东西就不放，隔一阵再看；没有江湖布局的老世界没有这间屋，也不挂名牌。
 */
final class SectQuarters extends SavedData implements SectPlates.Roster {
    static final Identifier ROOM = Identifier.parse("meridian_story:sect/baiwei_dorm");
    private static final String HALL = "baiwei_guan";
    /** 小屋在馆模板里的位置和尺寸；最低一层是院里的地面。 */
    static final BlockPos CORNER = new BlockPos(7, 3, 7);
    static final BlockPos SIZE = new BlockPos(11, 9, 7);
    static final int BEDS = 2;
    /** 屋顶以上还可能立着原来的竹梢，往上清这么高。 */
    private static final int BAMBOO = 8;
    /** 名牌：讲堂东西两面内墙，柱子和窗子之间能挂的几格。 */
    private static final int PLATE_Y = 6;
    private static final int WEST = 31;
    private static final int EAST = 47;
    private static final int[] PLATE_Z = {11, 12, 13, 14, 8, 17};
    static final int PLATES = 2 * PLATE_Z.length;
    /** 离得比这近，背对着也算看得见。 */
    private static final double NEAR_ROOM = 24;
    private static final double NEAR_PLATE = 8;
    /** 有人在讲堂这么近，名牌留给他亲手挂，不趁没人看见时挂。 */
    private static final double COMPANY = 48;
    /** 那块地被玩家占着：隔这么久再看一回。 */
    private static final int RETRY = 6000;
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    /** 一名弟子：床号、名牌格号，没轮上是 -1；hung 是名牌已经挂上。 */
    record Pupil(UUID id, String name, int bed, int plate, boolean hung) {
        private static final Codec<Pupil> CODEC = RecordCodecBuilder.create(builder -> builder.group(
                UUIDUtil.STRING_CODEC.fieldOf("id").forGetter(Pupil::id),
                Codec.STRING.fieldOf("name").forGetter(Pupil::name),
                Codec.INT.fieldOf("bed").forGetter(Pupil::bed),
                Codec.INT.fieldOf("plate").forGetter(Pupil::plate),
                Codec.BOOL.fieldOf("hung").forGetter(Pupil::hung)
        ).apply(builder, Pupil::new));
    }

    /** 离了门、名牌还没摘的那一格。 */
    record Stale(int plate, String name) {
        private static final Codec<Stale> CODEC = RecordCodecBuilder.create(builder -> builder.group(
                Codec.INT.fieldOf("plate").forGetter(Stale::plate),
                Codec.STRING.fieldOf("name").forGetter(Stale::name)
        ).apply(builder, Stale::new));
    }

    /** 他安排住处时说哪一句。 */
    enum Lodging { MAKING, READY, FULL, NONE }

    static final Codec<SectQuarters> CODEC = RecordCodecBuilder.create(builder -> builder.group(
            Pupil.CODEC.listOf().fieldOf("pupils").forGetter(quarters -> quarters.pupils),
            Stale.CODEC.listOf().fieldOf("stale").forGetter(quarters -> quarters.stale),
            Codec.BOOL.fieldOf("placed").forGetter(quarters -> quarters.placed),
            Codec.BOOL.fieldOf("swept").forGetter(quarters -> quarters.swept)
    ).apply(builder, SectQuarters::new));
    private static final SavedDataType<SectQuarters> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:sect_quarters"), SectQuarters::new, CODEC, null);

    private final List<Pupil> pupils;
    private final List<Stale> stale;
    private boolean placed;
    private boolean swept;
    private boolean blocked;
    private int retryAt;

    SectQuarters() {
        this(List.of(), List.of(), false, false);
    }

    private SectQuarters(List<Pupil> pupils, List<Stale> stale, boolean placed, boolean swept) {
        this.pupils = new ArrayList<>(pupils);
        this.stale = new ArrayList<>(stale);
        this.placed = placed;
        this.swept = swept;
    }

    static SectQuarters get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    // ---- 名册 ----

    Optional<Pupil> pupil(UUID id) {
        return pupils.stream().filter(pupil -> pupil.id().equals(id)).findFirst();
    }

    /** 名册跟本人存档对齐：在门里的登上，辞了的除名、腾出床和名牌格。 */
    void sync(UUID id, String name, boolean member) {
        var known = pupil(id);
        if (known.isPresent() == member) {
            return;
        }
        if (member) {
            pupils.add(new Pupil(id, name, -1, -1, false));
        } else {
            pupils.remove(known.get());
            if (known.get().hung()) {
                stale.add(new Stale(known.get().plate(), known.get().name()));
            }
        }
        assign();
        setDirty();
    }

    /** 空出来的床和名牌格，照入门先后给还没轮上的人。 */
    private void assign() {
        for (int i = 0; i < pupils.size(); i++) {
            var pupil = pupils.get(i);
            int bed = pupil.bed() >= 0 ? pupil.bed() : IntStream.range(0, BEDS)
                    .filter(at -> pupils.stream().noneMatch(other -> other.bed() == at)).findFirst().orElse(-1);
            int plate = pupil.plate() >= 0 ? pupil.plate() : IntStream.range(0, PLATES)
                    .filter(at -> pupils.stream().noneMatch(other -> other.plate() == at)
                            && stale.stream().noneMatch(old -> old.plate() == at)).findFirst().orElse(-1);
            pupils.set(i, new Pupil(pupil.id(), pupil.name(), bed, plate, pupil.hung()));
        }
    }

    Lodging lodging(ServerLevel level, UUID id) {
        if (!placed && (blocked || hall(level).isEmpty())) {
            return Lodging.NONE;
        }
        if (pupil(id).filter(pupil -> pupil.bed() >= 0).isEmpty()) {
            return Lodging.FULL;
        }
        return placed ? Lodging.READY : Lodging.MAKING;
    }

    // ---- 盖房、挂牌 ----

    private static Optional<JianghuPlan.Piece> hall(ServerLevel level) {
        return JianghuLayout.get(level).pieces().stream()
                .filter(piece -> piece.plan.kind().equals(JianghuPlan.Piece.SITE)
                        && piece.plan.variant().equals(HALL) && piece.done() && !piece.abandoned)
                .map(piece -> piece.plan).findFirst();
    }

    /** 每秒看一次：该盖的房、该挂该摘的名牌，等没人看得见时动手。 */
    void advance(ServerLevel level) {
        if (pupils.isEmpty() && stale.isEmpty() && (swept || !placed)) {
            return;
        }
        var found = hall(level);
        if (found.isEmpty()) {
            return;
        }
        var origin = found.get().origin();
        var rotation = found.get().rotation();
        if (!placed && !pupils.isEmpty()) {
            place(level, origin, rotation);
        } else if (placed && !swept && loaded(level, area(origin, rotation))) {
            // 兴趣点隔一刻才登记，所以放完下一秒再撤：床留在里面，馆会被当成村子。
            swept = room(level, origin, rotation).sweep(level);
            setDirty();
        }
        plates(level, origin, rotation);
    }

    private void place(ServerLevel level, BlockPos origin, Rotation rotation) {
        int now = level.getServer().getTickCount();
        var area = area(origin, rotation);
        if (blocked && now < retryAt || !loaded(level, area) || seen(level, AABB.of(area), NEAR_ROOM)) {
            return;
        }
        blocked = !clear(level, origin, rotation);
        if (blocked) {
            retryAt = now + RETRY;
            return;
        }
        // 有人、牲口或挂着的东西在里面，等它走开。
        if (!level.getEntities((Entity) null, AABB.of(area), entity -> entity instanceof LivingEntity
                || entity instanceof BlockAttachedEntity).isEmpty()) {
            return;
        }
        build(level, origin, rotation);
        placed = true;
        setDirty();
    }

    private void plates(ServerLevel level, BlockPos origin, Rotation rotation) {
        boolean freed = stale.removeIf(old -> ready(level, plate(origin, rotation, old.plate()))
                && takeDown(level, plate(origin, rotation, old.plate()), old.name()));
        if (freed) {
            assign();
            setDirty();
        }
        for (int i = 0; i < pupils.size(); i++) {
            var pupil = pupils.get(i);
            if (pupil.hung() || pupil.plate() < 0) {
                continue;
            }
            var at = plate(origin, rotation, pupil.plate());
            boolean company = level.players().stream().anyMatch(player -> !player.isSpectator()
                    && at.closerToCenterThan(player.position(), COMPANY));
            if (!company && ready(level, at)) {
                hangFor(level, pupil.id());
            }
        }
    }

    /** 等着挂的一块名牌：谁的、哪一格、朝哪边。 */
    record Due(UUID pupil, BlockPos at, net.minecraft.core.Direction facing) { }

    /** 头一块等着挂、那一格又空着的名牌；讲堂没载入时为空。 */
    @Override
    public Optional<Due> waiting(ServerLevel level) {
        if (pupils.stream().allMatch(pupil -> pupil.hung() || pupil.plate() < 0)) {
            return Optional.empty();
        }
        return hall(level).flatMap(hall -> pupils.stream().filter(pupil -> !pupil.hung() && pupil.plate() >= 0)
                .map(pupil -> new Due(pupil.id(), plate(hall.origin(), hall.rotation(), pupil.plate()),
                        facing(hall.rotation(), pupil.plate())))
                .filter(due -> level.isPositionEntityTicking(due.at()) && level.getBlockState(due.at()).isAir())
                .findFirst());
    }

    /** 把这名弟子的名牌挂上。 */
    @Override
    public void hangFor(ServerLevel level, UUID id) {
        var pupil = pupil(id);
        var hall = hall(level);
        if (pupil.isEmpty() || pupil.get().hung() || pupil.get().plate() < 0 || hall.isEmpty()) {
            return;
        }
        var who = pupil.get();
        var rotation = hall.get().rotation();
        if (hang(level, plate(hall.get().origin(), rotation, who.plate()), facing(rotation, who.plate()), who.name())) {
            pupils.set(pupils.indexOf(who), new Pupil(who.id(), who.name(), who.bed(), who.plate(), true));
            setDirty();
        }
    }

    private static boolean ready(ServerLevel level, BlockPos at) {
        return level.getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4) != null
                && !seen(level, new AABB(at), NEAR_PLATE);
    }

    // ---- 位置 ----

    static BlockPos at(BlockPos origin, Rotation rotation, BlockPos local) {
        return origin.offset(StructureTemplate.transform(local, Mirror.NONE, rotation, BlockPos.ZERO));
    }

    static BoundingBox area(BlockPos origin, Rotation rotation) {
        return BoundingBox.fromCorners(at(origin, rotation, CORNER),
                at(origin, rotation, CORNER.offset(SIZE).offset(-1, -1, -1)));
    }

    /** 名牌挂在哪一格：先西墙后东墙，都朝屋里。 */
    static BlockPos plate(BlockPos origin, Rotation rotation, int slot) {
        return at(origin, rotation, new BlockPos(slot < PLATE_Z.length ? WEST : EAST, PLATE_Y,
                PLATE_Z[slot % PLATE_Z.length]));
    }

    static net.minecraft.core.Direction facing(Rotation rotation, int slot) {
        return rotation.rotate(slot < PLATE_Z.length ? net.minecraft.core.Direction.EAST
                : net.minecraft.core.Direction.WEST);
    }

    private static boolean loaded(ServerLevel level, BoundingBox area) {
        for (int x = area.minX() >> 4; x <= area.maxX() >> 4; x++) {
            for (int z = area.minZ() >> 4; z <= area.maxZ() >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 有没有人看得见这一片：近处一律算；远处脸朝着这边、到八个角或中心有一条线没挡住也算。
     * 超出服务器视距的人看不见，不量；量视线要读沿途的方块，没载入的区块会被当场同步载入，有没载入的也算望不到。
     */
    static boolean seen(ServerLevel level, AABB box, double near) {
        return seen(level, box, near, level.getServer().getPlayerList().getViewDistance() * 16.0);
    }

    /** 同上，最远看多远由调用方给；测试服务器的视距是零，用例自己给一个。 */
    static boolean seen(ServerLevel level, AABB box, double near, double far) {
        for (var player : level.players()) {
            if (player.isSpectator()) {
                continue;
            }
            var eye = player.getEyePosition();
            double distance = box.distanceToSqr(eye);
            if (distance < near * near) {
                return true;
            }
            if (distance > far * far) {
                continue;
            }
            var look = player.getLookAngle();
            for (int i = 0; i <= 8; i++) {
                var point = i == 8 ? box.getCenter() : new Vec3((i & 1) == 0 ? box.minX : box.maxX,
                        (i & 2) == 0 ? box.minY : box.maxY, (i & 4) == 0 ? box.minZ : box.maxZ);
                if (look.dot(point.subtract(eye)) > 0
                        && loaded(level, BoundingBox.fromCorners(BlockPos.containing(eye), BlockPos.containing(point)))
                        && level.clip(new ClipContext(eye, point,
                        ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, CollisionContext.empty()))
                        .getType() == HitResult.Type.MISS) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---- 动手 ----

    private static JianghuBuild room(ServerLevel level, BlockPos origin, Rotation rotation) {
        return JianghuBuild.cells(level.getStructureManager(), ROOM, at(origin, rotation, CORNER), rotation,
                JianghuBuild.Mode.WHOLE);
    }

    /** 馆模板里小屋占的那一片，原来该是什么（世界坐标，已转好）。 */
    static Map<BlockPos, BlockState> yard(ServerLevel level, BlockPos origin, Rotation rotation) {
        var template = level.getStructureManager().get(JianghuPlan.template(HALL)).orElseThrow();
        var area = BoundingBox.fromCorners(CORNER, CORNER.offset(SIZE).offset(-1, -1, -1));
        var cells = new HashMap<BlockPos, BlockState>();
        for (var info : ((GraveTemplateAccessor) template).meridianStory$palettes().getFirst().blocks()) {
            if (area.isInside(info.pos()) && !info.state().is(Blocks.STRUCTURE_VOID)) {
                cells.put(at(origin, rotation, info.pos()), info.state().rotate(rotation));
            }
        }
        return cells;
    }

    /** 那块地还是馆里原来的样子：挖掉的不要紧，长出来的草木、地皮变样不要紧，多出别的方块就是有人放的。 */
    static boolean clear(ServerLevel level, BlockPos origin, Rotation rotation) {
        var yard = yard(level, origin, rotation);
        var area = area(origin, rotation);
        for (var pos : BlockPos.betweenClosed(area.minX(), area.minY(), area.minZ(), area.maxX(), area.maxY(),
                area.maxZ())) {
            var state = level.getBlockState(pos);
            var was = yard.get(pos);
            boolean soil = pos.getY() == area.minY() && (state.is(BlockTags.DIRT) || state.is(Blocks.GRASS_BLOCK)
                    || state.is(Blocks.MOSS_BLOCK) || state.is(Blocks.PODZOL));
            if (!state.isAir() && !soil && !state.is(Blocks.BAMBOO) && !state.is(Blocks.BAMBOO_SAPLING)
                    && !state.canBeReplaced() && (was == null || !state.is(was.getBlock()))) {
                return false;
            }
        }
        return true;
    }

    /** 一次放完，再把屋顶上方剩下的竹梢清掉。 */
    static void build(ServerLevel level, BlockPos origin, Rotation rotation) {
        var room = room(level, origin, rotation);
        var area = area(origin, rotation);
        for (int x = area.minX() >> 4; x <= area.maxX() >> 4; x++) {
            for (int z = area.minZ() >> 4; z <= area.maxZ() >> 4; z++) {
                long chunk = net.minecraft.world.level.ChunkPos.pack(x, z);
                room.step(level, chunk, 0, room.work(chunk));
            }
        }
        for (var pos : BlockPos.betweenClosed(area.minX(), area.maxY() + 1, area.minZ(), area.maxX(),
                area.maxY() + BAMBOO, area.maxZ())) {
            if (level.getBlockState(pos).is(Blocks.BAMBOO)) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
            }
        }
    }

    /** 挂一块写着名字的木牌，上蜡；那一格被别的东西占着就先不挂。 */
    static boolean hang(ServerLevel level, BlockPos at, net.minecraft.core.Direction facing, String name) {
        if (!level.getBlockState(at).isAir()) {
            return false;
        }
        var state = Blocks.SPRUCE_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, facing);
        level.setBlock(at, state, FLAGS);
        if (level.getBlockEntity(at) instanceof SignBlockEntity sign) {
            sign.setText(sign.getFrontText().setMessage(1, Component.literal(name)), true /* front */);
            sign.setWaxed(true);
            sign.setChanged();
            level.sendBlockUpdated(at, state, state, Block.UPDATE_CLIENTS);
        }
        return true;
    }

    /** 摘牌：只摘写着这个名字的那一块；早被人拆了、换成别的，就当已经摘了。 */
    static boolean takeDown(ServerLevel level, BlockPos at, String name) {
        if (level.getBlockState(at).is(Blocks.SPRUCE_WALL_SIGN) && level.getBlockEntity(at) instanceof SignBlockEntity sign
                && sign.getFrontText().getMessage(1, false).getString().equals(name)) {
            level.setBlock(at, Blocks.AIR.defaultBlockState(), FLAGS);
        }
        return true;
    }

    static void sync(ServerPlayer player, boolean member) {
        get(player.level().getServer()).sync(player.getUUID(), player.getScoreboardName(), member);
    }
}
