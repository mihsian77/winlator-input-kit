package dev.mihsian.input.api;

import dev.mihsian.input.android.KeyEventBridge;
import dev.mihsian.input.spi.GamescopeTextPort;

/**
 * Linux Steam 运行时（gamescope + Xwayland）的文本路由：把文本和删除交给宿主的
 * {@link GamescopeTextPort}，不走 {@link WinlatorTextRouter} 的 Java keymap / keysym
 * 注入。
 *
 * <p>面向 GameNative 的 gamescope 会话：{@code GamescopeInputSink.keyPress} 只转发
 * evdev 键码，不携带 keysym，带不了非 US 布局字符；无键位字符由宿主
 * {@code XServer.injectCharacter} 走到 {@code InputEventSink.text} →
 * {@code GameNativeDrm.nativeText}。</p>
 *
 * <ul>
 *   <li>{@link #commit(CharSequence)}：非空且代理对合法时调用
 *       {@link GamescopeTextPort#commitText(String)}；</li>
 *   <li>{@link #preedit(CharSequence)}：no-op，组合文本不提交（host 若支持
 *       preedit 可在自己的端口/输入法连接里另接）；</li>
 *   <li>{@link #deleteBackward(int)} / {@link #deleteForward(int)} /
 *       {@link #deleteSurroundingText(int, int)}：交给宿主转成 Backspace / Delete；</li>
 *   <li>{@link #handleKeyEvent}：只接管 {@code ACTION_MULTIPLE} 的整段文本，
 *       单键按下/抬起返回 false，继续走宿主自己的 evdev 按键路径。</li>
 * </ul>
 *
 * <p>Bannerlator / WinNative 的 gamescope 会话通常仍由内嵌 Wayland compositor 承载，
 * 优先用 {@link WaylandTextRouter}；本路由用于 GameNative 这类直接把输入注入
 * gamescope seat 的宿主。构造后不可再用其他后端；切换会话时按实际宿主重建路由。</p>
 */
public final class GamescopeTextRouter implements TextInputRouter {

    private final GamescopeTextPort port;
    private final Logger logger;
    private volatile boolean shutdown;

    public GamescopeTextRouter(GamescopeTextPort port) {
        this(port, Logger.NONE);
    }

    public GamescopeTextRouter(GamescopeTextPort port, Logger logger) {
        if (port == null) throw new IllegalArgumentException("port 不能为 null");
        this.port = port;
        this.logger = logger != null ? logger : Logger.NONE;
    }

    @Override
    public CommitResult commit(CharSequence text) {
        if (shutdown) return CommitResult.DROPPED_UNAVAILABLE;
        if (text == null || text.length() == 0) return CommitResult.ACCEPTED;
        if (!hasValidSurrogates(text)) return CommitResult.DROPPED_INVALID;
        if (!isAvailable()) return CommitResult.DROPPED_UNAVAILABLE;
        try {
            port.commitText(text.toString());
            return CommitResult.ACCEPTED;
        } catch (Throwable t) {
            logger.warn("gamescope 文本提交失败", t);
            return CommitResult.DROPPED_UNAVAILABLE;
        }
    }

    @Override
    public CommitResult commit(int codePoint) {
        if (shutdown) return CommitResult.DROPPED_UNAVAILABLE;
        if (!isValidCodePoint(codePoint)) return CommitResult.DROPPED_INVALID;
        return commit(new String(Character.toChars(codePoint)));
    }

    @Override
    public void preedit(CharSequence text) {
        // gamescope 的 nativeText 只接受最终文本；组合文本不提交，避免把拼音字母写进游戏。
    }

    @Override
    public CommitResult deleteBackward(int count) {
        return deleteSurroundingText(Math.max(0, count), 0);
    }

    @Override
    public CommitResult deleteForward(int count) {
        return deleteSurroundingText(0, Math.max(0, count));
    }

    @Override
    public CommitResult deleteSurroundingText(int beforeLength, int afterLength) {
        if (shutdown) return CommitResult.DROPPED_UNAVAILABLE;
        int before = Math.max(0, beforeLength);
        int after = Math.max(0, afterLength);
        if (before == 0 && after == 0) return CommitResult.ACCEPTED;
        if (!isAvailable()) return CommitResult.DROPPED_UNAVAILABLE;
        try {
            port.deleteSurroundingText(before, after);
            return CommitResult.ACCEPTED;
        } catch (Throwable t) {
            logger.warn("gamescope 删除失败", t);
            return CommitResult.DROPPED_UNAVAILABLE;
        }
    }

    @Override
    public boolean handleKeyEvent(int action, String characters, int unicodeChar, int repeatCount) {
        if (action != KeyEventBridge.ACTION_MULTIPLE) return false;
        boolean hasChars = characters != null && !characters.isEmpty();
        boolean hasRepeat = repeatCount > 0 && KeyEventBridge.isPrintable(unicodeChar);
        if (!hasChars && !hasRepeat) return false;
        if (hasChars) commit(characters);
        if (hasRepeat) {
            for (int i = 0; i < repeatCount; i++) commit(unicodeChar);
        }
        return true;
    }

    /** 处理一次按键事件（不处理 repeatCount）。 */
    public boolean handleKeyEvent(int action, String characters, int unicodeChar) {
        return handleKeyEvent(action, characters, unicodeChar, 0);
    }

    /** 宿主 gamescope 文本入口当前是否可用。 */
    public boolean isAvailable() {
        if (shutdown) return false;
        try {
            return port.isAvailable();
        } catch (Throwable t) {
            logger.warn("gamescope 端口可用性检查失败", t);
            return false;
        }
    }

    /** 停止本路由继续接收输入；不会关闭宿主 gamescope 会话。 */
    public void shutdown() {
        shutdown = true;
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

    private static boolean isValidCodePoint(int cp) {
        return Character.isValidCodePoint(cp)
                && !(cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE);
    }
}
