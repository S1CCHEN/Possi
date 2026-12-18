package com.p2p;

import java.io.File;

/**
 * 影视仓（TVBox fork）内置 P2P 下载/直播引擎 Java 壳（对应原生 libjp.so）。
 *
 * 原版 com.p2p.P2PClass 混淆过，JNI 符号固定为 Java_com_p2p_P2PClass_*；
 * 这里按反汇编还原了构造流程和全部 native 方法签名，包名/类名必须保持一致原生库才能绑定。
 * 构造函数接收一个根目录：在 <root>/jpali 下建缓存目录，然后调 doxstarthttpd 起本地
 * P2P HTTP 服务（默认 8088），返回端口存进静态 a；静态 b 是本地缓存路径。
 */
public class P2PClass {

    private static boolean libLoaded;
    private static String loadError = "";

    /** 本地 P2P HTTP 端口（doxstarthttpd 返回值） */
    public static int a = 8088;
    /** 本地 P2P 缓存目录（原始类同名字段） */
    public static String b = "";

    static {
        try {
            System.loadLibrary("jp");
            libLoaded = true;
        } catch (Throwable t) {
            libLoaded = false;
            loadError = String.valueOf(t);
        }
    }

    public static boolean available() {
        return libLoaded;
    }

    public static String loadError() {
        return loadError;
    }

    /**
     * @param root 根目录（应用私有目录即可）；原版由 App 传入一个全局字符串
     */
    public P2PClass(String root) {
        String base = root == null || root.isEmpty()
                ? "/data/local/tmp" : root;
        b = base + "/jpali";
        try {
            File dir = new File(b);
            if (!dir.exists()) dir.mkdirs();
        } catch (Throwable ignored) {
        }
        if (!libLoaded) return;
        try {
            /* 原版固定鉴权串；不要改，改了 native 端校验不过 */
            int port = doxstarthttpd("TEST3E63BAAECDAA79BEAA91853490A69F08".getBytes(), base.getBytes());
            if (port > 0) a = port;
        } catch (Throwable t) {
            loadError = String.valueOf(t);
        }
    }

    /* ---------------- native 方法（名字/签名与 libjp.so 导出一致） ---------------- */

    private native void XGFilmCloseFile(long h);

    private native long XGFilmOpenFile(byte[] name);

    private native int XGFilmReadFile(long h, long pos, int len, byte[] buf);

    private native int dosetupload(int mode);

    private native void doxSetP2PPauseUpdate(int flag);

    private native int doxadd(byte[] task);

    private native int doxcheck(byte[] task);

    private native int doxdel(byte[] task);

    private native int doxdelall();

    private native int doxdownload(byte[] task);

    private native int doxendhttpd();

    private native String doxgetVersion();

    private native String doxgethostbynamehook(String host);

    private native String doxgetlocalAddress();

    private native String doxgettaskstat(int idx);

    private native int doxpause(byte[] task);

    private native int doxsave();

    private native int doxsetduration(int sec);

    private native int doxstart(byte[] task);

    private native int doxterminate();

    private native long getdownsize(int idx);

    private native long getfilesize(int idx);

    private native long getlocalfilesize(byte[] task);

    private native int getpercent();

    private native long getspeed(int idx);

    public native int doxstarthttpd(byte[] auth, byte[] path);

    /* ---------------- 原版公开包装（部分可回调调用的二进制插件可能用到） ---------------- */

    public void a(byte[] task) {
        try { doxadd(task); } catch (Throwable ignored) { }
    }

    public void b(byte[] task) {
        try { doxdel(task); } catch (Throwable ignored) { }
    }

    public void c(byte[] task) {
        try { doxpause(task); } catch (Throwable ignored) { }
    }

    public void d(byte[] task) {
        try { doxstart(task); } catch (Throwable ignored) { }
    }

    public String e() {
        try { return doxgetlocalAddress(); } catch (Throwable t) { return ""; }
    }

    /* ---------------- Possi 额外状态查询 ---------------- */

    public String version() {
        try { return doxgetVersion(); } catch (Throwable t) { return ""; }
    }

    public String localAddress() {
        try { return doxgetlocalAddress(); } catch (Throwable t) { return ""; }
    }

    public String taskStat(int idx) {
        try { return doxgettaskstat(idx); } catch (Throwable t) { return ""; }
    }

    public int percent() {
        try { return getpercent(); } catch (Throwable t) { return 0; }
    }

    public long speed(int idx) {
        try { return getspeed(idx); } catch (Throwable t) { return 0L; }
    }

    public int add(byte[] task) {
        try { return doxadd(task); } catch (Throwable t) { return -1; }
    }

    public int start(byte[] task) {
        try { return doxstart(task); } catch (Throwable t) { return -1; }
    }

    public int pause(byte[] task) {
        try { return doxpause(task); } catch (Throwable t) { return -1; }
    }

    public int del(byte[] task) {
        try { return doxdel(task); } catch (Throwable t) { return -1; }
    }

    public void stopAll() {
        try { doxterminate(); } catch (Throwable ignored) { }
        try { doxendhttpd(); } catch (Throwable ignored) { }
    }
}
