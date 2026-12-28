package com.winlator.input.ui;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 悬浮按钮面板：一组竖排小按钮，可拖拽换位，松手记忆位置。
 *
 * <p>从 Winlator 分支里的悬浮键实现抽出来做成可复用组件。按钮样式、拖拽、位置记忆
 * 都在这里，宿主只管三件事：</p>
 * <ol>
 *   <li>{@link #attach} 时给出按钮的宿主容器、一个存位置的 {@link SharedPreferences}
 *       和位置键前缀（换前缀等于换记忆）；</li>
 *   <li>{@link #addButton} 定义按钮（tag + 初始文案），拿到返回的 TextView 还能自己改样式；</li>
 *   <li>在 {@link Callback} 里处理点击/长按，文案切换由宿主直接 setText。</li>
 * </ol>
 *
 * <p>纯 android.* 实现，不引 androidx，不依赖任何资源文件，宿主项目不需要同步样式。</p>
 */
public final class FloatingPanel implements View.OnClickListener, View.OnLongClickListener {

    /** 按钮行为回调。两个方法都会在主线程被调。 */
    public interface Callback {
        /** 普通点击。 */
        void onClick(String tag, TextView button);

        /**
         * 长按。返回 true 表示已消费（面板不再处理）；返回 false 走默认。
         */
        boolean onLongClick(String tag, TextView button);
    }

    private final Context context;
    private final FrameLayout container;
    private final SharedPreferences prefs;
    private final String posKeyPrefix;
    private final Callback callback;

    private final LinearLayout layout;
    private final FrameLayout.LayoutParams dragLp;
    private final int touchSlop;

    private float buttonSizeDp;
    private float panelAlpha;

    private float dragStartX, dragStartY;
    private int dragLpX, dragLpY;
    private boolean dragging = false;

    private FloatingPanel(Context context, FrameLayout container,
                          SharedPreferences prefs, String posKeyPrefix, Callback callback) {
        this.context = context;
        this.container = container;
        this.prefs = prefs;
        this.posKeyPrefix = posKeyPrefix;
        this.callback = callback;

        this.layout = new LinearLayout(context);
        this.layout.setOrientation(LinearLayout.VERTICAL);
        this.buttonSizeDp = sanitizeButtonSizeDp(prefs.getFloat(posKeyPrefix + "_button_size_dp", 0f));
        this.panelAlpha = sanitizeAlpha(prefs.getFloat(posKeyPrefix + "_alpha", 1f));
        this.layout.setAlpha(panelAlpha);

        this.dragLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        this.dragLp.topMargin = dp(8);
        this.dragLp.rightMargin = dp(8);

        boolean remembered = prefs.contains(posKeyPrefix + "_x") && prefs.contains(posKeyPrefix + "_y");
        if (remembered) {
            this.dragLp.gravity = Gravity.TOP | Gravity.START;
            this.dragLp.rightMargin = 0;
            this.dragLp.leftMargin = prefs.getInt(posKeyPrefix + "_x", dp(8));
            this.dragLp.topMargin = prefs.getInt(posKeyPrefix + "_y", dp(8));
        }

        this.touchSlop = dp(6);
        this.layout.setOnTouchListener(this::handleTouch);

        container.addView(layout, dragLp);

        // 首次布局、旋转或容器尺寸变化后把面板夹回可见区域；不能只在 attach 时 post 一次，
        // 那时 layout 还没测量，宽高都是 0。
        View.OnLayoutChangeListener clampListener = (v, l, t, r, b, ol, ot, or, ob) -> {
            if (!dragging && (r - l != or - ol || b - t != ob - ot)) clampIntoContainer();
        };
        container.addOnLayoutChangeListener(clampListener);
        layout.addOnLayoutChangeListener(clampListener);
        container.post(this::clampIntoContainer);
    }

    /**
     * 面板本身和每个按钮共用同一个拖拽处理：从按钮上按下时先不消费 DOWN，保留点击和长按；
     * 超过触摸阈值后才接管后续事件并取消按钮按压态。
     */
    private boolean handleTouch(View v, MotionEvent ev) {
        boolean fromLayout = (v == layout);
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragStartX = ev.getRawX();
                dragStartY = ev.getRawY();
                dragLpX = dragLp.leftMargin;
                dragLpY = dragLp.topMargin;
                dragging = false;
                return fromLayout;
            case MotionEvent.ACTION_MOVE: {
                float dx = ev.getRawX() - dragStartX;
                float dy = ev.getRawY() - dragStartY;
                if (!dragging && Math.hypot(dx, dy) > touchSlop) {
                    dragging = true;
                    v.setPressed(false);
                    v.cancelLongPress();
                }
                if (dragging) {
                    applyDrag(dx, dy);
                    return true;
                }
                return fromLayout;
            }
            case MotionEvent.ACTION_UP: {
                boolean wasDragging = dragging;
                if (wasDragging) persistPosition();
                dragging = false;
                return fromLayout || wasDragging;
            }
            case MotionEvent.ACTION_CANCEL: {
                boolean wasDragging = dragging;
                dragging = false;
                return fromLayout || wasDragging;
            }
            default:
                return fromLayout && dragging;
        }
    }

    private void applyDrag(float dx, float dy) {
        dragLp.gravity = Gravity.TOP | Gravity.START;
        dragLp.rightMargin = 0;
        int maxLeft = Math.max(0, container.getWidth() - layout.getWidth());
        int maxTop = Math.max(0, container.getHeight() - layout.getHeight());
        dragLp.leftMargin = clamp(dragLpX + (int) dx, 0, maxLeft);
        dragLp.topMargin = clamp(dragLpY + (int) dy, 0, maxTop);
        layout.setLayoutParams(dragLp);
    }

    private void persistPosition() {
        prefs.edit()
                .putInt(posKeyPrefix + "_x", dragLp.leftMargin)
                .putInt(posKeyPrefix + "_y", dragLp.topMargin)
                .apply();
    }

    /** 把面板夹回容器范围内，并把修正后的位置写回。 */
    private void clampIntoContainer() {
        int cw = container.getWidth();
        int ch = container.getHeight();
        if (cw <= 0 || ch <= 0) return;
        int lw = layout.getWidth();
        int lh = layout.getHeight();
        if (lw <= 0 || lh <= 0) return;
        int left = (dragLp.gravity & Gravity.END) != 0
                ? cw - lw - dragLp.rightMargin
                : dragLp.leftMargin;
        int top = dragLp.topMargin;
        int maxLeft = Math.max(0, cw - lw);
        int maxTop = Math.max(0, ch - lh);
        int clampedLeft = clamp(left, 0, maxLeft);
        int clampedTop = clamp(top, 0, maxTop);
        if (clampedLeft == left && clampedTop == top
                && (dragLp.gravity & Gravity.END) == 0) return;
        dragLp.gravity = Gravity.TOP | Gravity.START;
        dragLp.rightMargin = 0;
        dragLp.leftMargin = clampedLeft;
        dragLp.topMargin = clampedTop;
        layout.setLayoutParams(dragLp);
        prefs.edit()
                .putInt(posKeyPrefix + "_x", clampedLeft)
                .putInt(posKeyPrefix + "_y", clampedTop)
                .apply();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }

    /**
     * 找到宿主布局里的容器并挂上面板。容器必须是 FrameLayout。
     *
     * @return 面板实例；找不到容器或类型不对时返回 null
     */
    public static FloatingPanel attach(Activity activity, int containerId,
                                       SharedPreferences prefs, String posKeyPrefix, Callback callback) {
        if (activity == null || prefs == null || posKeyPrefix == null || callback == null) return null;
        View container = activity.findViewById(containerId);
        if (!(container instanceof FrameLayout)) return null;
        return new FloatingPanel(activity, (FrameLayout) container, prefs, posKeyPrefix, callback);
    }

    /**
     * 加一个按钮。默认样式，宿主要改外观直接操作返回的 TextView。
     * 除第一个按钮外，按钮之间留一点间距。
     */
    public TextView addButton(String tag, String text) {
        TextView button = new TextView(context);
        button.setText(text);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x801F1F1F);
        bg.setCornerRadius(dp(8));
        bg.setStroke(dp(1), 0x55ffffff);
        button.setBackground(bg);

        button.setPadding(dp(16), dp(8), dp(16), dp(8));
        button.setTextSize(12f);
        button.setTextColor(0xFFFFFFFF);
        button.setGravity(Gravity.CENTER);
        button.setTag(tag);
        button.setOnClickListener(this);
        button.setOnLongClickListener(this);
        button.setOnTouchListener(this::handleTouch);
        applyButtonSize(button);

        if (layout.getChildCount() > 0) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(8);
            button.setLayoutParams(lp);
        }
        layout.addView(button);
        return button;
    }

    /**
     * 设置每个按钮的最小宽高（dp）。0 表示按内容自适应（默认）。
     * 已创建的按钮和之后通过 {@link #addButton} 新增的按钮都会生效，并写入位置偏好同一份
     * {@link SharedPreferences}。
     */
    public void setButtonSizeDp(float sizeDp) {
        this.buttonSizeDp = sanitizeButtonSizeDp(sizeDp);
        prefs.edit().putFloat(posKeyPrefix + "_button_size_dp", buttonSizeDp).apply();
        for (int i = 0; i < layout.getChildCount(); i++) {
            View child = layout.getChildAt(i);
            if (child instanceof TextView) applyButtonSize((TextView) child);
        }
        layout.requestLayout();
    }

    /** 当前按钮最小尺寸（dp）；0 表示按内容自适应。 */
    public float getButtonSizeDp() {
        return buttonSizeDp;
    }

    /**
     * 设置整个悬浮面板的透明度（0f~1f，默认 1f），并写入同一份 {@link SharedPreferences}。
     * 透明度只影响绘制，不改变点击区域。
     */
    public void setAlpha(float alpha) {
        this.panelAlpha = sanitizeAlpha(alpha);
        layout.setAlpha(panelAlpha);
        prefs.edit().putFloat(posKeyPrefix + "_alpha", panelAlpha).apply();
    }

    /** 当前面板透明度（0f~1f）。 */
    public float getAlpha() {
        return panelAlpha;
    }

    private void applyButtonSize(TextView button) {
        if (button == null) return;
        if (buttonSizeDp <= 0f) {
            button.setMinimumWidth(0);
            button.setMinimumHeight(0);
            return;
        }
        int sizePx = dp(buttonSizeDp);
        button.setMinimumWidth(sizePx);
        button.setMinimumHeight(sizePx);
    }

    private static float sanitizeButtonSizeDp(float sizeDp) {
        if (Float.isNaN(sizeDp) || Float.isInfinite(sizeDp) || sizeDp <= 0f) return 0f;
        return Math.min(sizeDp, 160f);
    }

    private static float sanitizeAlpha(float alpha) {
        if (Float.isNaN(alpha)) return 1f;
        return Math.max(0f, Math.min(1f, alpha));
    }

    @Override
    public void onClick(View v) {
        Object tag = v.getTag();
        if (callback != null && tag instanceof String) {
            try {
                callback.onClick((String) tag, (TextView) v);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public boolean onLongClick(View v) {
        Object tag = v.getTag();
        if (callback != null && tag instanceof String) {
            try {
                return callback.onLongClick((String) tag, (TextView) v);
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private int dp(int value) {
        float density = context.getResources().getDisplayMetrics().density;
        return (int) (value * density + 0.5f);
    }

    private int dp(float value) {
        float density = context.getResources().getDisplayMetrics().density;
        return (int) (value * density + 0.5f);
    }
}
