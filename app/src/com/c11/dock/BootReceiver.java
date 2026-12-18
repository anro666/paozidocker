package com.c11.dock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机拉起悬浮球；旧版应用坞不再开机自动投放。 */
public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) {
            return;
        }
        // 开机启动悬浮球：开着才自动拉起（与「悬浮球常驻」解耦）。
        // 拉起后服务默认先等车机自带导航进程起来再挂球（合并进这个开关，不单独设开关）。
        if (Prefs.bootFloat(context)) {
            // 带上 from_boot 标记：开机瞬间副屏常常还没就绪，
            // 服务端会按这个标记等副屏出现（重试约 1 分钟），而不是立刻回退主屏。
            FloatBallService.startFromBoot(context);
        }
    }
}
