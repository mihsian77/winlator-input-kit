package dev.mihsian.input.api;

import dev.mihsian.input.core.CharDispatcher;
import dev.mihsian.input.diag.DiagSnapshot;
import dev.mihsian.input.spi.ServerPort;

/**
 * 对外门面。宿主只需要跟这一个类打交道。
 *
 * <p>典型接入（以某个分支的 {@code XServer} 为例）：</p>
 * <pre>{@code
 * WinlatorInput input = WinlatorInput.create(
 *     new ServerPort() {
 *         public void press(int keycode, int keysym) { xServer.injectKeyPress(map[keycode], keysym); }
 *         public void release(int keycode)            { xServer.injectKeyRelease(map[keycode]); }
 *         public boolean isAvailable()                { return xServer.isConnected(); }
 *     },
 *     InputConfig.builder().slotPolicy(SlotPolicies.dedicated(120)).build()
 * );
 * input.commitText("你好");
 * }</pre>
 *
 * <p>用桩键池（{@code InputConfig.defaults()} / {@code BranchPresets.bionic()}）时，
 * 宿主端口还要实现 {@code MutableKeymap} 保存并还原键符，否则 {@code create} 会抛
 * {@link IllegalArgumentException}。</p>
 */
public final class WinlatorInput {

    private final CharDispatcher dispatcher;

    private WinlatorInput(CharDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    /**
     * 创建实例。
     *
     * @param port   宿主实现
     * @param config 配置，传 null 时使用默认
     */
    public static WinlatorInput create(ServerPort port, InputConfig config) {
        return new WinlatorInput(new CharDispatcher(port, config != null ? config : InputConfig.defaults()));
    }

    /** 用默认配置创建。 */
    public static WinlatorInput create(ServerPort port) {
        return create(port, null);
    }

    /**
     * 提交单个码位（已展开代理对的完整码位）。
     */
    public CommitResult commit(int codepoint) {
        return dispatcher.offer(codepoint);
    }

    /**
     * 提交一段文本，内部会自动展开代理对。
     */
    public CommitResult commitText(CharSequence text) {
        return dispatcher.offerText(text);
    }

    /** 提交单个字符。代理项会返回 {@link CommitResult#DROPPED_INVALID}。 */
    public CommitResult commitChar(char ch) {
        return dispatcher.offer(ch);
    }

    /**
     * 发送 {@code count} 个退格键。用于输入法删除已提交文本或宿主快捷删除；
     * 数量超过快速注入阈值时整段按快速时序派发。
     */
    public CommitResult backspace(int count) {
        return repeatControl('\b', count);
    }

    /** 发送 {@code count} 个 Delete 键（向后删除）。 */
    public CommitResult deleteForward(int count) {
        return repeatControl('\u007F', count);
    }

    private CommitResult repeatControl(char control, int count) {
        if (count <= 0) return CommitResult.ACCEPTED;
        char[] chars = new char[count];
        java.util.Arrays.fill(chars, control);
        return dispatcher.offerText(new String(chars));
    }

    /** 宿主当前是否可接收输入。 */
    public boolean isAvailable() {
        return dispatcher.isAvailable();
    }

    /** 队列中待处理数量。 */
    public int pending() {
        return dispatcher.pending();
    }

    /** 键位池空闲数量。 */
    public int availableSlots() {
        return dispatcher.availableSlots();
    }

    /** 兜底缓冲区中尚未交付的字符数。未配置兜底时恒为 0。 */
    public int pendingFallback() {
        return dispatcher.pendingFallback();
    }

    /**
     * 立即交付兜底缓冲内容。宿主在 XServer 恢复、或用户切到可以粘贴的界面时调用。
     */
    public void flushFallback() {
        dispatcher.flushFallback();
    }

    /**
     * 丢弃尚未派发的字符（切换输入模式或关闭中文输入时用）。当前正在发送的字符会
     * 正常抬键并还原键符，不中断线程、不清诊断计数。
     *
     * @return 被丢弃的字符数
     */
    public int cancelPending() {
        return dispatcher.cancelPending();
    }

    /** 诊断快照，可 toString 直接贴出去。 */
    public DiagSnapshot diag() {
        return dispatcher.diag();
    }

    /** 停止并释放。之后本实例不可再用。 */
    public void shutdown() {
        dispatcher.shutdown();
    }
}
