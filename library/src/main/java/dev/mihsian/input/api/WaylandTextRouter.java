package dev.mihsian.input.api;

import dev.mihsian.input.android.KeyEventBridge;
import dev.mihsian.input.spi.WaylandTextPort;

/**
 * Wayland 显示后端的文本路由：把文本、组合文本和删除交给宿主的
 * {@link WaylandTextPort}（{@code zwp_text_input_v3}），不再构造 X11 keysym。
 *
 * <p>Wayland 会话里 {@code winewayland.drv} 从内嵌 compositor 的 {@code wl_keyboard}
 * 收按键、从 {@code zwp_text_input_v3} 收输入法文本。X11 的
 * {@code XServer.injectKeyPress(keycode, keysym)} 改的是 Java XServer 的 keymap，
 * 镜像到 Wayland compositor 的只有 evdev 键码，带不过去非 US 布局字符。因此
 * Wayland 会话应使用本类而不是 {@link WinlatorTextRouter} 的注入/剪贴板模式。</p>
 *
 * <ul>
 *   <li>{@link #commit(CharSequence)}：非空且代理对合法时调用
 *       {@link WaylandTextPort#commitText(String)}；</li>
 *   <li>{@link #preedit(CharSequence)}：更新或清空组合文本；</li>
 *   <li>{@link #deleteBackward(int)} / {@link #deleteForward(int)} /
 *       {@link #deleteSurroundingText(int, int)}：交给宿主的删除入口，由宿主转成
 *       {@code wl_keyboard} 上的 Backspace / Delete；</li>
 *   <li>{@link #handleKeyEvent}：只接管 {@code ACTION_MULTIPLE} 的整段文本，
 *       单键按下/抬起返回 false，继续走宿主自己的 {@code wl_keyboard} 路径。</li>
 * </ul>
 *
 * <p>构造后不可再用其他后端；宿主切换显示后端时按会话重建路由即可。本类不持有
 * 宿主 compositor 的生命周期，{@link #shutdown()} 只停止本实例接收输入。</p>
 */
public final class WaylandTextRouter implements TextInputRouter {

    private final WaylandTextPort port;
    private final Logger logger;
    private volatile boolean shutdown;

    public WaylandTextRouter(WaylandTextPort port) {
        this(port, Logger.NONE);
    }

    public WaylandTextRouter(WaylandTextPort port, Logger logger) {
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
            logger.warn("Wayland 文本提交失败", t);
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
        if (shutdown) return;
        String value = text == null ? "" : text.toString();
        if (!hasValidSurrogates(value)) return;
        if (!isAvailable()) return;
        try {
            port.preedit(value);
        } catch (Throwable t) {
            logger.warn("Wayland 组合文本更新失败", t);
        }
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
            logger.warn("Wayland 删除失败", t);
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

    /** 宿主 compositor 当前是否可接收文本输入。 */
    public boolean isAvailable() {
        if (shutdown) return false;
        try {
            return port.isAvailable();
        } catch (Throwable t) {
            logger.warn("Wayland 端口可用性检查失败", t);
            return false;
        }
    }

    /** 停止本路由继续接收输入；不会关闭宿主 compositor。 */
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
