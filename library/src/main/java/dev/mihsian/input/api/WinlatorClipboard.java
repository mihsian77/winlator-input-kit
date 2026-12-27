package dev.mihsian.input.api;

import dev.mihsian.input.core.ClipboardPaster;
import dev.mihsian.input.spi.ClipboardPort;

/**
 * 剪贴板粘贴通道的对外门面，对应分支实现里的「模拟 Ctrl+V」模式。
 *
 * <p>与 {@link WinlatorInput}（逐字符注入）是并列的两条通路，由宿主按输入模式选择：
 * 逐字注入丢字的程序走这里，其余走 {@link WinlatorInput}。宿主切换模式时调用
 * {@link #cancelPending()} 清掉还没粘贴的文本。</p>
 *
 * <pre>{@code
 * WinlatorClipboard clipboard = WinlatorClipboard.create(port);
 * clipboard.submit("你好");   // setClipboardText -> 模拟 Ctrl+V，默认 1900ms 节流
 * }</pre>
 */
public final class WinlatorClipboard {

    private final ClipboardPaster paster;

    private WinlatorClipboard(ClipboardPaster paster) {
        this.paster = paster;
    }

    /** 用默认节流间隔（1900ms）创建。 */
    public static WinlatorClipboard create(ClipboardPort port) {
        return create(port, ClipboardPaster.DEFAULT_MIN_INTERVAL_MS, null);
    }

    /** 指定最小间隔创建，单位毫秒。 */
    public static WinlatorClipboard create(ClipboardPort port, long minIntervalMs) {
        return create(port, minIntervalMs, null);
    }

    /** 指定最小间隔和日志创建，使用默认排队上限。 */
    public static WinlatorClipboard create(ClipboardPort port, long minIntervalMs, Logger logger) {
        return create(port, minIntervalMs, logger, ClipboardPaster.DEFAULT_QUEUE_CAPACITY);
    }

    /** 指定最小间隔、日志和待粘贴文本排队上限创建。 */
    public static WinlatorClipboard create(ClipboardPort port, long minIntervalMs, Logger logger, int queueCapacity) {
        return new WinlatorClipboard(new ClipboardPaster(port, minIntervalMs, logger, queueCapacity));
    }

    /**
     * 提交一段文本。空文本直接忽略；宿主不可用时返回 {@link CommitResult#DROPPED_UNAVAILABLE}，
     * 排队已满时返回 {@link CommitResult#DROPPED_QUEUE_FULL}。
     */
    public CommitResult submit(String text) {
        return paster.submit(text);
    }

    /** 宿主当前是否可接收输入。 */
    public boolean isAvailable() {
        return paster.isAvailable();
    }

    /** 队列中待粘贴文本数。 */
    public int pending() {
        return paster.pending();
    }

    /** 丢弃还没粘贴的文本，以及正在节流等待的那一条。 */
    public void cancelPending() {
        paster.cancelPending();
    }

    /** 停止并释放。之后本实例不可再用。 */
    public void shutdown() {
        paster.shutdown();
    }
}
