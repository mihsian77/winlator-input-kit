package dev.mihsian.input.api;

import dev.mihsian.input.android.KeyEventBridge;
import dev.mihsian.input.diag.DiagSnapshot;

/**
 * X11 系显示后端的注入 / 剪贴板双通路统一入口。
 *
 * <p>Wayland 后端（{@code winewayland.drv}）不走 X11 keymap，改用
 * {@link WaylandTextRouter} 和宿主 {@code WaylandTextPort}。</p>
 *
 * <p>{@link WinlatorInput} 与 {@link WinlatorClipboard} 是并行的两条通路，宿主通常
 * 还要自己记当前模式、切模式时清另一边的队列、分别处理 {@code KeyEvent} 和
 * {@code InputConnection}。这个类把这些收拢成一件事：</p>
 * <ul>
 *   <li>文本按当前模式提交，控制字符（退格、换行、Tab、DEL）始终走注入；</li>
 *   <li>切换模式时只清旧通道未完成的内容，不打断当前字符的抬键；</li>
 *   <li>删除键始终走注入，剪贴板模式下也能正常退格/删除；</li>
 *   <li>{@link #handleKeyEvent} 按当前模式路由 {@code ACTION_MULTIPLE} 等事件。</li>
 * </ul>
 *
 * <p>没有剪贴板通道时可以只用 {@link Mode#INJECT}。构造后可随时用
 * {@link #setMode(Mode)} 切换。</p>
 */
public final class WinlatorTextRouter implements TextInputRouter {

    public enum Mode {
        /** 逐字符注入。 */
        INJECT,
        /** X11 剪贴板 + 模拟 Ctrl+V。 */
        CLIPBOARD
    }

    private final WinlatorInput input;
    private final WinlatorClipboard clipboard;
    private volatile Mode mode;

    public WinlatorTextRouter(WinlatorInput input, WinlatorClipboard clipboard, Mode initialMode) {
        if (input == null) throw new IllegalArgumentException("input 不能为 null");
        if (initialMode == null) throw new IllegalArgumentException("initialMode 不能为 null");
        if (initialMode == Mode.CLIPBOARD && clipboard == null) {
            throw new IllegalArgumentException("剪贴板模式需要提供 WinlatorClipboard");
        }
        this.input = input;
        this.clipboard = clipboard;
        this.mode = initialMode;
    }

    /** 只有逐字注入通道的便捷构造。 */
    public static WinlatorTextRouter injectOnly(WinlatorInput input) {
        return new WinlatorTextRouter(input, null, Mode.INJECT);
    }

    public Mode mode() {
        return mode;
    }

    /**
     * 切换模式。旧通道中尚未处理的文本会被取消，当前正在发送的字符/粘贴不会被打断。
     */
    public void setMode(Mode newMode) {
        if (newMode == null) throw new IllegalArgumentException("newMode 不能为 null");
        if (newMode == Mode.CLIPBOARD && clipboard == null) {
            throw new IllegalArgumentException("剪贴板模式需要提供 WinlatorClipboard");
        }
        Mode old;
        synchronized (this) {
            old = mode;
            if (old == newMode) return;
            mode = newMode;
        }
        if (old == Mode.INJECT) input.cancelPending();
        else if (clipboard != null) clipboard.cancelPending();
    }

    /**
     * 提交一段文本。剪贴板模式下的纯控制文本（例如单独的换行）仍走注入通道。
     */
    @Override
    public CommitResult commit(CharSequence text) {
        if (text == null || text.length() == 0) return CommitResult.ACCEPTED;
        if (!hasValidSurrogates(text)) return CommitResult.DROPPED_INVALID;
        if (mode == Mode.CLIPBOARD && clipboard != null && !needsInjection(text)) {
            return clipboard.submit(text.toString());
        }
        return input.commitText(text);
    }

    /**
     * 提交单个码位。控制字符和非法码位交给注入通道，其余按当前模式处理。
     */
    @Override
    public CommitResult commit(int codePoint) {
        if (!isValidCodepoint(codePoint) || Character.isISOControl(codePoint)) {
            return input.commit(codePoint);
        }
        if (mode == Mode.CLIPBOARD && clipboard != null) {
            return clipboard.submit(new String(Character.toChars(codePoint)));
        }
        return input.commit(codePoint);
    }

    /** 退格。剪贴板模式下同样走注入通道。 */
    @Override
    public CommitResult deleteBackward(int count) {
        return input.backspace(count);
    }

    /** 向后删除。剪贴板模式下同样走注入通道。 */
    @Override
    public CommitResult deleteForward(int count) {
        return input.deleteForward(count);
    }

    /** 按前后方向分别删除；X11 路由把两侧都交给注入通道。 */
    @Override
    public CommitResult deleteSurroundingText(int beforeLength, int afterLength) {
        CommitResult before = beforeLength > 0 ? deleteBackward(beforeLength) : CommitResult.ACCEPTED;
        CommitResult after = afterLength > 0 ? deleteForward(afterLength) : CommitResult.ACCEPTED;
        return before != CommitResult.ACCEPTED ? before : after;
    }

    /** X11 没有把组合文本送进 Wine 的通道，组合状态由输入法连接本地维护。 */
    @Override
    public void preedit(CharSequence text) {
        // 不注入 composing 文本，避免拼音字母和候选汉字一起进 Wine。
    }

    /**
     * 处理一次按键事件，签名与 {@link KeyEventBridge} 一致。
     *
     * @return true 表示已消费，宿主应直接返回；false 交回物理键位路径
     */
    @Override
    public boolean handleKeyEvent(int action, String characters, int unicodeChar, int repeatCount) {
        if (mode == Mode.CLIPBOARD && clipboard != null) {
            return KeyEventBridge.handleClipboard(clipboard, action, characters);
        }
        return KeyEventBridge.handle(input, action, characters, unicodeChar, repeatCount);
    }

    /** 处理一次按键事件（不处理 repeatCount）。 */
    public boolean handleKeyEvent(int action, String characters, int unicodeChar) {
        return handleKeyEvent(action, characters, unicodeChar, 0);
    }

    /** 取消两条通道里尚未处理的文本。 */
    public void cancelPending() {
        input.cancelPending();
        if (clipboard != null) clipboard.cancelPending();
    }

    /** 立即交付注入兜底缓冲。 */
    public void flushFallback() {
        input.flushFallback();
    }

    public int pendingFallback() {
        return input.pendingFallback();
    }

    public int pendingInput() {
        return input.pending();
    }

    public int pendingClipboard() {
        return clipboard != null ? clipboard.pending() : 0;
    }

    public DiagSnapshot diag() {
        return input.diag();
    }

    /** 停止两条通道。之后本实例不可再用。 */
    public void shutdown() {
        input.shutdown();
        if (clipboard != null) clipboard.shutdown();
    }

    private static boolean needsInjection(CharSequence text) {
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
            if (!Character.isISOControl(cp)) return false;
        }
        return true;
    }

    private static boolean hasValidSurrogates(CharSequence text) {
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= len || !Character.isLowSurrogate(text.charAt(i + 1))) return false;
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidCodepoint(int cp) {
        return Character.isValidCodePoint(cp)
                && !(cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE);
    }
}
