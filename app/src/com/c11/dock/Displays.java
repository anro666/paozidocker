package com.c11.dock;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.util.DisplayMetrics;
import android.view.Display;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public final class Displays {

    private Displays() {
    }

    public static List<Display> all(Context ctx) {
        List<Display> out = new ArrayList<Display>();
        DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
        if (dm == null) {
            return out;
        }
        Display[] ds = dm.getDisplays();
        if (ds != null) {
            for (Display d : ds) {
                if (d != null) {
                    out.add(d);
                }
            }
        }
        try {
            Collections.sort(out, new Comparator<Display>() {
                @Override
                public int compare(Display a, Display b) {
                    return a.getDisplayId() - b.getDisplayId();
                }
            });
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static Display byId(Context ctx, int id) {
        for (Display d : all(ctx)) {
            if (d.getDisplayId() == id) {
                return d;
            }
        }
        return null;
    }

    public static int[] size(Display d) {
        DisplayMetrics m = new DisplayMetrics();
        try {
            d.getRealMetrics(m);
        } catch (Throwable t) {
            d.getMetrics(m);
        }
        return new int[]{m.widthPixels, m.heightPixels};
    }

    public static String describe(Display d) {
        int[] wh = size(d);
        String name;
        try {
            name = d.getName();
        } catch (Throwable t) {
            name = "";
        }
        String flag = "";
        try {
            if ((d.getFlags() & Display.FLAG_PRIVATE) != 0) {
                flag = " [PRIVATE]";
            }
        } catch (Throwable ignored) {
        }
        return "display " + d.getDisplayId() + "   " + wh[0] + "x" + wh[1] + "   " + name + flag;
    }

    /**
     * 自动挑副屏：优先 1920x720 的非主屏（C11 副驾屏 / 仪表屏都是这个分辨率，
     * 仪表通常是 2 号，所以先排除 FLAG_SECURE 的屏），其次 displayId 更大的。
     */
    public static int autoPick(Context ctx, int fallback) {
        List<Display> ds = all(ctx);
        Display best = null;
        int bestScore = -1;
        for (Display d : ds) {
            int id = d.getDisplayId();
            if (id == Display.DEFAULT_DISPLAY) {
                continue;
            }
            int[] wh = size(d);
            int score = 0;
            if (wh[0] == 1920 && wh[1] == 720) {
                score += 40;
            }
            if (id == 3) {
                score += 30;   // C11 副驾屏固定是 3
            }
            try {
                if ((d.getFlags() & Display.FLAG_SECURE) != 0) {
                    score -= 50;   // 仪表屏，别选
                }
                if ((d.getFlags() & Display.FLAG_PRIVATE) != 0) {
                    score -= 50;
                }
            } catch (Throwable ignored) {
            }
            if (score > bestScore) {
                bestScore = score;
                best = d;
            }
        }
        return best != null ? best.getDisplayId() : fallback;
    }
}
