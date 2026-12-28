package dev.mihsian.input.spi;

/**
 * 宿主端剪贴板粘贴通道：把文本放进 X11 CLIPBOARD，再模拟 Ctrl+V。
 *
 * <p>对应 Winlator 分支里的「模拟 Ctrl+V」模式：逐字注入会丢字或断字的程序（老游戏、
 * 部分自带输入框的游戏）改用整段剪贴板粘贴更稳。库负责排队、最小间隔节流和切换
 * 模式时的取消，宿主只提供两个动作。</p>
 *
 * <p>{@link #setClipboardText} 写入的文本由宿主的 {@code ConvertSelection} 用
 * {@code X11ClipboardSelection} 应答请求；{@link #sendPasteShortcut} 的按键时序
 * 常见实现是 Ctrl 按下 20ms → V 按下 50ms → V 抬起 20ms → Ctrl 抬起 30ms。</p>
 *
 * <p>实现要求：两个方法都会被后台线程调用，必须线程安全。宿主若已有安卓剪贴板
 * 与 Wine 的共享桥，需要自己决定剪贴板所有权归谁，避免两条桥互相覆盖选区。</p>
 */
public interface ClipboardPort {

    /**
     * 把文本设为 X11 CLIPBOARD 选区内容。
     *
     * @param text 非空文本
     */
    void setClipboardText(String text);

    /** 向 XServer 发送一次完整的 Ctrl+V 按键序列。 */
    void sendPasteShortcut();

    /** XServer 当前是否可接收事件。 */
    boolean isAvailable();
}
