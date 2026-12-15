package com.c11.dock;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ActivityOptions;
import android.app.AppOpsManager;
import android.app.Presentation;
import android.content.Context;
import android.content.ComponentName;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.content.res.ColorStateList;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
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
    private TextView overlayState;
    private TextView barState;
    private TextView floatState;
    private TextView navState;
    private TextView iconState;
    /** 选图 → 圆形取景两步的请求码。 */
    private static final int REQ_PICK_ICON = 4101;
    private static final int REQ_CROP_ICON = 4102;
    private boolean barBusy = false;
    private boolean blurBusy = false;
    private int selected = -1;

    /** 左侧三个按钮对应三栏，点哪个只显示哪一栏。 */
    private static final int TAB_DOCK = 0;
    private static final int TAB_BALL = 1;
    private static final int TAB_DONATE = 2;
    private static final String[] TAB_LABELS = {"应用坞投屏设置", "悬浮球设置", "赞赏作者"};
    private int tabIndex = TAB_DOCK;   // 真正取值在 onCreate 里（字段初始化时 Activity 还没 attach，不能碰 Context）
    private LinearLayout[] pages;
    private TextView[] navButtons;
    private Presentation pres;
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
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDisplays();
        refreshOverlayState();
        refreshBarState();
        refreshFloatState();
        refreshNavState();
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
        dismissPresentation();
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
        TextView sub = Ui.text(this, "选一块屏，把应用坞投上去；坞里点图标就在那块屏打开。", 13, Ui.DIM);
        sub.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        page.addView(sub);
        TextView models = Ui.text(this,
                "经测试，副屏悬浮球在 C16 / C11 / D19 上均可使用；"
                        + "「隐藏侧栏」只在 24 款 C11（8295）上实测过，其余车型未验证。",
                11, Ui.DIM);
        models.setLineSpacing(Ui.dp(this, 3), 1f);
        models.setPadding(0, 0, 0, Ui.dp(this, 8));
        page.addView(models);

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

        pages[TAB_DONATE] = new LinearLayout(this);
        pages[TAB_DONATE].setOrientation(LinearLayout.VERTICAL);
        pages[TAB_DONATE].addView(donateBox(),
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

    /** 赞赏页：只有一张赞赏码，按原比例显示，不做点击放大。 */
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

    /** 第一栏：屏幕选择、投放、缩放、筛选、开机自启、侧栏、返回 / 主页键。 */
    private void buildDockColumn(LinearLayout col) {
        col.addView(Ui.text(this, "1. 目标屏幕", 13, Ui.DIM));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(listBox);
        col.addView(Ui.space(this, 14));

        col.addView(Ui.text(this, "2. 投放", 13, Ui.DIM));
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 64));
        pillLp.topMargin = Ui.dp(this, 12);
        col.addView(Ui.pillButton(this, "投到所选屏", 64, 18, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendDock();
            }
        }), pillLp);
        col.addView(Ui.space(this, 8));

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER);
        row1.addView(Ui.button(this, "备用：Presentation", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPresentation(selected);
            }
        }));
        row1.addView(Ui.button(this, "关闭副屏坞", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeDock();
            }
        }));
        col.addView(row1);
        col.addView(Ui.space(this, 16));

        col.addView(Ui.text(this, "3. 主界面缩放", 13, Ui.DIM));
        col.addView(scaleRow(false, Prefs.scale(this)));
        col.addView(Ui.space(this, 14));

        col.addView(Ui.text(this, "4. 副屏坞缩放", 13, Ui.DIM));
        col.addView(scaleRow(true, Prefs.dockScale(this)));
        col.addView(Ui.space(this, 14));

        col.addView(Ui.text(this, "5. 应用列表筛选", 13, Ui.DIM));
        col.addView(filterRow(Prefs.filterMode(this)));
        TextView filterNote = Ui.text(this,
                "「仅第三方」只列你自己装的；「含自带」再放回分区里的非厂商应用"
                        + "（QQ音乐、哔哩哔哩这种 tencent/bili 包名的，装在哪个分区都会出来）；"
                        + "「全部」连 com.android.* / com.leapmotor.* 这类系统组件一起列出。",
                11, Ui.DIM);
        filterNote.setLineSpacing(Ui.dp(this, 3), 1f);
        filterNote.setPadding(0, Ui.dp(this, 6), 0, 0);
        col.addView(filterNote);
        col.addView(Ui.space(this, 16));

        col.addView(Ui.text(this, "6. 开机自动投放", 13, Ui.DIM));
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        row2.setPadding(0, Ui.dp(this, 4), 0, 0);
        row2.addView(Ui.button(this, "开启 / 关闭", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean v2 = !Prefs.autoStart(MainActivity.this);
                Prefs.setAutoStart(MainActivity.this, v2);
                if (v2 && selected >= 0) {
                    Prefs.setTargetDisplay(MainActivity.this, selected);
                }
                refreshDisplays();
                status.setText(v2
                        ? "开机自动投放：已开启（目标 display "
                        + Prefs.targetDisplay(MainActivity.this) + "）\n"
                        + "需要「显示在其他应用上层」权限，否则系统会拦掉开机拉起。"
                        : "开机自动投放：已关闭");
            }
        }));
        overlayState = Ui.text(this, "", 12, Ui.DIM);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.leftMargin = Ui.dp(this, 12);
        row2.addView(overlayState, olp);
        row2.addView(Ui.button(this, "adb 授权", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                adbAllowOverlay();
            }
        }));
        row2.addView(Ui.button(this, "系统页", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openOverlaySettings();
            }
        }));
        col.addView(row2);
        col.addView(Ui.space(this, 16));

        col.addView(Ui.text(this, "7. 副屏右侧侧栏", 13, Ui.DIM));
        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        row3.setGravity(Gravity.CENTER_VERTICAL);
        row3.setPadding(0, Ui.dp(this, 6), 0, 0);
        row3.addView(Ui.button(this, "隐藏侧栏", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideBarWithPrompt();
            }
        }));
        row3.addView(Ui.button(this, "恢复侧栏", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setBar(false);
            }
        }));
        barState = Ui.text(this, "", 12, Ui.DIM);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = Ui.dp(this, 12);
        row3.addView(barState, blp);
        col.addView(row3);
        col.addView(autoRescueRow());

        TextView barNote = Ui.text(this,
                "点一下就行：App 自己连本机 adb（127.0.0.1:5555）执行 appops，不用 root、不用电脑。"
                        + "第一次车机会弹「允许 USB 调试吗」——勾上「始终允许」点确定，以后就不再问。"
                        + "appops 是系统级持久设置，重启也有效。\n"
                        + "⚠ 这一项只在 24 款 C11（8295）上实测过，其他车型（C16 / D19）没有验证过侧栏隐藏，"
                        + "副屏没有那条栏也不用管它。",
                11, Ui.DIM);
        barNote.setLineSpacing(Ui.dp(this, 3), 1f);
        barNote.setPadding(0, Ui.dp(this, 6), 0, 0);
        col.addView(barNote);
        col.addView(Ui.space(this, 16));

        col.addView(Ui.text(this, "8. 返回 / 主页键", 13, Ui.DIM));
        LinearLayout row5 = new LinearLayout(this);
        row5.setOrientation(LinearLayout.HORIZONTAL);
        row5.setGravity(Gravity.CENTER_VERTICAL);
        row5.setPadding(0, Ui.dp(this, 6), 0, 0);
        row5.addView(Ui.button(this, "adb 开启", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                adbEnableA11y();
            }
        }));
        row5.addView(Ui.button(this, "系统页", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openNavSettings();
            }
        }));
        navState = Ui.text(this, "", 12, Ui.DIM);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.leftMargin = Ui.dp(this, 12);
        row5.addView(navState, nlp);
        col.addView(row5);

        TextView navNote = Ui.text(this,
                "副屏没有系统导航栏，点开一个应用后没法返回。坞和面板顶部那两个「←」「⌂」负责这个。\n"
                        + "「⌂」把副驾屏自己的默认界面（" + NavService.PASSENGER_PKG + "）重新拉起来 —— "
                        + "不能发系统 HOME，无障碍的全局 HOME 只作用在主屏，副屏没有系统桌面，按下去会全黑。\n"
                        + "「←」不走无障碍：全局 BACK 也只作用在主屏，按下去退掉的是主屏那个应用（1.15 之前的毛病）。"
                        + "现在改用本机 adb 把 BACK 注入到副屏（input -d 屏号 keyevent 4），所以「←」只要求 adb 通道通。",
                11, Ui.DIM);
        navNote.setLineSpacing(Ui.dp(this, 3), 1f);
        navNote.setPadding(0, Ui.dp(this, 6), 0, 0);
        col.addView(navNote);
        col.addView(Ui.space(this, 16));

        TextView note = Ui.text(this,
                "说明\n"
                        + "· 坞是普通 Activity，靠 setLaunchDisplayId 投到副屏；点图标把目标应用投到同一块屏，"
                        + "全程 AOSP 公开 API，不需要 root / 系统签名。\n"
                        + "· 关掉坞，副屏会回到底下原来那个界面。\n"
                        + "· 副屏右侧那条侧栏属于 " + BAR_PKG + "（普通 APPLICATION_OVERLAY 窗口），"
                        + "用上面第 7 节的 appops 关掉。"
                        + "万一哪天又冒出来，点一次「隐藏侧栏」即可。\n"
                        + "· adb 通道只用在本机回环，不开端口、不连外网；密钥存在应用私有目录里。",
                11, Ui.DIM);
        note.setLineSpacing(Ui.dp(this, 3), 1f);
        col.addView(note);
    }

    /** 第二栏：悬浮球的开关、大小、透明度、图标、历史、面板玻璃，全归这里。 */
    private void buildBallColumn(LinearLayout col) {

        col.addView(Ui.text(this, "1. 常驻开关", 13, Ui.DIM));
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
        col.addView(Ui.space(this, 12));

        col.addView(Ui.text(this, "2. 外观", 13, Ui.DIM));
        col.addView(ballLookRow("大小", new int[]{96, 128, 160, 200}, Prefs.ballSize(this), true));
        col.addView(ballLookRow("透明", new int[]{100, 85, 70, 50}, Prefs.ballAlpha(this), false));
        col.addView(Ui.space(this, 12));

        col.addView(Ui.text(this, "3. 图标", 13, Ui.DIM));
        col.addView(ballIconRow());
        col.addView(ballHistoryRow());
        col.addView(Ui.space(this, 12));

        col.addView(Ui.text(this, "4. 应用面板", 13, Ui.DIM));
        col.addView(panelBgRow());
        col.addView(panelTintRow());
        col.addView(panelOpacityRow());
        col.addView(Ui.space(this, 12));

        col.addView(Ui.text(this, "5. 副屏桌面", 13, Ui.DIM));
        col.addView(passengerRow());

        TextView floatNote = Ui.text(this,
                "球常驻在副驾屏上，点开就是一块半屏应用面板，不用每次投坞、也不会被目标应用盖住。"
                        + "拖到哪儿就记在哪儿；上面改大小和透明度，点完立刻生效、位置不丢。\n"
                        + "面板顶部的「全屏」会把面板铺满整块副屏，同一个键随即变成「缩小」，点一下回到默认半屏；"
                        + "全屏前后都是同一块毛玻璃窗口，模糊不会掉。\n"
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

    private void refreshOverlayState() {
        boolean ok = false;
        try {
            ok = Settings.canDrawOverlays(this);
        } catch (Throwable ignored) {
        }
        overlayState.setText(ok ? "悬浮窗：已授权" : "悬浮窗：未授权");
        overlayState.setTextColor(ok ? 0xFF4CAF50 : Ui.DIM);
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
                status.setText("先给「显示在其他应用上层」授权（第 6 节的「去授权」），"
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

    private void refreshNavState() {
        if (navState == null) {
            return;
        }
        boolean on = NavService.enabled(this);
        navState.setText(on ? "已开启" : "未开启");
        navState.setTextColor(on ? 0xFF4CAF50 : Ui.DIM);
    }

    private void openNavSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            status.setText("在无障碍列表里找到「副屏坞 · 返回/主页」并开启。\n"
                    + "开完回来，「⌂」就能用了（「←」走的是 adb，不需要这个服务）。");
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Throwable ignored) {
            }
            status.setText("这台车机没有无障碍设置页，已跳到应用详情。\n"
                    + "也可以用 adb 直接开：\n"
                    + "settings put secure enabled_accessibility_services "
                    + getPackageName() + "/.NavService\n"
                    + "settings put secure accessibility_enabled 1");
        }
    }

    /**
     * 点「隐藏侧栏」：副屏桌面平时是侧栏顺带拉起来的，藏了之后重启车机会黑屏。
     * 所以先弹窗问一句要不要同时开「启动自检」，用户选了才动。
     */
    private void hideBarWithPrompt() {
        if (Prefs.autoRescue(this)) {
            setBar(true);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("隐藏侧栏的同时打开「启动自检」？")
                .setMessage("副屏桌面平时是侧栏顺带拉起来的，隐藏侧栏后重启车机副屏会黑屏。\n\n"
                        + "启动自检会在悬浮球启动 2.5 秒后看一眼副屏：空着就自动把桌面拉回来"
                        + "（只拉桌面，不会把侧栏打开）。")
                .setPositiveButton("打开并隐藏", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        Prefs.setAutoRescue(MainActivity.this, true);
                        setBar(true);
                    }
                })
                .setNegativeButton("仅隐藏", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        setBar(true);
                    }
                })
                .setNeutralButton("取消", null)
                .show();
    }

    /** 通过本机 adb 通道改 appops，切掉/恢复副屏那条侧栏。 */
    private void setBar(final boolean hide) {        if (barBusy) {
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
                            status.setText("失败：" + r.output);
                            return;
                        }
                        String detail = r.output.length() == 0 ? "adbd 无报错" : r.output;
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
            status.setText("已投到 display " + selected + "。\n"
                    + "副屏没出现坞 → 换「备用：Presentation」。");
        } catch (Throwable t) {
            status.setText("Activity 模式抛异常：" + t + "\n已自动尝试 Presentation。");
            showPresentation(selected);
        }
    }

    private void closeDock() {
        try {
            sendBroadcast(new Intent(DockActivity.ACTION_CLOSE).setPackage(getPackageName()));
        } catch (Throwable ignored) {
        }
        dismissPresentation();
        status.setText("已发送关闭指令");
    }

    private void showPresentation(int displayId) {
        Display d = Displays.byId(this, displayId);
        if (d == null) {
            status.setText("找不到 display " + displayId);
            return;
        }
        dismissPresentation();
        try {
            pres = new Presentation(this, d);
            final int id = displayId;
            final float dockScale = Prefs.dockScale(this);
            Ui.setScale(dockScale);
            final DockView[] holder = new DockView[1];
            DockView dv = new DockView(pres.getContext(), new DockView.Callback() {
                @Override
                public void onLaunch(AppEntry e) {
                    String err = DockLaunch.launch(MainActivity.this, id, e);
                    if (err != null) {
                        toast("启动失败：" + err);
                    }
                }

                @Override
                public void onRefresh() {
                }

                @Override
                public void onClose() {
                    dismissPresentation();
                }

                @Override
                public void onFilter() {
                    int next = (Prefs.filterMode(MainActivity.this) + 1) % 3;
                    Prefs.setFilterMode(MainActivity.this, next);
                    DockView v = holder[0];
                    if (v != null) {
                        v.setFilterMode(next);
                        loadAppsInto(v);
                    }
                }

                @Override
                public void onBack() {
                    dismissPresentation();
                }

                @Override
                public void onHome() {
                    String err = NavService.home(MainActivity.this, id);
                    if (err != null) {
                        toast(err);
                    }
                }
            });
            holder[0] = dv;
            dv.setFilterMode(Prefs.filterMode(this));
            Ui.setScale(Prefs.scale(this));
            pres.setContentView(dv);
            pres.show();
            try {
                android.view.Window w = pres.getWindow();
                if (w != null) {
                    w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Ui.BG));
                    w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT);
                    w.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN
                            | android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
            } catch (Throwable ignored) {
            }
            loadAppsInto(dv);
            status.setText("已用 Presentation 投到 display " + displayId + "。");
        } catch (Throwable t) {
            status.setText("Presentation 失败：" + t);
        }
    }

    private void dismissPresentation() {
        if (pres != null) {
            try {
                pres.dismiss();
            } catch (Throwable ignored) {
            }
            pres = null;
        }
    }

    /** 悬浮球外观的一行档位：size=true 改直径（px），false 改不透明度（%）。 */
    private View ballLookRow(String label, int[] values, int cur, final boolean size) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 8), 0, 0);
        row.addView(Ui.text(this, label, 11, Ui.DIM), new LinearLayout.LayoutParams(
                Ui.dp(this, 38), ViewGroup.LayoutParams.WRAP_CONTENT));
        for (final int v : values) {
            TextView chip = Ui.chip(this, size ? (v + "px") : (v + "%"), cur == v,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View x) {
                            if (size) {
                                applyBallSize(v);
                            } else {
                                applyBallAlpha(v);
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

    private void applyBallSize(int px) {
        Prefs.setBallSize(this, px);
        pushBallLook("悬浮球大小：" + px + " px");
    }

    private void applyBallAlpha(int pct) {
        Prefs.setBallAlpha(this, pct);
        pushBallLook("悬浮球不透明度：" + pct + "%");
    }

    /** 让正在跑的球就地换外观；重建界面只为刷新档位高亮。 */
    private void pushBallLook(String what) {
        boolean running = FloatBallService.isRunning();
        if (running) {
            try {
                Intent i = new Intent(this, FloatBallService.class);
                i.setAction(FloatBallService.ACTION_REFRESH);
                startService(i);
            } catch (Throwable ignored) {
            }
        }
        sPendingStatus = what + (running ? "，已生效。" : "（悬浮球没开，下次开启时生效）");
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
     * 「拯救副屏桌面」：副屏被投黑、`⌂` 也拉不回来时的最后一根稻草。
     * 走的就是 adb `am start --display`，和 `⌂` 同一条路径，只是给了个随时能点的入口。
     */
    private View passengerRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 8), 0, 0);
        row.addView(Ui.button(this, "拯救副屏桌面", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                rescuePassenger();
            }
        }));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.leftMargin = Ui.dp(this, 8);
        row.addView(Ui.button(this, "恢复侧边栏", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restoreNavBarNow();
            }
        }), lp2);
        TextView st = Ui.text(this, "副屏黑了、⌂拉不回时点它", 11, Ui.DIM);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(this, 10);
        row.addView(st, lp);
        return row;
    }

    /**
     * 「启动自检」开关。开了之后悬浮球服务每次启动 2.5 秒后会读一次副屏，
     * 只在「读得到、但一个窗口都没有」时把桌面拉回来（不碰侧栏权限）；
     * 关着就完全不碰副屏。默认关，但「隐藏侧栏」成功时会自动打开 ——
     * 副屏的桌面平时是侧栏顺带拉起来的，侧栏藏了开机就黑屏。
     */
    private View autoRescueRow() {
        final boolean on = Prefs.autoRescue(this);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 6), 0, 0);
        row.addView(Ui.text(this, "启动自检", 11, Ui.DIM), new LinearLayout.LayoutParams(
                Ui.dp(this, 52), ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(Ui.chip(this, on ? "已开" : "已关", on, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setAutoRescue(MainActivity.this, !Prefs.autoRescue(MainActivity.this));
                sPendingStatus = Prefs.autoRescue(MainActivity.this)
                        ? "已开：悬浮球每次启动会看一眼副屏，空着就自动拉回桌面（走 adb）。"
                        : "已关：启动时不再检查副屏（隐藏侧栏后开机会黑屏，建议保持开启）。";
                recreate();
            }
        }), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView st = Ui.text(this, on ? "空屏时自动拉回桌面" : "不自动检查", 11, Ui.DIM);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(this, 8);
        row.addView(st, lp);
        return row;
    }

    /**
     * 副屏左侧那条侧栏是 copilotshowapp 用 SYSTEM_ALERT_WINDOW 叠的悬浮窗，
     * appops 被 deny 就整条消失。这里把权限放回 allow，让它重新出现。
     */
    private void restoreNavBarNow() {
        status.setText("正在恢复副屏侧边栏…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String err = NavService.restoreNavBar(MainActivity.this);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (err == null) {
                            status.setText("侧边栏权限已放回 allow（"
                                    + NavService.NAVBAR_PKG + " 的 "
                                    + NavService.OP_OVERLAY + "），那条侧栏应该已经回来了。");
                        } else {
                            status.setText("侧边栏没恢复：\n" + err);
                        }
                    }
                });
            }
        }, "restore-navbar").start();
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
        status.setText("正在把副屏桌面拉回来（display " + d + "）…");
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

    private View filterRow(int cur) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 6), 0, 0);
        int[] modes = new int[]{
                Prefs.FILTER_USER_ONLY, Prefs.FILTER_NO_ROM, Prefs.FILTER_ALL};
        for (final int m : modes) {
            TextView chip = Ui.chip(this, DockView.FILTER_LABELS[m], cur == m,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            applyFilter(m);
                        }
                    });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = Ui.dp(this, 10);
            row.addView(chip, clp);
        }
        return row;
    }

    private void applyFilter(int mode) {
        Prefs.setFilterMode(this, mode);
        restartDock();
    }

    private void applyMainScale(float s) {
        Prefs.setScale(this, s);
        recreate();
    }

    private void applyDockScale(float s) {
        Prefs.setDockScale(this, s);
        restartDock();
    }

    /** 关掉当前坞，重建界面（刷新选中态），再自动重新投放一次。 */
    private void restartDock() {
        try {
            sendBroadcast(new Intent(DockActivity.ACTION_CLOSE).setPackage(getPackageName()));
        } catch (Throwable ignored) {
        }
        dismissPresentation();
        sRelaunchDock = true;
        recreate();
    }

    private void loadAppsInto(final DockView dv) {
        final float dockScale = Prefs.dockScale(this);
        final float mainScale = Prefs.scale(this);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final AppListLoader.Result r = AppListLoader.load(
                        getApplicationContext(), Prefs.filterMode(getApplicationContext()));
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

    private void openOverlaySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Throwable ignored) {
            }
        }
    }


    /**
     * 用本机 adb 通道直接给悬浮窗授权：`appops set <包> SYSTEM_ALERT_WINDOW allow`。
     *
     * 车机的「显示在其他应用上层」设置页被 ROM 拦掉（提示「您的车辆不支持此功能」）时走这条 ——
     * 动的还是同一个系统开关，权限仍然记在本应用的 appop 上，不是绕过系统。
     *
     * appops 是按用户存的，而这套 UI 跑在副驾那个 user 上，所以依次试「当前用户 / user 10 / user 0」，
     * 哪一次能让 canDrawOverlays() 变 true 就算成功。
     */
    private void adbAllowOverlay() {
        final String pkg = getPackageName();
        status.setText("正在连本机 adb 给悬浮窗授权…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String[] users = {"", "--user 10", "--user 0"};
                String okCmd = null;
                String lastOut = "";
                String lastCmd = "";
                for (String u : users) {
                    String cmd = "appops set " + (u.length() == 0 ? "" : u + " ")
                            + pkg + " SYSTEM_ALERT_WINDOW allow";
                    LocalAdb.Result r = LocalAdb.shell(getApplicationContext(), cmd);
                    lastCmd = cmd;
                    lastOut = r.output;
                    if (!r.ok) {
                        break;
                    }
                    try {
                        Thread.sleep(500L);
                    } catch (InterruptedException ignored) {
                    }
                    boolean granted = false;
                    try {
                        granted = Settings.canDrawOverlays(MainActivity.this);
                    } catch (Throwable ignored) {
                    }
                    if (granted) {
                        okCmd = cmd;
                        break;
                    }
                }
                final String fOk = okCmd;
                final String fOut = lastOut;
                final String fCmd = lastCmd;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        refreshOverlayState();
                        if (fOk != null) {
                            status.setText("悬浮窗已授权。\n" + fOk
                                    + "\n切到左边「悬浮球设置」点「开启」，副屏上就有球了。"
                                    + adbKeyNote());
                        } else if (fOut != null && fOut.length() > 0 && fOut.contains("Exception")) {
                            status.setText("adb 通道出错：" + fOut);
                        } else {
                            status.setText("命令发出去了，但系统仍判未授权。\n"
                                    + (fOut.length() == 0 ? "adbd 无报错" : fOut) + "\n"
                                    + "试过的最后一条：" + fCmd + "\n"
                                    + "可以在电脑上执行同一条命令再确认一次。");
                        }
                    }
                });
            }
        }, "adb-overlay").start();
    }

    /**
     * 用本机 adb 开无障碍：把本应用的服务塞进该 user 的 enabled_accessibility_services，
     * 再把总开关置 1。设置页被 ROM 拦掉时走这条，效果和在设置里手动打开一样。
     */
    private void adbEnableA11y() {
        status.setText("正在连本机 adb 开启无障碍…");
        final String comp = new ComponentName(this, NavService.class).flattenToString();
        new Thread(new Runnable() {
            @Override
            public void run() {
                LocalAdb.Result r1 = LocalAdb.shell(getApplicationContext(),
                        "settings get secure enabled_accessibility_services");
                String cur = r1.ok ? r1.output.trim() : "";
                if ("null".equalsIgnoreCase(cur)) {
                    cur = "";
                }
                String list = cur.contains(comp) ? cur
                        : (cur.length() == 0 ? comp : comp + ":" + cur);
                String[] users = {"", "--user 10", "--user 0"};
                boolean ok = false;
                String lastOut = "";
                String usedCmd = "";
                for (String u : users) {
                    String pre = u.length() == 0 ? "" : u + " ";
                    String cmd = "settings " + pre + "put secure enabled_accessibility_services \""
                            + list + "\"; settings " + pre + "put secure accessibility_enabled 1";
                    LocalAdb.Result r = LocalAdb.shell(getApplicationContext(), cmd);
                    lastOut = r.output;
                    usedCmd = cmd;
                    if (!r.ok) {
                        break;
                    }
                    try {
                        Thread.sleep(900L);
                    } catch (InterruptedException ignored) {
                    }
                    if (NavService.enabled(MainActivity.this)) {
                        ok = true;
                        break;
                    }
                }
                final boolean fOk = ok;
                final String fOut = lastOut;
                final String fCmd = usedCmd;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        refreshNavState();
                        if (fOk) {
                            status.setText("无障碍已开启（" + comp + "）。\n"
                                    + "「⌂」现在能用了（「←」走的是 adb 通道）。");
                        } else if (fOut.length() > 0) {
                            status.setText("adb 开启无障碍失败：\n" + fOut
                                    + "\n最后一条：" + fCmd);
                        } else {
                            status.setText("设置写进去了，但服务还没连上。\n"
                                    + "等几秒看上面「已开启 / 未开启」；仍不行就重启一次车机，"
                                    + "或用命令行确认：\n"
                                    + "adb shell settings put secure enabled_accessibility_services \""
                                    + comp + "\"");
                        }
                    }
                });
            }
        }, "adb-a11y").start();
    }

    /**
     * 授权弹窗的补充说明：这台车到底有没有把我们的公钥写进 adb_keys。
     * 没写进去的话勾「始终允许」是白勾的 —— 只能在 App 里把连接复用起来，
     * 一个进程生命周期最多弹一次（见 LocalAdb 的注释）。
     */
    private String adbKeyNote() {
        try {
            if (LocalAdb.keyPersisted(getApplicationContext())) {
                return "\n公钥已写进 adb_keys，以后连上来不会再弹授权窗。";
            }
            if (LocalAdb.tryPersistKey(getApplicationContext())) {
                return "\n顺手把公钥写进了 adb_keys —— 以后连上来不会再弹授权窗，"
                        + "「始终允许」勾不勾都无所谓了。";
            }
        } catch (Throwable ignored) {
        }
        return "\n注意：这台车没把公钥存进 adb_keys，勾「始终允许」不管用。"
                + "\nApp 已经把 adb 连接做成一条长期复用的通道，所以一个进程里最多弹一次授权窗"
                + "（杀掉 App 或重启车机后可能再弹一次）。";
    }

    private void toast(String s) {
        try {
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }
}
