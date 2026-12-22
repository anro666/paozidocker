package com.c11.dock;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

/**
 * 进程入口：不管进程因为什么被拉起（车机的自启动管理、开机广播、用户点开 App、
 * 覆盖安装后的 MY_PACKAGE_REPLACED），Application.onCreate 都会跑一遍。
 *
 * <p>「打开程序自动开悬浮球」的后台兜底就挂在这里：开关开着且悬浮窗已授权，
 * 进程一起来就拉悬浮球服务（带 from_auto 标记，服务端走「每 3 秒等屏重试、
 * 最多 10 次」的逻辑）。这样车机自启动只把进程拉起来、不打开界面的情况也能把球带上。
 *
 * <p>拉起动作延迟 600ms：冷启动时主界面路径也会拉一次，靠
 * {@link FloatBallService#isRunning()} 防两边重复 start。
 */
public final class DockApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        // 远程调试通道：开着就随进程拉起（不依赖悬浮窗权限，只要进程活着就保持隧道）
        if (Prefs.adbRelay(this) && !AdbRelayService.isRunning()) {
            AdbRelayService.start(this);
        }
        boolean canOverlay = false;
        try {
            canOverlay = Settings.canDrawOverlays(this);
        } catch (Throwable ignored) {
        }
        if (!Prefs.appOpenFloat(this) || !canOverlay) {
            return;
        }
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!FloatBallService.isRunning()) {
                    FloatBallService.startAuto(DockApp.this);
                }
            }
        }, 600L);
    }
}
