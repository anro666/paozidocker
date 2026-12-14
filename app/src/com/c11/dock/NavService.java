package com.c11.dock;

import android.accessibilityservice.AccessibilityService;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;

import java.util.List;

/**
 * 副屏没有系统导航栏，点开一个应用后用户没法「返回」。
 * 这里只借用无障碍服务的 performGlobalAction 发「返回」，别的一概不做：
 * 配置里 canRetrieveWindowContent=false，不读窗口内容、不听按键、不看输入。
 */
public final class NavService extends AccessibilityService {

    /** 副驾屏自己的界面：那条侧栏、边角窗口都是它画的，初始画面也归它。 */
    static final String PASSENGER_PKG = "com.leapmotor.copilotshowapp";

    private static volatile NavService instance;

    static boolean ready() {
        return instance != null;
    }

    static boolean back() {
        NavService s = instance;
        return s != null && s.performGlobalAction(GLOBAL_ACTION_BACK);
    }

    /**
     * 「主页」= 回到那块屏自己的初始画面。
     *
     * 这里不能再用 performGlobalAction(GLOBAL_ACTION_HOME)：无障碍的全局动作只作用在
     * 主屏（display 0），副驾屏没有系统桌面，按下去只会把当前盖在上面的界面收走，
     * 露出全黑 —— 1.8 就是这么黑的。
     *
     * 所以改成「把副驾屏自己的默认界面重新拉起来」：先试 PASSENGER_PKG 自己的入口，
     * 再试在目标屏上发一个 HOME intent。成功返回 null，失败返回原因。
     */
    static String home(Context c, int displayId) {
        if (c == null) {
            return "拿不到 Context";
        }
        if (displayId < 0 || displayId == Display.DEFAULT_DISPLAY) {
            NavService s = instance;
            return s != null && s.performGlobalAction(GLOBAL_ACTION_HOME)
                    ? null : "主屏 HOME 失败，检查无障碍服务有没有开";
        }
        if (launchPassengerHome(c, displayId)) {
            return null;
        }
        if (launchHomeIntent(c, displayId)) {
            return null;
        }
        return "没找到副驾屏的默认界面（" + PASSENGER_PKG + " 没有可启动的 Activity），"
                + "屏上也没法发 HOME。";
    }

    /** 拉起副驾屏自带应用：它就是那块屏的「桌面」，也是侧栏的宿主。 */
    private static boolean launchPassengerHome(Context c, int displayId) {
        try {
            PackageManager pm = c.getPackageManager();
            Intent i = pm.getLaunchIntentForPackage(PASSENGER_PKG);
            if (i == null) {
                // 没有声明 LAUNCHER，就退一步找它自己的 MAIN Activity
                Intent probe = new Intent(Intent.ACTION_MAIN).setPackage(PASSENGER_PKG);
                List<ResolveInfo> rs = pm.queryIntentActivities(probe, 0);
                for (ResolveInfo ri : rs) {
                    ActivityInfo ai = ri.activityInfo;
                    if (ai == null) {
                        continue;
                    }
                    i = new Intent(Intent.ACTION_MAIN).setClassName(ai.packageName, ai.name);
                    break;
                }
            }
            if (i == null) {
                return false;
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            ActivityOptions o = ActivityOptions.makeBasic();
            o.setLaunchDisplayId(displayId);
            c.startActivity(i, o.toBundle());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 兜底：在目标屏上发 HOME，让系统自己找那块屏的桌面。 */
    private static boolean launchHomeIntent(Context c, int displayId) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_HOME);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ActivityOptions o = ActivityOptions.makeBasic();
            o.setLaunchDisplayId(displayId);
            c.startActivity(i, o.toBundle());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 用户有没有在设置里勾上我们。 */
    static boolean enabled(Context c) {
        if (instance != null) {
            return true;
        }
        try {
            String flat = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (TextUtils.isEmpty(flat)) {
                return false;
            }
            String me = new ComponentName(c, NavService.class).flattenToString();
            return flat.contains(me);
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 不看事件
    }

    @Override
    public void onInterrupt() {
    }
}
