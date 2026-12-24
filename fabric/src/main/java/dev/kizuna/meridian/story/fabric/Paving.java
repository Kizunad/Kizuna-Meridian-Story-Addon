package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.PavingBudget;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 剧情建筑铺设的统一时间账：各处铺设（剑冢、擂台、江湖布局、清江渡、药崖等一次落成的）共用每刻的时间上限，
 * 超了就留到下一刻接着铺（用户 12-03：按时间限，不按件数限）。时间按主线程自己的 CPU 算，见 {@link PavingBudget}。
 *
 * <p>用法：一刻里要铺设的一方先 {@link #lease} 领一份租期，做一小件查一次 {@link Lease#expired}，到时就停，
 * 最后 {@link Lease#close} 把用掉的时间记账。同一刻里先领的先用，后领的只剩零头；一小件的活（一列整地、一格模板）
 * 都在零点几毫秒以内，所以软上限留出一小件的余量，整刻不超过 {@link GroundSettings#tickMillis}。
 * 只在服务端主线程调。
 */
final class Paving {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    /** 一刻里铺设的墙钟顶，是每刻 CPU 上限的几倍：一小件堵住时到此为止。 */
    private static final int WALL_TICKS = 4;
    private static long tick = -1;
    private static long spent;
    private static long worstTick;
    /** 同一刻用掉的主线程 CPU 时间：不含 GC 停顿和被别的进程抢走的时间，测试按它卡上限。 */
    private static long spentCpu;
    private static long worstTickCpu;
    /** 主线程 CPU 超过上限（{@link #overNanos}）的刻数，不含还没收账的这一刻。 */
    private static int overTicks;
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static long total;
    private static int ticks;
    private static int leases;
    private static final List<Pending> QUEUE = new ArrayList<>();

    private Paving() { }

    /** 这一刻的一份铺设租期。 */
    static final class Lease {
        private final PavingBudget budget;

        private Lease(PavingBudget budget) {
            this.budget = budget;
            markCpu = cpu();
            marks = 0;
            slowStep = null;
            slowStepNanos = 0;
            SlowTickSampler.open(GroundSettings.current().tickNanos());
        }

        /** 到时间了：不再开新的一小件。怎么算见 {@link PavingBudget}。 */
        boolean expired() {
            return budget.expired();
        }

        /** 记账；返回这份租期用了多久（纳秒）。 */
        long close() {
            long used = budget.wallUsed();
            long usedCpu = budget.cpuUsed();
            recentPiece = budget.recentPiece();
            tickPieces += budget.pieces();
            String stacks = SlowTickSampler.close();
            if (usedCpu > GroundSettings.current().tickNanos()) {
                // 一份租期超了一刻的上限：报出这份租期里各段（mark 记的）各用了多少、最大的一小件多大，好查哪一段没切细；
                // 开发环境另附主线程调用栈采样（过了上限才采），直接指到慢在哪个调用上。
                mark("其余");
                var segments = new StringBuilder();
                for (int i = 0; i < marks; i++) {
                    segments.append(MARK_WHO[i]).append(MARK_WHAT[i]).append(' ').append(millis(MARK_NANOS[i])).append(" ms；");
                }
                LOGGER.warn("铺设一刻超时：用了 {} ms CPU（墙钟 {} ms），最大一小件 {} ms；分段：{}{}", millis(usedCpu), millis(used),
                        millis(budget.biggest()), segments,
                        stacks.isEmpty() ? "" : "\n" + stacks);
            } else if (!stacks.isEmpty() && used > 4 * GroundSettings.current().tickNanos()) {
                LOGGER.warn("铺设一刻墙钟 {} ms（CPU {} ms，多半是停顿或抢占）；{}", millis(used), millis(usedCpu), stacks);
            }
            if (slowStep != null) {
                // 一小件超了一刻的两倍：记下是谁，好查哪一件没按租期切细。量完才打日志，日志本身不算进这一刻。
                LOGGER.warn("铺设超时：{} 这一步用了 {} ms CPU", slowStep, millis(slowStepNanos));
                slowStep = null;
            }
            spentCpu += usedCpu;
            tickLeases++;
            if (usedCpu > tickLeaseCpu) {
                tickLeaseCpu = usedCpu;
                tickLeaseWho = marks > 0 ? MARK_WHO[0] : "未分段";
            }
            spent += used;
            total += used;
            leases++;
            return used;
        }
    }

    private static final PavingBudget.Clock CLOCK = new PavingBudget.Clock() {
        @Override
        public long wall() {
            return System.nanoTime();
        }

        @Override
        public long cpu() {
            return Paving.cpu();
        }
    };
    /** 这一刻各份租期一共开了几小件。 */
    private static int tickPieces;
    /** 近来最大的一小件（两次 expired 之间）的 CPU 时间，纳秒；跨租期保留、每份租期减半。 */
    private static long recentPiece;
    private static long markCpu;
    /**
     * 分段账：只存名字和纳秒，超时收账时才拼字符串。12-08 复测：每段当场 String.format、拼键名，
     * 头一回在主线程上生成格式化和拼接的类，一刻多出好几毫秒，量的东西被量法自己顶高了。
     */
    private static final int MARK_CAP = 32;
    private static final Object[] MARK_WHO = new Object[MARK_CAP];
    private static final String[] MARK_WHAT = new String[MARK_CAP];
    private static final long[] MARK_NANOS = new long[MARK_CAP];
    private static int marks;
    private static int tickLeases;
    private static long tickLeaseCpu;
    private static Object tickLeaseWho;
    private static Object slowStep;
    private static long slowStepNanos;

    /**
     * 查超时用：上一次 mark（或租期开头）到现在这一段算 what 的。只记 0.3 毫秒以上的段；
     * 租期收账时整份超了一刻的上限，才把各段打进日志。
     */
    static void mark(String what) {
        mark("", what);
    }

    /** 同 {@link #mark(String)}，名字分两截（谁、哪一段），收账时才拼。 */
    static void mark(Object who, String what) {
        long now = cpu();
        long used = now - markCpu;
        markCpu = now;
        if (used >= 300_000L && marks < MARK_CAP) {
            MARK_WHO[marks] = who;
            MARK_WHAT[marks] = what;
            MARK_NANOS[marks] = used;
            marks++;
        }
    }

    private static String millis(long nanos) {
        return String.format("%.2f", nanos / 1e6);
    }

    /** 领这一刻的铺设租期：这一刻别处已经用掉的从软上限里扣。 */
    static Lease lease(MinecraftServer server) {
        long now = server.getTickCount();
        if (now != tick) {
            if (spent > 0) {
                ticks++;
                worstTick = Math.max(worstTick, spent);
                worstTickCpu = Math.max(worstTickCpu, spentCpu);
                if (spentCpu > overNanos()) {
                    overTicks++;
                }
                // 几份租期合起来超了、每份单看都没超（12-08 客栈复测 2.11 ms，没有一条超时日志）：上一刻的账在这里补报，不算进哪一刻。
                if (spentCpu > GroundSettings.current().tickNanos() && tickLeaseCpu <= GroundSettings.current().tickNanos()) {
                    LOGGER.warn("铺设一刻合计超时：{} 份租期共用 {} ms CPU，最大一份 {} ms（{}）", tickLeases, millis(spentCpu),
                            millis(tickLeaseCpu), tickLeaseWho);
                }
            }
            tick = now;
            spent = 0;
            spentCpu = 0;
            tickPieces = 0;
            tickLeases = 0;
            tickLeaseCpu = 0;
            tickLeaseWho = null;
        }
        var settings = GroundSettings.current();
        // 硬顶留四分之一刻：冷服上单落一格（头一回读告示牌、调色板扩容）就能到 1.3 ms（12-08 丘陵 GameTest）。
        long hard = settings.tickNanos() * 3 / 4;
        // 一小件的估计每份租期减半：偶尔一件特别大的（头一回落某种方块）不会一直拖慢后面。
        recentPiece /= 2;
        var limits = new PavingBudget.Limits(settings.softNanos(), hard, WALL_TICKS * settings.tickNanos(), settings.floorPieces());
        return new Lease(new PavingBudget(CLOCK, limits, new PavingBudget.Carry(spentCpu, spent, tickPieces, recentPiece)));
    }

    /** 一份分刻做的铺设：每刻在租期里尽量多做，做完返回真。 */
    @FunctionalInterface
    interface Job {
        boolean step(ServerLevel level, Lease lease);
    }

    private record Pending(String key, ServerLevel level, Job job, Runnable done) { }

    /** 已换成「收尾」的一份：它的 job 就是原来的 done，跑完直接出队。 */
    private static final Runnable AFTER_DONE = () -> { };

    /** 收尾这一步。写成具名类而不是 lambda：头一回在服务端线程上引导 lambda 也要花一截（12-07 Wild 采样）。 */
    private record Finish(String key, Runnable done) implements Job {
        @Override
        public boolean step(ServerLevel level, Lease lease) {
            done.run();
            mark(key, " 收尾");
            return true;
        }
    }

    /** 排一份铺设，做完在服务端刻里调 done。同一个键已在排时返回假。 */
    static boolean submit(ServerLevel level, String key, Job job, Runnable done) {
        String full = level.dimension().identifier() + "|" + key;
        if (QUEUE.stream().anyMatch(pending -> pending.key().equals(full))) {
            return false;
        }
        QUEUE.add(new Pending(full, level, job, done));
        return true;
    }

    static boolean busy(ServerLevel level, String key) {
        String full = level.dimension().identifier() + "|" + key;
        return QUEUE.stream().anyMatch(pending -> pending.key().equals(full));
    }

    /**
     * 铺设前先备好区块：给 box 压到的区块续上加载票，等原版在后台生成好；都载入了才返回真。
     * 铺设步里不许有同步取区块、生成区块（用户 12-04：一刻 25 秒，60 秒就被看门狗判死）。
     */
    static boolean ready(ServerLevel level, net.minecraft.world.level.levelgen.structure.BoundingBox box) {
        FreshGround.request(level, box);
        return FreshGround.loaded(level, box);
    }

    /** 这个前缀（登记键「前缀/原点」的前缀）下有没有还在排的铺设。 */
    static boolean busyPrefix(ServerLevel level, String prefix) {
        String head = level.dimension().identifier() + "|" + prefix + "/";
        return QUEUE.stream().anyMatch(pending -> pending.key().startsWith(head));
    }

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (QUEUE.isEmpty()) {
                return;
            }
            var lease = lease(server);
            try {
                while (!QUEUE.isEmpty() && !lease.expired()) {
                    var head = QUEUE.getFirst();
                    long stepCpu = cpu();
                    mark("排队前");
                    boolean finished = head.job().step(head.level(), lease);
                    long used = cpu() - stepCpu;
                    mark(head.key(), " 其余");
                    if (used > 2 * GroundSettings.current().tickNanos() && used > slowStepNanos) {
                        slowStep = head.key();
                        slowStepNanos = used;
                    }
                    if (finished && head.done() == AFTER_DONE) {
                        QUEUE.removeFirst();
                        mark(head.key(), " 收尾");
                    } else if (finished) {
                        // 收尾（登记、排下一份）挪到下一刻开头单独跑：12-09 终测客栈收尾 1.54 ms 叠在落格后面，一刻 2.30 ms。
                        // 收尾跑完前这一份仍占着队头，busy() 照旧认它在排，别处不会重复下单。
                        var done = head.done();
                        QUEUE.set(0, new Pending(head.key(), head.level(), new Finish(head.key(), done), AFTER_DONE));
                        break;
                    }
                }
            } finally {
                lease.close();
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> QUEUE.clear());
    }

    /**
     * 随机刻会长进邻格、顺手改邻格状态的植物：竹子长一节会改下面两节的叶子，藤蔓会爬到旁边。
     * 分刻落模板时，它们排到最后、按竖列挨着，一列在同一刻里落完（见 {@link #holds}），免得落了半列就先长，跟模板对不上。
     */
    static boolean grows(net.minecraft.world.level.block.state.BlockState state) {
        var block = state.getBlock();
        return block instanceof net.minecraft.world.level.block.BambooStalkBlock
                || block instanceof net.minecraft.world.level.block.BambooSaplingBlock
                || block instanceof net.minecraft.world.level.block.SugarCaneBlock
                || block instanceof net.minecraft.world.level.block.CactusBlock
                || block instanceof net.minecraft.world.level.block.GrowingPlantBlock
                || block instanceof net.minecraft.world.level.block.VineBlock
                || block instanceof net.minecraft.world.level.block.ChorusFlowerBlock;
    }

    /**
     * 分刻落模板格的排序：会长的植物排最后，按竖列（x、z）挨着、列内 y 由低到高；其余按 y 由低到高。
     * 一列植物在同一刻落完（见 {@link #holds}），列和列之间可以分刻：12-08 丘陵 GameTest 全部植物挤在一刻，用了 9.3 ms。
     */
    static final java.util.Comparator<net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo>
            LAYING = java.util.Comparator.<net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo>comparingInt(
                    cell -> grows(cell.state()) ? 1 : 0)
                    .thenComparingInt(cell -> grows(cell.state()) ? cell.pos().getX() : 0)
                    .thenComparingInt(cell -> grows(cell.state()) ? cell.pos().getZ() : 0)
                    .thenComparingInt(cell -> cell.pos().getY());

    /**
     * 落 next 之前能不能停刻：next 和上一格 previous 是同一竖列里会长的植物就不能停。
     * 竹子、甘蔗、藤蔓落了半列过一刻，随机刻会让它长、改下面那节的状态（12-05 擂台竹子两格不对）。
     */
    static boolean holds(net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo previous,
                         net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo next) {
        return previous != null && grows(previous.state()) && grows(next.state())
                && previous.pos().getX() == next.pos().getX() && previous.pos().getZ() == next.pos().getZ();
    }

    /**
     * 区块真的已在内存里到了 FULL，读它不会当场加载或生成。原版 {@code hasChunk} 只看加载票够不够 FULL，
     * 票刚挂上、区块还在路上时也返回真（12-07 客栈复测：清树、藏货处量地照它判断后去读格子，
     * 主线程停在 {@code getChunk} 上等了 100–260 ms）。
     */
    static boolean loaded(net.minecraft.server.level.ServerLevel level, int chunkX, int chunkZ) {
        return level.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
    }

    /**
     * 铺设落一格。旧方块带方块实体时，先把世界生成留在区块里的待建条目（DUMMY 占位或整份 nbt）转成实体，
     * 再由 setBlock 连实体一起拿掉。铺设落格带 {@code UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS}，原版就不去碰旧实体，
     * 待建条目会一直留到区块开始走刻，那时原版对着新方块打两行警告再丢掉它（12-09 江湖复测 1737,100,261）。
     * 新方块自己带实体时照旧由原版新建，再由调用方装模板 nbt。
     */
    static boolean place(ServerLevel level, net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state, int flags) {
        var chunk = level.getChunkAt(pos);
        if (chunk.getBlockState(pos).hasBlockEntity()) {
            chunk.getBlockEntity(pos, net.minecraft.world.level.chunk.LevelChunk.EntityCreationType.CHECK);
        }
        return level.setBlock(pos, state, flags);
    }

    static long cpu() {
        return THREADS.isCurrentThreadCpuTimeSupported() ? THREADS.getCurrentThreadCpuTime() : System.nanoTime();
    }

    /**
     * 测试和摸底用的统计：动工过的刻数、最慢一刻的墙钟耗时、最慢一刻的主线程 CPU 耗时、累计、领过几份租期。
     * 墙钟含 GC 停顿和机器上别的进程抢占，CPU 时间只算铺设自己干的活。
     * overTicks 是 CPU 超过一刻上限一倍半（默认 3 ms）的刻数。
     */
    record Stats(int ticks, double worstTickMillis, double worstTickCpuMillis, double totalMillis, int leases,
            int overTicks) { }

    /** 记超限刻的线：一刻上限（{@link GroundSettings#tickMillis}）的一倍半。 */
    private static long overNanos() {
        return GroundSettings.current().tickNanos() * 3 / 2;
    }

    static Stats stats() {
        long last = Math.max(worstTick, spent);
        long lastCpu = Math.max(worstTickCpu, spentCpu);
        return new Stats(ticks + (spent > 0 ? 1 : 0), last / 1e6, lastCpu / 1e6, total / 1e6, leases,
                overTicks + (spentCpu > overNanos() ? 1 : 0));
    }

    static void resetStats() {
        ticks = 0;
        worstTick = 0;
        worstTickCpu = 0;
        overTicks = 0;
        spentCpu = 0;
        total = 0;
        leases = 0;
        spent = 0;
        tick = -1;
        tickPieces = 0;
        recentPiece = 0;
        LOGGER.debug("铺设统计清零");
    }
}
