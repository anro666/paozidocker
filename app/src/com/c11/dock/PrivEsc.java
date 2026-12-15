package com.c11.dock;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Process;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * 实验性：照搬「拆狍子」的提权链，验证它能不能替我们省掉开机后的那一次 adb 授权点击。
 *
 * 作者的做法是：一旦拿到一次已授权的 adb shell，就用 shell 执行
 *   pm grant --user N <pkg> android.permission.WRITE_SECURE_SETTINGS
 *   settings put global/secure IS_BACK_PAGE 1
 * 让 App 从此自己持有 WRITE_SECURE_SETTINGS，后续改系统设置不再需要 shell。
 *
 * 我们加进来只是做验证 + 诊断：adbd 的信任名单是文件 /data/misc/adb/adb_keys，
 * WRITE_SECURE_SETTINGS 是「改 Settings 数据库」的权限，能不能写进那个文件，
 * 要在车机上实测（结果会原样显示在设置页）。
 */
final class PrivEsc {

    static final String PERM = "android.permission.WRITE_SECURE_SETTINGS";
    private static final String ADB_KEYS = "/data/misc/adb/adb_keys";

    private static final Object LOCK = new Object();
    private static boolean autoTried = false;

    private PrivEsc() {
    }

    static boolean has(Context c) {
        return c.checkSelfPermission(PERM) == PackageManager.PERMISSION_GRANTED;
    }

    /** App 自己的 userId（10 / 0），shell 里 pm grant / settings --user 用它。 */
    static String userOfApp() {
        return String.valueOf(Process.myUid() / 100000);
    }

    /**
     * 在已有授权的 adb 通道上执行作者那套 SafeGuard 命令，返回原始输出。
     * 注意：需要通道已经通了（主屏弹窗点过允许），否则 shell 会卡在授权超时。
     */
    static String escalate(Context c) {
        autoTried = true;
        synchronized (LOCK) {
            String u = userOfApp();
            String pkg = c.getPackageName();
            String cmd = "echo __WHO__=$(id -u)"
                    + "; pm grant --user " + u + " " + pkg + " " + PERM + " 2>&1; echo __GRANT_RC__=$?"
                    + "; settings put global IS_BACK_PAGE 1 2>&1; echo __GB__=$?"
                    + "; settings put --user " + u + " secure IS_BACK_PAGE 1 2>&1; echo __GS__=$?"
                    + "; settings get global IS_BACK_PAGE"
                    + "; dumpsys package " + pkg + " 2>/dev/null | grep -m1 " + PERM;
            LocalAdb.Result r = LocalAdb.shell(c, cmd);
            if (!r.ok) {
                return "adb 通道不通：" + r.output;
            }
            return r.output;
        }
    }

    /**
     * 提权之后，让 App 进程自己（不是 shell）去追加公钥到 /data/misc/adb/adb_keys。
     * 这一步同时验证两件事：App 能不能直接改写系统信任名单；adb_keys 对本机 App 的权限。
     */
    static String tryWriteAdbKeysAsApp(Context c) {
        String key = LocalAdb.myKeyText(c);
        String b64 = LocalAdb.keyB64(LocalAdb.myKeyText(c));
        if (key.length() == 0 || b64.length() == 0) {
            return "取不到本机公钥";
        }
        try {
            String cur = readText(new File(ADB_KEYS));
            if (cur != null && cur.contains(b64)) {
                return "App 可读：公钥已在 adb_keys 里";
            }
            FileOutputStream fo = new FileOutputStream(new File(ADB_KEYS), true);
            try {
                fo.write(("\n" + key + "\n").getBytes("UTF-8"));
                fo.flush();
            } finally {
                fo.close();
            }
            String back = readText(new File(ADB_KEYS));
            return back != null && back.contains(b64) ? "App 写入成功（重启免弹窗有望）" : "写入后回读不到";
        } catch (Throwable t) {
            return "App 直接写失败：" + t;
        }
    }

    private static String readText(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                }
                return bo.toString("UTF-8");
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 每个进程第一条 adb 通道通了之后自动试一次，像作者那样把权限固化下来。
     * 只在已有授权通道上执行，不会额外弹窗。
     */
    static void autoTry(Context c) {
        if (autoTried) {
            return;
        }
        autoTried = true;
        try {
            if (!has(c)) {
                escalate(c);
            }
        } catch (Throwable ignored) {
        }
    }
}
