package com.c11.dock;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 列出带桌面入口的应用，按中文拼音排序。
 *
 * 关于“系统应用”的判定——这里不能一刀切。车机的分区是这样的：
 *   /data/app     用户自己装的
 *   /product/app  **车机自带但面向用户的**（QQ音乐、哔哩哔哩、爱奇艺这类多半在这）
 *   /oem/app      车厂定制应用
 *   /system/app   ROM 系统组件（设置、CarService 之类，很多也注册了 launcher 图标）
 *   /system_ext、/vendor、/odm、/apex
 *
 * 所以分成三种口径，交给用户自己选：只留第三方 / 排除 ROM 镜像（默认）/ 全部。
 */
public final class AppListLoader {

    public static final class Result {
        public final List<AppEntry> apps;
        /** 被筛选挡掉的数量。 */
        public final int hidden;
        /** 显示出来的里面有多少是只读分区的自带应用。 */
        public final int shownSystem;

        Result(List<AppEntry> apps, int hidden, int shownSystem) {
            this.apps = apps;
            this.hidden = hidden;
            this.shownSystem = shownSystem;
        }
    }

    /** 真正的 ROM 镜像分区：这些里面带 launcher 图标的，基本都是系统组件。 */
    private static final String[] ROM_PREFIXES = {
            "/system/", "/system_ext/", "/vendor/", "/odm/", "/apex/"
    };

    /** 车机预装、但面向用户的应用常放的地方。 */
    private static final String[] OEM_PREFIXES = {
            "/product/", "/oem/"
    };

    /**
     * 分区判断不够用：这台车的 QQ音乐、哔哩哔哩也塞在 /system 里，
     * 但那显然不是“系统组件”。所以再叠一层包名判断——ROM 分区里
     * 只有包名长得像厂商/Android 自身组件的，才在「含自带」档里藏起来。
     */
    private static final String[] VENDOR_SYS_PREFIXES = {
            "com.android.", "com.google.android.", "com.qualcomm.", "com.qti.",
            "com.mediatek.", "org.codeaurora.", "com.leapmotor.", "com.iflytek.",
            "com.svox.", "com.ecarx.", "com.carhome.", "com.leapmotor."
    };

    /** 0 = 用户安装(/data)；1 = 车机预装(/product、/oem)；2 = ROM 组件。 */
    public static final int KIND_USER = 0;
    public static final int KIND_OEM = 1;
    public static final int KIND_ROM = 2;

    private AppListLoader() {
    }

    public static String sourceDirOf(PackageManager pm, String pkg) {
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            return ai.sourceDir == null ? "" : ai.sourceDir;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 包名是不是“厂商/Android 自身组件”的味道。 */
    public static boolean isVendorSystemPkg(String pkg) {
        if (pkg == null) {
            return false;
        }
        String p = pkg.toLowerCase(Locale.US);
        if (p.equals("android")) {
            return true;
        }
        for (String s : VENDOR_SYS_PREFIXES) {
            if (p.startsWith(s)) {
                return true;
            }
        }
        return false;
    }

    /** 按安装路径给应用分类。 */
    public static int kindOf(String sourceDir) {
        if (sourceDir == null || sourceDir.length() == 0) {
            return KIND_USER;
        }
        if (sourceDir.startsWith("/data/")) {
            return KIND_USER;
        }
        for (String p : OEM_PREFIXES) {
            if (sourceDir.startsWith(p)) {
                return KIND_OEM;
            }
        }
        for (String p : ROM_PREFIXES) {
            if (sourceDir.startsWith(p)) {
                return KIND_ROM;
            }
        }
        // 其它只读挂载（/mnt/... 之类）也算 ROM
        return KIND_ROM;
    }

    public static boolean isSystemPartitionApp(PackageManager pm, String pkg) {
        return kindOf(sourceDirOf(pm, pkg)) != KIND_USER;
    }

    /** 某个筛选档位是否要显示这一类。 */
    private static boolean accept(int mode, int kind, String pkg) {
        switch (mode) {
            case Prefs.FILTER_USER_ONLY:
                return kind == KIND_USER;
            case Prefs.FILTER_ALL:
                return true;
            case Prefs.FILTER_NO_ROM:
            default:
                // ROM 分区里只有“包名像厂商组件”的才藏；
                // 塞在 /system 里的第三方预装（QQ音乐、哔哩哔哩）照常显示
                return kind != KIND_ROM || !isVendorSystemPkg(pkg);
        }
    }

    public static Result load(Context ctx, int mode) {
        PackageManager pm = ctx.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN, null);
        main.addCategory(Intent.CATEGORY_LAUNCHER);

        List<ResolveInfo> ris;
        try {
            ris = pm.queryIntentActivities(main, 0);
        } catch (Throwable t) {
            ris = new ArrayList<ResolveInfo>();
        }

        String self = ctx.getPackageName();
        List<AppEntry> out = new ArrayList<AppEntry>();
        int hidden = 0;
        int shownSystem = 0;

        for (ResolveInfo ri : ris) {
            if (ri == null || ri.activityInfo == null) {
                continue;
            }
            String pkg = ri.activityInfo.packageName;
            if (pkg == null || self.equals(pkg)) {
                continue;
            }
            String src = sourceDirOf(pm, pkg);
            int kind = kindOf(src);
            if (!accept(mode, kind, pkg)) {
                hidden++;
                continue;
            }

            CharSequence label;
            try {
                label = ri.loadLabel(pm);
            } catch (Throwable t) {
                label = null;
            }
            String name = label == null ? pkg : label.toString().trim();
            if (name.length() == 0) {
                name = pkg;
            }
            android.graphics.drawable.Drawable icon;
            try {
                icon = ri.loadIcon(pm);
            } catch (Throwable t) {
                icon = null;
            }
            boolean sys = kind != KIND_USER;
            if (sys) {
                shownSystem++;
            }
            out.add(new AppEntry(name, pkg, ri.activityInfo.name, icon, sys, src));
        }

        final Collator collator = Collator.getInstance(Locale.CHINA);
        try {
            Collections.sort(out, new Comparator<AppEntry>() {
                @Override
                public int compare(AppEntry a, AppEntry b) {
                    // 先按“自己装的 → 车机预装 → 系统组件”分组，组内再按拼音，
                    // 这样「全部」档里系统组件整齐排在后面，不会夹在常用应用中间
                    int ka = kindOf(a.sourceDir);
                    int kb = kindOf(b.sourceDir);
                    if (ka != kb) {
                        return ka - kb;
                    }
                    int c = collator.compare(a.label, b.label);
                    return c != 0 ? c : a.pkg.compareTo(b.pkg);
                }
            });
        } catch (Throwable ignored) {
        }
        return new Result(out, hidden, shownSystem);
    }

    public static String kindText(String sourceDir) {
        int k = kindOf(sourceDir);
        if (k == KIND_USER) {
            return "用户安装";
        }
        return k == KIND_OEM ? "车机预装" : "系统分区";
    }

    /** 只统计某个包属于哪一类，调试用。 */
    public static String describeKind(Context ctx, String pkg) {
        int k = kindOf(sourceDirOf(ctx.getPackageManager(), pkg));
        String s = k == KIND_USER ? "用户安装" : (k == KIND_OEM ? "车机预装" : "ROM 组件");
        return s + "  " + sourceDirOf(ctx.getPackageManager(), pkg);
    }

    /** 坞 / 悬浮球面板实际用的清单：按设置走「个人应用」或「自定义勾选」。 */
    public static Result loadForDock(Context ctx) {
        Result r = Prefs.appMode(ctx) == 1
                ? loadCustom(ctx, Prefs.customApps(ctx))
                : load(ctx, Prefs.FILTER_USER_ONLY);
        applyOrder(r.apps, Prefs.appOrder(ctx));
        return r;
    }

    /**
     * 按用户在坞里拖出来的顺序表重排：表里有的排前面（按表内顺序），没有的按原顺序接在后面。
     * 坞、悬浮球面板、主界面三处共用同一份顺序（dock_app_order）。
     */
    public static void applyOrder(List<AppEntry> apps, List<String> order) {
        if (apps == null || apps.size() < 2 || order == null || order.isEmpty()) {
            return;
        }
        final java.util.Map<String, Integer> idx = new java.util.HashMap<String, Integer>();
        for (int i = 0; i < order.size(); i++) {
            idx.put(order.get(i), i);
        }
        try {
            java.util.Collections.sort(apps, new java.util.Comparator<AppEntry>() {
                @Override
                public int compare(AppEntry a, AppEntry b) {
                    Integer ia = idx.get(a.pkg);
                    Integer ib = idx.get(b.pkg);
                    int va = ia == null ? Integer.MAX_VALUE : ia;
                    int vb = ib == null ? Integer.MAX_VALUE : ib;
                    return va - vb;
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /**
     * 自定义清单：按用户勾选的包名逐个解析图标 / 名称，原样保留勾选顺序。
     * 没有 launcher 入口的系统组件也尽量用 ApplicationInfo 兜底显示（拿不到就不显示）。
     */
    public static Result loadCustom(Context ctx, List<String> pkgs) {
        PackageManager pm = ctx.getPackageManager();
        String self = ctx.getPackageName();
        List<AppEntry> out = new ArrayList<AppEntry>();
        int shownSystem = 0;
        if (pkgs == null) {
            return new Result(out, 0, 0);
        }
        for (String pkg : pkgs) {
            if (pkg == null || pkg.length() == 0 || self.equals(pkg)) {
                continue;
            }
            String src = sourceDirOf(pm, pkg);
            boolean sys = kindOf(src) != KIND_USER;
            if (sys) {
                shownSystem++;
            }
            ResolveInfo ri = null;
            try {
                Intent main = new Intent(Intent.ACTION_MAIN, null);
                main.addCategory(Intent.CATEGORY_LAUNCHER);
                main.setPackage(pkg);
                List<ResolveInfo> list = pm.queryIntentActivities(main, 0);
                if (list != null && !list.isEmpty()) {
                    ri = list.get(0);
                }
            } catch (Throwable ignored) {
            }
            if (ri != null && ri.activityInfo != null) {
                CharSequence label;
                try {
                    label = ri.loadLabel(pm);
                } catch (Throwable t) {
                    label = null;
                }
                String name = label == null ? pkg : label.toString().trim();
                if (name.length() == 0) {
                    name = pkg;
                }
                android.graphics.drawable.Drawable icon;
                try {
                    icon = ri.loadIcon(pm);
                } catch (Throwable t) {
                    icon = null;
                }
                out.add(new AppEntry(name, pkg, ri.activityInfo.name, icon, sys, src));
                continue;
            }
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                CharSequence label;
                try {
                    label = pm.getApplicationLabel(ai);
                } catch (Throwable t) {
                    label = null;
                }
                String name = label == null ? pkg : label.toString().trim();
                if (name.length() == 0) {
                    name = pkg;
                }
                android.graphics.drawable.Drawable icon;
                try {
                    icon = ai.loadIcon(pm);
                } catch (Throwable t) {
                    icon = null;
                }
                out.add(new AppEntry(name, pkg, null, icon, sys, src));
            } catch (Throwable ignored) {
                // 包已经卸载了，跳过
            }
        }
        return new Result(out, 0, shownSystem);
    }
}
