package com.c11.dock;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/**
 * 界面小工具。所有 dp/sp 都乘一个全局缩放系数 —— 车机副屏 dpi 偏低，
 * 1x 时字和图标都太小，默认 2x（等效把 DPI 拉高一倍）。
 */
public final class Ui {

    public static final int BG = 0xFF0B0E12;
    public static final int FG = 0xFFE9EEF5;
    public static final int DIM = 0xFF8A95A5;
    public static final int ACCENT = 0xFF12B7F5;
    public static final int ON_ACCENT = 0xFF04121A;

    private static float scale = 2f;

    private Ui() {
    }

    public static void setScale(float s) {
        scale = (s < 0.5f || s > 4f) ? 2f : s;
    }

    public static float scale() {
        return scale;
    }

    public static int dp(Context c, float v) {
        return Math.round(v * scale * c.getResources().getDisplayMetrics().density);
    }

    public static float sp(float v) {
        return v * scale;
    }

    public static TextView text(Context c, String s, float sizeSp, int color) {
        TextView tv = new TextView(c);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(sizeSp));
        tv.setTextColor(color);
        return tv;
    }

    public static TextView title(Context c, String s, float sizeSp) {
        TextView tv = text(c, s, sizeSp, FG);
        tv.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        return tv;
    }

    public static View space(Context c, int heightDp) {
        View v = new View(c);
        v.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, heightDp)));
        return v;
    }

    public static Drawable ripple(Context c) {
        TypedArray ta = null;
        try {
            ta = c.obtainStyledAttributes(new int[]{android.R.attr.selectableItemBackgroundBorderless});
            return ta.getDrawable(0);
        } catch (Throwable t) {
            return null;
        } finally {
            if (ta != null) {
                ta.recycle();
            }
        }
    }

    public static TextView button(Context c, String label, View.OnClickListener l) {
        TextView tv = text(c, label, 13, FG);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        Drawable bg = ripple(c);
        if (bg != null) {
            tv.setBackground(bg);
        }
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setOnClickListener(l);
        return tv;
    }

    /** 醒目的横向主按钮（圆角实心）。 */
    public static TextView pillButton(Context c, String label, float heightDp,
                                      float textSp, View.OnClickListener l) {
        TextView tv = text(c, label, textSp, ON_ACCENT);
        tv.setGravity(Gravity.CENTER);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(c, heightDp / 2f));
        gd.setColor(ACCENT);
        tv.setBackground(gd);
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setOnClickListener(l);
        return tv;
    }

    /** 选中态小标签，用于缩放档位。 */
    public static TextView chip(Context c, String label, boolean on, View.OnClickListener l) {
        TextView tv = text(c, label, 12, on ? ON_ACCENT : FG);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(c, 12), dp(c, 7), dp(c, 12), dp(c, 7));
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(c, 9));
        gd.setColor(on ? ACCENT : 0xFF1B222C);
        tv.setBackground(gd);
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setOnClickListener(l);
        return tv;
    }
}
