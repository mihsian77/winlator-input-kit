package dev.mihsian.input.api;

import dev.mihsian.input.spi.FallbackSink;

/**
 * 把注入兜底直接接到剪贴板粘贴通道。
 *
 * <p>注入队列溢出、宿主断开或键位池耗尽时，{@code CharDispatcher} 会把字符攒成文本
 * 交给 {@link FallbackSink}；这个适配器把它转给 {@link WinlatorClipboard}，省去宿主
 * 自己写转发逻辑。剪贴板通道受节流限制且异步执行，{@link #deliver(String)} 不会阻塞
 * 派发线程。</p>
 */
public final class ClipboardFallbackSink implements FallbackSink {

    private final WinlatorClipboard clipboard;

    public ClipboardFallbackSink(WinlatorClipboard clipboard) {
        if (clipboard == null) throw new IllegalArgumentException("clipboard 不能为 null");
        this.clipboard = clipboard;
    }

    @Override
    public void deliver(String text) {
        if (text == null || text.isEmpty()) return;
        clipboard.submit(text);
    }
}
