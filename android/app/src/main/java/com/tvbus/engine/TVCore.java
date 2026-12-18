package com.tvbus.engine;

import android.content.Context;

import com.possi.tvbox.P2PEngineBridge;

/**
 * TVBus / TVCore 兼容层。
 *
 * 影视仓 6.1.9 里同名的 TVCore 依赖 libtvcore.so，但该 so 并未随 APK 发布；
 * 真正可用的是 libjp.so + com.p2p.P2PClass。这里保留影视仓 TVCore 的公开外壳
 * （b/c/d/e 四个方法 + 多个设置入口），内部统一委托给 Possi 的 P2PEngine，
 * 让直播/插件按原接口调用时不再 UnsatisfiedLinkError。
 */
public final class TVCore {

    /** 与影视仓内部单例 TVCore$a.a 对齐：TVCore.getInstance() / 外部读静态字段均可 */
    public static final TVCore a = new TVCore();

    private Context ctx;

    private TVCore() {
    }

    public static TVCore getInstance() {
        return a;
    }

    public synchronized void init(Context context) {
        ctx = context == null ? null : context.getApplicationContext();
        if (ctx != null) P2PEngineBridge.start(ctx);
    }

    /** 原版 b()：quit / 停止引擎 */
    public void b() {
        P2PEngineBridge.stop();
    }

    /** 原版 c()：setPlayPort(8902)；P2P 引擎端口由 native 决定，这里只触发启动 */
    public void c() {
        if (ctx != null) P2PEngineBridge.start(ctx);
    }

    /** 原版 d()：setRunningMode(1) */
    public void d() {
        if (ctx != null) P2PEngineBridge.start(ctx);
    }

    /** 原版 e()：setServPort(0) */
    public void e() {
        if (ctx != null) P2PEngineBridge.start(ctx);
    }

    public void setListener(TVListener l) {
    }

    public void start(Context context) {
        init(context);
    }

    public void stop() {
        b();
    }

    public boolean isRunning() {
        return P2PEngineBridge.port() > 0;
    }

    public int port() {
        return P2PEngineBridge.port();
    }
}
