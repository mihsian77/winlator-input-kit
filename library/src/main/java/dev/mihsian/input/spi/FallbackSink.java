package dev.mihsian.input.spi;

/**
 * 兜底通道：键位注入不可用时把文本交给宿主处理。
 *
 * <p>用途是队列溢出或 XServer 断开时，不直接丢字符，而是攒成一段文本交给宿主
 * 走剪贴板粘贴。攒多少由 {@code InputConfig.fallbackLimit} 决定，宿主在合适的
 * 时机调用 {@code WinlatorInput.flushFallback()} 把剩余内容交付。</p>
 *
 * <p>实现要求：会被后台线程调用，必须线程安全；交付可能发生在非主线程，宿主
 * 若要用 Android 剪贴板，需自行切主线程。</p>
 */
public interface FallbackSink {

    /**
     * 交付一段文本。
     *
     * @param text 非空文本，调用方已保证不为 null
     */
    void deliver(String text);
}
