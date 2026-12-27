package dev.mihsian.input.android;

import dev.mihsian.input.api.CommitResult;
import dev.mihsian.input.api.WinlatorClipboard;
import dev.mihsian.input.api.WinlatorInput;

/**
 * Android 输入事件的桥接。
 *
 * <p>不依赖 android.jar：宿主在自己的 {@code onKeyEvent} 里把 action、字符、repeatCount
 * 取出来传进来。</p>
 *
 * <pre>{@code
 * if (KeyEventBridge.handle(this, event.getAction(), event.getCharacters(),
 *         event.getUnicodeChar(), event.getRepeatCount())) return true;
 * }</pre>
 *
 * <p>规则：</p>
 * <ul>
 *   <li>{@code ACTION_MULTIPLE}：输入法一次性提交的字符串（中文、粘贴）走这条，
 *       整段字符直接入队，不拆代理对；{@code repeatCount > 0} 且 unicodeChar 可打印时
 *       再补发 repeatCount 个单字符（对应 Winlator 11.3 / NeuralScale v6 {@code KeyInput.enqueueRepeat}）</li>
 *   <li>{@code ACTION_DOWN} 且 unicodeChar 是可打印字符：单字符入队，用于没有输入法
 *       时的 ASCII 兜底</li>
 *   <li>其余（功能键、控制字符、抬键）返回 false，交回宿主的物理键位处理，
 *       保留长按重复和快捷键语义</li>
 * </ul>
 *
 * <p>剪贴板模式（{@code chinese_input_mode="clipboard"}）用
 * {@link #handleClipboard(WinlatorClipboard, int, String)} 把整段文本交给
 * {@code WinlatorClipboard} 粘贴。</p>
 */
public final class KeyEventBridge {

    public static final int ACTION_DOWN = 0;
    public static final int ACTION_UP = 1;
    public static final int ACTION_MULTIPLE = 2;

    private KeyEventBridge() {}

    /**
     * 处理一次按键事件（不处理 repeatCount）。
     */
    public static boolean handle(WinlatorInput input, int action, String characters, int unicodeChar) {
        return handle(input, action, characters, unicodeChar, 0);
    }

    /**
     * 处理一次按键事件。
     *
     * @param input       输入器
     * @param action      {@code KeyEvent.getAction()}
     * @param characters  {@code KeyEvent.getCharacters()}，非 MULTIPLE 时为 null
     * @param unicodeChar {@code KeyEvent.getUnicodeChar()}，功能键为 0
     * @param repeatCount {@code KeyEvent.getRepeatCount()}，仅 ACTION_MULTIPLE 用
     * @return true 表示已消费，宿主应直接返回；false 表示交回物理键位路径
     */
    public static boolean handle(WinlatorInput input, int action, String characters,
                                 int unicodeChar, int repeatCount) {
        if (input == null) return false;
        if (action == ACTION_MULTIPLE) {
            boolean hasChars = characters != null && !characters.isEmpty();
            boolean hasRepeat = repeatCount > 0 && isPrintable(unicodeChar);
            if (!hasChars && !hasRepeat) return false;
            if (hasChars) input.commitText(characters);
            if (hasRepeat) {
                for (int i = 0; i < repeatCount; i++) input.commit(unicodeChar);
            }
            return true;
        }
        if (action == ACTION_DOWN && isPrintable(unicodeChar)) {
            CommitResult r = input.commit(unicodeChar);
            return r != CommitResult.DROPPED_UNAVAILABLE || input.isAvailable();
        }
        return false;
    }

    /**
     * 剪贴板模式下的按键事件：只接 {@code ACTION_MULTIPLE} 的整段字符，交给
     * {@link WinlatorClipboard} 排队粘贴；其余事件交回物理键位路径。
     */
    public static boolean handleClipboard(WinlatorClipboard clipboard, int action, String characters) {
        if (clipboard == null) return false;
        if (action != ACTION_MULTIPLE) return false;
        if (characters == null || characters.isEmpty()) return false;
        CommitResult r = clipboard.submit(characters);
        return r != CommitResult.DROPPED_UNAVAILABLE || clipboard.isAvailable();
    }

    /** 可打印码位判定：排除 C0、C1 控制字符与 DEL。 */
    public static boolean isPrintable(int codepoint) {
        if (codepoint <= 0x1F || codepoint == 0x7F) return false;
        // C1 区（0x80~0x9F）也是控制字符，unicode 策略会按原码位发出去，wine 侧出怪字符
        if (codepoint >= 0x80 && codepoint <= 0x9F) return false;
        return Character.isDefined(codepoint)
                || (codepoint >= 0x10000 && codepoint <= 0x10FFFF);
    }
}
