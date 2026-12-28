package dev.mihsian.input.core;

import dev.mihsian.input.api.CommitResult;
import dev.mihsian.input.api.Logger;
import dev.mihsian.input.spi.ClipboardPort;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 剪贴板粘贴通道的串行执行器。
 *
 * <p>行为对齐各分支的「模拟 Ctrl+V」模式：后台线程一次处理一段文本，先设选区内容
 * 再发 Ctrl+V；两次粘贴之间至少间隔 {@code minIntervalMs}（默认取 1900ms，等
 * Wine 把上一次选区读完，也防连续粘贴把输入框搞乱）。{@link #cancelPending()} 会
 * 清空还没处理的文本并丢弃正在节流等待的那一条，与切换输入模式时的清队列一致。</p>
 */
public final class ClipboardPaster {

    /** 各分支实现使用的默认最小间隔。 */
    public static final long DEFAULT_MIN_INTERVAL_MS = 1900L;

    /** 默认排队上限：粘贴本身按秒节流，排太多只会积压过期文本。 */
    public static final int DEFAULT_QUEUE_CAPACITY = 16;

    private static final long IDLE_POLL_MS = 200L;

    private final ClipboardPort port;
    private final long minIntervalMs;
    private final Logger logger;
    private final BlockingQueue<String> queue;
    private final Object lock = new Object();

    private volatile Thread worker;
    private volatile boolean shutdown;
    private volatile long generation;
    private long lastDoneMs;

    public ClipboardPaster(ClipboardPort port, long minIntervalMs, Logger logger) {
        this(port, minIntervalMs, logger, DEFAULT_QUEUE_CAPACITY);
    }

    public ClipboardPaster(ClipboardPort port, long minIntervalMs, Logger logger, int queueCapacity) {
        if (port == null) throw new IllegalArgumentException("port 不能为 null");
        if (queueCapacity <= 0) throw new IllegalArgumentException("queueCapacity 必须大于 0");
        this.port = port;
        this.minIntervalMs = Math.max(0L, minIntervalMs);
        this.logger = logger != null ? logger : Logger.NONE;
        this.queue = new ArrayBlockingQueue<>(queueCapacity);
    }

    /** 提交一段要粘贴的文本。 */
    public CommitResult submit(String text) {
        if (shutdown) return CommitResult.DROPPED_UNAVAILABLE;
        if (text == null || text.isEmpty()) return CommitResult.ACCEPTED;
        if (!isAvailable()) {
            logger.warn("剪贴板通道不可用，丢弃文本", null);
            return CommitResult.DROPPED_UNAVAILABLE;
        }
        if (!queue.offer(text)) {
            logger.warn("剪贴板队列已满，丢弃文本", null);
            return CommitResult.DROPPED_QUEUE_FULL;
        }
        ensureWorker();
        return CommitResult.ACCEPTED;
    }

    /** 宿主当前是否可用。 */
    public boolean isAvailable() {
        try {
            return port.isAvailable();
        } catch (Throwable t) {
            logger.warn("isAvailable 抛出异常", t);
            return false;
        }
    }

    /** 队列中待处理文本数。 */
    public int pending() {
        return queue.size();
    }

    /**
     * 清空未处理的文本；正在节流等待的那一条也会在看到 generation 变化后跳过。
     * 已经发出的 Ctrl+V 无法撤回。
     */
    public void cancelPending() {
        generation++;
        queue.clear();
    }

    /** 停止并释放。之后本实例不可再用。 */
    public void shutdown() {
        shutdown = true;
        generation++;
        queue.clear();
        Thread t = worker;
        if (t != null) t.interrupt();
        synchronized (lock) {
            worker = null;
        }
    }

    private void ensureWorker() {
        synchronized (lock) {
            if (worker == null || !worker.isAlive()) {
                Thread t = new Thread(this::loop, "mihsian-clipboard");
                worker = t;
                t.setDaemon(true);
                t.start();
            }
        }
    }

    private void loop() {
        try {
            while (!shutdown) {
                String text;
                try {
                    text = queue.poll(IDLE_POLL_MS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (text == null) {
                    synchronized (lock) {
                        if (queue.isEmpty()) {
                            worker = null;
                            return;
                        }
                    }
                    continue;
                }
                long gen = generation;
                long wait = minIntervalMs - (System.currentTimeMillis() - lastDoneMs);
                if (lastDoneMs > 0 && wait > 0) {
                    try {
                        Thread.sleep(wait);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                if (gen != generation) continue;
                try {
                    port.setClipboardText(text);
                    port.sendPasteShortcut();
                    lastDoneMs = System.currentTimeMillis();
                } catch (Throwable t) {
                    logger.warn("剪贴板粘贴失败", t);
                    lastDoneMs = System.currentTimeMillis();
                }
            }
        } finally {
            synchronized (lock) {
                if (worker == Thread.currentThread()) worker = null;
            }
        }
    }
}
