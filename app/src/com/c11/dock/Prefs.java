package com.c11.dock;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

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

    /** 旧的「开机自动投放旧版应用坞」开关已废弃，只保留读取兼容老配置；不再使用。 */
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

    /** 悬浮球直径，直接用副屏像素，默认 128（720p 上大约一个拇指盖）。 */
    public static int ballSize(Context c) {
        int v = sp(c).getInt("ball_size", 128);
        return v < 64 ? 64 : (v > 280 ? 280 : v);
    }

    public static void setBallSize(Context c, int px) {
        sp(c).edit().putInt("ball_size", px).apply();
    }

    /** 悬浮球不透明度百分比，默认 100。 */
    public static int ballAlpha(Context c) {
        int v = sp(c).getInt("ball_alpha", 100);
        return v < 20 ? 20 : (v > 100 ? 100 : v);
    }

    public static void setBallAlpha(Context c, int percent) {
        sp(c).edit().putInt("ball_alpha", percent).apply();
    }

    /** 当前用的自定义图标文件名（存在 files/ball_icons/ 下）；空串表示用内置图标。 */
    public static String ballIcon(Context c) {
        String v = sp(c).getString("ball_icon", "");
        return v == null ? "" : v;
    }

    public static void setBallIcon(Context c, String name) {
        sp(c).edit().putString("ball_icon", name == null ? "" : name).apply();
    }

    /** 悬浮球面板背景：true = 毛玻璃（模糊身后的应用），false = 纯色。 */
    public static boolean panelGlass(Context c) {
        return sp(c).getBoolean("panel_glass", true);
    }

    public static void setPanelGlass(Context c, boolean v) {
        sp(c).edit().putBoolean("panel_glass", v).apply();
    }

    /** 点开悬浮球面板时默认是不是全屏（false = 小窗）。 */
    public static boolean panelDefaultFull(Context c) {
        return sp(c).getBoolean("panel_open_full", false);
    }

    public static void setPanelDefaultFull(Context c, boolean full) {
        sp(c).edit().putBoolean("panel_open_full", full).apply();
    }

    /** 「隐藏侧栏专用开机自检」：悬浮球启动 1 秒后恢复副屏桌面，再过 0.5 秒重新隐藏侧栏。默认关。 */
    public static boolean autoRescue(Context c) {
        return sp(c).getBoolean("auto_rescue", false);
    }

    public static void setAutoRescue(Context c, boolean on) {
        sp(c).edit().putBoolean("auto_rescue", on).apply();
    }

    /** 主界面左侧按钮上次停在哪一栏（0 投屏设置 / 1 悬浮球设置 / 2 旧版投屏功能 / 3 关于）。 */
    public static int mainTab(Context c) {
        int v = sp(c).getInt("main_tab", 0);
        return v < 0 || v > 3 ? 0 : v;
    }

    public static void setMainTab(Context c, int v) {
        sp(c).edit().putInt("main_tab", v < 0 || v > 3 ? 0 : v).apply();
    }

    /** 玻璃染色：黑玻璃。 */
    public static final int TINT_BLACK = 0;
    /** 玻璃染色：白玻璃。染色只改那层半透明蒙版，模糊照旧。 */
    public static final int TINT_WHITE = 1;
    /** 玻璃染色：跟着系统深浅色走 —— 系统亮色用白玻璃，暗色用黑玻璃。 */
    public static final int TINT_AUTO = 2;

    public static int panelTint(Context c) {
        int v = sp(c).getInt("panel_tint", TINT_BLACK);
        return (v == TINT_WHITE || v == TINT_AUTO) ? v : TINT_BLACK;
    }

    public static void setPanelTint(Context c, int v) {
        int n = (v == TINT_WHITE || v == TINT_AUTO) ? v : TINT_BLACK;
        sp(c).edit().putInt("panel_tint", n).apply();
    }

    /**
     * 这块玻璃现在该按白玻璃还是黑玻璃画。
     * 选了「跟随系统」就看当前配置的 night 位：暗色 → 黑玻璃，亮色 → 白玻璃。
     */
    public static boolean panelIsLight(Context c) {
        int t = panelTint(c);
        if (t == TINT_WHITE) {
            return true;
        }
        if (t == TINT_BLACK) {
            return false;
        }
        try {
            int mode = c.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            return mode != android.content.res.Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 玻璃蒙版的透明度百分比：0 = 完全实心，90 = 几乎只剩模糊。
     * 默认 34（即 66% 不透明）—— 再实就把身后的模糊盖没了，再透字会糊在背景里。
     */
    public static int panelTransparency(Context c) {
        int v = sp(c).getInt("panel_trans", 34);
        return v < 0 ? 0 : (v > 90 ? 90 : v);
    }

    public static void setPanelTransparency(Context c, int v) {
        int n = v < 0 ? 0 : (v > 90 ? 90 : v);
        sp(c).edit().putInt("panel_trans", n).apply();
    }

    /** 应用清单模式：0 = 固定显示个人安装应用；1 = 自定义添加（含系统应用）。 */
    public static int appMode(Context c) {
        return sp(c).getInt("dock_app_mode", 0);
    }

    public static void setAppMode(Context c, int mode) {
        sp(c).edit().putInt("dock_app_mode", mode == 1 ? 1 : 0).apply();
    }

    /** 自定义清单里的包名，一行一个。 */
    public static List<String> customApps(Context c) {
        String raw = sp(c).getString("dock_custom_apps", "");
        List<String> out = new ArrayList<String>();
        if (raw == null || raw.length() == 0) {
            return out;
        }
        for (String line : raw.split("\n")) {
            String p = line.trim();
            if (p.length() > 0) {
                out.add(p);
            }
        }
        return out;
    }

    public static void setCustomApps(Context c, List<String> pkgs) {
        StringBuilder sb = new StringBuilder();
        if (pkgs != null) {
            for (String p : pkgs) {
                if (p == null) {
                    continue;
                }
                String t = p.trim();
                if (t.length() == 0) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(t);
            }
        }
        sp(c).edit().putString("dock_custom_apps", sb.toString()).apply();
    }
}
