package dev.kizuna.meridian.story.fabric;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;

/**
 * 查慢刻用（只在开发环境开）：一刻里铺设超过门槛还没收，就每 0.2 毫秒抓一次主线程的调用栈，收账时报出最常见的几条。
 * 分段打点只能说哪一段慢；这里直接说慢在哪一个调用上。
 */
final class SlowTickSampler {
    private static final boolean ENABLED = net.fabricmc.loader.api.FabricLoader.getInstance().isDevelopmentEnvironment()
            || Boolean.getBoolean("meridian.slowTickSampler");
    private static final int MAX_SAMPLES = 400;
    private static final int DEPTH = 40;
    private static volatile Thread target;
    private static volatile long openedAt;
    private static volatile long thresholdNanos;
    private static volatile int generation;
    private static final List<StackTraceElement[]> SAMPLES = new ArrayList<>();
    private static Thread sampler;

    private static final String OURS = "dev.kizuna.";

    private SlowTickSampler() { }

    /** 一刻开工时调：超过 threshold 纳秒还没 close 就开始采。 */
    static void open(long threshold) {
        if (!ENABLED) {
            return;
        }
        if (sampler == null) {
            sampler = new Thread(SlowTickSampler::run, "meridian-slow-tick-sampler");
            sampler.setDaemon(true);
            sampler.start();
        }
        synchronized (SAMPLES) {
            SAMPLES.clear();
        }
        target = Thread.currentThread();
        thresholdNanos = threshold;
        generation++;
        openedAt = System.nanoTime();
        LockSupport.unpark(sampler);
    }

    /** 这一刻收工时调：没采到返回空串，采到了返回按调用栈归并后的前几条。 */
    static String close() {
        if (!ENABLED) {
            return "";
        }
        openedAt = 0;
        List<StackTraceElement[]> taken;
        synchronized (SAMPLES) {
            taken = new ArrayList<>(SAMPLES);
            SAMPLES.clear();
        }
        if (taken.isEmpty()) {
            return "";
        }
        // 按「最里层的本模组帧 + 栈顶三帧」归并：栈很深（日志、编解码）时只看栈顶分不出是谁叫的。
        Map<String, Integer> counts = new HashMap<>();
        Map<String, StackTraceElement[]> whole = new HashMap<>();
        for (var stack : taken) {
            var key = new StringBuilder();
            for (int i = 0; i < Math.min(stack.length, 3); i++) {
                key.append(stack[i]).append('|');
            }
            for (var frame : stack) {
                if (frame.getClassName().startsWith(OURS)) {
                    key.append(frame);
                    break;
                }
            }
            counts.merge(key.toString(), 1, Integer::sum);
            whole.putIfAbsent(key.toString(), stack);
        }
        var out = new StringBuilder("采样 ").append(taken.size()).append(" 次");
        var ranked = new ArrayList<>(counts.entrySet());
        ranked.sort(Map.Entry.<String, Integer>comparingByValue().reversed());
        for (var entry : ranked.subList(0, Math.min(ranked.size(), 6))) {
            out.append("\n  —— ").append(entry.getValue()).append(" 次：");
            var stack = whole.get(entry.getKey());
            // 栈顶 12 帧照打，再往下只打本模组的帧，看得出是哪一步叫进去的。
            for (int i = 0; i < stack.length; i++) {
                if (i < 12 || stack[i].getClassName().startsWith(OURS)) {
                    out.append("\n      at ").append(stack[i]);
                } else if (i == 12) {
                    out.append("\n      …");
                }
            }
        }
        return out.toString();
    }

    private static void run() {
        while (true) {
            long opened = openedAt;
            if (opened == 0) {
                LockSupport.park();
                continue;
            }
            int gen = generation;
            long wait = opened + thresholdNanos - System.nanoTime();
            if (wait > 0) {
                LockSupport.parkNanos(wait);
                continue;
            }
            var thread = target;
            while (openedAt != 0 && generation == gen && thread != null) {
                var stack = thread.getStackTrace();
                if (openedAt == 0 || generation != gen) {
                    break;
                }
                var cut = java.util.Arrays.copyOf(stack, Math.min(stack.length, DEPTH));
                synchronized (SAMPLES) {
                    if (SAMPLES.size() < MAX_SAMPLES) {
                        SAMPLES.add(cut);
                    }
                }
                LockSupport.parkNanos(200_000L);
            }
            while (openedAt != 0 && generation == gen) {
                LockSupport.parkNanos(1_000_000L);
            }
        }
    }
}
