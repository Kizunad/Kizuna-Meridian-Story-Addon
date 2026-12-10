package dev.kizuna.meridian.story.fabric;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;

/**
 * 等后台载入、生成区块的等待，按真实时间保底。区块在后台线程里生成，要的是真实时间；GameTest 服务端空转时一秒能走
 * 上千刻，只按刻数设上限两三秒就用完（2402 刻只走了约 2 秒，钟边周围两圈区块还没生成好）。
 *
 * <p>用法：{@code thenWaitUntil(BackgroundWait.until(test, () -> test.assertTrue(...)))}。照旧每刻查一次；
 * 头 {@link #FREE_TICKS} 刻不停，之后每刻最多陪后台 {@link #SLICE}，陪到 {@link #GRACE} 为止。陪的这段最多用
 * {@link #MOST_TICKS} 刻，用例的 maxTicks 要比它宽，这样刻数用完以前后台至少有过 60 秒。
 *
 * <p>只保底，不提前判失败：同一批里别的用例占着长刻时，60 秒可能只走了一百来刻，载入以后还要按刻铺的活就没轮到。
 * 60 秒过后不再停，照旧由 maxTicks 收尾，报错里写明等了几秒几刻。
 */
final class BackgroundWait implements Runnable {
    static final int FREE_TICKS = 100;
    private static final long SLICE = TimeUnit.MILLISECONDS.toNanos(200);
    private static final long GRACE = TimeUnit.SECONDS.toNanos(60);
    static final int MOST_TICKS = FREE_TICKS + (int) (GRACE / SLICE);
    private static final long NAP = TimeUnit.MILLISECONDS.toNanos(1);
    /** 这一刻已经陪过了：同一批里几条用例一起等，每刻也只停一回，不然刻数走不动。 */
    private static int pausedAt = -1;

    private final GameTestHelper test;
    private final Runnable check;
    private long began;
    private int polls;

    private BackgroundWait(GameTestHelper test, Runnable check) {
        this.test = test;
        this.check = check;
    }

    static Runnable until(GameTestHelper test, Runnable check) {
        return new BackgroundWait(test, check);
    }

    @Override
    public void run() {
        if (polls++ == 0) {
            began = System.nanoTime();
        }
        try {
            check.run();
        } catch (GameTestAssertException unmet) {
            long waited = System.nanoTime() - began;
            if (waited >= GRACE) {
                throw test.assertionException(Component.literal("等了 " + TimeUnit.NANOSECONDS.toSeconds(waited) + " 秒、" + polls
                        + " 刻还没好：" + unmet.getMessage()));
            }
            if (polls > FREE_TICKS) {
                pause();
            }
            throw unmet;
        }
    }

    /** 停一小段，期间照样替后台做要在主线程上收尾的活。 */
    private void pause() {
        var level = test.getLevel();
        int tick = level.getServer().getTickCount();
        if (tick == pausedAt) {
            return;
        }
        pausedAt = tick;
        long end = System.nanoTime() + SLICE;
        while (System.nanoTime() < end) {
            if (!level.getChunkSource().pollTask()) {
                LockSupport.parkNanos(NAP);
            }
        }
    }
}
