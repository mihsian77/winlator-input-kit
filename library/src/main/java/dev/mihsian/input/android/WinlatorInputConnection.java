package dev.mihsian.input.android;

import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;

import dev.mihsian.input.api.TextInputRouter;
import dev.mihsian.input.api.WinlatorTextRouter;

/**
 * 把 Android 输入法的 {@code InputConnection} 文本事件接到 {@link TextInputRouter}。
 *
 * <p>有些输入法上屏只调用 {@code commitText}/{@code finishComposingText}，不派发
 * {@code ACTION_MULTIPLE} 的 {@code KeyEvent}。宿主给可聚焦输入视图返回这个
 * {@code InputConnection} 即可补齐这条路径：</p>
 * <ul>
 *   <li>组合文本不直接注入，等 {@code commitText}/{@code finishComposingText} 再提交；
 *       Wayland 路由会把组合文本同步给 compositor 做 preedit；</li>
 *   <li>组合期间退格只改组合缓存，不误删 Wine 里的文本；</li>
 *   <li>{@code deleteSurroundingText} 与退格/删除键交给路由的删除通道；</li>
 *   <li>其余按键交给 {@link TextInputRouter#handleKeyEvent}，未消费的退回
 *       {@link BaseInputConnection#sendKeyEvent(KeyEvent)}。</li>
 * </ul>
 *
 * <p>X11 系后端传 {@link WinlatorTextRouter}，Wayland 后端传
 * {@link dev.mihsian.input.api.WaylandTextRouter}。直接使用 {@link InputCaptureView}
 * 可省去自己写适配 View；已有输入视图也可以只在自己的
 * {@code onCreateInputConnection} 里返回这个连接。</p>
 */
public final class WinlatorInputConnection extends BaseInputConnection {

    private final TextInputRouter router;
    private final ImeTextBuffer buffer = new ImeTextBuffer();

    public WinlatorInputConnection(View targetView, WinlatorTextRouter router) {
        this(targetView, (TextInputRouter) router);
    }

    public WinlatorInputConnection(View targetView, TextInputRouter router) {
        super(targetView, false);
        if (router == null) throw new IllegalArgumentException("router 不能为 null");
        this.router = router;
    }

    @Override
    public boolean commitText(CharSequence text, int newCursorPosition) {
        String toCommit = buffer.commit(text);
        if (!toCommit.isEmpty()) router.commit(toCommit);
        router.preedit("");
        return true;
    }

    @Override
    public boolean setComposingText(CharSequence text, int newCursorPosition) {
        buffer.setComposing(text);
        router.preedit(text);
        return true;
    }

    @Override
    public boolean finishComposingText() {
        String pending = buffer.finish();
        if (pending != null && !pending.isEmpty()) router.commit(pending);
        router.preedit("");
        return true;
    }

    @Override
    public boolean deleteSurroundingText(int beforeLength, int afterLength) {
        int before = Math.max(0, beforeLength);
        int after = Math.max(0, afterLength);
        boolean hadComposing = !buffer.isEmpty();
        int externalBefore = buffer.deleteBefore(before);
        int externalAfter = buffer.deleteAfter(after);
        if ((before > 0 || after > 0) && hadComposing) {
            router.preedit(buffer.composingText());
        }
        if (externalBefore > 0 || externalAfter > 0) {
            router.deleteSurroundingText(externalBefore, externalAfter);
        }
        return true;
    }

    @Override
    @SuppressWarnings("deprecation") // ACTION_MULTIPLE 的整段字符仍在 getCharacters() 里，旧输入法依赖
    public boolean sendKeyEvent(KeyEvent event) {
        if (event == null) return false;
        int action = event.getAction();
        int keyCode = event.getKeyCode();

        if (keyCode == KeyEvent.KEYCODE_DEL) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (buffer.backspace()) router.deleteBackward(1);
                else router.preedit(buffer.composingText());
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_FORWARD_DEL) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (buffer.deleteForward()) router.deleteForward(1);
                else router.preedit(buffer.composingText());
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (action == KeyEvent.ACTION_DOWN) {
                String pending = buffer.finish();
                if (pending != null && !pending.isEmpty()) router.commit(pending);
                router.commit("\n");
                router.preedit("");
            }
            return true;
        }

        if (router.handleKeyEvent(action, event.getCharacters(), event.getUnicodeChar(),
                event.getRepeatCount())) {
            return true;
        }
        return super.sendKeyEvent(event);
    }
}
