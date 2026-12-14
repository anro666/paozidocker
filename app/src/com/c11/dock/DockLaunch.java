package com.c11.dock;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/**
 * 把某个应用启动到指定 display 上。返回值 null 表示成功。
 *
 * 坞本身就跑在那个 display 上，所以这里是「同屏启动」，不涉及跨屏权限校验。
 */
public final class DockLaunch {

    private DockLaunch() {
    }

    public static String launch(Context ctx, int displayId, AppEntry e) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            i.setComponent(new ComponentName(e.pkg, e.activity));
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);

            ActivityOptions opts = ActivityOptions.makeBasic();
            opts.setLaunchDisplayId(displayId);

            Bundle b = opts.toBundle();
            ctx.startActivity(i, b);
            return null;
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    /** 点图标没反应时，界面上直接告诉用户该敲什么。 */
    public static String shellHint(int displayId, AppEntry e) {
        return "am start --user 10 --display " + displayId + " -n " + e.component();
    }
}
