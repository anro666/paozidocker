package com.c11.dock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 副屏歌词：监听系统里正在播放的 MediaSession，把歌词 + 专辑卡片/氛围背景画到主屏和/或副屏上。
 *
 * 数据全部来自系统公开接口：MediaSessionManager（需通知使用权）、PlaybackState、MediaMetadata、
 * 播放队列 QueueItem。歌词优先读 MediaMetadata extras 里的 LRC 文本（华语音乐 APP 通用做法）。
 */
public class LyricService extends Service {

    private static final String CHANNEL = "lyric";
    private static final String ACTION_REBUILD = "com.c11.dock.LYRIC_REBUILD";

    private static volatile boolean running;
    private static volatile LyricService sInstance;

    static boolean isRunning() {
        return running;
    }

    static void start(Context c) {
        try {
            Intent i = new Intent(c, LyricService.class);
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
            c.stopService(new Intent(c, LyricService.class));
        } catch (Throwable ignored) {
        }
    }

    /** 效果 / 显示屏幕改了：让正在跑的服务按新配置重建窗口。 */
    static void apply(Context c) {
        if (!running) {
            return;
        }
        try {
            Intent i = new Intent(c, LyricService.class);
            i.setAction(ACTION_REBUILD);
            c.startService(i);
        } catch (Throwable ignored) {
        }
    }

    /** 切换歌词效果（0 专辑舞台 / 1 氛围歌词 / 2 纸感跳动）：立即刷到所有歌词视图。 */
    static void setStyle(Context c, int style) {
        Prefs.setLyricStyle(c, style);
        LyricService s = sInstance;
        if (s != null) {
            s.applyStyle();
        }
    }

    /** 舞台右上角的「效果」按钮：按 专辑舞台 → 氛围歌词 → 纸感跳动 轮换。 */
    static int cycleStyle(Context c) {
        int next = (Prefs.lyricStyle(c) + 1) % 3;
        setStyle(c, next);
        return next;
    }

    private void applyStyle() {
        int style = Prefs.lyricStyle(this);
        for (int i = 0; i < allViews().size(); i++) {
            allViews().get(i).setStyle(style);
        }
    }

    /** 舞台里把专辑卡片拖过一页：让当前播放源切到下一首 / 上一首。 */
    static void skipRelative(Context c, int dir) {
        LyricService s = sInstance;
        if (s != null) {
            s.skipTrack(dir);
        }
    }

    /** 舞台里点「播放 / 暂停」图标：让当前播放源在播放和暂停之间切换。 */
    static void togglePlay(Context c) {
        LyricService s = sInstance;
        if (s != null) {
            s.togglePlay();
        }
    }

    private void togglePlay() {
        final MediaController c = active;
        if (c == null) {
            toast("没有正在播放的音乐");
            return;
        }
        boolean isPlaying = st != null && st.getState() == PlaybackState.STATE_PLAYING;
        try {
            PlaybackState cur = c.getPlaybackState();
            if (cur != null) {
                isPlaying = cur.getState() == PlaybackState.STATE_PLAYING;
            }
        } catch (Throwable ignored) {
        }
        try {
            MediaController.TransportControls tc = c.getTransportControls();
            if (tc == null) {
                toast("当前播放器不支持播放控制");
                return;
            }
            if (isPlaying) {
                tc.pause();
            } else {
                tc.play();
            }
        } catch (Throwable t) {
            toast((isPlaying ? "暂停" : "播放") + "失败：" + t.getClass().getSimpleName());
        }
    }

    private void skipTrack(final int dir) {
        final MediaController c = active;
        if (c == null) {
            toast("没有正在播放的音乐，切不了歌");
            return;
        }
        final String beforeKey = title + "|" + artist;
        try {
            MediaController.TransportControls tc = c.getTransportControls();
            if (tc == null) {
                toast("当前播放器不支持切歌");
                return;
            }
            if (dir > 0) {
                tc.skipToNext();
            } else {
                tc.skipToPrevious();
            }
        } catch (Throwable t) {
            toast("切歌失败：" + t.getClass().getSimpleName());
            return;
        }
        // 播放器没切成功（比如列表到底了、单曲循环）：把卡片拨回当前播放的那张
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (beforeKey.equals(title + "|" + artist)) {
                    for (int i = 0; i < allViews().size(); i++) {
                        allViews().get(i).setPages(pages, playingPage);
                    }
                }
            }
        }, 1600L);
    }

    /** 通知使用权是否已授予（用来读系统里其他应用的 MediaSession）。 */
    static boolean hasNotificationAccess(Context c) {
        try {
            ComponentName cn = new ComponentName(c, LyricListener.class);
            if (Build.VERSION.SDK_INT >= 27) {
                NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) {
                    return nm.isNotificationListenerAccessGranted(cn);
                }
            }
            String flat = cn.flattenToString();
            String s = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
            if (s == null) {
                return false;
            }
            for (String part : s.split(":")) {
                if (part.equalsIgnoreCase(flat)) {
                    return true;
                }
                ComponentName p = ComponentName.unflattenFromString(part);
                if (p != null && c.getPackageName().equals(p.getPackageName())) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** LyricListener 连上来了（通知使用权生效）：重新挂会话监听。 */
    static void onNotificationAccessChanged() {
        final LyricService s = sInstance;
        if (s == null) {
            return;
        }
        s.main.post(new Runnable() {
            @Override
            public void run() {
                s.registerSessions();
            }
        });
    }

    // ---------------- 实例状态 ----------------

    private static final class Win {
        int displayId;
        WindowManager wm;
        LyricView view;
    }

    private static final class Watched {
        MediaController c;
        MediaController.Callback cb;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Win> wins = new ArrayList<Win>();
    private final List<Watched> watched = new ArrayList<Watched>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<String, Bitmap> coverCache = new HashMap<String, Bitmap>();
    private final Set<String> coverLoading = new HashSet<String>();
    private final Set<String> coverFailed = new HashSet<String>();

    private final List<LyricView.Page> pages = new ArrayList<LyricView.Page>();
    private int playingPage = 0;
    private boolean pageListDirty = false;

    private MediaSessionManager sessionManager;
    private ComponentName listenerComp;
    private MediaController active;
    private String activePkg = "";
    private PlaybackState st;
    private MediaMetadata md;

    private String title = "";
    private String artist = "";
    private String appLabel = "";
    private String hint = "";
    private Lyric curLyric;
    private String lastLrcText;
    private String lastTitleKey = "";
    /** 只认媒体会话里自带的歌词，不联网匹配。 */
    private Bitmap mdArt;
    private boolean noAccess;

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    rebuildWindows();
                }
            });
        }

        @Override
        public void onDisplayRemoved(int displayId) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    rebuildWindows();
                }
            });
        }

        @Override
        public void onDisplayChanged(int displayId) {
        }
    };

    // ---------------- 生命周期 ----------------

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        sInstance = this;
        startForegroundCompat();
        if (!Settings.canDrawOverlays(this)) {
            toast("没有「显示在其他应用上层」权限，先在主界面点「获取USB调试权限」。");
            stopSelf();
            return;
        }
        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        if (dm != null) {
            try {
                dm.registerDisplayListener(displayListener, main);
            } catch (Throwable ignored) {
            }
        }
        updateHint();
        rebuildWindows();
        registerSessions();
        main.postDelayed(ticker, 300L);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_REBUILD.equals(intent.getAction())) {
            rebuildWindows();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (sInstance == this) {
            sInstance = null;
        }
        main.removeCallbacks(ticker);
        try {
            DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
            if (dm != null) {
                dm.unregisterDisplayListener(displayListener);
            }
        } catch (Throwable ignored) {
        }
        unregisterSessions();
        for (int i = 0; i < wins.size(); i++) {
            try {
                wins.get(i).wm.removeView(wins.get(i).view);
            } catch (Throwable ignored) {
            }
        }
        wins.clear();
        try {
            worker.shutdownNow();
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------------- 窗口 ----------------

    private int pickSubDisplay(DisplayManager dm) {
        int want = Prefs.targetDisplay(this);
        if (want >= 0 && want != Display.DEFAULT_DISPLAY && dm.getDisplay(want) != null) {
            return want;
        }
        return Displays.autoPick(this, -1);
    }

    private void rebuildWindows() {
        for (int i = 0; i < wins.size(); i++) {
            try {
                wins.get(i).wm.removeView(wins.get(i).view);
            } catch (Throwable ignored) {
            }
        }
        wins.clear();

        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        if (dm == null) {
            return;
        }
        // 主屏不再用系统悬浮窗盖整块屏幕（会挡住所有应用、权限也太高）；
        // 主屏的歌词舞台改由应用内页面 LyricStageActivity 显示，这里只负责副屏悬浮窗。
        if (!Prefs.lyricSub(this)) {
            return;
        }
        int sub = pickSubDisplay(dm);
        if (sub < 0 || sub == Display.DEFAULT_DISPLAY) {
            toast("没找到可用的副屏：先在「应用坞投屏设置」里选好副屏，或打开系统的叠加视图");
            return;
        }
        Display d = dm.getDisplay(sub);
        if (d != null) {
            addWindow(d);
        }
    }

    private void addWindow(Display d) {
        try {
            Context ctx = createDisplayContext(d);
            WindowManager wm = (WindowManager) ctx.getSystemService(WINDOW_SERVICE);
            if (wm == null) {
                return;
            }
            LyricView v = new LyricView(ctx);
            v.setOnExit(new Runnable() {
                @Override
                public void run() {
                    exitSubDisplay();
                }
            });
            v.setOnStyle(new Runnable() {
                @Override
                public void run() {
                    cycleStyle(LyricService.this);
                }
            });
            v.setOnPageSwipe(new LyricView.PageSwipe() {
                @Override
                public void onPageSwipe(int dir) {
                    skipTrack(dir);
                }
            });
            v.setOnSkip(new LyricView.PageSwipe() {
                @Override
                public void onPageSwipe(int dir) {
                    skipTrack(dir);
                }
            });
            v.setOnPlayToggle(new Runnable() {
                @Override
                public void run() {
                    togglePlay();
                }
            });
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            try {
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            } catch (Throwable ignored) {
            }
            wm.addView(v, lp);
            // 歌词窗和悬浮球同为 TYPE_APPLICATION_OVERLAY，后挂的在上——刚挂完立刻让球重新叠回来，
            // 否则全屏歌词会把正在跑的悬浮球整块盖住（看不见也点不到）。
            FloatBallService.raiseToFront(this);
            Win w = new Win();
            w.displayId = d.getDisplayId();
            w.wm = wm;
            w.view = v;
            wins.add(w);
            pushTo(v);
        } catch (Throwable t) {
            toast("屏幕 " + d.getDisplayId() + " 上显示歌词失败：" + t.getClass().getSimpleName());
        }
    }

    /** 把当前播放状态整体刷到一块歌词视图上。 */
    private void pushTo(LyricView v) {
        v.setStyle(Prefs.lyricStyle(this));
        v.setTrack(title, artist, appLabel);
        v.setLyric(curLyric);
        v.setPages(pages, playingPage);
        v.setHint(hint);
        pushProgress(v);
    }

    private void pushProgress(LyricView v) {
        long pos = currentPosMs();
        long dur = durationMs();
        boolean pl = st != null && st.getState() == PlaybackState.STATE_PLAYING;
        v.setProgress(pos, dur, pl);
    }

    // ---------------- 应用内主屏舞台（不发悬浮窗，只在 paozidocker 自己的界面里画） ----------------

    private static final List<LyricView> stageViews = new ArrayList<LyricView>();

    static void attachStage(LyricView v) {
        if (v == null) {
            return;
        }
        if (!stageViews.contains(v)) {
            stageViews.add(v);
        }
        LyricService s = sInstance;
        if (s != null) {
            s.pushTo(v);
        }
    }

    static void detachStage(LyricView v) {
        stageViews.remove(v);
    }

    /** 当前所有要刷新的歌词视图：副屏悬浮窗 + 应用内主屏舞台。 */
    private List<LyricView> allViews() {
        List<LyricView> list = new ArrayList<LyricView>(wins.size() + stageViews.size());
        for (int i = 0; i < wins.size(); i++) {
            list.add(wins.get(i).view);
        }
        for (int i = 0; i < stageViews.size(); i++) {
            list.add(stageViews.get(i));
        }
        return list;
    }

    /** 点副屏悬浮窗右上角「× 退出」：只关副屏窗口；主屏舞台还开着就保留服务。 */
    private void exitSubDisplay() {
        Prefs.setLyricSub(this, false);
        rebuildWindows();
        if (!Prefs.lyricMain(this)) {
            Prefs.setLyricOn(this, false);
            stopSelf();
        }
    }

    // ---------------- 媒体会话监听 ----------------

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsChanged =
            new MediaSessionManager.OnActiveSessionsChangedListener() {
                @Override
                public void onActiveSessionsChanged(List<MediaController> controllers) {
                    onSessions(controllers);
                }
            };

    private void registerSessions() {
        if (sessionManager == null) {
            sessionManager = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
        }
        if (sessionManager == null) {
            return;
        }
        try {
            sessionManager.removeOnActiveSessionsChangedListener(sessionsChanged);
        } catch (Throwable ignored) {
        }
        try {
            listenerComp = new ComponentName(this, LyricListener.class);
            sessionManager.addOnActiveSessionsChangedListener(sessionsChanged, listenerComp, main);
            noAccess = false;
            updateHint();
            onSessions(sessionManager.getActiveSessions(listenerComp));
        } catch (SecurityException se) {
            noAccess = true;
            updateHint();
        } catch (Throwable t) {
            noAccess = true;
            updateHint();
        }
    }

    private List<MediaController> listSessionsSafe() {
        try {
            if (sessionManager != null && listenerComp != null) {
                return sessionManager.getActiveSessions(listenerComp);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void unregisterSessions() {
        try {
            if (sessionManager != null) {
                sessionManager.removeOnActiveSessionsChangedListener(sessionsChanged);
            }
        } catch (Throwable ignored) {
        }
        for (int i = 0; i < watched.size(); i++) {
            try {
                watched.get(i).c.unregisterCallback(watched.get(i).cb);
            } catch (Throwable ignored) {
            }
        }
        watched.clear();
    }

    private static boolean isPlayingState(int state) {
        return state == PlaybackState.STATE_PLAYING
                || state == PlaybackState.STATE_BUFFERING
                || state == PlaybackState.STATE_CONNECTING;
    }

    private MediaController pickActive(List<MediaController> cs) {
        if (cs.isEmpty()) {
            return null;
        }
        if (active != null && cs.contains(active)) {
            try {
                PlaybackState s = active.getPlaybackState();
                if (s != null && isPlayingState(s.getState())) {
                    return active;
                }
            } catch (Throwable ignored) {
            }
            for (int i = 0; i < cs.size(); i++) {
                MediaController c = cs.get(i);
                if (c == active) {
                    continue;
                }
                try {
                    PlaybackState s = c.getPlaybackState();
                    if (s != null && isPlayingState(s.getState())) {
                        return c;
                    }
                } catch (Throwable ignored) {
                }
            }
            return active;
        }
        for (int i = 0; i < cs.size(); i++) {
            try {
                PlaybackState s = cs.get(i).getPlaybackState();
                if (s != null && isPlayingState(s.getState())) {
                    return cs.get(i);
                }
            } catch (Throwable ignored) {
            }
        }
        for (int i = 0; i < cs.size(); i++) {
            try {
                if (cs.get(i).getMetadata() != null) {
                    return cs.get(i);
                }
            } catch (Throwable ignored) {
            }
        }
        return cs.get(0);
    }

    private void onSessions(List<MediaController> list) {
        for (int i = 0; i < watched.size(); i++) {
            try {
                watched.get(i).c.unregisterCallback(watched.get(i).cb);
            } catch (Throwable ignored) {
            }
        }
        watched.clear();

        final List<MediaController> cs = new ArrayList<MediaController>();
        if (list != null) {
            for (int i = 0; i < list.size(); i++) {
                final MediaController c = list.get(i);
                if (c == null) {
                    continue;
                }
                String pkg;
                try {
                    pkg = c.getPackageName();
                } catch (Throwable t) {
                    continue;
                }
                if (getPackageName().equals(pkg)) {
                    continue;
                }
                MediaController.Callback cb = new MediaController.Callback() {
                    @Override
                    public void onPlaybackStateChanged(PlaybackState s) {
                        if (c == active) {
                            applyState(s);
                        } else if (s != null && isPlayingState(s.getState())) {
                            setActive(c);
                        }
                    }

                    @Override
                    public void onMetadataChanged(MediaMetadata m) {
                        if (c == active) {
                            applyMetadata(m);
                        } else if (m != null && active == null) {
                            setActive(c);
                        }
                    }

                    @Override
                    public void onQueueChanged(List<MediaSession.QueueItem> q) {
                        if (c == active) {
                            applyQueue(q);
                        }
                    }

                    @Override
                    public void onSessionDestroyed() {
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                onSessions(listSessionsSafe());
                            }
                        });
                    }
                };
                try {
                    c.registerCallback(cb, main);
                    Watched w = new Watched();
                    w.c = c;
                    w.cb = cb;
                    watched.add(w);
                    cs.add(c);
                } catch (Throwable ignored) {
                }
            }
        }
        MediaController pick = pickActive(cs);
        if (pick == null) {
            active = null;
            activePkg = "";
            st = null;
            md = null;
            title = "";
            artist = "";
            curLyric = null;
            lastLrcText = null;
            lastTitleKey = "";
            pages.clear();
            playingPage = 0;
            for (int i = 0; i < allViews().size(); i++) {
                LyricView v = allViews().get(i);
                v.setTrack("", "", "");
                v.setLyric(null);
                v.setPages(pages, 0);
            }
            updateHint();
            return;
        }
        setActive(pick);
    }

    private void setActive(MediaController c) {
        active = c;
        try {
            activePkg = c.getPackageName();
        } catch (Throwable t) {
            activePkg = "";
        }
        appLabel = labelOf(activePkg);
        PlaybackState s0 = null;
        MediaMetadata m0 = null;
        List<MediaSession.QueueItem> q0 = null;
        try {
            s0 = c.getPlaybackState();
        } catch (Throwable ignored) {
        }
        try {
            m0 = c.getMetadata();
        } catch (Throwable ignored) {
        }
        try {
            q0 = c.getQueue();
        } catch (Throwable ignored) {
        }
        st = null;
        md = null;
        lastLrcText = null;
        lastTitleKey = "";
        curLyric = null;
        // 换源/换歌先清掉上一首的歌词，避免没有歌词的新歌还挂着旧歌词
        for (int i = 0; i < allViews().size(); i++) {
            allViews().get(i).setLyric(null);
        }
        applyMetadata(m0);
        applyState(s0);
        applyQueue(q0);
        updateHint();
    }

    private void applyState(PlaybackState s) {
        st = s;
    }

    private String labelOf(String pkg) {
        if (pkg == null || pkg.length() == 0) {
            return "";
        }
        try {
            PackageManager pm = getPackageManager();
            CharSequence cs = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            return cs == null ? pkg : cs.toString();
        } catch (Throwable t) {
            return pkg;
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String nz(CharSequence s) {
        return s == null ? "" : s.toString();
    }

    private void applyMetadata(MediaMetadata m) {
        md = m;
        if (m == null) {
            return;
        }
        title = nz(m.getString(MediaMetadata.METADATA_KEY_TITLE));
        artist = nz(m.getString(MediaMetadata.METADATA_KEY_ARTIST));
        if (artist.length() == 0) {
            artist = nz(m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST));
        }
        final String key = title + "|" + artist;
        final boolean trackChanged = !key.equals(lastTitleKey);
        // 歌词：只读媒体会话 extras 里自带的整首 LRC，不联网匹配
        String lrcText = findLrcText(m);
        if (lrcText != null) {
            if (!lrcText.equals(lastLrcText) || trackChanged) {
                lastLrcText = lrcText;
                curLyric = Lyric.parse(lrcText);
                for (int i = 0; i < allViews().size(); i++) {
                    allViews().get(i).setLyric(curLyric);
                }
            }
        } else {
            // 会话里没带歌词：换歌时清掉旧歌词，不联网兜底
            if (trackChanged) {
                lastLrcText = null;
                curLyric = null;
                for (int i = 0; i < allViews().size(); i++) {
                    allViews().get(i).setLyric(null);
                }
            }
        }
        // 专辑图：优先会话自带的封面位图；没有就用 ALBUM_ART_URI / ART_URI 在线拉（酷狗系只给 URL）
        Bitmap art = null;
        String artUri = "";
        try {
            art = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (art == null) {
                art = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
            }
            if (art == null) {
                artUri = nz(m.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI));
                if (artUri.length() == 0) {
                    artUri = nz(m.getString(MediaMetadata.METADATA_KEY_ART_URI));
                }
                if (artUri.length() == 0) {
                    artUri = nz(m.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI));
                }
            }
        } catch (Throwable ignored) {
        }
        if (art != null) {
            mdArt = scaleDown(art, 640);
        } else if (artUri.length() > 0) {
            loadMetaArt(artUri, key);
        } else if (trackChanged) {
            mdArt = null;
        }
        for (int i = 0; i < allViews().size(); i++) {
            allViews().get(i).setTrack(title, artist, appLabel);
        }
        lastTitleKey = key;
        if (pages.isEmpty()) {
            buildPagesFromMetadata();
            pushPages();
        } else if (trackChanged) {
            recalcPlayingPage(true);
        } else {
            applyMetaToCurrentPage(false);
        }
    }

    private void pushPages() {
        for (int i = 0; i < allViews().size(); i++) {
            allViews().get(i).setPages(pages, playingPage);
        }
    }

    private void invalidateAll() {
        for (int i = 0; i < allViews().size(); i++) {
            allViews().get(i).invalidate();
        }
    }

    /**
     * 当前这张卡（playingPage）的歌名 / 歌手 / 封面一律以媒体会话的元数据为准。
     * 队列里的标题常常是旧值或格式不同，专辑舞台显示的必须是正在播的这首。
     */
    private void applyMetaToCurrentPage(boolean push) {
        if (pages.isEmpty()) {
            return;
        }
        if (playingPage < 0 || playingPage >= pages.size()) {
            playingPage = 0;
        }
        LyricView.Page p = pages.get(playingPage);
        boolean changed = false;
        if (title.length() > 0 && !title.equals(p.title)) {
            p.title = title;
            changed = true;
        }
        if (artist.length() > 0 && !artist.equals(p.sub)) {
            p.sub = artist;
            changed = true;
        }
        if (mdArt != null && p.cover != mdArt) {
            p.cover = mdArt;
            p.tint = 0;
            changed = true;
        }
        if (push) {
            pushPages();
        } else if (changed) {
            invalidateAll();
        }
    }

    private void applyArtToPlayingPage() {
        if (mdArt == null || pages.isEmpty()) {
            return;
        }
        if (playingPage < 0 || playingPage >= pages.size()) {
            return;
        }
        LyricView.Page p = pages.get(playingPage);
        // 换歌后当前页的封面必须换成新封面（之前只在没封面时才填，切歌后会留着上一首的封面）
        if (p.cover != mdArt) {
            p.cover = mdArt;
            p.tint = 0;
            for (int i = 0; i < allViews().size(); i++) {
                allViews().get(i).invalidate();
            }
        }
    }

    /** 元数据里只有封面 URL（酷狗系给 ALBUM_ART_URI + https 图）时，异步下载封面。 */
    private void loadMetaArt(final String uri, final String key) {
        final Bitmap cached = coverCache.get(uri);
        if (cached != null) {
            mdArt = cached;
            applyArtToPlayingPage();
            return;
        }
        worker.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap b = null;
                try {
                    b = decodeCover(Uri.parse(uri), 640);
                } catch (Throwable ignored) {
                }
                if (b == null) {
                    return;
                }
                if (coverCache.size() > 48) {
                    coverCache.clear();
                }
                coverCache.put(uri, b);
                final Bitmap fb = b;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!key.equals(title + "|" + artist)) {
                            return;
                        }
                        mdArt = fb;
                        applyArtToPlayingPage();
                        for (int i = 0; i < allViews().size(); i++) {
                            allViews().get(i).invalidate();
                        }
                    }
                });
            }
        });
    }

    private void buildPagesFromMetadata() {
        pages.clear();
        playingPage = 0;
        if (title.length() == 0 && artist.length() == 0) {
            return;
        }
        LyricView.Page p = new LyricView.Page();
        p.title = title;
        p.sub = artist;
        if (mdArt != null) {
            p.cover = mdArt;
        }
        pages.add(p);
    }

    /**
     * 队列页与当前元数据是否是同一首：只比歌名（忽略大小写 / 首尾空白 / 全角空格）。
     * 队列里的副标题格式常和会话里的歌手不一致（如「歌手 - 专辑」），拿它做匹配容易误判。
     */
    private boolean matches(LyricView.Page p, String t, String a) {
        if (p == null) {
            return false;
        }
        String pt = norm(p.title);
        String qt = norm(t);
        return pt.length() > 0 && pt.equals(qt);
    }

    private static String norm(String s) {
        return s == null ? "" : s.replace('\u3000', ' ').trim().toLowerCase();
    }

    private int indexOfPage(String t, String a) {
        for (int i = 0; i < pages.size(); i++) {
            if (matches(pages.get(i), t, a)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 换歌后定位到正在播的那张卡：队列里有同名的就翻到它，
     * 对不上（比如跑跑桌面宿主给的队列歌名/歌手和会话里正在播的对不上）就丢掉队列，
     * 直接按当前元数据建一张卡——否则专辑舞台会一直停在队列第一张，显示成第一首的信息。
     */
    private void recalcPlayingPage(boolean pushViews) {
        if (pages.isEmpty()) {
            playingPage = 0;
            return;
        }
        boolean hasMeta = title.length() > 0 || artist.length() > 0;
        if (!hasMeta) {
            if (playingPage >= pages.size()) {
                playingPage = 0;
            }
            if (pushViews) {
                pushPages();
            }
            return;
        }
        int idx = indexOfPage(title, artist);
        if (idx >= 0) {
            playingPage = idx;
            applyMetaToCurrentPage(false);
            applyArtToPlayingPage();
            if (pushViews) {
                pushPages();
            }
            return;
        }
        buildPagesFromMetadata();
        applyArtToPlayingPage();
        if (pushViews) {
            pushPages();
        }
    }

    private void applyQueue(List<MediaSession.QueueItem> q) {
        List<LyricView.Page> list = new ArrayList<LyricView.Page>();
        if (q != null && !q.isEmpty()) {
            for (int i = 0; i < q.size() && list.size() < 40; i++) {
                MediaSession.QueueItem it = q.get(i);
                if (it == null) {
                    continue;
                }
                android.media.MediaDescription d = it.getDescription();
                if (d == null) {
                    continue;
                }
                LyricView.Page p = new LyricView.Page();
                p.title = nz(d.getTitle());
                p.sub = nz(d.getSubtitle());
                Uri u = d.getIconUri();
                if (u != null) {
                    p.key = u.toString();
                }
                try {
                    Bitmap b = d.getIconBitmap();
                    if (b != null) {
                        p.cover = scaleDown(b, 640);
                    }
                } catch (Throwable ignored) {
                }
                list.add(p);
            }
        }
        if (list.isEmpty()) {
            buildPagesFromMetadata();
            for (int i = 0; i < allViews().size(); i++) {
                allViews().get(i).setPages(pages, playingPage);
            }
            return;
        }
        pages.clear();
        pages.addAll(list);
        recalcPlayingPage(true);
        loadCovers();
    }

    // ---------------- 歌词来源 ----------------
    // 1.85 起：只读播放器自己塞进 MediaSession 的歌词（MATCH_SESSION_LYRICS），不再联网匹配。
    // 搜索逻辑（LyricWeb）已移除；未带歌词的播放器只会显示歌名/歌手，不显示歌词。

    private static final String[] LRC_STRING_KEYS = {
            "android.media.metadata.LYRIC",
            "android.media.metadata.LYRICS",
            "com.carhome.leap.netease.LYRICS"
    };

    private static final String[] LRC_BUNDLE_KEYS = {
            "com.carhome.media.LUNA_LYRICS",
            "com.carhome.media.KUWO_LYRICS",
            "com.carhome.media.KUGOU_LYRICS",
            "com.carhome.media.QQMUSIC_LYRICS"
    };

    /** 从 MediaMetadata 里找整首 LRC：普通字符串键 +（尽力）子 Bundle 键两种形态都认。 */
    private String findLrcText(MediaMetadata m) {
        // 1) 普通字符串键：平台公开 API 直接读
        for (int i = 0; i < LRC_STRING_KEYS.length; i++) {
            try {
                String v = m.getString(LRC_STRING_KEYS[i]);
                if (v != null && v.length() > 0) {
                    Log.d("C11Lyric", "lrc source: string key " + LRC_STRING_KEYS[i] + " len=" + v.length());
                    return v;
                }
            } catch (Throwable ignored) {
            }
        }
        // 1.5) 兜底：有的播放器把歌词放在自定义键里，keySet() + getString 逐个翻一遍，
        //      谁的值像 LRC（带 [mm:ss] 时间标签）就当歌词用。只依赖公开 API。
        String scanned = scanLrcInKeys(m);
        if (scanned != null) {
            Log.d("C11Lyric", "lrc source: scanned keySet len=" + scanned.length());
            return scanned;
        }
        // 2) extra 子 Bundle（com.carhome.media.*_LYRICS）：平台 MediaMetadata 没有公开的
        //    extras 读取口，反射拿内部 Bundle 是尽力而为，拿不到就只认字符串键
        Bundle ex = extrasOf(m);
        if (ex == null) {
            return null;
        }
        for (int i = 0; i < LRC_STRING_KEYS.length; i++) {
            try {
                Object v = ex.get(LRC_STRING_KEYS[i]);
                if (v instanceof String && ((String) v).length() > 0) {
                    Log.d("C11Lyric", "lrc source: extra string " + LRC_STRING_KEYS[i] + " len=" + ((String) v).length());
                    return (String) v;
                }
                if (v instanceof Bundle) {
                    String c = lrcFromBundle((Bundle) v);
                    if (c != null) {
                        Log.d("C11Lyric", "lrc source: extra bundle " + LRC_STRING_KEYS[i] + " len=" + c.length());
                        return c;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        for (int i = 0; i < LRC_BUNDLE_KEYS.length; i++) {
            try {
                Object v = ex.get(LRC_BUNDLE_KEYS[i]);
                if (v instanceof Bundle) {
                    String c = lrcFromBundle((Bundle) v);
                    if (c != null) {
                        Log.d("C11Lyric", "lrc source: extra bundle " + LRC_BUNDLE_KEYS[i] + " len=" + c.length());
                        return c;
                    }
                } else if (v instanceof String && ((String) v).indexOf('[') >= 0) {
                    Log.d("C11Lyric", "lrc source: extra string " + LRC_BUNDLE_KEYS[i] + " len=" + ((String) v).length());
                    return (String) v;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** 在 MediaMetadata 的全部键里找“像 LRC 的字符串”（不少车机版音乐 APP 用自定义键放歌词）。 */
    private String scanLrcInKeys(MediaMetadata m) {
        try {
            StringBuilder dbg = new StringBuilder();
            String found = null;
            for (String k : m.keySet()) {
                String v = null;
                try {
                    v = m.getString(k);
                } catch (Throwable ignored) {
                }
                if (v == null) {
                    continue;
                }
                if (dbg.length() < 400) {
                    String sv = v.length() > 48 ? v.substring(0, 48) : v;
                    dbg.append(k).append("=(").append(v.length()).append(")").append(sv.replace('\n', ' ')).append(" ; ");
                }
                if (found == null && looksLikeLrc(v)) {
                    found = v;
                }
            }
            Log.d("C11Lyric", "metadata strings: " + dbg);
            return found;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 判断一段文本是不是 LRC：至少两行带 [mm:ss] 时间标签。 */
    private static boolean looksLikeLrc(String v) {
        if (v == null || v.length() < 12 || v.indexOf('[') < 0) {
            return false;
        }
        int lines = 0;
        int i = 0;
        while (i < v.length()) {
            int nl = v.indexOf('\n', i);
            if (nl < 0) {
                nl = v.length();
            }
            int b = v.indexOf('[', i);
            if (b >= 0 && b + 5 < nl && Character.isDigit(v.charAt(b + 1)) && Character.isDigit(v.charAt(b + 2))
                    && v.charAt(b + 3) == ':') {
                lines++;
                if (lines >= 2) {
                    return true;
                }
            }
            i = nl + 1;
        }
        return false;
    }

    /** 尽力拿 MediaMetadata 里的原始 extras Bundle（失败返回 null，不影响只用字符串键的场景）。 */
    private Bundle extrasOf(MediaMetadata m) {
        try {
            java.lang.reflect.Field f = MediaMetadata.class.getDeclaredField("mBundle");
            f.setAccessible(true);
            Object o = f.get(m);
            if (o instanceof Bundle) {
                return (Bundle) o;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private String lrcFromBundle(Bundle b) {
        try {
            String format = b.getString("format");
            String content = b.getString("content");
            if (content == null || content.length() == 0) {
                return null;
            }
            if (format == null || format.length() == 0 || "lrc".equalsIgnoreCase(format)) {
                return content;
            }
            // krc 等其它格式暂不解析
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ---------------- 进度 ----------------

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!running) {
                return;
            }
            long pos = currentPosMs();
            long dur = durationMs();
            boolean pl = false;
            if (st != null) {
                pl = st.getState() == PlaybackState.STATE_PLAYING;
            }
            for (int i = 0; i < allViews().size(); i++) {
                allViews().get(i).setProgress(pos, dur, pl);
            }
            main.postDelayed(this, 80L);
        }
    };

    private long currentPosMs() {
        if (st == null) {
            return 0L;
        }
        long pos = st.getPosition();
        if (st.getState() == PlaybackState.STATE_PLAYING) {
            long dt = SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime();
            if (dt > 0) {
                pos += (long) (dt * st.getPlaybackSpeed());
            }
        }
        long dur = durationMs();
        if (dur > 0 && pos > dur) {
            pos = dur;
        }
        if (pos < 0) {
            pos = 0;
        }
        return pos;
    }

    private long durationMs() {
        if (md == null) {
            return 0L;
        }
        try {
            return md.getLong(MediaMetadata.METADATA_KEY_DURATION);
        } catch (Throwable t) {
            return 0L;
        }
    }

    private void updateHint() {
        if (noAccess) {
            hint = "需要「通知使用权」：回主界面「1. 常规设置」点「获取USB调试权限」即可一并开好";
        } else if (active == null) {
            hint = "等待播放…";
        } else {
            hint = "";
        }
        for (int i = 0; i < allViews().size(); i++) {
            allViews().get(i).setHint(hint);
        }
    }

    // ---------------- 封面加载 ----------------

    private void loadCovers() {
        for (int i = 0; i < pages.size(); i++) {
            final LyricView.Page p = pages.get(i);
            if (p.cover != null) {
                continue;
            }
            if (p.key == null || p.key.length() == 0) {
                continue;
            }
            Bitmap cached = coverCache.get(p.key);
            if (cached != null) {
                p.cover = cached;
                continue;
            }
            if (coverFailed.contains(p.key) || coverLoading.contains(p.key)) {
                continue;
            }
            coverLoading.add(p.key);
            final String key = p.key;
            worker.execute(new Runnable() {
                @Override
                public void run() {
                    Bitmap b = null;
                    try {
                        b = decodeCover(Uri.parse(key), 640);
                    } catch (Throwable ignored) {
                    }
                    coverLoading.remove(key);
                    if (b == null) {
                        coverFailed.add(key);
                        return;
                    }
                    if (coverCache.size() > 48) {
                        coverCache.clear();
                    }
                    coverCache.put(key, b);
                    final Bitmap fb = b;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            for (int j = 0; j < pages.size(); j++) {
                                if (key.equals(pages.get(j).key)) {
                                    pages.get(j).cover = fb;
                                    pages.get(j).tint = 0;
                                }
                            }
                            for (int j = 0; j < allViews().size(); j++) {
                                allViews().get(j).applyCover(key, fb);
                            }
                        }
                    });
                }
            });
        }
    }

    private Bitmap decodeCover(Uri uri, int max) {
        InputStream in = null;
        java.net.HttpURLConnection hc = null;
        try {
            String scheme = uri.getScheme();
            if ("http".equals(scheme) || "https".equals(scheme)) {
                // 播放器只给在线封面 URL（酷狗/酷我一类）：直接 HTTP 拉图
                hc = (java.net.HttpURLConnection) new java.net.URL(uri.toString()).openConnection();
                hc.setConnectTimeout(6000);
                hc.setReadTimeout(8000);
                hc.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12)");
                if (hc.getResponseCode() != 200) {
                    return null;
                }
                in = hc.getInputStream();
            } else if (scheme != null && !"content".equals(scheme) && !"file".equals(scheme)
                    && !"android.resource".equals(scheme)) {
                return null;
            } else {
                in = getContentResolver().openInputStream(uri);
            }
            if (in == null) {
                return null;
            }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 8 * 1024 * 1024) {
                    return null;
                }
                bo.write(buf, 0, n);
            }
            byte[] data = bo.toByteArray();
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            int w = o.outWidth;
            int h = o.outHeight;
            if (w <= 0 || h <= 0) {
                return null;
            }
            int sample = 1;
            while (w / sample > max || h / sample > max) {
                sample *= 2;
            }
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(data, 0, data.length, o2);
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static Bitmap scaleDown(Bitmap b, int max) {
        if (b == null) {
            return null;
        }
        try {
            int w = b.getWidth();
            int h = b.getHeight();
            int m = Math.max(w, h);
            if (m <= max) {
                return b;
            }
            float k = max / (float) m;
            return Bitmap.createScaledBitmap(b, Math.max(1, (int) (w * k)), Math.max(1, (int) (h * k)), true);
        } catch (Throwable t) {
            return b;
        }
    }

    // ---------------- 通知 ----------------

    private void startForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) {
                    NotificationChannel ch = new NotificationChannel(CHANNEL,
                            "副屏歌词", NotificationManager.IMPORTANCE_MIN);
                    ch.setShowBadge(false);
                    nm.createNotificationChannel(ch);
                }
            }
            Intent open = new Intent(this, MainActivity.class);
            PendingIntent pi = PendingIntent.getActivity(this, 1, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(this, CHANNEL)
                    .setContentTitle("副屏歌词运行中")
                    .setContentText("正在监听播放中的音乐")
                    .setSmallIcon(R.drawable.ic_launcher)
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .build();
            startForeground(0x4C5252, n);
        } catch (Throwable ignored) {
        }
    }

    private void toast(String s) {
        try {
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }
}
