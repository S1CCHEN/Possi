package com.github.catvod.crawler;

import android.util.Log;

/**
 * Possi · CatVod 日志门面
 *
 * 加固包里的业务类普遍会调 SpiderDebug.log(...)，
 * 这个类同样被加固工具当成「宿主提供」剥掉了，得我们自己给。
 * 实现直接转 Log.i，tag 统一成 PossiSpider，方便在 logcat 里筛。
 */
public final class SpiderDebug {

    private static final String TAG = "PossiSpider";

    private SpiderDebug() {
    }

    public static void log(String msg) {
        Log.i(TAG, String.valueOf(msg));
    }

    public static void log(String tag, String msg) {
        Log.i(TAG, "[" + tag + "] " + msg);
    }

    public static void log(Throwable t) {
        if (t != null) Log.i(TAG, Log.getStackTraceString(t));
    }

    public static void log(Object... args) {
        if (args == null || args.length == 0) return;
        StringBuilder sb = new StringBuilder();
        for (Object o : args) sb.append(o).append(' ');
        Log.i(TAG, sb.toString());
    }

    public static void log(String tag, Object... args) {
        StringBuilder sb = new StringBuilder("[" + tag + "] ");
        if (args != null) for (Object o : args) sb.append(o).append(' ');
        Log.i(TAG, sb.toString());
    }
}
