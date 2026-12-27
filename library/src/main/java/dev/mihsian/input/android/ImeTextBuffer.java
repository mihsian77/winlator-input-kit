package dev.mihsian.input.android;

/**
 * 输入法组合文本的轻量状态机（纯 Java，便于 JVM 单测）。
 *
 * <p>Winlator 没有可编辑的输入框，IME 的 composing 文本不能直接注入，否则拼音
 * 字母和候选汉字会一起进 Wine。这里只记住最新一段 composing：</p>
 * <ul>
 *   <li>{@link #commit(CharSequence)}：IME 调 {@code commitText} 时提交最终文本，
 *       丢弃 composing 缓存；</li>
 *   <li>{@link #finish()}：IME 调 {@code finishComposingText} 时返回待提交的
 *       composing 文本（空则返回 null）；</li>
 *   <li>{@link #deleteBefore(int)} / {@link #deleteAfter(int)}：优先删 composing
 *       区间，不够的字符数返回给调用方去删宿主文本；</li>
 *   <li>{@link #backspace()}：composing 非空时只删缓存，返回 false 表示不需要向
 *      宿主发退格。</li>
 * </ul>
 */
public final class ImeTextBuffer {

    private final StringBuilder composing = new StringBuilder();

    public void setComposing(CharSequence text) {
        composing.setLength(0);
        if (text != null) composing.append(text);
    }

    /** 记录一次 commitText，返回需要提交的文本；空文本只清 composing。 */
    public String commit(CharSequence text) {
        String result = text != null ? text.toString() : "";
        composing.setLength(0);
        return result;
    }

    /** 结束组合：返回 composing 文本，并清空缓存；没有 composing 时返回 null。 */
    public String finish() {
        if (composing.length() == 0) return null;
        String result = composing.toString();
        composing.setLength(0);
        return result;
    }

    /** 删除光标前字符，返回仍需从宿主文本删除的字符数。 */
    public int deleteBefore(int count) {
        if (count <= 0) return 0;
        int remaining = count;
        while (remaining > 0 && composing.length() > 0) {
            int cp = composing.codePointBefore(composing.length());
            int chars = Character.charCount(cp);
            composing.setLength(composing.length() - chars);
            remaining -= chars;
        }
        return Math.max(0, remaining);
    }

    /** 删除光标后字符，返回仍需从宿主文本删除的字符数；composing 非空时先不越界删宿主。 */
    public int deleteAfter(int count) {
        if (count <= 0) return 0;
        return composing.length() == 0 ? count : 0;
    }

    /** 退格：composing 非空时只删缓存，返回 false；否则返回 true 交给宿主。 */
    public boolean backspace() {
        if (composing.length() == 0) return true;
        int cp = composing.codePointBefore(composing.length());
        composing.setLength(composing.length() - Character.charCount(cp));
        return false;
    }

    /** 向后删除：composing 非空时由组合区处理，返回 false。 */
    public boolean deleteForward() {
        return composing.length() == 0;
    }

    public boolean isEmpty() {
        return composing.length() == 0;
    }

    public String composingText() {
        return composing.toString();
    }
}
