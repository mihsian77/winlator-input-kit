package dev.mihsian.input.branch;

import dev.mihsian.input.api.InputConfig;
import dev.mihsian.input.policy.KeysymPolicies;
import dev.mihsian.input.policy.SlotPolicies;

/**
 * 各分支的现成配置。
 *
 * <p>这些取值不是猜的，来自对两个整合版 APK 的逆向结论：</p>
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
     */
    public static InputConfig.Builder bionic() {
        return InputConfig.builder()
                .keysymPolicy(KeysymPolicies.unicode())
                .slotPolicy(SlotPolicies.dedicated(BIONIC_CARRIER_KEYCODE));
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
