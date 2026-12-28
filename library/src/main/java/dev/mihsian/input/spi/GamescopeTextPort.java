package dev.mihsian.input.spi;

/**
 * Linux Steam 运行时（gamescope + Xwayland）的文本输入端口。
 *
 * <p>GameNative 的 gamescope 会话里，Android 侧的 {@code XServer} 只是输入汇聚层，
 * {@code GamescopeInputSink.keyPress} 只发送 evdev 键码，keysym 会被丢弃；没有对应
 * 键位的字符要走 {@code XServer.injectCharacter} → {@code InputEventSink.text} →
 * {@code GameNativeDrm.nativeText} 进入 gamescope 的 input method。宿主把这几个方法
 * 接到自己的文本入口即可。</p>
 *
 * <p>删除通常由宿主转成 evdev Backspace / Delete 按键（例如通过
 * {@code GameNativeDrm.nativeKey} 或 {@code GamescopeInputSink} 的按键入口）。
 * 组合文本（preedit）默认不提交，由 {@code GamescopeTextRouter} 按 no-op 处理。</p>
 *
 * <p>Bannerlator / WinNative 的 gamescope 会话仍以宿主内嵌 Wayland compositor 承载
 * gamescope，优先使用 {@link WaylandTextPort}；只有确认 gamescope 未代理
 * {@code zwp_text_input_v3} 时才需要自行决定是否改走其他通道。</p>
 *
 * <p>实现要求：方法会被后台线程调用，必须线程安全。</p>
 */
public interface GamescopeTextPort {

    /** 提交一段最终文本。 */
    void commitText(String text);

    /** 删除光标前后字符，由宿主转成 Backspace / Delete 按键。 */
    void deleteSurroundingText(int beforeLength, int afterLength);

    /** 当前 gamescope 会话是否可接收文本输入。 */
    boolean isAvailable();
}
