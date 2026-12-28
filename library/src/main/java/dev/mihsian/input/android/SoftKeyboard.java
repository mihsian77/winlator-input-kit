package dev.mihsian.input.android;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.view.inputmethod.InputMethodManager;

/**
 * 弹起系统软键盘。
 *
 * <p>逻辑与各分支 {@code AppUtils.showKeyboard} 一致：Android 11 及以上先延迟 500ms
 * 再 {@code toggleSoftInput(SHOW_FORCED, 0)}，否则立即切换。悬浮键盘按钮点击时调用。</p>
 */
public final class SoftKeyboard {

    private static final long POST_DELAY_MS = 500L;

    private SoftKeyboard() {}

    /** 切换软键盘显示状态。activity 为空或取不到输入法服务时直接返回。 */
    // XServer 画面没有可聚焦的输入框，API 30+ 的 WindowInsetsController.show(ime())
    // 在没有 editor 焦点时弹不出来；沿用各分支的 toggleSoftInput(SHOW_FORCED, 0)。
    @SuppressWarnings("deprecation")
    public static void show(Activity activity) {
        if (activity == null) return;
        final InputMethodManager imm =
                (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm == null) return;
        if (Build.VERSION.SDK_INT > 29) {
            activity.getWindow().getDecorView().postDelayed(new Runnable() {
                @Override
                public void run() {
                    imm.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0);
                }
            }, POST_DELAY_MS);
        } else {
            imm.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0);
        }
    }
}
