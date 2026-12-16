package com.c11.dock;

import android.accessibilityservice.AccessibilityService;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;

import java.util.List;

/**
 * 副屏没有系统导航栏，点开一个应用后用户没法「返回」。
 * 「返回」走本机 adb 的 `input -d <屏> keyevent 4`（全局 BACK 只认主屏，见 {@link #back}），
 * 「主页」是把那块屏自己的默认界面重新拉起来。服务本身不听按键、不读窗口内容。
 */
public final class NavService extends AccessibilityService {

    /** 副驾屏自己的界面：那条侧栏、边角窗口都是它画的，初始画面也归它。 */
    static final String PASSENGER_PKG = "com.leapmotor.copilotshowapp";
    /** copilotshowapp 的 launcher 组件名，第一次问 adb 拿到后缓存。 */
    private static String passengerComp = null;

    private static volatile NavService instance;

    /** 副驾屏没有可退的东西（已经停在初始界面），调用方自己决定怎么办（比如把面板收掉）。 */
    static final String NOOP = "\u0000noop";

    static boolean ready() {
        return instance != null;
    }

    /**
     * 「返回」。要作用在**副驾屏**上，不能靠无障碍的全局动作。
     *
     * `performGlobalAction(GLOBAL_ACTION_BACK)` 底层是 sendDownUpKeyEvents()，只往
     * display 0 注入 BACK 键；而车机上前台焦点一直在中控主屏，所以按下去退掉的是
     * **主屏那个应用**，副驾屏的界面一动不动 —— 这就是「返回键返回了主屏应用」的原因，
     * 不是偶发 bug，是这套 API 压根不认屏。
     *
     * 能指定屏幕的只有 shell 的 input 命令：`input -d <displayId> keyevent 4`，
     * 后端 InputManager 会把键事件注入到那块屏的焦点窗口。本机 adb 通道
     * （127.0.0.1:5555，就是隐藏侧栏用的那条）直接复用，shell 身份本来就有 INJECT_EVENTS。
     *
     * 成功返回 null；失败返回原因（宁可什么都不做，也不要把主屏应用退掉）。
     */
    static String back(Context c, int displayId) {
        if (c == null) {
            return "拿不到 Context";
        }
        if (displayId <= 0) {
            NavService s = instance;
            return s != null && s.performGlobalAction(GLOBAL_ACTION_BACK)
                    ? null : "主屏返回失败，检查无障碍服务有没有开";
        }
        if (PASSENGER_PKG.equals(topPackageOn(c, displayId))) {
            // 副驾屏本来就停在它自己的初始界面，再退一次会把那块屏退成黑的
            return NOOP;
        }
        String cmd = "input -d " + displayId + " keyevent 4";
        LocalAdb.Result r = LocalAdb.shell(c, cmd);
        if (r.ok) {
            String out = r.output.toLowerCase(java.util.Locale.ROOT);
            boolean bad = out.contains("error") || out.contains("exception")
                    || out.contains("denial") || out.contains("unknown");
            if (!bad) {
                return null;
            }
            return "副驾屏没收到返回：" + r.output.trim() + "\n命令：" + cmd;
        }
        return "返回需要本机 adb 通道（和隐藏侧栏用的一样）。\n"
                + r.output.trim() + "\n先在车机上允许一次 USB 调试，再试：\n"
                + "adb shell " + cmd;
    }

    /**
     * 读那块屏当前的前台包名：
     * `dumpsys window displays` 里每个 display 一段，段内有 mCurrentFocus / mFocusedApp。
     *
     * <p>返回值三种：包名 = 有前台窗口；空串 = 拿到了数据但那块屏**一个焦点窗口都没有**
     * （典型就是被投黑了，`⌂` 该去救）；`null` = adb 读不到，别乱猜。
     */
    static String topPackageOn(Context c, int displayId) {
        LocalAdb.Result r = LocalAdb.shell(c, "dumpsys window displays");
        if (!r.ok || TextUtils.isEmpty(r.output)) {
            return null;
        }
        boolean in = false;
        String focus = null;
        final String head = "Display: mDisplayId=";
        for (String raw : r.output.split("\n")) {
            String s = raw.trim();
            if (s.startsWith(head)) {
                if (in) {
                    break;   // 已经读完目标 display 那一段
                }
                // 只比数字，别用 startsWith("3") —— 那样 30 也算 3
                int p = head.length();
                int q = p;
                while (q < s.length() && Character.isDigit(s.charAt(q))) {
                    q++;
                }
                try {
                    in = q > p && Integer.parseInt(s.substring(p, q)) == displayId;
                } catch (NumberFormatException e) {
                    in = false;
                }
                continue;
            }
            if (!in) {
                continue;
            }
            if (s.startsWith("mCurrentFocus=")) {
                focus = s;
            } else if (focus == null && s.startsWith("mFocusedApp=")) {
                focus = s;
            }
        }
        if (focus == null) {
            return "";   // 段读到了，但没有焦点窗口 —— 这块屏空着
        }
        int a = focus.indexOf('{');
        int b = focus.indexOf('}', a + 1);
        if (a < 0 || b <= a) {
            return "";
        }
        for (String tok : focus.substring(a + 1, b).trim().split("\\s+")) {
            if (tok.contains("/")) {
                return tok.substring(0, tok.indexOf('/'));
            }
        }
        return "";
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
        // 小房子（`⌂`）只负责「把桌面切到前台」，**不补输入事件** ——
        // 给屏发键/点会打断用户手上的操作，正常切个桌面不该有这种副作用。
        return bringBack(c, displayId, false);
    }

    /**
     * 救屏专用：先把侧栏权限放回 allow，再把桌面拉回来，最后补一次唤醒键，
     * 让那块屏真正绘制出来。
     * 只给「恢复副屏桌面」按钮用（1.35 起「只拉桌面」那个按钮已删），`⌂` 不走这条路。
     */
    static String rescue(Context c, int displayId) {
        // 先把那条侧边栏的权限放回来，再拉桌面、再补输入事件。
        // 车机副驾屏左边那条 `NavBarWindow` 是 copilotshowapp 用 SYSTEM_ALERT_WINDOW
        // 叠的普通悬浮窗（ty=APPLICATION_OVERLAY），appops 一 deny 整条就没了、
        // 也不影响它自己的界面 —— 所以救屏时顺手 allow 回去。
        String navErr = restoreNavBar(c);
        String err = bringBack(c, displayId, true);
        if (err != null) {
            return err;
        }
        return navErr == null ? null : "桌面已拉回，但侧边栏权限没放回来：\n" + navErr;
    }

    /** 副驾屏左侧那条 NavBarWindow 所在的包（就是副屏桌面自己）。 */
    static final String NAVBAR_PKG = PASSENGER_PKG;
    /** 那条侧边栏靠这个 appop 才画得出来。 */
    static final String OP_OVERLAY = "SYSTEM_ALERT_WINDOW";

    /**
     * 把 copilotshowapp 的 `SYSTEM_ALERT_WINDOW` 权限强制恢复成 allow，
     * 让副屏左侧那条悬浮侧栏重新出现；已 allow 时什么都不改。
     */
    static String restoreNavBar(Context c) {
        if (c == null) {
            return "拿不到 Context";
        }
        int user = -1;
        for (int u : userCandidates()) {
            if (userHasPkg(c, u)) {
                user = u;
                break;
            }
        }
        String[] sets = user >= 0
                ? new String[]{
                        "appops set --user " + user + " " + NAVBAR_PKG + " " + OP_OVERLAY + " allow",
                        "appops set " + NAVBAR_PKG + " " + OP_OVERLAY + " allow"}
                : new String[]{"appops set " + NAVBAR_PKG + " " + OP_OVERLAY + " allow"};
        String last = null;
        for (String cmd : sets) {
            LocalAdb.Result r = LocalAdb.shell(c, cmd);
            if (!r.ok) {
                last = "本机 adb 不通，先允许一次 USB 调试。\n命令：" + cmd;
                continue;
            }
            String out = r.output == null ? "" : r.output.trim();
            if (looksBad(out)) {
                last = out + "\n命令：" + cmd;
                continue;
            }
            // 回读确认真的变成 allow（这条命令本身成功也可能被 ROM 忽略）
            if (opAllowed(c, user)) {
                return null;
            }
            last = "命令成功，但回读 appops 仍是 deny。\n命令：" + cmd;
        }
        return last;
    }

    /** 回读 appops 里那条权限现在是不是 allow。 */
    static boolean opAllowed(Context c, int user) {
        String cmd = (user >= 0 ? "appops get --user " + user + " " : "appops get ")
                + NAVBAR_PKG + " " + OP_OVERLAY;
        LocalAdb.Result r = LocalAdb.shell(c, cmd);
        if (!r.ok || r.output == null) {
            return false;
        }
        String out = r.output.toLowerCase(java.util.Locale.ROOT);
        return out.contains(OP_OVERLAY.toLowerCase(java.util.Locale.ROOT) + ": allow")
                || out.contains("allow");
    }

    private static String bringBack(Context c, int displayId, boolean poke) {
        if (c == null) {
            return "拿不到 Context";
        }
        if (displayId < 0 || displayId == Display.DEFAULT_DISPLAY) {
            NavService s = instance;
            return s != null && s.performGlobalAction(GLOBAL_ACTION_HOME)
                    ? null : "主屏 HOME 失败，检查无障碍服务有没有开";
        }
        // 已经停在副驾屏自己的桌面上，就不用再按了（救屏时除外：屏可能黑着，得照样补一下）
        if (!poke && PASSENGER_PKG.equals(topPackageOn(c, displayId))) {
            return NOOP;
        }
        // 注意：**不能**给副屏发 HOME 键。这块屏没有注册 home activity，
        // keyevent 3 只会把当前任务清掉、没人接管，整块屏直接黑掉（1.22 踩过）。
        // 也不能用进程内 startActivity —— Android 10 起后台启动被拦，命令照发、界面不动。
        // 唯一可靠的：从 shell 把它的 launcher activity 直接拉到那块屏上，already-running 的 task 会被提起。
        String err = startOnDisplay(c, displayId, poke);
        if (err == null) {
            return null;
        }
        // adb 不通就退回进程内启动，能起就起，起不来把原因带回去
        if (launchPassengerHome(c, displayId)) {
            return null;
        }
        if (launchHomeIntent(c, displayId)) {
            return null;
        }
        return err;
    }

    /** 用 adb 把副驾屏桌面拉到 displayId 上；成功返回 null，全失败返回最后一次的原因。 */
    private static String startOnDisplay(Context c, int displayId, boolean poke) {
        // user 要挨个试：副驾那块屏的 UI 多数跑在 user 10，`--user current` 在 shell 里
        // 指的是「当前前台用户」，开机后经常是 0，等于把桌面起在了另一个用户下，
        // 命令成功、那块屏却什么都不显示。所以先试本进程所在的用户，再 10，最后 0。
        String last = null;
        for (int u : userCandidates()) {
            if (!userHasPkg(c, u)) {
                continue;
            }
            String cmd = "am start --user " + u + " --display " + displayId
                    + " -a android.intent.action.MAIN"
                    + " -c android.intent.category.LAUNCHER -p " + PASSENGER_PKG;
            last = runStart(c, displayId, cmd, poke);
            if (last == null) {
                return null;
            }
        }
        String comp = launcherComponent(c);
        if (comp != null) {
            for (int u : userCandidates()) {
                if (!userHasPkg(c, u)) {
                    continue;
                }
                last = runStart(c, displayId, "am start --user " + u + " --display "
                        + displayId + " -n " + comp, poke);
                if (last == null) {
                    return null;
                }
            }
        }
        if (last == null) {
            return "那个包在自己这个用户下和 user 10 / 0 里都没装，没有能拉起来的副本。";
        }
        return last;
    }

    /**
     * 这个 user 下装没装 PASSENGER_PKG。只有明确读到「没装」才返回 false ——
     * 命令本身不支持、输出读不懂时一律当作「装了」，免得把唯一能用的那条路也筛掉。
     *
     * <p>作用是不去别的用户下瞎起 Activity：给没装这个包的 user 发 `am start`
     * 轻则报错、重则把整机切到那个用户，反而更糟。
     */
    private static boolean userHasPkg(Context c, int user) {
        LocalAdb.Result r = LocalAdb.shell(c,
                "pm list packages --user " + user + " " + PASSENGER_PKG);
        if (!r.ok || r.output == null) {
            return true;
        }
        String out = r.output.trim();
        String low = out.toLowerCase(java.util.Locale.ROOT);
        if (low.contains("unknown") || low.contains("error") || low.contains("exception")) {
            return true;
        }
        return out.contains("package:" + PASSENGER_PKG);
    }

    /** 要试的 user id：自己所在的那个（最可能对）、10（车机副驾屏常用）、0。 */
    private static int[] userCandidates() {
        java.util.LinkedHashSet<Integer> set = new java.util.LinkedHashSet<>();
        int mine = android.os.Process.myUid() / 100000;
        if (mine >= 0) {
            set.add(mine);
        }
        set.add(10);
        set.add(0);
        int[] out = new int[set.size()];
        int i = 0;
        for (Integer v : set) {
            out[i++] = v;
        }
        return out;
    }

    /** 跑一条 am start，成功（含「已把后台任务提到前面」）返回 null，否则返回原因。 */
    private static String runStart(Context c, int displayId, String cmd, boolean poke) {
        LocalAdb.Result r = LocalAdb.shell(c, cmd);
        if (!r.ok) {
            return "本机 adb 不通，先允许一次 USB 调试。\n命令：" + cmd;
        }
        String out = r.output == null ? "" : r.output.trim();
        boolean brought = out.toLowerCase(java.util.Locale.ROOT).contains("brought to the front");
        if (!brought && looksBad(out)) {
            return "副驾屏桌面没拉起来。\n" + out + "\n命令：" + cmd;
        }
        try {
            Thread.sleep(300L);
        } catch (InterruptedException ignored) {
        }
        if (PASSENGER_PKG.equals(topPackageOn(c, displayId))) {
            return null;
        }
        // 命令成功了但前台没变。救屏时才补输入事件 —— 这块屏常常要**收到一次输入事件**
        // 才真正画出画面（手动表现是「把侧边栏点开、再点一下屏就好了」）。
        // `⌂` 不走这里：正常切桌面不该往屏上发键和点。
        if (poke) {
            wake(c, displayId);
            if (PASSENGER_PKG.equals(topPackageOn(c, displayId))) {
                return null;
            }
        }
        return "命令发出去了，但那块屏的前台还不是 " + PASSENGER_PKG + "。\n"
                + out + "\n命令：" + cmd;
    }

    /**
     * 给那块屏送一次唤醒键：KEYCODE_WAKEUP(224) 把屏从休眠 / 假黑里叫起来。
     * 不再补「轻点」—— 恢复副屏不需要点击动作，免得误点到桌面上的控件。
     */
    private static void wake(Context c, int displayId) {
        LocalAdb.shell(c, "input -d " + displayId + " keyevent 224");
        try {
            Thread.sleep(260L);
        } catch (InterruptedException ignored) {
        }
    }

    /** 问系统要 copilotshowapp 的 launcher 组件名（`包/Activity`），拿到就缓存。 */
    private static String launcherComponent(Context c) {
        if (passengerComp != null) {
            return passengerComp;
        }
        LocalAdb.Result r = LocalAdb.shell(c,
                "cmd package resolve-activity --brief " + PASSENGER_PKG);
        if (r.ok && !TextUtils.isEmpty(r.output)) {
            for (String line : r.output.split("\n")) {
                String t = line.trim();
                if (t.startsWith(PASSENGER_PKG) && t.contains("/")) {
                    passengerComp = t;
                    return t;
                }
            }
        }
        return null;
    }

    /** adb 输出里出现这些词就当这条命令没成。 */
    private static boolean looksBad(String out) {
        String s = out == null ? "" : out.toLowerCase(java.util.Locale.ROOT);
        return s.contains("error") || s.contains("exception")
                || s.contains("denial") || s.contains("unknown")
                || s.contains("not found");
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

    // ---------------- 杀副屏当前应用（照工控分屏 TriSplit 的做法） ----------------

    /** 杀进程探测结果：要么 err 有值，要么 pkg 有值（system 标记是不是系统组件）。 */
    static final class KillTarget {
        final String pkg;
        final boolean system;
        final String err;

        KillTarget(String pkg, boolean system, String err) {
            this.pkg = pkg;
            this.system = system;
            this.err = err;
        }
    }

    /**
     * 工控分屏（TriSplit）同款：用 `am stack list` 找那块屏的任务栈顶层包名。
     *
     * <p>android 12 上 `dumpsys window displays` 的焦点行在车机 ROM 里经常读不到副屏，
     * TriSplit 走的是任务栈：RootTask 行带 displayId，下面紧跟的 taskId 行
     * 「: 包名/Activity」里的包名就是那块屏当前显示的应用（最后一个任务即栈顶）。
     *
     * @return 包名（可能是空串 = 那块屏没有任务）；null = adb 不通 / 没读到
     */
    private static Integer intAfter(String line, String key) {
        int at = line.indexOf(key);
        if (at < 0) {
            return null;
        }
        int p = at + key.length();
        int q = p;
        while (q < line.length() && Character.isDigit(line.charAt(q))) {
            q++;
        }
        if (q <= p) {
            return null;
        }
        try {
            return Integer.valueOf(line.substring(p, q));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String stackTopPackage(Context c, int displayId) {
        LocalAdb.Result r = LocalAdb.shell(c, "am stack list");
        if (!r.ok) {
            return null;
        }
        String out = r.output == null ? "" : r.output;
        // 同一个 display 上会堆着好几个 RootTask（后台不可见的应用也都在列表里），
        // 车机 ROM 的输出顺序不是按前后台排的：可见的那个 taskId 行带 visible=true，
        // 可能排在最前也可能排在中间。所以先按 RootTask 分块，优先取 visible=true 的块，
        // 没有 visible 标记时再退回最后一块（和工控分屏一致）。
        String visiblePkg = "";
        String lastPkg = "";
        int curDisplay = -1;
        String blockPkg = "";
        boolean blockVisible = false;
        for (String raw : out.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("RootTask id=")) {
                if (curDisplay == displayId && blockPkg.length() > 0) {
                    lastPkg = blockPkg;
                    if (blockVisible) {
                        visiblePkg = blockPkg;
                    }
                }
                Integer d = intAfter(line, "displayId=");
                curDisplay = d == null ? -1 : d.intValue();
                blockPkg = "";
                blockVisible = false;
            } else if (curDisplay == displayId && line.startsWith("taskId=")) {
                if (line.contains("visible=true")) {
                    blockVisible = true;
                }
                if (blockPkg.length() == 0) {
                    int sep = line.indexOf(": ");
                    if (sep <= 0) {
                        continue;
                    }
                    String rest = line.substring(sep + 2);
                    int slash = rest.indexOf('/');
                    if (slash <= 0) {
                        continue;
                    }
                    String cand = rest.substring(0, slash).trim();
                    int sp = cand.indexOf(' ');
                    if (sp > 0) {
                        cand = cand.substring(0, sp);
                    }
                    if (cand.length() > 0) {
                        blockPkg = cand;
                    }
                }
            }
        }
        if (curDisplay == displayId && blockPkg.length() > 0) {
            lastPkg = blockPkg;
            if (blockVisible) {
                visiblePkg = blockPkg;
            }
        }
        return visiblePkg.length() > 0 ? visiblePkg : lastPkg;
    }

    static KillTarget killProbe(Context c, int displayId) {
        String pkg = stackTopPackage(c, displayId);
        if (pkg == null) {
            return new KillTarget(null, false,
                    "adb 读不到 display " + displayId + " 的任务栈（先确认 USB 调试已授权）");
        }
        if (pkg.length() == 0) {
            return new KillTarget(null, false,
                    "display " + displayId + " 上没有正在运行的应用");
        }
        if (pkg.equals(c.getPackageName())) {
            return new KillTarget(null, false,
                    "display " + displayId + " 当前显示的是应用坞自己，不能杀（会把悬浮球一起关掉）");
        }
        return new KillTarget(pkg, isSystemPkg(c, pkg), null);
    }

    static boolean isSystemPkg(Context c, String pkg) {
        try {
            return (c.getPackageManager().getApplicationInfo(pkg, 0).flags
                    & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 工控分屏同款杀法：`am force-stop --user current <包名>`。
     * 不再走 am stack remove / 各 user 遍历，少绕几道弯，也不依赖 dumpsys 焦点解析。
     *
     * @return null = 已执行；否则是失败原因
     */
    static String killPassenger(Context c, int displayId, String pkg) {
        if (pkg == null || pkg.length() == 0) {
            return "没有拿到要杀的应用包名";
        }
        String cmd = "am force-stop --user current " + pkg;
        LocalAdb.Result r = LocalAdb.shell(c, cmd);
        if (!r.ok) {
            return "adb 通道不通，命令没发出去：\n" + r.output + "\n命令：" + cmd;
        }
        try {
            Thread.sleep(450L);
        } catch (InterruptedException ignored) {
        }
        String now = stackTopPackage(c, displayId);
        if (now != null && now.equals(pkg)) {
            return "命令发出去了（" + cmd + "），但 display " + displayId
                    + " 顶层还是 " + pkg + "——它可能被系统或自己又拉起来了";
        }
        return null;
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
