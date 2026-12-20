package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.fabric.StoryRaidFixture;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Roadside;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import dev.kizuna.meridian.story.server.RoadsideRules;
import java.util.UUID;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

final class MountainScene {
    enum Terrain { TRAIL, CLIFF }
    enum Lot { GOOD, BAD }
    private static final int TILE = 16;
    private static final int WIDTH = 6;
    private static final int BASE = 4;
    private static final int LENGTH = 10;
    private static final int RISE = 2;
    private static final int FIRST_STEP = 4;
    private static final int LAST_STEP = 6;
    /**
     * 小路场景压住的区块半径。寻仇少年照正式规矩从 32–64 格外看不见处生成再走来，那一圈要在实体运行的区块里；
     * 只压一圈（±16–32 格）时 HumanoidApproaches 一个落脚点都找不到，少年不来、debt 开不了场。
     */
    private static final int SCENE_CHUNK_RADIUS =
            (int) Math.ceil(HumanoidApproaches.Plan.DEFAULT.farthest() / 16) + 1;
    /** 药崖连坡脚 53×46，崖脚在南沿：往北要压住三四个区块。 */
    private static final int LEDGE_CHUNK_RADIUS = 4;
    private static final int GOOD_LIMIT = 50;
    private static final int BAD_FLOOR = 80;
    private static final long ELAPSED = 6 * MountainEncounters.DAY;
    private final ServerPlayer player;
    private final StoryStore store = new StoryStore();
    final MountainEncounters events = new MountainEncounters(store);
    final BlockPos feet;
    /** CLIFF 场景立的那座药崖；TRAIL 为 null。 */
    final HerbLedge.Site ledge;
    private final BlockPos held;
    private final int heldRadius;

    MountainScene(ServerPlayer player, BlockPos column, Terrain terrain, Lot lot) {
        this.player = player;
        store.ready(player, "");
        var level = player.level();
        long seed = FallenCultivator.seed(player);
        var start = column;
        while (!RoadsideRules.opens(seed, FallenCultivator.tile(start))) {
            start = start.south(TILE);
        }
        level.getChunkAt(start);
        held = start;
        heldRadius = terrain == Terrain.CLIFF ? LEDGE_CHUNK_RADIUS : SCENE_CHUNK_RADIUS;
        forceSceneChunks(level, held, heldRadius);
        if (terrain == Terrain.CLIFF) {
            // 药崖按真放法（量地、整地、落模板）立在人面前，崖脚正落在这一签的格上。
            ledge = HerbLedge.Site.of(level, raiseLedge(level, start));
            feet = ledge.foot();
        } else {
            ledge = null;
            feet = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, start).above(BASE);
            prepare(terrain);
        }
        player.setGameMode(GameType.SURVIVAL);
        move(feet);
        player.setYRot(0);
        player.setYHeadRot(0);
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        long number = 1;
        int draw = RoadsideRules.roll(seed, number);
        while (lot == Lot.GOOD && draw >= GOOD_LIMIT || lot == Lot.BAD && draw < BAD_FLOOR) {
            draw = RoadsideRules.roll(seed, ++number);
        }
        long prior = number - 1;
        store.change(player, v -> {
            var road = v.progress().getRoadside().toBuilder().setCases(prior).build();
            return v.progress().toBuilder().setRoadside(road).build();
        });
    }

    private static BlockPos raiseLedge(ServerLevel level, BlockPos column) {
        int west = column.getX() - HerbLedge.FOOT.getX();
        int north = column.getZ() - HerbLedge.FOOT.getZ();
        var template = EmbeddedTemplate.of(level, HerbLedge.TEMPLATE);
        flatten(level, template, west, north, column.getY() - 1);
        var survey = template.survey(level, west, north, EmbeddedTemplate.GRADE_LIMIT);
        if (!(survey instanceof EmbeddedTemplate.Plot plot)) {
            throw new IllegalStateException("药崖测试地块量不过：" + survey);
        }
        var origin = plot.origin();
        if (!PropSites.build(level, HerbLedge.TEMPLATE, origin)) {
            throw new IllegalStateException("药崖没落成");
        }
        HerbLedge.get(level).register(origin);
        return origin;
    }

    /**
     * 测试场地是随机起点的空结构，量地范围里可能留着别的批次、别的用例或上一轮复用世界的东西
     * （凸起、坑、方块实体）。量地前先把占地连坡脚再外一圈清空，地面铺成 ground 这一层的草，
     * 底下垫实到整地深度，量出来的地块就只取决于本测试。
     */
    private static void flatten(ServerLevel level, EmbeddedTemplate template, int west, int north, int ground) {
        int reach = EmbeddedTemplate.SKIRT + 1;
        int bed = Math.max(level.getMinY() + 1, ground - EmbeddedTemplate.GRADE_LIMIT - 1);
        var air = Blocks.AIR.defaultBlockState();
        var stone = Blocks.STONE.defaultBlockState();
        var grass = Blocks.GRASS_BLOCK.defaultBlockState();
        var pos = new BlockPos.MutableBlockPos();
        for (int x = west - reach; x < west + template.width + reach; x++) {
            for (int z = north - reach; z < north + template.depth + reach; z++) {
                var chunk = level.getChunkAt(pos.set(x, ground, z));
                int roof = Math.max(chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z),
                        ground + template.height + EmbeddedTemplate.GRADE_LIMIT);
                for (int y = roof; y > ground; y--) {
                    put(level, pos.set(x, y, z), air);
                }
                put(level, pos.set(x, ground, z), grass);
                for (int y = ground - 1; y >= bed; y--) {
                    put(level, pos.set(x, y, z), stone);
                }
            }
        }
    }

    private static void put(ServerLevel level, BlockPos pos, BlockState state) {
        if (level.getBlockState(pos) != state) {
            level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        }
    }

    private static void forceSceneChunks(ServerLevel level, BlockPos center, int radius) {
        int chunkX = SectionPos.blockToSectionCoord(center.getX());
        int chunkZ = SectionPos.blockToSectionCoord(center.getZ());
        for (int offsetX = -radius; offsetX <= radius; offsetX++) {
            for (int offsetZ = -radius; offsetZ <= radius; offsetZ++) {
                int forcedX = chunkX + offsetX;
                int forcedZ = chunkZ + offsetZ;
                level.getChunk(forcedX, forcedZ);
                level.setChunkForced(forcedX, forcedZ, true /* forced */);
            }
        }
    }

    /** 压住的区块是否都在跑实体。 */
    boolean running() {
        for (int offsetX = -heldRadius; offsetX <= heldRadius; offsetX++) {
            for (int offsetZ = -heldRadius; offsetZ <= heldRadius; offsetZ++) {
                if (!player.level().isPositionEntityTicking(held.offset(offsetX * 16, 0, offsetZ * 16))) {
                    return false;
                }
            }
        }
        return true;
    }

    private void prepare(Terrain terrain) {
        var level = player.level();
        for (int x = -WIDTH; x <= WIDTH; x++) {
            for (int z = -WIDTH; z <= LENGTH; z++) {
                int rise = 0;
                if (terrain == Terrain.CLIFF && z >= FIRST_STEP) {
                    rise = 1;
                    if (z >= LAST_STEP) {
                        rise = RISE;
                    }
                }
                var floor = feet.offset(x, -1, z);
                level.getChunkAt(floor);
                for (int up = 0; up <= rise; up++) {
                    level.setBlockAndUpdate(floor.above(up), Blocks.STONE.defaultBlockState());
                }
                var surface = Blocks.GRASS_BLOCK;
                if (terrain == Terrain.TRAIL && x == 0) {
                    surface = Blocks.DIRT_PATH;
                }
                level.setBlockAndUpdate(floor.above(rise), surface.defaultBlockState());
            }
        }
        // 少年从外面走来：平台四边接坡、底下垫实，不然他只能走到悬空的台底下。
        WalkInGround.ramp(level, feet.below(), -WIDTH, WIDTH, -WIDTH, LENGTH, BASE);
    }

    void move(BlockPos pos) {
        player.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        player.level().getChunkSource().move(player);
        player.setOnGround(true /* onGround */);
    }

    Mob father() {
        return HumanoidVisitors.arrive(player.level(), feet.west(BASE), UUID.randomUUID(),
                Component.literal("沈石"), EntityTypes.VINDICATOR).orElseThrow();
    }

    void age() {
        long now = CrisisEncounters.current(player).orElseThrow().getOnlineTicks();
        StoryRaidFixture.roadClock(player, now + ELAPSED);
    }

    boolean enter() {
        return events.encounter(player, store.read(player).orElseThrow(), FallenCultivator.tile(feet));
    }

    Roadside road() {
        return store.read(player).orElseThrow().progress().getRoadside();
    }

    RoadsideCase current() {
        return road().getCurrent();
    }

    Mob actor(String id) {
        return MountainEncounters.actor(player, id).orElseThrow();
    }

    static ItemStack silver(int count) {
        var coin = BuiltInRegistries.ITEM.getValue(Identifier.parse("meridian_currency:silver_sycee"));
        return new ItemStack(coin, count);
    }

    void pick(RoadsideCase c) {
        var pos = BlockPos.of(c.getPlant());
        move(pos.west());
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false /* inside */);
        UseBlockCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, hit);
    }

    void tick() {
        var view = store.read(player).orElseThrow();
        events.tick(player, view, view.progress().getRoadside().getCurrent());
    }
}
