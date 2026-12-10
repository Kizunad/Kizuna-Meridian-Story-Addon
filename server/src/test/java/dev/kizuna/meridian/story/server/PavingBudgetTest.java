package dev.kizuna.meridian.story.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.kizuna.meridian.story.server.PavingBudget.Carry;
import dev.kizuna.meridian.story.server.PavingBudget.Limits;
import org.junit.Test;

public final class PavingBudgetTest {
    private static final long MICRO = 1_000;
    private static final long MILLI = 1_000_000;
    private static final int FLOOR = 64;
    private static final Limits LIMITS = new Limits(MILLI, 3 * MILLI / 2, 8 * MILLI, FLOOR);
    private static final Carry FRESH = new Carry(0, 0, 0, 0);

    private static final class FakeClock implements PavingBudget.Clock {
        private long wall;
        private long cpu;

        @Override
        public long wall() {
            return wall;
        }

        @Override
        public long cpu() {
            return cpu;
        }

        void work(long nanos) {
            wall += nanos;
            cpu += nanos;
        }

        void stolen(long nanos) {
            wall += nanos;
        }
    }

    /** 一座台的活：total 件，每件 pieceNanos，每 every 件被抢走 stolenNanos；返回用了几刻。 */
    private static int ticks(int total, long pieceNanos, int every, long stolenNanos) {
        var clock = new FakeClock();
        long recent = 0;
        int done = 0;
        int ticks = 0;
        while (done < total) {
            var budget = new PavingBudget(clock, LIMITS, new Carry(0, 0, 0, recent / 2));
            while (done < total && !budget.expired()) {
                clock.work(pieceNanos);
                if (++done % every == 0) {
                    clock.stolen(stolenNanos);
                }
            }
            assertTrue("一刻用了 " + budget.cpuUsed(), budget.cpuUsed() <= 2 * MILLI);
            recent = budget.recentPiece();
            ticks++;
            assertTrue("没有进展", ticks <= total);
        }
        return ticks;
    }

    @Test
    public void stolenTimeDoesNotEatTheBudget() {
        // 同样的活，一刻里被抢走几毫秒，刻数不变：额度按 CPU 算，被抢的那一截也不当成大件拖慢后面几刻。
        int quiet = ticks(10_000, 5 * MICRO, Integer.MAX_VALUE, 0);
        assertEquals(quiet, ticks(10_000, 5 * MICRO, 150, 3 * MILLI), 1);
    }

    @Test
    public void slowPiecesStillMeetTheFloor() {
        // 机器挤、每件慢到 20 微秒：软上限只够 50 件，保底做到 64 件，没越过硬顶。
        assertEquals((10_000 + FLOOR - 1) / FLOOR, ticks(10_000, 20 * MICRO, Integer.MAX_VALUE, 0));
    }

    @Test
    public void hardLimitBeatsTheFloor() {
        // 每件 0.2 毫秒：保底件数凑不够也停在硬顶前。
        var clock = new FakeClock();
        var budget = new PavingBudget(clock, LIMITS, FRESH);
        while (!budget.expired()) {
            clock.work(200 * MICRO);
        }
        assertTrue("越过硬顶 " + budget.cpuUsed(), budget.cpuUsed() <= LIMITS.hard());
        assertTrue(budget.pieces() < FLOOR);
    }

    @Test
    public void blockedPieceStopsAtTheWallLimit() {
        // 一小件堵在别处不吃 CPU：到墙钟顶就停，不会一刻里接着堵下去；下一份也不被它拖慢。
        var clock = new FakeClock();
        var budget = new PavingBudget(clock, LIMITS, FRESH);
        while (!budget.expired()) {
            clock.work(MICRO);
            clock.stolen(5 * MILLI);
        }
        assertEquals(2, budget.pieces());
        assertEquals(MICRO, budget.recentPiece());
    }

    @Test
    public void firstPieceIgnoresTheEstimateAndLaterLeasesShareTheTick() {
        var clock = new FakeClock();
        assertFalse("大件把租期饿死了", new PavingBudget(clock, LIMITS, new Carry(0, 0, 0, 9 * MILLI)).expired());
        assertTrue("同刻额度用完还在开新件", new PavingBudget(clock, LIMITS, new Carry(MILLI, MILLI, FLOOR, 0)).expired());
        assertFalse("保底件数没凑够就停了", new PavingBudget(clock, LIMITS, new Carry(MILLI, MILLI, FLOOR - 1, 0)).expired());
    }
}
