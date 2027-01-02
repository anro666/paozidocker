package com.c11.dock;

import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.hardware.display.DisplayManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * 副屏常驻悬浮球。
 *
 * 和 DockActivity 的区别：坞是 Activity，跟目标应用抢前台，切走就被盖住、要重新投放；
 * 这颗球是挂在副屏上的 TYPE_APPLICATION_OVERLAY 窗口，一直浮在应用上面，点开就是应用面板。
 *
 * 代价是 overlay 窗口不能抢焦点（抢了就会把下面的应用顶掉），所以面板里不能放输入框、
 * 弹不出输入法 —— 需要打字的时候还是用 DockActivity。
 */
public final class FloatBallService extends Service implements DockView.Callback {

    public static final String ACTION_STOP = "com.c11.dock.FLOAT_STOP";
    /** 主界面改了大小 / 透明度之后，让已经挂着的球就地更新。 */
    public static final String ACTION_REFRESH = "com.c11.dock.FLOAT_REFRESH";
    private static final int NOTIF_ID = 1001;
    private static final String CHANNEL = "float_ball";

    private static volatile boolean running = false;
    /** 正在跑的服务实例：副屏歌词挂窗后直接让它把球提到上层，不用再走 startService。 */
    private static volatile FloatBallService sInstance;

    private final Handler main = new Handler(Looper.getMainLooper());

    private WindowManager wm;
    private Context displayCtx;
    private Display display;
    private int displayId = Display.DEFAULT_DISPLAY;

    private View ball;
    private ImageView ballIcon;
    private WindowManager.LayoutParams ballLp;
    private FrameLayout panel;
    private WindowManager.LayoutParams panelLp;
    private DockView dockView;
    /** 面板建的时候用的毛玻璃设置，改过就要重建窗口（flag 不能事后改）。 */
    private boolean panelGlassOn;
    /** 面板当前是不是白玻璃（染色只换蒙版，模糊不变）。 */
    private boolean panelLight;
    /** 面板是否全屏；全屏只改宽高，窗口 flag 不动，所以毛玻璃一直在。 */
    private boolean panelFull;
    /** 默认（半屏）尺寸，缩小的时候用这两回来。 */
    private int compactW;
    private int compactH;
    private boolean loading;

    static boolean isRunning() {
        return running;
    }

    /** BootReceiver 传给服务的标记：开机路径副屏可能没就绪，要等屏而不是立刻回退。 */
    static final String EXTRA_FROM_BOOT = "from_boot";

    static void start(Context c) {
        try {
            Intent i = new Intent(c, FloatBallService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 开机路径：带 from_boot 标记。 */
    static void startFromBoot(Context c) {
        try {
            Intent i = new Intent(c, FloatBallService.class);
            i.putExtra(EXTRA_FROM_BOOT, true);
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (Throwable ignored) {
        }
    }

    static void stop(Context c) {
        try {
            c.stopService(new Intent(c, FloatBallService.class));
        } catch (Throwable ignored) {
        }
    }

    /**
     * 让正在运行的悬浮球重新叠到最上层。
     *
     * 副屏歌词也是 TYPE_APPLICATION_OVERLAY 全屏窗口，比球后挂时会把球盖住（球看不见、也点不到）。
     * 同类型窗口只能靠「摘掉再挂一遍」刷新叠放顺序，所以由歌词服务在挂完窗口后喊一声。
     * 球没在跑时什么都不做，别把服务拉起来。
     */
    static void raiseToFront(Context c) {
        if (!running) {
            return;
        }
        final FloatBallService s = sInstance;
        if (s == null) {
            return;
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            s.raiseWindows();
        } else {
            s.main.post(new Runnable() {
                @Override
                public void run() {
                    s.raiseWindows();
                }
            });
        }
    }

    // ---------------- 生命周期 ----------------

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        Ui.setScale(Prefs.dockScale(this));
        startForegroundCompat();

        if (!Settings.canDrawOverlays(this)) {
            toast("没有「显示在其他应用上层」权限。回主界面第一页「2. 获取USB调试权限」点一下。");
            stopSelf();
            return;
        }
        // 副屏解析挪到 onStartCommand：开机广播会带 from_boot 标记，
        // 那条路径副屏常常还没就绪，要走「等屏重试」，不能沿用主界面手动开启的行为。
    }

    /** 首次 setup 是否已经完成（球挂上了）。 */
    private boolean setupDone = false;
    /** 开机等屏重试次数（每 2 秒一次，最多 30 次 ≈ 1 分钟）。 */
    private int displayRetries = 0;
    /** 开机路径是否处于「等地图进程」阶段（跟随地图启动开着时）。 */
    private boolean waitMap = false;
    /** 等地图进程的轮询次数（每 2 秒一次，最多 150 次 ≈ 5 分钟）。 */
    private int mapRetries = 0;

    /**
     * 等待任务（开机路径）：跟随地图开着 → 先等地图进程起来（车机开机必拉，
     * 拿它当系统就绪的锚点），地图出现后再进入等屏阶段；
     * 跟随地图关着（或等地图超时）→ 直接等副屏就绪。
     */
    private final Runnable displayRetryTask = new Runnable() {
        @Override
        public void run() {
            if (setupDone) {
                return;
            }
            if (waitMap) {
                // ps 查询走应用内 adb 通道，放后台线程，别卡主线程
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final boolean alive = mapProcessAlive();
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                if (setupDone) {
                                    return;
                                }
                                if (alive) {
                                    waitMap = false;
                                    probeDisplay();
                                } else if (mapRetries < 150) {
                                    mapRetries++;
                                    main.postDelayed(displayRetryTask, 2000L);
                                } else {
                                    // 地图等了 5 分钟还没起：不等了，转普通等屏
                                    waitMap = false;
                                    probeDisplay();
                                }
                            }
                        });
                    }
                }, "wait-map").start();
                return;
            }
            probeDisplay();
        }
    };

    /** 等地图结束（或不需要等）：进入等屏阶段，副屏出现就挂球。 */
    private void probeDisplay() {
        if (!resolveDisplay(false)) {
            scheduleDisplayRetry();
            return;
        }
        if (!buildBall()) {
            stopSelf();
            return;
        }
        finishSetup();
    }

    /** 地图进程在不在（用应用内 adb 通道跑 ps）。通道不可用 / 查询异常都返回 true，立刻进入等屏，别把开机卡死。 */
    private boolean mapProcessAlive() {
        try {
            String pkgs = Prefs.mapPkgs(this).replace(",", "|");
            LocalAdb.Result r = LocalAdb.shell(getApplicationContext(),
                    "ps -A | grep -E '" + pkgs + "'");
            if (!r.ok) {
                return true;
            }
            return r.output != null && r.output.trim().length() > 0;
        } catch (Throwable t) {
            return true;
        }
    }

    private void scheduleDisplayRetry() {
        if (displayRetries >= 30) {
            // 等了约 1 分钟副屏还是没出来：回退主屏把球挂上（和手动开启同一行为），
            // 至少功能是活的；副屏出来后用户点「关闭/开启」就能换过去。
            toast("副屏一直没出现，悬浮球先挂主屏了。副屏出来后回主界面点一次「开启」。");
            if (resolveDisplay(true) && buildBall()) {
                finishSetup();
            } else {
                stopSelf();
            }
            return;
        }
        displayRetries++;
        main.removeCallbacks(displayRetryTask);
        main.postDelayed(displayRetryTask, 2000L);
    }

    /** 球挂好后的公共收尾：救屏计划 + 方控注册。 */
    private void finishSetup() {
        if (setupDone) {
            return;
        }
        setupDone = true;
        running = true;
        // 「隐藏侧栏专用开机自检」开着时：悬浮球起来 1 秒后先恢复一次副屏桌面
        // （同时把侧栏权限放回 allow、补唤醒键），再过 0.5 秒重新把侧栏隐藏。
        // 旧版应用坞不参与开机流程，只在这里救屏 + 隐藏侧栏。
        if (Prefs.autoRescue(this)) {
            main.postDelayed(autoRescueBoot, 1000L);
        }
        // 方控：按当前模式注册接收器（关闭就不注册）
        applySteerMode();
    }

    /** 开机自检第 1 步：恢复副屏桌面（NavService.rescue），完成后 0.5 秒进入第 2 步。 */
    private final Runnable autoRescueBoot = new Runnable() {
        @Override
        public void run() {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final String err = NavService.rescue(getApplicationContext(), displayId);
                    if (err != null && !NavService.NOOP.equals(err)) {
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                toast("隐藏侧栏专用开机自检：恢复副屏桌面失败：" + err);
                            }
                        });
                    }
                    main.postDelayed(hideBarAfterRescue, 500L);
                }
            }, "auto-rescue").start();
        }
    };

    /** 开机自检第 2 步：恢复完桌面 0.5 秒后重新把侧栏隐藏（appops deny）。 */
    private final Runnable hideBarAfterRescue = new Runnable() {
        @Override
        public void run() {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final LocalAdb.Result r = LocalAdb.shell(getApplicationContext(),
                            "appops set " + MainActivity.BAR_PKG + " SYSTEM_ALERT_WINDOW deny");
                    if (!r.ok) {
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                toast("隐藏侧栏专用开机自检：重新隐藏侧栏失败：" + r.output);
                            }
                        });
                    }
                }
            }, "auto-hide-bar").start();
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!setupDone) {
            boolean fromBoot = intent != null && intent.getBooleanExtra(EXTRA_FROM_BOOT, false);
            if (resolveDisplay(fromBoot)) {
                if (buildBall()) {
                    finishSetup();
                } else {
                    stopSelf();
                    return START_NOT_STICKY;
                }
            } else if (fromBoot) {
                // 开机路径：默认先等车机自带导航进程起来再挂球（拿地图当系统就绪的锚点），
                // 然后每 2 秒等副屏就绪，最多约 1 分钟
                waitMap = true;
                scheduleDisplayRetry();
                return START_STICKY;
            } else {
                // 手动开启且解析失败（resolveDisplay 内部已回退过主屏，这条基本到不了）
                stopSelf();
                return START_NOT_STICKY;
            }
        }
        if (intent != null && ACTION_REFRESH.equals(intent.getAction())) {
            applyBallLook();
            // 方控模式可能在主界面里刚切过：跟着重新注册 / 注销
            applySteerMode();
            // 应用清单 / 显示模式改了：面板开着就顺手重载，不用等用户关掉重开
            if (dockView != null) {
                dockView.setCustomMode(Prefs.appMode(this) == 1);
                loadApps();
            }
            return START_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 「跟随系统」玻璃：系统在深浅色之间切了，蒙版和字色都得换。
        // 字色是 DockView 建的时候定的，只能整套重建，所以先关掉，用户再点一下就是新配色。
        if (panel != null && Prefs.panelTint(this) == Prefs.TINT_AUTO
                && Prefs.panelIsLight(this) != panelLight) {
            closePanel();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (sInstance == this) {
            sInstance = null;
        }
        main.removeCallbacks(autoRescueBoot);
        main.removeCallbacks(hideBarAfterRescue);
        main.removeCallbacks(displayRetryTask);
        unregisterSteer();
        closePanel();
        if (ball != null && wm != null) {
            try {
                wm.removeView(ball);
            } catch (Throwable ignored) {
            }
        }
        ball = null;
        super.onDestroy();
    }

    // ---------------- 选屏 ----------------

    /**
     * 找到要挂球的屏。
     *
     * @param allowDefaultFallback 一块副屏都没找到时是否允许回退主屏：
     *                             手动开启 = true（老行为，单屏车机也能用）；
     *                             开机路径 = false（副屏多半是还没就绪，返回 false 交给重试）
     */
    private boolean resolveDisplay(boolean allowDefaultFallback) {
        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        if (dm == null) {
            toast("拿不到 DisplayManager");
            return false;
        }
        int want = Prefs.targetDisplay(this);
        Display d = want >= 0 ? dm.getDisplay(want) : null;
        if (d == null) {
            // 指定的屏不存在（或没指定）就自动挑第一块非主屏
            for (Display x : dm.getDisplays()) {
                if (x.getDisplayId() != Display.DEFAULT_DISPLAY) {
                    d = x;
                    break;
                }
            }
        }
        if (d == null) {
            if (!allowDefaultFallback) {
                return false;
            }
            d = dm.getDisplay(Display.DEFAULT_DISPLAY);
        }
        if (d == null) {
            toast("找不到可用的屏幕");
            return false;
        }

        display = d;
        displayId = d.getDisplayId();
        try {
            displayCtx = displayId == Display.DEFAULT_DISPLAY ? this : createDisplayContext(d);
        } catch (Throwable t) {
            // 有些屏不允许第三方往上加窗口，退回主屏，别整个崩掉
            toast("display " + displayId + " 不允许第三方悬浮窗，已回退到主屏");
            try {
                display = dm.getDisplay(Display.DEFAULT_DISPLAY);
                displayId = Display.DEFAULT_DISPLAY;
                displayCtx = this;
            } catch (Throwable t2) {
                return false;
            }
        }
        wm = (WindowManager) displayCtx.getSystemService(WINDOW_SERVICE);
        if (wm == null) {
            toast("拿不到那块屏的 WindowManager");
            return false;
        }
        return true;
    }

    private int dp(float v) {
        return Ui.dp(displayCtx == null ? this : displayCtx, v);
    }

    private void toast(String s) {
        try {
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 悬浮球 ----------------

    private boolean buildBall() {
        int size = Prefs.ballSize(this);

        FrameLayout v = new FrameLayout(displayCtx);
        dressBall(v, size);

        ImageView icon = new ImageView(displayCtx);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.addView(icon, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ballIcon = icon;
        loadIcon(size);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.alpha = Prefs.ballAlpha(this) / 100f;
        lp.gravity = Gravity.TOP | Gravity.START;
        int sx = Prefs.ballX(this);
        int sy = Prefs.ballY(this);
        lp.x = sx >= 0 ? sx : dp(24);
        lp.y = sy >= 0 ? sy : dp(200);

        v.setOnTouchListener(new DragHandler(lp));

        try {
            wm.addView(v, lp);
        } catch (Throwable t) {
            toast("悬浮球加不上去：" + t.getClass().getSimpleName());
            return false;
        }
        ball = v;
        ballLp = lp;
        return true;
    }

    /**
     * 把球裁成圆形并加一圈描边。
     *
     * 描边必须画在前景：clipToOutline 会把 View 自己画的一切裁到轮廓上，
     * 画在背景里的话外侧半条被裁掉、内侧半条又被上面的图标盖住，等于看不见。
     */
    private void dressBall(View v, int size) {
        int ring = Math.max(2, size / 40);

        GradientDrawable base = new GradientDrawable();
        base.setShape(GradientDrawable.OVAL);
        base.setColor(0xFF1B222C);
        v.setBackground(base);
        v.setPadding(ring, ring, ring, ring);
        v.setClipToOutline(true);

        try {
            GradientDrawable stroke = new GradientDrawable();
            stroke.setShape(GradientDrawable.OVAL);
            stroke.setColor(0x00000000);
            stroke.setStroke(ring, 0x66FFFFFF);
            v.setForeground(new InsetDrawable(stroke, Math.max(1, ring / 2)));
        } catch (Throwable ignored) {
            // 老系统上 setForeground 不支持就算了，不影响球本身
        }
    }

    /**
     * 球面上那张图：用户自己选过就用他的，没有就用内置的那张。
     * 主界面换完图会发 ACTION_REFRESH，走这条重新读一遍。
     */
    private void loadIcon(int size) {
        if (ballIcon == null) {
            return;
        }
        Bitmap custom = BallIcon.loadCurrent(this, Math.max(128, size * 2));
        if (custom != null) {
            ballIcon.setImageBitmap(custom);
        } else {
            ballIcon.setImageResource(R.drawable.ball);
        }
    }

    /**
     * 面板背景的毛玻璃：Android 12 的跨窗口模糊（`FLAG_BLUR_BEHIND` + `setBlurBehindRadius`）。
     *
     * <p>这里**故意不用 {@link #blurSupported} 当开关**。它底层是
     * `WindowManager.isCrossWindowBlurEnabled()`，Android 12 的实现由
     * `CrossWindowBlurListeners` 异步订阅 `Settings.Global.WINDOW_BLUR_ENABLED` 得到，
     * 进程刚起来、观察者还没回调时一律返回 {@code false}。拿它决定「加不加 flag」，
     * 就会在服务刚重启时把一台好端端开着模糊的车机判成不支持，毛玻璃于是真的没了 ——
     * 表现就是「改了个名字重装后模糊突然失效」。
     *
     * <p>所以无条件加 flag：系统真没开 `window_blur` 时这个 flag 会被静默忽略，
     * 不会报错也不会影响功能，只是看起来像半透明纯色。
     */
    private void applyBlur(WindowManager.LayoutParams lp, boolean on) {
        if (!on || Build.VERSION.SDK_INT < 31) {
            return;
        }
        try {
            lp.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            lp.setBlurBehindRadius(dp(26));
        } catch (Throwable ignored) {
            // 个别 ROM 删了这几个符号，反射失败就当没开
        }
    }

    /**
     * 这台机子开没开跨窗口模糊。**只用于界面文案**，不要拿它决定要不要加模糊 flag ——
     * `CrossWindowBlurListeners` 是异步的，刚启动时会谎报 false。
     * 因此这里优先同步读系统设置，读不到才退回那个异步接口。
     */
    static boolean blurSupported(Context c) {
        if (Build.VERSION.SDK_INT < 31) {
            return false;
        }
        try {
            return android.provider.Settings.Global.getInt(c.getContentResolver(),
                    "window_blur_enabled", 0) == 1;
        } catch (Throwable ignored) {
            // 有的 ROM 把 key 藏了，退回官方接口
        }
        try {
            WindowManager w = (WindowManager) c.getSystemService(WINDOW_SERVICE);
            return w != null && w.isCrossWindowBlurEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 主界面改完大小 / 透明度后就地生效，不用重启服务、位置也不丢。 */
    private void applyBallLook() {
        if (ball == null || ballLp == null || wm == null) {
            return;
        }
        try {
            int size = Prefs.ballSize(this);
            ballLp.width = size;
            ballLp.height = size;
            ballLp.alpha = Prefs.ballAlpha(this) / 100f;
            dressBall(ball, size);
            loadIcon(size);
            // 毛玻璃开关和玻璃颜色是窗口 flag / 全局调色，改不了只能重建；
            // 只是透明度变了的话换一张蒙版就行，窗口不动、面板不闪
            if (panel != null) {
                boolean glass = Prefs.panelGlass(this);
                boolean light = Prefs.panelIsLight(this);
                if (panelGlassOn != glass || light != panelLight) {
                    closePanel();
                } else if (dockView != null) {
                    dockView.setBackground(panelBg(glass, light, panelFull));
                }
            }
            // 放大后如果有一半跑到屏外，就把它拽回来
            if (display != null) {
                DisplayMetrics m = new DisplayMetrics();
                display.getRealMetrics(m);
                ballLp.x = Math.max(0, Math.min(ballLp.x, m.widthPixels - size));
                ballLp.y = Math.max(0, Math.min(ballLp.y, m.heightPixels - size));
            }
            wm.updateViewLayout(ball, ballLp);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 把球（以及已经打开的面板）重新挂回窗口管理器，提到所有同类型窗口的最上面。
     * 先摘后挂，窗口的叠放顺序变成最新；面板若开着就紧跟着再挂一次，保持在球之上。
     */
    private void raiseWindows() {
        if (ball == null || ballLp == null || wm == null) {
            return;
        }
        boolean panelOpen = panel != null && panelLp != null;
        if (panelOpen) {
            try {
                wm.removeViewImmediate(panel);
            } catch (Throwable ignored) {
            }
        }
        try {
            wm.removeViewImmediate(ball);
        } catch (Throwable ignored) {
        }
        try {
            wm.addView(ball, ballLp);
            if (panelOpen) {
                wm.addView(panel, panelLp);
            }
        } catch (Throwable ignored) {
        }
    }

    private final class DragHandler implements View.OnTouchListener {
        private final WindowManager.LayoutParams lp;
        private float downX;
        private float downY;
        private int startX;
        private int startY;
        private boolean moved;

        DragHandler(WindowManager.LayoutParams lp) {
            this.lp = lp;
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int nx = startX + Math.round(e.getRawX() - downX);
                    int ny = startY + Math.round(e.getRawY() - downY);
                    if (!moved && (Math.abs(nx - startX) > dp(8) || Math.abs(ny - startY) > dp(8))) {
                        moved = true;
                    }
                    if (moved) {
                        lp.x = nx;
                        lp.y = ny;
                        try {
                            wm.updateViewLayout(ball, lp);
                        } catch (Throwable ignored) {
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (moved) {
                        Prefs.setBallPos(FloatBallService.this, lp.x, lp.y);
                    } else {
                        togglePanel();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (moved) {
                        Prefs.setBallPos(FloatBallService.this, lp.x, lp.y);
                    }
                    return true;
                default:
                    return false;
            }
        }
    }

    // ---------------- 应用面板 ----------------

    private void togglePanel() {
        if (panel != null) {
            closePanel();
        } else {
            openPanel();
        }
    }

    private void openPanel() {
        try {
            DisplayMetrics dm = new DisplayMetrics();
            display.getRealMetrics(dm);
            compactW = Math.max(dp(380), dm.widthPixels / 2);
            compactH = Math.max(dp(320), dm.heightPixels - dp(32));
            panelFull = false;

            panel = new FrameLayout(displayCtx);
            panel.setPadding(dp(10), dp(10), dp(10), dp(10));

            final boolean glass = Prefs.panelGlass(this);
            panelLight = Prefs.panelIsLight(this);
            dockView = new DockView(displayCtx, this, panelLight);
            dockView.setBackground(panelBg(glass, panelLight, false));
            dockView.setClipToOutline(true);
            dockView.setFilterMode(Prefs.filterMode(this));
            dockView.setCustomMode(Prefs.appMode(this) == 1);
            dockView.setFooter("display " + displayId + "  ·  读取应用列表…");
            panel.addView(dockView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            panelLp = new WindowManager.LayoutParams(
                    compactW, compactH,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            panelLp.gravity = Gravity.CENTER;
            applyBlur(panelLp, glass);
            panelGlassOn = glass;

            wm.addView(panel, panelLp);
            // 「打开方式」设成全屏的话，一打开就铺满；小窗就维持上面建的半屏尺寸
            if (Prefs.panelDefaultFull(this)) {   // 打开方式默认全屏
                setPanelFull(true);
            }
            loadApps();
        } catch (Throwable t) {
            panel = null;
            dockView = null;
            toast("面板打开失败：" + t.getClass().getSimpleName());
        }
    }

    /**
     * 面板底：毛玻璃时只铺一层半透明蒙版，模糊由窗口的 FLAG_BLUR_BEHIND 负责，
     * 黑 / 白只是这层蒙版的颜色；纯色模式才是不透明的底。
     */
    private GradientDrawable panelBg(boolean glass, boolean light, boolean full) {
        GradientDrawable bg = new GradientDrawable();
        if (glass) {
            // 蒙版的浓淡由用户在「4. 应用面板 → 透明度」里拖进度条决定。
            // trans 是透明百分比，0 全实心、90 只剩模糊；默认 34 → 66% 不透明。
            int trans = Prefs.panelTransparency(this);
            int a = Math.round(255f * (100 - trans) / 100f);
            bg.setColor((a << 24) | (light ? 0xEFF3F8 : 0x0B0E12));
        } else {
            bg.setColor(light ? 0xFFF2F5F9 : Ui.BG);
        }
        bg.setCornerRadius(full ? 0 : dp(18));
        return bg;
    }

    /**
     * 全屏 / 缩小。只改窗口的宽高和面板内边距，不动 flags ——
     * 所以 FLAG_BLUR_BEHIND 一直在，全屏后仍然是毛玻璃。
     */
    private void setPanelFull(boolean full) {
        if (panel == null || panelLp == null || wm == null) {
            return;
        }
        try {
            DisplayMetrics dm = new DisplayMetrics();
            display.getRealMetrics(dm);
            panelLp.width = full ? dm.widthPixels : compactW;
            panelLp.height = full ? dm.heightPixels : compactH;
            panelLp.gravity = Gravity.CENTER;
            int pad = full ? 0 : dp(10);
            panel.setPadding(pad, pad, pad, pad);
            if (dockView != null) {
                dockView.setBackground(panelBg(Prefs.panelGlass(this), panelLight, full));
                dockView.setClipToOutline(!full);
                dockView.setFullscreen(full);
            }
            panelFull = full;
            wm.updateViewLayout(panel, panelLp);
            // 窗口尺寸改完，布局结束后按新宽度再排一次网格（不然列数还是旧的）
            if (dockView != null) {
                dockView.rebuildSoon();
            }
        } catch (Throwable ignored) {
        }
    }

    private void closePanel() {
        if (panel != null && wm != null) {
            try {
                wm.removeView(panel);
            } catch (Throwable ignored) {
            }
        }
        panel = null;
        dockView = null;
        panelFull = false;
    }

    private void loadApps() {
        if (loading) {
            return;
        }
        loading = true;
        final DockView dv = dockView;
        final float saved = Ui.scale();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final AppListLoader.Result r = AppListLoader.loadForDock(
                        getApplicationContext());
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        loading = false;
                        if (dv == null || dv != dockView) {
                            return;
                        }
                        try {
                            Ui.setScale(Prefs.dockScale(FloatBallService.this));
                            dv.setApps(r.apps);
                            StringBuilder f = new StringBuilder();
                            f.append(r.apps.size()).append(" 个应用");
                            if (r.shownSystem > 0) {
                                f.append("（").append(r.shownSystem).append(" 个车机自带）");
                            }
                            if (r.hidden > 0) {
                                f.append("  ·  已隐藏 ").append(r.hidden).append(" 个");
                            }
                            f.append("  ·  display ").append(displayId);
                            dv.setFooter(f.toString());
                        } finally {
                            Ui.setScale(saved);
                        }
                    }
                });
            }
        }, "float-load").start();
    }

    // ---------------- DockView.Callback ----------------

    @Override
    public void onLaunch(AppEntry e) {
        String err = DockLaunch.launch(displayCtx, displayId, e);
        if (err != null) {
            toast("启动失败：" + err);
        } else {
            closePanel();
        }
    }

    @Override
    public void onRefresh() {
        loadApps();
    }

    @Override
    public void onClose() {
        closePanel();
    }

    @Override
    public void onFilter() {
        if (Prefs.appMode(this) == 1) {
            return;
        }
        int next = (Prefs.filterMode(this) + 1) % 3;
        Prefs.setFilterMode(this, next);
        if (dockView != null) {
            dockView.setFilterMode(next);
            loadApps();
        }
    }

    @Override
    public boolean supportsFullscreen() {
        return true;
    }

    @Override
    public boolean supportsKill() {
        return true;
    }

    /** 功能框里的垃圾桶图标：用工控分屏同款办法杀掉这块屏当前应用；系统应用先弹确认，用户继续就杀。 */
    @Override
    public void onKill() {
        final Context app = getApplicationContext();
        final int d = displayId;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final NavService.KillTarget t = NavService.killProbe(app, d);
                if (t.err != null) {
                    toastOnMain(t.err);
                    return;
                }
                if (t.system) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            confirmKillSystem(t.pkg, d);
                        }
                    });
                    return;
                }
                killTarget(t.pkg, d);
            }
        }, "float-kill").start();
    }

    /** 线程里 force-stop 并复核，成功后收起面板并提示。 */
    private void killTarget(final String pkg, final int d) {
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String err = NavService.killPassenger(app, d, pkg);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (err == null) {
                            closePanel();
                            toast("已杀掉 " + pkg);
                        } else {
                            toast(err);
                        }
                    }
                });
            }
        }, "float-kill-adb").start();
    }

    /**
     * 系统组件确认框。服务里没有 Activity 的窗口令牌，所以用副屏的 displayCtx 建 Dialog，
     * 窗口类型改成 TYPE_APPLICATION_OVERLAY（本服务已有悬浮窗权限），并挂在该屏上。
     */
    private void confirmKillSystem(final String pkg, final int d) {
        if (displayCtx == null) {
            return;
        }
        final Context c = displayCtx;
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(26), dp(24), dp(26), dp(22));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        bg.setColor(0xFF161C24);
        bg.setStroke(dp(1), 0xFF2B3644);
        box.setBackground(bg);

        TextView title = Ui.text(c, "此应用为系统组件", 21, Ui.FG);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(title);

        TextView msg = Ui.text(c, pkg + " 是系统组件，杀掉它可能会出现问题。\n\n仍然继续就杀了。", 17, Ui.FG);
        msg.setLineSpacing(dp(5), 1f);
        msg.setPadding(0, dp(14), 0, dp(20));
        box.addView(msg);

        LinearLayout btns = new LinearLayout(c);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.END);

        TextView cancel = Ui.text(c, "取消", 16, Ui.FG);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(dp(22), dp(12), dp(22), dp(12));
        GradientDrawable cg = new GradientDrawable();
        cg.setCornerRadius(dp(12));
        cg.setColor(0xFF1B222C);
        cancel.setBackground(cg);
        cancel.setClickable(true);
        btns.addView(cancel);

        TextView ok = Ui.text(c, "仍然杀掉", 16, Ui.ON_ACCENT);
        ok.setGravity(Gravity.CENTER);
        ok.setTypeface(Typeface.DEFAULT_BOLD);
        ok.setPadding(dp(22), dp(12), dp(22), dp(12));
        GradientDrawable og = new GradientDrawable();
        og.setCornerRadius(dp(12));
        og.setColor(Ui.ACCENT);
        ok.setBackground(og);
        ok.setClickable(true);
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        okLp.leftMargin = dp(12);
        btns.addView(ok, okLp);
        box.addView(btns);

        final AlertDialog dlg;
        try {
            dlg = new AlertDialog.Builder(new ContextThemeWrapper(c,
                    android.R.style.Theme_DeviceDefault_Dialog_Alert))
                    .setView(box).create();
            Window w = dlg.getWindow();
            if (w != null) {
                // 不抢焦点：面板本身就是不抢焦点的浮窗，否则会把下面的应用顶掉
                w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
                w.setBackgroundDrawable(new ColorDrawable(0x00000000));
            }
        } catch (Throwable t) {
            toast("确认框弹不出来：" + t.getClass().getSimpleName());
            return;
        }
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
                killTarget(pkg, d);
            }
        });
        try {
            dlg.show();
            Window w = dlg.getWindow();
            if (w != null) {
                DisplayMetrics dm = new DisplayMetrics();
                display.getRealMetrics(dm);
                w.setLayout((int) (dm.widthPixels * 0.86f), ViewGroup.LayoutParams.WRAP_CONTENT);
            }
        } catch (Throwable t) {
            toast("确认框弹不出来：" + t.getClass().getSimpleName());
        }
    }

    private void toastOnMain(final String msg) {
        main.post(new Runnable() {
            @Override
            public void run() {
                toast(msg);
            }
        });
    }

    @Override
    public void onToggleFullscreen() {
        setPanelFull(!panelFull);
    }

    @Override
    public void onBack() {
        // 走 adb 把 BACK 注入到副屏，得开线程（socket + 命令都要等）
        final Context ctx = getApplicationContext();
        final int d = displayId;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String err = NavService.back(ctx, d);
                if (NavService.NOOP.equals(err)) {
                    // 副屏上本来就没应用可退，那就当「关掉面板」
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            closePanel();
                        }
                    });
                } else if (err != null) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            toast(err);
                        }
                    });
                }
            }
        }, "nav-back").start();
    }

    @Override
    public void onHome() {
        // 先把面板收掉，再去叫副屏自己的默认界面回来。
        // home 里要过 adb（投 HOME 键到那块屏），不能压在主线程上
        closePanel();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String err = NavService.home(FloatBallService.this, displayId);
                if (err == null || NavService.NOOP.equals(err)) {
                    return;
                }
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        toast(err);
                    }
                });
            }
        }, "nav-home").start();
    }

    // ---------------- 方向盘控制（零跑 2024 款广播） ----------------

    /**
     * 车机方控是整车级广播：action=1 上一首、4 下一首、7 播放/暂停（音量/电话不接管）。
     * 模式一「全部接管」：直接发媒体键，系统路由给当前音频焦点持有者，主屏/副屏谁在放控谁。
     * 模式二「仅副屏」：先查 display 3 顶层包名和音频焦点栈顶持有者，一致才转发 ——
     * 副屏没放歌就不抢主屏的控制权。
     * 注意：跑跑桌面等第三方桌面若也注册了这条广播会一起响应（各切各的），设置页有提示。
     */
    private BroadcastReceiver steerReceiver;

    private void applySteerMode() {
        if (Prefs.steerMode(this) == Prefs.STEER_OFF) {
            unregisterSteer();
            return;
        }
        if (steerReceiver != null) {
            return;   // 已经注册过了
        }
        steerReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || !Prefs.STEER_ACTION.equals(intent.getAction())) {
                    return;
                }
                handleSteer(intent.getIntExtra("action", 0));
            }
        };
        IntentFilter f = new IntentFilter(Prefs.STEER_ACTION);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    // Android 13+ 动态接收器必须显式声明导出；Context.RECEIVER_EXPORTED = 2
                    //（编译平台是 Android 12，没有这个常量，只能用数值）
                    registerReceiver(steerReceiver, f, 2);
                } catch (Throwable t) {
                    registerReceiver(steerReceiver, f);
                }
            } else {
                registerReceiver(steerReceiver, f);
            }
        } catch (Throwable t) {
            steerReceiver = null;
        }
    }

    private void unregisterSteer() {
        if (steerReceiver != null) {
            try {
                unregisterReceiver(steerReceiver);
            } catch (Throwable ignored) {
            }
            steerReceiver = null;
        }
    }

    private void handleSteer(int action) {
        final int code;
        if (action == 1) {
            code = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
        } else if (action == 4) {
            code = KeyEvent.KEYCODE_MEDIA_NEXT;
        } else if (action == 7) {
            code = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        } else {
            return;   // 音量 / 电话等不接管，交给车机
        }
        if (Prefs.steerMode(this) == Prefs.STEER_PASSENGER) {
            final Context app = getApplicationContext();
            final int d = displayId;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    // 副屏顶层包名 == 音频焦点持有者才转发；查栈要过 adb，放后台线程
                    String top = NavService.stackTopPackage(app, d);
                    String owner = audioFocusOwner(app);
                    final boolean go = top != null && top.length() > 0 && top.equals(owner);
                    if (go) {
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                dispatchMedia(code);
                            }
                        });
                    }
                }
            }, "steer-check").start();
        } else {
            dispatchMedia(code);
        }
    }

    /** 往系统发一对按下 / 抬起的媒体键，由系统路由给当前音频焦点持有者。 */
    private void dispatchMedia(int code) {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am == null) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(now, now + 50, KeyEvent.ACTION_UP, code, 0));
        } catch (Throwable ignored) {
        }
    }

    /**
     * 当前音频焦点栈顶持有者的包名（dumpsys audio）。
     * 实机格式：段落里每条一行，`-- pack: 包名` 结尾条目是栈顶；拿不到返回 null。
     */
    static String audioFocusOwner(Context c) {
        LocalAdb.Result r = LocalAdb.shell(c, "dumpsys audio");
        if (!r.ok || r.output == null) {
            return null;
        }
        String owner = null;
        boolean inStack = false;
        for (String raw : r.output.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("Audio Focus stack entries")) {
                inStack = true;
                owner = null;
                continue;
            }
            if (!inStack) {
                continue;
            }
            if (line.startsWith("Audio event log")) {
                break;
            }
            int i = line.indexOf("-- pack:");
            if (i >= 0) {
                String rest = line.substring(i + 8).trim();
                int end = rest.indexOf("--");
                owner = (end > 0 ? rest.substring(0, end) : rest).trim();
            }
        }
        return (owner == null || owner.length() == 0) ? null : owner;
    }

    // ---------------- 长按拖动排序 ----------------

    @Override
    public boolean supportsReorder() {
        return true;
    }

    @Override
    public void onReorder(int from, int to) {
        List<AppEntry> cur = dockView == null ? null : dockView.apps();
        if (cur == null || from < 0 || to < 0 || from >= cur.size() || to >= cur.size()) {
            return;
        }
        List<AppEntry> next = new java.util.ArrayList<AppEntry>(cur);
        AppEntry moved = next.remove(from);
        next.add(to, moved);
        java.util.List<String> order = new java.util.ArrayList<String>();
        for (AppEntry e : next) {
            order.add(e.pkg);
        }
        Prefs.setAppOrder(this, order);
        loadApps();
    }

    // ---------------- 前台通知 ----------------

    private void startForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) {
                    NotificationChannel ch = new NotificationChannel(CHANNEL,
                            getString(R.string.float_channel), NotificationManager.IMPORTANCE_MIN);
                    ch.setDescription(getString(R.string.float_channel_desc));
                    ch.setShowBadge(false);
                    nm.createNotificationChannel(ch);
                }
            }
            Intent open = new Intent(this, MainActivity.class);
            PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(this, CHANNEL)
                    .setContentTitle("副屏悬浮球运行中")
                    .setContentText("点这里回到控制面板")
                    .setSmallIcon(R.drawable.ic_launcher)
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .build();
            startForeground(NOTIF_ID, n);
        } catch (Throwable t) {
            // 通知起不来（比如 ROM 对小图标挑剔）也要先把前台服务立住，否则会被系统判 ANR
            try {
                Notification n2 = new Notification.Builder(this, CHANNEL)
                        .setContentTitle("副屏悬浮球运行中")
                        .setSmallIcon(android.R.drawable.ic_menu_view)
                        .setOngoing(true)
                        .build();
                startForeground(NOTIF_ID, n2);
            } catch (Throwable ignored) {
            }
        }
    }
}
