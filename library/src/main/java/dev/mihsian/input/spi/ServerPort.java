package dev.mihsian.input.spi;

/**
 * 宿主端实现点：把字符注入能力抽象成两个方法。
 *
 * <p>本库不依赖任何具体的 XServer 类型。不同 Winlator 分支的 {@code XServer} 类
 * 位于不同包（{@code com.winlator.xserver} / {@code com.winlator.cmod.xserver}），
 * 编译期无法共用，因此宿主需要在此接口上做一层薄包装：把本库传入的整数 keycode
 * 转成自己分支的键对象，再调用真实的注入方法。</p>
 *
 * <p>实现要求：两个方法都会被后台线程调用，必须线程安全。</p>
 */
public interface ServerPort {

    /**
     * 发送一次按键按下。
     *
     * @param keycode 物理键码（含义由宿主决定，本库只做透传）
     * @param keysym  本次按键要携带的键符；为 0 表示沿用该键码当前映射
     */
    void press(int keycode, int keysym);

    /**
     * 发送一次按键抬起。
     *
     * @param keycode 与 {@link #press} 使用的同一个键码
     */
    void release(int keycode);

    /**
     * XServer 当前是否可接收事件。
     *
     * <p>完成初始化前或窗口销毁后应返回 false，避免向已失效的连接写事件。</p>
     */
    boolean isAvailable();
}
