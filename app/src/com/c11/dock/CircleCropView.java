package com.c11.dock;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/**
 * 圆形取景框。
 *
 * 图铺在下面，圆外面压暗，圆里就是悬浮球最终的样子；单指拖动平移、双指捏合缩放，
 * 也可以完全不用手势、直接拖外面的滑块缩放（车机屏上捏合不一定好使）。
 *
 * 「确认」时调 {@link #render(int)} 把圆内那块正方形渲染出来 —— 球本身是 clipToOutline 裁圆的，
 * 所以存正方形就够，圆的上下左右四个角会被球裁掉。
 */
public final class CircleCropView extends View {

    /** 圆内能取到的最大倍率（相对「刚好铺满」）。 */
    private static final float MAX_FACTOR = 5f;

    public interface OnZoomListener {
        /** 手指捏合缩放后回调，用来同步外面的滑块。factor 从 1 起。 */
        void onZoom(float factor);
    }

    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path scrimPath = new Path();
    private final ScaleGestureDetector scaleDetector;

    private Bitmap bmp;
    /** 屏幕上每 1 个图片像素占多少 px。 */
    private float scale;
    /** 刚好铺满取景框（cover）的倍率，滑块 1× 就是它。 */
    private float minScale = 1f;
    private float tx;
    private float ty;

    private float lastX;
    private float lastY;
    private OnZoomListener zoomListener;

    public CircleCropView(Context c) {
        super(c);
        scrimPaint.setColor(0xB3000000);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setColor(0xFFFFFFFF);
        ringPaint.setStrokeWidth(Math.max(2f, 1.5f * getResources().getDisplayMetrics().density));
        scaleDetector = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                if (bmp == null) {
                    return false;
                }
                setRawScale(scale * d.getScaleFactor());
                fireZoom();
                return true;
            }
        });
    }

    public void setOnZoomListener(OnZoomListener l) {
        zoomListener = l;
    }

    public void setBitmap(Bitmap b) {
        bmp = b;
        scale = 0f;
        tx = 0f;
        ty = 0f;
        resetBounds();
        invalidate();
    }

    /** 滑块用：1× = 刚好铺满，MAX_FACTOR 是上限。 */
    public void setZoomFactor(float factor) {
        if (bmp == null || minScale <= 0f) {
            return;
        }
        setRawScale(minScale * Math.max(1f, Math.min(MAX_FACTOR, factor)));
        invalidate();
    }

    public float zoomFactor() {
        return minScale <= 0f ? 1f : scale / minScale;
    }

    private void setRawScale(float v) {
        if (bmp == null) {
            return;
        }
        float lo = minScale;
        float hi = minScale * MAX_FACTOR;
        scale = Math.max(lo, Math.min(hi, v));
        clamp();
    }

    private void fireZoom() {
        if (zoomListener != null) {
            zoomListener.onZoom(zoomFactor());
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        resetBounds();
    }

    private void resetBounds() {
        if (bmp == null || getWidth() == 0 || getHeight() == 0) {
            return;
        }
        int side = Math.min(getWidth(), getHeight());
        float cover = (float) side / Math.min(bmp.getWidth(), bmp.getHeight());
        boolean first = scale <= 0f;
        minScale = cover;
        if (first) {
            scale = cover;
        } else {
            scale = Math.max(cover, Math.min(cover * MAX_FACTOR, scale));
        }
        clamp();
        fireZoom();
    }

    /** 图必须盖满取景框，所以平移量不能超过「多出来的那一半」。 */
    private void clamp() {
        if (bmp == null) {
            return;
        }
        float side = Math.min(getWidth(), getHeight());
        float maxTx = Math.max(0f, (bmp.getWidth() * scale - side) / 2f);
        float maxTy = Math.max(0f, (bmp.getHeight() * scale - side) / 2f);
        tx = Math.max(-maxTx, Math.min(maxTx, tx));
        ty = Math.max(-maxTy, Math.min(maxTy, ty));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (bmp == null) {
            return;
        }
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float radius = Math.min(getWidth(), getHeight()) / 2f;

        canvas.save();
        canvas.translate(cx + tx, cy + ty);
        canvas.scale(scale, scale);
        canvas.drawBitmap(bmp, -bmp.getWidth() / 2f, -bmp.getHeight() / 2f, bitmapPaint);
        canvas.restore();

        // 圆外压暗：整块矩形 + 圆，用 EVEN_ODD 把圆挖空
        scrimPath.reset();
        scrimPath.setFillType(Path.FillType.EVEN_ODD);
        scrimPath.addRect(0, 0, getWidth(), getHeight(), Path.Direction.CW);
        scrimPath.addCircle(cx, cy, radius - ringPaint.getStrokeWidth() / 2f, Path.Direction.CW);
        canvas.drawPath(scrimPath, scrimPaint);
        canvas.drawCircle(cx, cy, radius - ringPaint.getStrokeWidth() / 2f, ringPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (bmp == null) {
            return false;
        }
        scaleDetector.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = e.getX();
                lastY = e.getY();
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                // 双指开始，别把这一下当成拖动
                lastX = e.getX(0);
                lastY = e.getY(0);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (e.getPointerCount() == 1 && !scaleDetector.isInProgress()) {
                    tx += e.getX() - lastX;
                    ty += e.getY() - lastY;
                    lastX = e.getX();
                    lastY = e.getY();
                    clamp();
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                return true;
            default:
                return true;
        }
    }

    /**
     * 把圆里那块正方形渲染成 out×out 的位图（屏幕坐标 → 位图坐标等比映射）。
     * 兜底铺一层球底色，万一图被系统裁得比预期小，四角也不会是透明黑洞。
     */
    public Bitmap render(int out) {
        if (bmp == null) {
            return null;
        }
        Bitmap result = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(result);
        c.drawColor(Color.rgb(0x1B, 0x22, 0x2C));

        float side = Math.min(getWidth(), getHeight());
        float k = out / side;
        c.translate(out / 2f + tx * k, out / 2f + ty * k);
        c.scale(scale * k, scale * k);
        c.drawBitmap(bmp, -bmp.getWidth() / 2f, -bmp.getHeight() / 2f, bitmapPaint);
        return result;
    }

    /** 只看不画给外部用的圆半径，方便对齐布局。 */
    public RectF circleBounds() {
        float radius = Math.min(getWidth(), getHeight()) / 2f;
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        return new RectF(cx - radius, cy - radius, cx + radius, cy + radius);
    }
}
