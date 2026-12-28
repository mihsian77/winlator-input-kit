package dev.mihsian.input.spi;

/**
 * Wayland 显示后端的文本输入端口（{@code zwp_text_input_v3}）。
 *
 * <p>Wayland 会话里 Wine 使用 {@code winewayland.drv}，文本不再经过 X11 的
 * keymap / keysym 链路，而是由宿主内嵌 compositor 通过 {@code zwp_text_input_v3}
 * 发给当前焦点客户端。宿主把这几个方法接到自己的 compositor 入口即可，例如
 * WinNative / Bannerlator 的 {@code WaylandCompositor.textInputCommit} /
 * {@code textInputPreedit} / {@code textInputDelete}。</p>
 *
 * <p>按键事件（方向键、Esc、快捷键）不走本接口，仍由宿主自己通过
 * {@code wl_keyboard} 发送。{@code winewayland} 不处理
 * {@code delete_surrounding_text}，删除在宿主侧通常转成 {@code wl_keyboard} 上的
 * Backspace / Delete 按键；WinNative / Bannerlator 的
 * {@code WaylandCompositor.textInputDelete} 已经这样处理。</p>
 *
 * <p>实现要求：方法会被后台线程调用，必须线程安全。</p>
 */
public interface WaylandTextPort {

    /** 提交一段最终文本。 */
    void commitText(String text);

    /** 更新或清空组合文本（空字符串表示清空）。 */
    void preedit(String text);

    /** 删除光标前后字符，由宿主转成 Backspace / Delete 按键。 */
    void deleteSurroundingText(int beforeLength, int afterLength);

    /** 当前 Wayland 会话是否可接收文本输入。 */
    boolean isAvailable();
}
