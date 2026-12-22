package com.c11.dock;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;

/**
 * 桌面「开启悬浮球」快捷方式的落点：点一下就拉起悬浮球服务，然后马上退出。
 *
 * <p>给车机「灵动空间」这类只能拉快捷方式/应用的入口用：
 * 主界面打不开、悬浮球被杀掉时，点这个快捷方式就能把球带回来。
 */
public final class FloatBallShortcutActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 悬浮窗没授权的话球挂不上副屏：直接回主界面，让用户点「获取USB调试权限」
        boolean canOverlay = false;
        try {
            canOverlay = Settings.canDrawOverlays(this);
        } catch (Throwable ignored) {
        }
        if (canOverlay) {
            Prefs.setFloatBall(this, true);
            // 走自动路径：副屏没就绪时服务端每 3 秒重试、最多 10 次，灵动空间拉起的瞬间屏没好也能等上
            FloatBallService.startAuto(this);
            try {
                android.widget.Toast.makeText(getApplicationContext(),
                        "正在拉起悬浮球…", android.widget.Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {
            }
        } else {
            try {
                Intent main = new Intent(this, MainActivity.class);
                main.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(main);
                android.widget.Toast.makeText(getApplicationContext(),
                        "悬浮窗还没授权，请先点「获取USB调试权限」",
                        android.widget.Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {
            }
        }
        finish();
    }
}
