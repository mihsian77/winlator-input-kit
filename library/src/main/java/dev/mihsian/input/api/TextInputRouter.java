package dev.mihsian.input.api;

/**
 * 输入路由的公共接口。
 *
 * <p>{@link WinlatorTextRouter} 面向 X11 系显示后端（逐字注入 / X11 剪贴板粘贴），
 * {@link WaylandTextRouter} 面向 Wayland 显示后端（{@code zwp_text_input_v3}），
 * {@link GamescopeTextRouter} 面向直接注入 gamescope seat 的 Linux Steam 会话
 * （GameNative）。{@code WinlatorInputConnection} 和宿主按键桥只依赖这一层，不关心当前
 * 会话用的是哪个显示后端。</p>
 */
public interface TextInputRouter {

    /** 提交一段文本。 */
    CommitResult commit(CharSequence text);

    /** 提交单个码位。 */
    CommitResult commit(int codePoint);

    /** 向前删除若干个字符。 */
    CommitResult deleteBackward(int count);

    /** 向后删除若干个字符。 */
    CommitResult deleteForward(int count);

    /** 删除光标前后字符；0 表示不删对应方向。 */
    CommitResult deleteSurroundingText(int beforeLength, int afterLength);

    /** 更新组合文本；X11 路由不把组合文本注入 Wine，Wayland 路由交给 compositor。 */
    void preedit(CharSequence text);

    /**
     * 处理一次按键事件，签名与 {@code KeyEventBridge} 一致。
     *
     * @return true 表示已消费，宿主应直接返回；false 交回物理键位路径
     */
    boolean handleKeyEvent(int action, String characters, int unicodeChar, int repeatCount);
}
