package dev.mihsian.input.diag;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 运行计数与延迟分布。
 *
 * <p>加这一层不是为了好看：Winlator 的输入问题往往只在特定游戏、特定 Wine 版本复现，
 * 用户反馈"打不出字"时如果没有计数，只能靠猜。有了这些字段，可以让用户导出一次
 * 快照，直接区分是队列满了、宿主不可用，还是字符发出去了但 Wine 不认。</p>
 *
 * <p>延迟用分桶统计，不做全量采样，避免在高频输入时占用内存。</p>
 */
public final class Counters {

    /** 延迟分桶上界（毫秒），最后一桶表示 >= 上界。 */
    static final int[] LATENCY_BUCKETS = {1, 5, 10, 20, 50};

    private final AtomicLong accepted = new AtomicLong();
    private final AtomicLong droppedQueueFull = new AtomicLong();
    private final AtomicLong droppedUnavailable = new AtomicLong();
    private final AtomicLong dispatched = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong queuePeak = new AtomicLong();
    private final AtomicLong fallbackChars = new AtomicLong();
    private final AtomicLong latencyMax = new AtomicLong();
    private final AtomicLong latencyTotal = new AtomicLong();
    private final long[] latencyBuckets = new long[LATENCY_BUCKETS.length + 1];

    public void onAccepted() { accepted.incrementAndGet(); }
    public void onDroppedQueueFull() { droppedQueueFull.incrementAndGet(); }
    public void onDroppedUnavailable() { droppedUnavailable.incrementAndGet(); }
    public void onFailed() { failed.incrementAndGet(); }
    public void onDispatched() { dispatched.incrementAndGet(); }

    /** 记录一次兜底交付的字符数。 */
    public void onFallback(int chars) { fallbackChars.addAndGet(chars); }

    /** 记录队列当前深度，用于观察峰值。 */
    public void onQueueDepth(int depth) {
        long prev = queuePeak.get();
        while (depth > prev && !queuePeak.compareAndSet(prev, depth)) {
            prev = queuePeak.get();
        }
    }

    /** 记录一次单字符派发耗时。 */
    public synchronized void onLatency(long ms) {
        if (ms < 0) ms = 0;
        latencyTotal.addAndGet(ms);
        long prev = latencyMax.get();
        while (ms > prev && !latencyMax.compareAndSet(prev, ms)) {
            prev = latencyMax.get();
        }
        int bucket = LATENCY_BUCKETS.length;
        for (int i = 0; i < LATENCY_BUCKETS.length; i++) {
            if (ms < LATENCY_BUCKETS[i]) { bucket = i; break; }
        }
        latencyBuckets[bucket]++;
    }

    /** 生成快照。 */
    public DiagSnapshot snapshot() {
        long dispatchedNow = dispatched.get();
        long total = latencyTotal.get();
        double avg = dispatchedNow > 0 ? (double) total / dispatchedNow : 0d;
        long[] buckets = new long[latencyBuckets.length];
        synchronized (this) {
            System.arraycopy(latencyBuckets, 0, buckets, 0, latencyBuckets.length);
        }
        return new DiagSnapshot(
                accepted.get(),
                droppedQueueFull.get(),
                droppedUnavailable.get(),
                dispatchedNow,
                failed.get(),
                queuePeak.get(),
                avg,
                latencyMax.get(),
                buckets,
                fallbackChars.get());
    }

    /** 供内部复位使用（shutdown 后）。 */
    public void reset() {
        accepted.set(0);
        droppedQueueFull.set(0);
        droppedUnavailable.set(0);
        dispatched.set(0);
        failed.set(0);
        queuePeak.set(0);
        latencyMax.set(0);
        latencyTotal.set(0);
        fallbackChars.set(0);
        synchronized (this) {
            for (int i = 0; i < latencyBuckets.length; i++) latencyBuckets[i] = 0;
        }
    }
}
