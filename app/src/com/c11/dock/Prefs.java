package com.c11.dock;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private static final String FILE = "c11dock";

    /** 只显示 /data/app 下用户自己装的应用。 */
    public static final int FILTER_USER_ONLY = 0;
    /** 排除 ROM 镜像分区（/system、/system_ext、/vendor、/odm、/apex），保留 /product、/oem 里的车机自带应用。*/
    public static final int FILTER_NO_ROM = 1;
    /** 全部 launcher 应用都显示。 */
    public static final int FILTER_ALL = 2;

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** -1 表示自动选择。 */
    public static int targetDisplay(Context c) {
        return sp(c).getInt("display", -1);
    }

    public static void setTargetDisplay(Context c, int id) {
        sp(c).edit().putInt("display", id).apply();
    }

    public static boolean autoStart(Context c) {
        return sp(c).getBoolean("boot", false);
    }

    public static void setAutoStart(Context c, boolean v) {
        sp(c).edit().putBoolean("boot", v).apply();
    }

    /** 主界面缩放系数，默认 2.0 —— 车机 dpi 偏低，1x 太小。 */
    public static float scale(Context c) {
        return sp(c).getFloat("scale", 2f);
    }

    public static void setScale(Context c, float v) {
        sp(c).edit().putFloat("scale", v).apply();
    }

    /** 副屏坞自己的缩放系数，和主界面分开调。 */
    public static float dockScale(Context c) {
        return sp(c).getFloat("dock_scale", 2f);
    }

    public static void setDockScale(Context c, float v) {
        sp(c).edit().putFloat("dock_scale", v).apply();
    }

    /** 应用列表筛选方式，默认 FILTER_NO_ROM。 */
    public static int filterMode(Context c) {
        return sp(c).getInt("filter", FILTER_NO_ROM);
    }

    public static void setFilterMode(Context c, int v) {
        sp(c).edit().putInt("filter", v).apply();
    }

    /** 副屏悬浮球是否常驻。 */
    public static boolean floatBall(Context c) {
        return sp(c).getBoolean("float", false);
    }

    public static void setFloatBall(Context c, boolean v) {
        sp(c).edit().putBoolean("float", v).apply();
    }

    /** 悬浮球位置（副屏像素坐标），-1 表示还没拖过。 */
    public static int ballX(Context c) {
        return sp(c).getInt("ball_x", -1);
    }

    public static int ballY(Context c) {
        return sp(c).getInt("ball_y", -1);
    }

    public static void setBallPos(Context c, int x, int y) {
        sp(c).edit().putInt("ball_x", x).putInt("ball_y", y).apply();
    }
}
