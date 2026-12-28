package dev.mihsian.input.android;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.FrameLayout;

import dev.mihsian.input.api.TextInputRouter;
import dev.mihsian.input.api.WinlatorTextRouter;

/**
 * 给没有输入框的 Activity 提供一个可聚焦的输入法捕获视图。
 *
 * <p>部分输入法只有在当前焦点视图返回 {@code InputConnection} 时才走
 * {@code commitText} 上屏。这个 1x1 透明视图挂在宿主的 {@link FrameLayout} 根容器上，
 * 点击悬浮键盘按钮时先 {@link #focusAndShowKeyboard(Activity)} 让它拿到焦点再弹键盘；
 * 不处理触摸，不占可见区域。</p>
 *
 * <p>接入时仍要在 Activity 的 {@code dispatchKeyEvent} 调路由的
 * {@code handleKeyEvent}：只走 {@code ACTION_MULTIPLE} 的输入法不会经过
 * {@code InputConnection}。两种路径互补，不要删掉原有按键桥接。</p>
 */
public final class InputCaptureView extends View {

    private final TextInputRouter router;

    public InputCaptureView(Context context, WinlatorTextRouter router) {
        this(context, (TextInputRouter) router);
    }

    public InputCaptureView(Context context, TextInputRouter router) {
        super(context);
        if (router == null) throw new IllegalArgumentException("router 不能为 null");
        this.router = router;
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClickable(false);
        setLongClickable(false);
        setBackgroundColor(Color.TRANSPARENT);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /**
     * 把捕获视图挂到宿主根容器左上角（1x1 透明，不拦截可见区域触摸）。
     */
    public static InputCaptureView attach(FrameLayout container, WinlatorTextRouter router) {
        return attach(container, (TextInputRouter) router);
    }

    public static InputCaptureView attach(FrameLayout container, TextInputRouter router) {
        if (container == null) throw new IllegalArgumentException("container 不能为 null");
        InputCaptureView view = new InputCaptureView(container.getContext(), router);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(1, 1);
        lp.gravity = Gravity.TOP | Gravity.START;
        container.addView(view, lp);
        return view;
    }

    /** 让捕获视图取得焦点并弹起软键盘。 */
    public void focusAndShowKeyboard(Activity activity) {
        requestFocus();
        SoftKeyboard.show(activity);
    }

    @Override
    public boolean onCheckIsTextEditor() {
        return true;
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
        if (outAttrs != null) {
            outAttrs.inputType = InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
            outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
                    | EditorInfo.IME_FLAG_NO_FULLSCREEN
                    | EditorInfo.IME_ACTION_NONE;
            outAttrs.initialSelStart = 0;
            outAttrs.initialSelEnd = 0;
        }
        return new WinlatorInputConnection(this, router);
    }
}
