package dev.mihsian.input.policy;

/**
 * 内置的 keysym 策略。
 *
 * <p>三种策略的差异只在"是否给码位加 Unicode 前缀"，控制字符的映射是共用的
 * （先映射，再决定要不要加前缀，否则换行会被写成 0x0100000A，Wine 收不到）。</p>
 *
 * <table>
 *   <caption>各策略对同一字符的下发值</caption>
 *   <tr><th>策略</th><th>ASCII 'a'</th><th>中文 '中' (U+4E2D)</th></tr>
 *   <tr><td>{@link #unicode()}</td><td>0x61</td><td>0x01004E2D</td></tr>
 *   <tr><td>{@link #alwaysPrefixed()}</td><td>0x01000061</td><td>0x01004E2D</td></tr>
 *   <tr><td>{@link #raw()}</td><td>0x61</td><td>0x4E2D</td></tr>
 * </table>
 *
 * <p>注：{@code unicode} 是主流写法，bionic 系和 ewt45 系都用这个；
 * {@code alwaysPrefixed} 是少数分支的做法，对 ASCII 也加前缀；
 * {@code raw} 没有找到实际在用的分支，留在代码里只用于排查"宿主自己会包装码位"
 * 这种假设，不建议作为默认。</p>
 */
public final class KeysymPolicies {

    /** X11 特殊键符。 */
    public static final int XK_BACKSPACE = 0xFF08;
    public static final int XK_TAB       = 0xFF09;
    public static final int XK_RETURN    = 0xFF0D;
    public static final int XK_ESCAPE    = 0xFF1B;
    public static final int XK_DELETE    = 0xFFFF;

    /** Unicode keysym 前缀（XK_Unicode）。 */
    public static final int XK_UNICODE_PREFIX = 0x01000000;

    private KeysymPolicies() {}

    /**
     * 控制字符映射。命中返回对应 XK_ 常量，未命中返回 -1。
     *
     * <p>所有策略共用这一层，保证换行、Tab、退格不会被当成可打印字符加前缀。</p>
     */
    static int special(int codepoint) {
        switch (codepoint) {
            case '\b': return XK_BACKSPACE;
            case '\t': return XK_TAB;
            case '\n':
            case '\r': return XK_RETURN;
            case 0x1B: return XK_ESCAPE;
            case 0x7F: return XK_DELETE;
            default:   return -1;
        }
    }

    /**
     * 标准 Unicode 写法：可打印范围直接给码位，超出 Latin-1 才加前缀。
     *
     * <p>这是覆盖最广的一种，绝大多数分支都能接受。</p>
     */
    public static KeysymPolicy unicode() {
        return new KeysymPolicy() {
            @Override public int toKeysym(int cp) {
                int sp = special(cp);
                if (sp >= 0) return sp;
                return cp > 0xFF ? (cp | XK_UNICODE_PREFIX) : cp;
            }
            @Override public String name() { return "UNICODE"; }
        };
    }

    /**
     * 全部加前缀：连 ASCII 也写成 0x010000xx。
     *
     * <p>某些分支的实现对每个码位都加了偏移，ASCII 也不例外。用这个策略可以贴近
     * 那种行为，用于定位"换到别的分支上 ASCII 打不出来"这类问题。</p>
     */
    public static KeysymPolicy alwaysPrefixed() {
        return new KeysymPolicy() {
            @Override public int toKeysym(int cp) {
                int sp = special(cp);
                if (sp >= 0) return sp;
                return cp + XK_UNICODE_PREFIX;
            }
            @Override public String name() { return "ALWAYS_PREFIXED"; }
        };
    }

    /**
     * 裸码位：不加任何前缀，直接把码位当 keysym。
     *
     * <p><b>仅用于排查。</b>没有找到实际在用的分支是这样写的。Wine 端按
     * {@code 0x01000000~0x0110ffff} 的区间识别 Unicode keysym，裸码位落在普通
     * keysym 区间，中文通常解不出来。留在这里是为了验证"宿主自己会包装码位"
     * 这个假设，不作为推荐配置。</p>
     */
    public static KeysymPolicy raw() {
        return new KeysymPolicy() {
            @Override public int toKeysym(int cp) {
                int sp = special(cp);
                if (sp >= 0) return sp;
                return cp;
            }
            @Override public String name() { return "RAW"; }
        };
    }
}
