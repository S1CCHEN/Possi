package com.possi.tvbox;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * 应用内更新：从 GitHub Release 流式下载 APK，并调起系统安装器。
 * 前端只负责检查版本和展示进度；下载地址校验、安装权限、FileProvider 都在这里处理。
 */
final class AppUpdater {
    private static final String DIR = "update";
    private static final String APK = "possi-update.apk";
    private static final String PART = "possi-update.apk.part";

    private static volatile boolean cancelFlag = false;
    private static volatile boolean downloading = false;
    private static volatile int downloadGen = 0;
    private static volatile boolean pendingInstall = false;

    private static final class Cancelled extends Exception {}

    private AppUpdater() {}

    static File apkFile(Context c) {
        return new File(new File(c.getCacheDir(), DIR), APK);
    }

    static boolean hasApk(Context c) {
        File f = apkFile(c);
        return f.isFile() && f.length() > 1024L * 1024L;
    }

    static String info(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            long code = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
            String abi = "";
            if (Build.SUPPORTED_64_BIT_ABIS != null && Build.SUPPORTED_64_BIT_ABIS.length > 0) {
                abi = Build.SUPPORTED_64_BIT_ABIS[0];
            } else if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) {
                abi = Build.SUPPORTED_ABIS[0];
            }
            String arch = abi.contains("arm64") ? "arm64" : (abi.contains("x86") ? "x86" : "armv7");
            JSONObject o = new JSONObject();
            o.put("code", code);
            o.put("name", pi.versionName == null ? "" : pi.versionName);
            o.put("abi", arch);
            return o.toString();
        } catch (Throwable e) {
            return "{}";
        }
    }

    private static boolean hostOk(URL u) {
        if (!"https".equalsIgnoreCase(u.getProtocol())) return false;
        String h = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
        return h.equals("github.com") || h.equals("api.github.com") || h.endsWith(".githubusercontent.com");
    }

    private static void emit(String json) {
        try {
            MainActivity.evalJs("window.__possiUpdate&&window.__possiUpdate(" + json + ");");
        } catch (Throwable ignored) {}
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s); } catch (Throwable e) { return -1L; }
    }

    /** 开始下载更新包；同一时间只允许一个任务。返回 false 表示地址不合法或已有任务在跑。 */
    static boolean download(final Activity act, String url) {
        synchronized (AppUpdater.class) {
            if (downloading) return false;
            downloading = true;
            cancelFlag = false;
        }
        final int gen = ++downloadGen;
        if (url == null || url.isEmpty()) {
            downloading = false;
            return false;
        }
        try {
            if (!hostOk(new URL(url))) {
                downloading = false;
                return false;
            }
        } catch (Throwable t) {
            downloading = false;
            return false;
        }

        final Context app = act.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                File dir = new File(app.getCacheDir(), DIR);
                if (!dir.exists()) dir.mkdirs();
                File part = new File(dir, PART);
                File apk = new File(dir, APK);
                if (part.exists()) part.delete();
                HttpURLConnection conn = null;
                InputStream in = null;
                FileOutputStream out = null;
                try {
                    String cur = url;
                    int code = 0;
                    for (int hop = 0; hop < 6; hop++) {
                        URL u = new URL(cur);
                        if (!hostOk(u)) throw new Exception("下载地址不受信任");
                        conn = (HttpURLConnection) u.openConnection();
                        conn.setInstanceFollowRedirects(false);
                        conn.setConnectTimeout(15000);
                        conn.setReadTimeout(30000);
                        conn.setRequestProperty("User-Agent", "Possi-TV-Updater");
                        conn.setRequestProperty("Accept", "application/octet-stream");
                        /* 二进制包不做压缩协商，Content-Length 才能和实际字节数对上 */
                        conn.setRequestProperty("Accept-Encoding", "identity");
                        code = conn.getResponseCode();
                        if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                            String loc = conn.getHeaderField("Location");
                            conn.disconnect();
                            conn = null;
                            if (loc == null || loc.isEmpty()) throw new Exception("跳转地址为空");
                            cur = new URL(new URL(cur), loc).toString();
                            continue;
                        }
                        break;
                    }
                    if (code != 200) throw new Exception("服务器返回 " + code);
                    long total = parseLong(conn.getHeaderField("Content-Length"));
                    out = new FileOutputStream(part);
                    in = conn.getInputStream();
                    byte[] buf = new byte[65536];
                    long got = 0;
                    long last = 0;
                    while (true) {
                        if (cancelFlag || gen != downloadGen) throw new Cancelled();
                        int n = in.read(buf);
                        if (n < 0) break;
                        out.write(buf, 0, n);
                        got += n;
                        long now = System.currentTimeMillis();
                        if (now - last >= 250) {
                            last = now;
                            JSONObject p = new JSONObject();
                            p.put("state", "progress");
                            p.put("got", got);
                            p.put("total", total);
                            emit(p.toString());
                        }
                    }
                    out.flush();
                    out.close();
                    out = null;
                    in.close();
                    in = null;
                    if (got < 1024L * 1024L) throw new Exception("下载的安装包不完整");
                    if (apk.exists()) apk.delete();
                    if (!part.renameTo(apk)) throw new Exception("保存安装包失败");
                    JSONObject d = new JSONObject();
                    d.put("state", "done");
                    d.put("size", got);
                    emit(d.toString());
                } catch (Throwable t) {
                    try { if (out != null) out.close(); } catch (Throwable ignored) {}
                    try { if (in != null) in.close(); } catch (Throwable ignored) {}
                    if (conn != null) conn.disconnect();
                    if (part.exists()) part.delete();
                    boolean cancelled = cancelFlag || gen != downloadGen || t instanceof Cancelled;
                    try {
                        JSONObject e = new JSONObject();
                        if (cancelled) {
                            e.put("state", "cancelled");
                        } else {
                            e.put("state", "error");
                            e.put("msg", t.getMessage() == null ? "下载失败" : t.getMessage());
                        }
                        emit(e.toString());
                    } catch (Throwable ignored) {}
                } finally {
                    synchronized (AppUpdater.class) {
                        if (gen == downloadGen) downloading = false;
                    }
                }
            }
        }, "possi-update-dl").start();
        return true;
    }

    static void cancel() {
        cancelFlag = true;
    }

    /** 调起系统安装器；Android 8+ 第一次需要先授权「安装未知应用」。 */
    static String install(Activity act) {
        if (!hasApk(act)) return "no-apk";
        if (Build.VERSION.SDK_INT >= 26 && !act.getPackageManager().canRequestPackageInstalls()) {
            pendingInstall = true;
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + act.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                act.startActivity(i);
                return "need-permission";
            } catch (Throwable t) {
                pendingInstall = false;
                return "error:无法打开安装权限设置";
            }
        }
        return launch(act) ? "started" : "error:无法调起系统安装器";
    }

    private static boolean launch(Activity act) {
        try {
            File apk = apkFile(act);
            if (!apk.isFile()) return false;
            Uri uri = FileProvider.getUriForFile(act, act.getPackageName() + ".fileprovider", apk);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 用户从「安装未知应用」设置页返回后调用：已授权就继续安装，否则通知前端。 */
    static void resumeInstallIfPending(Activity act) {
        if (!pendingInstall) return;
        if (Build.VERSION.SDK_INT >= 26 && !act.getPackageManager().canRequestPackageInstalls()) {
            pendingInstall = false;
            emit("{\"state\":\"permission-denied\"}");
            return;
        }
        pendingInstall = false;
        if (!launch(act)) emit("{\"state\":\"error\",\"msg\":\"无法调起系统安装器\"}");
    }
}
