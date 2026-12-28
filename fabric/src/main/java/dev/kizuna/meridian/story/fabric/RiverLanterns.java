package dev.kizuna.meridian.story.fabric;

import com.mojang.math.Axis;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.story.server.WuxiaRules;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;

/**
 * 坠星被人赢走以后，练武场夜里没了剑光：看场子的在场边立两根桩，各搁一只灯笼。头三天搁歪了（斜放的展示方块，
 * 底下垫一格照明），之后扶正，换成真灯笼。只立一回；桩或灯被人拆了不补。
 */
final class RiverLanterns extends SavedData {
    private static final String TAG = "meridian_story.river_lantern";
    /** 离场心这么远，在场子里面、比试绕走的圈外。 */
    private static final int OUT = 9;
    private static final int CROOKED_DAYS = 3;
    private static final int LIGHT = 14;
    /** 两只各歪一边，度。 */
    private static final float[] TILT = {16F, -21F};
    private static final Codec<RiverLanterns> CODEC = RecordCodecBuilder.create(b -> b.group(
            BlockPos.CODEC.listOf().fieldOf("lamps").forGetter(lamps -> lamps.lamps),
            Codec.LONG.fieldOf("since").forGetter(lamps -> lamps.since),
            Codec.BOOL.fieldOf("straight").forGetter(lamps -> lamps.straight)).apply(b, RiverLanterns::new));
    private static final SavedDataType<RiverLanterns> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:river_lanterns"), () -> new RiverLanterns(List.of(), 0, false), CODEC, null);
    /** 灯搁的那一格，下面一格是桩。 */
    private final List<BlockPos> lamps;
    private long since;
    private boolean straight;

    private RiverLanterns(List<BlockPos> lamps, long since, boolean straight) {
        this.lamps = new ArrayList<>(lamps);
        this.since = since;
        this.straight = straight;
    }

    private static RiverLanterns get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    /** 坠星已经不在他手里时每次巡看调：没立的立上，歪满三天的扶正。 */
    static void hang(ServerLevel level, BlockPos center) {
        var state = get(level);
        if (state.lamps.isEmpty()) {
            state.put(level, center);
        } else if (!state.straight && level.getGameTime() - state.since >= CROOKED_DAYS * WuxiaRules.DAY) {
            state.straighten(level);
        }
    }

    private void put(ServerLevel level, BlockPos center) {
        var spots = new ArrayList<BlockPos>();
        for (var side : List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST)) {
            if (spots.size() < TILT.length) {
                FateSites.feet(level, center.above().relative(side, OUT)).ifPresent(spots::add);
            }
        }
        // 四边站不下两根桩（场子还没载全、堆了东西）就下回再来，不立半套。
        if (spots.size() < TILT.length) {
            return;
        }
        for (int i = 0; i < spots.size(); i++) {
            var lamp = spots.get(i).above();
            level.setBlock(spots.get(i), Blocks.SPRUCE_FENCE.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(lamp, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, LIGHT), Block.UPDATE_ALL);
            crooked(level, lamp, TILT[i]);
            lamps.add(lamp.immutable());
        }
        since = level.getGameTime();
        setDirty();
    }

    private void straighten(ServerLevel level) {
        if (!lamps.stream().allMatch(level::isLoaded)) {
            return;
        }
        for (var lamp : lamps) {
            level.getEntitiesOfClass(Display.BlockDisplay.class, new AABB(lamp).inflate(1),
                    shown -> shown.entityTags().contains(TAG)).forEach(Display::discard);
            if (!level.getBlockState(lamp).is(Blocks.LIGHT)) {
                continue;
            }
            boolean post = level.getBlockState(lamp.below()).is(Blocks.SPRUCE_FENCE);
            level.setBlock(lamp, (post ? Blocks.LANTERN : Blocks.AIR).defaultBlockState(), Block.UPDATE_ALL);
        }
        straight = true;
        setDirty();
    }

    private static void crooked(ServerLevel level, BlockPos at, float degrees) {
        var shown = EntityTypes.BLOCK_DISPLAY.create(level, EntitySpawnReason.EVENT);
        if (shown == null) {
            return;
        }
        // 绕灯底正中歪过去，底边还搁在桩顶上。
        var turn = Axis.ZP.rotationDegrees(degrees);
        var corner = new org.joml.Vector3f(-0.5F, 0, -0.5F).rotate(turn);
        var transformation = new CompoundTag();
        transformation.put("translation", floats(corner.x, corner.y, corner.z));
        transformation.put("left_rotation", floats(turn.x, turn.y, turn.z, turn.w));
        transformation.put("scale", floats(1, 1, 1));
        transformation.put("right_rotation", floats(0, 0, 0, 1));
        var tag = new CompoundTag();
        tag.put("block_state", NbtUtils.writeBlockState(Blocks.LANTERN.defaultBlockState()));
        tag.put(Display.TAG_TRANSFORMATION, transformation);
        shown.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        shown.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        shown.addTag(TAG);
        level.addFreshEntity(shown);
    }

    private static ListTag floats(float... values) {
        var list = new ListTag();
        for (float value : values) {
            list.add(FloatTag.valueOf(value));
        }
        return list;
    }

    /** 只给测试用：灯立在哪几格、扶正了没有。 */
    static List<BlockPos> lamps(ServerLevel level) {
        return List.copyOf(get(level).lamps);
    }

    static boolean straight(ServerLevel level) {
        return get(level).straight;
    }

    /** 只给测试用：把立灯的日子往前拨，或者整个收掉重来。 */
    static void age(ServerLevel level, long ticks) {
        get(level).since -= ticks;
    }

    static void clear(ServerLevel level) {
        var state = get(level);
        for (var lamp : state.lamps) {
            level.getEntitiesOfClass(Display.BlockDisplay.class, new AABB(lamp).inflate(1),
                    shown -> shown.entityTags().contains(TAG)).forEach(Display::discard);
            level.setBlock(lamp, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(lamp.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
        state.lamps.clear();
        state.straight = false;
        state.setDirty();
    }
}
