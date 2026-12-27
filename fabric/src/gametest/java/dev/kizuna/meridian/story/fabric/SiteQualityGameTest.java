package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 剧情建筑落地质量（任务书「测试」一节）：客栈放在一块缓坡林地上，走真正的铺设引擎分刻落成，落完用摸底的
 * {@link SiteAudit} 量：地基不悬空、门不埋、门前站得住、不留半截树；落完的登记不会在重开时再铺一遍。
 * 树特意种在门前削地那条里（门外 4–5 格，比清树外圈 3 格远）：12-07 客栈审计半截树 19 就是那里削出来的。
 */
public final class SiteQualityGameTest {
    /** 离出生点和别的夹具都远：PavingStall 用 9000/9100 两行区块。 */
    private static final int CHUNK = 9300;
    /** 几栋客栈的夹具之间隔这么多区块。 */
    private static final int INN_GAP = 12;
    private static final int LEDGE_CHUNK = 9400;
    private static final int RING_CHUNK = 9450;
    /** 夹具四周比客栈占地多铺这么多格，盖住清树、门前整地和铺设备区块的范围。 */
    private static final int AROUND = 16;
    private static final int BASE = 99;
    /** 坡下垫这么厚的土：测试世界的地面在 -60，夹具是悬在半空的一块，薄了客栈底下就真是空的（12-10 整仓 437 列）。 */
    private static final int SOIL = 16;
    /** 夹具只清到这么高：树七八格，客栈顶也在这以下。 */
    private static final int CLEAR_TO = 140;
    private static final int TIMEOUT = 2400;
    /**
     * 客栈四栋单占一批、上限放宽：铺设额度全服共用、按每刻主线程时间给，和别的用例挤在一批、机器又忙时，
     * 分到手的刻数远超平时（12-23 两趟整仓第 2402 刻还在铺）。用例本来就是铺完即核，上限只拦卡死。
     */
    private static final int INN_TIMEOUT = 8000;
    /** 夹具放方块：不发邻格更新（不然树叶 distance 会被重算、树叶会按邻格掉落）。 */
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private static ServerLevel level(GameTestHelper test) {
        return test.getLevel().getServer().overworld();
    }

    /** 东高西低的缓坡：每往东 8 格高一格。 */
    private static int ground(int x, int west) {
        return BASE + Math.floorDiv(x - west, 8);
    }

    @GameTest(maxTicks = INN_TIMEOUT, environment = "meridian_story_test:site_inn")
    public void innOnWoodedSlopeLandsClean(GameTestHelper test) {
        innLandsClean(test, RoadInns.GREY, 0);
    }

    @GameTest(maxTicks = INN_TIMEOUT, environment = "meridian_story_test:site_inn")
    public void innAOnWoodedSlopeLandsClean(GameTestHelper test) {
        innLandsClean(test, RoadInns.Layout.of("a"), 1);
    }

    @GameTest(maxTicks = INN_TIMEOUT, environment = "meridian_story_test:site_inn")
    public void innBOnWoodedSlopeLandsClean(GameTestHelper test) {
        innLandsClean(test, RoadInns.Layout.of("b"), 2);
    }

    @GameTest(maxTicks = INN_TIMEOUT, environment = "meridian_story_test:site_inn")
    public void innCOnWoodedSlopeLandsClean(GameTestHelper test) {
        innLandsClean(test, RoadInns.Layout.of("c"), 3);
    }

    /** 各栋沿东西向错开 {@link #INN_GAP} 个区块，互不相干。 */
    private static void innLandsClean(GameTestHelper test, RoadInns.Layout layout, int lane) {
        var level = level(test);
        int west = (CHUNK + lane * INN_GAP) * 16 + AROUND;
        int north = CHUNK * 16 + AROUND;
        int east = west + layout.width() - 1;
        int south = north + layout.depth() - 1;
        var pos = new BlockPos.MutableBlockPos();
        for (int x = west - AROUND; x <= east + AROUND; x++) {
            for (int z = north - AROUND; z <= south + AROUND; z++) {
                int top = ground(x, west);
                for (int y = BASE - SOIL; y <= CLEAR_TO; y++) {
                    BlockState want = y < top ? Blocks.DIRT.defaultBlockState()
                            : y == top ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.AIR.defaultBlockState();
                    if (!level.getBlockState(pos.set(x, y, z)).equals(want)) {
                        level.setBlock(pos, want, QUIET);
                    }
                }
            }
        }
        // 一圈树：树干离占地 4 格和 5 格（门前削地那条里），每隔 5 格一棵；树冠伸进清树外圈。
        int planted = 0;
        for (int ring = 4; ring <= 5; ring++) {
            for (int x = west - ring; x <= east + ring; x += 5) {
                tree(level, x, north - ring, west);
                tree(level, x, south + ring, west);
                planted += 2;
            }
            for (int z = north - ring + 5; z <= south + ring - 5; z += 5) {
                tree(level, west - ring, z, west);
                tree(level, east + ring, z, west);
                planted += 2;
            }
        }
        var floor = RoadInns.survey(level, west, north, layout.width(), layout.depth(), layout.ground(),
                layout.height(), true);
        test.assertTrue(floor.isPresent(), "夹具的缓坡量地不合格（测试前提不成立）");
        var corner = new BlockPos(west, floor.getAsInt() - layout.ground(), north);
        String claim = RoadInns.INN_CLAIM + "/" + corner.asLong();
        RoadInns.get(level).raise(level, corner, layout);
        test.assertTrue(RoadInns.get(level).reloaded().paving(corner) == layout, "铺到一半重开世界，认不出在铺哪一栋");
        int trees = planted;
        test.succeedWhen(() -> {
            test.assertTrue(!Paving.busy(level, claim), "客栈还在铺");
            var cells = cells(level, corner, layout);
            var report = SiteAudit.audit(level, SiteAudit.Building.of(cells, layout.ground(), corner));
            test.assertTrue(report.hollowColumns() == 0, "地基悬空 " + report.hollowColumns() + " 列：" + report.detail());
            test.assertTrue(report.buriedDoors() == 0, "门埋了 " + report.buriedDoors() + "/" + report.doors());
            test.assertTrue(report.cutTrees() == 0, "种了 " + trees + " 棵，留下半截树 " + report.cutTrees() + " 处（浮叶 "
                    + report.floatingLeaves() + "、浮木 " + report.floatingLogs() + "）：" + report.detail());
            doorsWalkable(test, level, cells, corner, layout);
            boolean pending = FreshGround.get(level).building().stream().anyMatch(entry -> entry.getKey().equals(claim));
            test.assertTrue(!pending, "落完了登记还是施工中：重开世界会再铺一遍");
        });
    }

    /**
     * 药崖落在中间低三格的地上：崖檐、崖边木桶和灯底下那一层模板没有格子，要由整地补上，不留空。
     * 12-04 摸底五处里有两处各悬空 8 格，正是模板里最低一格在山脚上一层的那 8 列。
     */
    @GameTest(maxTicks = TIMEOUT)
    public void herbLedgeOverDipLeavesNoGap(GameTestHelper test) {
        var level = level(test);
        var id = HerbLedge.TEMPLATE;
        var shape = EmbeddedTemplate.of(level, id);
        var origin = new BlockPos(LEDGE_CHUNK * 16 + AROUND, BASE, LEDGE_CHUNK * 16 + AROUND);
        var pos = new BlockPos.MutableBlockPos();
        for (int x = -AROUND; x < shape.width + AROUND; x++) {
            for (int z = -AROUND; z < shape.depth + AROUND; z++) {
                boolean dip = x >= 0 && z >= 0 && x < shape.width && z < shape.depth;
                int top = dip ? BASE - 3 : BASE;
                for (int y = BASE - SOIL; y <= top; y++) {
                    level.setBlock(pos.set(origin.getX() + x, y, origin.getZ() + z), y == top
                            ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.DIRT.defaultBlockState(), QUIET);
                }
            }
        }
        test.assertTrue(PropSites.build(level, id, origin), "药崖没落下");
        var cells = new ArrayList<Map.Entry<BlockPos, BlockState>>();
        for (var cell : PropCells.cells(level, id)) {
            cells.add(Map.entry(origin.offset(cell.pos()), cell.state()));
        }
        var report = SiteAudit.audit(level, SiteAudit.Building.of(cells, 0, origin));
        test.assertTrue(report.hollowColumns() == 0, "药崖悬空 " + report.hollowColumns() + " 列：" + report.detail());
        int hung = 0;
        for (int x = 0; x < shape.width; x++) {
            for (int z = 0; z < shape.depth; z++) {
                if (shape.hung(x, z)) {
                    hung++;
                    var floor = level.getBlockState(origin.offset(x, 0, z));
                    test.assertTrue(SiteAudit.ground(floor), "檐下 " + x + "," + z + " 山脚那层没有地皮：" + floor);
                }
            }
        }
        test.assertTrue(hung > 0, "药崖模板里没认出悬着的列（测试前提不成立）");
        test.succeed();
    }

    /** 一棵橡树：五格树干，顶上三层树冠；树叶是天然的（不持久），distance 按离树干的格数写好，同世界生成的一样。 */
    private static void tree(ServerLevel level, int x, int z, int west) {
        int base = ground(x, west) + 1;
        var pos = new BlockPos.MutableBlockPos();
        for (int dy = 0; dy < 5; dy++) {
            level.setBlock(pos.set(x, base + dy, z), Blocks.OAK_LOG.defaultBlockState(), QUIET);
        }
        for (int dy = 3; dy <= 5; dy++) {
            int radius = dy == 5 ? 1 : 2;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dy < 5 && dx == 0 && dz == 0) {
                        continue;
                    }
                    int distance = Math.abs(dx) + Math.abs(dz) + (dy == 5 ? 1 : 0);
                    if (distance == 0 || distance > 6) {
                        continue;
                    }
                    pos.set(x + dx, base + dy, z + dz);
                    var old = level.getBlockState(pos);
                    // 两棵树冠叠着的格子记离得近的那根树干，和世界生成算的一样；只记先种那棵的，后种那棵的树叶就连不回自己的树干。
                    if (old.isAir() || Groundwork.natural(old) && old.getValue(LeavesBlock.DISTANCE) > distance) {
                        level.setBlock(pos, Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, false)
                                .setValue(LeavesBlock.DISTANCE, distance), QUIET);
                    }
                }
            }
        }
    }

    private static List<Map.Entry<BlockPos, BlockState>> cells(ServerLevel level, BlockPos corner,
                                                                RoadInns.Layout layout) {
        var template = level.getStructureManager().get(layout.template()).orElseThrow();
        var out = new ArrayList<Map.Entry<BlockPos, BlockState>>();
        for (var info : ((GraveTemplateAccessor) template).meridianStory$palettes().getFirst().blocks()) {
            out.add(Map.entry(corner.offset(info.pos()), info.state()));
        }
        return out;
    }

    /**
     * 每扇门外 apron_depth 格一步步走出去：脚和头两格过得去，脚下站得住；门槛比院子高的（a 栋门外一级台阶）
     * 每步最多下一格。脚下或脚边是模板自己的台阶、门廊的那几步不查。
     */
    private static void doorsWalkable(GameTestHelper test, ServerLevel level, List<Map.Entry<BlockPos, BlockState>> cells,
                                      BlockPos corner, RoadInns.Layout layout) {
        var own = new java.util.HashSet<BlockPos>();
        for (var cell : cells) {
            if (!cell.getValue().isAir()) {
                own.add(cell.getKey());
            }
        }
        var doors = Groundwork.doors(cells, corner.offset(layout.width() / 2, 0, layout.depth() / 2));
        test.assertTrue(!doors.isEmpty(), "客栈模板里没认出门");
        for (var door : doors) {
            int down = 0;
            for (int along = 1; along <= GroundSettings.current().apronDepth(); along++) {
                var feet = door.feet().relative(door.out(), along).below(down);
                if (own.contains(feet) || own.contains(feet.below())) {
                    continue;
                }
                test.assertTrue(open(level, feet) && open(level, feet.above()),
                        "门 " + door.feet().toShortString() + " 外第 " + along + " 格走不过去：" + level.getBlockState(feet));
                if (open(level, feet.below())) {
                    down++;
                    feet = feet.below();
                }
                test.assertTrue(!open(level, feet.below()),
                        "门 " + door.feet().toShortString() + " 外第 " + along + " 格往下一格还是空的");
            }
        }
    }

    private static boolean open(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    /** 老档里按旧模板搭好、已经散场的木擂，换了模板以后还认得、还能开；少一格就不认。 */
    @GameTest(maxTicks = TIMEOUT)
    public void oldVillageRingIsStillReusable(GameTestHelper test) {
        var level = level(test);
        var center = new BlockPos(RING_CHUNK * 16, BASE + 1, RING_CHUNK * 16);
        for (var pos : BlockPos.betweenClosed(center.offset(-AROUND, -2, -AROUND), center.offset(AROUND, -1, AROUND))) {
            level.setBlock(pos, Blocks.DIRT.defaultBlockState(), QUIET);
        }
        var venue = RoadVenue.get(level);
        test.assertTrue(venue.place(level, center, VillageRing.KIND, "test"), "新木擂没搭起来（测试前提不成立）");
        test.assertTrue(!venue.available(level, center, VillageRing.KIND), "还没散场就能再开");
        venue.release(level, center, VillageRing.KIND, "test");
        test.assertTrue(venue.available(level, center, VillageRing.KIND), "新木擂散场后认不回来");
        var corner = center.offset(-9, 0, -8);
        for (var cell : PropCells.cells(level, Identifier.parse("meridian_story:" + VillageRing.KIND))) {
            level.setBlock(corner.offset(cell.pos()), Blocks.AIR.defaultBlockState(), QUIET);
        }
        test.assertTrue(!venue.available(level, center, VillageRing.KIND), "擂台拆光了还认");
        BlockPos last = null;
        for (var cell : PropCells.cells(level, Identifier.parse("meridian_story:" + RoadVenue.RING_V1))) {
            last = corner.offset(cell.pos());
            PropCells.put(level, last, cell.state(), cell.nbt());
        }
        test.assertTrue(venue.available(level, center, VillageRing.KIND), "老档的旧木擂认不回来");
        level.setBlock(last, Blocks.AIR.defaultBlockState(), QUIET);
        test.assertTrue(!venue.available(level, center, VillageRing.KIND), "旧木擂缺了一格还认");
        test.succeed();
    }
}
