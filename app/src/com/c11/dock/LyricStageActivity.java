package com.c11.dock;

import android.app.Activity;
import android.os.Bundle;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * 应用内全屏「歌词舞台」（主屏显示）：就是 paozidocker 自己的一个页面，
 * 不再用系统悬浮窗去盖主屏，所以不会挡住别的应用，也不需要额外的悬浮权限。
 * 右上角有「× 退出」，按返回键也能退出。
 */
public class LyricStageActivity extends Activity {

    private LyricView view;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        view = new LyricView(this);
        view.setStyle(Prefs.lyricStyle(this));
        view.setOnExit(new Runnable() {
            @Override
            public void run() {
                Prefs.setLyricMain(LyricStageActivity.this, false);
                finish();
            }
        });
        view.setOnStyle(new Runnable() {
            @Override
            public void run() {
                LyricService.cycleStyle(LyricStageActivity.this);
            }
        });
        view.setOnPageSwipe(new LyricView.PageSwipe() {
            @Override
            public void onPageSwipe(int dir) {
                LyricService.skipRelative(LyricStageActivity.this, dir);
            }
        });
        view.setOnSkip(new LyricView.PageSwipe() {
            @Override
            public void onPageSwipe(int dir) {
                LyricService.skipRelative(LyricStageActivity.this, dir);
            }
        });
        view.setOnPlayToggle(new Runnable() {
            @Override
            public void run() {
                LyricService.togglePlay(LyricStageActivity.this);
            }
        });
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF07090D);
        root.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        if (!LyricService.isRunning()) {
            Prefs.setLyricOn(this, true);
            LyricService.start(this);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        LyricService.attachStage(view);
    }

    @Override
    protected void onPause() {
        LyricService.detachStage(view);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        Prefs.setLyricMain(this, false);
        super.onDestroy();
    }
}
