package dev.mihsian.input.policy;

/**
 * 内置的键位策略。
 *
 * <p>键码取值遵循 X.Org evdev 标准（input event code + 8）。如果目标分支的
 * 键位表不同，直接调用 {@link #custom(int[], boolean, String)} 传入自己的键码。</p>
 */
public final class SlotPolicies {

    /** 小键盘 16 键：绝大多数游戏和办公软件不会用到，适合作为桩键池。 */
    private static final int[] STUB_KEYCODES = {
            90,  // KP_0
            87,  // KP_1
            88,  // KP_2
            89,  // KP_3
            83,  // KP_4
            84,  // KP_5
            85,  // KP_6
            79,  // KP_7
            80,  // KP_8
            81,  // KP_9
            91,  // KP_Decimal
            106, // KP_Divide
            63,  // KP_Multiply
            82,  // KP_Subtract
            86,  // KP_Add
            104  // KP_Enter
    };

    private SlotPolicies() {}

    /**
     * 小键盘桩键池。
     *
     * <p>借用前需要保存原键符、注入后还原，所以要求宿主实现 {@code MutableKeymap}。</p>
     */
    public static SlotPolicy stub() {
        return custom(STUB_KEYCODES, true, "STUB_KP");
    }

    /**
     * 专用键：一个固定的键码承载所有字符，不做键符改写。
     *
     * <p>适用于宿主本来就支持"按下时随事件携带键符"的分支。相比桩键池不占用任何
     * 用户键位，代价是所有字符都走同一个键码，某些程序会按物理键做快捷键判断。</p>
     *
     * @param keycode 专用键码
     */
    public static SlotPolicy dedicated(int keycode) {
        return custom(new int[]{keycode}, false, "DEDICATED");
    }

    /**
     * 自定义键码集合。
     *
     * @param keycodes           键码数组，长度至少 1
     * @param needsMutableKeymap 是否需要改写键符
     * @param name               诊断中显示的名称
     */
    public static SlotPolicy custom(final int[] keycodes, final boolean needsMutableKeymap, final String name) {
        if (keycodes == null || keycodes.length == 0) {
            throw new IllegalArgumentException("keycodes 不能为空");
        }
        final int[] snapshot = keycodes.clone();
        return new SlotPolicy() {
            @Override public int[] keycodes() { return snapshot.clone(); }
            @Override public boolean needsMutableKeymap() { return needsMutableKeymap; }
            @Override public String name() { return name; }
        };
    }
}
