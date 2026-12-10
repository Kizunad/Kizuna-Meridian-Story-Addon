package dev.kizuna.meridian.story.server;

/**
 * 一份铺设租期的时间账：什么时候该停、留到下一刻。只管算，不碰世界，时钟由外面给，单测用假时钟推。
 *
 * <p>按主线程自己的 CPU 时间算，不按墙钟（12-10 整仓：机器挤时一刻里被别的进程抢走的时间也算进额度，
 * 还被当成「最大的一小件」拖着后面几刻每刻只做一件，建成要的刻数没有上界）。每刻至少做到下面三样里先到的一样才停：
 * 软上限这么多 CPU；做满 {@link Limits#floorPieces} 小件（为凑够件数可以做到硬顶）；墙钟顶。
 * 墙钟顶是给一小件堵在别处（等区块、被抢占）兜底的，免得一刻拖太久。
 */
public final class PavingBudget {
    /** 墙钟和本线程 CPU 时间，纳秒。 */
    public interface Clock {
        long wall();

        long cpu();
    }

    /**
     * 一刻的上限，纳秒。
     *
     * @param soft 做够了保底件数以后，用到这么多 CPU 就停
     * @param hard 估着下一件会越过这么多 CPU 就停，没做够保底件数也停
     * @param wall 墙钟到这么久就停
     * @param floorPieces 一刻保底做几小件
     */
    public record Limits(long soft, long hard, long wall, int floorPieces) { }

    /** 同一刻里前面几份租期已经用掉的，和近来最大的一小件。 */
    public record Carry(long cpu, long wall, int pieces, long recentPiece) { }

    private final Clock clock;
    private final Limits limits;
    private final Carry carry;
    private final long beganWall;
    private final long beganCpu;
    /** 这份租期里墙钟比 CPU 多走的：被抢占、停顿、等待。只在要下结论时才读 CPU 时间，平时拿上一次的用。 */
    private long stolen;
    private long lastCheck;
    private boolean checked;
    private int pieces;
    private long biggest;
    private long recentPiece;

    public PavingBudget(Clock clock, Limits limits, Carry carry) {
        this.clock = clock;
        this.limits = limits;
        this.carry = carry;
        this.beganWall = clock.wall();
        this.beganCpu = clock.cpu();
        this.lastCheck = beganWall;
        this.recentPiece = carry.recentPiece();
    }

    /**
     * 到时间了：不再开新的一小件。返回假就算开了一件。除了上限，还按近来最大的一小件估下一件，估出来会顶破硬顶就先停；
     * 每份租期头一回查询不看估计，只要这一刻还有额度就至少做一件，不会被一件特别大的饿死。
     */
    public boolean expired() {
        long now = clock.wall();
        long piece = now - lastCheck;
        lastCheck = now;
        // 墙钟只会比 CPU 走得多，照墙钟算没到就一定没到；看着到了、或这一件看着特别大，才去读 CPU 时间核一遍。
        if (piece > recentPiece || over(now)) {
            long before = stolen;
            stolen = Math.max(stolen, now - beganWall - (clock.cpu() - beganCpu));
            piece -= stolen - before;
        }
        biggest = Math.max(biggest, piece);
        recentPiece = Math.max(recentPiece, piece);
        boolean over = over(now);
        checked = true;
        if (!over) {
            pieces++;
        }
        return over;
    }

    private boolean over(long now) {
        long wall = carry.wall() + now - beganWall;
        long cpu = carry.cpu() + now - beganWall - stolen;
        boolean enough = carry.pieces() + pieces >= limits.floorPieces();
        if (wall >= limits.wall() || cpu >= (enough ? limits.soft() : limits.hard())) {
            return true;
        }
        return checked && cpu + recentPiece >= limits.hard();
    }

    /** 这份租期开了几小件。 */
    public int pieces() {
        return pieces;
    }

    /** 这份租期里最大的一小件用了多少 CPU，纳秒。 */
    public long biggest() {
        return biggest;
    }

    /** 近来最大的一小件，留给下一份租期估。 */
    public long recentPiece() {
        return recentPiece;
    }

    public long wallUsed() {
        return clock.wall() - beganWall;
    }

    public long cpuUsed() {
        return clock.cpu() - beganCpu;
    }
}
