package dev.mihsian.input.policy;

/**
 * 键位来源策略。
 *
 * <p>字符最终要挂在某个物理键码上发出去。不同宿主的可用键位不同：有的只能占用
 * 小键盘这类边角键，有的预留了专门的 IME 键码，有的提供一群自定义键位。</p>
 */
public interface SlotPolicy {

    /**
     * 可供借用的一组键码。
     *
     * <p>返回数组被视为只读，实现方应返回内部持有的副本或不可变数组。</p>
     */
    int[] keycodes();

    /**
     * 使用这些键位之前是否需要改写其键符映射。
     *
     * <p>桩键复用需要（借用前保存、注入后还原）；专用键不需要（键本身已有映射）。
     * 返回 true 但宿主没有实现 {@code MutableKeymap} 时，本库会退化为"只携带键符、不改写"。</p>
     */
    boolean needsMutableKeymap();

    /**
     * 策略名称，用于诊断输出。
     */
    String name();
}
