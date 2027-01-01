package com.c11.dock;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.content.DialogInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 检查更新（1.86 起）：
 *  - 只读 GitHub Releases 最新版：api.github.com/repos/anro666/paozidocker/releases/latest
 *  - 只有远端 tag 版本号 > 本机 versionName 时才提示；没更高版本、或请求/解析任何一步失败，
 *    自动检查一律不做任何动作（不弹 toast、不写状态栏）
 *  - 点「下载更新」用系统 DownloadManager 把 release 里的 apk 下到本机 Download 文件夹
 */
final class Update {

    private static final String API = "https://api.github.com/repos/anro666/paozidocker/releases/latest";
    /** 自动检查最少间隔，避免来回切页面时反复请求 GitHub。 */
    private static final long AUTO_GAP_MS = 5 * 60 * 1000L;
    private static long lastAutoAt = 0L;
    /** 已经提示过的版本，同一版本在一次进程生命周期里只弹一次。 */
    private static String promptedTag = "";

    private Update() {
    }

    private static final class Rel {
        String tag;      // 去掉 v 前缀的版本号，如 1.86
        String apkUrl;   // 可直接下载的 apk 资产地址
        String apkName;  // 资产文件名，如 paozidocker-1.86.apk
    }

    private static final class Result {
        boolean ok;      // 请求 + 解析成功（不管有没有新版本）
        Rel rel;         // 有更高版本且带 apk 资产时才非空
    }

    /** 每次点进主界面时调用：静默检查，有新版本才弹提示，其余情况完全无动作。 */
    static void checkOnEntry(final Activity act) {
        long now = System.currentTimeMillis();
        if (now - lastAutoAt < AUTO_GAP_MS) {
            return;
        }
        lastAutoAt = now;
        final String cur = versionOf(act);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                Result res = fetch(cur);
                if (!res.ok || res.rel == null) {
                    return;
                }
                final Rel r = res.rel;
                mainPost(new Runnable() {
                    @Override
                    public void run() {
                        if (act.isFinishing() || act.isDestroyed()) {
                            return;
                        }
                        if (r.tag.equals(promptedTag)) {
                            return;
                        }
                        promptedTag = r.tag;
                        show(act, cur, r);
                    }
                });
            }
        }, "c11-update");
        t.setDaemon(true);
        t.start();
    }

    /** 「关于」页手动点「检查更新」：有新版就弹提示，已最新 / 失败各给一句反馈。 */
    static void checkManual(final Activity act) {
        final String cur = versionOf(act);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                final Result res = fetch(cur);
                mainPost(new Runnable() {
                    @Override
                    public void run() {
                        if (act.isFinishing() || act.isDestroyed()) {
                            return;
                        }
                        if (!res.ok) {
                            toast(act, "检查更新失败：打不开更新页面");
                        } else if (res.rel == null) {
                            toast(act, "已是最新版本 v" + cur);
                        } else {
                            show(act, cur, res.rel);
                        }
                    }
                });
            }
        }, "c11-update");
        t.setDaemon(true);
        t.start();
    }

    private static void show(final Activity act, String cur, final Rel r) {
        try {
            new AlertDialog.Builder(act)
                    .setTitle("发现新版本 v" + r.tag)
                    .setMessage("当前版本 v" + cur + "。\n点「下载更新」会把 "
                            + r.apkName + " 下载到本机 Download 文件夹，下完点通知安装。")
                    .setPositiveButton("下载更新", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            download(act, r);
                        }
                    })
                    .setNegativeButton("以后再说", null)
                    .show();
        } catch (Throwable ignored) {
        }
    }

    private static void download(Context c, Rel r) {
        try {
            DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) {
                toast(c, "系统下载服务不可用");
                return;
            }
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(r.apkUrl));
            req.setTitle(r.apkName);
            req.setDescription("狍子多屏应用坞更新 v" + r.tag);
            req.setMimeType("application/vnd.android.package-archive");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            String where = Environment.DIRECTORY_DOWNLOADS;
            if (Build.VERSION.SDK_INT >= 29) {
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, r.apkName);
            } else {
                // Android 9 及以下写公共 Download 目录要存储权限；没给就退到应用自己的 Download
                try {
                    req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, r.apkName);
                } catch (Throwable t) {
                    req.setDestinationInExternalFilesDir(c, Environment.DIRECTORY_DOWNLOADS, r.apkName);
                    where = "应用专属目录 Download";
                }
            }
            dm.enqueue(req);
            toast(c, "开始下载到 " + where + "/" + r.apkName);
        } catch (Throwable t) {
            toast(c, "下载失败：" + t.getClass().getSimpleName());
        }
    }

    // ---------------- 网络 + 解析 ----------------

    private static Result fetch(String cur) {
        Result out = new Result();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(API).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "paozidocker");
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return out;
            }
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            in.close();
            JSONObject o = new JSONObject(new String(bo.toByteArray(), "UTF-8"));
            out.ok = true;

            String tag = o.optString("tag_name", "").trim();
            String ver = stripV(tag);
            String curVer = stripV(cur == null ? "" : cur.trim());
            if (ver.length() == 0 || compare(ver, curVer) <= 0) {
                return out;
            }
            JSONArray assets = o.optJSONArray("assets");
            if (assets == null) {
                return out;
            }
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.optJSONObject(i);
                if (a == null) {
                    continue;
                }
                String an = a.optString("name", "");
                String au = a.optString("browser_download_url", "");
                if (an.toLowerCase().endsWith(".apk") && au.length() > 0) {
                    Rel r = new Rel();
                    r.tag = ver;
                    r.apkUrl = au;
                    r.apkName = an;
                    out.rel = r;
                    return out;
                }
            }
            return out;
        } catch (Throwable t) {
            // 打不开 / 超时 / 返回不是 JSON：当作没检查到东西
            return new Result();
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String stripV(String s) {
        if (s == null) {
            return "";
        }
        s = s.trim();
        if (s.startsWith("v") || s.startsWith("V")) {
            return s.substring(1).trim();
        }
        return s;
    }

    /** 按数字段比较版本号：a > b 返回正数。 */
    private static int compare(String a, String b) {
        String[] pa = a.split("[^0-9]+");
        String[] pb = b.split("[^0-9]+");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int x = i < pa.length ? num(pa[i]) : 0;
            int y = i < pb.length ? num(pb[i]) : 0;
            if (x != y) {
                return x < y ? -1 : 1;
            }
        }
        return 0;
    }

    private static int num(String s) {
        try {
            return s == null || s.length() == 0 ? 0 : Integer.parseInt(s);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String versionOf(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "0";
        }
    }

    private static void mainPost(Runnable r) {
        new Handler(Looper.getMainLooper()).post(r);
    }

    private static void toast(Context c, String s) {
        try {
            Toast.makeText(c.getApplicationContext(), s, Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
        }
    }
}
