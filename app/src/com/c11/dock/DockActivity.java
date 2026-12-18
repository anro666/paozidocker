package com.c11.dock;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Toast;

import java.util.List;

/**
 * 跑在副屏（C11 上是 displayId 3）上的应用坞本体。
 * 整个 Activity 就是被 launchDisplayId 投到副屏的，所以它点图标时
 * 也把目标应用投到同一个 displayId —— 不涉及跨屏权限。
 */
public final class DockActivity extends Activity implements DockView.Callback {

    public static final String ACTION_CLOSE = "com.c11.dock.CLOSE";
    /** 应用清单 / 显示模式改了：就地重载网格，不再关掉重投（避免副屏闪一下、抢掉正在用的应用）。 */
    public static final String ACTION_RELOAD = "com.c11.dock.RELOAD";

    private DockView dock;
    private int displayId = -1;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int loadToken = 0;

    private final BroadcastReceiver closeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (ACTION_RELOAD.equals(action)) {
                if (dock != null) {
                    dock.setFilterMode(Prefs.filterMode(DockActivity.this));
                    dock.setCustomMode(Prefs.appMode(DockActivity.this) == 1);
                }
                reload();
                return;
            }
            finish();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 别让副屏因为播放音乐之类的原因被熄灭/上锁
        try {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Throwable ignored) {
        }

        displayId = currentDisplayId();
        Ui.setScale(Prefs.dockScale(this));
        dock = new DockView(this, this);
        dock.setFilterMode(Prefs.filterMode(this));
        dock.setCustomMode(Prefs.appMode(this) == 1);
        dock.setFooter("display " + displayId + "  ·  正在读取应用列表…");
        setContentView(dock);
        enterImmersive();
        reload();
    }

    private int currentDisplayId() {
        try {
            return getWindowManager().getDefaultDisplay().getDisplayId();
        } catch (Throwable t) {
            return -1;
        }
    }

    private void enterImmersive() {
        // 老写法（API 30 以下才真正有效，高版本上仍保留以防被 ROM 特判）
        try {
            View d = getWindow().getDecorView();
            d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        } catch (Throwable ignored) {
        }
        // 现代写法：Android 12 上真正能压住系统栏（导航栏 / 状态栏）的是这个
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                getWindow().setDecorFitsSystemWindows(false);
            } catch (Throwable ignored) {
            }
            try {
                WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    c.hide(WindowInsets.Type.systemBars());
                    c.setSystemBarsBehavior(
                            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enterImmersive();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        try {
            IntentFilter f = new IntentFilter(ACTION_CLOSE);
            f.addAction(ACTION_RELOAD);
            registerReceiver(closeReceiver, f);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onStop() {
        try {
            unregisterReceiver(closeReceiver);
        } catch (Throwable ignored) {
        }
        super.onStop();
    }

    private void reload() {
        final int token = ++loadToken;
        final Context app = getApplicationContext();
        final int mode = Prefs.filterMode(this);
        final boolean custom = Prefs.appMode(this) == 1;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final AppListLoader.Result r = AppListLoader.loadForDock(app);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token != loadToken || isFinishing()) {
                            return;
                        }
                        dock.setApps(r.apps);
                        dock.setFilterMode(mode);
                        dock.setCustomMode(custom);
                        StringBuilder s = new StringBuilder();
                        s.append("display ").append(displayId).append("  ·  ")
                                .append(r.apps.size()).append(" 个应用");
                        if (r.shownSystem > 0) {
                            s.append("（").append(r.shownSystem).append(" 个车机自带）");
                        }
                        if (r.hidden > 0) {
                            s.append("  ·  已隐藏 ").append(r.hidden).append(" 个");
                        }
                        s.append("  ·  长按拖动图标可排序");
                        dock.setFooter(s.toString());
                    }
                });
            }
        }, "dock-load").start();
    }

    @Override
    public boolean supportsReorder() {
        return true;
    }

    /** 长按拖动改顺序：按新顺序写进 prefs，三处（坞 / 面板 / 主界面）共用，然后就地重载。 */
    @Override
    public void onReorder(int from, int to) {
        List<AppEntry> cur = dock == null ? null : dock.apps();
        if (cur == null || from < 0 || to < 0 || from >= cur.size() || to >= cur.size()) {
            return;
        }
        List<AppEntry> next = new java.util.ArrayList<AppEntry>(cur);
        AppEntry moved = next.remove(from);
        next.add(to, moved);
        List<String> order = new java.util.ArrayList<String>();
        for (AppEntry e : next) {
            order.add(e.pkg);
        }
        Prefs.setAppOrder(this, order);
        reload();
    }

    @Override
    public void onLaunch(AppEntry e) {
        String err = DockLaunch.launch(this, displayId, e);
        if (err != null) {
            toast("启动失败：" + err);
            dock.setFooter("启动失败：" + err + "\n可改用 adb："
                    + DockLaunch.shellHint(displayId, e));
        }
    }

    @Override
    public void onRefresh() {
        dock.setFooter("正在刷新…");
        reload();
    }

    @Override
    public void onClose() {
        finish();
    }

    @Override
    public void onFilter() {
        if (Prefs.appMode(this) == 1) {
            return;
        }
        int next = (Prefs.filterMode(this) + 1) % 3;
        Prefs.setFilterMode(this, next);
        dock.setFilterMode(next);
        dock.setFooter("筛选：" + DockView.FILTER_LABELS[next] + "，正在重新读取…");
        reload();
    }

    @Override
    public void onBack() {
        // 坞自己是 Activity，返回就是退掉它，露出下面那个界面
        finish();
    }

    @Override
    public void onHome() {
        // 副屏 HOME 要过 adb，放后台线程，别卡住界面
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String e = NavService.home(DockActivity.this, displayId);
                if (e == null || NavService.NOOP.equals(e)) {
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        toast(e);
                    }
                });
            }
        }, "nav-home").start();
    }

    private void toast(String s) {
        try {
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }
}
