package com.possi.tvbox;

import java.util.Locale;

/**
 * 网盘来源识别：饭太硬/网盘蜘蛛的线路名和扫码文案里常用谐音或简称，
 * 统一映射到真实的网盘品牌（图标资源 assets/netdisk/<key>.jpg、真实名称前两个字、本机 App 包名）。
 */
public final class NetdiskBrands {

    public static final class Brand {
        public final String key;
        public final String name;
        public final String[] packages;

        public Brand(String key, String name, String[] packages) {
            this.key = key;
            this.name = name;
            this.packages = packages;
        }
    }

    public static final Brand UC = new Brand("uc", "UC", new String[]{"com.UCMobile", "com.ucmobile", "com.ucmobile.lite"});
    public static final Brand QUARK = new Brand("quark", "夸克", new String[]{"com.quark.browser"});
    public static final Brand BAIDU = new Brand("baidu", "百度", new String[]{"com.baidu.netdisk"});
    public static final Brand ALIYUN = new Brand("aliyun", "阿里", new String[]{"com.alicloud.databox"});
    public static final Brand TIANYI = new Brand("tianyi", "天翼", new String[]{"com.ct.client", "com.chinatelecom.client.cloud"});
    public static final Brand XUNLEI = new Brand("xunlei", "迅雷", new String[]{"com.xunlei.downloadprovider"});
    public static final Brand PAN115 = new Brand("pan115", "115", new String[]{"com.115.personal"});
    public static final Brand PAN123 = new Brand("pan123", "123", new String[]{"com.123pan"});

    private NetdiskBrands() {
    }

    /** 从线路名 / 提示文案里识别网盘品牌（谐音变体与真名都覆盖） */
    public static Brand match(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.isEmpty()) return null;
        String l = s.toLowerCase(Locale.ROOT);
        if (s.contains("优汐") || s.contains("优西") || s.contains("优C") || l.contains("uc")) return UC;
        if (s.contains("夸父") || s.contains("夸克") || l.contains("quark")) return QUARK;
        if (s.contains("阿狸") || s.contains("阿里") || l.contains("aliyun") || l.contains("alipan")) return ALIYUN;
        if (s.contains("嘟嘟") || s.contains("百度") || l.contains("baidu")) return BAIDU;
        if (s.contains("天翼") || s.contains("电信") || l.contains("189")) return TIANYI;
        if (s.contains("迅雷") || l.contains("xunlei")) return XUNLEI;
        if (s.contains("115")) return PAN115;
        if (s.contains("123")) return PAN123;
        return null;
    }

    /** 从扫码二维码 URL 的 host 推断网盘品牌（toast 文案还没到时兜底） */
    public static Brand matchHost(String host) {
        if (host == null) return null;
        String h = host.toLowerCase(Locale.ROOT);
        if (h.contains("quark")) return QUARK;
        if (h.contains("uc.cn") || h.contains("ucweb")) return UC;
        if (h.contains("baidu")) return BAIDU;
        if (h.contains("aliyun") || h.contains("alipan")) return ALIYUN;
        if (h.contains("xunlei")) return XUNLEI;
        if (h.contains("115")) return PAN115;
        if (h.contains("123pan")) return PAN123;
        if (h.contains("189.cn") || h.contains("telecom")) return TIANYI;
        return null;
    }

    public static Brand byKey(String key) {
        if (key == null) return null;
        if (UC.key.equals(key)) return UC;
        if (QUARK.key.equals(key)) return QUARK;
        if (BAIDU.key.equals(key)) return BAIDU;
        if (ALIYUN.key.equals(key)) return ALIYUN;
        if (TIANYI.key.equals(key)) return TIANYI;
        if (XUNLEI.key.equals(key)) return XUNLEI;
        if (PAN115.key.equals(key)) return PAN115;
        if (PAN123.key.equals(key)) return PAN123;
        return null;
    }
}