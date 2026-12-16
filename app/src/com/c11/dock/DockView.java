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

        /** 只有悬浮球面板（overlay 压在目标应用上面）才有「杀进程」图标。 */
        default boolean supportsKill() {
            return false;
        }

        default void onKill() {
        }
    }

    public static final String[] FILTER_LABELS = {"仅第三方", "含自带", "全部"};

    private final Callback cb;
    private final TextView clock;
    private final TextView date;
    private final TextView footer;
    private final TextView filterBtn;
    /** 全屏 / 缩小，只有悬浮球面板才有（坞本身就是全屏）。图标按钮，不写文字。 */
    private final ImageView fullBtn;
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

    /** 重排网格统一走这个 Runnable：延迟到布局结束后再动 GridLayout，避免布局中途增删子 View。 */
    private final Runnable rebuildTask = new Runnable() {
        @Override
        public void run() {
            buildGrid();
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

        // 「后退」后面紧跟全屏 / 缩小（图标）
        ImageView fb = null;
        if (cb != null && cb.supportsFullscreen()) {
            fb = iconImage(R.drawable.ic_full, "全屏", new View.OnClickListener() {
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

        // 悬浮球面板：功能框里加一个「杀进程」图标（垃圾桶），点一下杀掉那块屏当前应用
        if (cb != null && cb.supportsKill()) {
            header.addView(iconImage(R.drawable.ic_trash, "杀进程", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (DockView.this.cb != null) {
                        DockView.this.cb.onKill();
                    }
                }
            }));
        }

        filterBtn = headButton(filterText(Prefs.filterMode(ctx)), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (DockView.this.cb != null) {
                    DockView.this.cb.onFilter();
                }
            }
        });
        header.addView(filterBtn);

        header.addView(headButton("刷新", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (DockView.this.cb != null) {
                    DockView.this.cb.onRefresh();
                }
            }
        }));
        header.addView(headButton("关闭", new View.OnClickListener() {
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

    /** 全屏后这个键要变成「缩小」图标，点一下回到默认的半屏大小。 */
    public void setFullscreen(boolean full) {
        if (fullBtn != null) {
            fullBtn.setImageResource(full ? R.drawable.ic_shrink : R.drawable.ic_full);
            fullBtn.setContentDescription(full ? "缩小" : "全屏");
        }
        rebuildSoon();
    }

    /**
     * 窗口尺寸变了要按新宽度重排列数。这里不能同步重排：onSizeChanged 是在 layout 过程中
     * 回调的，GridLayout 在布局中途增删子 View 会把内部的 children 计数搞乱，之后整块网格
     * 一个都不画 —— 现象就是「切一次全屏 / 缩小，应用全没了」。所以统一推迟到布局结束后重建。
     */
    public void rebuildSoon() {
        if (lastApps == null) {
            return;
        }
        removeCallbacks(rebuildTask);
        postDelayed(rebuildTask, 40L);
    }

    public static String filterText(int mode) {
        int i = mode < 0 || mode >= FILTER_LABELS.length ? 1 : mode;
        return "筛选：" + FILTER_LABELS[i];
    }

    public void setFilterMode(int mode) {
        filterBtn.setText(filterText(mode));
    }

    /** 自定义清单模式没有「筛选」档位可切，直接把这个按钮藏掉，给功能框腾位置。 */
    public void setCustomMode(boolean custom) {
        filterBtn.setVisibility(custom ? View.GONE : View.VISIBLE);
    }

    public void setFooter(String s) {
        footer.setText(s == null ? "" : s);
    }

    private TextView iconButton(String glyph, View.OnClickListener l) {
        return iconButton(glyph, 17, l);
    }

    /**
     * 顶栏的文字按钮。Ui.button 用的是固定的浅色字（给深色面板用的），
     * 白玻璃面板上就成了白底白字，所以这里统一按当前前景色重新上色。
     */
    private TextView headButton(String label, View.OnClickListener l) {
        TextView tv = Ui.button(getContext(), label, l);
        tv.setTextColor(fg);
        return tv;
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

    /**
     * 图标按钮：矢量图标按当前前景色上色（白玻璃时自动变深色），点按有水波纹。
     * 尺寸和左边的「←」「⌂」对齐，看着是一排。
     */
    private ImageView iconImage(int res, String desc, View.OnClickListener l) {
        Context ctx = getContext();
        ImageView iv = new ImageView(ctx);
        iv.setImageResource(res);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setColorFilter(fg);
        int p = Ui.dp(ctx, 8);
        iv.setPadding(p, p, p, p);
        Drawable bg = Ui.ripple(ctx);
        if (bg != null) {
            iv.setBackground(bg);
        }
        iv.setContentDescription(desc);
        iv.setClickable(true);
        iv.setFocusable(true);
        iv.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Ui.dp(ctx, 38), Ui.dp(ctx, 34));
        iv.setLayoutParams(lp);
        return iv;
    }

    private List<AppEntry> lastApps;

    public void setApps(List<AppEntry> apps) {
        lastApps = apps;
        // 一律推迟到布局结束后再建：刚 addView 进来的面板这时候还没有宽度，
        // 立刻按 0 宽度算列数会排错，随后 onSizeChanged 还会再重排一次。
        removeCallbacks(rebuildTask);
        post(rebuildTask);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if ((w != ow || h != oh) && lastApps != null) {
            removeCallbacks(rebuildTask);
            postDelayed(rebuildTask, 40L);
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
