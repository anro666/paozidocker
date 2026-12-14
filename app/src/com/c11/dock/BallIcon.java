package com.c11.dock;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * 悬浮球的自定义图标：当前用哪张 + 上传过的历史。
 *
 * 流程是「选图 → 圆形取景 → 存 PNG」：IconCropActivity 让用户拖动、缩放着把想露出的部位框进一个圆，
 * 确认后把圆内那块正方形渲染成 384² 存成 `files/ball_icons/icon_<时间戳>.png`，并记为当前图标。
 * 存过的图都留在目录里当历史，界面上可以再点回来用；超过 {@link #MAX_KEEP} 张时自动删最老的。
 *
 * 所有读写都在应用私有目录，不需要存储权限（选图那一步走的是系统给的 content:// 临时读权限）。
 */
public final class BallIcon {

    /** 存图边长：最大球 280px，高密度屏上也不糊。 */
    public static final int SIDE = 384;
    /** 历史最多留这么多张，多的按时间删最老的（当前这张永远不删）。 */
    public static final int MAX_KEEP = 12;

    private static final String DIR = "ball_icons";

    private BallIcon() {
    }

    public static File dir(Context c) {
        File d = new File(c.getApplicationContext().getFilesDir(), DIR);
        if (!d.isDirectory() && !d.mkdirs()) {
            // 建不出来的话下面的 listFiles 会返回 null，调用方按「没有历史」处理
        }
        return d;
    }

    /** 当前图标文件；没设或文件被删了返回 null。 */
    public static File currentFile(Context c) {
        String name = Prefs.ballIcon(c);
        if (name == null || name.length() == 0) {
            return null;
        }
        File f = new File(dir(c), name);
        return f.isFile() ? f : null;
    }

    public static boolean hasCurrent(Context c) {
        return currentFile(c) != null;
    }

    /**
     * 把裁好的正方形存成新的一张并设为当前。
     * 先写 .tmp 再改名，中途被杀不会留下半张图让 ImageView 解不出来。
     */
    public static boolean saveAsCurrent(Context c, Bitmap bmp) {
        if (bmp == null) {
            return false;
        }
        Context ctx = c.getApplicationContext();
        String name = "icon_" + System.currentTimeMillis() + ".png";
        File dst = new File(dir(ctx), name);
        File tmp = new File(dir(ctx), name + ".tmp");
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(tmp);
            boolean ok = bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
            fos.flush();
            close(fos);
            fos = null;
            if (!ok) {
                tmp.delete();
                return false;
            }
            if (!tmp.renameTo(dst)) {
                tmp.delete();
                return false;
            }
            Prefs.setBallIcon(ctx, name);
            prune(ctx);
            return true;
        } catch (Throwable t) {
            close(fos);
            tmp.delete();
            return false;
        }
    }

    /** 当前图标给 ImageView 用；没设过返回 null，调用方退回内置图标。 */
    public static Bitmap loadCurrent(Context c, int maxSide) {
        File f = currentFile(c);
        return f == null ? null : decodeFile(f, maxSide);
    }

    /** 历史图标，新的在前。当前那张排最前，方便一眼看到。 */
    public static List<File> history(Context c) {
        File[] fs = dir(c).listFiles();
        List<File> out = new ArrayList<>();
        if (fs == null) {
            return out;
        }
        for (File f : fs) {
            if (f.isFile() && f.getName().endsWith(".png")) {
                out.add(f);
            }
        }
        File cur = currentFile(c);
        final String curName = cur == null ? "" : cur.getName();
        out.sort(new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                boolean ca = a.getName().equals(curName);
                boolean cb = b.getName().equals(curName);
                if (ca != cb) {
                    return ca ? -1 : 1;
                }
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        return out;
    }

    /** 切换到历史上某一张。文件不在了返回 false。 */
    public static boolean use(Context c, File f) {
        if (f == null || !f.isFile()) {
            return false;
        }
        Prefs.setBallIcon(c.getApplicationContext(), f.getName());
        return true;
    }

    /** 删掉某一张；删的正好是当前图标，就退回内置图标。 */
    public static boolean remove(Context c, File f) {
        if (f == null) {
            return false;
        }
        Context ctx = c.getApplicationContext();
        boolean wasCurrent = f.getName().equals(Prefs.ballIcon(ctx));
        boolean ok = !f.exists() || f.delete();
        if (wasCurrent) {
            Prefs.setBallIcon(ctx, "");
        }
        return ok;
    }

    /** 恢复内置图标：只清「当前」，历史还留着可以再选回来。 */
    public static void clearCurrent(Context c) {
        Prefs.setBallIcon(c.getApplicationContext(), "");
    }

    /** 超过 MAX_KEEP 张就删最老的，当前那张跳过。 */
    private static void prune(Context c) {
        List<File> all = history(c);
        if (all.size() <= MAX_KEEP) {
            return;
        }
        String cur = Prefs.ballIcon(c);
        for (int i = all.size() - 1; i >= 0; i--) {
            if (all.size() <= MAX_KEEP) {
                break;
            }
            File f = all.get(i);
            if (f.getName().equals(cur)) {
                continue;
            }
            if (f.delete()) {
                all.remove(i);
            }
        }
    }

    /** 解码用户选的图片，按需降采样，避免一张 8000px 的图把内存吃穿。 */
    public static Bitmap decodeUri(Context c, Uri uri, int maxSide) {
        Context ctx = c.getApplicationContext();
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            InputStream in1 = ctx.getContentResolver().openInputStream(uri);
            if (in1 == null) {
                return null;
            }
            try {
                BitmapFactory.decodeStream(in1, null, probe);
            } finally {
                close(in1);
            }
            if (probe.outWidth <= 0 || probe.outHeight <= 0) {
                return null;   // 不是图片，或者是网盘/云盘的占位文件
            }

            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = 1;
            int limit = Math.max(256, maxSide);
            while (probe.outWidth / opt.inSampleSize > limit * 2
                    || probe.outHeight / opt.inSampleSize > limit * 2) {
                opt.inSampleSize *= 2;
            }
            opt.inScaled = false;   // 别让 density 再缩放一次，尺寸按像素说话

            InputStream in2 = ctx.getContentResolver().openInputStream(uri);
            if (in2 == null) {
                return null;
            }
            try {
                return BitmapFactory.decodeStream(in2, null, opt);
            } finally {
                close(in2);
            }
        } catch (Throwable t) {
            return null;   // 权限被拒、文件被删、格式怪，统一当失败让界面提示
        }
    }

    public static Bitmap decodeFile(File f, int maxSide) {
        if (f == null || !f.isFile()) {
            return null;
        }
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), probe);

            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = 1;
            int limit = Math.max(64, maxSide);
            while (probe.outWidth / opt.inSampleSize > limit * 2
                    || probe.outHeight / opt.inSampleSize > limit * 2) {
                opt.inSampleSize *= 2;
            }
            opt.inScaled = false;
            return BitmapFactory.decodeFile(f.getPath(), opt);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void close(Closeable x) {
        if (x != null) {
            try {
                x.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 仅调试用：列出目录里所有文件（含 .tmp 残留），界面上不展示。 */
    static List<File> debugAll(Context c) {
        File[] fs = dir(c).listFiles();
        return fs == null ? new ArrayList<File>() : new ArrayList<>(Arrays.asList(fs));
    }
}
