package com.possi.tvbox;

import android.content.Context;
import android.content.SharedPreferences;

import com.p2p.P2PClass;

import java.net.URLEncoder;

/**
 * P2P / TVBus 直播引擎适配层。
 *
 * 影视仓 6.1.9 里 com.tvbus.engine.TVCore 声明了 System.loadLibrary("tvcore")，
 * 但 APK 里并没有 libtvcore.so（也没有任何业务代码引用 TVCore，只剩一个空壳 Service）；
 * 真正随包发布、在 App.onCreate 里初始化的 P2P 引擎是 com.p2p.P2PClass + libjp.so。
 * 所以 Possi 的适配方案是：
 *   - 把真引擎 libjp.so 打包进 armeabi-v7a，Java 壳 com.p2p.P2PClass 按原 JNI 签名还原；
 *   - com.tvbus.engine.TVCore / TVListener / TVService 做成兼容层，统一委托到 P2PEngine；
 *   - 设置里可开关「P2P 直播引擎」，开启后遇到 p2p:// / tvbus:// / jp:// 协议会改写到
 *     本地 P2P HTTP 服务（127.0.0.1:8088），普通 http(s) 频道不受影响。
 */
public final class P2PEngine {

    private static final String PREFS = "possi_settings";
    private static P2PClass core;
    private static int port;
    private static String cacheDir = "";
    private static String lastError = "";
    private static boolean started;

    private P2PEngine() {
    }

    static synchronized boolean enabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("p2pOn", false);
    }

    static synchronized void setEnabled(Context ctx, boolean on) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("p2pOn", on).apply();
        if (on) start(ctx);
        else stop();
    }

    static synchronized boolean start(Context ctx) {
        if (started && core != null) return true;
        if (ctx == null) return false;
        try {
            if (!P2PClass.available()) {
                lastError = "libjp not available: " + P2PClass.loadError();
                SpiderHost.note("P2P: " + lastError);
                return false;
            }
            String root = new java.io.File(ctx.getFilesDir(), "p2p").getAbsolutePath();
            core = new P2PClass(root);
            port = P2PClass.a;
            cacheDir = P2PClass.b;
            started = port > 0;
            lastError = started ? "" : "httpd not started";
            SpiderHost.note("P2P: port=" + port + " cache=" + cacheDir);
            return started;
        } catch (Throwable t) {
            lastError = String.valueOf(t);
            SpiderHost.note("P2P start fail: " + lastError);
            return false;
        }
    }

    static synchronized void stop() {
        try {
            if (core != null) core.stopAll();
        } catch (Throwable ignored) {
        }
        started = false;
        port = 0;
    }

    static synchronized int port() {
        return started ? port : 0;
    }

    static synchronized String cacheDir() {
        return cacheDir == null ? "" : cacheDir;
    }

    static synchronized String lastError() {
        return lastError == null ? "" : lastError;
    }

    static synchronized String status(Context ctx) {
        if (!started && enabled(ctx)) start(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append("{\"enabled\":").append(enabled(ctx));
        sb.append(",\"running\":").append(started && core != null);
        sb.append(",\"port\":").append(started ? port : 0);
        sb.append(",\"cache\":\"").append(esc(cacheDir)).append("\"");
        sb.append(",\"error\":\"").append(esc(lastError)).append("\"");
        if (started && core != null) {
            String ver = core.version();
            String addr = core.localAddress();
            if (ver != null) sb.append(",\"version\":\"").append(esc(ver)).append("\"");
            if (addr != null) sb.append(",\"local\":\"").append(esc(addr)).append("\"");
        }
        sb.append("}");
        return sb.toString();
    }

    /**
     * 只改写专用 P2P 协议（p2p:// / tvbus:// / jp://）到本地 P2P HTTP 服务；
     * 普通 http(s) 直播流保持原样，避免把正常频道改坏。
     */
    static String adaptUrl(Context ctx, String url) {
        if (url == null) return "";
        String u = url.trim();
        String lower = u.toLowerCase(java.util.Locale.ROOT);
        if (!lower.startsWith("p2p://") && !lower.startsWith("tvbus://") && !lower.startsWith("jp://")) {
            return url;
        }
        if (!enabled(ctx)) return url;
        int p = port();
        if (p <= 0 && start(ctx)) p = port();
        if (p <= 0) return url;
        String rest = u.substring(u.indexOf("://") + 3);
        try {
            return "http://127.0.0.1:" + p + "/" + URLEncoder.encode(rest, "UTF-8");
        } catch (Throwable t) {
            return url;
        }
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
