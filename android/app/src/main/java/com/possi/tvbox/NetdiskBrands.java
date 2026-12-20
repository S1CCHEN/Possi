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
        public final String appName;   // 提示文案里的 App 名（UC浏览器 / 百度网盘 / 阿里云盘 …）
        public final String[] packages;
        public final boolean browser;  // 浏览器类网盘（UC / 夸克）：App 自带登录态，直接用它打开扫码确认 URL 即可自动授权
        public final String downloadUrl; // 本机没装这个网盘 App 时，卡片按钮跳转的下载页

        public Brand(String key, String name, String appName, String[] packages, boolean browser, String downloadUrl) {
            this.key = key;
            this.name = name;
            this.appName = appName;
            this.packages = packages;
            this.browser = browser;
            this.downloadUrl = downloadUrl;
        }
    }

    public static final Brand UC = new Brand("uc", "UC", "UC浏览器", new String[]{"com.UCMobile", "com.ucmobile", "com.ucmobile.lite"}, true, "https://www.uc.cn/");
    public static final Brand QUARK = new Brand("quark", "夸克", "夸克", new String[]{"com.quark.browser"}, true, "https://quark.cn/");
    public static final Brand BAIDU = new Brand("baidu", "百度", "百度网盘", new String[]{"com.baidu.netdisk"}, false, "https://pan.baidu.com/download");
    public static final Brand ALIYUN = new Brand("aliyun", "阿里", "阿里云盘", new String[]{"com.alicloud.databox"}, false, "https://www.aliyundrive.com/download");
    public static final Brand TIANYI = new Brand("tianyi", "天翼", "天翼云盘", new String[]{"com.ct.client", "com.chinatelecom.client.cloud"}, false, "https://cloud.189.cn/");
    public static final Brand XUNLEI = new Brand("xunlei", "迅雷", "迅雷", new String[]{"com.xunlei.downloadprovider"}, false, "https://pan.xunlei.com/");
    public static final Brand PAN115 = new Brand("pan115", "115", "115", new String[]{"com.115.personal"}, false, "https://115.com/");
    public static final Brand PAN123 = new Brand("pan123", "123", "123云盘", new String[]{"com.123pan"}, false, "https://www.123pan.com/");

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

    /** 从扫码二维码 URL 的 host / 文本推断网盘品牌（提示 Toast 还没到时兜底） */
    public static Brand matchHost(String host) {
        if (host == null) return null;
        String h = host.toLowerCase(Locale.ROOT);
        if (h.contains("aliyundrive") || h.contains("alipan") || h.contains("aliyun")) return ALIYUN;
        if (h.contains("quark")) return QUARK;
        if (h.contains("uc.cn") || h.contains("ucweb")) return UC;
        if (h.contains("baidu")) return BAIDU;
        if (h.contains("xunlei")) return XUNLEI;
        if (h.contains("115")) return PAN115;
        if (h.contains("123pan") || h.contains("pan123") || h.contains("123684") || h.contains("123865") || h.contains("123912")) return PAN123;
        if (h.contains("189.cn") || h.contains("telecom") || h.contains("ecloud")) return TIANYI;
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