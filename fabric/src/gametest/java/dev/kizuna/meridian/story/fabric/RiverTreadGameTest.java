package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.api.RiverPages;
import dev.kizuna.meridian.story.server.RiverPageRules;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.server.TechniqueService.StaggerKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import static dev.kizuna.meridian.story.fabric.YunxiForms.cast;

/**
 * 踏江残页：凡人捡到就学得会，两页互不前置；圈浪和推浪只在有水的地方起、只沿连着的水面走，腿上劲大走得远；
 * 残页缺哪页给哪页；渡口老人踏水过江，江水只在看的人眼里分开，世界里一格不动。
 */
public final class RiverTreadGameTest {
    private static final String RING = "meridian_story:river_stomp_ring";
    private static final String PUSH = "meridian_story:river_push_wave";
    private static final int TIMEOUT = 200;
    /** 到位刻之后再给浪走完的时间。 */
    private static final int RING_DONE = 15 + 14;
    private static final int PUSH_DONE = 20 + 26;
    private static final double RING_REACH = 4.5;
    private static final double PUSH_REACH = 9;
    /** 水池半宽、池子在玩家身后和身前各伸出几格。 */
    private static final int HALF = 7;
    private static final int BACK = 3;
    private static final int AHEAD = 16;
    /** 各用例的池子错开高度：几个用例同时跑，左右邻格的池子会叠在一起。 */
    private static final int LIFT = 30;
    private static final int STOREY = 8;
    /** 每个区块此刻有几座池子占着。 */
    private static final Map<Long, Integer> HOLDERS = new HashMap<>();

    /** 半空里一座水池：石底，没到膝的一格水；面朝 +Z。关掉时拆掉并放掉区块。 */
    private record Pool(ServerLevel level, BlockPos feet, List<Entity> things) implements AutoCloseable {
        static Pool fill(GameTestHelper test, int storey, boolean wet) {
            var pool = new Pool(test.getLevel(), test.absolutePos(new BlockPos(4, LIFT + storey * STOREY, 1)),
                    new ArrayList<>());
            pool.lay(true, wet);
            return pool;
        }

        private void lay(boolean built, boolean wet) {
            hold(level, feet, built);
            for (int x = -HALF; x <= HALF; x++) {
                for (int z = -BACK; z <= AHEAD; z++) {
                    var at = feet.offset(x, 0, z);
                    boolean rim = Math.abs(x) == HALF || z == -BACK || z == AHEAD;
                    level.setBlockAndUpdate(at.below(), (built ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                    level.setBlockAndUpdate(at, (!built ? Blocks.AIR : rim ? Blocks.STONE
                            : wet ? Blocks.WATER : Blocks.AIR).defaultBlockState());
                }
            }
        }

        /** 几座池子上下叠着、占同样的区块：最后一座拆掉才放手，不然先收场的用例会让别家的船停住不动。 */
        private static void hold(ServerLevel level, BlockPos feet, boolean held) {
            for (int x = (feet.getX() - HALF) >> 4; x <= (feet.getX() + HALF) >> 4; x++) {
                for (int z = (feet.getZ() - BACK) >> 4; z <= (feet.getZ() + AHEAD) >> 4; z++) {
                    int holders = HOLDERS.merge(ChunkPos.pack(x, z), held ? 1 : -1, Integer::sum);
                    if (holders == (held ? 1 : 0)) {
                        level.setChunkForced(x, z, held);
                    }
                }
            }
        }

        /** 横着砌一道坝，把水面断开。 */
        void dam(int z) {
            for (int x = -HALF; x <= HALF; x++) {
                level.setBlockAndUpdate(feet.offset(x, 0, z), Blocks.STONE.defaultBlockState());
            }
        }

        Vec3 at(double side, double ahead) {
            return Vec3.atBottomCenterOf(feet).add(side, 0, ahead);
        }

        void stand(ServerPlayer player, double side, double ahead) {
            var spot = at(side, ahead);
            player.setGameMode(GameType.SURVIVAL);
            player.snapTo(spot.x, spot.y, spot.z, 0, 0);
            // 测试玩家自己不走刻，不走这一下就一直不算在水里，水里起不了手的毛病测不出来。
            player.baseTick();
            player.setOnGround(true);
        }

        Entity boat(GameTestHelper test, double side, double ahead) {
            var boat = EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.EVENT);
            var spot = at(side, ahead);
            boat.setPos(spot.x, spot.y + 0.6, spot.z);
            test.assertTrue(level.addFreshEntity(boat), "小船没放进水里");
            things.add(boat);
            return boat;
        }

        @Override
        public void close() {
            things.forEach(Entity::discard);
            lay(false, false);
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void anyoneLearnsEitherPageAlone(GameTestHelper test) {
        // 刚进世界的凡人直接读第二页就学会推浪；没读过的圈浪没有跟着会。再读第一页，两式齐。
        try (var actor = StoryPlayer.join(test, UUID.randomUUID())) {
            var player = actor.player();
            test.assertTrue(read(player, RiverPageRules.PAGES.getLast()), "凡人读不了推浪页");
            test.assertTrue(known(player).contains(PUSH), "读了推浪页没学会推浪送舟");
            test.assertFalse(known(player).contains(RING), "只读了推浪页却会了顿足生澜");
            test.assertTrue(read(player, RiverPageRules.PAGES.getFirst()), "凡人读不了圈浪页");
            test.assertTrue(known(player).contains(RING), "读了圈浪页没学会顿足生澜");
            test.succeed();
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void ringUnfootsPeopleOnTheWater(GameTestHelper test) {
        // 蹲着的坐进水里，站稳的只踉跄；浪外的人没事；小船晃了一下。没有人因为浪掉血。
        var pool = Pool.fill(test, 0, true);
        var caster = StoryPlayer.join(test, UUID.randomUUID());
        var crouched = StoryPlayer.join(test, UUID.randomUUID());
        var steady = StoryPlayer.join(test, UUID.randomUUID());
        var beyond = StoryPlayer.join(test, UUID.randomUUID());
        pool.stand(caster.player(), 0, 0);
        pool.stand(crouched.player(), 2.5, 0);
        pool.stand(steady.player(), -2.5, 0);
        pool.stand(beyond.player(), 0, 11);
        var boat = pool.boat(test, 0, 3.5);
        double[] start = new double[1];
        var falls = Falls.watch();
        test.startSequence().thenIdle(20)
                .thenExecute(() -> {
                    crouched.player().setShiftKeyDown(true);
                    crouched.player().setPose(net.minecraft.world.entity.Pose.CROUCHING);
                    start[0] = boat.getZ();
                    test.assertTrue(caster.player().isInWater(), "施放的人没算在水里，这条测不到水里起手");
                    learnAndCast(test, caster.player(), RiverPageRules.PAGES.getFirst(), RING);
                })
                .thenExecuteAfter(RING_DONE, () -> {
                    try (pool; caster; crouched; steady; beyond; falls) {
                        test.assertTrue(falls.saw(crouched.player(), StaggerKind.DOWN), "蹲着的人没坐进水里");
                        test.assertTrue(falls.saw(steady.player(), StaggerKind.HIT), "站稳的人没晃");
                        test.assertFalse(falls.saw(steady.player(), StaggerKind.DOWN), "站稳的人也倒了");
                        test.assertFalse(falls.any(beyond.player()), "浪外的人也晃了");
                        test.assertFalse(falls.any(caster.player()), "自己被自己的浪晃了");
                        test.assertTrue(boat.getZ() > start[0] + 0.05, "小船没晃 " + (boat.getZ() - start[0]));
                        test.assertTrue(crouched.player().getHealth() == crouched.player().getMaxHealth()
                                && steady.player().getHealth() == steady.player().getMaxHealth(), "浪伤了人");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void dryGroundRaisesNoWave(GameTestHelper test) {
        // 负对照：同样的站位，池子里没有水。式照常收下、照常打完，谁也不晃。
        var pool = Pool.fill(test, 1, false);
        var caster = StoryPlayer.join(test, UUID.randomUUID());
        var crouched = StoryPlayer.join(test, UUID.randomUUID());
        pool.stand(caster.player(), 0, 0);
        pool.stand(crouched.player(), 2.5, 0);
        var falls = Falls.watch();
        test.startSequence().thenIdle(20)
                .thenExecute(() -> {
                    crouched.player().setShiftKeyDown(true);
                    crouched.player().setPose(net.minecraft.world.entity.Pose.CROUCHING);
                    learnAndCast(test, caster.player(), RiverPageRules.PAGES.getFirst(), RING);
                })
                .thenExecuteAfter(RING_DONE, () -> {
                    try (pool; caster; crouched; falls) {
                        test.assertFalse(falls.any(crouched.player()), "没有水也起了浪");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void pushCarriesTheBoatAndThrowsTheNear(GameTestHelper test) {
        // 一道浪往前：近处的人倒，远处的人不倒但被推远，船顺浪走；旁边和身后的不受影响。
        var pool = Pool.fill(test, 2, true);
        var caster = StoryPlayer.join(test, UUID.randomUUID());
        var near = StoryPlayer.join(test, UUID.randomUUID());
        var far = StoryPlayer.join(test, UUID.randomUUID());
        var aside = StoryPlayer.join(test, UUID.randomUUID());
        pool.stand(caster.player(), 0, 0);
        // 蹬得到的只有两米六以内，近处这位站在外面：倒了一定是浪掀的。
        pool.stand(near.player(), 0.8, 2.9);
        // 站在浪道里、船的航道外：船撞上人就停，挡在正前面的话船走不远。
        pool.stand(far.player(), -1.4, 6);
        pool.stand(aside.player(), 5, 3);
        var boat = pool.boat(test, 0, 4.5);
        var spare = pool.boat(test, -5, 3);
        double[] start = new double[2];
        var falls = Falls.watch();
        test.startSequence().thenIdle(20)
                .thenExecute(() -> {
                    start[0] = boat.getZ();
                    start[1] = spare.getZ();
                    test.assertTrue(caster.player().isInWater(), "施放的人没算在水里，这条测不到水里起手");
                    learnAndCast(test, caster.player(), RiverPageRules.PAGES.getLast(), PUSH);
                })
                .thenExecuteAfter(PUSH_DONE, () -> {
                    try (pool; caster; near; far; aside; falls) {
                        test.assertTrue(falls.saw(near.player(), StaggerKind.DOWN), "近处的人没被掀翻");
                        test.assertTrue(falls.saw(far.player(), StaggerKind.HIT)
                                && !falls.saw(far.player(), StaggerKind.DOWN), "远处站稳的人不该倒、该踉跄");
                        test.assertFalse(falls.any(aside.player()), "浪道外的人也挨了");
                        test.assertTrue(boat.getZ() > start[0] + 1.5, "小船没被送走 " + (boat.getZ() - start[0]));
                        test.assertTrue(Math.abs(spare.getZ() - start[1]) < 0.3, "旁边的船也走了");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void strongerLegsSendTheBoatFarther(GameTestHelper test) {
        // 同一处站位、同样远的船：腿上没劲的浪走不到，劲足的送得走。
        var pool = Pool.fill(test, 3, true);
        var caster = StoryPlayer.join(test, UUID.randomUUID());
        pool.stand(caster.player(), 0, 0);
        var boat = pool.boat(test, 0, 7.5);
        double[] start = new double[1];
        test.startSequence().thenIdle(20)
                .thenExecute(() -> {
                    start[0] = boat.getZ();
                    // 负对照：脚没踩实，同一个地方起不了浪。
                    caster.player().setOnGround(false);
                    test.assertFalse(RiverWaves.raise(caster.player(), true, PUSH_REACH, 1.5), "游着水也起了浪");
                    caster.player().setOnGround(true);
                    test.assertTrue(RiverWaves.raise(caster.player(), true, PUSH_REACH, 0.6), "水里没起浪");
                })
                .thenExecuteAfter(30, () -> {
                    test.assertTrue(Math.abs(boat.getZ() - start[0]) < 0.3, "没劲的浪也推到了船");
                    RiverWaves.raise(caster.player(), true, PUSH_REACH, 1.5);
                })
                .thenExecuteAfter(40, () -> {
                    try (pool; caster) {
                        test.assertTrue(boat.getZ() > start[0] + 1, "劲足的浪没推动船");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void waveStopsAtTheDam(GameTestHelper test) {
        // 水面被坝断开，坝那边的船不动。
        var pool = Pool.fill(test, 4, true);
        pool.dam(3);
        var caster = StoryPlayer.join(test, UUID.randomUUID());
        pool.stand(caster.player(), 0, 0);
        var boat = pool.boat(test, 0, 5);
        double[] start = new double[1];
        test.startSequence().thenIdle(20)
                .thenExecute(() -> {
                    start[0] = boat.getZ();
                    test.assertTrue(RiverWaves.raise(caster.player(), false, RING_REACH, 1.5), "水里没起浪");
                    RiverWaves.raise(caster.player(), true, PUSH_REACH, 1.5);
                })
                .thenExecuteAfter(40, () -> {
                    try (pool; caster) {
                        test.assertTrue(Math.abs(boat.getZ() - start[0]) < 0.3, "浪过了坝");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = 600)
    public void pagesComeInOrderAndNeverTwice(GameTestHelper test) {
        // 先出圈浪页，再出推浪页；两页都给过、还没学，就不再出。另一个人已经学会圈浪，直接出推浪页。
        var actor = StoryPlayer.join(test, StoryPlayer.offered(test));
        var learned = StoryPlayer.join(test, StoryPlayer.offered(test));
        test.startSequence().thenIdle(5)
                .thenExecute(() -> {
                    actor.chooseOrigin();
                    learned.chooseOrigin();
                    test.assertTrue(read(learned.player(), RiverPageRules.PAGES.getFirst()), "读不了圈浪页");
                })
                .thenWaitUntil(() -> test.assertTrue(RiverPages.missing(actor.player())
                        && RiverPages.missing(learned.player()), "等剧情进度就绪"))
                .thenExecute(() -> {
                    try (actor; learned) {
                        test.assertTrue(gives(actor.player(), RiverPageRules.PAGES.getFirst()), "头一页不是圈浪页");
                        test.assertTrue(gives(actor.player(), RiverPageRules.PAGES.getLast()), "第二页不是推浪页");
                        test.assertFalse(RiverPages.missing(actor.player()), "两页都给过了还说缺");
                        test.assertTrue(RiverPages.take(actor.player()).isEmpty(), "同一页出了两张");
                        test.assertTrue(gives(learned.player(), RiverPageRules.PAGES.getLast()), "学会的页又出了一张");
                    }
                }).thenSucceed();
    }

    @GameTest(maxTicks = 2400)
    public void elderPartsTheRiverOnlyForTheEyes(GameTestHelper test) {
        var actor = StoryPlayer.join(test, StoryPlayer.offered(test));
        var player = actor.player();
        var store = new StoryStore();
        var river = River.dig(test);
        var feet = river.bank();
        // 离水三格、背对石阶：他在没人看见的时候站到水边。
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(feet.getX() + 3.5, feet.getY(), feet.getZ() + 5.5, 0, 0);
        player.level().getChunkSource().move(player);
        var north = new Vec3(0, 0, -1);
        BlockPos[] parted = new BlockPos[1];
        test.startSequence().thenIdle(20)
                .thenExecute(() -> {
                    actor.chooseOrigin();
                    store.ready(player, StoryPlayer.ORIGIN);
                })
                .thenWaitUntil(() -> test.assertTrue(store.read(player).isPresent(), "等剧情进度就绪"))
                .thenExecute(() -> {
                    // 负对照：江面不够宽，不演。
                    river.narrow(true);
                    test.assertFalse(RiverElder.start(player, feet, north, store), "水塘里也演了");
                    river.narrow(false);
                })
                .thenWaitUntil(() -> test.assertTrue(RiverElder.start(player, feet, north, store), "江边没开场"))
                .thenWaitUntil(() -> test.assertTrue(RiverElder.elder() != null, "老人没来"))
                .thenExecute(() -> player.lookAt(Anchor.EYES, RiverElder.elder().getEyePosition()))
                .thenWaitUntil(() -> {
                    parted[0] = feet.offset(0, -1, -4);
                    test.assertTrue(RiverElder.parted(parted[0]), "江水没分开");
                })
                .thenExecute(() -> {
                    test.assertTrue(shown(actor, parted[0], false), "没把分开的江水画给本人看");
                    test.assertTrue(player.level().getFluidState(parted[0]).is(FluidTags.WATER), "世界里的江水真没了");
                    var elder = RiverElder.elder();
                    test.assertFalse(elder.hurtServer(player.level(), player.damageSources().playerAttack(player), 5),
                            "踏水时挨得到打");
                    test.assertTrue(store.read(player).orElseThrow().progress().getRiver().getElderSeen(), "没记见过");
                })
                .thenWaitUntil(() -> test.assertTrue(RiverElder.elder() != null
                        && RiverElder.elder().getZ() < feet.getZ() - 10, "老人没走到江心"))
                .thenExecute(() -> {
                    test.assertTrue(Math.abs(RiverElder.elder().getX() - feet.getX() - 0.5) < 0.1, "走偏了");
                    test.assertFalse(RiverElder.parted(parted[0]), "水没在他身后合上");
                    test.assertTrue(shown(actor, parted[0], true), "合拢以后没把真的江水发回去");
                })
                .thenWaitUntil(() -> test.assertFalse(RiverElder.playing(), "这一场没收完"))
                .thenExecute(() -> {
                    try (actor) {
                        test.assertTrue(actor.heard("story.meridian_story.river.gone"), "走后没有旁白");
                        river.fill();
                    }
                }).thenSucceed();
    }

    /** 发给本人的最后一次方块更新：wet 为真要是水，为假要是空气。 */
    private static boolean shown(StoryPlayer actor, BlockPos pos, boolean wet) {
        var last = actor.connection().packets().stream()
                .filter(ClientboundBlockUpdatePacket.class::isInstance).map(ClientboundBlockUpdatePacket.class::cast)
                .filter(packet -> packet.getPos().equals(pos)).reduce((first, second) -> second);
        return last.isPresent() && last.get().getBlockState().getFluidState().is(FluidTags.WATER) == wet
                && last.get().getBlockState().isAir() != wet;
    }

    /** 远处平地上挖出的一段江：九格宽、二十格长、三格深，南岸是平地。 */
    private record River(ServerLevel level, BlockPos bank) {
        private static final BlockPos APART = new BlockPos(-900, 0, 700);
        private static final int WIDTH = 4;
        private static final int LENGTH = 20;
        private static final int DEEP = 3;
        private static final int CHUNKS = 4;

        static River dig(GameTestHelper test) {
            var level = test.getLevel();
            var column = test.absolutePos(BlockPos.ZERO).offset(APART);
            var river = new River(level, column);
            river.force(true);
            var ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
            river = new River(level, ground);
            river.lay(LENGTH, true);
            return river;
        }

        private void force(boolean held) {
            for (int dx = -CHUNKS; dx <= CHUNKS; dx++) {
                for (int dz = -CHUNKS; dz <= CHUNKS; dz++) {
                    int x = (bank.getX() >> 4) + dx;
                    int z = (bank.getZ() >> 4) + dz;
                    level.getChunk(x, z);
                    level.setChunkForced(x, z, held);
                }
            }
        }

        private void lay(int length, boolean wet) {
            for (int x = -WIDTH; x <= WIDTH; x++) {
                for (int z = 1; z <= length; z++) {
                    for (int down = 1; down <= DEEP; down++) {
                        level.setBlockAndUpdate(bank.offset(x, -down, -z),
                                (wet ? Blocks.WATER : Blocks.DIRT).defaultBlockState());
                    }
                    level.setBlockAndUpdate(bank.offset(x, -DEEP - 1, -z), Blocks.STONE.defaultBlockState());
                }
            }
        }

        /** 第七格处横一道堤，只剩一小片水。 */
        void narrow(boolean dammed) {
            for (int x = -WIDTH; x <= WIDTH; x++) {
                level.setBlockAndUpdate(bank.offset(x, -1, -7),
                        (dammed ? Blocks.STONE : Blocks.WATER).defaultBlockState());
            }
        }

        void fill() {
            lay(LENGTH, false);
            force(false);
        }
    }

    /** 记下谁晃过、谁倒过；只在本用例里听，收场时摘掉。 */
    private static final class Falls implements AutoCloseable {
        private final List<dev.kizuna.meridian.technique.server.TechniqueService.StaggerChanged> seen =
                new ArrayList<>();
        private final java.util.function.Consumer<dev.kizuna.meridian.technique.server.TechniqueService.StaggerChanged>
                listener = seen::add;

        static Falls watch() {
            var falls = new Falls();
            TechniqueFabric.service().addStaggerListener(falls.listener);
            return falls;
        }

        boolean saw(ServerPlayer player, StaggerKind kind) {
            return seen.stream().anyMatch(change -> change.entityUuid().equals(player.getUUID())
                    && change.kind() == kind && change.remainingMillis() > 0);
        }

        boolean any(ServerPlayer player) {
            return seen.stream().anyMatch(change -> change.entityUuid().equals(player.getUUID()));
        }

        @Override
        public void close() {
            TechniqueFabric.service().removeStaggerListener(listener);
        }
    }

    private static void learnAndCast(GameTestHelper test, ServerPlayer player, String page, String form) {
        test.assertTrue(read(player, page), "读不了 " + page);
        player.setYRot(0);
        var outcome = cast(player, form);
        test.assertTrue(outcome.hasBinding(), form + " 没起手 " + outcome);
    }

    private static boolean gives(ServerPlayer player, String page) {
        return RiverPages.take(player).filter(stack -> stack.is(RiverPageDesk.item(page))).isPresent();
    }

    private static boolean read(ServerPlayer player, String page) {
        var hand = InteractionHand.MAIN_HAND;
        player.setGameMode(GameType.SURVIVAL);
        var scroll = new ItemStack(RiverPageDesk.item(page));
        player.setItemInHand(hand, scroll);
        player.gameMode.useItem(player, player.level(), scroll, hand);
        boolean consumed = scroll.isEmpty();
        player.setItemInHand(hand, ItemStack.EMPTY);
        return consumed;
    }

    private static List<String> known(ServerPlayer player) {
        return TechniqueFabric.service().known(player.getUUID()).stream()
                .map(entry -> entry.technique().getId()).toList();
    }
}
