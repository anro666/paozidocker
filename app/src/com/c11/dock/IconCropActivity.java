package com.c11.dock;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * 圆形取景：用户选的图先在这里框一次，拖动 / 缩放决定球面上露出哪块，确认后才落盘。
 *
 * 只暴露一个入参 {@link #EXTRA_URI}，成功时返回 RESULT_OK 并由 {@link BallIcon#saveAsCurrent}
 * 写进历史；失败 / 取消都返回 RESULT_CANCELED，主界面不做任何改动。
 */
public final class IconCropActivity extends Activity {

    public static final String EXTRA_URI = "icon_uri";

    /** 取景用的解码上限：1600px 够在 720p 屏上拖得动，也不至于吃掉几十兆内存。 */
    private static final int MAX_DECODE = 1600;
    private static final float MAX_FACTOR = 5f;

    private CircleCropView crop;
    private SeekBar zoomBar;
    private TextView zoomLabel;
    /** 滑块 ↔ 手势互相回调时别打架。 */
    private boolean syncing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.setScale(Prefs.scale(this));

        Intent in = getIntent();
        Uri uri = null;
        if (in != null) {
            try {
                uri = in.getParcelableExtra(EXTRA_URI);
            } catch (Throwable ignored) {
            }
        }
        Bitmap src = uri == null ? null : BallIcon.decodeUri(this, uri, MAX_DECODE);
        if (src == null) {
            toast("这张图读不出来（可能是云盘占位或者不支持的格式），换一张本地图片试试。");
            finish();
            return;
        }
        setContentView(build(src));
    }

    private View build(Bitmap src) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 16));

        root.addView(Ui.title(this, "调整悬浮球图标", 20));

        TextView hint = Ui.text(this,
                "拖动图片移动位置，滑块（或双指）缩放。圆里的内容就是球上看到的，四个角会被裁掉。",
                12, Ui.DIM);
        hint.setLineSpacing(Ui.dp(this, 3), 1f);
        hint.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 10));
        root.addView(hint);

        crop = new CircleCropView(this);
        crop.setBitmap(src);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(crop, clp);

        // 缩放：1.0×（刚好铺满）到 5.0×
        LinearLayout zoomRow = new LinearLayout(this);
        zoomRow.setOrientation(LinearLayout.HORIZONTAL);
        zoomRow.setGravity(Gravity.CENTER_VERTICAL);
        zoomRow.setPadding(0, Ui.dp(this, 12), 0, 0);
        zoomRow.addView(Ui.text(this, "缩放", 12, Ui.DIM), new LinearLayout.LayoutParams(
                Ui.dp(this, 44), ViewGroup.LayoutParams.WRAP_CONTENT));

        zoomBar = new SeekBar(this);
        zoomBar.setMax(100);
        zoomBar.setProgress(0);
        LinearLayout.LayoutParams zlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        zoomRow.addView(zoomBar, zlp);

        zoomLabel = Ui.text(this, "1.0×", 12, Ui.FG);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                Ui.dp(this, 62), ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.leftMargin = Ui.dp(this, 10);
        zoomLabel.setGravity(Gravity.END);
        zoomRow.addView(zoomLabel, llp);
        root.addView(zoomRow);

        zoomBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (syncing) {
                    return;
                }
                float f = 1f + progress / 100f * (MAX_FACTOR - 1f);
                crop.setZoomFactor(f);
                zoomLabel.setText(String.format(Locale.US, "%.1f×", f));
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });

        // 双指捏合之后把滑块拉回来对齐
        crop.setOnZoomListener(new CircleCropView.OnZoomListener() {
            @Override
            public void onZoom(float factor) {
                if (syncing) {
                    return;
                }
                syncing = true;
                float f = Math.max(1f, Math.min(MAX_FACTOR, factor));
                zoomBar.setProgress(Math.round((f - 1f) / (MAX_FACTOR - 1f) * 100f));
                zoomLabel.setText(String.format(Locale.US, "%.1f×", f));
                syncing = false;
            }
        });

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);
        btnRow.setPadding(0, Ui.dp(this, 14), 0, 0);
        btnRow.addView(Ui.button(this, "取消", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setResult(RESULT_CANCELED);
                finish();
            }
        }));
        btnRow.addView(Ui.button(this, "居中", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (crop != null) {
                    crop.setZoomFactor(1f);
                    syncing = true;
                    zoomBar.setProgress(0);
                    zoomLabel.setText("1.0×");
                    syncing = false;
                }
            }
        }));
        btnRow.addView(Ui.pillButton(this, "用这张图", 46, 15, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirm();
            }
        }), new LinearLayout.LayoutParams(Ui.dp(this, 180), Ui.dp(this, 46)));
        root.addView(btnRow);

        return root;
    }

    private void confirm() {
        if (crop == null) {
            finish();
            return;
        }
        Bitmap out = null;
        try {
            out = crop.render(BallIcon.SIDE);
            if (out == null || !BallIcon.saveAsCurrent(this, out)) {
                toast("图标保存失败，可能是存储空间不足。");
                return;
            }
            setResult(RESULT_OK);
            finish();
        } catch (Throwable t) {
            toast("图标保存失败：" + t.getClass().getSimpleName());
        } finally {
            if (out != null) {
                out.recycle();
            }
        }
    }

    private void toast(String s) {
        try {
            Toast.makeText(this, s, Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
        }
    }
}
