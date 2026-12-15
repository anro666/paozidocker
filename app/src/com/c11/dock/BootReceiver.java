package com.c11.dock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机拉起悬浮球（开机自检也在悬浮球里跑）；旧版应用坞不再开机自动投放，要投请在第三页手动点。 */
public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) {
            return;
        }
        if (Prefs.floatBall(context)) {
            FloatBallService.start(context);
        }
    }
}
