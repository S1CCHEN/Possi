package com.possi.tvbox;

import android.content.Context;
import android.util.Log;
import android.widget.Toast;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;

/**
 * 系统 Toast 拦截（Android 11+ / 16 的文本 Toast 已由 SystemUI 渲染，
 * WindowManagerGlobal 里拿不到 TYPE_TOAST 窗口，只能从 Toast.sService 入口拦）：
 *  - Toast.sService 换成动态代理，enqueueTextToast 时取出文案，不再交给系统渲染；
 *  - 扫码提示交给 ScanUiStyler 揉进 Possi 扫码卡片；
 *  - 其它提示转成 Possi 自家的玻璃胶囊（PossiToast），保持全站风格一致。
 */
public final class SystemToastHook {

    private static final String TAG = "PossiToastHook";
    private static boolean installed = false;

    private SystemToastHook() {
    }

    public static synchronized void install(Context ctx) {
        if (installed || ctx == null) return;
        try {
            HiddenApiBypass.addHiddenApiExemptions("L");
            Class<?> toastCls = Class.forName("android.widget.Toast");
            Field target = null;
            for (Field f : toastCls.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers())) continue;
                String tn = f.getType().getName();
                if ("android.app.INotificationManager".equals(tn)) {
                    target = f;
                    break;
                }
            }
            if (target == null) {
                Log.w(TAG, "Toast.sService field not found");
                return;
            }
            target.setAccessible(true);
            Object original = target.get(null);
            Class<?> iface = Class.forName("android.app.INotificationManager");
            ClassLoader cl = iface.getClassLoader() != null ? iface.getClassLoader() : ctx.getClass().getClassLoader();
            Object proxy = Proxy.newProxyInstance(cl, new Class<?>[]{iface}, new Hook(original, ctx.getPackageName()));
            target.set(null, proxy);
            installed = true;
            Log.i(TAG, "installed on " + target.getName());
        } catch (Throwable t) {
            Log.w(TAG, "install failed: " + t, t);
        }
    }

    public static boolean isInstalled() {
        return installed;
    }

    private static final class Hook implements InvocationHandler {
        private final Object original;
        private final String pkg;

        Hook(Object original, String pkg) {
            this.original = original;
            this.pkg = pkg;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            String name = method.getName();
            if (name.startsWith("enqueue") && name.toLowerCase().contains("toast")) {
                String text = pickText(args);
                if (text != null && !text.isEmpty()) {
                    try {
                        Log.d(TAG, "intercept toast: " + text);
                        ScanUiStyler.consumeToastText(text);
                    } catch (Throwable ignored) {
                    }
                }
                return defaultValue(method.getReturnType());
            }
            if (name.contains("Toast") || name.contains("toast")) {
                /* cancelToast 之类不再转发给系统：被拦下的 Toast 从未进入系统队列 */
                return defaultValue(method.getReturnType());
            }
            /* Toast 流程里极少数其他调用：转发给原 service，避免影响系统行为 */
            if (original != null) {
                try {
                    return method.invoke(original, args);
                } catch (Throwable ignored) {
                }
            }
            return defaultValue(method.getReturnType());
        }

        private String pickText(Object[] args) {
            if (args == null) return null;
            String best = null;
            for (Object a : args) {
                if (a instanceof CharSequence) {
                    String s = a.toString();
                    /* 签名里前面的 String 往往是包名，不能当成提示文案 */
                    if (pkg != null && pkg.equals(s)) continue;
                    if (best == null || s.length() > best.length()) best = s;
                }
            }
            return best;
        }

        private static Object defaultValue(Class<?> type) {
            if (type == boolean.class) return false;
            if (type == int.class) return 0;
            if (type == long.class) return 0L;
            if (type == float.class) return 0f;
            if (type == double.class) return 0d;
            if (type == short.class) return (short) 0;
            if (type == byte.class) return (byte) 0;
            if (type == char.class) return (char) 0;
            return null;
        }
    }
}