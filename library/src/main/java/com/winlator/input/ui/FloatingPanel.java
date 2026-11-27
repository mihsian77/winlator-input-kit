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
    private final SharedPreferences prefs;
    private final String posKeyPrefix;
    private final Callback callback;

    private final LinearLayout layout;
    private final FrameLayout.LayoutParams dragLp;

    private float dragStartX, dragStartY;
    private int dragLpX, dragLpY;
    private boolean dragging = false;

    private FloatingPanel(Context context, FrameLayout container,
                          SharedPreferences prefs, String posKeyPrefix, Callback callback) {
        this.context = context;
        this.prefs = prefs;
        this.posKeyPrefix = posKeyPrefix;
        this.callback = callback;

        this.layout = new LinearLayout(context);
        this.layout.setOrientation(LinearLayout.VERTICAL);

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

        final int slop = dp(6);
        this.layout.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragStartX = ev.getRawX();
                    dragStartY = ev.getRawY();
                    dragLpX = dragLp.leftMargin;
                    dragLpY = dragLp.topMargin;
                    dragging = false;
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    float dx = ev.getRawX() - dragStartX;
                    float dy = ev.getRawY() - dragStartY;
                    if (!dragging && Math.hypot(dx, dy) > slop) dragging = true;
                    if (dragging) {
                        dragLp.gravity = Gravity.TOP | Gravity.START;
                        dragLp.rightMargin = 0;
                        dragLp.leftMargin = Math.max(0, dragLpX + (int) dx);
                        dragLp.topMargin = Math.max(0, dragLpY + (int) dy);
                        layout.setLayoutParams(dragLp);
                        return true;
                    }
                    return false;
                }
                case MotionEvent.ACTION_UP:
                    if (dragging) {
                        prefs.edit()
                                .putInt(posKeyPrefix + "_x", dragLp.leftMargin)
                                .putInt(posKeyPrefix + "_y", dragLp.topMargin)
                                .apply();
                        dragging = false;
                        return true;
                    }
                    return false;
                default:
                    return false;
            }
        });

        container.addView(layout, dragLp);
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
}
