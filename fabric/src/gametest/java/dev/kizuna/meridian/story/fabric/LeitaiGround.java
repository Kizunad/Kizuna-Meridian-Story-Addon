package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.PoiTypeTags;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.entity.BannerBlockEntity;
import net.minecraft.world.level.block.entity.BellBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;

/**
 * 测试世界里的一块场地：西边是一座村子的假外框，东边留给论剑观武台。
 * 东边三档候选地连收坡圈所压的区块由夹具强制载入，别的三边不载入，量地时自然落空。
 */
final class LeitaiGround {
    static final int HALF_VILLAGE = 10;
    /** 村子外框到东边最近一档候选地的距离。 */
    static final int NEAR_GAP = 16;
    /** 东边最远一档候选地的距离。 */
    static final int FAR_GAP = 48;
    private static final int APRON = 2;
    private static final int LIFT = 8;
    private static final double SWELL = 1.5;
    private static final double WAVE_X = 7.0;
    private static final double WAVE_Z = 9.0;
    private static final int TREE_EVERY_X = 9;
    private static final int TREE_EVERY_Z = 11;
    private static final int TRUNK = 4;
    private static final int GRASS_EVERY = 5;
    private static final int SNOW_EVERY = 13;
    /** 模板里门楼正中在南北方向上的位置。 */
    private static final int GATE_Z = 25;
    private static final int SCAN_ABOVE = LeitaiPlot.HEIGHT + LeitaiPlot.GRADE_LIMIT + LeitaiPlot.SKIRT;
    private static final int SCAN_BELOW = LeitaiPlot.GRADE_LIMIT + LeitaiPlot.SKIRT;
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    static final List<String> PLAQUES = List.of("论 剑 观 武 台", "天 下 武 林 擂", "以 武 会 友", "鸣 钟 战 鼓 堂");
    private static final int BANNERS = 17;
    private static final int CAMPFIRES = 4;
    final ServerLevel level;
    /** 平地地表那一层方块的高度。 */
    final int surface;
    final BoundingBox village;
    final BoundingBox ground;
    final long id;

    /** column 是村子中心那一列；地表高度到东边候选地里去量，村子中心可以另有垫高的场地。 */
    LeitaiGround(ServerLevel level, BlockPos column) {
        this.level = level;
        var probe = column.east(HALF_VILLAGE + NEAR_GAP);
        level.getChunkAt(probe);
        surface = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, probe).getY() - 1;
        village = new BoundingBox(column.getX() - HALF_VILLAGE, surface, column.getZ() - HALF_VILLAGE,
                column.getX() + HALF_VILLAGE, surface + LIFT, column.getZ() + HALF_VILLAGE);
        int reach = LeitaiPlot.SKIRT + APRON;
        ground = new BoundingBox(village.maxX() + 1 + NEAR_GAP - reach, surface, column.getZ() - GATE_Z - reach,
                village.maxX() + FAR_GAP + LeitaiPlot.WIDTH + reach, surface, column.getZ() + GATE_Z + reach);
        id = column.asLong();
        // 夹具铺的东边候选地就是「剧情刚量过、还没人去过」的地：记成剧情生成（见 FreshGround）。
        FreshGround.get(level).markStoryForTest(ground);
        force(true /* forced */);
    }

    /** 东边最近一档候选地的西北角；门楼朝西，对着村子中线。 */
    BlockPos nearCorner() {
        return new BlockPos(village.maxX() + 1 + NEAR_GAP, surface, village.getCenter().getZ() - GATE_Z);
    }

    void force(boolean forced) {
        for (int x = SectionPos.blockToSectionCoord(ground.minX()); x <= SectionPos.blockToSectionCoord(ground.maxX());
             x++) {
            for (int z = SectionPos.blockToSectionCoord(ground.minZ());
                 z <= SectionPos.blockToSectionCoord(ground.maxZ()); z++) {
                level.setChunkForced(x, z, forced);
                if (forced) {
                    level.getChunk(x, z);
                }
            }
        }
    }

    private int hillTop(int x, int z) {
        return surface + LIFT + (int) Math.round(SWELL * Math.sin(x / WAVE_X) + SWELL * Math.cos(z / WAVE_Z));
    }

    /** 把东边堆成起伏的丘陵：草皮垫土，隔几格一棵橡树，散着矮草和雪层。 */
    void hills() {
        var pos = new BlockPos.MutableBlockPos();
        var leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true /* persistent */);
        for (int x = ground.minX(); x <= ground.maxX(); x++) {
            for (int z = ground.minZ(); z <= ground.maxZ(); z++) {
                int top = hillTop(x, z);
                for (int y = surface + 1; y < top; y++) {
                    level.setBlock(pos.set(x, y, z), Blocks.DIRT.defaultBlockState(), FLAGS);
                }
                level.setBlock(pos.set(x, top, z), Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
                if (Math.floorMod(x, TREE_EVERY_X) == 0 && Math.floorMod(z, TREE_EVERY_Z) == 0) {
                    for (int y = 1; y <= TRUNK; y++) {
                        level.setBlock(pos.set(x, top + y, z), Blocks.OAK_LOG.defaultBlockState(), FLAGS);
                    }
                    for (var leaf : BlockPos.betweenClosed(x - 1, top + TRUNK - 1, z - 1, x + 1, top + TRUNK + 1, z + 1)) {
                        if (level.getBlockState(leaf).isAir()) {
                            level.setBlock(leaf, leaves, FLAGS);
                        }
                    }
                } else if (Math.floorMod(x * 3 + z, GRASS_EVERY) == 0) {
                    level.setBlock(pos.set(x, top + 1, z), Blocks.SHORT_GRASS.defaultBlockState(), FLAGS);
                } else if (Math.floorMod(x + z * 5, SNOW_EVERY) == 0) {
                    level.setBlock(pos.set(x, top + 1, z), Blocks.SNOW.defaultBlockState(), FLAGS);
                }
            }
        }
    }

    /** 丘陵夹具在这块占地里的原地面高差。 */
    int relief(LeitaiPlot plot) {
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        var box = plot.box();
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int z = box.minZ(); z <= box.maxZ(); z++) {
                low = Math.min(low, hillTop(x, z));
                high = Math.max(high, hillTop(x, z));
            }
        }
        return high - low;
    }

    static List<StructureBlockInfo> cells(ServerLevel level) {
        var template = level.getStructureManager().get(LeitaiPlot.TEMPLATE).orElseThrow();
        return ((GraveTemplateAccessor) template).meridianStory$palettes().getFirst().blocks();
    }

    /**
     * 逐条核对建成的台，返回不对的地方；空表就是全对。
     * 模板每一格都照原样落下，牌匾、钟、旗、篝火都在；占地里台基以上除了建筑全是空气（没有埋墙）；
     * 台基下面垫实（没有悬空）；收坡圈每列都落在坡线之内；占地里除了建筑自己的水池没有别的水，
     * 收坡圈里的水都低于台基。
     */
    static List<String> faults(ServerLevel level, LeitaiPlot plot) {
        var faults = new ArrayList<String>();
        Set<Long> built = new HashSet<>();
        Set<String> plaques = new HashSet<>();
        int banners = 0;
        int campfires = 0;
        int bells = 0;
        int wrong = 0;
        for (var cell : cells(level)) {
            var pos = plot.world(cell.pos());
            built.add(pos.asLong());
            BlockState want = cell.state().rotate(plot.rotation());
            BlockState found = level.getBlockState(pos);
            if (!found.equals(want) && wrong++ == 0) {
                faults.add("模板格不对 " + pos.toShortString() + " 应为 " + want + "，实为 " + found);
            }
            var entity = level.getBlockEntity(pos);
            if (entity instanceof SignBlockEntity sign && sign.isWaxed() && sign.getFrontText().hasGlowingText()) {
                plaques.add(sign.getFrontText().getMessage(1, false /* filtered */).getString());
            } else if (entity instanceof BannerBlockEntity) {
                banners++;
            } else if (entity instanceof BellBlockEntity) {
                bells++;
            } else if (found.is(Blocks.CAMPFIRE) && found.getValue(BlockStateProperties.LIT)) {
                campfires++;
            }
        }
        if (wrong > 0) {
            faults.add("模板格不对共 " + wrong + " 格");
        }
        if (!plaques.equals(Set.copyOf(PLAQUES)) || banners != BANNERS || campfires != CAMPFIRES || bells != 1) {
            faults.add("牌匾 " + plaques + " 旗 " + banners + " 篝火 " + campfires + " 钟 " + bells);
        }
        var box = plot.box();
        int floor = plot.origin().getY();
        var pos = new BlockPos.MutableBlockPos();
        int buried = 0;
        int hanging = 0;
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int z = box.minZ(); z <= box.maxZ(); z++) {
                for (int y = floor + 1; y <= floor + SCAN_ABOVE; y++) {
                    pos.set(x, y, z);
                    if (!built.contains(pos.asLong()) && !level.getBlockState(pos).isAir() && buried++ == 0) {
                        faults.add("占地里有埋进来的方块 " + pos.toShortString() + " " + level.getBlockState(pos));
                    }
                }
                boolean paved = built.contains(pos.set(x, floor, z).asLong());
                boolean bare = !paved && LeitaiPlot.cover(level.getBlockState(pos));
                if ((bare || LeitaiPlot.cover(level.getBlockState(pos.set(x, floor - 1, z)))) && hanging++ == 0) {
                    faults.add("台基下面悬空 " + pos.toShortString());
                }
            }
        }
        var reach = plot.reach();
        int steep = 0;
        int wet = 0;
        for (int x = reach.minX(); x <= reach.maxX(); x++) {
            for (int z = reach.minZ(); z <= reach.maxZ(); z++) {
                int distance = plot.distance(x, z);
                if (distance > 0) {
                    pos.set(x, level.getChunk(pos.set(x, floor, z)).getHeight(Heightmap.Types.WORLD_SURFACE, x, z), z);
                    while (LeitaiPlot.cover(level.getBlockState(pos))
                            || !level.getBlockState(pos).getFluidState().isEmpty()) {
                        pos.move(0, -1, 0);
                    }
                    if (Math.abs(pos.getY() - floor) > distance && steep++ == 0) {
                        faults.add("收坡圈出了坡线 " + pos.toShortString() + " 离占地 " + distance + " 格，台基 y=" + floor);
                    }
                }
                for (int y = floor - SCAN_BELOW; y <= floor + SCAN_ABOVE; y++) {
                    pos.set(x, y, z);
                    boolean fluid = !level.getBlockState(pos).getFluidState().isEmpty();
                    boolean lowPond = distance > 0 && y < floor;
                    if (fluid && !built.contains(pos.asLong()) && !lowPond && wet++ == 0) {
                        faults.add("占地里或台基以上有水 " + pos.toShortString());
                    }
                }
            }
        }
        if (buried + hanging + steep + wet > 0) {
            faults.add("埋墙 " + buried + " 悬空 " + hanging + " 出坡线 " + steep + " 有水 " + wet);
        }
        return faults;
    }

    /** 建筑外框里还登记着的村庄兴趣点个数。 */
    static long villagePoints(ServerLevel level, LeitaiPlot plot) {
        var box = plot.box();
        var center = box.getCenter();
        int radius = Math.max(box.getXSpan(), box.getZSpan());
        return level.getPoiManager().getInSquare(type -> type.is(PoiTypeTags.VILLAGE), center, radius,
                PoiManager.Occupancy.ANY).filter(point -> box.isInside(point.getPos())).count();
    }

    /** 钟在世界里的位置。 */
    static BlockPos bell(ServerLevel level, LeitaiPlot plot) {
        return cells(level).stream().filter(cell -> cell.state().is(Blocks.BELL)).findFirst()
                .map(cell -> plot.world(cell.pos())).orElseThrow();
    }

    /** 门楼正中落在外框的哪条边上：模板里它在西边，跟着朝向转。 */
    static boolean gateOnEdge(LeitaiPlot plot) {
        var gate = plot.world(new BlockPos(0, 0, GATE_Z));
        var box = plot.box();
        return switch (plot.rotation().rotate(Direction.WEST)) {
            case WEST -> gate.getX() == box.minX();
            case EAST -> gate.getX() == box.maxX();
            case NORTH -> gate.getZ() == box.minZ();
            default -> gate.getZ() == box.maxZ();
        };
    }
}
