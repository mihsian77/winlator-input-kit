package dev.mihsian.input.android;

import dev.mihsian.input.api.CommitResult;
import dev.mihsian.input.api.WinlatorInput;

/**
 * Android 输入事件的桥接。
 *
 * <p>不依赖 android.jar：宿主在自己的 {@code onKeyEvent} 里把 action 和字符取出来传进来。</p>
 *
 * <pre>{@code
 * if (KeyEventBridge.handle(this, event.getAction(), event.getCharacters(),
 *         event.getUnicodeChar())) return true;
 * }</pre>
 *
 * <p>规则：</p>
 * <ul>
 *   <li>{@code ACTION_MULTIPLE}：输入法一次性提交的字符串（中文、粘贴）走这条，
 *       整段字符直接入队，不拆代理对</li>
 *   <li>{@code ACTION_DOWN} 且 unicodeChar 是可打印字符：单字符入队，用于没有输入法
 *       时的 ASCII 兜底</li>
 *   <li>其余（功能键、控制字符、抬键）返回 false，交回宿主的物理键位处理，
 *       保留长按重复和快捷键语义</li>
 * </ul>
 */
public final class KeyEventBridge {

    public static final int ACTION_DOWN = 0;
    public static final int ACTION_UP = 1;
    public static final int ACTION_MULTIPLE = 2;

    private KeyEventBridge() {}

    /**
     * 处理一次按键事件。
     *
     * @param input      输入器
     * @param action     {@code KeyEvent.getAction()}
     * @param characters {@code KeyEvent.getCharacters()}，非 MULTIPLE 时为 null
     * @param unicodeChar {@code KeyEvent.getUnicodeChar()}，功能键为 0
     * @return true 表示已消费，宿主应直接返回；false 表示交回物理键位路径
     */
    public static boolean handle(WinlatorInput input, int action, String characters, int unicodeChar) {
        if (input == null) return false;
        if (action == ACTION_MULTIPLE) {
            if (characters == null || characters.isEmpty()) return false;
            input.commitText(characters);
            return true;
        }
        if (action == ACTION_DOWN && isPrintable(unicodeChar)) {
            CommitResult r = input.commit(unicodeChar);
            return r != CommitResult.DROPPED_UNAVAILABLE || input.isAvailable();
        }
        return false;
    }

    /** 可打印码位判定：排除 C0、C1 控制字符与 DEL。 */
    static boolean isPrintable(int codepoint) {
        if (codepoint <= 0x1F || codepoint == 0x7F) return false;
        // C1 区（0x80~0x9F）也是控制字符，unicode 策略会按原码位发出去，wine 侧出怪字符
        if (codepoint >= 0x80 && codepoint <= 0x9F) return false;
        return Character.isDefined(codepoint)
                || (codepoint >= 0x10000 && codepoint <= 0x10FFFF);
    }
}
