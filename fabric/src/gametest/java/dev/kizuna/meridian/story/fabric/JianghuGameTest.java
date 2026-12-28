package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class JianghuGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    private static final int LIMIT = 12000;
    private static final int IDLE = 40;
    private static final int POI_SETTLE = 3;
    private static final long[] SEEDS = {20261130L, 7L, -4172144997902289642L};
    private static final int REMOTE = 30000;
    private static final int SLACK = 1;
    private static final int OFF_LINE = 12;
    /** 平地上的清江渡：江面抬高到地面以上这么多，码头整座落在建筑高度以内。 */
    private static final int FERRY_LIFT = 25;
    /** 九五分位每刻耗时的上限：每刻 5 ms 的预算，加上最后一份多做的；偶尔一刻被回收内存、别的进程抢走不算。 */
    private static final long P95_ALLOWED = 12_000_000L;
    /** 超过 10 ms 的刻最多连着这么多刻：偶尔一刻慢可以，连着慢就是一份活切得太大。 */
    private static final int SLOW_RUN_ALLOWED = 2;
    /**
     * 挪据点只有两三刻真在干活，九五分位就是最慢的那一刻，机器忙时主线程被抢走几毫秒就过线（12-18 起红过五次，
     * 当刻墙钟 13–31 ms，租期里的 CPU 只有 2.5–5 ms）。这里改量主线程自己的 CPU，每一刻都不许过半刻；
     * 从前整圈地形压在主线程上那种一刻 1.7 秒照样拦得住。
     */
    private static final long CPU_ALLOWED = 25_000_000L;
    /** 屋顶半宽：比路标找地的范围小一圈，屋外那一圈是草地。 */
    private static final int ROOF = 3;
    private static final int ROOF_RISE = 3;
    private static final long SLOW_TICK = 10_000_000L;
    /** 灰栈模板里那口钟。 */
    private static final BlockPos INN_BELL = new BlockPos(6, 11, 8);

    @GameTest(maxTicks = LIMIT)
    public void layoutKeepsSpacingOnRealTerrain(GameTestHelper test) {
        // 路标的字：八方、一格一步、取整到百。
        expect(test, JianghuPlan.bearing(BlockPos.ZERO, new BlockPos(707, 0, 707)).equals("东南"), "东南方向认错");
        expect(test, JianghuPlan.bearing(BlockPos.ZERO, new BlockPos(0, 0, -850)).equals("北"), "北方向认错");
        expect(test, JianghuPlan.paces(BlockPos.ZERO, new BlockPos(0, 0, -850)).equals("约九百步"),
                "步数 " + JianghuPlan.paces(BlockPos.ZERO, new BlockPos(0, 0, -850)));
        expect(test, JianghuPlan.paces(BlockPos.ZERO, new BlockPos(1180, 0, 0)).equals("约一千二百步"),
                "步数 " + JianghuPlan.paces(BlockPos.ZERO, new BlockPos(1180, 0, 0)));
        expect(test, JianghuPlan.paces(BlockPos.ZERO, new BlockPos(2000, 0, 0)).equals("约两千步"), "两千步");
        expect(test, JianghuPlan.paces(BlockPos.ZERO, new BlockPos(40, 0, 0)).equals("不足百步"), "不足百步");
        var level = test.getLevel();
        templates(test, level);
        var dry = new ArrayList<String>();
        for (long seed : SEEDS) {
            var terrain = JianghuPlan.Terrain.overworld(level, seed);
            var result = JianghuPlan.plan(terrain, BlockPos.ZERO, seed, Optional.empty());
            LOGGER.info("江湖布局 GameTest：种子 {} 定位置用了 {} ms", seed, result.nanos() / 1_000_000);
            new JianghuLayout().adopt(result);
            check(test, terrain, result, "种子 " + seed + "：");
            dry.addAll(water(terrain, result, "种子 " + seed + "："));
        }
        // 三个种子的水边一起报，一处不贴水不挡住后面几处的结果。
        expect(test, dry.isEmpty(), String.join("；", dry));
        test.succeed();
    }

    /** 别的附属占下的地要让开：先不登记定一遍，把灰栈、清江渡和一座路亭落的地方圈成镇那么大的占地，再定一遍，什么都不许压上去。 */
    @GameTest(maxTicks = LIMIT)
    public void layoutYieldsToTakenGround(GameTestHelper test) {
        var level = test.getLevel();
        long seed = SEEDS[0];
        var free = JianghuPlan.plan(JianghuPlan.Terrain.overworld(level, seed), BlockPos.ZERO, seed, Optional.empty());
        var taken = List.of(area(box(free, "hui_zhan")), area(free.ferry().orElseThrow().bounds()),
                area(free.pieces().stream().filter(piece -> piece.kind().equals(JianghuPlan.Piece.PAVILION)).findFirst()
                        .map(piece -> box(free, piece.variant())).orElseThrow()));
        var result = JianghuPlan.plan(JianghuPlan.Terrain.overworld(level, seed, taken), BlockPos.ZERO, seed, Optional.empty());
        var hit = new ArrayList<String>();
        for (var ground : taken) {
            result.ferry().map(QingjiangFerry.Site::bounds).filter(ground::intersects).ifPresent(box -> hit.add("清江渡 " + box));
            result.pieces().stream().filter(piece -> new JianghuLayout.Piece(piece, List.of(), false /* swept */, 0).reach()
                    .intersects(ground)).forEach(piece -> hit.add(piece.variant() + " " + piece.origin()));
        }
        expect(test, hit.isEmpty(), "压着别人的地：" + hit + "；占下的 " + taken);
        expect(test, result.nodes().size() == free.nodes().size(), "让开以后少了据点：" + result.nodes());
        test.succeed();
    }

    /** 起点四周整片都有主：哪处候选都放不下，兜底的那一处也要落到圈外去。 */
    @GameTest(maxTicks = LIMIT)
    public void layoutLeavesGroundTakenAllAroundStart(GameTestHelper test) {
        var level = test.getLevel();
        long seed = SEEDS[0];
        var taken = List.of(new BoundingBox(-1500, -64, -1500, 1500, 319, 1500));
        var result = JianghuPlan.plan(JianghuPlan.Terrain.overworld(level, seed, taken), BlockPos.ZERO, seed, Optional.empty());
        var hit = new ArrayList<String>();
        result.ferry().map(QingjiangFerry.Site::bounds).filter(taken.getFirst()::intersects).ifPresent(box -> hit.add("清江渡 " + box));
        result.pieces().stream().filter(piece -> piece.kind().equals(JianghuPlan.Piece.SITE))
                .filter(piece -> new JianghuLayout.Piece(piece, List.of(), false /* swept */, 0).reach().intersects(taken.getFirst()))
                .forEach(piece -> hit.add(piece.variant() + " " + piece.origin()));
        expect(test, hit.isEmpty(), "压着别人的地：" + hit);
        expect(test, result.nodes().size() == JianghuPlan.SITES.size() + 1, "少了据点：" + result.nodes());
        test.succeed();
    }

    /** 一方登记的占地抛异常或给空：当它没占，别家的照样算数。 */
    @GameTest
    public void brokenClaimDoesNotHideOthers(GameTestHelper test) {
        var box = new BoundingBox(0, 0, 0, 9, 9, 9);
        List<java.util.function.Function<ServerLevel, List<BoundingBox>>> sources = List.of(level -> {
            throw new IllegalStateException("测试：登记方出错");
        }, level -> null, level -> List.of(box));
        expect(test, JianghuSitesReader.taken(test.getLevel(), sources).equals(List.of(box)), "出错的一方连累了别家");
        test.succeed();
    }

    private static BoundingBox box(JianghuPlan.Result result, String variant) {
        return result.pieces().stream().filter(piece -> piece.variant().equals(variant)).findFirst()
                .map(piece -> new JianghuLayout.Piece(piece, List.of(), false /* swept */, 0).box()).orElseThrow();
    }

    /** 以一处为中心、一座镇那么大的占地，高低不限。 */
    private static BoundingBox area(BoundingBox at) {
        var centre = at.getCenter();
        return new BoundingBox(centre.getX() - 100, -64, centre.getZ() - 100, centre.getX() + 100, 319, centre.getZ() + 100);
    }

    /** 变体表和据点表里写的尺寸要和模板一致，路亭的告示牌要真在表里写的位置上。 */
    private static void templates(GameTestHelper test, ServerLevel level) {
        for (var spec : JianghuPlan.SITES) {
            if (spec.key().equals(JianghuPlan.FERRY)) {
                continue;
            }
            var size = level.getStructureManager().get(spec.template()).orElseThrow().getSize();
            expect(test, size.equals(spec.size()), spec.key() + " 尺寸写成 " + spec.size() + "，模板是 " + size);
        }
        for (var variant : concat(JianghuPlan.PAVILIONS, JianghuPlan.SHRINES)) {
            var template = level.getStructureManager().get(variant.template()).orElseThrow();
            expect(test, template.getSize().equals(variant.size()), variant.key() + " 尺寸 " + template.getSize());
            variant.sign().ifPresent(sign -> expect(test, ((GraveTemplateAccessor) template).meridianStory$palettes()
                    .getFirst().blocks().stream().anyMatch(cell -> cell.pos().equals(sign)
                            && cell.state().is(BlockTags.ALL_SIGNS)), variant.key() + " 的告示牌不在 " + sign));
        }
    }

    private static List<JianghuPlan.Variant> concat(List<JianghuPlan.Variant> a, List<JianghuPlan.Variant> b) {
        return java.util.stream.Stream.concat(a.stream(), b.stream()).toList();
    }

    private static void check(GameTestHelper test, JianghuPlan.Terrain terrain, JianghuPlan.Result result,
                              String seed) {
        var nodes = result.nodes();
        var keys = new HashSet<String>();
        nodes.forEach(node -> keys.add(node.key()));
        expect(test, nodes.size() == JianghuPlan.SITES.size() + 1 && keys.size() == nodes.size(), seed + "节点 " + keys);
        for (int i = 0; i < nodes.size(); i++) {
            for (int j = i + 1; j < nodes.size(); j++) {
                double d = distance(nodes.get(i).anchor(), nodes.get(j).anchor());
                expect(test, d >= JianghuPlan.NEAR - SLACK, seed + nodes.get(i).key() + " 和 " + nodes.get(j).key()
                        + " 只隔 " + Math.round(d) + " 格");
            }
        }
        var reached = new HashSet<Integer>(Set.of(0));
        var queue = new ArrayDeque<Integer>(List.of(0));
        for (var edge : result.edges()) {
            var a = nodes.get(edge.a());
            var b = nodes.get(edge.b());
            double d = distance(a.anchor(), b.anchor());
            expect(test, d >= JianghuPlan.NEAR - SLACK && d <= JianghuPlan.FAR + SLACK,
                    seed + a.key() + "—" + b.key() + " 相隔 " + Math.round(d) + " 格");
            expect(test, !Set.of(a.key(), b.key()).equals(Set.of("hui_zhan", "baiwei_guan")), seed + "两家师门连上了");
        }
        while (!queue.isEmpty()) {
            int here = queue.poll();
            for (var edge : result.edges()) {
                int there = edge.a() == here ? edge.b() : edge.b() == here ? edge.a() : -1;
                if (there >= 0 && reached.add(there)) {
                    queue.add(there);
                }
            }
        }
        expect(test, reached.size() == nodes.size(), seed + "路网没连通 " + reached);
        var ferry = result.ferry().orElseThrow();
        var ferryNode = nodes.stream().filter(node -> node.key().equals(JianghuPlan.FERRY)).findFirst().orElseThrow();
        var ferryCentre = JianghuPlan.centre(ferry.bounds());
        expect(test, Math.abs(ferryCentre.getX() - ferryNode.anchor().getX()) <= SLACK
                && Math.abs(ferryCentre.getZ() - ferryNode.anchor().getZ()) <= SLACK, seed + "清江渡不在它的点上");
        int[] pavilions = new int[result.edges().size()];
        int[] shrines = new int[result.edges().size()];
        String[] kinds = new String[result.edges().size()];
        for (var piece : result.pieces()) {
            var layoutPiece = new JianghuLayout.Piece(piece, List.of(), false /* swept */, 0);
            var box = layoutPiece.box();
            var centre = JianghuPlan.centre(box);
            int half = Math.max(box.getXSpan(), box.getZSpan()) / 2;
            expect(test, !terrain.village(centre.getX(), centre.getZ(), half), seed + piece.variant() + " 压着可能出村的地方");
            switch (piece.kind()) {
                case JianghuPlan.Piece.SITE -> {
                    var anchor = nodes.get(piece.node()).anchor();
                    expect(test, Math.abs(centre.getX() - anchor.getX()) <= SLACK
                            && Math.abs(centre.getZ() - anchor.getZ()) <= SLACK
                            && box.minY() + layoutPiece.ground() == anchor.getY(),
                            seed + piece.variant() + " 放的地方 " + box + " 和它的点 " + anchor + " 对不上");
                }
                case JianghuPlan.Piece.PAVILION -> {
                    pavilions[piece.edge()]++;
                    kinds[piece.edge()] = piece.variant();
                    var edge = result.edges().get(piece.edge());
                    var a = nodes.get(edge.a()).anchor();
                    var b = nodes.get(edge.b()).anchor();
                    var mid = new BlockPos((a.getX() + b.getX()) / 2, 0, (a.getZ() + b.getZ()) / 2);
                    double slid = distance(centre, mid);
                    expect(test, slid <= distance(a, b) / 4 + OFF_LINE && offLine(centre, a, b) <= OFF_LINE,
                            seed + "路亭离半道太远 " + centre + " 半道 " + mid);
                    if (slid > JianghuPlan.SLIDE + OFF_LINE) {
                        LOGGER.info("{}第 {} 条连线半道放不下，路亭挪了 {} 格", seed, piece.edge(), Math.round(slid));
                    }
                    expect(test, !terrain.ground(centre.getX(), centre.getZ()).wet(), seed + "路亭压着水 " + centre);
                    boolean trunk = Set.of(nodes.get(edge.a()).key(), nodes.get(edge.b()).key())
                            .equals(Set.of(JianghuPlan.START, "hui_zhan"));
                    expect(test, !trunk || piece.variant().equals("pavilion_stone_pavilion"),
                            seed + "官道主干上放的是 " + piece.variant());
                }
                default -> shrines[piece.edge()]++;
            }
        }
        for (int i = 0; i < pavilions.length; i++) {
            var edge = result.edges().get(i);
            var a = nodes.get(edge.a()).anchor();
            var b = nodes.get(edge.b()).anchor();
            // 放不下亭只能是中间那一半里哪种亭都找不到地方（整片是水、陡坡或村子）。
            boolean nowhere = pavilions[i] == 0 && JianghuPlan.PAVILIONS.stream()
                    .allMatch(variant -> JianghuPlan.pavilion(terrain, a, b, variant).isEmpty());
            expect(test, (pavilions[i] == 1 || nowhere) && shrines[i] <= 1, seed + "第 " + i + " 条连线上路亭 "
                    + pavilions[i] + " 座、土地庙 " + shrines[i] + " 座");
            if (nowhere) {
                LOGGER.info("{}第 {} 条连线中间一半都放不下路亭（地面估计：半道 {}）", seed, i,
                        terrain.estimate((a.getX() + b.getX()) / 2, (a.getZ() + b.getZ()) / 2));
            }
        }
        // 只连两条线的一处，相当于路过：两头的亭不重样。
        for (int node = 0; node < nodes.size(); node++) {
            int n = node;
            var incident = java.util.stream.IntStream.range(0, kinds.length)
                    .filter(i -> result.edges().get(i).a() == n || result.edges().get(i).b() == n).toArray();
            if (incident.length == 2 && kinds[incident[0]] != null && kinds[incident[1]] != null) {
                expect(test, !kinds[incident[0]].equals(kinds[incident[1]]),
                        seed + nodes.get(node).key() + " 两头的路亭重样 " + kinds[incident[0]]);
            }
        }
    }

    /** 要贴水的几处真贴着水（实算地表，不是估计）：清江渡码头江面一侧在水上，其余几处占地外一圈有够数的水列。 */
    private static List<String> water(JianghuPlan.Terrain terrain, JianghuPlan.Result result, String seed) {
        var dry = new ArrayList<String>();
        var ferry = result.ferry().orElseThrow();
        if (!QingjiangFerry.shore(terrain, ferry)) {
            dry.add(seed + "清江渡码头 " + ferry.origin().toShortString() + " 没伸进水里");
        }
        for (var node : result.nodes()) {
            var spec = JianghuPlan.spec(node.key());
            if (spec.isEmpty() || spec.get().need() != JianghuPlan.Need.WATER
                    && spec.get().need() != JianghuPlan.Need.WETLAND) {
                continue;
            }
            int half = Math.max(spec.get().size().getX(), spec.get().size().getZ()) / 2;
            int x = node.anchor().getX();
            int z = node.anchor().getZ();
            if (!JianghuPlan.touchesWater(terrain, x, z, half)) {
                dry.add(seed + node.key() + " " + node.anchor().toShortString() + " 不贴水：外圈水列 "
                        + JianghuPlan.shoreWet(terrain, x, z, half));
            }
        }
        return dry;
    }

    /**
     * 大据点一齐载入时每刻耗时：鸣汀会和一座清江渡的区块全部先载好，再一刻一刻推进，
     * 鸣汀会每刻不超过上限太多、要分到许多刻里；清江渡一刻铺一块区块，记下最慢一刻。
     */
    @GameTest(maxTicks = LIMIT)
    public void bigSitesSpreadAcrossTicks(GameTestHelper test) {
        var level = test.getLevel();
        var base = test.absolutePos(BlockPos.ZERO).offset(-REMOTE, 0, REMOTE);
        var result = JianghuPlan.plan(JianghuPlan.Terrain.of(level), base, level.getSeed(), Optional.empty());
        var layout = new JianghuLayout();
        layout.adopt(result);
        // 定布局以后照正式流程逐件查新地、登记（见 FreshGround）；夹具在这之后才载入区块。
        layout.vet(level);
        var pieces = layout.pieces();
        int hall = indexOf(pieces, JianghuPlan.Piece.SITE, "mingting_hui");
        for (long tile : JianghuLayout.tiles(pieces.get(hall).box(), pieces.get(hall).apron())) {
            level.getChunk(ChunkPos.getX(tile), ChunkPos.getZ(tile));
        }
        forced(level, pieces.get(hall), true);
        var ferry = new QingjiangFerry();
        int surface = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, base.getX(),
                base.getZ());
        var site = QingjiangFerry.aligned(base.offset(0, 0, -REMOTE), surface + FERRY_LIFT,
                net.minecraft.world.level.block.Rotation.NONE);
        ferry.assign(site);
        var bounds = site.bounds();
        // 照正式流程：定址时把要生成的区块记成剧情生成，夹具之后才载入。
        FreshGround.get(level).surveying(level, bounds);
        for (int x = bounds.minX() >> 4; x <= bounds.maxX() >> 4; x++) {
            for (int z = bounds.minZ() >> 4; z <= bounds.maxZ() >> 4; z++) {
                level.getChunk(x, z);
                level.setChunkForced(x, z, true);
            }
        }
        var hallTicks = new ArrayList<Long>();
        var ferryTicks = new ArrayList<Long>();
        test.startSequence()
                .thenWaitUntil(() -> {
                    if (!pieces.get(hall).done()) {
                        long began = System.nanoTime();
                        layout.advance(level);
                        hallTicks.add(System.nanoTime() - began);
                    }
                    if (ferry.site().isEmpty()) {
                        long began = System.nanoTime();
                        ferry.advance(level, (ignored, attempt) -> Optional.empty());
                        ferryTicks.add(System.nanoTime() - began);
                    }
                    expect(test, pieces.get(hall).done() && ferry.site().isPresent(), "还在铺");
                })
                .thenExecute(() -> {
                    var piece = pieces.get(hall);
                    LOGGER.info("江湖布局 GameTest 一齐载入：鸣汀会 {} 块区块，铺设共用 {} ms、动工 {} 刻，后台读模板 {} ms，"
                                    + "每刻 {}；清江渡共用 {} ms，每刻 {}",
                            JianghuLayout.tiles(piece.box(), piece.apron()).size(), piece.nanos / 1_000_000,
                            piece.ticks, piece.prepared / 1_000_000, spread(hallTicks), ferry.nanos / 1_000_000,
                            spread(ferryTicks) + "，各步最慢（平整、码头、渡口亭、船户、小舢板）"
                                    + java.util.Arrays.stream(ferry.slowestSteps).mapToObj(nanos -> String.format("%.1f",
                                    nanos / 1e6)).toList());
                    expect(test, piece.ticks > JianghuLayout.tiles(piece.box(), piece.apron()).size(),
                            "鸣汀会没分到许多刻里：动工 " + piece.ticks + " 刻");
                    expect(test, percentile(hallTicks, 0.95) <= P95_ALLOWED, "鸣汀会每刻 " + spread(hallTicks));
                    expect(test, percentile(ferryTicks, 0.95) <= P95_ALLOWED, "清江渡每刻 " + spread(ferryTicks));
                    expect(test, slowRun(hallTicks) <= SLOW_RUN_ALLOWED, "鸣汀会每刻 " + spread(hallTicks));
                    expect(test, slowRun(ferryTicks) <= SLOW_RUN_ALLOWED, "清江渡每刻 " + spread(ferryTicks));
                    forced(level, piece, false);
                    for (int x = bounds.minX() >> 4; x <= bounds.maxX() >> 4; x++) {
                        for (int z = bounds.minZ() >> 4; z <= bounds.maxZ() >> 4; z++) {
                            level.setChunkForced(x, z, false);
                        }
                    }
                })
                .thenSucceed();
    }

    /** 后台找起点村：和原版找村子同一个结果；按真实地形单算时，找到的那一块真能长出村子。 */
    @GameTest(maxTicks = LIMIT)
    public void startVillageMatchesVanilla(GameTestHelper test) {
        var level = test.getLevel();
        var spawn = level.getRespawnData().globalPos().pos();
        var villages = level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE)
                .get(net.minecraft.tags.StructureTags.VILLAGE).orElseThrow();
        var here = JianghuPlan.Villages.of(level, JianghuPlan.Terrain.of(level));
        var vanilla = here.sets().isEmpty() ? null : level.getChunkSource().getGenerator()
                .findNearestMapStructure(level, villages, spawn, 64, false /* skipKnownStructures */);
        expect(test, here.nearest().equals(vanilla == null ? spawn : vanilla.getFirst()),
                "后台找到 " + here.nearest() + "，原版找到 " + vanilla);
        for (long seed : new long[] {1, 2, 3}) {
            var terrain = JianghuPlan.Terrain.overworld(level, seed);
            var sets = new java.util.LinkedHashMap<net.minecraft.world.level.levelgen.structure.placement
                    .RandomSpreadStructurePlacement, Set<net.minecraft.world.level.levelgen.structure.Structure>>();
            for (var village : villages) {
                for (var placement : terrain.structures().getPlacementsForStructure(village)) {
                    if (placement instanceof net.minecraft.world.level.levelgen.structure.placement
                            .RandomSpreadStructurePlacement spread) {
                        sets.computeIfAbsent(spread, ignored -> new java.util.LinkedHashSet<>()).add(village.value());
                    }
                }
            }
            expect(test, !sets.isEmpty(), "原版主世界没有村子的布点");
            long began = System.nanoTime();
            var found = new JianghuPlan.Villages(terrain, BlockPos.ZERO, sets, level.registryAccess(),
                    level.getStructureManager()).nearest();
            LOGGER.info("江湖布局 GameTest：种子 {} 的起点村 {}，用了 {} ms", seed, found.toShortString(),
                    (System.nanoTime() - began) / 1_000_000);
            var chunk = ChunkPos.containing(found);
            boolean grows = false;
            for (var village : villages) {
                grows |= village.value().generate(village, net.minecraft.world.level.Level.OVERWORLD, level.registryAccess(),
                        terrain.generator(), terrain.generator().getBiomeSource(), terrain.random(),
                        level.getStructureManager(), seed, chunk, 0, level, village.value().biomes()::contains).isValid();
            }
            expect(test, !found.equals(BlockPos.ZERO) && grows, "种子 " + seed + " 找到的 " + found + " 长不出村子");
        }
        test.succeed();
    }

    /** 坐镇的场地先定下、据点后来挪了或不放了：场地跟着挪到新中心；不放了就退到钟边，没记下钟的等下次敲钟再退。 */
    @GameTest(maxTicks = LIMIT)
    public void seatFollowsMovedOrDroppedSite(GameTestHelper test) {
        var level = test.getLevel();
        var base = test.absolutePos(BlockPos.ZERO).offset(-2 * REMOTE, 0, -2 * REMOTE);
        var terrain = JianghuPlan.Terrain.of(level);
        String key = "hui_zhan";
        var fallback = new net.minecraft.core.Vec3i(-8, 0, 0);
        var bell = base.above();
        var layout = new JianghuLayout();
        layout.adopt(JianghuPlan.plan(terrain, base, level.getSeed(), Optional.empty()));
        var moved = new JianghuLayout();
        moved.adopt(JianghuPlan.plan(terrain, test.absolutePos(BlockPos.ZERO).offset(REMOTE, 0, REMOTE), level.getSeed(), Optional.empty()));
        expect(test, !layout.anchor(key).equals(moved.anchor(key)), "两份布局的中心一样，测不出挪没挪");

        var site = new WuxiaSeat.Site();
        expect(test, !site.follow(layout, key, fallback) && site.center().isEmpty(), "还没定场地就跟着布局走了");
        site.settle(layout, key, fallback, Optional.of(bell));
        expect(test, site.center().equals(layout.anchor(key)), "场地没取布局的中心 " + site.center());
        expect(test, !site.follow(layout, key, fallback), "布局没动，场地却换了");
        expect(test, site.follow(moved, key, fallback) && site.center().equals(moved.anchor(key)),
                "据点挪了，场地还在 " + site.center());

        var unbelled = new WuxiaSeat.Site();
        unbelled.settle(moved, key, fallback, Optional.empty());
        moved.pieces().get(indexOf(moved.pieces(), JianghuPlan.Piece.SITE, key)).abandoned = true;
        var beside = Optional.of(bell.offset(fallback));
        expect(test, site.follow(moved, key, fallback) && site.center().equals(beside),
                "据点不放了，场地没退到钟边 " + site.center());
        expect(test, !site.follow(layout, key, fallback) && site.center().equals(beside), "退到钟边以后又变了");
        expect(test, !unbelled.follow(moved, key, fallback), "没记下钟却换了地方");
        unbelled.settle(moved, key, fallback, Optional.of(bell));
        expect(test, unbelled.center().equals(beside), "再敲钟没退到钟边 " + unbelled.center());
        expect(test, layout.table().stream().noneMatch(line -> line.contains("不放了"))
                && moved.table().stream().anyMatch(line -> line.startsWith(key) && line.endsWith("不放了")), "坐标表没写明不放了");
        test.succeed();
    }

    /** 据点动工前原处有人待得久了（超过宽限一刻）：分刻挪到别处的新地上，登记、坐标表跟着换；主线程每刻只干租期里那一点。 */
    @GameTest(maxTicks = LIMIT)
    public void visitedSiteMovesAcrossTicks(GameTestHelper test) {
        var level = test.getLevel();
        var base = test.absolutePos(BlockPos.ZERO).offset(-2 * REMOTE, 0, -2 * REMOTE);
        var result = JianghuPlan.plan(JianghuPlan.Terrain.of(level), base, level.getSeed(), Optional.empty());
        var layout = new JianghuLayout();
        layout.adopt(result);
        layout.vet(level);
        int inn = indexOf(layout.pieces(), JianghuPlan.Piece.SITE, "hui_zhan");
        var before = layout.pieces().get(inn);
        var anchor = layout.nodes().get(before.plan.node()).anchor();
        long tile = before.pending.getFirst();
        level.setChunkForced(ChunkPos.getX(tile), ChunkPos.getZ(tile), true);
        level.getChunk(ChunkPos.getX(tile), ChunkPos.getZ(tile)).setInhabitedTime(
                GroundSettings.current().visitTicks() + 1L);
        var fresh = FreshGround.get(level);
        expect(test, fresh.claim(before.claim()).isPresent(), "定址没登记");
        var spent = new ArrayList<Long>();
        var worked = new ArrayList<Long>();
        test.startSequence()
                .thenWaitUntil(BackgroundWait.until(test, () -> {
                    // 挪地方要等后台算一圈地形、读盘看新地，按真实时间等（空转的测试服一秒能走上千刻）。
                    long began = System.nanoTime();
                    long beganCpu = Paving.cpu();
                    layout.advance(level);
                    worked.add(Paving.cpu() - beganCpu);
                    spent.add(System.nanoTime() - began);
                    expect(test, layout.pieces().get(inn) != before && !before.abandoned, "还没挪：" + layout.progress());
                }))
                .thenExecute(() -> {
                    var after = layout.pieces().get(inn);
                    level.setChunkForced(ChunkPos.getX(tile), ChunkPos.getZ(tile), false);
                    LOGGER.info("江湖布局 GameTest 挪据点：{} 刻，每刻 {}；主线程 CPU {}", spent.size(), spread(spent),
                            spread(worked));
                    // 只躲开有人去过的区块：原处其余区块还是新地，挪四十来格、和原处占地有交叠是正常的。
                    expect(test, !after.abandoned && !after.box().equals(before.box())
                            && !JianghuLayout.tiles(after.reach(), 0).contains(tile), "挪完还压着有人去过的区块 " + after.reach());
                    expect(test, fresh.claim(before.claim()).isEmpty() && fresh.claim(after.claim()).isPresent(), "登记没跟着换");
                    var moved = layout.nodes().get(after.plan.node()).anchor();
                    expect(test, !moved.equals(anchor), "坐标表没跟着改");
                    int floor = after.plan.origin().getY() + after.ground();
                    expect(test, moved.getY() == floor && layout.anchor("hui_zhan").equals(Optional.of(moved)),
                            "坐标表还是原处的高度 " + moved + "，新处地面在 " + floor);
                    expect(test, percentile(worked, 1) <= CPU_ALLOWED, "挪据点每刻主线程 CPU " + spread(worked));
                    expect(test, slowRun(spent) <= SLOW_RUN_ALLOWED, "挪据点每刻 " + spread(spent));
                })
                .thenSucceed();
    }

    /**
     * 赶路的人刚到：原处有人待过、没超过宽限，据点照原处铺；铺的时候有人正站在要落墙的那一格，
     * 先被挪到场外能站的地方，不埋在墙里。
     */
    @GameTest(maxTicks = LIMIT)
    public void arrivingPlayerKeepsSiteAndIsNotBuried(GameTestHelper test) {
        var level = test.getLevel();
        var base = test.absolutePos(BlockPos.ZERO).offset(2 * REMOTE, 0, -2 * REMOTE);
        var result = JianghuPlan.plan(JianghuPlan.Terrain.of(level), base, level.getSeed(), Optional.empty());
        var layout = new JianghuLayout();
        layout.adopt(result);
        layout.vet(level);
        int inn = indexOf(layout.pieces(), JianghuPlan.Piece.SITE, "hui_zhan");
        var piece = layout.pieces().get(inn);
        var origin = piece.plan.origin();
        forced(level, piece, true);
        for (long tile : piece.pending) {
            level.getChunk(ChunkPos.getX(tile), ChunkPos.getZ(tile)).setInhabitedTime(GroundSettings.current().visitTicks());
        }
        // 最后铺的那几块里，模板会落实心整块的一格。
        var wall = JianghuBuild.of(level, JianghuPlan.template(piece.plan.variant()), origin, piece.plan.rotation(),
                piece.ground(), piece.apron()).placedCells().stream()
                .filter(cell -> cell.getKey().getY() > origin.getY() + piece.ground()
                        && cell.getValue().isCollisionShapeFullBlock(level, cell.getKey()))
                .map(java.util.Map.Entry::getKey)
                .max(java.util.Comparator.comparingInt(pos -> piece.pending.indexOf(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4))))
                .orElseThrow();
        long tile = ChunkPos.pack(wall.getX() >> 4, wall.getZ() >> 4);
        var player = new net.minecraft.server.level.ServerPlayer[1];
        test.startSequence()
                .thenWaitUntil(BackgroundWait.until(test, () -> {
                    if (player[0] == null) {
                        expect(test, piece.pending.contains(tile), "人还没站上去那一块就铺完了");
                        // 落了第一块再站上去：人在附近会接着记时间，早了就超过宽限了。
                        if (piece.started()) {
                            player[0] = test.makeMockServerPlayerInLevel();
                            player[0].teleportTo(wall.getX() + 0.5, wall.getY(), wall.getZ() + 0.5);
                        }
                    }
                    layout.advance(level);
                    expect(test, layout.pieces().get(inn) == piece && !piece.abandoned, "待过的时间没超过宽限，据点却挪了");
                    expect(test, piece.done(), "还在铺：" + layout.progress());
                }))
                .thenExecute(() -> {
                    var at = player[0].blockPosition();
                    boolean clear = level.noCollision(player[0]);
                    boolean ground = level.getBlockState(at.below()).isSolid();
                    level.getServer().getPlayerList().remove(player[0]);
                    forced(level, piece, false);
                    expect(test, level.getBlockState(wall).isCollisionShapeFullBlock(level, wall), "原先站的那一格没落墙，没测到");
                    var reach = piece.reach();
                    expect(test, at.getX() < reach.minX() || at.getX() > reach.maxX() || at.getZ() < reach.minZ()
                            || at.getZ() > reach.maxZ(), "人还在场地里 " + at.toShortString() + "，场地 " + reach);
                    expect(test, clear && ground, "挪到的地方站不住 " + at.toShortString());
                })
                .thenSucceed();
    }

    /**
     * 服务端卡、玩家在场的时候没铺完就走了（鸣汀会实测 81 块铺了 74 块）：走时一块正铺到半中间，接着关服。
     * 再开服、玩家回来时，那几块区块待过的时间早超过宽限，已经动工的据点不重新查新地、不挪、不放弃，
     * 从没铺完的那几块接着铺；铺到一半的那块从头再落，最后模板里每一格实心方块都在，不留半截。
     */
    @GameTest(maxTicks = LIMIT)
    public void laggedSiteResumesWhenPlayerReturns(GameTestHelper test) {
        var level = test.getLevel();
        var base = test.absolutePos(BlockPos.ZERO).offset(2 * REMOTE, 0, 2 * REMOTE);
        var result = JianghuPlan.plan(JianghuPlan.Terrain.of(level), base, level.getSeed(), Optional.empty());
        var layout = new JianghuLayout();
        layout.adopt(result);
        layout.vet(level);
        int hall = indexOf(layout.pieces(), JianghuPlan.Piece.SITE, "mingting_hui");
        var first = layout.pieces().get(hall);
        int total = JianghuLayout.tiles(first.box(), first.apron()).size();
        var origin = first.plan.origin();
        var claim = first.claim();
        var fresh = FreshGround.get(level);
        var resumed = new JianghuLayout[1];
        int[] left = new int[1];
        var laidBefore = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        forced(level, first, true);
        test.startSequence()
                .thenWaitUntil(BackgroundWait.until(test, () -> {
                    // 玩家在场：一刻按租期铺一点；铺过三分之一、正停在一块的半中间就走。
                    layout.advance(level);
                    expect(test, first.pending.size() > 1, "还没停下就快铺完了");
                    expect(test, first.pending.size() <= total * 2 / 3 && layout.midTile(),
                            "还没铺到一半：" + first.pending.size() + "/" + total);
                }))
                .thenExecute(() -> {
                    left[0] = first.pending.size();
                    laidBefore.addAll(JianghuLayout.tiles(first.box(), first.apron()));
                    laidBefore.removeAll(first.pending);
                    expect(test, fresh.claim(claim).map(FreshGround.Claim::state)
                            .equals(Optional.of(FreshGround.State.BUILDING)), "动工了却没登记成施工中");
                    forced(level, first, false);
                    // 关服再开：布局从存档读回，内存里铺到一半的进度没了；人走开这段时间加上之前卡着，早过了宽限。
                    var tag = JianghuLayout.CODEC.encodeStart(NbtOps.INSTANCE, layout).getOrThrow();
                    resumed[0] = JianghuLayout.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
                    var back = resumed[0].pieces().get(hall);
                    expect(test, back.pending.size() == left[0], "存档读回来没铺的块数变了");
                    forced(level, back, true);
                    for (long tile : JianghuLayout.tiles(back.box(), back.apron())) {
                        level.getChunk(ChunkPos.getX(tile), ChunkPos.getZ(tile)).setInhabitedTime(
                                GroundSettings.current().visitTicks() * 10L);
                    }
                })
                .thenWaitUntil(BackgroundWait.until(test, () -> {
                    resumed[0].advance(level);
                    var back = resumed[0].pieces().get(hall);
                    expect(test, !back.abandoned && back.plan.origin().equals(origin),
                            "回来以后据点被挪走或放弃了：" + resumed[0].progress());
                    expect(test, back.done(), "还在接着铺：" + back.pending.size() + "/" + total);
                }))
                .thenExecute(() -> {
                    var back = resumed[0].pieces().get(hall);
                    expect(test, fresh.claim(claim).map(FreshGround.Claim::state)
                            .equals(Optional.of(FreshGround.State.BUILT)), "铺完没登记成已落成");
                    var missing = new ArrayList<BlockPos>();
                    var kinds = new java.util.TreeMap<String, Integer>();
                    int solid = 0;
                    int belowWorld = 0;
                    for (var cell : JianghuBuild.of(level, JianghuPlan.template(back.plan.variant()), origin,
                            back.plan.rotation(), back.ground(), back.apron()).placedCells()) {
                        var state = cell.getValue();
                        // 测试世界是平地，落点离底只有几格；模板往下垫的底子出了世界，本来就落不下。
                        if (level.isOutsideBuildHeight(cell.getKey())) {
                            belowWorld++;
                            continue;
                        }
                        if (!state.isCollisionShapeFullBlock(level, cell.getKey())
                                || state.getBlock() instanceof net.minecraft.world.level.block.FallingBlock) {
                            continue;
                        }
                        solid++;
                        var actual = level.getBlockState(cell.getKey());
                        // 落下的土挨着草，随机刻会长成草方块（12-22 整仓偶发：dirt → grass_block 一格），那是落了，不算半截。
                        boolean grown = state.is(net.minecraft.world.level.block.Blocks.DIRT)
                                && actual.getBlock() instanceof net.minecraft.world.level.block.SpreadingSnowyBlock;
                        if (!actual.equals(state) && !grown) {
                            missing.add(cell.getKey());
                            boolean before = laidBefore.contains(ChunkPos.pack(cell.getKey().getX() >> 4, cell.getKey().getZ() >> 4));
                            kinds.merge((before ? "走前铺的片 " : "回来铺的片 ") + state + " → " + actual, 1, Integer::sum);
                        }
                    }
                    forced(level, back, false);
                    LOGGER.info("江湖布局 GameTest 卡后接着铺：鸣汀会 {} 块，走时还剩 {} 块，回来铺完；实心格 {}，缺 {}，出了世界不算的 {}",
                            total, left[0], solid, missing.size(), belowWorld);
                    kinds.entrySet().stream().sorted(java.util.Map.Entry.<String, Integer>comparingByValue().reversed()).limit(12)
                            .forEach(kind -> LOGGER.info("江湖布局 GameTest 卡后接着铺 缺格：{} ×{}", kind.getKey(), kind.getValue()));
                    expect(test, solid > 0, "模板里没有实心格，没测到");
                    expect(test, missing.isEmpty(), "留了半截：" + missing.size() + " 格没落，头几格 "
                            + missing.stream().limit(5).map(BlockPos::toShortString).toList());
                })
                .thenSucceed();
    }

    /** 刚传送到大场地当中：场地外一块区块都没载入，也要先离开正要铺的那一片，不能原地不动等着被埋。 */
    @GameTest(maxTicks = LIMIT)
    public void playerLeavesTileWhileOutsideIsUnloaded(GameTestHelper test) {
        var level = test.getLevel();
        var middle = test.absolutePos(BlockPos.ZERO).offset(-2 * REMOTE, 0, 2 * REMOTE);
        loadAround(level, middle);
        var corner = new ChunkPos(middle.getX() >> 4, middle.getZ() >> 4);
        int x = corner.getMinBlockX() + 8;
        int z = corner.getMinBlockZ() + 8;
        var stand = new BlockPos(x, JianghuBuild.ground(level, x, z) + 1, z);
        var tile = new net.minecraft.world.level.levelgen.structure.BoundingBox(corner.getMinBlockX(), stand.getY() - 1,
                corner.getMinBlockZ(), corner.getMaxBlockX(), stand.getY() + 8, corner.getMaxBlockZ());
        var site = tile.inflatedBy(REMOTE / 100, 0, REMOTE / 100);
        expect(test, StandAside.outside(level, stand, site).isEmpty(), "场地外已经载入了，没测到");
        var player = test.makeMockServerPlayerInLevel();
        player.teleportTo(x + 0.5, stand.getY(), z + 0.5);
        StandAside.clear(level, tile, site);
        var at = player.blockPosition();
        boolean clear = level.noCollision(player);
        boolean ground = level.getBlockState(at.below()).isSolid();
        level.getServer().getPlayerList().remove(player);
        expect(test, at.getX() < tile.minX() || at.getX() > tile.maxX() || at.getZ() < tile.minZ()
                || at.getZ() > tile.maxZ(), "人还在正要铺的那一片里 " + at.toShortString());
        expect(test, clear && ground, "挪到的地方站不住 " + at.toShortString());
        test.succeed();
    }

    /** 被挪开的人在动作栏看到一句提示；没被挪的不说。 */
    @GameTest(maxTicks = LIMIT)
    public void movedPlayerIsToldOnce(GameTestHelper test) {
        var level = test.getLevel();
        var middle = test.absolutePos(BlockPos.ZERO).offset(3 * REMOTE, 0, 0);
        loadAround(level, middle);
        var corner = new ChunkPos(middle.getX() >> 4, middle.getZ() >> 4);
        int x = corner.getMinBlockX() + 8;
        int z = corner.getMinBlockZ() + 8;
        var stand = new BlockPos(x, JianghuBuild.ground(level, x, z) + 1, z);
        var tile = new net.minecraft.world.level.levelgen.structure.BoundingBox(corner.getMinBlockX(), stand.getY() - 1,
                corner.getMinBlockZ(), corner.getMaxBlockX(), stand.getY() + 8, corner.getMaxBlockZ());
        var site = tile.inflatedBy(4, 0, 4);
        try (var inside = StoryPlayer.join(test, StoryPlayer.offered(test));
             var away = StoryPlayer.join(test, StoryPlayer.offered(test))) {
            inside.player().teleportTo(x + 0.5, stand.getY(), z + 0.5);
            int fx = site.maxX() + 20;
            away.player().teleportTo(fx + 0.5, JianghuBuild.ground(level, fx, z) + 1, z + 0.5);
            StandAside.clear(level, tile, site);
            var at = inside.player().blockPosition();
            expect(test, at.getX() < site.minX() || at.getX() > site.maxX() || at.getZ() < site.minZ()
                    || at.getZ() > site.maxZ(), "人没挪出场地 " + at.toShortString());
            expect(test, inside.overlaid(StandAside.MOVED), "挪开了，动作栏没说");
            expect(test, !away.overlaid(StandAside.MOVED), "场地外没挪的人也收到了提示");
        }
        test.succeed();
    }

    @GameTest(maxTicks = LIMIT)
    public void piecesWaitForChunksThenBuildWithSigns(GameTestHelper test) {
        var level = test.getLevel();
        var base = test.absolutePos(BlockPos.ZERO).offset(REMOTE, 0, REMOTE);
        var result = JianghuPlan.plan(JianghuPlan.Terrain.of(level), base, level.getSeed(), Optional.empty());
        var layout = new JianghuLayout();
        layout.adopt(result);
        // 定布局以后照正式流程逐件查新地、登记（见 FreshGround）；夹具在这之后才载入区块。
        layout.vet(level);
        var pieces = layout.pieces();
        int pavilion = indexOf(pieces, JianghuPlan.Piece.PAVILION, null);
        int inn = indexOf(pieces, JianghuPlan.Piece.SITE, "hui_zhan");
        long probe = pieces.get(inn).pending.getFirst();
        int[] next = {0};
        test.startSequence()
                .thenExecuteFor(IDLE, () -> layout.advance(level))
                .thenExecute(() -> {
                    for (var piece : pieces) {
                        expect(test, piece.pending.size() == JianghuLayout.tiles(piece.box(), piece.apron()).size(),
                                piece.plan.variant() + " 区块没载入就铺了");
                    }
                    expect(test, level.getChunkSource().getChunkNow(ChunkPos.getX(probe), ChunkPos.getZ(probe)) == null,
                            "为铺设生成了区块");
                    forced(level, pieces.get(pavilion), true);
                })
                .thenWaitUntil(BackgroundWait.until(test, () -> {
                    layout.advance(level);
                    expect(test, pieces.get(pavilion).done(), "区块载入以后路亭没铺完");
                }))
                .thenExecute(() -> {
                    var piece = pieces.get(pavilion);
                    var variant = JianghuPlan.variant(piece.plan.variant()).orElseThrow();
                    var at = at(piece, variant.sign().orElseThrow());
                    var edge = layout.edges().get(piece.plan.edge());
                    var ends = List.of(layout.nodes().get(edge.a()), layout.nodes().get(edge.b()));
                    expect(test, front(level, at).equals(JianghuLayout.lines(at, ends).subList(0, 4)),
                            "路亭告示牌 " + front(level, at) + " 应为 " + JianghuLayout.lines(at, ends));
                    expect(test, level.getBlockEntity(at) instanceof SignBlockEntity sign
                            && !sign.getBackText().getMessage(1, false).getString().isBlank(), "用户原字没挪到背面");
                    forced(level, piece, false);
                })
                .thenWaitUntil(() -> {
                    // 一刻铺一件，量每件的耗时（日志里「放完」那几行）。
                    if (next[0] < pieces.size()) {
                        if (!pieces.get(next[0]).done()) {
                            layout.placeNow(level, next[0]);
                        }
                        next[0]++;
                    }
                    expect(test, next[0] >= pieces.size(), "还在铺");
                })
                .thenExecuteAfter(POI_SETTLE, () -> {
                    // 兴趣点隔一刻才登记；撤之前要把各件所在区块都载入（测试里没有玩家留着它们）。
                    for (var piece : pieces) {
                        for (long tile : JianghuLayout.tiles(piece.box(), 0)) {
                            level.getChunk(ChunkPos.getX(tile), ChunkPos.getZ(tile));
                        }
                    }
                    layout.sweep(level, level.getGameTime());
                    expect(test, pieces.stream().allMatch(piece -> piece.swept), "兴趣点没撤完");
                })
                .thenExecute(() -> {
                    var bell = at(pieces.get(inn), INN_BELL);
                    expect(test, level.getBlockState(bell).is(Blocks.BELL), "灰栈的钟不在 " + bell);
                    expect(test, level.getPoiManager().getType(bell).isEmpty() && !level.isVillage(bell),
                            "灰栈的钟还被当成村钟");
                    for (var node : layout.nodes()) {
                        loadAround(level, node.anchor());
                    }
                    for (var piece : pieces) {
                        loadAround(level, JianghuPlan.centre(piece.box()));
                        var box = piece.box();
                        for (int x = box.minX() - JianghuLayout.POST_GAP - 8; x <= box.maxX() + 24; x += 16) {
                            for (int z = box.minZ() - JianghuLayout.POST_GAP - 8; z <= box.maxZ() + 24; z += 16) {
                                level.getChunk(x >> 4, z >> 4);
                            }
                        }
                    }
                    layout.posts(level);
                    for (var post : layout.posts()) {
                        var node = layout.nodes().get(post.node());
                        if (node.key().equals(JianghuPlan.FERRY)) {
                            continue;
                        }
                        expect(test, post.at().isPresent(), node.key() + " 的路标没立");
                        var at = post.at().orElseThrow();
                        var lines = JianghuLayout.lines(at, layout.neighbours(post.node()));
                        expect(test, front(level, at).equals(lines.subList(0, 4)),
                                node.key() + " 路标 " + front(level, at) + " 应为 " + lines);
                    }
                    // 榜文从路亭那块牌子上也看得到：给出的位置真是一块告示牌。
                    expect(test, !layout.pavilionSigns().isEmpty() && layout.pavilionSigns().stream()
                            .allMatch(at -> level.getBlockEntity(at) instanceof SignBlockEntity),
                            "路亭告示牌的位置不对 " + layout.pavilionSigns());
                    pavilionShowsNotice(test, level, pieces.get(pavilion), layout.pavilionSigns().getFirst());
                    var tag = JianghuLayout.CODEC.encodeStart(NbtOps.INSTANCE, layout).getOrThrow();
                    var back = JianghuLayout.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
                    expect(test, back.table().equals(layout.table()) && back.posts().equals(layout.posts())
                            && back.ferry().equals(layout.ferry()), "存档读回来位置变了");
                    LOGGER.info("江湖布局 GameTest 铺设：\n{}", String.join("\n", layout.table()));
                })
                .thenSucceed();
    }

    /** 右键路亭的牌子翻开的是榜文，牌上原来的字不动。看榜文认的是存档里那份布局，这里把这座亭子临时登记进去。 */
    private static void pavilionShowsNotice(GameTestHelper test, ServerLevel level, JianghuLayout.Piece piece, BlockPos at) {
        var saved = JianghuLayout.get(level).pieces();
        var before = front(level, at);
        try (var reader = StoryPlayer.join(test, StoryPlayer.offered(test))) {
            saved.add(piece);
            UseBlockCallback.EVENT.invoker().interact(reader.player(), level, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
            expect(test, reader.inventorySlots().stream().anyMatch(book -> book.is(Items.WRITTEN_BOOK)),
                    "右键路亭的牌子没翻开榜文");
            expect(test, front(level, at).equals(before), "看榜文把路亭牌子上的字改成了 " + front(level, at));
        } finally {
            saved.remove(piece);
        }
    }

    /** 路标找地面时跳过屋顶：钟边一片木板屋顶，牌子要立到屋外的天然地面上。 */
    @GameTest(maxTicks = LIMIT)
    public void startPostSkipsRoofs(GameTestHelper test) {
        var level = test.getLevel();
        var centre = test.absolutePos(BlockPos.ZERO).offset(-REMOTE, 0, -REMOTE);
        loadAround(level, centre);
        int x = centre.getX();
        int z = centre.getZ();
        int ground = JianghuBuild.ground(level, x, z);
        var roof = new ArrayList<BlockPos>();
        for (int dx = -ROOF; dx <= ROOF; dx++) {
            for (int dz = -ROOF; dz <= ROOF; dz++) {
                roof.add(new BlockPos(x + dx, ground + ROOF_RISE, z + dz));
            }
        }
        roof.forEach(pos -> level.setBlockAndUpdate(pos, Blocks.OAK_PLANKS.defaultBlockState()));
        var spot = JianghuLayout.standable(level, x, z);
        roof.forEach(pos -> level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState()));
        expect(test, spot.isPresent(), "钟边找不到立牌的地方");
        expect(test, spot.get().getY() == ground + 1 && !level.getBlockState(spot.get().below()).is(Blocks.OAK_PLANKS),
                "路标立到了屋顶上 " + spot.get().toShortString() + "，地面在 y" + ground);
        test.succeed();
    }

    /** 每刻耗时的分布：刻数、中位、九五分位、最慢，超过 10 ms 的刻数和最多连着几刻。 */
    private static String spread(List<Long> ticks) {
        long over = ticks.stream().filter(nanos -> nanos > SLOW_TICK).count();
        return String.format("%d 刻，中位 %.1f ms、九五分位 %.1f ms、最慢 %.1f ms，超过 10 ms 的 %d 刻、最多连着 %d 刻",
                ticks.size(), percentile(ticks, 0.5) / 1e6, percentile(ticks, 0.95) / 1e6,
                ticks.stream().mapToLong(Long::longValue).max().orElse(0) / 1e6, over, slowRun(ticks));
    }

    /** 超过 10 ms 的刻最多连着几刻。 */
    private static int slowRun(List<Long> ticks) {
        int run = 0;
        int longest = 0;
        for (long nanos : ticks) {
            run = nanos > SLOW_TICK ? run + 1 : 0;
            longest = Math.max(longest, run);
        }
        return longest;
    }

    private static long percentile(List<Long> ticks, double rank) {
        if (ticks.isEmpty()) {
            return 0;
        }
        var sorted = ticks.stream().sorted().toList();
        return sorted.get(Math.min(sorted.size() - 1, (int) Math.floor(rank * sorted.size())));
    }

    private static int indexOf(List<JianghuLayout.Piece> pieces, String kind, String variant) {
        for (int i = 0; i < pieces.size(); i++) {
            if (pieces.get(i).plan.kind().equals(kind) && (variant == null || pieces.get(i).plan.variant()
                    .equals(variant))) {
                return i;
            }
        }
        throw new IllegalStateException("布局里没有 " + kind + " " + variant);
    }

    private static BlockPos at(JianghuLayout.Piece piece, BlockPos local) {
        return piece.plan.origin().offset(StructureTemplate.transform(local, Mirror.NONE, piece.plan.rotation(),
                BlockPos.ZERO));
    }

    private static List<String> front(ServerLevel level, BlockPos at) {
        if (!(level.getBlockEntity(at) instanceof SignBlockEntity sign)) {
            return List.of();
        }
        return java.util.stream.IntStream.range(0, 4)
                .mapToObj(i -> sign.getFrontText().getMessage(i, false).getString()).toList();
    }

    private static void forced(ServerLevel level, JianghuLayout.Piece piece, boolean forced) {
        for (long tile : JianghuLayout.tiles(piece.box(), piece.apron())) {
            level.setChunkForced(ChunkPos.getX(tile), ChunkPos.getZ(tile), forced);
        }
    }

    private static void loadAround(ServerLevel level, BlockPos pos) {
        for (int x = (pos.getX() >> 4) - 2; x <= (pos.getX() >> 4) + 2; x++) {
            for (int z = (pos.getZ() >> 4) - 2; z <= (pos.getZ() >> 4) + 2; z++) {
                level.getChunk(x, z);
            }
        }
    }

    private static double distance(BlockPos a, BlockPos b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    private static double offLine(BlockPos p, BlockPos a, BlockPos b) {
        double dx = b.getX() - a.getX();
        double dz = b.getZ() - a.getZ();
        return Math.abs(dx * (a.getZ() - p.getZ()) - dz * (a.getX() - p.getX())) / Math.hypot(dx, dz);
    }

    private static void expect(GameTestHelper test, boolean condition, String message) {
        test.assertTrue(condition, message);
    }
}
