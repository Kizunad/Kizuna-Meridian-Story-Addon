package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Dynamic;
import dev.kizuna.meridian.story.fabric.FreshGround.Ground;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.phys.Vec3;

/**
 * 剧情建筑只落在没生成过的地上（{@link FreshGround}）。测试场地本身是生成过的区块，「没生成过的远处」取几万格外，
 * 每个用例一条道，互不相碰。
 */
public final class FreshGroundTest {
    /** 别的用例都不碰的一片区块（区块坐标）和它的边长。 */
    private static final int PEEK_FAR = 90_000;
    private static final int PEEK_SIDE = 6;
    private static final int TIMEOUT = 2400;
    private static final int FAR = 40000;
    private static final int LANE = 3000;
    private static final int HALF = 24;
    private static final int HOUSES = 3;
    private static final int HOUSE_STEP = 32;
    private static final int HOUSE_SIZE = 5;
    private static final int USED_CHUNKS = 4;
    private static final int SETTLE = 60;
    private static final int CART_TRIES = 12;

    private static BlockPos far(GameTestHelper test, int lane) {
        return test.absolutePos(BlockPos.ZERO).offset(FAR + lane * LANE, 0, FAR);
    }

    private static BoundingBox square(BlockPos center) {
        return new BoundingBox(center.getX() - HALF, 0, center.getZ() - HALF, center.getX() + HALF, 0,
                center.getZ() + HALF);
    }

    /** 方块地的选址活：量地就是收下候选点；每块候选第一次预查时，记下它那些区块当时是不是新地。 */
    private static FreshGround.Scout<BlockPos> scout(ServerLevel level, BlockPos center, int near, int far,
                                                     Map<BlockPos, List<Ground>> before) {
        var fresh = FreshGround.get(level);
        return new FreshGround.Scout<>(new FreshGround.Rings(center, near, far, 8), center.asLong(), candidate -> {
            var box = square(candidate);
            before.computeIfAbsent(candidate, ignored -> FreshGround.chunks(box, FreshGround.MARGIN).stream()
                    .map(chunk -> fresh.ground(level, chunk.x(), chunk.z())).toList());
            return box;
        }, Optional::of, candidate -> 0, 1);
    }

    private static int surface(ServerLevel level, BlockPos at) {
        level.getChunkAt(at);
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at.getX(), at.getZ());
    }

    /** 在已生成的地上搭几座「玩家的房子」（木板方墩），返回房子的格子。 */
    private static List<BlockPos> houses(ServerLevel level, BlockPos center) {
        var cells = new ArrayList<BlockPos>();
        for (int i = -HOUSES / 2; i <= HOUSES / 2; i++) {
            for (int j = -HOUSES / 2; j <= HOUSES / 2; j++) {
                var corner = center.offset(i * HOUSE_STEP, 0, j * HOUSE_STEP);
                int y = surface(level, corner);
                for (var pos : BlockPos.betweenClosed(corner.atY(y), corner.offset(HOUSE_SIZE, 0, HOUSE_SIZE).atY(y + 3))) {
                    level.setBlockAndUpdate(pos, Blocks.OAK_PLANKS.defaultBlockState());
                    cells.add(pos.immutable());
                }
            }
        }
        return cells;
    }

    private static void loadAround(ServerLevel level, BlockPos center, int radius) {
        var chunk = ChunkPos.containing(center);
        for (int x = chunk.x() - radius; x <= chunk.x() + radius; x++) {
            for (int z = chunk.z() - radius; z <= chunk.z() + radius; z++) {
                level.getChunk(x, z);
            }
        }
    }

    /** ① 已生成区块里有玩家的房子：选址绝不选到那片地，房子一格不动。 */
    @GameTest(maxTicks = TIMEOUT)
    public void playerHousesAreNeverChosen(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var center = far(test, 1);
        loadAround(level, center, USED_CHUNKS);
        var house = houses(level, center);
        var fresh = FreshGround.get(level);
        var used = new HashSet<ChunkPos>();
        for (var pos : house) {
            used.add(ChunkPos.containing(pos));
        }
        used.forEach(chunk -> test.assertTrue(fresh.ground(level, chunk.x(), chunk.z()) == Ground.USED,
                "盖了房子的区块没判成用过 " + chunk));
        var before = new HashMap<BlockPos, List<Ground>>();
        var scout = scout(level, center, 0, 48, before);
        var found = new BlockPos[1];
        test.startSequence().thenWaitUntil(() -> {
            scout.step(level).ifPresent(at -> found[0] = at);
            test.assertTrue(found[0] != null, "还没选定");
        }).thenExecute(() -> {
            test.assertTrue(before.values().stream().anyMatch(list -> list.contains(Ground.USED)),
                    "候选一块都没碰到用过的地，没测到避让");
            test.assertTrue(!before.get(found[0]).contains(Ground.USED), "选中的地里有用过的区块");
            for (var chunk : FreshGround.chunks(square(found[0]), FreshGround.MARGIN)) {
                test.assertTrue(!used.contains(chunk), "选中的地压到了玩家房子所在的区块 " + chunk);
            }
            house.forEach(pos -> test.assertTrue(level.getBlockState(pos).is(Blocks.OAK_PLANKS),
                    "玩家的房子被动了 " + pos.toShortString()));
        }).thenSucceed();
    }

    /** ② 选中那块地，占地连外扩边的每块区块在量地前都不存在；量过以后记成剧情生成、还算新地。 */
    @GameTest(maxTicks = TIMEOUT)
    public void chosenChunksDidNotExistBeforeSurvey(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var center = far(test, 2);
        var before = new HashMap<BlockPos, List<Ground>>();
        var scout = scout(level, center, 0, 32, before);
        var found = new BlockPos[1];
        test.startSequence().thenWaitUntil(() -> {
            scout.step(level).ifPresent(at -> found[0] = at);
            test.assertTrue(found[0] != null, "还没选定");
        }).thenExecute(() -> {
            test.assertTrue(before.get(found[0]).stream().allMatch(ground -> ground == Ground.FRESH),
                    "选中的地量地前就有区块存在：" + before.get(found[0]));
            var fresh = FreshGround.get(level);
            for (var chunk : FreshGround.chunks(square(found[0]), FreshGround.MARGIN)) {
                test.assertTrue(fresh.storyGenerated(chunk), "量地生成的区块没记成剧情生成 " + chunk);
                test.assertTrue(fresh.ground(level, chunk.x(), chunk.z()) != Ground.USED, "量过的地反倒算用过 " + chunk);
            }
        }).thenSucceed();
    }

    /** ③ 两个点位同一圈同时选址：后选定的不压先选定的（各加外扩边）。 */
    @GameTest(maxTicks = TIMEOUT)
    public void twoSitesChoosingTogetherDoNotOverlap(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var center = far(test, 3);
        var fresh = FreshGround.get(level);
        var first = scout(level, center, 0, 24, new HashMap<>());
        var second = scout(level, center, 0, 24, new HashMap<>());
        var found = new BlockPos[2];
        test.startSequence().thenWaitUntil(() -> {
            if (found[0] == null) {
                first.step(level).ifPresent(at -> {
                    found[0] = at;
                    fresh.reserve("test_overlap/a", square(at));
                });
            }
            if (found[1] == null) {
                second.step(level).ifPresent(at -> {
                    found[1] = at;
                    fresh.reserve("test_overlap/b", square(at));
                });
            }
            test.assertTrue(found[0] != null && found[1] != null, "两处还没都选定");
        }).thenExecute(() -> {
            var grown = square(found[0]).inflatedBy(FreshGround.MARGIN, 0, FreshGround.MARGIN);
            test.assertTrue(!grown.intersects(square(found[1])), "两处选址重叠：" + found[0].toShortString() + " "
                    + found[1].toShortString());
            fresh.forgetForTest("test_overlap/");
        }).thenSucceed();
    }

    /** 宽限只给已经占下、还没建成的原处：没占下的、别处占的、待得更久的、占下前就生成过的，都不算新地。 */
    @GameTest(maxTicks = TIMEOUT)
    public void shortVisitsAreForgivenOnlyOnReservedGround(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var fresh = FreshGround.get(level);
        var box = square(far(test, 21));
        long allowed = GroundSettings.current().visitTicks();
        var chunks = FreshGround.chunks(box, FreshGround.MARGIN);
        // 取东北角那块：下面把地往东挪一格再查，挪后的外扩边一定还压着它；取西南角的话，
        // 场地落点让 (中心 x - 32) 除 16 余 15 时，挪一格就把那一列让出去了，「另找的地方」反倒成了新地。
        var visited = chunks.getLast();
        fresh.surveying(level, box);
        level.getChunk(visited.x(), visited.z()).setInhabitedTime(allowed);
        test.assertTrue(unfit(level, box, "test_visit/a"), "没占下的地，有人去过还算新地");
        fresh.reserve("test_visit/a", box);
        test.assertTrue(!unfit(level, box, "test_visit/a"), "占下的原处待过 " + allowed + " 刻就不算新地了");
        test.assertTrue(unfit(level, box.moved(1, 0, 0), "test_visit/a"), "另找的地方也给了宽限");
        fresh.begin("test_visit/a", box);
        test.assertTrue(!unfit(level, box, "test_visit/a"), "登记成施工中、等着落第一块时，宽限没了");
        level.getChunk(visited.x(), visited.z()).setInhabitedTime(allowed + 1);
        test.assertTrue(unfit(level, box, "test_visit/a"), "待过的时间超过宽限还算新地");
        var old = square(far(test, 22));
        var first = FreshGround.chunks(old, FreshGround.MARGIN).getFirst();
        level.getChunk(first.x(), first.z());
        fresh.reserve("test_visit/b", old);
        test.assertTrue(unfit(level, old, "test_visit/b"), "占下之前就生成过的区块算成了新地");
        fresh.forgetForTest("test_visit/");
        test.succeed();
    }

    private static boolean unfit(ServerLevel level, BoundingBox box, String claim) {
        var check = new FreshGround.Check(box, claim);
        check.step(level, null);
        return check.unfit().isPresent();
    }

    /** 只读口 StoryClaims（道路附属拿它避让剧情占地）：定址、开工、建成三种进度都照实读出，包围盒原样。 */
    @GameTest(maxTicks = TIMEOUT)
    public void storyClaimsReadEveryState(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var fresh = FreshGround.get(level);
        // 不碰地，只在登记里写三处又当场清掉；放在没人用的第 20 道，不挡别的用例选址。
        var base = far(test, 20);
        var boxes = new BoundingBox[] {square(base), square(base.east(64)), square(base.east(128))};
        test.startSequence().thenExecute(() -> {
            fresh.reserve("test_claims/a", boxes[0]);
            fresh.begin("test_claims/b", boxes[1]);
            fresh.built("test_claims/c", boxes[2]);
            var seen = dev.kizuna.meridian.story.api.StoryClaims.of(level).stream()
                    .filter(claim -> claim.key().startsWith("test_claims/")).toList();
            fresh.forgetForTest("test_claims/");
            var states = dev.kizuna.meridian.story.api.StoryClaims.State.values();
            test.assertTrue(seen.size() == 3, "读出的登记不是三处：" + seen);
            for (int i = 0; i < 3; i++) {
                var claim = seen.get(i);
                test.assertTrue(claim.key().equals("test_claims/" + (char) ('a' + i)) && claim.state() == states[i]
                        && claim.box().equals(boxes[i]), "第 " + i + " 处读得不对：" + claim);
            }
            test.assertTrue(dev.kizuna.meridian.story.api.StoryClaims.of(level).stream()
                    .noneMatch(claim -> claim.key().startsWith("test_claims/")), "清掉以后还读得到");
        }).thenSucceed();
    }

    /**
     * ④ 村子（原版结构；Wild-Houses 的屋子同样是注册结构，走同一条结构引用检查）不被顶。超平坦测试世界不出村，
     * 这里照原版生成流程造一座平原村的结构起点，起点和引用登记进区块（区块记成剧情生成，算新地），再在村心选址：
     * 选中的地连外扩边碰不到村子的任何部件。
     */
    @GameTest(maxTicks = TIMEOUT)
    public void villagesAreNotTopped(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var center = far(test, 4);
        var startChunk = ChunkPos.containing(center);
        var holder = level.registryAccess().lookupOrThrow(Registries.STRUCTURE)
                .getOrThrow(net.minecraft.world.level.levelgen.structure.BuiltinStructures.VILLAGE_PLAINS);
        var generator = level.getChunkSource().getGenerator();
        var start = holder.value().generate(holder, level.dimension(), level.registryAccess(), generator,
                generator.getBiomeSource(), level.getChunkSource().randomState(), level.getStructureManager(),
                level.getSeed(), startChunk, 0, level, biome -> true);
        test.assertTrue(start.isValid(), "平原村起点没造出来");
        var pieces = start.getPieces().stream().map(StructurePiece::getBoundingBox).toList();
        var village = start.getBoundingBox();
        var fresh = FreshGround.get(level);
        fresh.markStoryForTest(village.inflatedBy(96, 0, 96));
        level.getChunk(startChunk.x(), startChunk.z()).setStartForStructure(holder.value(), start);
        for (var chunk : FreshGround.chunks(village, 0)) {
            level.getChunk(chunk.x(), chunk.z()).addReferenceForStructure(holder.value(), startChunk.pack());
        }
        var before = new HashMap<BlockPos, List<Ground>>();
        var scout = scout(level, village.getCenter(), 0, 32, before);
        var found = new BlockPos[1];
        test.startSequence().thenWaitUntil(() -> {
            scout.step(level).ifPresent(at -> found[0] = at);
            test.assertTrue(found[0] != null, "还没选定");
        }).thenWaitUntil(() -> test.assertTrue(
                FreshGround.structuresNow(level, square(village.getCenter())) != null, "村心的结构引用还没备好")
        ).thenExecute(() -> {
            var grown = square(found[0]).inflatedBy(FreshGround.MARGIN, 0, FreshGround.MARGIN);
            for (var piece : pieces) {
                test.assertTrue(!grown.intersects(piece.minX(), piece.minZ(), piece.maxX(), piece.maxZ()),
                        "选中的地压到村子部件 " + piece);
            }
            test.assertTrue(before.keySet().stream().anyMatch(candidate -> square(candidate)
                    .inflatedBy(FreshGround.MARGIN, 0, FreshGround.MARGIN).intersects(village.minX(), village.minZ(),
                            village.maxX(), village.maxZ())), "候选一块都没碰到村子，没测到避让");
            test.assertTrue(FreshGround.structuresNow(level, square(village.getCenter())).isPresent(),
                    "村心那块地的结构检查没认出村子");
        }).thenSucceed();
    }

    /**
     * 主线程看区块绝不等：没生成过的一片头一回申请当刻必须全给空（原版的取法会停在当刻把它们生成出来，
     * 新世界头一回进人就是这样卡几十秒），接着每刻再问，后台备好了才给。
     */
    @GameTest(maxTicks = 2400)
    public void peekingNeverWaitsForGeneration(GameTestHelper test) {
        var level = test.getLevel();
        var corner = new ChunkPos(PEEK_FAR, PEEK_FAR);
        for (int dx = 0; dx < PEEK_SIDE; dx++) {
            for (int dz = 0; dz < PEEK_SIDE; dz++) {
                test.assertTrue(ChunkPeek.at(level, corner.x() + dx, corner.z() + dz, ChunkStatus.EMPTY) == null, "这块早就在内存里，测不出来");
                test.assertTrue(ChunkPeek.request(level, corner.x() + dx, corner.z() + dz, ChunkStatus.STRUCTURE_STARTS) == null,
                        "没生成过的区块当刻就给出来了：在主线程上等了");
            }
        }
        test.succeedWhen(() -> {
            int ready = 0;
            for (int dx = 0; dx < PEEK_SIDE; dx++) {
                for (int dz = 0; dz < PEEK_SIDE; dz++) {
                    if (ChunkPeek.request(level, corner.x() + dx, corner.z() + dz, ChunkStatus.STRUCTURE_STARTS) != null) {
                        ready++;
                    }
                }
            }
            test.assertTrue(ready == PEEK_SIDE * PEEK_SIDE, "后台备好了 " + ready + " 块");
        });
    }

    private static GraveSite oldGrave(ServerLevel level, BlockPos northWest, boolean complete, Optional<Boolean> started,
                                      String key) {
        var tag = new CompoundTag();
        tag.put("north_west", BlockPos.CODEC.encodeStart(NbtOps.INSTANCE, northWest).getOrThrow());
        tag.putBoolean("complete", complete);
        tag.putInt("template_version", 2);
        started.ifPresent(value -> tag.putBoolean("started", value));
        var site = GraveSite.TYPE.codec().parse(new Dynamic<>(NbtOps.INSTANCE, tag)).getOrThrow();
        site.rekey(key);
        return site;
    }

    /** ⑤-1 老档已建成的冢：不动，照旧报冢址；迁移时登记成已建成。 */
    @GameTest(maxTicks = TIMEOUT)
    public void oldSaveBuiltGraveStays(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var corner = far(test, 5);
        var site = oldGrave(level, corner, true, Optional.empty(), "test_old_built");
        var states = new ArrayList<FreshGround.State>();
        site.footprints((key, box, state) -> states.add(state));
        site.advance(level, new GraveSite.Ring(corner, 0, 32));
        test.assertTrue(site.base().equals(Optional.of(corner)) && site.anchor().isPresent(), "已建成的冢被挪了");
        test.assertTrue(states.equals(List.of(FreshGround.State.BUILT)), "迁移没登记成已建成：" + states);
        test.succeed();
    }

    /** ⑤-2 老档已定址、已动工的冢（老代码定址下一刻就动工，存档里没有 started）：在原处建完，不重选。 */
    @GameTest(maxTicks = TIMEOUT)
    public void oldSaveStartedGraveFinishesInPlace(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var center = far(test, 6);
        loadAround(level, center, 3);
        int y = surface(level, center);
        var corner = new BlockPos(center.getX() - GraveSite.WIDTH / 2, y, center.getZ() - GraveSite.DEPTH / 2);
        var site = oldGrave(level, corner, false, Optional.empty(), "test_old_started");
        var ring = new GraveSite.Ring(center, 0, 32);
        test.startSequence().thenWaitUntil(() -> {
            site.advance(level, ring);
            test.assertTrue(site.anchor().isPresent(), "老档动了工的冢还没建完");
        }).thenExecute(() -> test.assertTrue(site.base().equals(Optional.of(corner)), "已动工的冢被挪到 "
                + site.base().map(BlockPos::toShortString).orElse("?"))).thenSucceed();
    }

    /** ⑤-3 已定址、还没动土，地已经不是新地（生成过、有人盖了房）：作废，往外在新地上重选，原处的房子不动。 */
    @GameTest(maxTicks = TIMEOUT)
    public void reservedGraveOnUsedGroundIsResited(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var center = far(test, 7);
        loadAround(level, center, USED_CHUNKS);
        var house = houses(level, center);
        int y = surface(level, center);
        var corner = new BlockPos(center.getX() - GraveSite.WIDTH / 2, y, center.getZ() - GraveSite.DEPTH / 2);
        var site = oldGrave(level, corner, false, Optional.of(false), "test_old_reserved");
        var ring = new GraveSite.Ring(center, 0, 32);
        test.startSequence().thenWaitUntil(() -> {
            site.advance(level, ring);
            test.assertTrue(site.anchor().isPresent(), "重选的冢还没建完");
        }).thenExecute(() -> {
            var origin = site.base().orElseThrow();
            test.assertTrue(!origin.equals(corner), "没动土又不是新地的冢址没有重选");
            var fresh = FreshGround.get(level);
            for (var chunk : FreshGround.chunks(GraveSite.footprint(origin), 0)) {
                test.assertTrue(fresh.storyGenerated(chunk), "重选的冢址不在新地上 " + chunk);
            }
            house.forEach(pos -> test.assertTrue(level.getBlockState(pos).is(Blocks.OAK_PLANKS),
                    "原处玩家的房子被动了 " + pos.toShortString()));
            fresh.forgetForTest("test_old_reserved");
        }).thenSucceed();
    }

    /** 开局候选圈（192 格）连占地盖得到的区块半径。 */
    private static final int RING_CHUNKS = 15;

    /** 四周已生成好、在内存里的区块数。 */
    private static long fullAround(ServerLevel level, BlockPos center, int radius) {
        return ChunkPos.rangeClosed(ChunkPos.containing(center), radius)
                .filter(chunk -> Paving.loaded(level, chunk.x(), chunk.z())).count();
    }

    /**
     * 新世界选守冢人出身：开局在玩家进来之前挑好候选，当场不生成区块；玩家随即进来（单机就是这样）、站在出生点选出身，
     * 照样在近处定址，冢址不被「走近作废」，在原处建成，占的区块都是开局认定的新地，出生点边上已有的房子不动。
     */
    @GameTest(maxTicks = TIMEOUT)
    public void graveKeeperOpeningKeepsTheOpeningGrave(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var spawn = far(test, 8);
        loadAround(level, spawn, 2);
        var house = houses(level, spawn);
        var site = new GraveSite("test_opening");
        var ring = new GraveSite.Ring(spawn.atY(surface(level, spawn)), 64, 192);
        long before = fullAround(level, spawn, RING_CHUNKS);
        site.open(level, ring);
        test.assertTrue(fullAround(level, spawn, RING_CHUNKS) == before, "开服那一下就取了区块");
        test.assertTrue(site.opening() && site.base().isEmpty(), "开局定址没有分刻做");
        var opened = new BlockPos[1];
        // 只放一个人站在出生点（不选出身：选了守冢人会去推正式那一座冢）；这里推的是本用例自己的冢。
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var player = owner.player();
        var feet = Vec3.atBottomCenterOf(spawn.atY(surface(level, spawn) + 4));
        player.teleportTo(level, feet.x, feet.y, feet.z, java.util.Set.of(), 0, 0, false);
        test.startSequence().thenWaitUntil(() -> {
            // 定址没完时守冢人的逐刻推进不许另起选址。
            site.advance(level, ring);
            site.stepOpening(level);
            test.assertTrue(!site.opening(), "开局定址还没做完");
        }).thenExecute(() -> {
            opened[0] = site.base().orElseThrow(() -> new IllegalStateException("开局没定下冢址"));
            test.assertTrue(opened[0].closerThan(spawn.atY(opened[0].getY()), 260), "开局冢址不在近圈里 " + opened[0]);
        }).thenExecuteAfter(SETTLE, () -> {
            var fresh = FreshGround.get(level);
            test.assertTrue(!fresh.touched(site.key()), "玩家站在出生点就把冢址记成走近过");
        }).thenWaitUntil(() -> {
            site.advance(level, ring);
            test.assertTrue(site.anchor().isPresent(), "冢还没建成");
        }).thenExecute(() -> {
            try (owner) {
                var fresh = FreshGround.get(level);
                test.assertTrue(site.base().equals(Optional.of(opened[0])), "开局的冢址被重选了");
                test.assertTrue(fresh.voided(site.key()) == 0, "开局的冢址作废过");
                for (var chunk : FreshGround.chunks(GraveSite.footprint(opened[0]), 0)) {
                    test.assertTrue(fresh.storyGenerated(chunk), "冢占的区块不是开局认定的新地 " + chunk);
                }
                house.forEach(pos -> test.assertTrue(level.getBlockState(pos).is(Blocks.OAK_PLANKS),
                        "出生点边的房子被动了 " + pos.toShortString()));
                fresh.forgetForTest("test_opening");
            }
        }).thenSucceed();
    }

    /** 二十块里才有一块合适的地方：看过 32 块以后有一块就定，不为凑够十六块越找越远。 */
    @GameTest(maxTicks = TIMEOUT)
    public void rareGoodGroundIsTakenBeforeTheRingDrifts(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var center = far(test, 10);
        var counter = new int[1];
        var scout = new FreshGround.Scout<BlockPos>(new FreshGround.Rings(center, 64, 192, 16), center.asLong(),
                FreshGroundTest::square, candidate -> ++counter[0] % 20 == 0 ? Optional.of(candidate) : Optional.empty(),
                candidate -> 100, 3, 32);
        var found = new BlockPos[1];
        test.startSequence().thenWaitUntil(() -> {
            scout.step(level).ifPresent(pos -> found[0] = pos);
            test.assertTrue(found[0] != null, "还没选定，看了 " + scout.surveyed() + " 块");
        }).thenExecute(() -> {
            test.assertTrue(scout.surveyed() <= 48, "看了 " + scout.surveyed() + " 块才定");
            double away = Math.hypot(found[0].getX() - center.getX(), found[0].getZ() - center.getZ());
            test.assertTrue(away <= 400, "定在 " + away + " 格外");
        }).thenSucceed();
    }

    /** 同一点位连续作废两次以后，选址圈往外推一圈。 */
    @GameTest(maxTicks = TIMEOUT)
    public void repeatedVoidsPushTheRingOutward(GameTestHelper test) {
        var ring = new GraveSite.Ring(BlockPos.ZERO, 64, 192);
        test.assertTrue(ring.rings(0).near() == 64 && ring.rings(1).near() == 64, "作废一次就往外推了");
        test.assertTrue(ring.rings(2).near() > 64 && ring.rings(3).near() > ring.rings(2).near(), "连续作废没往外推");
        test.succeed();
    }

    /**
     * 临时道具（村里木擂、路上镖车、集市摊）不走新地规矩，但只落在空气或可替换的格上：占地里有玩家的一块木板就不摆；
     * 收场只拆自己放的，玩家后来放进去的木板留着。
     */
    @GameTest(maxTicks = TIMEOUT)
    public void temporaryPropsOnlyTakeEmptyCellsAndOnlyRemoveTheirOwn(GameTestHelper test) {
        var level = test.getLevel().getServer().overworld();
        var center = far(test, 9);
        loadAround(level, center, 3);
        var venue = RoadVenue.get(level);
        var ring = center.atY(surface(level, center));
        var plank = Blocks.OAK_PLANKS.defaultBlockState();
        level.setBlockAndUpdate(ring.above(), plank);
        test.assertTrue(!venue.available(level, ring, VillageRing.KIND), "木擂压着玩家的木板还说能摆");
        level.setBlockAndUpdate(ring.above(), Blocks.AIR.defaultBlockState());
        test.assertTrue(venue.available(level, ring, VillageRing.KIND), "空地摆不下木擂");

        // 镖车要一段平直的路面：沿东边找一处空着能摆的，再在那里压一块木板看它让不让。
        BlockPos spot = null;
        for (int step = 0; step < CART_TRIES && spot == null; step++) {
            var probe = center.offset(48 + step * 16, 0, 0);
            // 镖车连路面跨好几块区块，整仓跑时邻块不一定载着：先把四周一圈载上。
            loadAround(level, probe, 1);
            probe = probe.atY(surface(level, probe));
            if (venue.available(level, probe, EscortCart.KIND)) {
                spot = probe;
            }
        }
        test.assertTrue(spot != null, "东边 " + CART_TRIES + " 处都摆不下镖车");
        var cart = spot;
        level.setBlockAndUpdate(cart.above(), plank);
        test.assertTrue(!venue.available(level, cart, EscortCart.KIND), "镖车压着玩家的木板还说能摆");
        level.setBlockAndUpdate(cart.above(), Blocks.AIR.defaultBlockState());
        test.assertTrue(venue.place(level, cart, EscortCart.KIND, "test_cart"), "空地摆不下镖车");
        // 车身模板里空着的一格放一块玩家的木板，收场不该被拆。
        var origin = cart;
        var guest = PropCells.cells(level, net.minecraft.resources.Identifier.fromNamespaceAndPath("meridian_story",
                        EscortCart.KIND)).stream()
                .filter(cell -> cell.state().isAir() && cell.pos().getY() >= 1)
                .map(cell -> origin.offset(cell.pos().subtract(RoadVenue.CART_ANCHOR))).findFirst().orElseThrow();
        level.setBlockAndUpdate(guest, plank);
        venue.release(level, cart, EscortCart.KIND, "test_cart");
        test.assertTrue(level.getBlockState(guest).is(Blocks.OAK_PLANKS), "收镖车拆了玩家的木板");

        var stall = center.offset(-48, 0, 0);
        stall = stall.atY(surface(level, stall));
        level.setBlockAndUpdate(stall.above(), plank);
        test.assertTrue(!MarketStall.fits(level, stall, MarketStall.Variant.NOODLE, Direction.SOUTH),
                "集市摊压着玩家的木板还说能搭");
        test.succeed();
    }
}
