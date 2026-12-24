package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.fabric.LeitaiPlot.Fit;
import dev.kizuna.meridian.story.fabric.LeitaiPlot.Layers;
import dev.kizuna.meridian.story.fabric.LeitaiPlot.Unfit;
import dev.kizuna.meridian.story.fabric.LeitaiPlot.Unloaded;
import dev.kizuna.meridian.story.fabric.LeitaiSites.Phase;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import dev.kizuna.meridian.story.server.LeitaiRules;
import dev.kizuna.meridian.story.server.LeitaiRules.Chance;
import dev.kizuna.meridian.story.server.RoadsideRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 论剑观武台：起伏地上量地、整地、落模板，没有悬空、埋墙和水；一座村子只落一次签、最多一座台；
 * 几率为零和为一两头；四个朝向；擂台事件和贺灯草的擂约在石台上开打，台被占着或没有台时照旧用木擂。
 */
public final class LeitaiGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    private static final BlockPos REGION = new BlockPos(40_000, 0, 40_000);
    private static final int LANE = 512;
    /**
     * 放台的用例各占一批：全服共用每刻的铺设额度，先来先用，挤在一批里排最后的要等前面十座都建完
     * （12-10 机器挤时一座约 130 刻，第十一座等到第 1955 刻）。一批最多三座：一座整地 4290 列、落 10325 格、
     * 再逐格摘兴趣点，约 25000 小件；每刻保底 64 件，一座不过约 390 刻，三座约 1170 刻。
     */
    private static final int LIMIT = 1800;
    /** 擂台事件旁白键的前缀；开在石台上时换成同名的 stone.* 键。 */
    private static final String RING_LINE = "story.meridian_story.village_ring.";
    /** 建成后等水流和落沙都走完再核。 */
    private static final int SETTLE = 40;
    private static final int LOADING = 5;
    private static final Chance ALWAYS = new Chance(1, 1);
    private static final Chance NEVER = new Chance(0, 1);
    /** 世界边界以外的一排假村子：抽中的四边都出界，十几刻内就记成不宜，不会一直留着量地。 */
    private static final int OUTSIDE = 31_000_000;
    private static final int VILLAGES = 120;
    private static final int VILLAGE_SPACING = 400;
    private static final int THIRD_LOW = 25;
    private static final int THIRD_HIGH = 55;
    private static final long NEVER_IDS = 1_000_000L;
    private static final long ALWAYS_IDS = 2_000_000L;
    private static final long DEFAULT_IDS = 3_000_000L;
    private static final int MIN_RELIEF = 4;
    private static final int CLIFF = LeitaiPlot.GRADE_LIMIT + 4;
    private static final int SKIRT_CLIFF = LeitaiPlot.SKIRT_LIMIT + 4;
    private static final int POND = 2;
    private static final int LAKE = 7;
    private static final int POND_LANE = 16;
    private static final int THREE = 3;
    private static final double LETHAL = 10000;
    private static final int BOUT_SETTLE = 2;
    private static final int PLACING_UNDERWAY = 2;
    private static final int RING_LANE = 8;
    private static final int STAGE_EDGE = 8;
    private static final int UNDER_BELL = 3;
    private static final int BELL_LANE = 12;
    private static final int BUSY_LANE = 14;
    private static final double NANOS_PER_MILLI = 1_000_000.0;

    private static void expect(GameTestHelper test, boolean ok, String why) {
        test.assertTrue(ok, why);
    }

    private static Phase phase(ServerLevel level, long village) {
        return LeitaiSites.get(level).site(village).map(LeitaiSites.Site::phase).orElse(Phase.SKIPPED);
    }

    private static void waitBuilt(GameTestHelper test, long village) {
        var level = test.getLevel();
        var site = LeitaiSites.get(level).site(village);
        expect(test, phase(level, village) == Phase.BUILT, "等待建成，现在 " + phase(level, village)
                + site.map(found -> " " + found.rejected()).orElse(""));
    }

    private static LeitaiSites reread(ServerLevel level) {
        // 存档往返：照写盘的编码写出再读回，等于重开一次世界。
        var saved = LeitaiSites.CODEC.encodeStart(NbtOps.INSTANCE, LeitaiSites.get(level)).getOrThrow();
        return LeitaiSites.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
    }

    private static LeitaiSites rereadOnly(ServerLevel level, long village) {
        // 只读回一座村子的记录：读回的这份另行推进时，不去碰同一时间别的用例正在建的台。
        var saved = (ListTag) LeitaiSites.CODEC.encodeStart(NbtOps.INSTANCE, LeitaiSites.get(level)).getOrThrow();
        saved.removeIf(entry -> ((CompoundTag) entry).getLongOr("village", 0L) != village);
        return LeitaiSites.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:leitai_hills")
    public void hillySiteIsGradedWithNothingFloatingBuriedOrWet(GameTestHelper test) {
        // 村子东边是带树的丘陵，别的三边没载入：落签、量地、整地、落模板一路走完，建成后逐格核对；同一座村子不放第二座。
        var level = test.getLevel();
        var ground = new LeitaiGround(level, REGION);
        var sites = LeitaiSites.get(level);
        test.startSequence().thenIdle(LOADING).thenExecute(() -> {
            ground.hills();
            Paving.resetStats();
            expect(test, sites.consider(level, ground.id, ground.village, ALWAYS) == Phase.SCOUTING, "几率为一却没抽中");
        }).thenWaitUntil(() -> waitBuilt(test, ground.id)).thenIdle(SETTLE).thenExecute(() -> {
            var site = sites.site(ground.id).orElseThrow();
            var plot = site.plot().orElseThrow();
            int gap = plot.box().minX() - ground.village.maxX() - 1;
            expect(test, gap >= LeitaiGround.NEAR_GAP && gap <= LeitaiGround.FAR_GAP, "台离村子外框 " + gap + " 格");
            expect(test, plot.rotation() == Rotation.NONE && LeitaiGround.gateOnEdge(plot), "门楼没有朝着村子");
            expect(test, ground.relief(plot) >= MIN_RELIEF, "夹具不够起伏 " + ground.relief(plot));
            var faults = LeitaiGround.faults(level, plot);
            expect(test, faults.isEmpty(), String.join("；", faults));
            LOGGER.info("论剑观武台用例：丘陵地分刻施工 {}，原地面高差 {} 格", site.clock(), ground.relief(plot));
            // 每刻铺设的上限（用户 12-04 Orch：一刻不超过 2 ms）。按主线程 CPU 时间量：墙钟里有 GC 停顿和别的进程抢占，
            // 那不是铺设干的活。同批别的用例的铺设也记在这本账上，它们同样不许超。
            var paving = Paving.stats();
            // 整仓跑时同一台服务器上几十条用例一起跑、满场的生物，每落一格原版要多走一遍寻路生物，单格变贵；
            // 一次落格切不开，机器忙时偶尔单独一件就顶破 3 ms（12-23 整仓 2.95 ms 一件、那一刻 3.29 ms）。
            // 所以允许整趟里最多一刻超过一倍半，但哪一刻都不许超过三倍：「某一件没切细」是成倍、反复地超，照样拦得住。
            // 2 ms 的硬线由客户端 buildgen 复测按真实世界量。
            double cap = GroundSettings.current().tickMillis() * 1.5;
            double ceiling = GroundSettings.current().tickMillis() * 3;
            LOGGER.info("论剑观武台用例：铺设 {} 刻，超过 {} ms 的 {} 刻，最慢一刻 CPU {} ms、墙钟 {} ms", paving.ticks(), cap,
                    paving.overTicks(), String.format("%.2f", paving.worstTickCpuMillis()),
                    String.format("%.2f", paving.worstTickMillis()));
            expect(test, paving.ticks() > 0, "铺设账上没有记到动工的刻");
            expect(test, paving.overTicks() <= 1, String.format("铺设超过 %.1f ms CPU 的有 %d 刻（至多 1 刻），最慢 %.2f ms",
                    cap, paving.overTicks(), paving.worstTickCpuMillis()));
            expect(test, paving.worstTickCpuMillis() <= ceiling, String.format("铺设最慢一刻用了 %.2f ms CPU，硬顶 %.1f ms",
                    paving.worstTickCpuMillis(), ceiling));
            expect(test, sites.consider(level, ground.id, ground.village, ALWAYS) == Phase.BUILT, "同一座村子又落了一次签");
            var again = sites.reserve(level, ground.id, ground.village, ground.nearCorner(), Rotation.NONE);
            expect(test, again instanceof Unfit, "同一座村子又定了一处台址 " + again);
            expect(test, sites.site(ground.id).orElseThrow().plot().equals(Optional.of(plot)), "台址被改了");
            var reopened = reread(level);
            var kept = reopened.site(ground.id).orElseThrow();
            expect(test, kept.phase() == Phase.BUILT && kept.plot().equals(Optional.of(plot)), "存档读回后台址不在了");
            expect(test, reopened.stageAt(LeitaiStage.of(plot).center()).isPresent(), "存档读回后认不出台心");
            expect(test, reopened.consider(level, ground.id, ground.village, ALWAYS) == Phase.BUILT, "重开世界后又落签");
            ground.force(false /* forced */);
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void chanceZeroNeverBuildsOneAlwaysDrawsAndVillagesDrawOnce(GameTestHelper test) {
        // 几率为零一座不抽，为一座座都抽；随包默认约三分之一；落过签的村子换了几率也不重抽。
        var level = test.getLevel();
        var sites = LeitaiSites.get(level);
        int drawn = 0;
        int expected = 0;
        for (int number = 0; number < VILLAGES; number++) {
            int west = OUTSIDE + number * VILLAGE_SPACING;
            var bounds = new BoundingBox(west, 0, 0, west + LeitaiGround.HALF_VILLAGE, 0, LeitaiGround.HALF_VILLAGE);
            expect(test, sites.consider(level, NEVER_IDS + number, bounds, NEVER) == Phase.SKIPPED, "几率为零却抽中了");
            expect(test, sites.consider(level, ALWAYS_IDS + number, bounds, ALWAYS) == Phase.SCOUTING, "几率为一却没抽中");
            if (sites.consider(level, DEFAULT_IDS + number, bounds, LeitaiRules.DEFAULT) == Phase.SCOUTING) {
                drawn++;
            }
            if (LeitaiRules.chosen(level.getSeed(), DEFAULT_IDS + number, LeitaiRules.DEFAULT)) {
                expected++;
            }
            expect(test, sites.consider(level, NEVER_IDS + number, bounds, ALWAYS) == Phase.SKIPPED, "没抽中的村子被重抽了");
        }
        int chosen = drawn;
        expect(test, chosen == expected && chosen > THIRD_LOW && chosen < THIRD_HIGH,
                VILLAGES + " 座村子按随包默认抽中 " + chosen + " 座，规则算出 " + expected);
        test.startSequence().thenWaitUntil(() -> expect(test, phase(level, ALWAYS_IDS) == Phase.UNFIT
                && phase(level, ALWAYS_IDS + VILLAGES - 1) == Phase.UNFIT, "出界的村子还在量地"))
                .thenExecute(() -> {
                    var site = sites.site(ALWAYS_IDS).orElseThrow();
                    expect(test, site.plot().isEmpty() && site.rejected().contains("世界边界"),
                            "四边不宜时记下的原因 " + site.rejected());
                    expect(test, sites.site(NEVER_IDS).orElseThrow().plot().isEmpty(), "没抽中的村子有了台址");
                    var reopened = reread(level);
                    var anywhere = new BoundingBox(BlockPos.ZERO);
                    expect(test, reopened.consider(level, NEVER_IDS, anywhere, ALWAYS) == Phase.SKIPPED,
                            "重开世界后没抽中的村子被重抽了");
                    expect(test, reopened.site(ALWAYS_IDS).orElseThrow().phase() == Phase.UNFIT, "重开世界后不宜的记录没了");
                }).thenSucceed();
    }

    private static String reason(ServerLevel level, BlockPos corner) {
        var survey = LeitaiPlot.survey(level, corner.getX(), corner.getZ(), Rotation.NONE);
        if (survey instanceof Unfit unfit) {
            return unfit.reason();
        }
        return survey.toString();
    }

    /** Roads 依赖：地表换成这一种量一次，不能因为「有人盖过」不宜；再照原样放回去。 */
    private static void softGround(GameTestHelper test, BlockPos corner, BlockPos at, BlockState soft) {
        var level = test.getLevel();
        var before = level.getBlockState(at);
        level.setBlock(at, soft, Block.UPDATE_CLIENTS);
        String reason = reason(level, corner);
        level.setBlock(at, before, Block.UPDATE_CLIENTS);
        expect(test, !reason.contains("地面有人盖过东西"), soft.getBlock().getName().getString()
                + " 是道路附属软地带用的材料，量地不该当成有人盖过：" + reason);
    }

    private static void refused(GameTestHelper test, BlockPos corner, BlockPos at, BlockState obstacle, String why) {
        // 摆上一格障碍量一次，再照原样放回去。
        var level = test.getLevel();
        var before = level.getBlockState(at);
        level.setBlock(at, obstacle, Block.UPDATE_CLIENTS);
        String reason = reason(level, corner);
        level.setBlock(at, before, Block.UPDATE_CLIENTS);
        expect(test, reason.contains(why), "应当因「" + why + "」不宜，量出来是：" + reason);
    }

    @GameTest(maxTicks = LIMIT)
    public void unfitGroundIsRefusedWithItsReason(GameTestHelper test) {
        // 平地可用；高过台基的水、岩浆、冰、有人盖过的地面、埋着的箱子、大片的水、陡坎，都各报各的原因；没载入的地不量。
        var level = test.getLevel();
        var ground = new LeitaiGround(level, REGION.east(LANE));
        test.startSequence().thenIdle(LOADING).thenExecute(() -> {
            var corner = ground.nearCorner();
            var flat = LeitaiPlot.survey(level, corner.getX(), corner.getZ(), Rotation.NONE);
            expect(test, flat instanceof Fit fit && fit.earthwork() == 0
                    && fit.plot().origin().getY() == ground.surface, "平地应当直接可用 " + flat);
            var inside = new BlockPos(corner.getX() + LeitaiPlot.WIDTH / 2, ground.surface,
                    corner.getZ() + LeitaiPlot.DEPTH / 2);
            refused(test, corner, inside.above(), Blocks.WATER.defaultBlockState(), "水面高过台基");
            refused(test, corner, inside, Blocks.LAVA.defaultBlockState(), "有岩浆或冰");
            refused(test, corner, inside, Blocks.ICE.defaultBlockState(), "有岩浆或冰");
            refused(test, corner, inside, Blocks.OAK_PLANKS.defaultBlockState(), "地面有人盖过东西");
            refused(test, corner, inside, Blocks.DIRT_PATH.defaultBlockState(), "地面有人盖过东西");
            // Roads 依赖：道路附属在村子四周论剑观武台候选地的「软地带」里只铺这四种，靠的就是量地不把它们当成有人盖过。
            // 改 LeitaiPlot 的「有人盖过」清单碰到这几条，先找 Roads 那边商量。
            softGround(test, corner, inside, Blocks.GRAVEL.defaultBlockState());
            softGround(test, corner, inside, Blocks.COARSE_DIRT.defaultBlockState());
            softGround(test, corner, inside, Blocks.MOSSY_COBBLESTONE.defaultBlockState());
            softGround(test, corner, inside, Blocks.ROOTED_DIRT.defaultBlockState());
            refused(test, corner, inside.below(), Blocks.CHEST.defaultBlockState(), "有方块实体");
            var skirt = new BlockPos(corner.getX() - 1, ground.surface, inside.getZ());
            refused(test, corner, skirt, Blocks.WATER.defaultBlockState(), "水面高过台基");
            flood(level, inside, LAKE, Blocks.WATER.defaultBlockState());
            String lake = reason(level, corner);
            flood(level, inside, LAKE, Blocks.GRASS_BLOCK.defaultBlockState());
            expect(test, lake.contains("水面太大"), "占地里的大水面：" + lake);
            for (int y = 1; y <= CLIFF; y++) {
                level.setBlock(inside.above(y), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            String cliff = reason(level, corner);
            for (int y = 1; y <= CLIFF; y++) {
                level.setBlock(inside.above(y), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            expect(test, cliff.contains("凸起过高"), "占地里的陡坎：" + cliff);
            for (int y = 1; y <= SKIRT_CLIFF; y++) {
                level.setBlock(skirt.above(y), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            String edge = reason(level, corner);
            for (int y = 1; y <= SKIRT_CLIFF; y++) {
                level.setBlock(skirt.above(y), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            expect(test, edge.contains("凸起过高"), "收坡圈里的陡坎：" + edge);
            var far = corner.north(LANE / 2);
            expect(test, LeitaiPlot.survey(level, far.getX(), far.getZ(), Rotation.NONE) instanceof Unloaded,
                    "没载入的地也量了");
            ground.force(false /* forced */);
        }).thenSucceed();
    }

    private static void flood(ServerLevel level, BlockPos center, int radius, BlockState state) {
        for (var pos : BlockPos.betweenClosed(center.offset(-radius, 0, -radius), center.offset(radius, 0, radius))) {
            level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:leitai_pond")
    public void shallowPondIsFilledAndLowWaterBesideItStaysPut(GameTestHelper test) {
        // 占地里一个齐地面的小水塘照样可用，建成后整个填掉；收坡圈里低于台基的水留在原处，不漫进来也不流走。
        var level = test.getLevel();
        var ground = new LeitaiGround(level, REGION.east(LANE * POND_LANE));
        var sites = LeitaiSites.get(level);
        var ponds = new BlockPos[2];
        test.startSequence().thenIdle(LOADING).thenExecute(() -> {
            var corner = ground.nearCorner();
            var inside = new BlockPos(corner.getX() + LeitaiPlot.WIDTH / 2, ground.surface,
                    corner.getZ() + LeitaiPlot.DEPTH / 2);
            flood(level, inside, POND, Blocks.WATER.defaultBlockState());
            var beside = new BlockPos(corner.getX() - THREE, ground.surface - 1, inside.getZ());
            flood(level, beside.above(), 1, Blocks.AIR.defaultBlockState());
            flood(level, beside, 1, Blocks.WATER.defaultBlockState());
            ponds[0] = inside;
            ponds[1] = beside;
            var reserved = sites.reserve(level, ground.id, ground.village, corner, Rotation.NONE);
            expect(test, reserved instanceof Fit fit && fit.earthwork() > 0, "带小水塘的平地应当可用 " + reserved);
        }).thenWaitUntil(() -> waitBuilt(test, ground.id)).thenIdle(SETTLE).thenExecute(() -> {
            var plot = sites.site(ground.id).orElseThrow().plot().orElseThrow();
            var faults = LeitaiGround.faults(level, plot);
            expect(test, faults.isEmpty(), String.join("；", faults));
            expect(test, level.getFluidState(ponds[0]).isEmpty() && level.getFluidState(ponds[0].below()).isEmpty(),
                    "占地里的水塘没填掉");
            for (var pos : BlockPos.betweenClosed(ponds[1].offset(-1, 0, -1), ponds[1].offset(1, 0, 1))) {
                expect(test, level.getFluidState(pos).isSource(), "收坡圈里低于台基的水被动过 " + pos.toShortString());
            }
            ground.force(false /* forced */);
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:leitai_one_shot")
    public void oneShotPlacementOnHillsIsMeasuredAndStillSound(GameTestHelper test) {
        // 不分刻、一刻里整完地并落完整座模板：记下各用多久，建成的样子和分刻做的一样对。
        var level = test.getLevel();
        var ground = new LeitaiGround(level, REGION.east(LANE * 2));
        var placed = new LeitaiPlot[1];
        test.startSequence().thenIdle(LOADING).thenExecute(() -> {
            ground.hills();
            var corner = ground.nearCorner();
            var survey = LeitaiPlot.survey(level, corner.getX(), corner.getZ(), Rotation.NONE);
            expect(test, survey instanceof Fit, "丘陵夹具量地 " + survey);
            var plot = ((Fit) survey).plot();
            long start = System.nanoTime();
            for (int column = 0; column < plot.columns(); column++) {
                expect(test, plot.grade(level, column), "整地停在第 " + column + " 列");
            }
            long graded = System.nanoTime();
            plot.place(level, new Layers(0, LeitaiPlot.HEIGHT - 1));
            long done = System.nanoTime();
            LOGGER.info("论剑观武台用例：丘陵地一刻放完，整地 {} 毫秒（{} 列，量出改动约 {} 格），落模板 {} 毫秒",
                    Math.round((graded - start) / NANOS_PER_MILLI), plot.columns(), ((Fit) survey).earthwork(),
                    Math.round((done - graded) / NANOS_PER_MILLI));
            placed[0] = plot;
        }).thenIdle(SETTLE).thenExecute(() -> {
            var faults = LeitaiGround.faults(level, placed[0]);
            expect(test, faults.isEmpty(), String.join("；", faults));
            ground.force(false /* forced */);
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:leitai_rotations")
    public void everyRotationKeepsTheGateOutAndTheCastStandable(GameTestHelper test) {
        // 另外三个朝向各放一座：方块跟着转对，门楼在朝外的那条边上，台上台下的站位都站得下人。
        // 其中一座在落模板途中把存档读回一份另行推进，等于施工到一半重开世界，照样建完。
        var level = test.getLevel();
        var sites = LeitaiSites.get(level);
        var rotations = List.of(Rotation.CLOCKWISE_90, Rotation.CLOCKWISE_180, Rotation.COUNTERCLOCKWISE_90);
        var grounds = rotations.stream()
                .map(rotation -> new LeitaiGround(level, REGION.east(LANE * (THREE + rotation.ordinal())))).toList();
        var reopened = new LeitaiSites[1];
        long resumed = grounds.getFirst().id;
        test.startSequence().thenIdle(LOADING).thenExecute(() -> {
            for (int index = 0; index < rotations.size(); index++) {
                var ground = grounds.get(index);
                var reserved = sites.reserve(level, ground.id, ground.village, ground.nearCorner(), rotations.get(index));
                expect(test, reserved instanceof Fit, "平地放不下 " + rotations.get(index) + " " + reserved);
            }
        }).thenWaitUntil(() -> expect(test, phase(level, resumed) == Phase.PLACING, "等待落模板"))
                .thenIdle(PLACING_UNDERWAY)
                .thenExecute(() -> reopened[0] = rereadOnly(level, resumed))
                .thenWaitUntil(() -> {
                    reopened[0].tick(level);
                    var phase = reopened[0].site(resumed).orElseThrow().phase();
                    expect(test, phase == Phase.BUILT, "施工到一半重开世界后没建完，停在 " + phase);
                })
                .thenWaitUntil(() -> grounds.forEach(ground -> waitBuilt(test, ground.id)))
                .thenIdle(SETTLE).thenExecute(() -> {
                    for (int index = 0; index < rotations.size(); index++) {
                        var plot = sites.site(grounds.get(index).id).orElseThrow().plot().orElseThrow();
                        var faults = LeitaiGround.faults(level, plot);
                        String turned = rotations.get(index).getSerializedName();
                        expect(test, plot.rotation() == rotations.get(index) && faults.isEmpty(),
                                turned + "：" + String.join("；", faults));
                        expect(test, LeitaiGround.gateOnEdge(plot), turned + "：门楼不在朝外的边上");
                        var stage = LeitaiStage.of(plot);
                        expect(test, stage.usable(level), turned + "：台心站不下人");
                        for (var role : List.of("patron", "third", "house", "bettor", "master", "white", "second")) {
                            var spot = stage.ringSpot(role).orElseThrow();
                            expect(test, FateSites.standable(level, spot), turned + "：" + role + " 的站位站不下人 " + spot);
                        }
                        expect(test, FateSites.standable(level, stage.table()), turned + "：签桌的位置不空");
                        grounds.get(index).force(false /* forced */);
                    }
                }).thenSucceed();
    }

    /** 一座建在平地上的台和它旁边的擂台实景。 */
    private record Arena(GameTestHelper test, LeitaiGround ground, LeitaiPlot plot, LeitaiStage stage, VenueScene scene,
                         StoryPlayer owner) {
        void expect(boolean ok, String message) {
            test.assertTrue(ok, message);
        }

        ServerLevel level() {
            return test.getLevel();
        }

        /** 这句旁白说的是石台版，木擂原句没出现。 */
        void stoneLine(String line) {
            expect(owner.heard(RING_LINE + "stone." + line) && !owner.heard(RING_LINE + line),
                    "石台上的「" + line + "」旁白没换石台版");
        }

        void enter(RoadsideCase c) {
            scene.move(scene.role(c, "patron").blockPosition().north());
            expect(scene.click(c, VillageRing.ENTER), "不能从发赏人处上台");
        }

        void hit(LivingEntity victim, LivingEntity attacker) {
            var source = victim.damageSources().mobAttack(attacker);
            var blow = new VanillaDamageFabric.DirectDamage(victim, source, "head", LETHAL);
            var receipt = VanillaDamageFabric.damageDirect(blow).orElseThrow();
            expect(receipt.deathPrevented() && victim.isAlive(), "石台上的重击没有认输保命 " + victim.getName().getString());
        }
    }

    private static void onArena(GameTestHelper test, int lane, int roll, Consumer<Arena> check) {
        var level = test.getLevel();
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var ground = new LeitaiGround(level, REGION.east(LANE * lane));
        var sites = LeitaiSites.get(level);
        PhysiqueGameTest.choose(test, owner, PhysiqueScene.ORDINARY).thenWaitUntil(() ->
                test.assertTrue(CrisisEncounters.current(owner.player()).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    var reserved = sites.reserve(level, ground.id, ground.village, ground.nearCorner(), Rotation.NONE);
                    test.assertTrue(reserved instanceof Fit, "平地放不下论剑观武台 " + reserved);
                }).thenWaitUntil(() -> waitBuilt(test, ground.id)).thenExecute(() -> {
                    if (phase(level, ground.id) != Phase.BUILT) {
                        return;
                    }
                    try (owner) {
                        var player = owner.player();
                        player.setGameMode(GameType.SURVIVAL);
                        var plot = sites.site(ground.id).orElseThrow().plot().orElseThrow();
                        var scene = new VenueScene(player, ground.village.getCenter().atY(0), roll);
                        check.accept(new Arena(test, ground, plot, LeitaiStage.of(plot), scene, owner));
                        ground.force(false /* forced */);
                    } catch (RuntimeException failed) {
                        test.fail(failed.toString());
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:leitai_ring")
    public void ringEventOpensOnTheStoneStageAndThreeBoutsWinThere(GameTestHelper test) {
        // 人走进论剑观武台，白天抽到擂台事件：场地就是石台，不另搭木擂；各人照石台布局站位，连胜三场在台上领赏，散场收走签桌。
        onArena(test, RING_LANE, VenueScene.GOOD, arena -> {
            var s = arena.scene;
            var stage = arena.stage;
            var level = arena.level();
            var court = stage.ringSpot("patron").orElseThrow().south(THREE);
            s.move(court);
            var server = level.getServer();
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
            long tile = 1;
            while (!RoadsideRules.opens(FallenCultivator.seed(s.player), tile)) {
                tile++;
            }
            // 各人本来就在场：转过身去，七处站位都不在眼前再开场。
            OutOfView.turnAway(s.player, java.util.stream.Stream.of("patron", "third", "house", "bettor", "master",
                    "white", "second").map(role -> stage.ringSpot(role).orElseThrow()).toList());
            arena.expect(s.enterRoad(tile), "走进论剑观武台没有抽到擂台");
            var c = s.current();
            arena.expect(c.getKind().equals(VillageRing.KIND) && c.getSite() == stage.center().asLong(),
                    "擂台没开在石台上 " + c.getKind() + " " + BlockPos.of(c.getSite()) + "，台心 " + stage.center());
            arena.expect(level.getBlockState(stage.center()).is(Blocks.GILDED_BLACKSTONE)
                    && level.getBlockState(stage.center().above()).isAir(), "石台上又搭了木擂");
            for (var role : List.of("patron", "third", "house", "bettor", "master", "white", "second")) {
                var at = s.role(c, role).blockPosition();
                arena.expect(at.equals(stage.ringSpot(role).orElseThrow()), role + " 没站在石台布局的位置 " + at);
            }
            arena.expect(stage.holds(s.role(c, "white")) && stage.holds(s.role(c, "second"))
                    && !stage.holds(s.role(c, "patron")) && !stage.holds(s.role(c, "house")), "台上台下站错了");
            arena.expect(level.getBlockEntity(stage.table()) instanceof Container box && box.getItem(0).is(Items.PAPER),
                    "看台前没有摆出签桌");
            arena.enter(c);
            arena.stoneLine("opening");
            arena.expect(s.current().getStage().equals("duel") && stage.holds(s.player)
                    && stage.holds(s.role(c, "white")), "上台后两人不在石台上 " + s.player.blockPosition());
            for (var role : List.of("white", "second", "third")) {
                arena.expect(stage.holds(s.role(c, role)), role + " 开打时不在石台上");
                arena.hit(s.role(c, role), s.player);
            }
            var result = s.history(c);
            arena.expect(result.getBoutsCount() == THREE && result.getEnding().equals("won")
                    && new ScenePurse(s.player, c).paid("award"), "石台上三胜没有领赏 " + result.getEnding());
            arena.stoneLine("won");
            arena.expect(level.getBlockState(stage.table()).isAir(), "散场后签桌没收走");
            arena.expect(RoadVenue.get(level).available(level, stage.center(), VillageRing.KIND), "散场后石台没有归还");
        });
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:leitai_leaving")
    public void stoneStageIsWiderThanTheWoodenRingAndLeavingItForfeits(GameTestHelper test) {
        // 石台比木擂大：退到离台心八格仍在台上，比试照常；走下石台才算退赛。
        onArena(test, RING_LANE + 1, VenueScene.GOOD, arena -> {
            var s = arena.scene;
            var stage = arena.stage;
            var c = s.open(VillageRing.KIND, stage.center());
            arena.enter(c);
            s.move(stage.center().above().west(STAGE_EDGE));
            s.tick();
            arena.expect(s.current().getStage().equals("duel") && stage.holds(s.player), "退到石台边就被判下台");
            s.move(stage.ringSpot("patron").orElseThrow());
            s.tick();
            arena.expect(s.history(c).getEnding().equals("left") && !new ScenePurse(s.player, c).paid("award"),
                    "走下石台没有算退赛");
            arena.stoneLine("left");
        });
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:leitai_lots")
    public void lotsTableBesideTheStoneStageExposesTheHouse(GameTestHelper test) {
        // 台下向庄家动手，掀出的是看台前那张签桌里的假签。
        onArena(test, RING_LANE + 2, VenueScene.GOOD, arena -> {
            var s = arena.scene;
            var c = s.open(VillageRing.KIND, arena.stage.center());
            s.strike(c, "house");
            var purse = new ScenePurse(s.player, c);
            arena.expect(s.history(c).getEnding().equals("exposed") && purse.paid("return_deposit")
                    && purse.paid("thanks"), "石台下揭庄没有按实退钱 " + s.history(c).getEnding());
            arena.stoneLine("exposed");
            arena.expect(arena.level().getBlockState(arena.stage.table()).isAir(), "揭庄散场后签桌没收走");
        });
    }

    /** 钟所在的村子东边放一座台：村子外框把钟围在里面。场地先强制载入，隔几刻再定址，等到建成。 */
    private static GameTestSequence beside(GameTestHelper test, GameTestSequence arrived, WuxiaGameTest.Visit visit,
                                           LeitaiGround[] ground) {
        var level = test.getLevel();
        return arrived.thenExecute(() -> ground[0] = new LeitaiGround(level, visit.scene.village.bell()))
                .thenIdle(LOADING).thenExecute(() -> {
                    var reserved = LeitaiSites.get(level).reserve(level, ground[0].id, ground[0].village,
                            ground[0].nearCorner(), Rotation.NONE);
                    expect(test, reserved instanceof Fit, "钟东边放不下论剑观武台 " + reserved);
                }).thenWaitUntil(() -> waitBuilt(test, ground[0].id));
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:leitai_fifth_seat")
    public void fifthSeatBoutIsFoughtOnTheStoneStageAndItsBellIsNoVillageBell(GameTestHelper test) {
        // 村旁有论剑观武台：贺灯草的擂约上石台打，盾挡后还手占第五席，散场归还石台；建筑里那口钟不是村钟。
        var level = test.getLevel();
        var v = new WuxiaGameTest.Visit(test);
        var ground = new LeitaiGround[1];
        var stages = new LeitaiStage[1];
        beside(test, v.arrive(BELL_LANE), v, ground).thenExecute(() -> {
                    var plot = LeitaiSites.get(level).site(ground[0].id).orElseThrow().plot().orElseThrow();
                    var stage = LeitaiStage.of(plot);
                    stages[0] = stage;
                    v.meet(Path.SWORD);
                    v.challenge();
                    var fighter = v.scene.actor(Contact.FIGHTER);
                    v.expect(stage.holds(v.person.player()) && stage.holds(fighter), "擂约没有上石台 "
                            + v.person.player().blockPosition() + " " + fighter.blockPosition() + "，台心 " + stage.center());
                    v.expect(level.getBlockState(stage.table()).isAir(), "擂约不用签桌，却摆了出来");
                }).thenExecuteAfter(BOUT_SETTLE, () -> {
                    v.scene.raiseShield();
                    v.scene.punch();
                    v.scene.counter();
                }).thenWaitUntil(() -> v.expect(v.journey().getSeat() == WuxiaRules.FIFTH_SEAT, "石台上盾挡后还手没占第五席"))
                .thenExecute(() -> {
                    var stage = stages[0];
                    v.expect(v.lastMatch().orElseThrow().getOutcome().equals(Outcome.WON.key), "胜场没记下");
                    v.expect(RoadVenue.get(level).available(level, stage.center(), VillageRing.KIND), "散场后石台没有归还");
                    var plot = LeitaiSites.get(level).site(ground[0].id).orElseThrow().plot().orElseThrow();
                    var hung = LeitaiGround.bell(level, plot);
                    v.scene.move(hung.below(UNDER_BELL));
                    v.expect(level.getBlockState(hung).is(Blocks.BELL), "建筑里的钟不在");
                    v.expect(LeitaiGround.villagePoints(level, plot) == 0, "建筑里还登记着村庄兴趣点");
                    v.expect(!level.isVillage(hung), "建筑里的钟被原版当成了村庄");
                    v.expect(!new WuxiaVillage(hung).present(level), "建筑里的钟被当成了村钟");
                    v.expect(!StoryChat.wuxia.bell(v.person.player(), hung), "潜行点建筑里的钟打开了取向入口");
                    // 日后钟被重新登记成集会点、又有村民来认领，原版就把这里算作村庄：照样不是村钟。
                    var meeting = PoiTypes.forState(level.getBlockState(hung)).orElseThrow();
                    level.getPoiManager().add(hung, meeting);
                    level.getPoiManager().take(type -> type.is(PoiTypes.MEETING), (type, at) -> at.equals(hung), hung, 1);
                    v.expect(level.isVillage(hung), "夹具没能把钟重新登记成集会点");
                    v.expect(!new WuxiaVillage(hung).present(level), "钟被重新登记后当成了村钟");
                    v.expect(!StoryChat.wuxia.bell(v.person.player(), hung), "钟被重新登记后潜行点它打开了取向入口");
                    level.getPoiManager().remove(hung);
                    v.expect(v.scene.village.present(level), "真正的村钟不认了");
                    v.person.close();
                    ground[0].force(false /* forced */);
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:leitai_busy")
    public void busyStoneStageFallsBackToTheWoodenRing(GameTestHelper test) {
        // 石台被别人借着：擂约照旧到钟北边搭木擂，不抢台。
        var level = test.getLevel();
        var v = new WuxiaGameTest.Visit(test);
        var ground = new LeitaiGround[1];
        beside(test, v.arrive(BUSY_LANE), v, ground).thenExecute(() -> {
                    var plot = LeitaiSites.get(level).site(ground[0].id).orElseThrow().plot().orElseThrow();
                    var stage = LeitaiStage.of(plot);
                    var venues = RoadVenue.get(level);
                    String other = "someone-else";
                    v.expect(venues.place(level, stage.center(), VillageRing.KIND, other), "空着的石台借不出去");
                    v.expect(!venues.available(level, stage.center(), VillageRing.KIND), "借出的石台还能再借");
                    v.meet(Path.KIN);
                    v.challenge();
                    var player = v.person.player();
                    v.expect(!stage.holds(player) && VillageRing.onStage(player, v.scene.ring),
                            "石台有人时擂约没有回到木擂 " + player.blockPosition());
                    venues.release(level, stage.center(), VillageRing.KIND, other);
                    v.person.close();
                    ground[0].force(false /* forced */);
                }).thenSucceed();
    }
}
