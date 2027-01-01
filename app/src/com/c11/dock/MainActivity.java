package com.c11.dock;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.hardware.display.DisplayManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.content.res.ColorStateList;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** 主屏上的控制面板：选屏幕、投放、关闭、缩放、筛选、开机自启、侧栏开关。 */
public final class MainActivity extends Activity {

    /** 副屏右侧那条侧栏的宿主包（普通 APPLICATION_OVERLAY 窗口）。 */
    static final String BAR_PKG = "com.leapmotor.copilotshowapp";

    /** 开源仓库地址，主界面顶部和打赏那一栏都会显示。 */
    static final String REPO_URL = "https://github.com/anro666/paozidocker";

    private LinearLayout listBox;
    private TextView status;
    private TextView permState;
    private TextView barState;
    private TextView floatState;
    private TextView iconState;
    private TextView killState;
    /** 副屏歌词这一行的状态字 / 效果按钮 / 显示屏幕开关。 */
    private TextView lyricState;
    private TextView[] lyricStyleChips;
    private TextView lyricMainChip;
    private TextView lyricSubChip;
    /** 选图 → 圆形取景两步的请求码。 */
    private static final int REQ_PICK_ICON = 4101;
    private static final int REQ_CROP_ICON = 4102;
    private boolean barBusy = false;
    private boolean blurBusy = false;
    private int selected = -1;

    /** 左侧按钮对应三栏，点哪个只显示哪一栏。 */
    private static final int TAB_DOCK = 0;
    private static final int TAB_BALL = 1;
    private static final int TAB_LYRIC = 2;
    private static final int TAB_ABOUT = 3;
    /** 「关于」固定放最后。 */
    private static final String[] TAB_LABELS = {"常规设置", "悬浮球设置", "副屏歌词", "关于"};
    private int tabIndex = TAB_DOCK;   // 真正取值在 onCreate 里（字段初始化时 Activity 还没 attach，不能碰 Context）
    private LinearLayout[] pages;
    private TextView[] navButtons;
    private final Handler main = new Handler(Looper.getMainLooper());

    /** 改完设置要重建界面，重建后自动重新投放一次。 */
    private static boolean sRelaunchDock = false;

    /** recreate 之后要显示的一句话（status 是 View，重建就没了）。 */
    private static String sPendingStatus = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.setScale(Prefs.scale(this));
        // Activity 实例化阶段还没有 attach 到 Context，所以 Prefs 必须在 onCreate 里读
        tabIndex = Prefs.mainTab(this);
        setContentView(buildUi());
        selected = Prefs.targetDisplay(this);
        if (sPendingStatus != null) {
            status.setText(sPendingStatus);
            sPendingStatus = null;
        }
        autoOpenFloatIfNeeded();
    }

    /**
     * 「本程序启动自动开启悬浮球」：开着的话，主界面一打开就把球挂上。
     * 与开机自启动解耦 —— 有的车机 BOOT_COMPLETED 收不到，至少打开 App 一次球就能回来；
     * 悬浮窗没授权时不硬拉（球挂不上），状态栏里权限三项会照常显示红绿。
     */
    private void autoOpenFloatIfNeeded() {
        if (!Prefs.appOpenFloat(this)) {
            return;
        }
        boolean canOverlay = false;
        try {
            canOverlay = Settings.canDrawOverlays(this);
        } catch (Throwable ignored) {
        }
        if (!canOverlay || FloatBallService.isRunning()) {
            return;
        }
        Prefs.setFloatBall(this, true);
        FloatBallService.start(this);
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                refreshFloatState();
            }
        }, 900L);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDisplays();
        refreshPermState();
        refreshBarState();
        refreshFloatState();
        paintLyricState();
        // 点进主界面先悄悄查一遍更新：没新版 / 打不开更新页都不做任何动作
        Update.checkOnEntry(this);
        if (sRelaunchDock) {
            sRelaunchDock = false;
            status.setText("正在重新投放…");
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    selected = Prefs.targetDisplay(MainActivity.this);
                    sendDock();
                }
            }, 900L);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
    }

    /** 把 Activity 投到指定 display。 */
    static void startOnDisplay(Context ctx, Intent intent, int displayId) {
        ActivityOptions opts = ActivityOptions.makeBasic();
        opts.setLaunchDisplayId(displayId);
        ctx.startActivity(intent, opts.toBundle());
    }

    // ---------------- UI ----------------

    private View buildUi() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Ui.BG);
        page.setPadding(Ui.dp(this, 22), Ui.dp(this, 16), Ui.dp(this, 22), Ui.dp(this, 12));

        page.addView(Ui.title(this, "狍子多屏应用坞", 24));
        TextView sub = Ui.text(this,
                "三步上手：点「获取USB调试权限」→ 开启悬浮球 → 在副屏点开悬浮球或投屏坞，选应用开始用。",
                13, Ui.DIM);
        sub.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 8));
        page.addView(sub);

        TextView oss = Ui.text(this,
                "本项目完全开源：https://github.com/anro666/paozidocker  欢迎各位提建议",
                12, Ui.ACCENT);
        oss.setPadding(0, 0, 0, Ui.dp(this, 10));
        oss.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openRepo();
            }
        });
        page.addView(oss);

        status = Ui.text(this, "", 13, Ui.FG);
        status.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        status.setBackgroundColor(0xFF161C24);
        page.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(Ui.space(this, 14));

        // 左边一列按钮，点哪个只显示哪个的内容；窄屏（手机）自动改成按钮横排在上面
        final boolean wide = getResources().getDisplayMetrics().widthPixels >= Ui.dp(this, 620);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(wide ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        navButtons = new TextView[TAB_LABELS.length];
        for (int i = 0; i < TAB_LABELS.length; i++) {
            final int idx = i;
            TextView b = Ui.text(this, (i + 1) + ". " + TAB_LABELS[i], 13, Ui.FG);
            b.setGravity(wide ? (Gravity.START | Gravity.CENTER_VERTICAL) : Gravity.CENTER);
            b.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
            b.setMaxLines(2);
            b.setClickable(true);
            b.setFocusable(true);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(idx);
                }
            });
            navButtons[i] = b;

            LinearLayout.LayoutParams lp = wide
                    ? new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.topMargin = wide ? Ui.dp(this, 8) : 0;
            lp.leftMargin = (!wide && i > 0) ? Ui.dp(this, 6) : 0;
            nav.addView(b, lp);
        }

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(wide ? Ui.dp(this, 20) : 0, wide ? 0 : Ui.dp(this, 14),
                0, Ui.dp(this, 12));

        pages = new LinearLayout[TAB_LABELS.length];
        pages[TAB_DOCK] = new LinearLayout(this);
        pages[TAB_DOCK].setOrientation(LinearLayout.VERTICAL);
        buildDockColumn(pages[TAB_DOCK]);

        pages[TAB_BALL] = new LinearLayout(this);
        pages[TAB_BALL].setOrientation(LinearLayout.VERTICAL);
        buildBallColumn(pages[TAB_BALL]);

        pages[TAB_LYRIC] = new LinearLayout(this);
        pages[TAB_LYRIC].setOrientation(LinearLayout.VERTICAL);
        buildLyricColumn(pages[TAB_LYRIC]);

        pages[TAB_ABOUT] = new LinearLayout(this);
        pages[TAB_ABOUT].setOrientation(LinearLayout.VERTICAL);
        pages[TAB_ABOUT].addView(aboutBox(),
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        for (LinearLayout p : pages) {
            content.addView(p, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        ScrollView cs = new ScrollView(this);
        cs.setVerticalScrollBarEnabled(false);
        cs.setFillViewport(true);
        cs.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (wide) {
            body.addView(nav, new LinearLayout.LayoutParams(
                    Ui.dp(this, 220), ViewGroup.LayoutParams.MATCH_PARENT));
            body.addView(cs, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        } else {
            body.addView(nav, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            body.addView(cs, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }

        page.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        selectTab(tabIndex);
        return page;
    }

    /** 切栏：只让选中那一页可见，左侧按钮跟着变色。 */
    private void selectTab(int t) {
        if (pages == null || navButtons == null) {
            return;
        }
        tabIndex = t;
        Prefs.setMainTab(this, t);
        for (int i = 0; i < pages.length; i++) {
            boolean on = i == t;
            if (pages[i] != null) {
                pages[i].setVisibility(on ? View.VISIBLE : View.GONE);
            }
            TextView b = navButtons[i];
            if (b == null) {
                continue;
            }
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Ui.dp(this, 12));
            g.setColor(on ? Ui.ACCENT : 0xFF1B222C);
            b.setBackground(g);
            b.setTextColor(on ? Ui.ON_ACCENT : Ui.FG);
        }
    }

    /** 开源地址：有浏览器就直接开，没有就把地址复制到剪贴板并提示。 */
    private void openRepo() {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            try {
                android.content.ClipboardManager cm =
                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("repo", REPO_URL));
                }
                Toast.makeText(this, "这台车机没有浏览器，地址已复制：" + REPO_URL,
                        Toast.LENGTH_LONG).show();
            } catch (Throwable t2) {
                Toast.makeText(this, REPO_URL, Toast.LENGTH_LONG).show();
            }
        }
    }

    /** 关于页（固定最后一页）：最上面是版本号，下面是赞赏码。 */
    private View aboutBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, 0);

        TextView v = Ui.text(this, "版本号：v" + versionName(), 16, Ui.FG);
        v.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        box.addView(v);

        // 检查更新：读 GitHub Releases，有更高版本才提示并下载到 Download 文件夹
        LinearLayout upRow = new LinearLayout(this);
        upRow.setOrientation(LinearLayout.HORIZONTAL);
        upRow.setGravity(Gravity.CENTER_VERTICAL);
        upRow.setPadding(0, Ui.dp(this, 8), 0, 0);
        upRow.addView(Ui.button(this, "检查更新", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Update.checkManual(MainActivity.this);
            }
        }));
        TextView upNote = Ui.text(this, "有新版本会提示，并下载到 Download 文件夹", 11, Ui.DIM);
        LinearLayout.LayoutParams unlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        unlp.leftMargin = Ui.dp(this, 10);
        upRow.addView(upNote, unlp);
        box.addView(upRow);
        box.addView(Ui.space(this, 16));

        box.addView(Ui.text(this, "赞赏作者", 13, Ui.DIM));
        box.addView(donateBox());
        return box;
    }

    /** 当前安装包的 versionName（来自 build.sh 的 VER_NAME）。 */
    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 赞赏码：按原比例显示，不做点击放大。 */
    private View donateBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, 0);

        ImageView iv = new ImageView(this);
        iv.setImageResource(R.drawable.reward);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        box.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 300), Ui.dp(this, 300)));

        TextView note = Ui.text(this,
                "觉得好用就扫一下，金额随缘；不赞赏也照样能用，功能一个不少。", 11, Ui.DIM);
        note.setLineSpacing(Ui.dp(this, 3), 1f);
        note.setPadding(0, Ui.dp(this, 8), 0, 0);
        box.addView(note);
        return box;
    }

    /**
     * 第一页：悬浮球开关 → 授权 → 投屏应用 → 副屏桌面 → 目标屏幕 → 应用清单 → 方向盘控制 → 缩放。
     * 原第三页「旧版投屏功能」已删：目标屏幕和投放并到这里，Presentation 备用链路一并移除。
     */
    private void buildDockColumn(LinearLayout col) {
        // 1. 悬浮球常驻开关（原第二页第 1 项）
        col.addView(Ui.text(this, "1. 悬浮球", 13, Ui.DIM));
        LinearLayout row4 = new LinearLayout(this);
        row4.setOrientation(LinearLayout.HORIZONTAL);
        row4.setGravity(Gravity.CENTER_VERTICAL);
        row4.setPadding(0, Ui.dp(this, 6), 0, 0);
        row4.addView(Ui.button(this, "开启", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setFloat(true);
            }
        }));
        row4.addView(Ui.button(this, "关闭", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setFloat(false);
            }
        }));
        floatState = Ui.text(this, "", 12, Ui.DIM);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.leftMargin = Ui.dp(this, 12);
        row4.addView(floatState, flp);
        col.addView(row4);

        // 1b. 独立开关：开机启动悬浮球（每次上电自动拉起，与「悬浮球常驻」解耦）
        LinearLayout rowBoot = new LinearLayout(this);
        rowBoot.setOrientation(LinearLayout.HORIZONTAL);
        rowBoot.setGravity(Gravity.CENTER_VERTICAL);
        rowBoot.setPadding(0, Ui.dp(this, 5), 0, 0);
        final TextView bootState = Ui.text(this, "", 11, Ui.DIM);
        rowBoot.addView(Ui.button(this, "开机启动悬浮球", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean on = !Prefs.bootFloat(MainActivity.this);
                Prefs.setBootFloat(MainActivity.this, on);
                paintBootFloat(bootState);
                status.setText(on
                        ? "已开启：每次上电自动拉起悬浮球。开机后先等车机自带导航进程起来再挂，时机更稳。"
                        : "已关闭：开机不再自动拉起悬浮球。");
            }
        }));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = Ui.dp(this, 10);
        rowBoot.addView(bootState, blp);
        paintBootFloat(bootState);
        col.addView(rowBoot);

        // 1c. 独立开关：本程序启动自动开启悬浮球（开机广播收不到的车机兜底）
        LinearLayout rowOpen = new LinearLayout(this);
        rowOpen.setOrientation(LinearLayout.HORIZONTAL);
        rowOpen.setGravity(Gravity.CENTER_VERTICAL);
        rowOpen.setPadding(0, Ui.dp(this, 5), 0, 0);
        final TextView openState = Ui.text(this, "", 11, Ui.DIM);
        rowOpen.addView(Ui.button(this, "打开程序自动开悬浮球", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean on = !Prefs.appOpenFloat(MainActivity.this);
                Prefs.setAppOpenFloat(MainActivity.this, on);
                paintAppOpenFloat(openState);
                status.setText(on
                        ? "已开启：每次打开本程序就自动把悬浮球挂上（悬浮窗没授权时不拉）。"
                        : "已关闭：打开本程序不再自动拉起悬浮球。");
            }
        }));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.leftMargin = Ui.dp(this, 10);
        rowOpen.addView(openState, olp);
        paintAppOpenFloat(openState);
        col.addView(rowOpen);

        col.addView(Ui.space(this, 16));

        // 2. 获取USB调试权限：原来的「2 悬浮窗授权 / 3 USB 调试永久授权 / 4 返回·主页键」
        //    合并成这一个按钮 —— 一次把悬浮球需要的三项权限（USB / 悬浮窗 / 无障碍）都办好。
        col.addView(Ui.text(this, "2. 获取USB调试权限", 13, Ui.DIM));
        LinearLayout rowPerm = new LinearLayout(this);
        rowPerm.setOrientation(LinearLayout.HORIZONTAL);
        rowPerm.setGravity(Gravity.CENTER_VERTICAL);
        rowPerm.setPadding(0, Ui.dp(this, 4), 0, 0);
        rowPerm.addView(Ui.button(this, "获取USB调试权限", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                acquireUsbPermission();
            }
        }));
        permState = Ui.text(this, "", 12, Ui.DIM);
        LinearLayout.LayoutParams pmlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pmlp.leftMargin = Ui.dp(this, 12);
        rowPerm.addView(permState, pmlp);
        col.addView(rowPerm);

        TextView permNote = Ui.text(this,
                "获取悬浮球所需的权限（点一次按钮依次办好）：\n"
                        + "· USB 调试：弹「允许 USB 调试吗」点允许即接通本机 adb；能写的话会把公钥写进系统 "
                        + "/data/misc/adb/adb_keys，重启车机不用再手动允许"
                        + "（个别 ROM 不让写，那就只对本次开机有效，重启后再点一次允许即可）；\n"
                        + "· 悬浮窗：用本机 adb 把「显示在其他应用上层」打开，悬浮球才挂得到副屏；\n"
                        + "· 无障碍：开启「副屏坞 · 返回/主页」，悬浮球面板里的「←」「⌂」才能用；\n"
                        + "· 通知使用权：开启后副屏歌词才能读到正在播放的音乐（打开副屏歌词时若缺这项也会自动帮你获取）。\n"
                        + "都绿了就能正常用悬浮球和副屏歌词；哪项没成功下面状态栏会写明原因。",
                11, Ui.DIM);
        permNote.setLineSpacing(Ui.dp(this, 3), 1f);
        permNote.setPadding(0, Ui.dp(this, 6), 0, 0);
        col.addView(permNote);
        col.addView(Ui.space(this, 16));

        // 3. 投屏应用：点按钮直接弹出应用选择，点哪个图标就单独投哪个到副屏；
        //    投坞（整面图标网格）和关闭坞也放在这一节
        col.addView(Ui.text(this, "3. 投屏应用", 13, Ui.DIM));
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 64));
        pillLp.topMargin = Ui.dp(this, 10);
        col.addView(Ui.pillButton(this, "投屏应用（点开选应用）", 64, 18, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCastAppDialog();
            }
        }), pillLp);
        col.addView(Ui.space(this, 8));

        LinearLayout castRow = new LinearLayout(this);
        castRow.setOrientation(LinearLayout.HORIZONTAL);
        castRow.setGravity(Gravity.CENTER_VERTICAL);
        castRow.addView(Ui.button(this, "投到所选屏（应用坞）", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendDock();
            }
        }));
        TextView castNote = Ui.text(this, "把整面应用坞投到下面选的屏幕；关闭副屏坞也在这里", 11, Ui.DIM);
        LinearLayout.LayoutParams cnlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cnlp.leftMargin = Ui.dp(this, 10);
        castRow.addView(castNote, cnlp);
        col.addView(castRow);

        col.addView(Ui.space(this, 6));
        col.addView(Ui.button(this, "关闭副屏坞", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeDock();
            }
        }));
        col.addView(Ui.space(this, 16));

        // 4. 副屏桌面（原第二页第 5 项）
        col.addView(Ui.text(this, "4. 副屏桌面", 13, Ui.DIM));
        col.addView(passengerRow());
        col.addView(Ui.space(this, 16));

        // 5. 目标屏幕（投屏应用 / 投到所选屏 都投到这里选的屏幕）
        col.addView(Ui.text(this, "5. 目标屏幕", 13, Ui.DIM));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(listBox);
        col.addView(Ui.space(this, 14));

        // 6. 应用清单
        col.addView(Ui.text(this, "6. 应用清单（坞和悬浮球面板）", 13, Ui.DIM));
        col.addView(appModeRow());
        col.addView(Ui.space(this, 16));

        // 7. 方向盘控制（原第二页第 4 项，挪到本页）
        col.addView(Ui.text(this, "7. 方向盘控制", 13, Ui.DIM));
        col.addView(steerRow());
        TextView steerNote = Ui.text(this,
                "关闭 = 不接管；全部接管 = 上一首 / 下一首 / 播放暂停转成媒体键，主屏副屏谁在放控谁；"
                        + "仅副屏 = 只有副屏正在放歌时才响应方控，副屏没放不抢主屏。"
                        + "建议关掉其他应用自带的方控，避免一起切歌。",
                11, Ui.DIM);
        steerNote.setLineSpacing(Ui.dp(this, 3), 1f);
        steerNote.setPadding(0, Ui.dp(this, 6), 0, 0);
        col.addView(steerNote);
        col.addView(Ui.space(this, 16));

        // 8 / 9. 缩放放最后
        col.addView(Ui.text(this, "8. 主界面缩放", 13, Ui.DIM));
        col.addView(scaleRow(false, Prefs.scale(this)));
        col.addView(Ui.space(this, 14));

        col.addView(Ui.text(this, "9. 副屏坞缩放", 13, Ui.DIM));
        col.addView(scaleRow(true, Prefs.dockScale(this)));
        col.addView(Ui.space(this, 16));

        TextView note = Ui.text(this,
                "使用说明\n"
                        + "1. 首次使用：点上面的「获取USB调试权限」，按弹出的提示全部点「允许」。\n"
                        + "2. 开启悬浮球：副屏出现悬浮圆球后，点一下就能弹出应用面板，再点图标即在该屏打开应用。\n"
                        + "3. 投屏应用：点「投屏应用（点开选应用）」弹出应用选择，点哪个图标就单独投哪个到副屏；"
                        + "「投到所选屏」投整面应用坞，屏幕在「5. 目标屏幕」里选。\n"
                        + "4. 坞里长按图标可以拖动排序，坞、悬浮球面板、投屏应用共用这一份顺序。\n"
                        + "5. 方向盘控制：本页「7. 方向盘控制」选关闭 / 全部接管 / 仅副屏。\n"
                        + "6. 面板按钮：顶部「←」返回、「⌂」回桌面、「垃圾桶」一键关闭当前应用。\n"
                        + "7. 其他调整：本页改缩放、隐藏或恢复副屏侧栏；第二页调悬浮球外观。\n"
                        + "8. 功能点了没反应：重新点一次「获取USB调试权限」，状态全绿即可。\n"
                        + "· 感谢工控人家对本项目的技术指导。",
                11, Ui.DIM);
        note.setLineSpacing(Ui.dp(this, 3), 1f);
        col.addView(note);
    }

    /** 开机启动悬浮球那一行的状态字。 */
    private void paintBootFloat(TextView tv) {
        boolean on = Prefs.bootFloat(this);
        tv.setText(on ? "已开启" : "已关闭");
        tv.setTextColor(on ? 0xFF4CAF50 : Ui.DIM);
    }

    /** 「打开程序自动开悬浮球」那一行的状态字。 */
    private void paintAppOpenFloat(TextView tv) {
        boolean on = Prefs.appOpenFloat(this);
        tv.setText(on ? "已开启" : "已关闭");
        tv.setTextColor(on ? 0xFF4CAF50 : Ui.DIM);
    }

    /** 副屏歌词那一行的状态字 + 主屏/副屏开关配色。 */
    private void paintLyricState() {
        boolean on = Prefs.lyricOn(this);
        boolean run = LyricService.isRunning();
        boolean ntf = LyricService.hasNotificationAccess(this);
        if (lyricState != null) {
            String s;
            if (!on) {
                s = "已关闭";
            } else if (run) {
                s = ntf ? "运行中" : "运行中 · 缺通知使用权";
            } else {
                s = "已开启（等待启动）";
            }
            lyricState.setText(s);
            lyricState.setTextColor(on && run && ntf ? 0xFF4CAF50 : Ui.DIM);
        }
        tintChip(lyricMainChip, Prefs.lyricMain(this));
        tintChip(lyricSubChip, Prefs.lyricSub(this));
        if (lyricStyleChips != null) {
            int cur = Prefs.lyricStyle(this);
            for (int i = 0; i < lyricStyleChips.length; i++) {
                tintChip(lyricStyleChips[i], i == cur);
            }
        }
    }

    /** 单独一页：歌词舞台 —— 开关、效果、显示位置、权限都放这儿。 */
    private void buildLyricColumn(LinearLayout col) {
        col.addView(Ui.text(this, "1. 开关", 13, Ui.DIM));
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);
        row1.setPadding(0, Ui.dp(this, 2), 0, 0);
        row1.addView(Ui.button(this, "副屏歌词", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean on = !Prefs.lyricOn(MainActivity.this);
                Prefs.setLyricOn(MainActivity.this, on);
                if (on) {
                    ensureLyricPermission();
                    LyricService.start(MainActivity.this);
                } else {
                    LyricService.stop(MainActivity.this);
                }
                paintLyricState();
                status.setText(on
                        ? "已开启副屏歌词：正在播放的音乐会自动显示歌词舞台。若缺少「通知使用权」已自动帮你获取（在「1. 常规设置」里也能手动点「获取USB调试权限」）。"
                        : "已关闭副屏歌词。");
            }
        }));
        lyricState = Ui.text(this, "", 11, Ui.DIM);
        LinearLayout.LayoutParams lylp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lylp.leftMargin = Ui.dp(this, 10);
        row1.addView(lyricState, lylp);
        col.addView(row1);
        col.addView(Ui.space(this, 14));

        col.addView(Ui.text(this, "2. 显示效果（点一下立刻换，舞台右上角也能换）", 13, Ui.DIM));
        LinearLayout rowStyle = new LinearLayout(this);
        rowStyle.setOrientation(LinearLayout.HORIZONTAL);
        rowStyle.setPadding(0, Ui.dp(this, 6), 0, 0);
        final String[] styleNames = {"专辑舞台", "氛围歌词", "纸感跳动"};
        lyricStyleChips = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int st = i;
            TextView chip = Ui.chip(this, styleNames[i], false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    LyricService.setStyle(MainActivity.this, st);
                    paintLyricState();
                    status.setText("歌词效果已切换为「" + LyricView.styleName(st) + "」");
                }
            });
            lyricStyleChips[i] = chip;
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                clp.leftMargin = Ui.dp(this, 8);
            }
            rowStyle.addView(chip, clp);
        }
        col.addView(rowStyle);
        col.addView(Ui.space(this, 14));

        col.addView(Ui.text(this, "3. 显示位置", 13, Ui.DIM));
        LinearLayout rowPos = new LinearLayout(this);
        rowPos.setOrientation(LinearLayout.HORIZONTAL);
        rowPos.setGravity(Gravity.CENTER_VERTICAL);
        rowPos.setPadding(0, Ui.dp(this, 6), 0, 0);
        lyricMainChip = Ui.chip(this, "主屏舞台（应用内）", Prefs.lyricMain(this), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 主屏不用悬浮窗盖屏幕，直接打开 paozidocker 自己的全屏歌词页面
                Prefs.setLyricMain(MainActivity.this, true);
                ensureLyricPermission();
                if (!LyricService.isRunning()) {
                    Prefs.setLyricOn(MainActivity.this, true);
                    LyricService.start(MainActivity.this);
                }
                paintLyricState();
                startActivity(new Intent(MainActivity.this, LyricStageActivity.class));
            }
        });
        rowPos.addView(lyricMainChip);
        lyricSubChip = Ui.chip(this, "副屏歌词", Prefs.lyricSub(this), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean on = !Prefs.lyricSub(MainActivity.this);
                Prefs.setLyricSub(MainActivity.this, on);
                if (on) {
                    ensureLyricPermission();
                    if (!LyricService.isRunning()) {
                        Prefs.setLyricOn(MainActivity.this, true);
                        LyricService.start(MainActivity.this);
                    }
                }
                paintLyricState();
                LyricService.apply(MainActivity.this);
                status.setText(on ? "副屏歌词已打开：歌词会投到选好的副屏上（右上角「× 退出」可关掉）。" : "副屏歌词已关闭。");
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = Ui.dp(this, 8);
        rowPos.addView(lyricSubChip, slp);
        col.addView(rowPos);
        col.addView(Ui.space(this, 10));

        TextView lyricNote = Ui.text(this,
                "说明：\n"
                        + "· 「主屏舞台」在 paozidocker 里全屏打开歌词页面，不是系统悬浮窗，不挡别的应用，右上角「× 退出」或返回键退出；\n"
                        + "· 「副屏歌词」会在副屏挂一个歌词窗，右上角同样有「× 退出」；\n"
                        + "· 歌词来自音乐 APP 通过媒体会话公开出来的 LRC 歌词。飞牛音乐、跑跑桌面的播客/QQ音乐等会带歌词；"
                        + "酷我/酷狗这类车机版如果不往媒体会话里放歌词，就只能显示歌名和专辑卡片（缺歌词）。\n"
                        + "· 三种效果：专辑舞台（左侧队列卡片可左右拖、右侧滚动歌词）、氛围歌词（封面取色 + 同心圆环 + 中间大字）、纸感跳动（浅色纸感手写体逐词弹跳）。",
                11, Ui.DIM);
        lyricNote.setLineSpacing(Ui.dp(this, 3), 1f);
        lyricNote.setPadding(0, Ui.dp(this, 4), 0, 0);
        col.addView(lyricNote);
        paintLyricState();
    }

    /**
     * 打开副屏歌词时顺手看一眼「通知使用权」：已经有了就什么都不做；
     * 还没有就直接走常规设置里那套「获取USB调试权限」，把通知使用权（连同其它权限）一次开好。
     */
    private void ensureLyricPermission() {
        if (LyricService.hasNotificationAccess(this)) {
            return;
        }
        acquireUsbPermission();
    }

    /** Ui.chip 只有初始配色，切换后重新刷一下选中态。 */
    private void tintChip(TextView chip, boolean on) {
        if (chip == null) {
            return;
        }
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(Ui.dp(this, 9));
        gd.setColor(on ? Ui.ACCENT : 0xFF1B222C);
        chip.setBackground(gd);
        chip.setTextColor(on ? Ui.ON_ACCENT : Ui.FG);
    }


    /** 第二页：悬浮球的外观、图标、应用面板（常驻开关和副屏桌面已挪到第一页）。 */
    private void buildBallColumn(LinearLayout col) {
        col.addView(Ui.text(this, "1. 外观", 13, Ui.DIM));
        col.addView(ballSeekBar("大小", 40, 128, Prefs.ballSize(this), true));
        col.addView(ballSeekBar("不透明度", 8, 100, Prefs.ballAlpha(this), false));
        col.addView(Ui.space(this, 12));

        col.addView(Ui.text(this, "2. 图标", 13, Ui.DIM));
        col.addView(ballIconRow());
        col.addView(ballHistoryRow());
        col.addView(Ui.space(this, 12));

        col.addView(Ui.text(this, "3. 应用面板", 13, Ui.DIM));
        col.addView(panelBgRow());
        col.addView(panelTintRow());
        col.addView(panelOpacityRow());
        col.addView(panelOpenModeRow());
        col.addView(Ui.space(this, 12));

        TextView floatNote = Ui.text(this,
                "球常驻在副驾屏上，点开就是一块半屏应用面板，不用每次投坞、也不会被目标应用盖住。"
                        + "拖到哪儿就记在哪儿；上面拖大小和不透明度进度条，即时生效、位置不丢。\n"
                        + "面板顶部的「全屏」会把面板铺满整块副屏，同一个键随即变成「缩小」，点一下回到默认半屏；"
                        + "全屏前后都是同一块毛玻璃窗口，模糊不会掉。\n"
                        + "「打开方式」决定每次点开悬浮球时先出现小窗还是全屏，默认小窗；面板里那个图标随时能切。\n"
                        + "「毛玻璃 / 纯色」决定要不要模糊身后的应用；玻璃颜色里的「黑 / 白」只是给这块玻璃染色，"
                        + "选的还是毛玻璃，模糊照旧，不会变成一块实心色板；「自动」则跟着系统深浅色走。\n"
                        + "「透明度」那根进度条管的就是这层蒙版的浓淡：往右越透、越能看见身后的模糊，"
                        + "往左越实、字越清楚。拖的时候副屏上的面板会跟着变，不用重开。\n"
                        + "「图标」那行可以换成你自己的图片：选完会进圆形取景，拖动、缩放决定露出哪块；"
                        + "换过的图都留在下面，点一下就切回去。\n"
                        + "代价是 overlay 抢不到焦点，面板里不能打字——要输入的时候还是用 Activity 坞。",
                11, Ui.DIM);
        floatNote.setLineSpacing(Ui.dp(this, 3), 1f);
        floatNote.setPadding(0, Ui.dp(this, 6), 0, 0);
        col.addView(floatNote);
    }

    private void refreshDisplays() {
        listBox.removeAllViews();
        List<Display> ds = Displays.all(this);
        if (selected < 0 || Displays.byId(this, selected) == null) {
            selected = Displays.autoPick(this, 3);
        }
        for (final Display d : ds) {
            final int id = d.getDisplayId();
            final boolean on = id == selected;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(this, 10), Ui.dp(this, 9), Ui.dp(this, 10), Ui.dp(this, 9));
            row.setBackgroundColor(on ? 0xFF16202B : 0xFF11161C);

            TextView mark = Ui.text(this, on ? "●" : "○", 13, on ? Ui.ACCENT : Ui.DIM);
            row.addView(mark);
            TextView tv = Ui.text(this, Displays.describe(d), 12, on ? Ui.FG : Ui.DIM);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = Ui.dp(this, 10);
            row.addView(tv, tlp);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selected = id;
                    Prefs.setTargetDisplay(MainActivity.this, id);
                    refreshDisplays();
                    status.setText("已选 display " + id + "（" + Displays.describe(d) + "）");
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Ui.dp(this, 6);
            listBox.addView(row, lp);
        }

        listBox.addView(Ui.button(this, "重新扫描屏幕", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshDisplays();
                status.setText("已重新扫描，共 " + Displays.all(MainActivity.this).size() + " 块屏");
            }
        }));
    }

    /** 第一页「2. 获取USB调试权限」旁边那一行：USB 永久授权 / 悬浮窗 / 无障碍 三项是否就绪。 */
    private void refreshPermState() {
        if (permState == null) {
            return;
        }
        boolean ov = false;
        try {
            ov = Settings.canDrawOverlays(this);
        } catch (Throwable ignored) {
        }
        boolean usb = LocalAdb.persistedSaved(this) || LocalAdb.channelAlive();
        boolean a11y = NavService.enabled(this);
        permState.setText((ov ? "悬浮窗✓" : "悬浮窗✗")
                + " " + (usb ? "USB✓" : "USB✗")
                + " " + (a11y ? "无障碍✓" : "无障碍✗"));
        permState.setTextColor(ov && usb && a11y ? 0xFF4CAF50 : Ui.DIM);
    }

    /** 读侧栏那个包的 SYSTEM_ALERT_WINDOW op 状态，不用连 adb。 */
    private int barMode() {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(BAR_PKG, 0);
            AppOpsManager am = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
            if (am == null) {
                return -99;
            }
            return am.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, ai.uid, BAR_PKG);
        } catch (Throwable t) {
            return -99;
        }
    }

    private void refreshBarState() {
        if (barState == null) {
            return;
        }
        int mode = barMode();
        if (mode == -99) {
            barState.setText("找不到 " + BAR_PKG);
            barState.setTextColor(Ui.DIM);
        } else if (mode == AppOpsManager.MODE_IGNORED || mode == AppOpsManager.MODE_ERRORED) {
            barState.setText("已隐藏");
            barState.setTextColor(0xFF4CAF50);
        } else {
            barState.setText(mode == AppOpsManager.MODE_DEFAULT ? "默认（显示中）" : "显示中");
            barState.setTextColor(Ui.DIM);
        }
    }

    // ---------------- 悬浮球 / 无障碍 ----------------

    private void setFloat(boolean on) {
        if (on) {
            if (!Settings.canDrawOverlays(this)) {
                status.setText("先点第一页「2. 获取USB调试权限」，"
                        + "把悬浮球需要的 USB 调试 / 悬浮窗 / 无障碍一次开好，"
                        + "悬浮球才挂得到副屏上。");
                return;
            }
            Prefs.setFloatBall(this, true);
            if (selected >= 0) {
                Prefs.setTargetDisplay(this, selected);
            }
            FloatBallService.start(this);
            status.setText("悬浮球启动中…目标 display " + Prefs.targetDisplay(this)
                    + "\n副屏上会出现一个圆形图标球，拖到顺手的位置就行。");
        } else {
            Prefs.setFloatBall(this, false);
            FloatBallService.stop(this);
            status.setText("悬浮球已关闭。");
        }
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                refreshFloatState();
            }
        }, 800L);
    }

    private void refreshFloatState() {
        if (floatState == null) {
            return;
        }
        boolean on = FloatBallService.isRunning();
        floatState.setText(on ? "运行中" : "未运行");
        floatState.setTextColor(on ? 0xFF4CAF50 : Ui.DIM);
    }

    /** 通过本机 adb 通道改 appops，切掉/恢复副屏那条侧栏。 */
    private void setBar(final boolean hide) {
        if (barBusy) {
            toast("上一个操作还没结束");
            return;
        }
        barBusy = true;
        final String cmd = "appops set " + BAR_PKG + " SYSTEM_ALERT_WINDOW "
                + (hide ? "deny" : "allow");
        status.setText((hide ? "隐藏侧栏" : "恢复侧栏") + "…正在连本机 adb\n" + cmd);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final LocalAdb.Result r = LocalAdb.shell(getApplicationContext(), cmd);
                // appops 生效是异步的，稍等一下再回读状态验证
                int mode = -99;
                if (r.ok) {
                    try {
                        Thread.sleep(400L);
                    } catch (InterruptedException ignored) {
                    }
                    mode = barMode();
                }
                final int fm = mode;
                final boolean changed = hide
                        ? (fm == AppOpsManager.MODE_IGNORED || fm == AppOpsManager.MODE_ERRORED)
                        : (fm != -99 && fm != AppOpsManager.MODE_IGNORED
                        && fm != AppOpsManager.MODE_ERRORED);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        barBusy = false;
                        refreshBarState();
                        if (!r.ok) {
                            status.setText("失败：" + brief(r.output, "adb 没返回内容"));
                            return;
                        }
                        String detail = brief(r.output, "adbd 无报错");
                        if (changed) {
                            status.setText((hide ? "侧栏已隐藏，副屏整块 1920×720 可用了。"
                                    : "侧栏已恢复显示。")
                                    + "\n（" + detail + "）");
                        } else {
                            status.setText("命令发出去了，但状态没变（当前 mode=" + fm + "）。\n"
                                    + detail + "\n"
                                    + "试试把坞关掉重投一次；仍不行就用命令行兜底：\n"
                                    + cmd);
                        }
                    }
                });
            }
        }, "bar-adb").start();
    }

    // ---------------- actions ----------------

    private void sendDock() {
        if (selected < 0) {
            status.setText("还没选屏幕");
            return;
        }
        Prefs.setTargetDisplay(this, selected);
        Intent i = new Intent(this, DockActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startOnDisplay(this, i, selected);
            status.setText("已投到 display " + selected + "。副屏应该铺出应用坞的图标网格。");
        } catch (Throwable t) {
            status.setText("投放失败：" + t + "\n试试换个目标屏幕，或点「关闭副屏坞」后重投。");
        }
    }

    private void closeDock() {
        try {
            sendBroadcast(new Intent(DockActivity.ACTION_CLOSE).setPackage(getPackageName()));
        } catch (Throwable ignored) {
        }
        status.setText("已发送关闭指令");
    }

    /**
     * 悬浮球外观进度条：size=true 改直径（40~128px），false 改不透明度（8%~100%）。
     * 大小拖动会重解码图标位图，拖动中只刷数字、松手统一应用；
     * 不透明度只改窗口 alpha，拖动中实时生效。
     */
    private View ballSeekBar(String label, final int min, final int max, int cur, final boolean size) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 6), 0, 0);
        row.addView(Ui.text(this, label, 11, Ui.DIM), new LinearLayout.LayoutParams(
                Ui.dp(this, 56), ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView val = Ui.text(this, size ? cur + "px" : cur + "%", 11, Ui.FG);

        SeekBar bar = new SeekBar(this);
        try {
            bar.setMin(min);   // API 26+；车机是 Android 12
        } catch (Throwable t) {
            // 老系统上没有 setMin：进度按 0~(max-min) 映射
        }
        bar.setMax(max);
        bar.setProgress(cur);
        ColorStateList accent = ColorStateList.valueOf(Ui.ACCENT);
        bar.setProgressTintList(accent);
        bar.setThumbTintList(accent);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar b, int p, boolean fromUser) {
                if (!fromUser) {
                    return;
                }
                int v = Math.max(min, Math.min(max, p));
                val.setText(size ? v + "px" : v + "%");
                if (!size) {
                    // 不透明度：只改窗口 alpha，拖动中实时变
                    Prefs.setBallAlpha(MainActivity.this, v);
                    pushBallLook();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar b) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar b) {
                int v = Math.max(min, Math.min(max, b.getProgress()));
                if (size) {
                    // 大小：重解码图标位图比较重，松手再统一应用
                    Prefs.setBallSize(MainActivity.this, v);
                    pushBallLook();
                    status.setText("悬浮球大小：" + v + " px");
                } else {
                    status.setText("悬浮球不透明度：" + v + "%");
                }
            }
        });

        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1f);
        row.addView(bar, slp);
        row.addView(val, new LinearLayout.LayoutParams(
                Ui.dp(this, 56), ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /** 让正在跑的球就地换外观（不重建界面、位置不丢）。 */
    private void pushBallLook() {
        if (FloatBallService.isRunning()) {
            try {
                Intent i = new Intent(this, FloatBallService.class);
                i.setAction(FloatBallService.ACTION_REFRESH);
                startService(i);
            } catch (Throwable ignored) {
            }
        }
    }

    /** 带结果文案的版本：换图标等要重建界面刷新历史条的改动走这里。 */
    private void pushBallLook(String what) {
        pushBallLook();
        sPendingStatus = what + (FloatBallService.isRunning() ? "，已生效。" : "（悬浮球没开，下次开启时生效）");
        recreate();
    }

    // ---------------- 悬浮球图标 ----------------

    /** 图标一行：选图 / 恢复默认 + 当前状态。 */
    private View ballIconRow() {
        boolean custom = BallIcon.hasCurrent(this);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 8), 0, 0);
        row.addView(Ui.text(this, "图标", 11, Ui.DIM), new LinearLayout.LayoutParams(
                Ui.dp(this, 38), ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(Ui.button(this, "选择图片", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickIcon();
            }
        }));
        row.addView(Ui.button(this, "恢复默认", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                resetIcon();
            }
        }));
        iconState = Ui.text(this, custom ? "自定义" : "内置", 11, custom ? 0xFF4CAF50 : Ui.DIM);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.leftMargin = Ui.dp(this, 10);
        row.addView(iconState, ilp);
        return row;
    }

    /** 历史图标：横向一条圆形缩略图，点一下切过去，长按删掉。 */
    private View ballHistoryRow() {
        List<File> hist = BallIcon.history(this);
        if (hist.isEmpty()) {
            TextView none = Ui.text(this,
                    "换过的图标会留在这条里，点一下就能切回去（长按删除），最多留 "
                            + BallIcon.MAX_KEEP + " 张。", 11, Ui.DIM);
            none.setPadding(0, Ui.dp(this, 10), 0, 0);
            return none;
        }

        String cur = Prefs.ballIcon(this);
        HorizontalScrollView sc = new HorizontalScrollView(this);
        sc.setHorizontalScrollBarEnabled(false);
        sc.setClipToPadding(false);
        sc.setPadding(0, Ui.dp(this, 10), 0, 0);

        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        int side = Ui.dp(this, 52);
        for (final File f : hist) {
            Bitmap bmp = BallIcon.decodeFile(f, Math.max(96, side * 2));
            if (bmp == null) {
                continue;   // 文件坏了就当它不存在，别让一行图裂开
            }
            boolean on = f.getName().equals(cur);

            ImageView iv = new ImageView(this);
            iv.setImageBitmap(bmp);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);

            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(0xFF1B222C);
            int ring = Math.max(2, Ui.dp(this, 2));
            bg.setStroke(ring, on ? Ui.ACCENT : 0x33FFFFFF);
            iv.setBackground(bg);
            iv.setClipToOutline(true);
            iv.setPadding(ring, ring, ring, ring);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(side, side);
            lp.rightMargin = Ui.dp(this, 10);
            iv.setLayoutParams(lp);
            iv.setClickable(true);
            iv.setFocusable(true);
            iv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    useIcon(f);
                }
            });
            iv.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    deleteIcon(f);
                    return true;
                }
            });
            strip.addView(iv);
        }
        sc.addView(strip);
        return sc;
    }

    /** 面板背景：毛玻璃（模糊身后的应用）/ 半透明纯色。ROM 没开模糊时直说。 */
    private View panelBgRow() {
        final boolean glass = Prefs.panelGlass(this);
        final boolean supported = FloatBallService.blurSupported(this);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 8), 0, 0);
        row.addView(Ui.text(this, "面板", 11, Ui.DIM), new LinearLayout.LayoutParams(
                Ui.dp(this, 38), ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(Ui.chip(this, "毛玻璃", glass, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyPanelGlass(true);
            }
        }));
        row.addView(Ui.chip(this, "纯色", !glass, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyPanelGlass(false);
            }
        }));
        // 读的是系统设置本身（同步），不是异步那个接口，所以这行基本可信；
        // 读到没开时点一下就能用本机 adb 打开（有些 ROM 重启后会把这项重置成 0）
        TextView st = Ui.text(this, supported ? "系统已开模糊" : "系统未开·点此打开", 11,
                supported ? Ui.DIM : 0xFFFFA726);
        if (!supported) {
            st.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    adbFixBlur();
                }
            });
        }
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.leftMargin = Ui.dp(this, 10);
        row.addView(st, stlp);
        return row;
    }

    /**
     * 玻璃染色：黑玻璃 / 白玻璃。
     * 注意这不是「纯色」——换的只是贴在毛玻璃上那层半透明蒙版的颜色，
     * 窗口的 FLAG_BLUR_BEHIND 不动，身后的应用照样是模糊的。
     */
    private View panelTintRow() {
        final int tint = Prefs.panelTint(this);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 8), 0, 0);
        row.addView(Ui.text(this, "玻璃色", 11, Ui.DIM), new LinearLayout.LayoutParams(
                Ui.dp(this, 44), ViewGroup.LayoutParams.WRAP_CONTENT));

        String[] names = {"黑玻璃", "白玻璃", "自动"};
        int[] values = {Prefs.TINT_BLACK, Prefs.TINT_WHITE, Prefs.TINT_AUTO};
        for (int k = 0; k < names.length; k++) {
            final int v = values[k];
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (k > 0) {
                lp.leftMargin = Ui.dp(this, 8);
            }
            row.addView(Ui.chip(this, names[k], tint == v, new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    applyPanelTint(v);
                }
            }), lp);
        }

        TextView st = Ui.text(this, tint == Prefs.TINT_AUTO ? "跟系统深浅色" : "", 11, Ui.DIM);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.leftMargin = Ui.dp(this, 10);
        row.addView(st, stlp);
        return row;
    }

    /**
     * 玻璃蒙版透明度：一根进度条，拖到哪儿算哪儿，0 = 全实心、90 = 几乎只剩模糊。
     * 副屏上面板开着的话会跟着拖动实时变（只换蒙版，不重建窗口，所以不闪）。
     */
    private View panelOpacityRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 6), 0, 0);
        row.addView(Ui.text(this, "透明度", 11, Ui.DIM), new LinearLayout.LayoutParams(
                Ui.dp(this, 44), ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView val = Ui.text(this, Prefs.panelTransparency(this) + "%", 11, Ui.FG);

        SeekBar bar = new SeekBar(this);
        bar.setMax(90);
        bar.setProgress(Prefs.panelTransparency(this));
        ColorStateList accent = ColorStateList.valueOf(Ui.ACCENT);
        bar.setProgressTintList(accent);
        bar.setThumbTintList(accent);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar b, int p, boolean fromUser) {
                if (!fromUser) {
                    return;
                }
                val.setText(p + "%");
                Prefs.setPanelTransparency(MainActivity.this, p);
                if (FloatBallService.isRunning()) {
                    try {
                        Intent i = new Intent(MainActivity.this, FloatBallService.class);
                        i.setAction(FloatBallService.ACTION_REFRESH);
                        startService(i);
                    } catch (Throwable ignored) {
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar b) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar b) {
            }
        });

        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1f);
        row.addView(bar, slp);
        row.addView(val, new LinearLayout.LayoutParams(
                Ui.dp(this, 44), ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /**
     * 「副屏桌面」一节：副屏被投黑、`⌂` 也拉不回来时的最后一根稻草。
     * 「恢复副屏桌面」走 adb `am start --display` 把 copilotshowapp 拉回来并补唤醒键；
     * 「隐藏侧栏 / 恢复侧栏」拆成两个独立按钮，各自只发一条 appops 命令，不再按状态猜。
     */
    private View passengerRow() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, Ui.dp(this, 8), 0, 0);

        col.addView(passengerBtn("恢复副屏桌面", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                rescuePassenger();
            }
        }, "把副屏桌面（" + NavService.PASSENGER_PKG + "）拉回来，同时把侧栏权限恢复为 allow"));

        LinearLayout hideRow = new LinearLayout(this);
        hideRow.setOrientation(LinearLayout.HORIZONTAL);
        hideRow.setGravity(Gravity.CENTER_VERTICAL);
        hideRow.setPadding(0, Ui.dp(this, 5), 0, 0);
        hideRow.addView(Ui.button(this, "隐藏侧栏", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmHideBar();
            }
        }));
        barState = Ui.text(this, "", 11, Ui.DIM);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = Ui.dp(this, 10);
        hideRow.addView(barState, blp);
        col.addView(hideRow);
        col.addView(autoRescueRow());

        col.addView(passengerBtn("恢复侧栏", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setBar(false);
            }
        }, "把 " + NavService.PASSENGER_PKG + " 的 SYSTEM_ALERT_WINDOW 改回 allow，侧栏重新出现"));

        LinearLayout killRow = new LinearLayout(this);
        killRow.setOrientation(LinearLayout.HORIZONTAL);
        killRow.setGravity(Gravity.CENTER_VERTICAL);
        killRow.setPadding(0, Ui.dp(this, 5), 0, 0);
        killRow.addView(Ui.button(this, "🗑 杀死副屏APP", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                killPassengerFlow();
            }
        }));
        killState = Ui.text(this, "杀副屏当前前台应用", 11, Ui.DIM);
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        klp.leftMargin = Ui.dp(this, 10);
        killRow.addView(killState, klp);
        col.addView(killRow);
        return col;
    }

    /** 副屏桌面那一节的一行：按钮 + 右侧说明文字。 */
    private View passengerBtn(String label, View.OnClickListener click, String desc) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 5), 0, 0);
        row.addView(Ui.button(this, label, click));
        TextView st = Ui.text(this, desc, 11, Ui.DIM);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(this, 10);
        row.addView(st, lp);
        return row;
    }

    /**
     * 「隐藏侧栏专用开机自检」开关：开着时悬浮球服务启动 1 秒后先恢复副屏桌面
     * （同时把侧栏权限放回 allow、补唤醒键），再过 0.5 秒重新隐藏侧栏。默认关。
     */
    private View autoRescueRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 5), 0, 0);

        final TextView state = Ui.text(this, "", 11, Ui.DIM);
        row.addView(Ui.button(this, "隐藏侧栏专用开机自检", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean on = !Prefs.autoRescue(MainActivity.this);
                Prefs.setAutoRescue(MainActivity.this, on);
                paintAutoRescueState(state);
                status.setText(on
                        ? "已开启「隐藏侧栏专用开机自检」：\n悬浮球启动 1 秒后自动恢复副屏桌面"
                        + "（同时恢复侧栏权限并补唤醒键），再过 0.5 秒重新隐藏侧栏。"
                        : "已关闭「隐藏侧栏专用开机自检」。");
            }
        }));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(this, 10);
        row.addView(state, lp);
        paintAutoRescueState(state);
        return row;
    }

    private void paintAutoRescueState(TextView tv) {
        boolean on = Prefs.autoRescue(this);
        tv.setText(on ? "已开启（1 秒后恢复桌面，0.5 秒后隐藏侧栏）" : "已关闭");
        tv.setTextColor(on ? 0xFF4CAF50 : Ui.DIM);
    }

    /** 点「隐藏侧栏」先弹一个大字提醒框：只在 C11 测过；重启可能黑屏；怎么恢复。 */
    private void confirmHideBar() {
        if (barBusy) {
            toast("上一个操作还没结束");
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 26), Ui.dp(this, 24), Ui.dp(this, 26), Ui.dp(this, 22));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 18));
        bg.setColor(0xFF161C24);
        bg.setStroke(Ui.dp(this, 1), 0xFF2B3644);
        box.setBackground(bg);

        TextView title = Ui.text(this, "隐藏侧栏前请先看这里", 21, Ui.FG);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        box.addView(title);

        TextView msg = Ui.text(this,
                "仅在 C11 上测试过，其他车型未验证。\n\n"
                        + "重启车机后，副屏可能黑屏并无法显示原生桌面，"
                        + "请打开下方「隐藏侧栏专用开机自检」，或点「恢复副屏桌面」即可恢复。",
                17, Ui.FG);
        msg.setLineSpacing(Ui.dp(this, 5), 1f);
        msg.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 20));
        box.addView(msg);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.END);

        TextView cancel = Ui.text(this, "取消", 16, Ui.FG);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(Ui.dp(this, 22), Ui.dp(this, 12), Ui.dp(this, 22), Ui.dp(this, 12));
        GradientDrawable cg = new GradientDrawable();
        cg.setCornerRadius(Ui.dp(this, 12));
        cg.setColor(0xFF1B222C);
        cancel.setBackground(cg);
        cancel.setClickable(true);
        cancel.setFocusable(true);
        btns.addView(cancel);

        TextView ok = Ui.text(this, "仍要隐藏", 16, Ui.ON_ACCENT);
        ok.setGravity(Gravity.CENTER);
        ok.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        ok.setPadding(Ui.dp(this, 22), Ui.dp(this, 12), Ui.dp(this, 22), Ui.dp(this, 12));
        GradientDrawable og = new GradientDrawable();
        og.setCornerRadius(Ui.dp(this, 12));
        og.setColor(Ui.ACCENT);
        ok.setBackground(og);
        ok.setClickable(true);
        ok.setFocusable(true);
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        okLp.leftMargin = Ui.dp(this, 12);
        btns.addView(ok, okLp);
        box.addView(btns);

        final android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(this)
                .setView(box)
                .create();
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                setBar(true);
            }
        });
        dlg.show();
        android.view.Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            // 提醒框占主屏宽度的 86%，字也比设置页的说明文字大一号
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.86f);
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    /** 把 adb 输出截短：只留前 4 行 / 200 字，避免状态栏刷出一大串返回代码。 */
    private static String brief(String out, String fallback) {
        if (out == null) {
            return fallback;
        }
        String t = out.trim();
        if (t.length() == 0) {
            return fallback;
        }
        String[] lines = t.split("\n");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length && i < 4; i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(lines[i]);
        }
        if (lines.length > 4 || sb.length() > 200) {
            return (sb.length() > 200 ? sb.substring(0, 200) : sb.toString())
                    + "\n…（输出较长，已省略）";
        }
        return sb.toString();
    }

    /** 那个屏现在该按哪块算：设置里选过就用选的，没选就取第一块非主屏。 */
    private int rescueDisplay() {
        int id = Prefs.targetDisplay(this);
        if (id >= 0) {
            return id;
        }
        try {
            DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
            if (dm != null) {
                for (Display d : dm.getDisplays()) {
                    if (d.getDisplayId() != Display.DEFAULT_DISPLAY) {
                        return d.getDisplayId();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return Display.DEFAULT_DISPLAY;
    }

    private void rescuePassenger() {
        final int d = rescueDisplay();
        status.setText("正在恢复副屏桌面并恢复侧栏（display " + d + "）…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String err = NavService.rescue(MainActivity.this, d);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (err == null) {
                            status.setText("副屏桌面已拉回来（display " + d + "），"
                                    + "那块屏现在应该回到 copilotshowapp 了。");
                        } else if (NavService.NOOP.equals(err)) {
                            status.setText("display " + d + " 本来就停在桌面上了。");
                        } else if (err.startsWith("桌面已拉回")) {
                            status.setText(err);
                        } else {
                            status.setText("没拉动：\n" + err
                                    + "\n可以把上面几条命令在电脑上手动跑一遍对照。");
                        }
                    }
                });
            }
        }, "rescue-adb").start();
    }

    // ---------------- 杀副屏当前应用（工控分屏同款） ----------------

    /** 第一页「3. 副屏桌面」里的「杀死副屏APP」：先用工控分屏的办法查任务栈顶层包名，再 force-stop。 */
    private void killPassengerFlow() {
        final int d = rescueDisplay();
        if (killState != null) {
            killState.setText("正在查 display " + d + " 当前应用…");
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final NavService.KillTarget t = NavService.killProbe(MainActivity.this, d);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (t.err != null) {
                            if (killState != null) {
                                killState.setText(t.err);
                            }
                        } else if (t.system) {
                            confirmKillSystem(t.pkg, d);
                        } else {
                            killExecute(t.pkg, d);
                        }
                    }
                });
            }
        }, "kill-probe").start();
    }

    private void confirmKillSystem(final String pkg, final int d) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 26), Ui.dp(this, 24), Ui.dp(this, 26), Ui.dp(this, 22));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 18));
        bg.setColor(0xFF161C24);
        bg.setStroke(Ui.dp(this, 1), 0xFF2B3644);
        box.setBackground(bg);

        TextView title = Ui.text(this, "此应用为系统组件", 21, Ui.FG);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(title);

        TextView msg = Ui.text(this, pkg + " 是系统组件，杀掉它可能会出现问题。\n\n仍然继续就杀了。", 17, Ui.FG);
        msg.setLineSpacing(Ui.dp(this, 5), 1f);
        msg.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 20));
        box.addView(msg);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.END);

        TextView cancel = Ui.text(this, "取消", 16, Ui.FG);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(Ui.dp(this, 22), Ui.dp(this, 12), Ui.dp(this, 22), Ui.dp(this, 12));
        GradientDrawable cg = new GradientDrawable();
        cg.setCornerRadius(Ui.dp(this, 12));
        cg.setColor(0xFF1B222C);
        cancel.setBackground(cg);
        cancel.setClickable(true);
        cancel.setFocusable(true);
        btns.addView(cancel);

        TextView ok = Ui.text(this, "仍然杀掉", 16, Ui.ON_ACCENT);
        ok.setGravity(Gravity.CENTER);
        ok.setTypeface(Typeface.DEFAULT_BOLD);
        ok.setPadding(Ui.dp(this, 22), Ui.dp(this, 12), Ui.dp(this, 22), Ui.dp(this, 12));
        GradientDrawable og = new GradientDrawable();
        og.setCornerRadius(Ui.dp(this, 12));
        og.setColor(Ui.ACCENT);
        ok.setBackground(og);
        ok.setClickable(true);
        ok.setFocusable(true);
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        okLp.leftMargin = Ui.dp(this, 12);
        btns.addView(ok, okLp);
        box.addView(btns);

        final AlertDialog dlg = new AlertDialog.Builder(this).setView(box).create();
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                if (killState != null) {
                    killState.setText("已取消。");
                }
            }
        });
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                killExecute(pkg, d);
            }
        });
        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0x00000000));
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.86f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void killExecute(final String pkg, final int d) {
        if (killState != null) {
            killState.setText("正在杀 " + pkg + " …");
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String err = NavService.killPassenger(MainActivity.this, d, pkg);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (killState == null) {
                            return;
                        }
                        if (err == null) {
                            killState.setText("已杀掉 " + pkg + "（display " + d + "）。");
                        } else {
                            killState.setText("没杀掉 " + pkg + "：\n" + err);
                        }
                    }
                });
            }
        }, "kill-adb").start();
    }

    /** 面板打开时的默认大小：小窗（半屏）/ 全屏。只是点开那一刻的初始状态，面板里还能切换。 */
    private View panelOpenModeRow() {
        final boolean full = Prefs.panelDefaultFull(this);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 8), 0, 0);
        row.addView(Ui.text(this, "打开方式", 11, Ui.DIM), new LinearLayout.LayoutParams(
                Ui.dp(this, 60), ViewGroup.LayoutParams.WRAP_CONTENT));

        String[] names = {"小窗", "全屏"};
        boolean[] values = {false, true};
        for (int k = 0; k < names.length; k++) {
            final boolean v = values[k];
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (k > 0) {
                lp.leftMargin = Ui.dp(this, 8);
            }
            row.addView(Ui.chip(this, names[k], full == v, new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    applyPanelOpenMode(v);
                }
            }), lp);
        }

        TextView st = Ui.text(this, full ? "点开就是全屏" : "点开默认半屏小窗", 11, Ui.DIM);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.leftMargin = Ui.dp(this, 10);
        row.addView(st, stlp);
        return row;
    }

    private void applyPanelOpenMode(boolean full) {
        Prefs.setPanelDefaultFull(this, full);
        sPendingStatus = full
                ? "面板打开方式：全屏。重新点开悬浮球面板时铺满那块屏，面板里还能点图标切回小窗。"
                : "面板打开方式：小窗。重新点开悬浮球面板时是半屏，面板里还能点图标全屏。";
        recreate();
    }

    /**
     * 「方向盘控制」三档：关闭 / 全部接管 / 仅副屏。
     * 全部接管 = 方控键按媒体键转发，主屏副屏谁在放控谁；
     * 仅副屏 = 副屏当前应用就是音频焦点持有者时才转发，副屏没放不抢主屏。
     */
    private View steerRow() {
        final int mode = Prefs.steerMode(this);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 6), 0, 0);

        String[] names = {"关闭", "全部接管", "仅副屏"};
        int[] values = {Prefs.STEER_OFF, Prefs.STEER_ALL, Prefs.STEER_PASSENGER};
        for (int k = 0; k < names.length; k++) {
            final int v = values[k];
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (k > 0) {
                lp.leftMargin = Ui.dp(this, 8);
            }
            row.addView(Ui.chip(this, names[k], mode == v, new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    Prefs.setSteerMode(MainActivity.this, v);
                    pushBallLook();   // 服务收到 REFRESH 会重新注册 / 注销方控接收器
                    sPendingStatus = steerHint(v);
                    recreate();
                }
            }), lp);
        }
        return row;
    }

    private static String steerHint(int mode) {
        if (mode == Prefs.STEER_ALL) {
            return "方向盘控制：全部接管。上一首 / 下一首 / 播放暂停会转成媒体键，"
                    + "主屏副屏谁在放歌控谁。注意：跑跑桌面等第三方桌面若也接管方控会一起切歌，"
                    + "建议关掉桌面里音乐应用自带的方向盘控制。";
        }
        if (mode == Prefs.STEER_PASSENGER) {
            return "方向盘控制：仅副屏。只有副屏当前应用正在放歌时才响应方控，"
                    + "副屏没放歌时方向盘控制仍归主屏。同样建议关掉其他应用自带的方控，避免一起切歌。";
        }
        return "方向盘控制：关闭。方控交给车机原来的接管方处理。";
    }

    private void applyPanelTint(int tint) {
        Prefs.setPanelTint(this, tint);
        if (FloatBallService.isRunning()) {
            try {
                Intent i = new Intent(this, FloatBallService.class);
                i.setAction(FloatBallService.ACTION_REFRESH);
                startService(i);
            } catch (Throwable ignored) {
            }
        }
        String name = tint == Prefs.TINT_WHITE ? "白玻璃"
                : (tint == Prefs.TINT_AUTO ? "自动（跟系统深浅色）" : "黑玻璃");
        sPendingStatus = "玻璃改成" + name + "，还是毛玻璃（身后照样模糊）。";
        recreate();
    }

    private void applyPanelGlass(boolean glass) {
        Prefs.setPanelGlass(this, glass);
        if (FloatBallService.isRunning()) {
            try {
                Intent i = new Intent(this, FloatBallService.class);
                i.setAction(FloatBallService.ACTION_REFRESH);
                startService(i);
            } catch (Throwable ignored) {
            }
        }
        sPendingStatus = "面板背景：" + (glass ? "毛玻璃" : "纯色") + "，再点开悬浮球就是这个样子。";
        recreate();
    }

    /**
     * 系统没开跨窗口模糊时，用本机 adb 打开。
     *
     * <p>`window_blur_enabled` 是 per-user 的 Settings.Global：shell 默认落在 user 0，
     * 而副屏 UI 跑在 user 10，所以三个作用域都写一遍，写完回读确认到底变没变。
     */
    private void adbFixBlur() {
        if (blurBusy) {
            return;
        }
        blurBusy = true;
        final String cmd = "settings put global window_blur_enabled 1; "
                + "settings --user current put global window_blur_enabled 1; "
                + "settings --user 10 put global window_blur_enabled 1";
        status.setText("正在用本机 adb 打开系统模糊…\n" + cmd);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final LocalAdb.Result r = LocalAdb.shell(getApplicationContext(), cmd);
                try {
                    Thread.sleep(500L);
                } catch (InterruptedException ignored) {
                }
                final boolean now = FloatBallService.blurSupported(MainActivity.this);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        blurBusy = false;
                        if (now) {
                            sPendingStatus = "系统模糊已打开。把面板关掉再点开悬浮球，"
                                    + "身后就糊了（已开着的那个窗口要重建才吃到新开关）。";
                            recreate();
                            return;
                        }
                        status.setText("命令发出去了，但设置还是没变。\n"
                                + "adbd 返回：" + (r.ok ? "无报错" : r.output) + "\n"
                                + "这台 ROM 可能压根没用 window_blur_enabled 这个开关，"
                                + "那就只能维持半透明纯色。");
                    }
                });
            }
        }, "blur-adb").start();
    }

    private void pickIcon() {        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            startActivityForResult(i, REQ_PICK_ICON);
            status.setText("选一张图片…会先进圆形取景，拖动 / 缩放决定露出哪块，确认后才生效。");
            return;
        } catch (Throwable ignored) {
            // 有的车机没装 DocumentsUI，退回老接口
        }
        Intent g = new Intent(Intent.ACTION_GET_CONTENT);
        g.setType("image/*");
        try {
            startActivityForResult(g, REQ_PICK_ICON);
            status.setText("选一张图片…会先进圆形取景，拖动 / 缩放决定露出哪块，确认后才生效。");
        } catch (Throwable t) {
            status.setText("这台车机没有可用的选图界面。\n"
                    + "可以先用电脑把图片推进去，再从这里选：\n"
                    + "adb push 图片.png /sdcard/Download/");
        }
    }

    private void useIcon(File f) {
        if (BallIcon.use(this, f)) {
            pushBallLook("已切到这张图标");
        } else {
            status.setText("这张图已经不在了，刷新一下列表。");
        }
    }

    private void deleteIcon(File f) {
        boolean wasCurrent = f.getName().equals(Prefs.ballIcon(this));
        BallIcon.remove(this, f);
        pushBallLook(wasCurrent ? "已删除这张图标，回到内置图标" : "已删除这张图标");
    }

    private void resetIcon() {
        if (!BallIcon.hasCurrent(this)) {
            status.setText("现在用的就是内置图标。");
            return;
        }
        BallIcon.clearCurrent(this);
        pushBallLook("已回到内置图标（历史还留着，随时点回来）");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_ICON) {
            Uri uri = (data == null) ? null : data.getData();
            if (resultCode != RESULT_OK || uri == null) {
                status.setText("没选图片，图标没变。");
                return;
            }
            Intent crop = new Intent(this, IconCropActivity.class);
            crop.putExtra(IconCropActivity.EXTRA_URI, uri);
            try {
                startActivityForResult(crop, REQ_CROP_ICON);
            } catch (Throwable t) {
                status.setText("打开取景界面失败：" + t.getClass().getSimpleName());
            }
            return;
        }
        if (requestCode == REQ_CROP_ICON) {
            if (resultCode == RESULT_OK) {
                pushBallLook("悬浮球图标已换成你选的图片");
            } else {
                status.setText("没保存，图标没变。");
            }
        }
    }

    private View scaleRow(final boolean dock, float cur) {        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 6), 0, 0);
        float[] opts = new float[]{1.5f, 2f, 2.5f, 3f};
        for (final float s : opts) {
            TextView chip = Ui.chip(this, String.format(Locale.US, "%.1f×", s),
                    Math.abs(cur - s) < 0.01f, new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (dock) {
                                applyDockScale(s);
                            } else {
                                applyMainScale(s);
                            }
                        }
                    });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = Ui.dp(this, 10);
            row.addView(chip, clp);
        }
        return row;
    }

    private void applyMainScale(float s) {
        Prefs.setScale(this, s);
        recreate();
    }

    private void applyDockScale(float s) {
        Prefs.setDockScale(this, s);
        restartDock();
    }

    // ---------------- 应用清单：个人应用 / 自定义添加 ----------------

    private View appModeRow() {
        final int mode = Prefs.appMode(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, Ui.dp(this, 6), 0, 0);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(Ui.chip(this, "个人应用", mode == 0, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setAppModeAndRefresh(0);
            }
        }));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(this, 8);
        row.addView(Ui.chip(this, "自定义添加", mode == 1, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 直接进选择器，不再先切模式触发一次重新投放、要再点一次才弹窗。
                // 选中后点「保存」时才切到自定义模式并重新投放一次。
                showAppPicker();
            }
        }), lp);
        col.addView(row);

        TextView note = Ui.text(this, mode == 0
                        ? "坞和悬浮球面板固定显示个人安装的应用（车机预装、系统组件不显示）。"
                        : "坞和悬浮球面板只显示勾选的应用（含系统区）。点「自定义添加」进选择器。",
                11, Ui.DIM);
        note.setPadding(0, Ui.dp(this, 6), 0, 0);
        col.addView(note);

        if (mode == 1) {
            TextView pick = Ui.button(this, "选择应用（当前 " + Prefs.customApps(this).size() + " 个）",
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            showAppPicker();
                        }
                    });
            pick.setPadding(0, Ui.dp(this, 4), 0, 0);
            col.addView(pick);
        }
        return col;
    }

    private void setAppModeAndRefresh(int mode) {
        Prefs.setAppMode(this, mode);
        notifyDockReload();
        // 只重建主界面刷选中态，不重新投屏：副屏上正在用的应用不被打断
        recreate();
    }

    /**
     * 应用清单 / 显示模式变了：通知副屏的坞和服务里的面板就地重载，不关掉重投。
     * 关掉重投会重新走一次投放流程（副屏闪一下 / 抢掉正在用的应用），选个应用不需要这样。
     */
    private void notifyDockReload() {
        try {
            sendBroadcast(new Intent(DockActivity.ACTION_RELOAD).setPackage(getPackageName()));
        } catch (Throwable ignored) {
        }
        try {
            if (FloatBallService.isRunning()) {
                Intent i = new Intent(this, FloatBallService.class);
                i.setAction(FloatBallService.ACTION_REFRESH);
                startService(i);
            }
        } catch (Throwable ignored) {
        }
    }

    private void showAppPicker() {
        toast("正在读取应用列表…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final AppListLoader.Result r = AppListLoader.load(
                        getApplicationContext(), Prefs.FILTER_ALL);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        showAppPickerDialog(r.apps);
                    }
                });
            }
        }, "picker-load").start();
    }

    private void showAppPickerDialog(final List<AppEntry> all) {
        final LinkedHashSet<String> picked = new LinkedHashSet<String>(Prefs.customApps(this));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 16));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 18));
        bg.setColor(0xFF161C24);
        bg.setStroke(Ui.dp(this, 1), 0xFF2B3644);
        box.setBackground(bg);

        TextView title = Ui.text(this, "选择加入坞的应用", 19, Ui.FG);
        box.addView(title);
        final TextView count = Ui.text(this, "已选 " + picked.size() + " 个", 12, Ui.DIM);
        count.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 10));
        box.addView(count);

        final EditText search = new EditText(this);
        search.setHint("搜索应用名或包名");
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setTextColor(Ui.FG);
        search.setHintTextColor(Ui.DIM);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setCornerRadius(Ui.dp(this, 10));
        sbg.setColor(0xFF1B222C);
        search.setBackground(sbg);
        search.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        box.addView(search);

        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(listBox);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 400));
        slp.topMargin = Ui.dp(this, 10);
        box.addView(scroll, slp);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.END);
        btns.setPadding(0, Ui.dp(this, 12), 0, 0);

        TextView cancel = Ui.text(this, "取消", 16, Ui.FG);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(Ui.dp(this, 22), Ui.dp(this, 12), Ui.dp(this, 22), Ui.dp(this, 12));
        GradientDrawable cg = new GradientDrawable();
        cg.setCornerRadius(Ui.dp(this, 12));
        cg.setColor(0xFF1B222C);
        cancel.setBackground(cg);
        cancel.setClickable(true);
        btns.addView(cancel);

        TextView save = Ui.text(this, "保存", 16, Ui.ON_ACCENT);
        save.setGravity(Gravity.CENTER);
        save.setTypeface(Typeface.DEFAULT_BOLD);
        save.setPadding(Ui.dp(this, 22), Ui.dp(this, 12), Ui.dp(this, 22), Ui.dp(this, 12));
        GradientDrawable sg = new GradientDrawable();
        sg.setCornerRadius(Ui.dp(this, 12));
        sg.setColor(Ui.ACCENT);
        save.setBackground(sg);
        save.setClickable(true);
        LinearLayout.LayoutParams savlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        savlp.leftMargin = Ui.dp(this, 12);
        btns.addView(save, savlp);
        box.addView(btns);

        final AlertDialog dlg = new AlertDialog.Builder(this).setView(box).create();
        // Java 里匿名 Runnable 内递归调用自身：用一个长度 1 的数组持有引用
        final Runnable[] renderRef = new Runnable[1];
        renderRef[0] = new Runnable() {
            @Override
            public void run() {
                listBox.removeAllViews();
                String q = search.getText().toString().trim().toLowerCase(Locale.US);
                int shown = 0;
                // 勾选过的排最上面（按保存顺序），没勾的按名称排序排在下面；搜索过滤后同样保持勾选优先
                java.util.LinkedHashMap<String, AppEntry> byPkg =
                        new java.util.LinkedHashMap<String, AppEntry>();
                for (AppEntry e : all) {
                    byPkg.put(e.pkg, e);
                }
                java.util.List<AppEntry> ordered = new ArrayList<AppEntry>();
                for (String pkg : picked) {
                    AppEntry e = byPkg.get(pkg);
                    if (e != null) {
                        ordered.add(e);
                    }
                }
                for (AppEntry e : all) {
                    if (!picked.contains(e.pkg)) {
                        ordered.add(e);
                    }
                }
                for (final AppEntry e : ordered) {
                    String label = e.label == null ? "" : e.label.toLowerCase(Locale.US);
                    String pkg = e.pkg == null ? "" : e.pkg.toLowerCase(Locale.US);
                    if (q.length() > 0 && !label.contains(q) && !pkg.contains(q)) {
                        continue;
                    }
                    shown++;
                    final boolean on = picked.contains(e.pkg);
                    LinearLayout row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(Ui.dp(MainActivity.this, 8), Ui.dp(MainActivity.this, 6), 0,
                            Ui.dp(MainActivity.this, 6));
                    row.setClickable(true);
                    row.setBackground(Ui.ripple(MainActivity.this));

                    TextView mark = Ui.text(MainActivity.this, on ? "✓" : "＋", 16,
                            on ? Ui.ACCENT : Ui.DIM);
                    mark.setGravity(Gravity.CENTER);
                    mark.setMinWidth(Ui.dp(MainActivity.this, 26));
                    row.addView(mark);

                    if (e.icon != null) {
                        ImageView iv = new ImageView(MainActivity.this);
                        iv.setImageDrawable(e.icon);
                        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                                Ui.dp(MainActivity.this, 34), Ui.dp(MainActivity.this, 34));
                        ilp.leftMargin = Ui.dp(MainActivity.this, 6);
                        iv.setLayoutParams(ilp);
                        row.addView(iv);
                    }

                    LinearLayout texts = new LinearLayout(MainActivity.this);
                    texts.setOrientation(LinearLayout.VERTICAL);
                    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    tlp.leftMargin = Ui.dp(MainActivity.this, 10);
                    texts.setLayoutParams(tlp);
                    texts.addView(Ui.text(MainActivity.this, e.label, 15, Ui.FG));
                    String sub = e.pkg + (e.fromSystem ? "  ·  " + AppListLoader.kindText(e.sourceDir) : "");
                    texts.addView(Ui.text(MainActivity.this, sub, 10, Ui.DIM));
                    row.addView(texts);

                    row.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (picked.contains(e.pkg)) {
                                picked.remove(e.pkg);
                            } else {
                                picked.add(e.pkg);
                            }
                            count.setText("已选 " + picked.size() + " 个");
                            renderRef[0].run();
                        }
                    });
                    listBox.addView(row);
                }
                if (shown == 0) {
                    listBox.addView(Ui.text(MainActivity.this, "没匹配的应用", 13, Ui.DIM));
                }
            }
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                renderRef[0].run();
            }
        });
        renderRef[0].run();

        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                List<String> ordered = new ArrayList<String>();
                for (String old : Prefs.customApps(MainActivity.this)) {
                    if (picked.contains(old)) {
                        ordered.add(old);
                    }
                }
                for (AppEntry e : all) {
                    if (picked.contains(e.pkg) && !ordered.contains(e.pkg)) {
                        ordered.add(e.pkg);
                    }
                }
                Prefs.setCustomApps(MainActivity.this, ordered);
                if (Prefs.appMode(MainActivity.this) != 1) {
                    Prefs.setAppMode(MainActivity.this, 1);
                }
                notifyDockReload();
                // 原先是 restartDock()：会关掉坞再自动投放一次，表现为「点确定又投屏了一次」。
                // 现在只重建主界面刷一下选择状态，副屏上的坞 / 面板就地换清单，不再重投。
                recreate();
            }
        });
        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0x00000000));
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.92f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    // ---------------- 投屏应用：单独把一个应用投到副屏 ----------------

    /**
     * 「投屏应用」：读「应用清单」里自定义勾选的应用，弹图标网格，点哪个就把哪个单独投到目标屏。
     * 不投整面坞 —— 副屏上只出现那一个应用。
     */
    private void showCastAppDialog() {
        toast("正在读取应用清单…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<AppEntry> apps = AppListLoader.loadCustom(
                        getApplicationContext(), Prefs.customApps(getApplicationContext())).apps;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (apps.isEmpty()) {
                            status.setText("「应用清单」里还没有自定义应用。\n"
                                    + "先到上面「6. 应用清单」点「自定义添加」勾选几个应用，再来投屏应用。");
                            return;
                        }
                        showCastAppDialog(apps);
                    }
                });
            }
        }, "cast-load").start();
    }

    private void showCastAppDialog(final List<AppEntry> apps) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 16));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 18));
        bg.setColor(0xFF161C24);
        bg.setStroke(Ui.dp(this, 1), 0xFF2B3644);
        box.setBackground(bg);

        TextView title = Ui.text(this, "投屏应用", 19, Ui.FG);
        box.addView(title);
        TextView sub = Ui.text(this, "点一个图标就单独投到副屏（display "
                + (selected >= 0 ? selected : rescueDisplay()) + "）", 12, Ui.DIM);
        sub.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 10));
        box.addView(sub);

        final EditText search = new EditText(this);
        search.setHint("搜索应用名或包名");
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setTextColor(Ui.FG);
        search.setHintTextColor(Ui.DIM);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setCornerRadius(Ui.dp(this, 10));
        sbg.setColor(0xFF1B222C);
        search.setBackground(sbg);
        search.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        box.addView(search);

        final GridLayout gridBox = new GridLayout(this);
        gridBox.setColumnCount(4);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(gridBox);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 380));
        slp.topMargin = Ui.dp(this, 10);
        box.addView(scroll, slp);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.END);
        btns.setPadding(0, Ui.dp(this, 12), 0, 0);
        TextView close = Ui.text(this, "关闭", 16, Ui.FG);
        close.setGravity(Gravity.CENTER);
        close.setPadding(Ui.dp(this, 22), Ui.dp(this, 12), Ui.dp(this, 22), Ui.dp(this, 12));
        GradientDrawable cg = new GradientDrawable();
        cg.setCornerRadius(Ui.dp(this, 12));
        cg.setColor(0xFF1B222C);
        close.setBackground(cg);
        close.setClickable(true);
        btns.addView(close);
        box.addView(btns);

        final AlertDialog dlg = new AlertDialog.Builder(this).setView(box).create();
        final Runnable[] renderRef = new Runnable[1];
        renderRef[0] = new Runnable() {
            @Override
            public void run() {
                gridBox.removeAllViews();
                String q = search.getText().toString().trim().toLowerCase(Locale.US);
                for (final AppEntry e : apps) {
                    String label = e.label == null ? "" : e.label.toLowerCase(Locale.US);
                    String pkg = e.pkg == null ? "" : e.pkg.toLowerCase(Locale.US);
                    if (q.length() > 0 && !label.contains(q) && !pkg.contains(q)) {
                        continue;
                    }
                    LinearLayout cell = new LinearLayout(MainActivity.this);
                    cell.setOrientation(LinearLayout.VERTICAL);
                    cell.setGravity(Gravity.CENTER);
                    cell.setClickable(true);
                    cell.setBackground(Ui.ripple(MainActivity.this));
                    if (e.icon != null) {
                        ImageView iv = new ImageView(MainActivity.this);
                        iv.setImageDrawable(e.icon);
                        cell.addView(iv, new LinearLayout.LayoutParams(
                                Ui.dp(MainActivity.this, 52), Ui.dp(MainActivity.this, 52)));
                    }
                    TextView tv = Ui.text(MainActivity.this, e.label, 12, Ui.FG);
                    tv.setGravity(Gravity.CENTER);
                    tv.setMaxLines(1);
                    tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                            Ui.dp(MainActivity.this, 120), ViewGroup.LayoutParams.WRAP_CONTENT);
                    tlp.topMargin = Ui.dp(MainActivity.this, 4);
                    cell.addView(tv, tlp);
                    cell.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            dlg.dismiss();
                            castApp(e);
                        }
                    });
                    GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
                    glp.width = 0;
                    glp.height = Ui.dp(MainActivity.this, 108);
                    glp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
                    cell.setLayoutParams(glp);
                    gridBox.addView(cell);
                }
            }
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s2, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s2, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s2) {
                renderRef[0].run();
            }
        });
        renderRef[0].run();
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0x00000000));
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.86f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    /** 把单个应用启动到目标屏（坞里点图标同一套启动逻辑）。 */
    private void castApp(AppEntry e) {
        int d = selected >= 0 ? selected : rescueDisplay();
        if (Displays.byId(this, d) == null) {
            d = rescueDisplay();
        }
        Prefs.setTargetDisplay(this, d);
        String err = DockLaunch.launch(this, d, e);
        if (err == null) {
            status.setText("已把「" + e.label + "」投到 display " + d + "。");
        } else {
            status.setText("投屏失败：" + err + "\n可以试 adb：" + DockLaunch.shellHint(d, e));
        }
    }

    /** 关掉当前坞，重建界面（刷新选中态），再自动重新投放一次。 */
    private void restartDock() {
        try {
            sendBroadcast(new Intent(DockActivity.ACTION_CLOSE).setPackage(getPackageName()));
        } catch (Throwable ignored) {
        }
        sRelaunchDock = true;
        recreate();
    }

    private void loadAppsInto(final DockView dv) {
        final float dockScale = Prefs.dockScale(this);
        final float mainScale = Prefs.scale(this);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final AppListLoader.Result r = AppListLoader.loadForDock(
                        getApplicationContext());
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        // 格子尺寸走副屏的缩放，别被主界面的系数带偏
                        Ui.setScale(dockScale);
                        try {
                            dv.setApps(r.apps);
                            StringBuilder f = new StringBuilder();
                            f.append(r.apps.size()).append(" 个应用");
                            if (r.shownSystem > 0) {
                                f.append("（").append(r.shownSystem).append(" 个车机自带）");
                            }
                            if (r.hidden > 0) {
                                f.append("  ·  已隐藏 ").append(r.hidden).append(" 个");
                            }
                            dv.setFooter(f.toString());
                        } finally {
                            Ui.setScale(mainScale);
                        }
                    }
                });
            }
        }, "dock-load-p").start();
    }

    // ---------------- 一键获取悬浮球所需权限 ----------------

    /**
     * 第一页「获取USB调试权限」：按顺序一次把悬浮球 / 副屏歌词需要的五项权限都办好：
     * 1) USB 永久授权（公钥写进 adb_keys，重启免弹窗）；
     * 2) 悬浮窗（appops 给本应用开 SYSTEM_ALERT_WINDOW）；
     * 3) 无障碍（adb 打开 NavService，面板的「← / ⌂」才能用）；
     * 4) 电池优化白名单（部分车机 ROM 会冻结 / 杀掉后台）。
     * 全程在本机 adb 通道上跑，首次会弹「允许 USB 调试吗」，点允许即可。
     */
    private void acquireUsbPermission() {
        status.setText("正在获取所需权限（USB 调试 / 悬浮窗 / 无障碍 / 通知使用权）…\n"
                + "首次可能弹出「允许 USB 调试吗」，请点允许。");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Context ctx = getApplicationContext();
                // 先真跑一条命令，确认 adb 通道已授权（弹窗点了允许就算通）。
                // 不能拿「有没有写进 adb_keys」当通道是否可用的判据：有的 ROM 不让 shell 写
                // /data/misc/adb/adb_keys，persistNow 会一直返回 false，但通道其实好好的，
                // 之前就因此把后面的悬浮窗 / 无障碍全跳过了，再点按钮也没用。
                LocalAdb.Result probe = LocalAdb.shell(ctx, "echo __c11dock_probe__");
                final boolean channel = probe.ok;
                final boolean persisted = channel && LocalAdb.persistNow(ctx);
                final String ovErr = channel ? grantOverlay(ctx) : "adb 通道不通，跳过";
                final String a11yErr = channel ? grantA11y(ctx) : "adb 通道不通，跳过";
                final String ntfErr = channel ? grantNotification(ctx) : "adb 通道不通，跳过";
                // 电池优化白名单：有的车机 ROM 开着 Doze / 省电策略，会把悬浮球冻掉或杀掉。
                // shell 一条命令加白（不需要弹窗），加完用 PowerManager 回读确认。
                boolean batOk = false;
                if (channel) {
                    LocalAdb.shell(ctx, "cmd deviceidle whitelist +" + ctx.getPackageName());
                    try {
                        android.os.PowerManager pm =
                                (android.os.PowerManager) getSystemService(POWER_SERVICE);
                        batOk = pm != null
                                && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
                    } catch (Throwable ignored) {
                    }
                }
                final boolean batOkF = batOk;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        refreshPermState();
                        paintLyricState();
                        StringBuilder sb = new StringBuilder("获取USB调试权限结果：\n");
                        if (persisted) {
                            sb.append("· USB 调试：已永久授权（公钥在 adb_keys，重启免弹窗）");
                        } else if (channel) {
                            sb.append("· USB 调试：已授权本次连接（弹窗已允许；本机 ROM 不让写 adb_keys，重启车机后再点一次允许即可）");
                        } else {
                            sb.append("· USB 调试：未完成（弹窗没点允许，或这台车机的无线调试没开）");
                        }
                        sb.append("\n· 悬浮窗：").append(ovErr == null ? "已授权" : "未完成（" + ovErr + "）");
                        sb.append("\n· 无障碍：").append(a11yErr == null ? "已开启" : "未完成（" + a11yErr + "）");
                        sb.append("\n· 通知使用权：").append(ntfErr == null
                                ? "已开启（副屏歌词可读正在播放的音乐）"
                                : "未完成（" + ntfErr + "；副屏歌词会读不到歌）");
                        sb.append("\n· 电池优化：").append(batOkF
                                ? "已加白名单（后台不会被省电策略冻结）"
                                : "未加白（adb 通道不通时跳过；多数车机 Doze 默认关闭，影响不大）");
                        if (channel && ovErr == null && a11yErr == null) {
                            sb.append("\n\n权限都好了，回上面「1. 悬浮球」点「开启」就能用。");
                        }
                        status.setText(sb.toString());
                    }
                });
            }
        }, "float-perms").start();
    }

    /** 后台线程：给本应用开悬浮窗（appops SYSTEM_ALERT_WINDOW）；成功返回 null，失败返回原因。 */
    private String grantOverlay(Context ctx) {
        final String pkg = ctx.getPackageName();
        String[] users = {"", "--user 10", "--user 0"};
        String lastCmd = "";
        for (String u : users) {
            String cmd = "appops set " + (u.length() == 0 ? "" : u + " ")
                    + pkg + " SYSTEM_ALERT_WINDOW allow";
            LocalAdb.Result r = LocalAdb.shell(ctx, cmd);
            lastCmd = cmd;
            if (!r.ok) {
                return "adb 通道不通";
            }
            try {
                Thread.sleep(400L);
            } catch (InterruptedException ignored) {
            }
            boolean granted = false;
            try {
                granted = Settings.canDrawOverlays(ctx);
            } catch (Throwable ignored) {
            }
            if (granted) {
                return null;
            }
        }
        return "命令发出去了仍是未授权（最后一条：" + lastCmd + "）";
    }

    /** 后台线程：用本机 adb 开无障碍（把 NavService 写进 enabled_accessibility_services）；成功返回 null。 */
    private String grantA11y(Context ctx) {
        final String comp = new ComponentName(ctx, NavService.class).flattenToString();
        if (NavService.enabled(ctx)) {
            return null;
        }
        LocalAdb.Result r1 = LocalAdb.shell(ctx,
                "settings get secure enabled_accessibility_services");
        String cur = r1.ok ? r1.output.trim() : "";
        if ("null".equalsIgnoreCase(cur)) {
            cur = "";
        }
        String list = cur.contains(comp) ? cur
                : (cur.length() == 0 ? comp : comp + ":" + cur);
        String[] users = {"", "--user 10", "--user 0"};
        String lastOut = "";
        for (String u : users) {
            String pre = u.length() == 0 ? "" : u + " ";
            String cmd = "settings " + pre + "put secure enabled_accessibility_services \""
                    + list + "\"; settings " + pre + "put secure accessibility_enabled 1";
            LocalAdb.Result r = LocalAdb.shell(ctx, cmd);
            lastOut = r.output;
            if (!r.ok) {
                return "adb 通道不通" + (lastOut.length() > 0 ? "：" + lastOut : "");
            }
            try {
                Thread.sleep(900L);
            } catch (InterruptedException ignored) {
            }
            if (NavService.enabled(ctx)) {
                return null;
            }
        }
        return "设置写进去了但服务还没连上";
    }

    /** 后台线程：用本机 adb 开通知使用权（副屏歌词读系统正在播放的音乐要用）；成功返回 null。 */
    private String grantNotification(Context ctx) {
        if (LyricService.hasNotificationAccess(ctx)) {
            return null;
        }
        final String comp = ctx.getPackageName() + "/" + LyricListener.class.getName();
        LocalAdb.shell(ctx, "cmd notification allow_listener " + comp);
        try {
            Thread.sleep(500L);
        } catch (InterruptedException ignored) {
        }
        if (LyricService.hasNotificationAccess(ctx)) {
            return null;
        }
        // 老 ROM 没有 cmd notification：直接把组件写进 secure 设置
        LocalAdb.Result r1 = LocalAdb.shell(ctx, "settings get secure enabled_notification_listeners");
        String cur = r1.ok ? r1.output.trim() : "";
        if ("null".equalsIgnoreCase(cur)) {
            cur = "";
        }
        if (!cur.contains(comp)) {
            String list = cur.length() == 0 ? comp : cur + ":" + comp;
            String[] users = {"", "--user 10", "--user 0"};
            for (int i = 0; i < users.length; i++) {
                String pre = users[i].length() == 0 ? "" : users[i] + " ";
                LocalAdb.shell(ctx, "settings " + pre + "put secure enabled_notification_listeners '"
                        + list + "'");
            }
            try {
                Thread.sleep(500L);
            } catch (InterruptedException ignored) {
            }
        }
        return LyricService.hasNotificationAccess(ctx) ? null : "命令发出去了仍未生效";
    }

    private void toast(String s) {
        try {
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }
}
