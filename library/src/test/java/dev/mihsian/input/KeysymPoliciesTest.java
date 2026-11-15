package dev.mihsian.input;

import dev.mihsian.input.policy.KeysymPolicies;
import dev.mihsian.input.policy.KeysymPolicy;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * keysym 策略测试：三种策略对同一字符的下发值不同，控制字符则必须一致。
 */
public class KeysymPoliciesTest {

    private static final int ASCII_A = 0x61;
    private static final int CJK_ZHONG = 0x4E2D;
    private static final int EMOJI_GRIN = 0x1F600;

    @Test
    public void unicodePolicy_asciiIsRaw() {
        assertEquals(ASCII_A, KeysymPolicies.unicode().toKeysym(ASCII_A));
    }

    @Test
    public void unicodePolicy_cjkGetsPrefix() {
        assertEquals(0x01004E2D, KeysymPolicies.unicode().toKeysym(CJK_ZHONG));
    }

    @Test
    public void unicodePolicy_emojiGetsPrefix() {
        assertEquals(0x0101F600, KeysymPolicies.unicode().toKeysym(EMOJI_GRIN));
    }

    @Test
    public void alwaysPrefixedPolicy_asciiAlsoGetsPrefix() {
        assertEquals(0x01000061, KeysymPolicies.alwaysPrefixed().toKeysym(ASCII_A));
    }

    @Test
    public void alwaysPrefixedPolicy_cjkGetsPrefix() {
        assertEquals(0x01004E2D, KeysymPolicies.alwaysPrefixed().toKeysym(CJK_ZHONG));
    }

    @Test
    public void rawPolicy_cjkStaysBare() {
        assertEquals(CJK_ZHONG, KeysymPolicies.raw().toKeysym(CJK_ZHONG));
    }

    @Test
    public void rawPolicy_asciiStaysBare() {
        assertEquals(ASCII_A, KeysymPolicies.raw().toKeysym(ASCII_A));
    }

    @Test
    public void controlChars_areMappedInEveryPolicy() {
        KeysymPolicy[] all = {
                KeysymPolicies.unicode(),
                KeysymPolicies.alwaysPrefixed(),
                KeysymPolicies.raw()
        };
        for (KeysymPolicy p : all) {
            assertEquals(p.name(), KeysymPolicies.XK_BACKSPACE, p.toKeysym('\b'));
            assertEquals(p.name(), KeysymPolicies.XK_TAB, p.toKeysym('\t'));
            assertEquals(p.name(), KeysymPolicies.XK_RETURN, p.toKeysym('\n'));
            assertEquals(p.name(), KeysymPolicies.XK_RETURN, p.toKeysym('\r'));
            assertEquals(p.name(), KeysymPolicies.XK_ESCAPE, p.toKeysym(0x1B));
            assertEquals(p.name(), KeysymPolicies.XK_DELETE, p.toKeysym(0x7F));
        }
    }

    @Test
    public void policyNamesAreDistinct() {
        assertEquals("UNICODE", KeysymPolicies.unicode().name());
        assertEquals("ALWAYS_PREFIXED", KeysymPolicies.alwaysPrefixed().name());
        assertEquals("RAW", KeysymPolicies.raw().name());
    }
}
