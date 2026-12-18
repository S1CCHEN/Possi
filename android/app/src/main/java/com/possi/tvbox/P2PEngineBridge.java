package com.possi.tvbox;

import android.content.Context;

/** 给 com.tvbus.engine 兼容层调用的公开桥（包内 P2PEngine 本身是 package-private） */
public final class P2PEngineBridge {

    private P2PEngineBridge() {
    }

    public static boolean start(Context ctx) {
        return P2PEngine.start(ctx);
    }

    public static void stop() {
        P2PEngine.stop();
    }

    public static int port() {
        return P2PEngine.port();
    }
}
