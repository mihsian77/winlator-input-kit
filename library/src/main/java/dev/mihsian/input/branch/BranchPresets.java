package dev.mihsian.input.branch;

import dev.mihsian.input.api.InputConfig;
import dev.mihsian.input.policy.KeysymPolicies;
import dev.mihsian.input.policy.SlotPolicies;

/**
 * 各分支的现成配置。
 *
 * <p>这些取值来自对各 Winlator 分支实现的核对：</p>
 * <ul>
 *   <li>bionic 系：{@code X11ClipboardManager} 用固定小键盘 KP_0 作载体，
 *       keysym 走标准 Unicode 写法（超出 Latin-1 才加 0x01000000）</li>
 *   <li>nm：{@code Keyboard.injectUnicodeChar} 用 KEY_IME(120) 作载体，
 *       所有码位一律加 0x01000000 前缀</li>
 *   <li>ewt45 系（pulse 等）：{@code E02_KeyInput} 从自定义键池里借键，
 *       借用前改写键符映射，注入后还原</li>
 * </ul>
 *
 * <p>返回的是 Builder，宿主可以继续挂 logger、fallbackSink 等配置。</p>
 */
public final class BranchPresets {

    /** bionic 系的中文注入载体键：小键盘 0。 */
    public static final int BIONIC_CARRIER_KEYCODE = 90;

    /** nm 的中文注入载体键：KEY_IME。 */
    public static final int NM_CARRIER_KEYCODE = 120;

    private BranchPresets() {}

    /**
     * bionic 系（含 BionicHub 及其衍生）。
     *
     * <p>该系 {@code InputDeviceManager.onKeyPress} 在键位表没有目标 keysym 时会自动
     * 改写映射并发 {@code MappingNotify}，但 {@code onKeyRelease} 不还原，桩键会停在
     * 最后输入的字符上。所以这里使用会保存/还原键符的键位策略，宿主必须实现
     * {@code MutableKeymap} 并在 {@code setKeysym} 里广播映射通知。</p>
     *
     * <p>时序沿用 {@code X11ClipboardManager} 的注入模式：普通按下 15ms、间隔 25ms；
     * 一段超过 30 字时整段改用按下 8ms、间隔 15ms。</p>
     */
    public static InputConfig.Builder bionic() {
        return InputConfig.builder()
                .keysymPolicy(KeysymPolicies.unicode())
                .slotPolicy(SlotPolicies.custom(
                        new int[]{BIONIC_CARRIER_KEYCODE}, true, "BIONIC_KP0"))
                .pressDurationMs(15)
                .gapDurationMs(25)
                .fastInjection(30, 8, 15);
    }

    /**
     * nm。注意它的原生实现靠 ime_helper.exe 走窗口消息，这条 X 注入路径是兜底。
     */
    public static InputConfig.Builder nm() {
        return InputConfig.builder()
                .keysymPolicy(KeysymPolicies.alwaysPrefixed())
                .slotPolicy(SlotPolicies.dedicated(NM_CARRIER_KEYCODE));
    }

    /**
     * ewt45 系（pulse 等）。需要宿主提供可用的自定义键码表。
     *
     * @param customKeycodes 该分支 XKeycode 里的自定义键码，长度至少 1
     */
    public static InputConfig.Builder pulse(int[] customKeycodes) {
        return InputConfig.builder()
                .keysymPolicy(KeysymPolicies.unicode())
                .slotPolicy(SlotPolicies.custom(customKeycodes, true, "PULSE_CUSTOM"));
    }

    /**
     * 不指定分支时的保守配置：标准 Unicode keysym + 小键盘桩键池。
     */
    public static InputConfig.Builder generic() {
        return InputConfig.builder()
                .keysymPolicy(KeysymPolicies.unicode())
                .slotPolicy(SlotPolicies.stub());
    }
}
