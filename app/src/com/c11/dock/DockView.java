package com.c11.dock;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 副屏坞的主体界面：顶部时间 + 应用图标网格 + 底部状态。
 * 同一份代码给 DockActivity（Activity 模式）和 Presentation（备用模式）复用。
 */
public final class DockView extends LinearLayout {

    public interface Callback {
        void onLaunch(AppEntry e);

        void onRefresh();

        void onClose();

        /** 点顶部的筛选按钮，切“全部 / 含自带 / 第三方”。 */
        void onFilter();

        /** 副屏没有系统导航栏，这两个键靠无障碍服务发全局动作。 */
        default void onBack() {
        }

        default void onHome() {
        }

        /** 悬浮球面板可以「全屏 / 缩小」，坞本身已经占满整块屏，就不显示这个键。 */
        default boolean supportsFullscreen() {
            return false;
        }

        default void onToggleFullscreen() {
        }
    }

    public static final String[] FILTER_LABELS = {"仅第三方", "含自带", "全部"};

    private final Callback cb;
    private final TextView clock;
    private final TextView date;
    private final TextView footer;
    private final TextView filterBtn;
    /** 全屏 / 缩小，只有悬浮球面板才有（坞本身就是全屏）。 */
    private final TextView fullBtn;
    private final GridLayout grid;
    private final ScrollView scroll;
    /** 白玻璃面板上要换成深色字，否则白底白字看不见。 */
    private final int fg;
    private final int dim;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateClock();
            handler.postDelayed(this, 20000L);
        }
    };

    public DockView(Context ctx, Callback cb) {
        this(ctx, cb, false);
    }

    /**
     * @param light true = 白玻璃（面板蒙版是白的），文字要跟着换成深色
     */
    public DockView(Context ctx, Callback cb, boolean light) {
        super(ctx);
        this.cb = cb;
        fg = light ? 0xFF10161D : Ui.FG;
        dim = light ? 0xFF59636F : Ui.DIM;
        setOrientation(VERTICAL);
        setBackgroundColor(light ? 0xFFF2F5F9 : Ui.BG);

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Ui.dp(ctx, 28), Ui.dp(ctx, 12), Ui.dp(ctx, 18), Ui.dp(ctx, 6));

        LinearLayout clockBox = new LinearLayout(ctx);
        clockBox.setOrientation(VERTICAL);
        clock = Ui.title(ctx, "--:--", 26);
        clock.setTextColor(fg);
        date = Ui.text(ctx, "", 12, dim);
        clockBox.addView(clock);
        clockBox.addView(date);
        header.addView(clockBox);

        View spacer = new View(ctx);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        header.addView(iconButton("←", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (DockView.this.cb != null) {
                    DockView.this.cb.onBack();
                }
            }
        }));

        // 「后退」后面紧跟全屏 / 缩小
        TextView fb = null;
        if (cb != null && cb.supportsFullscreen()) {
            fb = iconButton("全屏", 14, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (DockView.this.cb != null) {
                        DockView.this.cb.onToggleFullscreen();
                    }
                }
            });
            header.addView(fb);
        }
        fullBtn = fb;

        header.addView(iconButton("⌂", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (DockView.this.cb != null) {
                    DockView.this.cb.onHome();
                }
            }
        }));

        filterBtn = Ui.button(ctx, filterText(Prefs.filterMode(ctx)), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (DockView.this.cb != null) {
                    DockView.this.cb.onFilter();
                }
            }
        });
        header.addView(filterBtn);

        header.addView(Ui.button(ctx, "刷新", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (DockView.this.cb != null) {
                    DockView.this.cb.onRefresh();
                }
            }
        }));
        header.addView(Ui.button(ctx, "关闭", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (DockView.this.cb != null) {
                    DockView.this.cb.onClose();
                }
            }
        }));
        addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        grid = new GridLayout(ctx);
        grid.setPadding(Ui.dp(ctx, 10), 0, Ui.dp(ctx, 10), Ui.dp(ctx, 6));
        scroll.addView(grid, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        footer = Ui.text(ctx, "", 11, dim);
        footer.setPadding(Ui.dp(ctx, 28), Ui.dp(ctx, 2), Ui.dp(ctx, 18), Ui.dp(ctx, 8));
        addView(footer);
    }

    /** 全屏后这个键要变成「缩小」，点一下回到默认的半屏大小。 */
    public void setFullscreen(boolean full) {
        if (fullBtn != null) {
            fullBtn.setText(full ? "缩小" : "全屏");
        }
    }

    public static String filterText(int mode) {
        int i = mode < 0 || mode >= FILTER_LABELS.length ? 1 : mode;
        return "筛选：" + FILTER_LABELS[i];
    }

    public void setFilterMode(int mode) {
        filterBtn.setText(filterText(mode));
    }

    public void setFooter(String s) {
        footer.setText(s == null ? "" : s);
    }

    private TextView iconButton(String glyph, View.OnClickListener l) {
        return iconButton(glyph, 17, l);
    }

    private TextView iconButton(String glyph, float sizeSp, View.OnClickListener l) {
        TextView tv = Ui.text(getContext(), glyph, sizeSp, fg);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(Ui.dp(getContext(), 10), Ui.dp(getContext(), 6),
                Ui.dp(getContext(), 10), Ui.dp(getContext(), 6));
        Drawable bg = Ui.ripple(getContext());
        if (bg != null) {
            tv.setBackground(bg);
        }
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setOnClickListener(l);
        return tv;
    }

    private List<AppEntry> lastApps;

    public void setApps(List<AppEntry> apps) {
        lastApps = apps;
        if (getWidth() > 0) {
            buildGrid();
        } else {
            // 还没布局完，等测量出来再算列数（悬浮球面板只有半屏宽）
            post(new Runnable() {
                @Override
                public void run() {
                    buildGrid();
                }
            });
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w != ow && lastApps != null) {
            buildGrid();
        }
    }

    private void buildGrid() {
        grid.removeAllViews();

        List<AppEntry> apps = lastApps;

        // 列数按“控件自己的宽度”算：坞占满整块副屏，悬浮球面板只有半屏
        int widthPx = getWidth();
        if (widthPx <= 0) {
            widthPx = getResources().getDisplayMetrics().widthPixels;
        }
        // 最小单元格宽度也跟着缩放系数走，所以放大后列数会自然减少
        int minCell = Math.max(1, Ui.dp(getContext(), 160));
        int cols = Math.max(3, Math.min(9, widthPx / minCell));
        grid.setColumnCount(cols);

        if (apps == null || apps.isEmpty()) {
            TextView empty = Ui.text(getContext(), "没读到可启动的应用", 14, dim);
            empty.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 30),
                    Ui.dp(getContext(), 20), 0);
            grid.addView(empty);
            return;
        }

        for (AppEntry e : apps) {
            View cell = cell(e);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f));
            lp.width = 0;
            lp.height = Ui.dp(getContext(), 118);
            cell.setLayoutParams(lp);
            grid.addView(cell);
        }
    }

    private View cell(final AppEntry e) {
        Context ctx = getContext();
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setClickable(true);
        box.setFocusable(true);
        Drawable bg = Ui.ripple(ctx);
        if (bg != null) {
            box.setBackground(bg);
        }

        FrameLayout iconBox = new FrameLayout(ctx);
        ImageView iv = new ImageView(ctx);
        iv.setImageDrawable(e.icon);
        iconBox.addView(iv, new FrameLayout.LayoutParams(Ui.dp(ctx, 54), Ui.dp(ctx, 54)));

        if (e.fromSystem) {
            // 打一个淡色角标，否则“全部”模式下根本分不清哪个是车机自带、哪个是自己装的
            TextView badge = Ui.text(ctx, "自带", 8, 0xFF0B0E12);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.RECTANGLE);
            g.setCornerRadius(Ui.dp(ctx, 4));
            g.setColor(0xFF7C8FA3);
            badge.setBackground(g);
            badge.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 1), Ui.dp(ctx, 4), Ui.dp(ctx, 1));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END);
            iconBox.addView(badge, blp);
        }
        box.addView(iconBox, new LinearLayout.LayoutParams(Ui.dp(ctx, 66), Ui.dp(ctx, 60)));

        TextView tv = Ui.text(ctx, e.label, 13, e.fromSystem ? (fg == Ui.FG ? 0xFFC6D2DF : 0xFF3D4956) : fg);
        tv.setGravity(Gravity.CENTER);
        tv.setMaxLines(1);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                Ui.dp(ctx, 140), ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Ui.dp(ctx, 6);
        box.addView(tv, tlp);

        box.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (cb != null) {
                    cb.onLaunch(e);
                }
            }
        });
        box.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                // 长按看这个应用到底装在哪，方便判断它是不是系统分区里的
                footer.setText(e.label + "  ·  " + AppListLoader.kindText(e.sourceDir)
                        + "  ·  " + e.component());
                return true;
            }
        });
        return box;
    }

    private void updateClock() {
        try {
            Date now = new Date();
            clock.setText(new SimpleDateFormat("HH:mm", Locale.CHINA).format(now));
            date.setText(new SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(now));
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        handler.removeCallbacks(tick);
    }
}
