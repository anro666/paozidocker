package com.c11.dock;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.ArrayList;
import java.util.List;

/**
 * 副屏歌词舞台：三种效果共用一套数据。
 *
 * — STYLE_STAGE（专辑舞台）：深色底，左边是播放队列的专辑卡片（横向拖动翻页），右边滚动歌词；
 * — STYLE_AMBIENT（氛围歌词）：整屏从封面取色的暖色氛围底 + 扩散的同心圆环，中间一行白色大字歌词；
 * — STYLE_PAPER（纸感跳动）：浅色纸感底 + 手写体，当前句逐词错落弹跳入场。
 *
 * 纯 Canvas 自绘，不依赖任何第三方库。
 */
public class LyricView extends View {

    static final int STYLE_STAGE = 0;
    static final int STYLE_AMBIENT = 1;
    static final int STYLE_PAPER = 2;

    static String styleName(int style) {
        if (style == STYLE_AMBIENT) {
            return "氛围歌词";
        }
        if (style == STYLE_PAPER) {
            return "纸感跳动";
        }
        return "专辑舞台";
    }

    /** 一张专辑卡片（对应播放队列里的一首歌）。 */
    static final class Page {
        String title = "";
        String sub = "";
        String key = "";
        Bitmap cover;
        int tint;
    }

    private static final int C_BG_TOP = 0xFF111722;
    private static final int C_BG_BOT = 0xFF07090D;
    private static final int C_FG = 0xFFEAF0F7;
    private static final int C_DIM = 0xFF8A95A5;
    private static final int C_ACCENT = 0xFF19BEFF;
    private static final int C_CARD = 0xFF1A2230;
    private static final int C_BORDER = 0x33FFFFFF;
    private static final int C_BAR = 0xFF1F2732;
    private static final int C_DEFAULT_TINT = 0xFFC97257;
    private static final int C_INK = 0xFF202522;
    private static final int C_INK_DIM = 0xFF8B958C;

    private final TextPaint pText = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBg2 = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pCard = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBorder = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBitmap = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint pBar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF tmpRect = new RectF();
    private final Rect srcRect = new Rect();
    private final Rect dstRect = new Rect();
    private final Typeface lightFace = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private final Typeface boldFace = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface paperFace = Typeface.create("casual", Typeface.NORMAL);

    // ---- 数据 ----
    private int style = STYLE_STAGE;
    private String title = "";
    private String artist = "";
    private String appLabel = "";
    private String hint = "";
    private Lyric lyric;
    private long posMs;
    /** posMs 写入时刻（uptimeMillis）；绘制时按帧时钟外推，做到 60fps 的平滑推进，不等 ticker。 */
    private long posStamp;
    /** onDraw 里按帧时钟插值后的播放位置（供逐字进度 / 进度条用）。 */
    private long drawPos;
    private long durMs;
    private boolean playing;
    private final List<Page> pages = new ArrayList<Page>();

    // ---- 歌词滚动动画 ----
    private int curLine = -2;
    private float smoothLine = -1f;
    private float animFrom;
    private float animTo;
    private long animStart;
    private long animDur = 260L;
    /** 当前句切换时刻：氛围/纸感风格的入场动画基准。 */
    private long lineChangeAt;

    // ---- 专辑卡片翻页 ----
    private int pageIndex;
    private float dragFrac;
    private float downX;
    private boolean dragging;
    private ValueAnimator snapAnim;

    // ---- 退出按钮（悬浮窗全屏覆盖时必须留一个能点出来的出口） ----
    private Runnable onExit;
    private boolean exitDown;
    private boolean exitPressed;
    private final RectF exitHit = new RectF();
    private Runnable onStyle;
    private boolean styleDown;
    private boolean stylePressed;
    private final RectF styleHit = new RectF();
    private PageSwipe onPageSwipe;
    /** 控制条「上一首 / 下一首」按钮的回调（dir 同 PageSwipe：+1 下一首 / -1 上一首）。 */
    private PageSwipe onSkip;
    /** 控制条中间「播放 / 暂停」图标按钮的回调。 */
    private Runnable onPlayToggle;
    private boolean ctrlDown;
    private boolean ctrlIn;
    private int ctrlPressed;   // 0 无，-1 上一首，+1 下一首，2 播放/暂停
    private final RectF ctrlPrevHit = new RectF();
    private final RectF ctrlPlayHit = new RectF();
    private final RectF ctrlNextHit = new RectF();
    private final Path pIcon = new Path();
    private final Paint pIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // ---- 沉浸模式：点空白处切换，隐藏底部播放控制条 + 右上角「效果 / 退出」，8 秒无操作自动进入 ----
    private boolean immersive;
    private boolean blankDown;
    private float blankDownX;
    private float blankDownY;
    private static final long AUTO_IMMERSIVE_MS = 8000L;
    private final Runnable autoImmersive = new Runnable() {
        @Override
        public void run() {
            if (!immersive && isAttachedToWindow()) {
                immersive = true;
                resetCtrl();
                blankDown = false;
                invalidate();
            }
        }
    };

    /** 专辑卡片被拖过一页：dir = +1 下一首 / -1 上一首（由外面去通知播放器切歌）。 */
    interface PageSwipe {
        void onPageSwipe(int dir);
    }

    void setOnPageSwipe(PageSwipe l) {
        onPageSwipe = l;
    }

    /** 「上一首 / 下一首」按钮；传 null 则不画这两个按钮。 */
    void setOnSkip(PageSwipe l) {
        onSkip = l;
        resetCtrl();
        invalidate();
    }

    /** 中间「播放 / 暂停」图标按钮；传 null 则不显示。 */
    void setOnPlayToggle(Runnable r) {
        onPlayToggle = r;
        resetCtrl();
        invalidate();
    }

    private void resetCtrl() {
        ctrlDown = false;
        ctrlIn = false;
        ctrlPressed = 0;
    }
    private final Paint pExitBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pExitBorder = new Paint(Paint.ANTI_ALIAS_FLAG);

    // ---- 缓存 ----
    private float bgW;
    private float bgH;
    private LinearGradient ambShader;
    private int ambW;
    private int ambH;
    private int ambBase;
    private LinearGradient paperShader;
    private int paperW;
    private int paperH;

    public LyricView(Context c) {
        super(c);
        setFocusable(false);
        setClickable(false);
    }

    // ---------------- 外部更新 ----------------

    void setStyle(int s) {
        style = s;
        invalidate();
    }

    void setTrack(String t, String a, String app) {
        title = t == null ? "" : t;
        artist = a == null ? "" : a;
        appLabel = app == null ? "" : app;
        hint = "";
        invalidate();
    }

    void setLyric(Lyric l) {
        lyric = l;
        curLine = -2;
        smoothLine = -1f;
        animStart = 0;
        animFrom = 0;
        animTo = 0;
        lineChangeAt = 0;
        invalidate();
    }

    void setPages(List<Page> list, int index) {
        cancelSnap();
        pages.clear();
        if (list != null) {
            pages.addAll(list);
        }
        if (index < 0) {
            index = 0;
        }
        if (index >= pages.size()) {
            index = Math.max(0, pages.size() - 1);
        }
        pageIndex = index;
        dragFrac = 0f;
        invalidate();
    }

    /** 异步封面加载回来：按缓存键回填到对应页。 */
    void applyCover(String key, Bitmap b) {
        if (key == null || b == null) {
            return;
        }
        for (int i = 0; i < pages.size(); i++) {
            Page p = pages.get(i);
            if (key.equals(p.key)) {
                p.cover = b;
                p.tint = 0;
            }
        }
        invalidate();
    }

    void setProgress(long pos, long dur, boolean isPlaying) {
        posMs = pos < 0 ? 0 : pos;
        posStamp = SystemClock.uptimeMillis();
        durMs = dur < 0 ? 0 : dur;
        playing = isPlaying;
        if (lyric != null && !lyric.isEmpty()) {
            int idx = lyric.indexAt(posMs);
            if (idx != curLine) {
                curLine = idx;
                lineChangeAt = SystemClock.uptimeMillis();
                if (smoothLine < -0.5f) {
                    smoothLine = idx;
                    animFrom = idx;
                    animTo = idx;
                    animStart = 0;
                } else {
                    animFrom = smoothLine;
                    animTo = idx;
                    animStart = SystemClock.uptimeMillis();
                    animDur = 260L;
                }
            }
        }
        invalidate();
    }

    void setHint(String h) {
        hint = h == null ? "" : h;
        invalidate();
    }

    /** 右上角「× 退出」按钮的点击回调；传 null 则不显示按钮（也不拦截触摸）。 */
    void setOnExit(Runnable r) {
        onExit = r;
        exitDown = false;
        exitPressed = false;
        invalidate();
    }

    /** 右上角「效果 · xxx」按钮的点击回调：点一下换下一种显示效果。 */
    void setOnStyle(Runnable r) {
        onStyle = r;
        styleDown = false;
        stylePressed = false;
        invalidate();
    }

    // ---------------- 沉浸模式 ----------------

    /**
     * 沉浸：只留歌词/卡片本体，隐藏底部「上一首 / 播放暂停 / 下一首」控制条和右上角「效果 · xxx / × 退出」。
     * 点一下空白处切换；显示状态下 8 秒没有操作自动进入（固定值，不做成设置项）。
     */
    void setImmersive(boolean on) {
        if (immersive == on) {
            return;
        }
        immersive = on;
        blankDown = false;
        resetCtrl();
        exitDown = false;
        exitPressed = false;
        styleDown = false;
        stylePressed = false;
        if (on) {
            removeCallbacks(autoImmersive);
        } else {
            armAutoImmersive();
        }
        invalidate();
    }

    boolean isImmersive() {
        return immersive;
    }

    /** 重新开始数 8 秒。 */
    private void armAutoImmersive() {
        removeCallbacks(autoImmersive);
        if (isAttachedToWindow()) {
            postDelayed(autoImmersive, AUTO_IMMERSIVE_MS);
        }
    }

    /** 点空白处：沉浸中就唤出控制条并重新计时，没沉浸就直接进入沉浸。 */
    private void onBlankTap() {
        if (immersive) {
            immersive = false;
            invalidate();
            armAutoImmersive();
        } else {
            removeCallbacks(autoImmersive);
            immersive = true;
            invalidate();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        armAutoImmersive();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(autoImmersive);
    }

    // ---------------- 触摸 ----------------
    // 全屏悬浮窗默认会盖住下面所有应用，所以这里只接管两类触摸：
    //   1) 右上角「× 退出」按钮；
    //   2) 专辑舞台效果下、左侧卡片区域的横向滑动（翻页）。
    // 其他位置的 ACTION_DOWN 一律返回 false，系统会把点击继续派发给下层窗口，相当于“点透”。

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        float x = ev.getX();
        float y = ev.getY();
        boolean hasExit = onExit != null;
        if (hasExit) {
            exitRect(exitHit);
        }
        if (action == MotionEvent.ACTION_DOWN) {
            exitDown = false;
            exitPressed = false;
            styleDown = false;
            stylePressed = false;
            resetCtrl();
            blankDown = false;
            if (!immersive) {
                armAutoImmersive();
            }
            if (!immersive && hasExit && exitHit.contains(x, y)) {
                exitDown = true;
                exitPressed = true;
                invalidate();
                return true;
            }
            if (!immersive && onStyle != null) {
                styleRect(styleHit);
                if (styleHit.contains(x, y)) {
                    styleDown = true;
                    stylePressed = true;
                    invalidate();
                    return true;
                }
            }
            if (!immersive && (onSkip != null || onPlayToggle != null)) {
                ctrlRects(ctrlPrevHit, ctrlPlayHit, ctrlNextHit);
                int id = 0;
                if (onSkip != null && ctrlPrevHit.contains(x, y)) {
                    id = -1;
                } else if (onPlayToggle != null && ctrlPlayHit.contains(x, y)) {
                    id = 2;
                } else if (onSkip != null && ctrlNextHit.contains(x, y)) {
                    id = 1;
                }
                if (id != 0) {
                    ctrlDown = true;
                    ctrlIn = true;
                    ctrlPressed = id;
                    invalidate();
                    return true;
                }
            }
            blankDown = true;
            blankDownX = x;
            blankDownY = y;
            if (style == STYLE_STAGE && pages.size() > 1 && x <= panelLeft()) {
                cancelSnap();
                downX = x;
                dragging = false;
            }
            return true;
        }
        if (exitDown) {
            if (action == MotionEvent.ACTION_MOVE) {
                boolean now = exitHit.contains(x, y);
                if (now != exitPressed) {
                    exitPressed = now;
                    invalidate();
                }
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                boolean fire = exitHit.contains(x, y);
                exitDown = false;
                exitPressed = false;
                invalidate();
                if (fire && onExit != null) {
                    onExit.run();
                }
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                exitDown = false;
                exitPressed = false;
                invalidate();
                return true;
            }
        }
        if (styleDown) {
            if (action == MotionEvent.ACTION_MOVE) {
                boolean now = styleHit.contains(x, y);
                if (now != stylePressed) {
                    stylePressed = now;
                    invalidate();
                }
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                boolean fire = styleHit.contains(x, y);
                styleDown = false;
                stylePressed = false;
                invalidate();
                if (fire && onStyle != null) {
                    onStyle.run();
                }
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                styleDown = false;
                stylePressed = false;
                invalidate();
                return true;
            }
        }
        if (ctrlDown) {
            RectF hit = ctrlHit(ctrlPressed);
            if (action == MotionEvent.ACTION_MOVE) {
                boolean now = hit.contains(x, y);
                if (now != ctrlIn) {
                    ctrlIn = now;
                    invalidate();
                }
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                boolean fire = hit.contains(x, y);
                int id = ctrlPressed;
                resetCtrl();
                invalidate();
                if (fire) {
                    if (id == 2 && onPlayToggle != null) {
                        onPlayToggle.run();
                    } else if ((id == 1 || id == -1) && onSkip != null) {
                        onSkip.onPageSwipe(id);
                    }
                }
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                resetCtrl();
                invalidate();
                return true;
            }
        }
        if (blankDown) {
            if (action == MotionEvent.ACTION_MOVE) {
                float slop = 12f * exitUnit();
                if (Math.abs(x - blankDownX) > slop || Math.abs(y - blankDownY) > slop) {
                    // 划动了：不算「点空白」，后面交给专辑卡片拖动处理
                    blankDown = false;
                }
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                blankDown = false;
                onBlankTap();
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                blankDown = false;
                return true;
            }
            return true;
        }
        if (style != STYLE_STAGE || pages.size() <= 1) {
            return false;
        }
        switch (action) {
            case MotionEvent.ACTION_MOVE: {
                float dx = ev.getX() - downX;
                if (!dragging && Math.abs(dx) > 12f) {
                    dragging = true;
                }
                if (dragging) {
                    float stride = stride();
                    if (stride > 0) {
                        dragFrac = -dx / stride;
                    }
                    // 两端拖出去给阻力
                    if (pageIndex + dragFrac < 0f && dragFrac < 0f) {
                        dragFrac = dragFrac * 0.25f;
                    }
                    if (pageIndex + dragFrac > pages.size() - 1 && dragFrac > 0f) {
                        dragFrac = dragFrac * 0.25f;
                    }
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!dragging) {
                    return true;
                }
                dragging = false;
                int fromIdx = pageIndex;
                int target = pageIndex;
                if (dragFrac > 0.22f) {
                    target = Math.min(pages.size() - 1, pageIndex + 1);
                } else if (dragFrac < -0.22f) {
                    target = Math.max(0, pageIndex - 1);
                }
                snapTo(target);
                if (target != fromIdx && onPageSwipe != null) {
                    onPageSwipe.onPageSwipe(target > fromIdx ? 1 : -1);
                }
                return true;
            }
            default:
                return false;
        }
    }

    private void cancelSnap() {
        if (snapAnim != null) {
            ValueAnimator a = snapAnim;
            snapAnim = null;
            a.cancel();
        }
    }

    private void snapTo(final int target) {
        cancelSnap();
        final float from = dragFrac;
        final float to = target - pageIndex;
        if (Math.abs(to - from) < 0.002f) {
            pageIndex = target;
            dragFrac = 0f;
            invalidate();
            return;
        }
        ValueAnimator a = ValueAnimator.ofFloat(from, to);
        a.setDuration((long) Math.max(120, 240 * Math.abs(to - from)));
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator an) {
                dragFrac = (Float) an.getAnimatedValue();
                invalidate();
            }
        });
        final ValueAnimator me = a;
        a.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator anim) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator anim) {
                if (snapAnim == me) {
                    snapAnim = null;
                }
                if (!cancelled) {
                    pageIndex = target;
                    dragFrac = 0f;
                    invalidate();
                }
            }
        });
        snapAnim = a;
        a.start();
    }

    // ---------------- 尺寸派生量 ----------------

    private float hScale() {
        return Math.max(0.5f, Math.min(getHeight() / 720f, getWidth() / 720f * 2f));
    }

    private float cardSize() {
        int w = getWidth();
        int h = getHeight();
        float s = hScale();
        return Math.min(h * 0.55f, w * 0.30f - 20 * s);
    }

    private float stride() {
        return cardSize() * 1.16f;
    }

    private float cardCx() {
        float s = hScale();
        return 42 * s + cardSize() * 0.5f;
    }

    private float cardCy() {
        return getHeight() * 0.40f;
    }

    private float panelLeft() {
        float s = hScale();
        return cardCx() + cardSize() * 0.5f + 44 * s;
    }

    private float panelRight() {
        return getWidth() - 42 * hScale();
    }

    private int shownPage() {
        if (pages.isEmpty()) {
            return -1;
        }
        return clamp(Math.round(pageIndex + dragFrac), 0, pages.size() - 1);
    }

    // ---------------- 绘制入口 ----------------

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        drawPos = posMs;
        if (playing) {
            long d = now - posStamp;
            if (d > 0 && d < 2000L) {
                drawPos += d;
            }
            if (durMs > 0 && drawPos > durMs) {
                drawPos = durMs;
            }
        }
        float s = hScale();
        if (style == STYLE_AMBIENT) {
            drawAmbient(c, w, h, s);
        } else if (style == STYLE_PAPER) {
            drawPaper(c, w, h, s);
        } else {
            drawStage(c, w, h, s);
        }
        if (!immersive) {
            drawControls(c, w, h, s);
            drawExit(c, w, h);
        }
        // 播放中且有歌词：逐字点亮 / 滚动是连续动画，自己按帧驱动重绘，
        // 不再依赖 LyricService 每 80ms 推一次进度（那样只有 12fps，看起来一格一格跳）。
        if (playing && style == STYLE_STAGE && lyric != null && !lyric.isEmpty()
                && isAttachedToWindow() && getWindowVisibility() == View.VISIBLE) {
            postInvalidateOnAnimation();
        }
    }

    // ---------------- 退出按钮 ----------------

    /** 按钮的尺寸单位：主屏用屏幕密度，副屏兼顾画布缩放，保证两种屏上都点得到。 */
    private float exitUnit() {
        float d = getResources().getDisplayMetrics().density;
        return Math.max(d, hScale() * 0.92f);
    }

    /** 按钮占据的矩形：右上角圆角胶囊。 */
    private void exitRect(RectF out) {
        float u = exitUnit();
        float m = 14f * u;
        float hgt = 40f * u;
        float wid = 96f * u;
        out.set(getWidth() - m - wid, m, getWidth() - m, m + hgt);
    }

    /** 按钮左侧要留出的避让宽度（给右上角的音源文字 / 小封面让位）。 */
    private float exitReserve() {
        if (immersive) {
            return 0f;
        }
        float u = exitUnit();
        float w = 0f;
        if (onStyle != null) {
            w += 10f * u + styleWidth() + 10f * u;
        }
        if (onExit != null) {
            w += 10f * u + 96f * u + 14f * u;
        }
        return w;
    }

    private String styleLabel() {
        return "效果 · " + styleName(style);
    }

    private float styleWidth() {
        pText.setTypeface(boldFace);
        pText.setTextSize(18f * exitUnit());
        return pText.measureText(styleLabel()) + 30f * exitUnit();
    }

    /** 「效果」按钮：排在退出按钮左边。 */
    private void styleRect(RectF out) {
        float u = exitUnit();
        float m = 14f * u;
        float gap = 10f * u;
        float hgt = 40f * u;
        float right = getWidth() - m - 96f * u - gap;
        float w = styleWidth();
        out.set(right - w, m, right, m + hgt);
    }

    private void drawExit(Canvas c, int w, int h) {
        if (onExit == null && onStyle == null) {
            return;
        }
        boolean light = style == STYLE_PAPER;
        float u = exitUnit();
        float rad = 40f * u * 0.5f;
        Paint.FontMetrics fm = null;
        if (onExit != null) {
            exitRect(exitHit);
            pExitBg.setStyle(Paint.Style.FILL);
            if (light) {
                pExitBg.setColor(exitPressed ? 0xE6202522 : 0xCC202522);
            } else {
                pExitBg.setColor(exitPressed ? 0xE6000000 : 0x8C0B1018);
            }
            c.drawRoundRect(exitHit, rad, rad, pExitBg);
            pExitBorder.setStyle(Paint.Style.STROKE);
            pExitBorder.setStrokeWidth(Math.max(1f, u * 1.1f));
            pExitBorder.setColor(light ? 0x55202522 : 0x59FFFFFF);
            c.drawRoundRect(exitHit, rad, rad, pExitBorder);

            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTypeface(boldFace);
            pText.setTextSize(19f * u);
            pText.setColor(0xFFFFFFFF);
            pText.setAlpha(255);
            fm = pText.getFontMetrics();
            float ty = exitHit.centerY() - (fm.ascent + fm.descent) * 0.5f;
            c.drawText("× 退出", exitHit.centerX(), ty, pText);
            pText.setTextAlign(Paint.Align.LEFT);
        }

        if (onStyle != null) {
            styleRect(styleHit);
            float srad = styleHit.height() * 0.5f;
            pExitBg.setStyle(Paint.Style.FILL);
            if (light) {
                pExitBg.setColor(stylePressed ? 0xE6202522 : 0xCC202522);
            } else {
                pExitBg.setColor(stylePressed ? 0xE6000000 : 0x8C0B1018);
            }
            c.drawRoundRect(styleHit, srad, srad, pExitBg);
            pExitBorder.setColor(light ? 0x55202522 : 0x59FFFFFF);
            c.drawRoundRect(styleHit, srad, srad, pExitBorder);
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTypeface(boldFace);
            pText.setTextSize(18f * exitUnit());
            pText.setColor(0xFFFFFFFF);
            pText.setAlpha(255);
            Paint.FontMetrics sfm = pText.getFontMetrics();
            float sty = styleHit.centerY() - (sfm.ascent + sfm.descent) * 0.5f;
            c.drawText(styleLabel(), styleHit.centerX(), sty, pText);
            pText.setTextAlign(Paint.Align.LEFT);
        }
    }

    // ---------------- 效果 0：专辑舞台 ----------------

    private void drawStage(Canvas c, int w, int h, float s) {
        ensureBg(w, h);
        c.drawRect(0, 0, w, h, pBg);

        // 右上角音源
        if (appLabel.length() > 0) {
            pText.setTextAlign(Paint.Align.RIGHT);
            pText.setTypeface(lightFace);
            pText.setTextSize(15 * s);
            pText.setColor(0x66FFFFFF);
            c.drawText(appLabel, w - 40 * s - exitReserve(), 42 * s, pText);
            pText.setTextAlign(Paint.Align.LEFT);
        }

        // 专辑卡片（横向层叠翻页）
        float size = cardSize();
        float cx = cardCx();
        float cy = cardCy();
        int lo = Math.max(0, (int) Math.floor(pageIndex + dragFrac) - 1);
        int hi = Math.min(pages.size() - 1, (int) Math.ceil(pageIndex + dragFrac) + 1);
        // 静止时只画当前这一张卡片（队列里相邻歌曲封面常常一样，并排画出来像“两个专辑”）；
        // 手指拖动 / 吸附动画中才把前后两张带出来，滑动过程能看到下一张从旁边滑进来。
        boolean moving = Math.abs(dragFrac) > 0.001f;
        for (int i = lo; i <= hi; i++) {
            if (!moving && i != pageIndex) {
                continue;
            }
            float off = i - pageIndex - dragFrac;
            drawCard(c, pages.get(i), off, cx, cy, size, s);
        }

        // 卡片下方：当前页标题 / 歌手 + 分页点
        if (!pages.isEmpty()) {
            Page pg = pages.get(shownPage());
            float ty = cy + size * 0.5f + 34 * s;
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTypeface(boldFace);
            pText.setTextSize(23 * s);
            pText.setColor(C_FG);
            c.drawText(fit(pText, pg.title, size * 1.15f + 80 * s), cx, ty, pText);
            if (pg.sub.length() > 0) {
                pText.setTypeface(lightFace);
                pText.setTextSize(16 * s);
                pText.setColor(C_DIM);
                c.drawText(fit(pText, pg.sub, size * 1.15f + 80 * s), cx, ty + 26 * s, pText);
            }
            if (pages.size() > 1) {
                drawDots(c, cx, h - 26 * s, s);
            }
            pText.setTextAlign(Paint.Align.LEFT);
        }

        // 歌词面板
        drawLyricsStage(c, w, h, s);

        // 进度条
        drawProgressStage(c, w, h, s);
    }

    // ---------------- 播放控制条（三种效果共用：上一首 / 播放暂停图标 / 下一首） ----------------

    /** 三个圆钮的命中区：居中排在进度条上方，专辑舞台居中于右侧歌词面板，另两种居中于整屏。 */
    private void ctrlRects(RectF prev, RectF play, RectF next) {
        float s = hScale();
        float cx = controlCx();
        float cy = controlCy();
        float rp = 21f * s;
        float rb = 27f * s;
        float gap = 60f * s;
        prev.set(cx - gap - rp, cy - rp, cx - gap + rp, cy + rp);
        play.set(cx - rb, cy - rb, cx + rb, cy + rb);
        next.set(cx + gap - rp, cy - rp, cx + gap + rp, cy + rp);
    }

    private RectF ctrlHit(int id) {
        if (id == -1) {
            return ctrlPrevHit;
        }
        if (id == 1) {
            return ctrlNextHit;
        }
        return ctrlPlayHit;
    }

    private float controlCx() {
        if (style == STYLE_STAGE) {
            return (panelLeft() + panelRight()) * 0.5f;
        }
        return getWidth() * 0.5f;
    }

    private float controlCy() {
        float s = hScale();
        if (style == STYLE_STAGE) {
            return getHeight() - 46f * s - 74f * s;
        }
        // 氛围 / 纸感：底部细进度线在 h-22s，控制条浮在它上面
        return getHeight() - 64f * s;
    }

    private void drawControls(Canvas c, int w, int h, float s) {
        if (onSkip == null && onPlayToggle == null) {
            return;
        }
        if (style == STYLE_STAGE && panelRight() <= panelLeft() + 40 * s) {
            return;
        }
        boolean light = style == STYLE_PAPER;
        ctrlRects(ctrlPrevHit, ctrlPlayHit, ctrlNextHit);
        if (onSkip != null) {
            drawCtrlBtn(c, ctrlPrevHit, -1, light, s);
            drawCtrlBtn(c, ctrlNextHit, 1, light, s);
        }
        if (onPlayToggle != null) {
            drawCtrlBtn(c, ctrlPlayHit, 2, light, s);
        }
    }

    private void drawCtrlBtn(Canvas c, RectF r, int id, boolean light, float s) {
        boolean pressed = ctrlDown && ctrlIn && ctrlPressed == id;
        float cx = r.centerX();
        float cy = r.centerY();
        float rad = r.width() * 0.5f;

        // 圆底
        pExitBg.setStyle(Paint.Style.FILL);
        if (light) {
            pExitBg.setColor(pressed ? 0xF5FFFFFF : 0xCFFFFFFF);
        } else {
            pExitBg.setColor(pressed ? 0xE60B1018 : (id == 2 ? 0xA60B1018 : 0x730B1018));
        }
        c.drawCircle(cx, cy, rad, pExitBg);
        // 描边
        pExitBorder.setStyle(Paint.Style.STROKE);
        pExitBorder.setStrokeWidth(Math.max(1f, s * 1.2f));
        if (light) {
            pExitBorder.setColor(pressed ? 0x55000000 : 0x2E000000);
        } else {
            pExitBorder.setColor(pressed ? 0xB3FFFFFF : 0x59FFFFFF);
        }
        c.drawCircle(cx, cy, rad - pExitBorder.getStrokeWidth() * 0.5f, pExitBorder);

        // 图标（纯矢量小图形）：上一首 / 下一首 / 播放三角 / 暂停双竖条
        float u = rad * 0.86f;
        pIconPaint.setStyle(Paint.Style.FILL);
        pIconPaint.setColor(light ? 0xFF202522 : 0xFFFFFFFF);
        pIcon.reset();
        if (id == -1) {
            pIcon.addRect(cx - u * 0.66f, cy - u * 0.48f, cx - u * 0.46f, cy + u * 0.48f, Path.Direction.CW);
            pIcon.moveTo(cx - u * 0.38f, cy);
            pIcon.lineTo(cx + u * 0.50f, cy - u * 0.52f);
            pIcon.lineTo(cx + u * 0.50f, cy + u * 0.52f);
            pIcon.close();
        } else if (id == 1) {
            pIcon.addRect(cx + u * 0.46f, cy - u * 0.48f, cx + u * 0.66f, cy + u * 0.48f, Path.Direction.CW);
            pIcon.moveTo(cx + u * 0.38f, cy);
            pIcon.lineTo(cx - u * 0.50f, cy - u * 0.52f);
            pIcon.lineTo(cx - u * 0.50f, cy + u * 0.52f);
            pIcon.close();
        } else if (playing) {
            float bw = u * 0.26f;
            float off = u * 0.28f;
            tmpRect.set(cx - off - bw, cy - u * 0.52f, cx - off, cy + u * 0.52f);
            c.drawRoundRect(tmpRect, bw * 0.45f, bw * 0.45f, pIconPaint);
            tmpRect.set(cx + off, cy - u * 0.52f, cx + off + bw, cy + u * 0.52f);
            c.drawRoundRect(tmpRect, bw * 0.45f, bw * 0.45f, pIconPaint);
        } else {
            pIcon.moveTo(cx - u * 0.36f, cy - u * 0.54f);
            pIcon.lineTo(cx - u * 0.36f, cy + u * 0.54f);
            pIcon.lineTo(cx + u * 0.58f, cy);
            pIcon.close();
        }
        if (id != 2 || !playing) {
            c.drawPath(pIcon, pIconPaint);
        }
    }

    private void ensureBg(int w, int h) {
        if (pBg.getShader() == null || bgW != w || bgH != h) {
            bgW = w;
            bgH = h;
            pBg.setShader(new LinearGradient(0, 0, 0, h,
                    new int[]{C_BG_TOP, C_BG_BOT}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        }
    }

    private void drawCard(Canvas c, Page p, float off, float cx, float cy, float size, float s) {
        float abs = Math.abs(off);
        if (abs > 1.7f) {
            return;
        }
        float scale = 1f - Math.min(0.2f, abs * 0.18f);
        float alpha = Math.max(0f, 1f - abs * 0.55f);
        float x = cx + off * size * 1.16f;
        float half = size * scale * 0.5f;
        float r = 20 * s * scale;
        tmpRect.set(x - half, cy - half, x + half, cy + half);
        clip.reset();
        clip.addRoundRect(tmpRect, r, r, Path.Direction.CW);

        c.save();
        c.clipPath(clip);
        pCard.setColor(C_CARD);
        pCard.setAlpha((int) (255 * alpha));
        c.drawRect(tmpRect, pCard);

        Bitmap bmp = p == null ? null : p.cover;
        if (bmp != null && !bmp.isRecycled()) {
            float bw = bmp.getWidth();
            float bh = bmp.getHeight();
            float dst = half * 2f;
            float k = Math.max(dst / bw, dst / bh);
            float sw = dst / k;
            float sh = dst / k;
            float sx = (bw - sw) * 0.5f;
            float sy = (bh - sh) * 0.5f;
            srcRect.set((int) sx, (int) sy, (int) (sx + sw), (int) (sy + sh));
            dstRect.set((int) (x - half), (int) (cy - half), (int) (x + half), (int) (cy + half));
            pBitmap.setAlpha((int) (255 * alpha));
            c.drawBitmap(bmp, srcRect, dstRect, pBitmap);
        } else {
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTypeface(lightFace);
            pText.setTextSize(size * 0.34f * scale);
            pText.setColor(C_FG);
            pText.setAlpha((int) (255 * 0.22f * alpha));
            c.drawText("♪", x, cy + size * 0.12f * scale, pText);
            pText.setAlpha(255);
            pText.setTextAlign(Paint.Align.LEFT);
        }
        c.restore();

        pBorder.setStyle(Paint.Style.STROKE);
        pBorder.setStrokeWidth(1.5f * s);
        pBorder.setColor(C_BORDER);
        pBorder.setAlpha((int) (255 * alpha * 0.2f + 30));
        c.drawRoundRect(tmpRect, r, r, pBorder);
    }

    private void drawDots(Canvas c, float cx, float y, float s) {
        int n = pages.size();
        int shown = shownPage();
        float gap = 16 * s;
        float total = gap * (n - 1);
        float x = cx - total * 0.5f;
        for (int i = 0; i < n; i++) {
            boolean on = i == shown;
            pDot.setColor(on ? C_ACCENT : 0x55FFFFFF);
            c.drawCircle(x + i * gap, y, (on ? 3.6f : 2.6f) * s, pDot);
        }
    }

    private void drawLyricsStage(Canvas c, int w, int h, float s) {
        float pl = panelLeft();
        float pr = panelRight();
        float cx = (pl + pr) * 0.5f;
        float maxW = Math.max(50 * s, pr - pl);
        float centerY = h * 0.455f;
        float lineH = h * 0.128f;

        boolean noTitle = title.length() == 0 && pages.isEmpty();

        if (noTitle && (lyric == null || lyric.isEmpty())) {
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTypeface(lightFace);
            pText.setTextSize(25 * s);
            pText.setColor(C_DIM);
            c.drawText(hint.length() > 0 ? hint : "等待播放…", cx, centerY, pText);
            pText.setTextAlign(Paint.Align.LEFT);
            return;
        }

        if (lyric == null || lyric.isEmpty()) {
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTypeface(boldFace);
            pText.setTextSize(34 * s);
            pText.setColor(C_FG);
            c.drawText(fit(pText, title, maxW), cx, centerY - 8 * s, pText);
            if (artist.length() > 0) {
                pText.setTypeface(lightFace);
                pText.setTextSize(21 * s);
                pText.setColor(C_DIM);
                c.drawText(fit(pText, artist, maxW), cx, centerY + 34 * s, pText);
            }
            if (hint.length() > 0) {
                pText.setTextSize(16 * s);
                pText.setColor(0x66FFFFFF);
                c.drawText(hint, cx, centerY + 78 * s, pText);
            }
            pText.setTextAlign(Paint.Align.LEFT);
            return;
        }

        // 平滑滚动位置：行号切换时在 260ms 内缓动到位
        if (animStart > 0 && animDur > 0) {
            float t = (SystemClock.uptimeMillis() - animStart) / (float) animDur;
            if (t >= 1f) {
                smoothLine = animTo;
                animStart = 0;
            } else if (t > 0f) {
                float e = 1f - (1f - t) * (1f - t);
                smoothLine = animFrom + (animTo - animFrom) * e;
                postInvalidateOnAnimation();
            }
        }

        int n = lyric.lines.length;
        int base = Math.round(smoothLine);
        pText.setTextAlign(Paint.Align.CENTER);
        for (int i = base - 2; i <= base + 2; i++) {
            if (i < 0 || i >= n) {
                continue;
            }
            float d = Math.abs(i - smoothLine);
            if (d > 2.1f) {
                continue;
            }
            float fade = 1f - Math.min(1f, d / 2.1f);
            fade = fade * fade;
            float hi = Math.max(0f, 1f - d);
            float size = (25f + 13f * hi) * s;
            pText.setTextSize(size);
            pText.setTypeface(hi > 0.45f ? boldFace : lightFace);
            String text = fit(pText, lyric.lines[i], maxW);
            float y = centerY + (i - smoothLine) * lineH + size * 0.34f;
            if (i == base) {
                // 当前句：逐字显示（卡拉OK 式）——整句先压暗打底，
                // 按这一句的时间进度从左往右一个字一个字点亮成高亮色。
                pText.setColor(0xFF4C5666);
                pText.setAlpha((int) (255 * (0.55f + 0.45f * hi) * fade));
                c.drawText(text, cx, y, pText);
                float prog = lineProgress(i);
                if (prog > 0f) {
                    // 连续扫过：高亮区的右边界按“字宽 × 进度”平滑推进（不再整字跳），
                    // 而且每帧都在动；边界外再叠一层窄窄的柔光，扫过时像笔锋带过去的亮边。
                    float tw = pText.measureText(text);
                    float x0 = cx - tw * 0.5f;
                    float cutW = tw * prog;
                    if (cutW > tw) {
                        cutW = tw;
                    }
                    pText.setColor(blend(C_ACCENT, C_FG, 0.25f));
                    pText.setAlpha((int) (255 * fade));
                    c.save();
                    c.clipRect(x0 - 3f * s, y - size * 1.25f, x0 + cutW - 2f * s, y + size * 0.6f);
                    c.drawText(text, cx, y, pText);
                    c.restore();
                }
            } else {
                pText.setColor(blend(C_DIM, C_ACCENT, hi));
                pText.setAlpha((int) (255 * fade));
                c.drawText(text, cx, y, pText);
            }
        }
        pText.setAlpha(255);
        pText.setTextAlign(Paint.Align.LEFT);
    }

    /** 当前句在本句时间区间内的进度（0~1），用来做逐字点亮。 */
    private float lineProgress(int i) {
        if (lyric == null || i < 0 || i >= lyric.lines.length) {
            return 1f;
        }
        long st = lyric.startOf(i);
        long en = lyric.endOf(i);
        if (en <= st) {
            return 1f;
        }
        float p = (drawPos - st) / (float) (en - st);
        return p < 0f ? 0f : (p > 1f ? 1f : p);
    }

    private void drawProgressStage(Canvas c, int w, int h, float s) {
        float l = panelLeft();
        float r = panelRight();
        if (r <= l + 40 * s) {
            return;
        }
        float barY = h - 46 * s;
        float bh = 5 * s;
        pBar.setColor(C_BAR);
        c.drawRoundRect(l, barY - bh * 0.5f, r, barY + bh * 0.5f, bh * 0.5f, bh * 0.5f, pBar);
        float frac = frac();
        if (frac > 0.002f) {
            pBar.setColor(C_ACCENT);
            c.drawRoundRect(l, barY - bh * 0.5f, l + (r - l) * frac, barY + bh * 0.5f, bh * 0.5f, bh * 0.5f, pBar);
            c.drawCircle(l + (r - l) * frac, barY, 7 * s, pBar);
        }
        pText.setTypeface(lightFace);
        pText.setTextSize(14 * s);
        pText.setColor(C_DIM);
        c.drawText(fmt(drawPos), l, barY - 16 * s, pText);
        String right = fmt(durMs);
        float rw = pText.measureText(right);
        c.drawText(right, r - rw, barY - 16 * s, pText);
        if (!playing && durMs > 0) {
            pText.setColor(C_ACCENT);
            c.drawText("已暂停", (l + r) * 0.5f - pText.measureText("已暂停") * 0.5f, barY - 16 * s, pText);
        }
    }

    // ---------------- 效果 1：氛围歌词（整屏取色 + 扩散圆环 + 大字） ----------------

    private int tintOf(Page p) {
        if (p == null) {
            return C_DEFAULT_TINT;
        }
        if (p.tint == 0) {
            int t = 0;
            Bitmap b = p.cover;
            if (b != null && !b.isRecycled()) {
                try {
                    int wb = b.getWidth();
                    int hb = b.getHeight();
                    int stepX = Math.max(1, wb / 16);
                    int stepY = Math.max(1, hb / 16);
                    long r = 0;
                    long g = 0;
                    long bl = 0;
                    int n = 0;
                    for (int y = 0; y < hb; y += stepY) {
                        for (int x = 0; x < wb; x += stepX) {
                            int cc = b.getPixel(x, y);
                            r += (cc >> 16) & 255;
                            g += (cc >> 8) & 255;
                            bl += cc & 255;
                            n++;
                        }
                    }
                    if (n > 0) {
                        float[] hsv = new float[3];
                        Color.RGBToHSV((int) (r / n), (int) (g / n), (int) (bl / n), hsv);
                        hsv[1] = Math.max(hsv[1], 0.46f);
                        hsv[2] = Math.max(0.62f, Math.min(0.80f, hsv[2] + 0.08f));
                        t = Color.HSVToColor(hsv);
                    }
                } catch (Throwable ignored) {
                }
            }
            p.tint = t != 0 ? t : C_DEFAULT_TINT;
        }
        return p.tint;
    }

    private void drawAmbient(Canvas c, int w, int h, float s) {
        long now = SystemClock.uptimeMillis();
        int base = C_DEFAULT_TINT;
        int sp = shownPage();
        if (sp >= 0) {
            base = tintOf(pages.get(sp));
        }

        if (ambShader == null || ambW != w || ambH != h || ambBase != base) {
            ambW = w;
            ambH = h;
            ambBase = base;
            ambShader = new LinearGradient(0, 0, w, h,
                    new int[]{blend(base, 0xFFFFFFFF, 0.16f), base, blend(base, 0xFF000000, 0.34f)},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
        }
        pBg2.setShader(ambShader);
        c.drawRect(0, 0, w, h, pBg2);

        // 左右两组扩散的同心圆环
        float phase = (now % 7000L) / 7000f;
        drawRings(c, w * 0.04f, h * 0.54f, h * 1.18f, phase, s);
        drawRings(c, w * 0.97f, h * 0.40f, h * 0.98f, 1f - phase, s);

        // 左上：歌名 · 歌手
        pText.setTextAlign(Paint.Align.LEFT);
        pText.setTypeface(lightFace);
        pText.setTextSize(17 * s);
        pText.setColor(0xCCFFFFFF);
        String tl = title;
        if (artist.length() > 0) {
            tl = tl.length() > 0 ? (tl + " - " + artist) : artist;
        }
        c.drawText(fit(pText, tl, w * 0.55f), 42 * s, 52 * s, pText);

        // 右上：当前专辑小封面
        if (sp >= 0) {
            Bitmap bmp = pages.get(sp).cover;
            if (bmp != null && !bmp.isRecycled()) {
                float th = 46 * s;
                float x2 = w - 42 * s - exitReserve();
                float x1 = x2 - th;
                float y1 = 24 * s;
                tmpRect.set(x1, y1, x2, y1 + th);
                clip.reset();
                clip.addRoundRect(tmpRect, 9 * s, 9 * s, Path.Direction.CW);
                c.save();
                c.clipPath(clip);
                float bw = bmp.getWidth();
                float bh = bmp.getHeight();
                float k = Math.max(th / bw, th / bh);
                float sw = th / k;
                float sh = th / k;
                srcRect.set((int) ((bw - sw) * 0.5f), (int) ((bh - sh) * 0.5f),
                        (int) ((bw + sw) * 0.5f), (int) ((bh + sh) * 0.5f));
                dstRect.set((int) x1, (int) y1, (int) x2, (int) (y1 + th));
                pBitmap.setAlpha(255);
                c.drawBitmap(bmp, srcRect, dstRect, pBitmap);
                c.restore();
            }
        }

        // 中间大字歌词
        if (lyric == null || lyric.isEmpty()) {
            if (title.length() > 0) {
                pText.setTextAlign(Paint.Align.CENTER);
                pText.setTypeface(boldFace);
                pText.setTextSize(h * 0.075f);
                pText.setColor(0xFFFFFFFF);
                c.drawText(fit(pText, title, w * 0.82f), w * 0.5f, h * 0.52f, pText);
                if (artist.length() > 0) {
                    pText.setTypeface(lightFace);
                    pText.setTextSize(h * 0.040f);
                    pText.setColor(0xDDFFFFFF);
                    c.drawText(fit(pText, artist, w * 0.82f), w * 0.5f, h * 0.62f, pText);
                }
            } else {
                pText.setTextAlign(Paint.Align.CENTER);
                pText.setTypeface(lightFace);
                pText.setTextSize(h * 0.050f);
                pText.setColor(0xCCFFFFFF);
                c.drawText(hint.length() > 0 ? hint : "等待播放…", w * 0.5f, h * 0.52f, pText);
            }
            pText.setTextAlign(Paint.Align.LEFT);
        } else {
            int idx = curLine;
            if (idx < 0) {
                idx = 0;
            }
            if (idx >= lyric.lines.length) {
                idx = lyric.lines.length - 1;
            }
            String line = lyric.lines[idx];
            float t = 1f;
            if (lineChangeAt > 0) {
                t = Math.min(1f, (now - lineChangeAt) / 420f);
            }
            float e = 1f - (1f - t) * (1f - t);
            float size = h * 0.088f;
            float cur = size * (1.10f - 0.10f * e);
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTypeface(boldFace);
            pText.setTextSize(cur);
            pText.setColor(0xFFFFFFFF);
            pText.setAlpha((int) (255 * (0.12f + 0.88f * e)));
            String lineText = fit(pText, line, w * 0.84f);
            // 多行歌词自动分两行：太长时按逗号/中点/中点断
            c.drawText(lineText, w * 0.5f, h * 0.52f + cur * 0.35f, pText);
            pText.setAlpha(255);
            pText.setTextAlign(Paint.Align.LEFT);
            if (t < 1f) {
                postInvalidateOnAnimation();
            }
        }

        // 底部细进度线
        float frac = frac();
        float by = h - 22 * s;
        pBar.setColor(0x33FFFFFF);
        c.drawRect(42 * s, by, w - 42 * s, by + 2.5f * s, pBar);
        if (frac > 0.002f) {
            pBar.setColor(0xDDFFFFFF);
            c.drawRect(42 * s, by, 42 * s + (w - 84 * s) * frac, by + 2.5f * s, pBar);
        }
    }

    private void drawRings(Canvas c, float cx, float cy, float maxR, float phase, float s) {
        pRing.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < 4; i++) {
            float t = (phase + i * 0.25f) % 1f;
            float r = maxR * (0.16f + 0.84f * t);
            int alpha = (int) (74 * (1f - t) * (1f - t));
            if (alpha <= 0) {
                continue;
            }
            pRing.setStrokeWidth((2.0f + 2.4f * (1f - t)) * s);
            pRing.setColor(0xFFFFFFFF);
            pRing.setAlpha(alpha);
            c.drawCircle(cx, cy, r, pRing);
        }
    }

    // ---------------- 效果 2：纸感跳动（浅色纸底 + 手写体逐词弹跳） ----------------

    private void drawPaper(Canvas c, int w, int h, float s) {
        if (paperShader == null || paperW != w || paperH != h) {
            paperW = w;
            paperH = h;
            paperShader = new LinearGradient(0, 0, 0, h,
                    new int[]{0xFFF5F8F0, 0xFFE8EFE2}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        }
        pBg2.setShader(paperShader);
        c.drawRect(0, 0, w, h, pBg2);

        // 左上歌名 · 歌手
        pText.setTextAlign(Paint.Align.LEFT);
        pText.setTypeface(lightFace);
        pText.setTextSize(17 * s);
        pText.setColor(0x99202522);
        String tl = title;
        if (artist.length() > 0) {
            tl = tl.length() > 0 ? (tl + " · " + artist) : artist;
        }
        if (tl.length() > 0) {
            c.drawText(fit(pText, tl, w * 0.6f), 42 * s, 52 * s, pText);
        }

        float cx = w * 0.5f;
        if (lyric == null || lyric.isEmpty()) {
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTypeface(paperFace);
            pText.setTextSize(h * 0.085f);
            pText.setColor(C_INK);
            c.drawText(fit(pText, title, w * 0.86f), cx, h * 0.52f, pText);
            if (artist.length() > 0) {
                pText.setTextSize(h * 0.045f);
                pText.setColor(C_INK_DIM);
                c.drawText(fit(pText, artist, w * 0.86f), cx, h * 0.63f, pText);
            }
            pText.setTextAlign(Paint.Align.LEFT);
            return;
        }

        long now = SystemClock.uptimeMillis();
        int idx = curLine;
        if (idx < 0) {
            idx = 0;
        }
        if (idx >= lyric.lines.length) {
            idx = lyric.lines.length - 1;
        }
        float el = lineChangeAt > 0 ? (float) (now - lineChangeAt) : 9999f;
        if (el < 0f) {
            el = 0f;
        }

        // 整段歌词像翻页一样向上滚动：linePos 是滚动位置（带小数），换句时旧句往上滑出、新句从下面顶上来
        float linePos = smoothLine < -0.5f ? idx : smoothLine;
        if (animStart > 0 && animDur > 0) {
            float f = (now - animStart) / (float) animDur;
            if (f >= 1f) {
                smoothLine = animTo;
                animStart = 0;
                linePos = smoothLine;
            } else if (f > 0f) {
                float e = 1f - (1f - f) * (1f - f) * (1f - f);
                linePos = animFrom + (animTo - animFrom) * e;
                postInvalidateOnAnimation();
            }
        }
        float cy0 = h * 0.52f;
        float lineH = h * 0.30f;
        for (int i = idx - 1; i <= idx + 1; i++) {
            if (i < 0 || i >= lyric.lines.length) {
                continue;
            }
            float off = i - linePos;
            float d = Math.abs(off);
            float y = cy0 + off * lineH;
            if (i == idx) {
                // 中心这一句：大字 + 拆词逐词弹跳入场，滑到中心时略微放大
                float pop = 1f + 0.10f * Math.max(0f, 1f - d);
                drawPaperDyn(c, lyric.lines[i], cx, y, h * 0.094f * pop, w * 0.86f, s, el, i);
            } else {
                // 上一句 / 下一句：小号灰字，跟着滚动位置一起上移缩小淡出
                float near = Math.max(0f, 1f - d);
                int al = (int) (255 * (0.20f + 0.34f * near));
                int col = (al << 24) | 0x008B958C;
                drawPaperPlain(c, lyric.lines[i], cx, y, h * 0.050f * (0.88f + 0.28f * near), w * 0.82f, col);
            }
        }

        // 底部细进度线（深色）
        float frac = frac();
        float by = h - 22 * s;
        pBar.setColor(0x22202522);
        c.drawRect(42 * s, by, w - 42 * s, by + 2.5f * s, pBar);
        if (frac > 0.002f) {
            pBar.setColor(0xAA202522);
            c.drawRect(42 * s, by, 42 * s + (w - 84 * s) * frac, by + 2.5f * s, pBar);
        }
        if (lineChangeAt > 0 && (now - lineChangeAt) < 780f) {
            postInvalidateOnAnimation();
        }
    }

    private void drawPaperPlain(Canvas c, String line, float cx, float cy, float size, float maxW, int color) {
        pText.setTextAlign(Paint.Align.CENTER);
        pText.setTypeface(paperFace);
        pText.setTextSize(size);
        pText.setColor(color);
        c.drawText(fit(pText, line, maxW), cx, cy, pText);
        pText.setTextAlign(Paint.Align.LEFT);
    }

    /**
     * 当前句：拆词后每个词随机大小/歪斜/上下错落；入场时从四周随机方向“不规则地飘进来”
     * （每词随机延迟 0~220ms、飞行 380~520ms，带动旋转和回弹缩放）。
     */
    private void drawPaperDyn(Canvas c, String line, float cx, float cy, float size, float maxW,
                              float s, float el, int lineIdx) {
        List<String> toks = tokens(line);
        int n = toks.size();
        if (n == 0) {
            return;
        }
        int seed = line.hashCode() * 31 + lineIdx * 7;
        float[] sc = new float[n];
        float[] rot = new float[n];
        float[] dy = new float[n];
        float[] tw = new float[n];
        float total = 0f;
        pText.setTypeface(paperFace);
        for (int i = 0; i < n; i++) {
            sc[i] = 0.84f + 0.48f * rnd(seed, i, 1);
            rot[i] = (rnd(seed, i, 2) - 0.5f) * 14f;
            dy[i] = (rnd(seed, i, 3) - 0.5f) * 0.14f * size;
            pText.setTextSize(size * sc[i]);
            tw[i] = pText.measureText(toks.get(i));
            total += tw[i];
            if (i > 0) {
                total += size * 0.08f;
            }
        }
        float k = total > maxW ? maxW / total : 1f;
        float curSize = size * k;
        float totalW = total * k;

        float x = cx - totalW * 0.5f;
        for (int i = 0; i < n; i++) {
            float w = tw[i] * k;
            float delay = rnd(seed, i, 4) * 220f;
            float dur = 380f + rnd(seed, i, 5) * 140f;
            float tk = (el - delay) / dur;
            if (tk <= 0f) {
                x += w + size * 0.08f * k;
                continue;
            }
            if (tk > 1f) {
                tk = 1f;
            }
            // 飞入：三次缓出落到最终位置，缩放用 outBack 回弹
            float eo = 1f - (1f - tk) * (1f - tk) * (1f - tk);
            float eb = outBack(tk);
            float fx = x + w * 0.5f;
            float fy = cy + dy[i] * k;
            // 起始偏移：横竖都随机，方向各不相同 → 看起来是不规则地飘进来
            float sx = (rnd(seed, i, 6) - 0.5f) * 1.15f * maxW;
            float sy = (rnd(seed, i, 7) - 0.5f) * 4.8f * size;
            float px = fx + sx * (1f - eo);
            float py = fy + sy * (1f - eo);
            float rotNow = rot[i] * k + (rnd(seed, i, 8) - 0.5f) * 130f * (1f - eo);
            float scAnim = 0.62f + 0.38f * eb;
            float alpha = Math.min(1f, tk * 2.4f);

            pText.setTextSize(curSize * sc[i] * scAnim);
            pText.setColor(C_INK);
            pText.setAlpha((int) (255 * alpha));
            pText.setTextAlign(Paint.Align.LEFT);
            c.save();
            c.rotate(rotNow, px, py);
            c.drawText(toks.get(i), px - w * 0.5f, py + curSize * sc[i] * 0.32f, pText);
            c.restore();
            x += w + size * 0.08f * k;
        }
        pText.setAlpha(255);
    }

    private static float outBack(float t) {
        float c1 = 1.70158f;
        float c3 = c1 + 1f;
        float u = t - 1f;
        return 1f + c3 * u * u * u + c1 * u * u;
    }

    private static float rnd(int seed, int i, int salt) {
        int h = seed * 31 + i * 131 + salt * 17;
        h ^= (h >>> 13);
        h *= 0x5bd1e995;
        h ^= (h >>> 15);
        return (h & 0xFFFFFF) / (float) 0x1000000;
    }

    private static List<String> tokens(String line) {
        List<String> out = new ArrayList<String>();
        if (line == null) {
            return out;
        }
        if (line.indexOf(' ') > 0) {
            String[] ps = line.split("\\s+");
            for (int i = 0; i < ps.length; i++) {
                if (ps[i].length() > 0) {
                    out.add(ps[i]);
                }
            }
        } else {
            for (int i = 0; i < line.length(); ) {
                int cp = line.codePointAt(i);
                int n = Character.charCount(cp);
                out.add(line.substring(i, i + n));
                i += n;
            }
        }
        return out;
    }

    // ---------------- 小工具 ----------------

    private float frac() {
        return durMs > 0 ? Math.max(0f, Math.min(1f, drawPos / (float) durMs)) : 0f;
    }

    private String fit(TextPaint p, String text, float maxW) {
        if (text == null) {
            return "";
        }
        if (maxW <= 0 || p.measureText(text) <= maxW) {
            return text;
        }
        CharSequence cs = TextUtils.ellipsize(text, p, maxW, TextUtils.TruncateAt.END);
        return cs == null ? text : cs.toString();
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static int blend(int from, int to, float t) {
        if (t <= 0f) {
            return from;
        }
        if (t >= 1f) {
            return to;
        }
        int a = (int) (((from >>> 24) & 0xFF) + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * t);
        int r = (int) (((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t);
        int g = (int) (((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t);
        int b = (int) ((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static String fmt(long ms) {
        if (ms < 0) {
            ms = 0;
        }
        long sec = ms / 1000L;
        long m = sec / 60L;
        long ss = sec % 60L;
        return m + ":" + (ss < 10 ? "0" : "") + ss;
    }
}
