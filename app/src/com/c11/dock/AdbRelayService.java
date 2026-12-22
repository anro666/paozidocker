package com.c11.dock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * 远程调试通道（反向 adb 中继）：
 *
 * <p>Android 的 VpnService 组网（EasyTier 手机版）只能转发"车机往外发起"的连接，
 * 外部连到车机虚拟 IP 的任何端口都进不来 —— 所以 5555 永远"不通"。
 * 本服务反着来：车机自己往外连到 NAS 的配对端口 {@link #NAS_HOST}:{@link #CAR_PORT}，
 * 同时连本机 127.0.0.1:5555，把两条 TCP 对接起来；电脑侧 adb 连 NAS 的
 * {@link #PC_PORT}（由 NAS 上的配对脚本把两边撮合），就能隔着网正常 adb 上车机，
 * 授权走 adb 自己的 RSA 流程（本机 localhost 连接 + 已持久化的公钥）。
 *
 * <p>断线自动重连（每 3 秒），开关状态存 {@link Prefs#adbRelay}。
 */
public final class AdbRelayService extends Service {

    /** NAS 在虚拟局域网里的地址（EasyTier 车机端从这里出站）。 */
    static final String NAS_HOST = "10.126.126.1";
    /** NAS 上「车机侧」配对端口：本服务连接它。 */
    static final int CAR_PORT = 35556;
    /** NAS 上「电脑侧」配对端口：adb connect 走它。 */
    static final int PC_PORT = 35555;
    /** 车机本机 adbd 端口。 */
    static final int CAR_ADB_PORT = 5555;

    private static final int NOTIF_ID = 1002;
    private static final String CHANNEL = "adb_relay";

    private static volatile boolean sRunning = false;

    static boolean isRunning() {
        return sRunning;
    }

    static void start(Context c) {
        try {
            Intent i = new Intent(c, AdbRelayService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (Throwable ignored) {
        }
    }

    static void stop(Context c) {
        try {
            c.stopService(new Intent(c, AdbRelayService.class));
        } catch (Throwable ignored) {
        }
    }

    private volatile boolean running = false;
    private Thread worker;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        startForegroundCompat();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!running) {
            running = true;
            sRunning = true;
            worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    relayLoop();
                }
            }, "adb-relay");
            worker.start();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        sRunning = false;
        if (worker != null) {
            worker.interrupt();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** 主循环：配对成功就搬运字节，任何一端断了就等 3 秒重来，直到服务被关掉。 */
    private void relayLoop() {
        while (running) {
            Socket nas = null;
            Socket adb = null;
            try {
                nas = new Socket();
                nas.connect(new InetSocketAddress(NAS_HOST, CAR_PORT), 5000);
                nas.setTcpNoDelay(true);
                adb = new Socket();
                adb.connect(new InetSocketAddress("127.0.0.1", CAR_ADB_PORT), 3000);
                adb.setTcpNoDelay(true);
                notifyStatus("通道已接通（" + NAS_HOST + " ↔ 本机 adb）");
                Thread up = pump(nas, adb);
                Thread down = pump(adb, nas);
                up.join();
                down.join();
                notifyStatus("通道断开，3 秒后重连…");
            } catch (InterruptedException ie) {
                break;
            } catch (Throwable t) {
                notifyStatus("连不上 NAS（" + NAS_HOST + ":" + CAR_PORT + "），3 秒后重试…");
            } finally {
                quietClose(nas);
                quietClose(adb);
            }
            if (!running) {
                break;
            }
            try {
                Thread.sleep(3000L);
            } catch (InterruptedException ie) {
                break;
            }
        }
    }

    /** 单向搬运线程。 */
    private Thread pump(final Socket from, final Socket to) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    InputStream in = from.getInputStream();
                    OutputStream out = to.getOutputStream();
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        out.flush();
                    }
                } catch (Throwable ignored) {
                } finally {
                    quietClose(from);
                    quietClose(to);
                }
            }
        }, "relay-pump");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void quietClose(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private void notifyStatus(String text) {
        main.post(new Runnable() {
            @Override
            public void run() {
                try {
                    NotificationManager nm =
                            (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                    Notification n = buildNotification(text);
                    if (nm != null && n != null) {
                        nm.notify(NOTIF_ID, n);
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private Notification buildNotification(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL, "远程调试通道", NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(ch);
                Notification.Builder b = new Notification.Builder(this, CHANNEL)
                        .setSmallIcon(R.drawable.ball)
                        .setContentTitle("远程调试通道")
                        .setContentText(text)
                        .setOngoing(true);
                return b.build();
            }
            Notification.Builder b = new Notification.Builder(this)
                    .setSmallIcon(R.drawable.ball)
                    .setContentTitle("远程调试通道")
                    .setContentText(text)
                    .setOngoing(true);
            return b.build();
        } catch (Throwable t) {
            return null;
        }
    }

    private void startForegroundCompat() {
        try {
            Notification n = buildNotification("待机中，等待接通…");
            if (Build.VERSION.SDK_INT >= 26) {
                startForeground(NOTIF_ID, n);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable ignored) {
        }
    }
}
