package com.possi.tvbox;

import android.content.Context;

import androidx.media3.datasource.DataSource;

/**
 * 手机 / 电视原生播放共用的地址与数据源工具。
 *
 * 为什么单独开一个 public 类：phone 包（com.possi.tvbox.phone）和 tvbox 包不在一个包里，
 * SpiderHost / P2PEngine / MediaCache / Net 都是包内可见，手机播放器要用同一套逻辑只能从这里走。
 */
public final class PlayUrls {

    /** 与 TV PlayerActivity.parseHeaders 的默认 UA 保持一致（点播 CDN 对 ExoPlayerLib 这种 UA 常回 403） */
    public static final String UA_DEFAULT =
            "Mozilla/5.0 (Linux; Android 12; Android TV) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36";

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private PlayUrls() {
    }

    /**
     * 蜘蛛/网盘源给的地址整理：
     * 1) http://127.0.0.1:-1/… 这种占位端口换成内置代理真实端口（网盘代理 / 弹幕代理都是这个形式）；
     * 2) p2p:// / tvbus:// / jp:// 交给 P2P 引擎改写到本地 HTTP 服务。
     */
    public static String fix(Context ctx, String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.isEmpty()) return "";
        try {
            u = SpiderHost.fixProxyUrl(u);
            if (ctx != null) u = P2PEngine.adaptUrl(ctx, u);
        } catch (Throwable ignored) {
        }
        return u;
    }

    /**
     * IRI → URI：空格、中文等按 UTF-8 百分号编码，已存在的 %xx 保持原样。
     * 网盘源（夸父盘等）的本地代理地址里经常直接带中文片名和空格：
     * http://127.0.0.1:6677/…/proxy/play/夸父盘/三川镇秘事/1080P 中字.mp4
     * 不编码就交给 HttpURLConnection，请求行里的空格会把 HTTP 协议拆坏 → 直接播放失败。
     */
    public static String encodeUrl(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        byte[] bytes = raw.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(bytes.length + 32);
        for (int i = 0; i < bytes.length; i++) {
            int b = bytes[i] & 0xFF;
            boolean ok = b > 0x20 && b < 0x7F
                    && b != '"' && b != '<' && b != '>' && b != '\\'
                    && b != '^' && b != '`' && b != '{' && b != '|' && b != '}';
            if (ok) sb.append((char) b);
            else sb.append('%').append(HEX[b >> 4]).append(HEX[b & 15]);
        }
        return sb.toString();
    }

    /** 点播磁盘缓存：与 TV ExoPlayerCore 共用同一份 SimpleCache（512MB LRU），失败时回退直连 */
    public static DataSource.Factory wrapCache(Context ctx, DataSource.Factory upstream) {
        try {
            return MediaCache.enabled(ctx) ? MediaCache.wrap(ctx, upstream) : upstream;
        } catch (Throwable t) {
            return upstream;
        }
    }
}