package dev.mihsian.input.core;

import dev.mihsian.input.api.CommitResult;
import dev.mihsian.input.api.InputConfig;
import dev.mihsian.input.api.Logger;
import dev.mihsian.input.diag.DiagSnapshot;
import dev.mihsian.input.policy.KeysymPolicy;
import dev.mihsian.input.policy.SlotPolicy;
import dev.mihsian.input.spi.FallbackSink;
import dev.mihsian.input.spi.MutableKeymap;
import dev.mihsian.input.spi.ServerPort;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 串行派发器。
 *
 * <p>字符在后台线程上一个一个处理，不走主线程，不会 ANR；队列有界，输入过快时
 * 丢弃并计数，不会无限堆积。空闲一段时间后线程自行退出，也不常驻。</p>
 *
 * <p>队列里存的是<b>码位</b>而不是 char：代理对（emoji、部分生僻字）必须先展开成
 * 完整码位再算 keysym，否则会被拆成两个代理值，发出去两个都不对。</p>
 */
public final class CharDispatcher {

    /** 队列空闲轮询间隔（毫秒）。超过这个时间没有新字符，线程退出。 */
    private static final long IDLE_POLL_MS = 200L;

    /** 键位池空时等待多久再试一次（毫秒）。 */
    private static final long SLOT_RETRY_WAIT_MS = 20L;

    private final ServerPort port;
    private final MutableKeymap mutable;
    private final KeysymPolicy keysymPolicy;
    private final SlotPolicy slotPolicy;
    private final SlotPool pool;
    private final int pressDurationMs;
    private final Logger logger;
    private final FallbackSink fallback;
    private final int fallbackLimit;
    private final StringBuilder fallbackBuffer = new StringBuilder();
    private final Object fallbackLock = new Object();
    private final dev.mihsian.input.diag.Counters counters = new dev.mihsian.input.diag.Counters();
    private final BlockingQueue<Integer> queue;

    private final Object lock = new Object();
    private volatile Thread worker;
    private volatile boolean shutdown;

    public CharDispatcher(ServerPort port, InputConfig config) {
        if (port == null) throw new IllegalArgumentException("port 不能为 null");
        if (config == null) throw new IllegalArgumentException("config 不能为 null");
        this.port = port;
        this.mutable = (port instanceof MutableKeymap) ? (MutableKeymap) port : null;
        this.keysymPolicy = config.keysymPolicy();
        this.slotPolicy = config.slotPolicy();
        this.pressDurationMs = config.pressDurationMs();
        this.logger = config.logger();
        this.fallback = config.fallbackSink();
        this.fallbackLimit = config.fallbackLimit();
        this.pool = new SlotPool(slotPolicy.keycodes());
        this.queue = new LinkedBlockingQueue<>(config.queueCapacity());
    }

    // ---------------------------------------------------------------- 入队

    /**
     * 提交单个码位。
     */
    public CommitResult offer(int codepoint) {
        if (shutdown) return CommitResult.DROPPED_UNAVAILABLE;
        if (!isAvailable()) {
            if (fallback != null) {
                appendFallback(codepoint);
                return CommitResult.ACCEPTED;
            }
            counters.onDroppedUnavailable();
            logger.warn("宿主不可用，丢弃码位 U+" + Integer.toHexString(codepoint), null);
            return CommitResult.DROPPED_UNAVAILABLE;
        }
        if (!queue.offer(codepoint)) {
            if (fallback != null) {
                appendFallback(codepoint);
                return CommitResult.ACCEPTED;
            }
            counters.onDroppedQueueFull();
            logger.warn("队列已满，丢弃码位 U+" + Integer.toHexString(codepoint), null);
            return CommitResult.DROPPED_QUEUE_FULL;
        }
        counters.onAccepted();
        counters.onQueueDepth(queue.size());
        ensureWorker();
        return CommitResult.ACCEPTED;
    }

    /**
     * 提交一段文本。代理对会被正确展开成单个码位。
     *
     * <p>遇到队列满时停止继续入队并返回该结果，已经入队的部分不会回滚。</p>
     */
    public CommitResult offerText(CharSequence text) {
        if (text == null || text.length() == 0) return CommitResult.ACCEPTED;
        CommitResult last = CommitResult.ACCEPTED;
        int i = 0;
        int len = text.length();
        while (i < len) {
            char c = text.charAt(i);
            int cp;
            if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(text.charAt(i + 1))) {
                cp = Character.toCodePoint(c, text.charAt(i + 1));
                i += 2;
            } else {
                cp = c;
                i += 1;
            }
            last = offer(cp);
            if (last != CommitResult.ACCEPTED) return last;
        }
        return last;
    }

    // ---------------------------------------------------------------- 状态

    /** 宿主当前是否可用。 */
    public boolean isAvailable() {
        try {
            return port.isAvailable();
        } catch (Throwable t) {
            logger.warn("isAvailable 抛出异常", t);
            return false;
        }
    }

    /** 队列中待处理数量。 */
    public int pending() {
        return queue.size();
    }

    /** 键位池当前空闲数量。 */
    public int availableSlots() {
        return pool.available();
    }

    /** 兜底缓冲区中尚未交付的字符数。 */
    public int pendingFallback() {
        synchronized (fallbackLock) {
            return fallbackBuffer.length();
        }
    }

    /**
     * 立即交付兜底缓冲里的内容。没有内容或未配置兜底时无动作。
     */
    public void flushFallback() {
        if (fallback == null) return;
        String text;
        synchronized (fallbackLock) {
            if (fallbackBuffer.length() == 0) return;
            text = fallbackBuffer.toString();
            fallbackBuffer.setLength(0);
        }
        deliver(text);
    }

    /** 后台线程是否在跑。 */
    public boolean isWorkerAlive() {
        Thread t = worker;
        return t != null && t.isAlive();
    }

    /** 诊断快照。 */
    public DiagSnapshot diag() {
        return counters.snapshot();
    }

    /**
     * 停止派发并清空队列。调用后本实例不可再用。
     */
    public void shutdown() {
        shutdown = true;
        Thread t = worker;
        if (t != null) t.interrupt();
        queue.clear();
        synchronized (lock) {
            worker = null;
        }
        counters.reset();
    }

    // ---------------------------------------------------------------- 兜底

    private void appendFallback(int codepoint) {
        String chunk;
        try {
            chunk = new String(Character.toChars(codepoint));
        } catch (IllegalArgumentException e) {
            logger.warn("非法码位 U+" + Integer.toHexString(codepoint), e);
            return;
        }
        String toDeliver = null;
        synchronized (fallbackLock) {
            fallbackBuffer.append(chunk);
            if (fallbackBuffer.length() >= fallbackLimit) {
                toDeliver = fallbackBuffer.toString();
                fallbackBuffer.setLength(0);
            }
        }
        if (toDeliver != null) deliver(toDeliver);
    }

    private void deliver(String text) {
        try {
            fallback.deliver(text);
            counters.onFallback(text.length());
        } catch (Throwable t) {
            counters.onFailed();
            logger.warn("兜底交付失败", t);
        }
    }

    // ---------------------------------------------------------------- 内部

    private void ensureWorker() {
        synchronized (lock) {
            if (worker == null || !worker.isAlive()) {
                Thread t = new Thread(this::loop, "mihsian-input");
                worker = t;
                t.setDaemon(true);
                t.start();
            }
        }
    }

    private void loop() {
        try {
            while (!shutdown) {
                Integer cp;
                try {
                    cp = queue.poll(IDLE_POLL_MS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (cp == null) {
                    synchronized (lock) {
                        if (queue.isEmpty()) {
                            worker = null;
                            return;
                        }
                    }
                    continue;
                }
                dispatch(cp);
            }
        } catch (Throwable t) {
            logger.warn("派发线程异常退出", t);
        } finally {
            synchronized (lock) {
                if (worker == Thread.currentThread()) worker = null;
            }
        }
    }

    private void dispatch(int codepoint) {
        int keysym = keysymPolicy.toKeysym(codepoint);

        int slot = pool.acquire();
        if (slot == SlotPool.NONE) {
            try {
                Thread.sleep(SLOT_RETRY_WAIT_MS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            }
            slot = pool.acquire();
        }
        if (slot == SlotPool.NONE) {
            counters.onFailed();
            logger.warn("键位池全部占用，丢弃 U+" + Integer.toHexString(codepoint), null);
            return;
        }

        boolean needRestore = false;
        int saved = 0;
        boolean pressed = false;
        long startNs = System.nanoTime();
        try {
            if (slotPolicy.needsMutableKeymap() && mutable != null) {
                saved = mutable.getKeysym(slot);
                needRestore = true;
                mutable.setKeysym(slot, keysym);
            }
            port.press(slot, keysym);
            pressed = true;
            Thread.sleep(pressDurationMs);
        }
        catch (Throwable t) {
            logger.warn("派发 U+" + Integer.toHexString(codepoint) + " 失败", t);
        }
        finally {
            // 借到键位就一定要抬起来：sleep 被中断、宿主抛异常都不能把键留在按下态
            try {
                port.release(slot);
            }
            catch (Throwable t) {
                logger.warn("抬起失败 keycode=" + slot, t);
            }
            if (pressed) counters.onDispatched();
            else counters.onFailed();

            if (needRestore) {
                try {
                    mutable.setKeysym(slot, saved);
                } catch (Throwable t) {
                    logger.warn("还原键符失败 keycode=" + slot, t);
                }
            }
            pool.release(slot);
            counters.onLatency((System.nanoTime() - startNs) / 1_000_000L);
        }
    }
}
