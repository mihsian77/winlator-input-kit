package dev.mihsian.input.policy;

/**
 * 字符到 X11 keysym 的映射策略。
 *
 * <p>不同 Winlator 分支在实测中对同一字符需要的 keysym 形式并不一致，
 * 这里做成策略，出问题时改一个枚举就能换，不必改代码重编。</p>
 */
public interface KeysymPolicy {

    /**
     * 把码位转成要随按键下发的 keysym。
     *
     * @param codepoint Unicode 码位（已展开代理对，emoji 也是完整码位）
     * @return X11 keysym
     */
    int toKeysym(int codepoint);

    /**
     * 策略名称，用于诊断输出。
     */
    String name();
}
