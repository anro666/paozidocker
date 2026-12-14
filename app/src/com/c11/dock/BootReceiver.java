package com.c11.dock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机把坞投到副屏 / 拉起悬浮球（需要允许「后台弹出界面」/悬浮窗，否则系统会拦掉）。 */
public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) {
            return;
        }
        // 悬浮球是前台服务，跟坞的开关互不影响，各开各的
        if (Prefs.floatBall(context)) {
            FloatBallService.start(context);
        }
        if (!Prefs.autoStart(context)) {
            return;
        }
        int id = Prefs.targetDisplay(context);
        if (id < 0) {
            id = Displays.autoPick(context, 3);
        }
        try {
            Intent i = new Intent(context, DockActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            MainActivity.startOnDisplay(context, i, id);
        } catch (Throwable ignored) {
        }
    }
}
