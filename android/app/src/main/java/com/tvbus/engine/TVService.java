package com.tvbus.engine;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

import com.possi.tvbox.P2PEngineBridge;

/**
 * TVBus 直播引擎服务（兼容影视仓 AndroidManifest 里的 com.tvbus.engine.TVService）。
 * 原版 onCreate 里 new 线程跑 TVCore.run；这里改为启动 Possi P2P 引擎（libjp.so）。
 */
public class TVService extends Service {

    public TVCore a;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        a = TVCore.getInstance();
        a.init(this);
        P2PEngineBridge.start(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        P2PEngineBridge.start(this);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (a != null) a.stop();
        P2PEngineBridge.stop();
    }
}
