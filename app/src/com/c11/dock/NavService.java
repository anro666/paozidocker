package com.c11.dock;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;

/**
 * 副屏没有系统导航栏，点开一个应用后用户没法「返回」。
 * 这里只借用无障碍服务的 performGlobalAction 发两个全局动作，别的一概不做：
 * 配置里 canRetrieveWindowContent=false，不读窗口内容、不听按键、不看输入。
 */
public final class NavService extends AccessibilityService {

    private static volatile NavService instance;

    static boolean ready() {
        return instance != null;
    }

    static boolean back() {
        NavService s = instance;
        return s != null && s.performGlobalAction(GLOBAL_ACTION_BACK);
    }

    static boolean home() {
        NavService s = instance;
        return s != null && s.performGlobalAction(GLOBAL_ACTION_HOME);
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
