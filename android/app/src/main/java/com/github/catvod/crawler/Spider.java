package com.github.catvod.crawler;

import android.content.Context;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Possi · CatVod 爬虫基类
 *
 * 饭太硬 / 影视仓 现在发的 spider 基本都是「加固包」：
 * jar 里只有一个几十 KB 的壳（一堆 XxxGuard + Init + DexNative），
 * 真正的业务类在 assets/*.guard 里运行时才解密。
 *
 * 壳里的 BaseSpiderGuard 继承的是 com.github.catvod.crawler.Spider，
 * 而加固工具把这个基类当成「宿主提供」的接口给剥掉了 ——
 * 所以宿主 App 必须自带一份，否则一加载就是
 *   ClassNotFoundException: Didn't find class "com.github.catvod.crawler.Spider"
 *
 * 这里的签名照 CatVod 官方仓库保持一致，壳里的 override 才能正常绑定。
 * 默认实现全部返回空，未 override 的动作就是「没内容」，不会崩。
 */
public abstract class Spider {

    /** 各站点普遍会读这个开关来决定打不打日志 */
    public static boolean debug = false;

    public void init(Context context) throws Exception {
    }

    public void init(Context context, String extend) throws Exception {
        init(context);
    }

    public String homeContent(boolean filter) throws Exception {
        return "";
    }

    public String homeVideoContent() throws Exception {
        return "";
    }

    public String categoryContent(String tid, String pg, boolean filter,
                                  HashMap<String, String> extend) throws Exception {
        return "";
    }

    public String detailContent(List<String> ids) throws Exception {
        return "";
    }

    public String searchContent(String key, boolean quick) throws Exception {
        return "";
    }

    public String searchContent(String key, boolean quick, String pg) throws Exception {
        return "";
    }

    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        return "";
    }

    public boolean manualVideoCheck() throws Exception {
        return false;
    }

    public boolean isVideoFormat(String url) throws Exception {
        return false;
    }

    /** 需要本地代理的站点会 override 这个（播放地址是 /proxy?do=xxx 那种） */
    public Object[] proxyLocal(Map<String, String> params) throws Exception {
        return null;
    }

    public void destroy() {
    }
}
