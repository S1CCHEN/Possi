package com.possi.tvbox;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/**
 * 开机自启。
 *
 * 设置 · 高级 · 开机自启 打开后，这里在系统发 BOOT_COMPLETED 时把主界面拉起来。
 * 开关存在 SharedPreferences("possi_settings")，跟 MainActivity 里那个桥用的是同一份，
 * 所以页面上一开一关立刻生效，不用等重启应用。
 *
 * 说明：Android 10 起对「后台启动 Activity」有额外限制，个别定制系统（部分投影仪）
 * 还会自己维护一份自启白名单。这里只是按标准做法发一次启动意图，失败也不影响开机，
 * 用户仍可从桌面图标进入。
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(action)) {
            return;
        }
        try {
            SharedPreferences sp = context.getSharedPreferences(
                    MainActivity.PREFS_SETTINGS, Context.MODE_PRIVATE);
            if (!sp.getBoolean("bootStart", false)) return;
            Intent i = new Intent(context, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
        } catch (Throwable ignored) {
            /* 被系统拦下就算了，不能因为自启失败把开机流程搞出异常 */
        }
    }
}
