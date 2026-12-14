package com.c11.dock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机自动把坞投到副屏（需要允许「后台弹出界面」/悬浮窗，否则系统会拦掉）。 */
public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) {
            return;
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
