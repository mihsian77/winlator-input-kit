package dev.mihsian.input.diag;

/**
 * 诊断快照。可直接 {@code toString()} 贴给开发者定位问题。
 */
public final class DiagSnapshot {

    public final long accepted;
    public final long droppedQueueFull;
    public final long droppedUnavailable;
    public final long dispatched;
    public final long failed;
    public final long queuePeak;
    public final double latencyAvgMs;
    public final long latencyMaxMs;
    /** 延迟分桶计数，依次为 &lt;1 / &lt;5 / &lt;10 / &lt;20 / &lt;50 / &gt;=50 毫秒。 */
    public final long[] latencyBuckets;
    /** 走兜底通道交付的累计字符数。 */
    public final long fallbackChars;

    DiagSnapshot(long accepted, long droppedQueueFull, long droppedUnavailable,
                 long dispatched, long failed, long queuePeak,
                 double latencyAvgMs, long latencyMaxMs, long[] latencyBuckets,
                 long fallbackChars) {
        this.accepted = accepted;
        this.droppedQueueFull = droppedQueueFull;
        this.droppedUnavailable = droppedUnavailable;
        this.dispatched = dispatched;
        this.failed = failed;
        this.queuePeak = queuePeak;
        this.latencyAvgMs = latencyAvgMs;
        this.latencyMaxMs = latencyMaxMs;
        this.latencyBuckets = latencyBuckets;
        this.fallbackChars = fallbackChars;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("入队 ").append(accepted)
          .append(" / 派发 ").append(dispatched)
          .append(" / 失败 ").append(failed).append('\n');
        sb.append("丢弃 队列满 ").append(droppedQueueFull)
          .append(" / 宿主不可用 ").append(droppedUnavailable).append('\n');
        sb.append("队列峰值 ").append(queuePeak)
          .append(" / 平均耗时 ").append(String.format("%.1f", latencyAvgMs)).append("ms")
          .append(" / 最大 ").append(latencyMaxMs).append("ms").append('\n');
        sb.append("耗时分布 <1:<").append(latencyBuckets[0])
          .append(" <5:").append(latencyBuckets[1])
          .append(" <10:").append(latencyBuckets[2])
          .append(" <20:").append(latencyBuckets[3])
          .append(" <50:").append(latencyBuckets[4])
          .append(" >=50:").append(latencyBuckets[5]);
        sb.append('\n').append("兜底交付字符 ").append(fallbackChars);
        return sb.toString();
    }
}
