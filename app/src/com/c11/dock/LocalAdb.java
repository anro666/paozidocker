package com.c11.dock;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.zip.CRC32;

/**
 * 用本机 127.0.0.1:5555 上的 adb 通道跑 shell 命令 —— 不用 root，也不用电脑。
 *
 * 原理：车机的 adbd 一直监听 5555（persist.adb.tcp.port），App 在本地回环上做一次
 * 标准 adb 握手，拿到的 shell 权限就是 adb shell 的权限。
 *
 * 关于那个「允许 USB 调试吗」弹窗：它是 adbd 在**每条新传输通道**上要密钥时才弹的。
 * 1.16 及以前每条命令都新建一次连接，于是每按一次「返回」就弹一次 —— 而且这台车的 ROM
 * 并不把公钥写进 /data/misc/adb/adb_keys，勾「始终允许」等于白勾。
 * 所以这里改成**一条连接反复用**：握手一次，之后所有命令都在这条通道上开子流（OPEN/WRTE/CLSE）。
 * 一个 App 进程生命周期里最多只弹一次授权。
 *
 * 为了不依赖 SHA-1/SHA-256、字节序这些版本差异，握手时依次试 4 种签名组合，
 * 全不通用就直接递公钥（弹一次窗），成功后把有效的组合记下来，下次直连。
 */
final class LocalAdb {

    static final int DEFAULT_PORT = 5555;

    private static final int A_CNXN = 0x4e584e43;
    private static final int A_AUTH = 0x48545541;
    private static final int A_OPEN = 0x4e45504f;
    private static final int A_OKAY = 0x59414b4f;
    private static final int A_CLSE = 0x45534c43;
    private static final int A_WRTE = 0x45545257;

    private static final int AUTH_TOKEN = 1;
    private static final int AUTH_SIGNATURE = 2;
    private static final int AUTH_PUBKEY = 3;

    private static final byte[] EMPTY = new byte[0];

    private static final String SP = "adbkey";
    private static final String K_PRIV = "priv";
    private static final String K_PUB = "pub";
    private static final String K_VARIANT = "variant";
    /** 公钥有没有成功写进系统 adb_keys（写进去了重启后就不用再手动授权）。 */
    private static final String K_PERSISTED = "persisted";
    /** 每个进程第一次通道握手成功后自动试写一次 adb_keys，只试一次。 */
    private static boolean persistChecked = false;

    /**
     * 1.39/1.40 测试用固定密钥：由本机新生成的 RSA-2048（不是从 TriSplit 解出来的那把）。
     * 注意 FIXED_PRIV_B64 必须是 PKCS#8 DER（openssl pkcs8 -topk8 -nocrypt）的 base64，
     * 不能是 PKCS#1（openssl genpkey 直接出的 DER 有时是 PKCS#1，Android KeyFactory 解析
     * 会失败/异常，导致握手签名验不过，adbd 每次都弹授权框）。
     * 公钥已在车机 /data/misc/adb/adb_keys（c11dock@c11，alwaysAllow）；签名验过后重启免弹窗。
     */
    private static final String FIXED_PRIV_B64 =
            "MIIEvAIBADANBgkqhkiG9w0BAQEFAASCBKYwggSiAgEAAoIBAQCjFnqYGb0KU80ImXJetQL6vXFyjPAPt57raNVR+cwlHvOCWtCr"
            + "IFy6wcaa9F/beWRI1tLqqS6SwZK/SAv11e576eSOXNsXdvZUMKHj+HIAiMqpjRMqdNiykljQ15W43sqvo35LhTzMfPSNXGTlwqn8"
            + "twRavXqUQlFu7s4af+fiDrsnLTphKp15a+dmI7dRSn+YBAZd00Iea+/ph8Wp9h3Tznf4DbJYq8zSegSVnYuCWNh8ntaj9hQ69i0g"
            + "cQeu9R80LE+BdOh9DQj4KzMMlxsS7rSkVA1pkN5snVBqQ5K9wvEWzUescrUfV/PRkFZm11yj+eQV3EUmQRzqSwPPc0jtAgMBAAEC"
            + "ggEAD7r/OysflHhUMMdzarzx5+zpUH+70TN7kcBMWlPwtwayI5L0r2gRM0OCj3d3xLJQrasbr/exxTg3mj/URRnyUiOgYINTVjZd"
            + "+LpLuzK/dQ68rlFfSMgsqKWJPI4Dl0/VMM8uKas7aIvuHxgLQWAfFLMzqWu/GYxmBDNNHO0H/3VKg/PMSqvVhrLEqmEI1Rdkpnum"
            + "6jn8G0udse/Z/AMtLEu36LpsBTtvjWreF8Wg74DT25FT3ByDW5hjTz1FlQ+wwveW+r7aN88VgwXliMw6U/mdFqoZN82DvZNC41+Q"
            + "wPhjeQyENMLF4AnPrWHlBs7duFJ+KMHY4VgA8qTJ9uxFrwKBgQDfZyx6GNaAMeTPXmD4tNsYY+0tmfG6jfhMIUlYoOPoqGxz5d/i"
            + "pdWYvxe7vSE23z9b/hjfd7tat7eRVqJgfyoDBMlu2R0/AjuA4WLRR4GY96/roqQoWjIVTBaduzeuFRMcRuNKEvL8UIHXclUphlkF"
            + "kz1X0B3WjT83tsy+KXtaBwKBgQC64lYq7mO7AnufS7djcvO4drNEK7fFTeRwcd4qVSgDLQHXT4xhWftaVP97LdODr7dXSv+QTmgg"
            + "0p5pEUhs9hz63GuChcnKeZyPMz2HNNkOSkYd5j37kqSovcBgcGTVdFyZGr0ScurVZzPZ1YPJsGoib0U92JXW4FhkKyYwRuwYawKB"
            + "gCbWJ8w9/yQgCFfoX1E9F42A6Z1w0q4Muip56udGaPhsNxZa0vXywFQifDy930VLwBb88FQA24gkwfu5JNdDpAkMTvw/MC9g8vkv"
            + "tV8OYEA4ZtO+3WzKaUR8ir326vIPZdgXlrGs46LrV/cdQCLM4TLv6s0WN+mxelj0JVm1mmUHAoGACXYoEqhbGD6574iv0jMhr7ci"
            + "wFLOTQjyhdbd/pqtGewPac03OD6MATjIbn4VdVdSGvNLGQ0/LFo9duhPGGUldnXuY39Ohhe+G2nmtY+xZY3RGvZrMO9tsrVYpglK"
            + "sZvgjEfURrjWttMwxtiOgYmS9gdYJBdxDp3xG7Erj8onbd0CgYB8tIVfPyuI1OrqiwMGblSW+MX10e1x2FgN86I69K2/eSiZ4IxQ"
            + "nxdZs/fF3cupcUxE5G/zt/EBEngUVudVA7Nq/GE0GwOpzNuJx1cyOZcPuDi5YEVhpyrmEWwGLM7ta+/HliWHF37RX/+cmn4OWJUe"
            + "UPf+e5xyg68gaisR8qoH1g==";

    private static final String FIXED_PUB_B64 =
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAoxZ6mBm9ClPNCJlyXrUC+r1xcozwD7ee62jVUfnMJR7zglrQqyBcusHG"
            + "mvRf23lkSNbS6qkuksGSv0gL9dXue+nkjlzbF3b2VDCh4/hyAIjKqY0TKnTYspJY0NeVuN7Kr6N+S4U8zHz0jVxk5cKp/LcEWr16"
            + "lEJRbu7OGn/n4g67Jy06YSqdeWvnZiO3UUp/mAQGXdNCHmvv6YfFqfYd0853+A2yWKvM0noElZ2LgljYfJ7Wo/YUOvYtIHEHrvUf"
            + "NCxPgXTofQ0I+CszDJcbEu60pFQNaZDebJ1QakOSvcLxFs1HrHK1H1fz0ZBWZtdco/nkFdxFJkEc6ksDz3NI7QIDAQAB";

    /** 一条通道只留一份，命令串行跑。 */
    private static final Object LOCK = new Object();
    private static Session session;

    private LocalAdb() {
    }

    /** 执行结果。ok 只表示"通道通了、命令发出去了"，命令本身的报错看 output。 */
    static final class Result {
        final boolean ok;
        final String output;

        Result(boolean ok, String output) {
            this.ok = ok;
            this.output = output == null ? "" : output;
        }
    }

    /** 握手阶段的硬失败（要原样报给用户），和网络异常分开。 */
    private static final class AdbError extends Exception {
        AdbError(String m) {
            super(m);
        }
    }

    /**
     * 跑一条 shell 命令。复用同一条连接：只有在通道断了（adbd 重启、车机休眠醒来）时才重新握手，
     * 重新握手可能会再弹一次授权。
     */
    static Result shell(Context ctx, String cmd) {
        synchronized (LOCK) {
            String lastWhy = null;
            for (int attempt = 0; attempt < 2; attempt++) {
                Session s = session;
                try {
                    if (s == null || s.closed) {
                        s = Session.open(ctx);
                        session = s;
                    }
                    String text = s.exec(cmd);
                    if (text != null) {
                        // 通道已经通了，顺手把公钥写进 adb_keys（同一条已授权通道，不会再弹窗）
                        maybePersist(ctx, s);
                        return new Result(true, text.trim());
                    }
                    // 这条通道废了，下一轮重新握手
                    s.close();
                    session = null;
                    lastWhy = "adb 通道在命令执行中断开";
                } catch (AdbError e) {
                    session = null;
                    return new Result(false, e.getMessage());
                } catch (ConnectException e) {
                    session = null;
                    return new Result(false, "连不上 127.0.0.1:" + DEFAULT_PORT
                            + "\n车机的无线调试没开。到工程模式里把「无线 adb」打开一次，"
                            + "或者用手机连一下车机再回来。");
                } catch (SocketTimeoutException e) {
                    session = null;
                    if (s != null) {
                        s.close();
                    }
                    return new Result(false, "等车机授权超时。\n"
                            + "看主屏有没有弹「允许 USB 调试吗」——点「允许」就行；"
                            + "没弹窗就是无线调试没开。");
                } catch (Throwable t) {
                    session = null;
                    if (s != null) {
                        s.close();
                    }
                    return new Result(false, "adb 通道出错：" + t);
                }
            }
            return new Result(false, lastWhy == null ? "adb 通道不可用" : lastWhy);
        }
    }

    /** 主动断开复用的连接（换密钥、或者想强制重新握手时用）。 */
    static void reset() {
        synchronized (LOCK) {
            if (session != null) {
                session.close();
                session = null;
            }
        }
    }

    // ---------------- adb 传输通道 ----------------

    /** 一条握手完成的连接，可以在上面反复开 shell 子流。 */
    private static final class Session {

        private final Socket sock;
        private final InputStream in;
        private final OutputStream out;
        private int nextId = 1;
        private boolean closed;

        private Session(Socket sock, InputStream in, OutputStream out) {
            this.sock = sock;
            this.in = in;
            this.out = out;
        }

        static Session open(Context ctx) throws Exception {
            KeyPair kp = keyPair(ctx);
            Socket sock = new Socket();
            try {
                sock.connect(new InetSocketAddress("127.0.0.1", DEFAULT_PORT), 5000);
                sock.setTcpNoDelay(true);
                // 认证阶段可能要等用户在车机上点「允许」，给足时间
                sock.setSoTimeout(90000);
                InputStream in = sock.getInputStream();
                OutputStream out = sock.getOutputStream();

                send(out, A_CNXN, 0x01000000, 4096, "host::c11dock\0".getBytes("UTF-8"));

                int known = knownVariant(ctx);
                int tries = 0;
                int frames = 0;
                int pubCount = 0;
                int used = -1;
                boolean pubSent = false;
                boolean authed = false;

                while (!authed) {
                    if (++frames > 40 || pubCount > 3) {
                        throw new AdbError("握手没谈成（公钥递了 " + pubCount + " 次仍不认）。\n"
                                + "这台车的 adbd 可能只认固定密钥，先继续用命令行的办法：\n"
                                + "adb shell appops set " + MainActivity.BAR_PKG
                                + " SYSTEM_ALERT_WINDOW deny");
                    }
                    Msg m = read(in);
                    if (m.cmd == A_CNXN) {
                        authed = true;
                        break;
                    }
                    if (m.cmd != A_AUTH) {
                        continue;
                    }
                    if (m.arg0 == AUTH_PUBKEY) {
                        // 设备明确要公钥
                        send(out, A_AUTH, AUTH_PUBKEY, 0, pubKeyPayload(kp));
                        pubSent = true;
                        pubCount++;
                        tries++;
                        continue;
                    }
                    int v = variantFor(known, tries);
                    if (v >= 0) {
                        send(out, A_AUTH, AUTH_SIGNATURE, 0, sign(kp, m.data, v));
                        used = v;
                    } else {
                        send(out, A_AUTH, AUTH_PUBKEY, 0, pubKeyPayload(kp));
                        pubSent = true;
                        pubCount++;
                    }
                    tries++;
                }

                if (pubSent) {
                    // 公钥刚被接受：清掉旧的变体记录，下次重新探一遍
                    forgetVariant(ctx);
                } else if (used >= 0) {
                    rememberVariant(ctx, used);
                }

                sock.setSoTimeout(20000);
                return new Session(sock, in, out);
            } catch (Throwable t) {
                try {
                    sock.close();
                } catch (Throwable ignored) {
                }
                throw t;
            }
        }

        /** 执行一条命令；通道已经废了返回 null（调用方重新握手）。 */
        String exec(String cmd) {
            if (closed) {
                return null;
            }
            final int id = nextId++;
            try {
                send(out, A_OPEN, id, 0, ("shell:" + cmd).getBytes("UTF-8"));
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                while (true) {
                    Msg m = read(in);
                    if (m.cmd == A_WRTE) {
                        buf.write(m.data, 0, m.data.length);
                        send(out, A_OKAY, id, m.arg0, null);
                    } else if (m.cmd == A_CLSE) {
                        send(out, A_CLSE, id, m.arg0, null);
                        break;
                    }
                    // A_OKAY / A_CNXN 之类的忽略
                }
                return buf.toString("UTF-8");
            } catch (EOFException e) {
                closed = true;
                return null;
            } catch (IOException e) {
                closed = true;
                return null;
            }
        }

        void close() {
            closed = true;
            try {
                sock.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class Msg {
        int cmd;
        int arg0;
        int arg1;
        byte[] data = EMPTY;
    }

    private static Msg read(InputStream in) throws IOException {
        byte[] h = new byte[24];
        readFully(in, h, 24);
        Msg m = new Msg();
        m.cmd = getInt(h, 0);
        m.arg0 = getInt(h, 4);
        m.arg1 = getInt(h, 8);
        int len = getInt(h, 12);
        if (len < 0) {
            len = 0;
        }
        if (len > 1024 * 1024) {
            throw new IOException("payload 异常: " + len);
        }
        if (len > 0) {
            m.data = new byte[len];
            readFully(in, m.data, len);
        }
        return m;
    }

    private static void send(OutputStream out, int cmd, int a0, int a1, byte[] data) throws IOException {
        byte[] d = data == null ? EMPTY : data;
        if (d.length == 0) {
            d = EMPTY;
        }
        byte[] h = new byte[24];
        putInt(h, 0, cmd);
        putInt(h, 4, a0);
        putInt(h, 8, a1);
        putInt(h, 12, d.length);
        CRC32 crc = new CRC32();
        crc.update(d, 0, d.length);
        putInt(h, 16, (int) crc.getValue());
        putInt(h, 20, ~cmd);
        out.write(h);
        if (d.length > 0) {
            out.write(d);
        }
        out.flush();
    }

    private static void readFully(InputStream in, byte[] b, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(b, off, len - off);
            if (n <= 0) {
                throw new EOFException();
            }
            off += n;
        }
    }

    private static int getInt(byte[] b, int off) {
        return (b[off] & 0xff)
                | ((b[off + 1] & 0xff) << 8)
                | ((b[off + 2] & 0xff) << 16)
                | ((b[off + 3] & 0xff) << 24);
    }

    private static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xff);
        b[off + 1] = (byte) ((v >>> 8) & 0xff);
        b[off + 2] = (byte) ((v >>> 16) & 0xff);
        b[off + 3] = (byte) ((v >>> 24) & 0xff);
    }

    // ---------------- 密钥 ----------------

    private static KeyPair keyPair(Context ctx) throws Exception {
        // 优先用内置固定密钥（1.39 新生成的独立密钥，公钥尚未写入车机 adb_keys）：
        // 首次连接会触发一次「允许 USB 调试吗」，勾「一律允许」后 adbd 会把它写进 adb_keys，
        // 之后重启 / 重装 / 清数据都免弹窗。用来实测新车上装 App 的首次授权 + 永久化流程。
        try {
            KeyFactory kf = KeyFactory.getInstance("RSA");
            RSAPrivateKey priv = (RSAPrivateKey) kf.generatePrivate(
                    new PKCS8EncodedKeySpec(Base64.decode(FIXED_PRIV_B64, Base64.NO_WRAP)));
            RSAPublicKey pub = (RSAPublicKey) kf.generatePublic(
                    new X509EncodedKeySpec(Base64.decode(FIXED_PUB_B64, Base64.NO_WRAP)));
            return new KeyPair(pub, priv);
        } catch (Throwable ignored) {
            // 理论上不会发生；失败再退回原来的随机密钥逻辑
        }
        SharedPreferences sp = ctx.getApplicationContext()
                .getSharedPreferences(SP, Context.MODE_PRIVATE);
        String privB64 = sp.getString(K_PRIV, null);
        String pubB64 = sp.getString(K_PUB, null);
        if (privB64 != null && pubB64 != null) {
            try {
                KeyFactory kf = KeyFactory.getInstance("RSA");
                RSAPrivateKey priv = (RSAPrivateKey) kf.generatePrivate(
                        new PKCS8EncodedKeySpec(Base64.decode(privB64, Base64.NO_WRAP)));
                RSAPublicKey pub = (RSAPublicKey) kf.generatePublic(
                        new X509EncodedKeySpec(Base64.decode(pubB64, Base64.NO_WRAP)));
                return new KeyPair(pub, priv);
            } catch (Throwable ignored) {
                // 存坏了就重来
            }
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair kp = g.generateKeyPair();
        sp.edit()
                .putString(K_PRIV, Base64.encodeToString(kp.getPrivate().getEncoded(), Base64.NO_WRAP))
                .putString(K_PUB, Base64.encodeToString(kp.getPublic().getEncoded(), Base64.NO_WRAP))
                .apply();
        return kp;
    }

    private static int knownVariant(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE)
                .getInt(K_VARIANT, -1);
    }

    private static void rememberVariant(Context ctx, int v) {
        ctx.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE)
                .edit().putInt(K_VARIANT, v).apply();
    }

    private static void forgetVariant(Context ctx) {
        ctx.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE)
                .edit().remove(K_VARIANT).apply();
    }

    /** 0:SHA256 1:SHA1 2:SHA256+反转 3:SHA1+反转 4:DigestInfo(原始token, NONEwithRSA)；返回 -1 表示改用公钥。 */
    private static final int[] VARIANT_ORDER = {4, 1, 0, 2, 3};

    private static int variantFor(int known, int tries) {
        if (known >= 0 && known <= 4) {
            if (tries == 0) {
                return known;
            }
            int idx = 0;
            for (int i = 0; i < VARIANT_ORDER.length; i++) {
                int v = VARIANT_ORDER[i];
                if (v == known) {
                    continue;
                }
                if (idx == tries - 1) {
                    return v;
                }
                idx++;
            }
            return -1;
        }
        return tries < VARIANT_ORDER.length ? VARIANT_ORDER[tries] : -1;
    }

    private static byte[] sign(KeyPair kp, byte[] token, int variant) throws Exception {
        if (variant == 4) {
            // 这台车（零跑 ROM）的 adbd 校验方式：不重新哈希，直接把收到的 20 字节 token 当作摘要，
            // 放进 SHA-1 DigestInfo 后做 RSA PKCS#1 v1.5 签名（PKCS 上那个 adb.exe 就是这么签的）。
            // DigestInfo: SEQ(0x21) { SEQ(0x09){ OID sha1(1.3.14.3.2.26) + NULL }, OCTETSTRING(0x14) token }
            byte[] prefix = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};
            byte[] di = new byte[prefix.length + token.length];
            System.arraycopy(prefix, 0, di, 0, prefix.length);
            System.arraycopy(token, 0, di, prefix.length, token.length);
            Signature s = Signature.getInstance("NONEwithRSA");
            s.initSign(kp.getPrivate());
            s.update(di);
            return s.sign();
        }
        boolean sha1 = (variant == 1 || variant == 3);
        Signature s = Signature.getInstance(sha1 ? "SHA1withRSA" : "SHA256withRSA");
        s.initSign(kp.getPrivate());
        s.update(token);
        byte[] sig = s.sign();
        if (variant >= 2) {
            for (int i = 0, j = sig.length - 1; i < j; i++, j--) {
                byte tmp = sig[i];
                sig[i] = sig[j];
                sig[j] = tmp;
            }
        }
        return sig;
    }

    /** adbd 认的公钥格式：legacy RSAPublicKey 结构，base64 后接 " 用户名"。 */
    private static byte[] pubKeyPayload(KeyPair kp) {
        RSAPublicKey pub = (RSAPublicKey) kp.getPublic();
        BigInteger n = pub.getModulus();
        BigInteger e = pub.getPublicExponent();

        int bits = n.bitLength();
        int words = bits / 32;
        int len = words * 4;

        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = r32.subtract(n.mod(r32).modInverse(r32)).mod(r32);
        // rr = R^2 mod n，R = 2^bits
        BigInteger rr = BigInteger.ONE.shiftLeft(bits * 2).mod(n);

        byte[] nb = leBytes(n, len);
        byte[] rb = leBytes(rr, len);

        ByteBuffer bb = ByteBuffer.allocate(8 + len + len + 4).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(words);
        bb.putInt(n0inv.intValue());
        bb.put(nb);
        bb.put(rb);
        bb.putInt(e.intValue());

        String text = Base64.encodeToString(bb.array(), Base64.NO_WRAP) + " c11dock@c11";
        byte[] ascii = text.getBytes();
        byte[] withNul = new byte[ascii.length + 1];
        System.arraycopy(ascii, 0, withNul, 0, ascii.length);
        return withNul;
    }

    // ---------------- 诊断 / 抢救授权 ----------------

    /** 我们自己公钥的文本（"base64 注释"），adbd 写进 adb_keys 的就是这一串。 */
    static String myKeyText(Context ctx) {
        try {
            return new String(pubKeyPayload(keyPair(ctx)), "UTF-8").trim();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 公钥文本里空格前面那段 base64（adb_keys 里比对的就是它）。 */
    static String keyB64(String key) {
        if (key == null) {
            return "";
        }
        int sp = key.indexOf(' ');
        return sp > 0 ? key.substring(0, sp) : key;
    }

    /** 上次写 adb_keys 的结果（读 SharedPreferences，不会触发 adb 连接和授权弹窗）。 */
    static boolean persistedSaved(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE)
                .getBoolean(K_PERSISTED, false);
    }

    private static void setPersisted(Context ctx, boolean ok) {
        ctx.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE)
                .edit().putBoolean(K_PERSISTED, ok).apply();
    }

    /**
     * 通道刚通时自动试一次：公钥不在 adb_keys 里就直接追加，再 cat 回读确认。
     * 只在已经授权的同一条通道上跑，不会多弹授权窗；每个进程最多试一次。
     */
    private static void maybePersist(Context ctx, Session s) {
        if (persistChecked) {
            return;
        }
        persistChecked = true;
        try {
            String key = myKeyText(ctx);
            String b64 = keyB64(key);
            if (b64.length() == 0) {
                return;
            }
            String cur = s.exec("cat /data/misc/adb/adb_keys");
            if (cur != null && cur.contains(b64)) {
                setPersisted(ctx, true);
                return;
            }
            s.exec("printf '\\n%s\\n' '" + key + "' >> /data/misc/adb/adb_keys 2>&1");
            String back = s.exec("cat /data/misc/adb/adb_keys");
            setPersisted(ctx, back != null && back.contains(b64));
        } catch (Throwable ignored) {
        }
    }

    /**
     * 「永久授权 USB 调试」按钮：主动把公钥写进 /data/misc/adb/adb_keys 并回读验证。
     * 写进去以后 adbd 每次开机直接认这把钥匙，不用再手动点「允许 USB 调试」；
     * ROM 把文件设成 shell 只读时返回 false（普通 App 无法提权，只能每次重启点一次）。
     */
    static boolean persistNow(Context ctx) {
        synchronized (LOCK) {
            persistChecked = true;
            String key = myKeyText(ctx);
            String b64 = keyB64(key);
            if (b64.length() == 0) {
                setPersisted(ctx, false);
                return false;
            }
            Result r = shell(ctx, "cat /data/misc/adb/adb_keys");
            if (r.ok && r.output.contains(b64)) {
                setPersisted(ctx, true);
                return true;
            }
            if (!r.ok) {
                // adb 通道本身没通（弹窗还没点允许 / 无线调试没开）
                setPersisted(ctx, false);
                return false;
            }
            shell(ctx, "printf '\\n%s\\n' '" + key + "' >> /data/misc/adb/adb_keys 2>&1");
            Result back = shell(ctx, "cat /data/misc/adb/adb_keys");
            boolean ok = back.ok && back.output.contains(b64);
            setPersisted(ctx, ok);
            return ok;
        }
    }

    /**
     * 我们的公钥到底有没有被写进 /data/misc/adb/adb_keys。
     * 没写进去说明「始终允许」在这台车上不管用 —— 只能用复用的长连接把弹窗压到最少。
     */
    static boolean keyPersisted(Context ctx) {
        Result r = shell(ctx, "cat /data/misc/adb/adb_keys");
        if (!r.ok || r.output.length() == 0) {
            return false;
        }
        String b64 = keyB64(myKeyText(ctx));
        boolean ok = b64.length() > 0 && r.output.contains(b64);
        if (ok) {
            setPersisted(ctx, true);
        }
        return ok;
    }

    /**
     * 试着把公钥直接追加进 adb_keys —— 这正是「始终允许」本该做的事。
     * 有些 ROM 的 /data/misc/adb/adb_keys 对 shell 组是可写的，那就一次写好、永不再弹；
     * 不允许写（更常见）时什么都不会破坏，返回 false，调用方照实说明。
     */
    static boolean tryPersistKey(Context ctx) {
        if (keyPersisted(ctx)) {
            return true;
        }
        return persistNow(ctx);
    }

    private static byte[] leBytes(BigInteger v, int len) {
        byte[] be = v.toByteArray();
        byte[] out = new byte[len];
        for (int i = 0; i < len; i++) {
            int idx = be.length - 1 - i;
            out[i] = idx >= 0 ? be[idx] : 0;
        }
        return out;
    }
}
