package com.possi.tvbox;

import android.annotation.SuppressLint;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Possi · Media3 内置播放器（电视遥控版）
 *
 * 版式照 17 张参考图重做，但把 PC 才用得上的控件全部砍掉：
 * 左右两侧的锁定按钮、右上角的最小化 / 最大化、进度条右下角的全屏按钮、ZPRO。
 * 留下来的每一个按钮都能用遥控器按到、按下去都真的生效。
 *
 * 遥控模型（关键）：
 *   浮层收起 → 左右 = 快进/快退，OK = 唤出浮层，菜单键 = 直接开设置
 *   浮层展开 → 上下在「进度条行 / 按钮行」之间切换，左右在按钮行里移动焦点
 *   面板展开 → 上下选行，左右调档位，OK 执行 / 展开，返回逐级退回
 *
 * 按钮行（左 → 右）：
 *   选集 · 音量 · 简介      10s · 播放 · 倍速 · 下一集 ｜ 弹幕 · 字幕 · 音轨 · 跳过 · 设置
 */
@UnstableApi
public class PlayerActivity extends Activity {

    public static final String EXTRA_URL = "possi.url";
    public static final String EXTRA_TITLE = "possi.title";
    public static final String EXTRA_HEADERS = "possi.headers";
    /** 直播模式：JSON {index, channels:[...], sources:[...], sourceIndex} */
    public static final String EXTRA_LIVE = "possi.live";
    public static final String EXTRA_LIVE_SOURCE_INDEX = "possi.live.sourceIndex";
    /** 页面传过来的播放偏好 JSON */
    public static final String EXTRA_EXTRA = "possi.extra";
    /** 详情小窗把正在播的 ExoPlayer 直接交过来：全屏不重建、不重拉流 */
    public static final String EXTRA_ADOPT_PLAYER = "possi.adoptPlayer";
    /** 当前线路的集数名（JSON 字符串数组）+ 当前集下标：选集面板用 */
    /* 原生界面（Compose）起播时的换集回调：网页版走 MainActivity.evalJs，
       原生版没有页面可问，由发起方把「解析第 N 集地址」这件事接回去 */
    public interface EpHandler {
        void onEp(int idx);
    }

    public static volatile EpHandler epHandler;

    public static final String EXTRA_EPS = "possi.eps";
    public static final String EXTRA_EPINDEX = "possi.epindex";

    private static final long HIDE_DELAY_MS = 4500L;

    /* ============================ 视觉令牌 ============================ */
    private static final int C_INK = 0xFF17171A;
    private static final int C_INK2 = 0xFF5C5C63;
    private static final int C_INK3 = 0xFF8B8B91;
    private static final int C_CARD = 0xF7FFFFFF;
    private static final int C_SHEET = 0xF2F4F4F6;
    private static final int C_LINE = 0x14000000;
    private static final int C_FOCUS_BG = 0xFFF3F3F5;
    private static final int C_DARK_SHEET = 0xF21A1A1C;
    private static final int C_DARK_ROW = 0xFF26262A;
    private static final int C_DARK_INK = 0xFFF2F2F4;
    private static final int C_DARK_INK2 = 0xFF9A9AA0;

    /* ---------------- 深玻璃面板（播放器弹窗统一皮，2026-10-30） ----------------
       以前弹窗是「白色磨砂」：一张近白的纸压在画面上，底栏却是白字压在暗纱上，
       一开「更多 / 弹幕」整屏就只有弹窗是亮的，黑白对冲到扎眼（用户截图圈出）。
       Android 8 没有系统模糊（RenderEffect 要 API 31），做不出真磨砂，所以
       质感只能靠「近黑半透 + 极细白描边 + 顶部内高光」三层来暗示玻璃厚度。
       文字一律走 C_DARK_INK 那套，跟底栏、进度条同语言。 */
    private static final int C_GLASS_INK = 0xFFF4F4F6;      /* 行标题 */
    private static final int C_GLASS_INK2 = 0x99F4F4F6;     /* 行右侧的值 / 说明 */
    private static final int C_GLASS_LINE = 0x1AFFFFFF;     /* 行分隔线 */
    private static final int C_GLASS_FILL = 0x1AFFFFFF;     /* 面板内的次级卡片底 */
    /** 焦点行：反色实心白胶囊。整块深玻璃里唯一的实心块，三米外一眼能定位 */
    private static final int C_GLASS_SEL = 0xFFF5F5F7;
    private static final int C_GLASS_SEL_INK = 0xFF17171A;
    private static final int C_GLASS_SEL_INK2 = 0x9917171A;

    /* ---------------- 按钮行 ----------------
       主行只放「看片时真的要按」的 9 颗：左右各三颗次级操作，中间三颗（快退 / 播放 / 快进）。
       音量、音轨、简介、步长、片头片尾、设置这些低频项收进「更多」，
       主行才不会排成一串看不清的小字 —— 电视上 3 米外一眼扫过去必须能分辨。 */
    private static final int C_EPISODE = 0;
    private static final int C_VOLUME = 1;
    private static final int C_DESC = 2;
    private static final int C_STEP = 3;
    private static final int C_PLAY = 4;
    private static final int C_SPEED = 5;
    private static final int C_NEXT = 6;
    private static final int C_DANMAKU = 7;
    private static final int C_SUB = 8;
    private static final int C_AUDIO = 9;
    private static final int C_SKIP = 10;
    private static final int C_SET = 11;
    /** 更多：把低频项收进一张面板 */
    private static final int C_MORE = 14;
    /** 内核切换（EXO ⇄ IJK）：原来只能在「设置」里按，挪到底栏一键切 */
    private static final int C_KERNEL = 15;

    /* ---------------- 面板 ---------------- */
    private static final int P_NONE = 0;
    private static final int P_EPISODE = 1;
    private static final int P_DANMAKU = 2;
    private static final int P_DM_CFG = 3;
    private static final int P_SUB = 4;
    private static final int P_SUB_LIST = 5;
    private static final int P_SUB_SEARCH = 6;
    private static final int P_AUDIO = 7;
    private static final int P_SKIP = 8;
    private static final int P_SET = 9;
    private static final int P_SPEED = 10;
    private static final int P_STEP = 11;
    private static final int P_MORE = 12;
    /** 内核二级菜单：底栏 / 设置里点「内核」先进这张列表，选中才切，不再点一下立刻断流 */
    private static final int P_KERNEL = 13;
    /** 用其他播放器打开：系统播放器 / Kodi / 选择应用 */
    private static final int P_EXTERNAL = 14;
    /** 本机所有能接视频的应用（自绘列表，替代系统白底选择器） */
    private static final int P_EXTERNAL_ALL = 15;

    /* ---------------- 面板行类型 ---------------- */
    private static final int R_ACTION = 0;   // OK 执行
    private static final int R_SWITCH = 1;   // OK 开关
    private static final int R_STEP = 2;     // 左右调档，OK = 下一档
    private static final int R_OPTION = 3;   // 选项（带勾）
    private static final int R_TITLE = 4;    // 不可聚焦的小标题 / 说明

    private static final String[] V_DECODE = {"自动", "硬解", "软解"};
    /** 设置面板上用全称：一眼能看懂「硬件解码 / 软件解码」指的是什么，顶栏仍用 V_DECODE 的短词 */
    private static final String[] V_DECODE_LONG = {"自动", "硬件解码", "软件解码"};
    private static final String[] V_SCALE = {"包含", "拉伸", "覆盖"};
    private static final String[] V_SPEED = {"0.5x", "0.75x", "1x", "1.25x", "1.5x", "2x", "3x", "4x"};
    private static final long[] SPEED_VALS = {500L, 750L, 1000L, 1250L, 1500L, 2000L, 3000L, 4000L};
    private static final String[] V_STEP = {"5s", "10s", "15s", "30s"};
    private static final long[] STEP_VALS = {5000L, 10000L, 15000L, 30000L};
    private static final String[] V_DM_SIZE = {"16", "20", "24", "28", "32", "40"};
    private static final float[] DM_SIZE_VALS = {16f, 20f, 24f, 28f, 32f, 40f};
    private static final String[] V_DM_ALPHA = {"40%", "60%", "80%", "100%"};
    private static final int[] DM_ALPHA_VALS = {40, 60, 80, 100};
    private static final String[] V_DM_SPEED = {"8s", "10s", "12s", "15s", "18s"};
    private static final float[] DM_SPEED_VALS = {8f, 10f, 12f, 15f, 18f};
    private static final String[] V_DM_AREA = {"50%", "75%", "100%"};
    private static final int[] DM_AREA_VALS = {50, 75, 100};
    private static final String[] Q_KEYS = {"自动", "高清", "超清", "4K"};
    static final int[][] Q_SIZE = {{0, 0}, {1280, 720}, {1920, 1080}, {3840, 2160}};
    /** 播放内核：EXO = Media3（严格按芯片能力表）；IJK = bilibili ijkplayer（FFmpeg 软解兜底） */
    private static final String[] V_KERNEL = {"EXO", "IJK"};

    /* 「播放内核」和「解码方式」是两层，不是重复：
       内核决定用哪个引擎（Media3 / ijkplayer），解码方式决定在这个引擎里走硬解还是软解。
       两行都在设置面板里直接可见 —— 硬解 / 软解必须是能一眼看见、一下按到的开关。 */

    /* ============================ 视图 ============================ */
    private PossiPlayer player;
    private PlayerView playerView;
    /** IJK 专用画面层：media3 PlayerView 是 TextureView，IJK 硬解走那条路画面全黑，
        所以 IJK 内核用独立的 SurfaceView（EXO 时隐藏） */
    private android.view.SurfaceView ijkSurface;
    private DanmakuView danmakuView;

    private View scrim;
    private View topScrim;

    /* 顶栏：左边一个低调的「返回」提示，右边一行画质 / 解码状态。
       不参与焦点，纯粹是「我现在在什么状态」的一行说明，收起浮层时一起淡出。 */
    private LinearLayout topBar;
    private TextView topMeta;

    /* 快进 / 快退的即时反馈：浮层收起时按左右，只在屏幕中央飘一颗时间胶囊。
       电视上进度条是看不见的，没有这颗胶囊用户根本不知道自己跳到哪了。 */
    private TextView seekOsd;
    private Runnable seekOsdHide;

    /* 左侧信息块（参考图里浮层刚唤出时的样子） */
    private LinearLayout infoBlock;
    private TextView infoLabel;
    private TextView titleView;
    private TextView infoMeta;
    private TextView infoHint;
    private TextView descView;

    /* 底栏 */
    private LinearLayout barLayer;  // 顶到底部的竖向容器：信息卡 + 控制条
    private LinearLayout barPanel;  // 真正的玻璃面板（标题 / 进度 / 按钮三行都在里面）
    private LinearLayout bottomBar;
    private TextView barBadge;     // 「第 3 集」小胶囊
    private TextView barTitle;     // 影片名（进度条上方，左对齐）
    private TextView barMeta;      // 来源站 · 集数，右对齐
    private LinearLayout seekRow;
    private LinearLayout timeRow;
    private TextView timeNow;
    private TextView timeTotal;
    private SeekLine progress;
    private LinearLayout ctrlRow;
    private final List<View> ctrlViews = new ArrayList<>();
    private final List<Integer> ctrlIds = new ArrayList<>();

    /* 中间态 */
    private LinearLayout loadingCard;
    private ProgressBar spinner;
    private PlayGlyph playGlyph;
    private LinearLayout errorCard;
    private TextView errorView;

    /* 右上角媒体信息 */
    private LinearLayout mediaInfoCard;
    private TextView formatView;

    /* 面板 */
    private LinearLayout popover;
    private android.widget.ImageView mPopoverGlass;  // 弹窗毛玻璃层：打开瞬间的视频快照（模糊+压暗）
    /* 打开弹窗前抓的一屏缩小帧（IJK 内核只能整屏 PixelCopy）。
       必须在弹窗显示**之前**抓：PixelCopy 拷的是合成后的画面，
       弹窗自己已经在最上层时再抓，裁下来的就是弹窗本身（自我套娃） */
    private android.graphics.Bitmap mFrostFrame;
    private float mFrostSx = 1f, mFrostSy = 1f;
    private int mFrostSrcX, mFrostSrcY;
    private long mFrostAt;
    private ScrollView popoverScroll;
    private LinearLayout popoverList;
    private TextView popoverTitle;
    private TextView popoverHint;
    /** 当前面板想显示的提示语；null = 用通用文案。buildPanel 每次清零 */
    private String panelHint = null;

    private static class Row {
        int type;
        String label = "";
        String value = "";
        String hint = "";
        boolean on;
        boolean checked;
        Runnable act;
    }

    private final List<Row> panelRows = new ArrayList<>();
    private final List<View> panelViews = new ArrayList<>();
    private final List<TextView> panelValueViews = new ArrayList<>();

    /* 选集网格单独一套（一屏放几十集，用网格比竖列表好找） */
    private LinearLayout epGrid;
    private final List<TextView> epChips = new ArrayList<>();
    private int epGridCols = 6;
    private int epGridFocus;

    /* ============================ 状态 ============================ */
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean overlayVisible;
    private boolean finishing;

    private int focusRow;      // 0 = 进度条行，1 = 按钮行
    private int ctrlFocus = C_EPISODE;
    private int panel = P_NONE;
    private int panelParent = P_NONE;
    private int panelGrand = P_NONE;   // 祖父级：backPanel 退到 parent 后还能再退一层
    private int panelFocus;
    /** 当前这一下是「左」还是「右」：R_STEP 行的档位要跟着方向走 */
    private int panelDir = 1;

    /* 播放参数 */
    private int decodeIdx;        // V_DECODE
    private int kernelIdx;        // V_KERNEL（EXO / IJK）
    private int scaleIdx;         // V_SCALE
    private int speedIdx = 2;     // V_SPEED
    private int stepIdx = 1;      // V_STEP
    private int dmSizeIdx = 1;
    private int dmAlphaIdx = 2;
    private int dmSpeedIdx = 2;
    private int dmAreaIdx = 0;
    private int audioIdx;         // 0 = 自动
    private int subIdx;           // 0 = 关
    private int dmOn = 1;         // 0 = 开，1 = 关
    private boolean muted;
    /** 这一集是否已经因为解码失败自动切过一次软解（避免死循环重试） */
    private boolean softFallbackTried;
    /** 这一集是否已经因为解码失败自动切过一次 IJK 内核（避免死循环重试） */
    private boolean ijkFallbackTried;
    /** IJK 硬解失败后是否已经自动落过一次 FFmpeg 软解（避免死循环重试） */
    private boolean ijkSoftTried;
    /** 最终失败后是否已经派发过一次自动聚搜换源 */
    private boolean autoSwitchDispatched;
    /** IJK 内核下 applyScale 要用的视频宽高（EXO 由 PlayerView 自己维护） */
    private int videoW;
    private int videoH;

    /* 片头片尾 */
    private long headMs;
    private long tailMs;
    private boolean headSkipped;
    private boolean tailSkipped;
    private boolean skipAuto = true;

    /* 媒体 */
    private String mediaUrl = "";
    private String mediaHeaders = "";
    private String mediaTitle = "";
    private String mediaPoster = "";
    private String mediaDesc = "";
    private String siteName = "";
    /** 正在播的集名 / 线路标识：存进「继续观看」，详情页预览窗靠它重新解析同一集续播 */
    private String mediaEpName = "";
    private String mediaLineFrom = "";
    /** 从详情页点进来的：返回时把播放器交给详情页小窗接着播（而不是直接停掉） */
    private boolean fromDetail;
    private long resumeMs;

    /* 「连续快进」的意图位置（2026-10-31）。
       IJK 的 position() 在 seek 真正落地之前一直返回旧值（缓冲型的源可能要 1~3 秒）。
       原来 seekBy() 一律用 position() 当基准 —— 按住右键连发时，每次都在同一个旧值上
       加一档，40 次右键最后只往前进了一档，用户看到的就是「滑到 20 分，加载一会
       还在原位置播」。这里单独记「用户想跳到哪」，基准优先用它；落地后自动清掉。 */
    private long pendingSeekMs = -1;
    private long pendingSeekAt = 0;

    /* 页面偏好 */
    private int qualityIdx;
    private int bufferSec;
    private float subSizeSp;
    private float dmSizeSp;
    private String danmakuApi = Danmaku.DEFAULT_API;

    /* 集数 */
    private final List<String> epNames = new ArrayList<>();
    private int epIndex = -1;

    /* 字幕 */
    private final List<File> extSubs = new ArrayList<>();
    private final List<String> extSubNames = new ArrayList<>();
    private String subProvider = SubSearch.P_ASSRT;
    private String subToken = "";
    private String subKey = "";
    private String subQuery = "";
    private List<SubSearch.Item> subResults = new ArrayList<>();
    private boolean subSearching;
    private String subStatus = "";

    /* 音轨 / 字幕轨 */
    private final List<androidx.media3.common.Tracks.Group> audioGroups = new ArrayList<>();
    private final List<androidx.media3.common.Tracks.Group> textGroups = new ArrayList<>();
    private final List<String> audioLabels = new ArrayList<>();
    private final List<String> textLabels = new ArrayList<>();

    /* ======================= 直播 · Edge Rule =======================
       视觉契约见 spec/01-visual.md，交互契约见 spec/02-interaction.md。
       所有几何按「屏幕高度 / 540」归一，不跟 density 走：设计稿是 960×540dp @2x，
       但电视盒子 density 差异极大，用 dp 会把 40sp 台号变成 80sp 巨字。 */
    private boolean liveMode;
    private final List<String> chName = new ArrayList<>();
    private final List<String> chUrl = new ArrayList<>();
    /** 与 chName 一一对应：分组名、台标名（payload 里早就下发了，之前被丢掉） */
    private final List<String> chGroup = new ArrayList<>();
    /** payload 里可选的分组声明（保序 + 允许声明 0 台的空组） */
    private final List<String> declaredGroups = new ArrayList<>();
    private final List<String> chLogo = new ArrayList<>();
    private int liveIndex;
    private final List<String> srcName = new ArrayList<>();
    private final List<String> srcKey = new ArrayList<>();
    private int srcIndex;

    private float liveScale = 1f;

    /* 层级 */
    private static final int LL_IDLE = 0;
    private static final int LL_OSD = 1;
    private static final int LL_DRAWER = 2;
    private static final int LL_SOURCE = 3;
    /* mOsdBand 的四个内容模式（CR-3：一条带承载全部通知，不新增层） */
    private static final int BAND_NONE = 0;
    private static final int BAND_CHANNEL = 1;
    private static final int BAND_ERROR = 2;
    private static final int BAND_HINT = 3;
    private static final int BAND_DIGIT = 4;

    private int L_SCRIM;
    private int L_PANEL;
    private int L_OSD_TOP;
    private int L_OSD_MID;   // 30% 高度处：文字开始的位置必须已经压到 70% 黑
    private int L_OSD_BOT;
    private int L_FOCUS;
    private int L_INK;
    private int L_INK2;
    private int L_INK3;
    private int L_INK4;
    private int L_INK_INV;
    private int L_LINE;
    private int L_LINE_SOFT;
    private int L_DANGER;

    /* ---- 直播层双色板（一深一浅，跟随设置「明暗主题」）----
       深色：暗房看片（默认）；浅色：白天 / 亮环境。
       为什么是实例字段而不是 static final：各处引用（L_INK / L_LINE …）全部沿用原名，
       切换主题只改字段值，构建代码一行不用动 —— 少改一处就少一个漏色点。
       注意：applyLitTheme() 必须在 buildLivePanels() 之前调用（View 构建时读色）。 */
    /** 毛玻璃压暗（深色压黑 60% / 浅色压亮 55%） */
    private int L_GLASS_DIM;
    /** 抓不到视频帧时玻璃的实心回退底 */
    private int L_GLASS_FALLBACK;
    /** 当前是否浅色 */
    private boolean litLight;

    private void applyLitTheme(boolean light) {
        litLight = light;
        if (light) {
            /* 浅色：白雾罩 + 近实白面板 + 白渐变 OSD 带 + 深墨字 */
            L_SCRIM = 0x8CFFFFFF;
            L_PANEL = 0xF7FFFFFF;
            L_OSD_TOP = 0x00FFFFFF;
            L_OSD_MID = 0xB3FFFFFF;
            L_OSD_BOT = 0xE6FFFFFF;
            L_FOCUS = 0xE617171A;
            L_INK = 0xFF17171A;
            L_INK2 = 0xCC17171A;
            L_INK3 = 0x9917171A;
            L_INK4 = 0x5C17171A;
            L_INK_INV = 0xFFF2F2F4;
            L_LINE = 0x1F17171A;
            L_LINE_SOFT = 0x1217171A;
            L_DANGER = 0xFF8B1207;
            L_GLASS_DIM = 0x8CFFFFFF;
            L_GLASS_FALLBACK = 0xE6F4F4F6;
        } else {
            /* 深色：现状（不动数值，避免回退视觉回归） */
            L_SCRIM = 0xB3000000;
            L_PANEL = 0xF21A1A1C;
            L_OSD_TOP = 0x00000000;
            L_OSD_MID = 0xB3000000;
            L_OSD_BOT = 0xE6000000;
            L_FOCUS = 0xE6F2F2F4;
            L_INK = 0xFFF2F2F4;
            L_INK2 = 0xA3F2F2F4;
            L_INK3 = 0x66F2F2F4;
            L_INK4 = 0x3DF2F2F4;
            L_INK_INV = 0xFF0D0D0F;
            L_LINE = 0x24F2F2F4;
            L_LINE_SOFT = 0x14F2F2F4;
            L_DANGER = 0xFFFF5A4E;
            L_GLASS_DIM = 0x99000000;
            L_GLASS_FALLBACK = 0xE61A1A1C;
        }
    }

    /** 读设置里的明暗主题：MainActivity 通过 setThemeMode 写进 possi_settings，值是 light/dark */
    private boolean isLightTheme() {
        try {
            String m = getSharedPreferences("possi_settings", MODE_PRIVATE)
                    .getString("themeMode", "dark");
            return "light".equals(m);
        } catch (Throwable e) {
            return false;
        }
    }

    /* OSD 带 */
    private FrameLayout mOsdBand;
    private TextView osdNum;
    private TextView osdName;
    private TextView osdHint;
    private TextView osdMeta;
    private View osdVRule;
    private FrameLayout osdMetaRow;
    private View osdDangerBar;
    private TextView osdErrText;

    /* 抽屉 */
    private View mDrawerScrim;
    private android.widget.ImageView mDrawerGlass;   // 毛玻璃层：打开瞬间的视频快照（模糊+压暗）
    private LinearLayout mDrawerRoot;
    private TextView drawCount;
    private HorizontalScrollView tabScroll;
    private LinearLayout tabRow;
    private final List<TextView> tabViews = new ArrayList<>();
    private final List<View> tabLines = new ArrayList<>();
    private ScrollView gridScroll;
    private LinearLayout gridList;
    private LinearLayout gridEmpty;
    private FrameLayout previewBar;
    private FrameLayout pvLogo;
    private TextView pvLogoText;
    private TextView pvName;
    private TextView pvMeta;
    private TextView pvEmpty;

    /* 源面板 */
    private View mSourceDim;
    private android.widget.ImageView mSourceGlass;   // 源面板毛玻璃层
    private LinearLayout mSourcePanel;
    private LinearLayout srcBox;
    private final List<View> srcRowFills = new ArrayList<>();
    private final List<TextView> srcRowTexts = new ArrayList<>();
    private final List<TextView> srcRowChecks = new ArrayList<>();

    /** 网格 cell：一个 cell 一套 View，样式只走 applyCellStyle 一个出口（否则必出 X3 残留） */
    private static class Cell {
        FrameLayout root;
        View bar;
        TextView num;
        TextView name;
        GradientDrawable fill;
        int index;          // mChannels 里的全量下标（台号 = index + 1）
        int fillAlpha;
    }

    private final List<Cell> cells = new ArrayList<>();

    private int liveLayer = LL_IDLE;
    private int bandMode = BAND_NONE;
    private String mActiveGroup = "全部";
    private final List<String> mGroups = new ArrayList<>();
    private final List<Integer> mFiltered = new ArrayList<>();
    private int mFocusRow, mFocusCol;
    private int mAnchorRow, mAnchorCol;
    private boolean anchorValid;
    private boolean tabFocused;
    private int mLastTab;
    private int mPendingIndex, mPlayingIndex;
    private int srcFocus;
    private long mRepeatAnchor;
    private boolean exitArmed;
    private int prevBandMode = BAND_NONE;
    private boolean digitActive;
    private final StringBuilder digitBuf = new StringBuilder();
    private int digitResolved = -1;
    private boolean mScrollPending;
    private int bandToken;
    /** 正在起播（OSD 元信息带「·  载入中」）；READY 后置 false */
    private boolean tuning;
    /** 源面板是从抽屉里打开的（关掉后要原样回抽屉） */
    private boolean srcFromDrawer;
    private boolean commitScheduled;
    /** 调试：强制每一路都指向死地址，用来验 S1c 错误态（B3） */
    private boolean forceError;
    /** 错误态下的退出确认（F4：只换元信息行，主行一个字不动） */
    private boolean errExitArmed;
    /** 调试：抽屉打开时直接落到第几个分组（-1 = 跟随当前台） */
    private int dbgTab = -1;

    private final Runnable commitRunnable = new Runnable() {
        @Override
        public void run() {
            if (liveMode) commitPending();
        }
    };
    private final Runnable hideBandRunnable = new Runnable() {
        @Override
        public void run() {
            if (liveMode) hideBand();
        }
    };
    private final Runnable digitRunnable = new Runnable() {
        @Override
        public void run() {
            if (liveMode) commitDigit();
        }
    };
    private final Runnable exitRunnable = new Runnable() {
        @Override
        public void run() {
            if (!liveMode) return;
            exitArmed = false;
            if (prevBandMode == BAND_ERROR) showBandError(mPlayingIndex);
            else hideBand();
        }
    };
    private final Runnable watchdogRunnable = new Runnable() {
        @Override
        public void run() {
            if (liveMode) showBandError(mPendingIndex);
        }
    };
    private final Runnable scrollSettleRunnable = new Runnable() {
        @Override
        public void run() {
            mScrollPending = false;
        }
    };

    private android.content.SharedPreferences playerPrefs;

    /* 调试：?snap=1 时把整个浮层自绘成 files/snap.png。
       某些模拟器的 screencap 抓不到虚拟显示器，靠这个拿到真实像素。 */
    private boolean debugSnap;
    /* 调试：dbgPanel=N 直接打开某个面板并停住浮层，方便在虚拟屏上截图 */
    private int debugPanel = 0;
    /** 调试：-1 不干预，0 聚焦进度条，N 聚焦第 N 个按钮（1 起） */
    private int dbgFocus = -1;
    /** 调试：true 时把简介卡摊开（默认收起，方便看底栏本体） */
    private boolean dbgInfo;
    private Runnable snapPending;

    private final Runnable hideOverlay = new Runnable() {
        @Override
        public void run() {
            if (player != null && player.isPlaying() && panel == P_NONE) setOverlay(false);
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            syncDanmaku();
            handler.postDelayed(this, 400L);
        }
    };

    public static String info() {
        return "Media3 1.11.1 + IJK 0.8.8";
    }

    /* ============================ 生命周期 ============================ */

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        goFullscreen();
        SubSearch.init(this);
        CodecProbe.dumpOnce(this);
        try {
            debugSnap = new java.io.File(getFilesDir(), "snap.on").exists();
        } catch (Throwable ignored) {
        }

        String liveJson = readLiveJson();
        String url;
        String title;
        String headers = getIntent().getStringExtra(EXTRA_HEADERS);

        loadPlayerPrefs();
        applyExtra(getIntent().getStringExtra(EXTRA_EXTRA));

        if (liveJson != null && !liveJson.isEmpty()) {
            liveMode = parseLive(liveJson);
            if (!liveMode || chUrl.isEmpty()) {
                finish();
                return;
            }
            liveIndex = Math.max(0, Math.min(chUrl.size() - 1, liveIndex));
            /* 下发的 index 可能正好落在「无地址」的台上（E4 允许这种台存在），
               往后再找一个能播的，别一进页面就黑屏 */
            if (chUrl.get(liveIndex).isEmpty()) liveIndex = firstPlayable();
            if (liveIndex < 0) {
                finish();
                return;
            }
            url = chUrl.get(liveIndex);
            title = chName.get(liveIndex);
            headers = "";
        } else {
            url = getIntent().getStringExtra(EXTRA_URL);
            title = getIntent().getStringExtra(EXTRA_TITLE);
        }
        if (url == null || url.isEmpty()) {
            finish();
            return;
        }

        mediaUrl = url;
        mediaHeaders = headers == null ? "" : headers;
        mediaTitle = title == null ? "" : title;

        buildUi();
        applyTextSizes();
        boolean adopted = false;
        if (getIntent().getBooleanExtra(EXTRA_ADOPT_PLAYER, false)) {
            adopted = adoptHandoffPlayer();
        }
        if (!adopted) startPlayback(mediaUrl, mediaHeaders);
        handler.post(ticker);
        if (liveMode) liveBegin(); else openOverlay(true);
        applyDebugState();
        startSnapLoop();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String url = intent.getStringExtra(EXTRA_URL);
        if (url == null || url.isEmpty()) return;
        mediaUrl = url;
        String h = intent.getStringExtra(EXTRA_HEADERS);
        mediaHeaders = h == null ? "" : h;
        String t = intent.getStringExtra(EXTRA_TITLE);
        mediaTitle = t == null ? "" : t;
        resumeMs = 0;
        softFallbackTried = false;
        ijkFallbackTried = false;
        ijkSoftTried = false;
        autoSwitchDispatched = false;
        extSubs.clear();
        extSubNames.clear();
        applyExtra(intent.getStringExtra(EXTRA_EXTRA));
        if (titleView != null) titleView.setText(mediaTitle);
        if (descView != null) {
            String d = mediaDesc == null ? "" : mediaDesc.trim();
            descView.setText(d);
            descView.setVisibility(d.isEmpty() ? View.GONE : View.VISIBLE);
        }
        refreshEpisodeLabel();
        if (errorCard != null) errorCard.setVisibility(View.GONE);
        if (player != null) {
            try {
                playerView.setPlayer(null);
                player.release();
            } catch (Throwable ignored) {
            }
            player = null;
        }
        startPlayback(mediaUrl, mediaHeaders);
        closePanel();
        openOverlay(true);
        /* singleTop：在同一个实例上再开一次片，走的是 onNewIntent，
           调试用的 dbgPanel / dbgFocus 也得在这条路上生效，否则截图工具永远
           只能拍到「第一次」的画面 */
        applyDebugState();
    }

    /**
     * 调试：dbgPanel>0 直接摊开指定面板，dbgPanel<0 只停住浮层不开面板。
     * 虚拟屏上发不了按键，只能让播放器自己把画面留住；
     * dbgFocus / dbgInfo 用来在截图里指定焦点位置和简介块开合。
     */
    private void applyDebugState() {
        if (debugPanel == 0 || liveMode) return;
        if (debugPanel > 0) openPanel(debugPanel);
        handler.removeCallbacks(hideOverlay);
        showInfoBlock(dbgInfo);
        if (dbgFocus >= 0) {
            if (dbgFocus == 0) {
                focusRow = 0;
            } else if (dbgFocus - 1 < ctrlIds.size()) {
                focusRow = 1;
                ctrlFocus = ctrlIds.get(dbgFocus - 1);
            }
            paintControls();
        }
    }

    private void loadPlayerPrefs() {
        playerPrefs = getSharedPreferences("possi_player", MODE_PRIVATE);
        decodeIdx = playerPrefs.getInt("decode", 0);
        kernelIdx = playerPrefs.getInt("kernel", PossiPlayer.KERNEL_EXO);
        scaleIdx = playerPrefs.getInt("scale", 0);
        speedIdx = playerPrefs.getInt("speed", 2);
        stepIdx = playerPrefs.getInt("step", 1);
        dmOn = playerPrefs.getInt("danmaku", 1);
        dmSizeIdx = playerPrefs.getInt("dmSize", 1);
        dmAlphaIdx = playerPrefs.getInt("dmAlpha", 2);
        dmSpeedIdx = playerPrefs.getInt("dmSpeed", 2);
        dmAreaIdx = playerPrefs.getInt("dmArea", 0);
        /* 老版本把「片头 / 片尾」存成 int（是菜单下标），这里直接 getLong 会
           ClassCastException 把整个播放器带崩 —— 换独立键名，并按类型宽松读 */
        headMs = readLong("headMs", 0);
        tailMs = readLong("tailMs", 0);
        skipAuto = playerPrefs.getBoolean("skipAuto", true);
        danmakuApi = playerPrefs.getString("danmakuApi", "");
        subProvider = playerPrefs.getString("subProvider", SubSearch.P_ASSRT);
        subToken = playerPrefs.getString("subToken", "");
        subKey = playerPrefs.getString("subKey", "");
    }

    private void savePlayerPrefs() {
        if (playerPrefs == null) return;
        playerPrefs.edit()
                .putInt("decode", decodeIdx)
                .putInt("kernel", kernelIdx)
                .putInt("scale", scaleIdx)
                .putInt("speed", speedIdx)
                .putInt("step", stepIdx)
                .putInt("danmaku", dmOn)
                .putInt("dmSize", dmSizeIdx)
                .putInt("dmAlpha", dmAlphaIdx)
                .putInt("dmSpeed", dmSpeedIdx)
                .putInt("dmArea", dmAreaIdx)
                .putLong("headMs", headMs)
                .putLong("tailMs", tailMs)
                .putBoolean("skipAuto", skipAuto)
                .putString("subProvider", subProvider)
                .putString("subToken", subToken)
                .putString("subKey", subKey)
                .apply();
    }

    /** SharedPreferences 读长整型：历史版本可能存的是 int / String，一律兜住 */
    private long readLong(String key, long def) {
        if (playerPrefs == null) return def;
        try {
            Object o = playerPrefs.getAll().get(key);
            if (o instanceof Long) return (Long) o;
            if (o instanceof Integer) return ((Integer) o).longValue();
            if (o instanceof String) return Long.parseLong((String) o);
        } catch (Throwable ignored) {
        }
        return def;
    }

    @SuppressLint("SetTextI18n")
    private void applyExtra(String json) {
        if (json == null || json.isEmpty()) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject(json);
            String scale = o.optString("scale", "");
            for (int i = 0; i < V_SCALE.length; i++) {
                if (V_SCALE[i].equals(scale)) { scaleIdx = i; break; }
            }
            if (o.has("hw")) decodeIdx = o.optBoolean("hw", true) ? 0 : 2;
            /* 页面可以直接指定播放内核：0=EXO 1=IJK（测试 / 详情页强制线路都用得上） */
            if (o.has("kernel")) {
                int k = o.optInt("kernel", kernelIdx);
                if (k == 0 || k == 1) kernelIdx = k;
            }
            if (o.has("danmakuApi")) danmakuApi = o.optString("danmakuApi", "");

            String q = o.optString("quality", "");
            for (int i = 0; i < Q_KEYS.length; i++) {
                if (Q_KEYS[i].equals(q)) { qualityIdx = i; break; }
            }
            bufferSec = o.optInt("buffer", 0);
            subSizeSp = (float) o.optDouble("subSize", 0);
            dmSizeSp = (float) o.optDouble("dmSize", 0);
            if (o.has("danmakuOn")) dmOn = o.optBoolean("danmakuOn", true) ? 0 : 1;
            debugPanel = o.optInt("dbgPanel", 0);
            forceError = o.optBoolean("forceError", false);
            dbgTab = o.optInt("dbgTab", -1);
            dbgFocus = o.optInt("dbgFocus", -1);
            dbgInfo = o.optBoolean("dbgInfo", false);
            if (o.has("step")) stepIdx = nearestIdx(STEP_VALS, o.optInt("step", 10) * 1000L, stepIdx);
            resumeMs = o.optLong("resume", 0);
            mediaPoster = o.optString("poster", "");
            mediaDesc = o.optString("desc", "");
            siteName = o.optString("siteName", "");
            mediaEpName = o.optString("epName", "");
            mediaLineFrom = o.optString("from", "");
            fromDetail = o.optInt("fromDetail", 0) == 1;

            /* 设置页里填的字幕凭据优先（遥控上敲 32 位 token 太痛苦） */
            String at = o.optString("assrtToken", "");
            if (!at.isEmpty()) subToken = at;
            String ok2 = o.optString("osubKey", "");
            if (!ok2.isEmpty()) subKey = ok2;

            /* 集数：页面把当前线路的集名数组 + 当前下标一起传过来 */
            epNames.clear();
            epIndex = o.optInt("epIndex", -1);
            org.json.JSONArray eps = o.optJSONArray("eps");
            for (int i = 0; eps != null && i < eps.length(); i++) {
                epNames.add(eps.optString(i, "第 " + (i + 1) + " 集"));
            }
        } catch (Throwable ignored) {
        }
    }

    private static int nearestIdx(long[] arr, long v, int def) {
        int best = def;
        long bestDiff = Long.MAX_VALUE;
        for (int i = 0; i < arr.length; i++) {
            long d = Math.abs(arr[i] - v);
            if (d < bestDiff) { bestDiff = d; best = i; }
        }
        return best;
    }

    private void applyTextSizes() {
        if (playerView != null) {
            try {
                androidx.media3.ui.SubtitleView sv = playerView.getSubtitleView();
                if (sv != null) {
                    /* 字幕别贴底：底栏（进度条 + 按钮行）展开时会把字幕压住 */
                    sv.setBottomPaddingFraction(0.16f);
                    if (subSizeSp > 0) sv.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, subSizeSp);
                }
            } catch (Throwable ignored) {
            }
        }
        if (danmakuView != null) {
            danmakuView.setTextSizeSp(dmSizeSp > 0 ? dmSizeSp : DM_SIZE_VALS[dmSizeIdx]);
            danmakuView.setAlphaPct(DM_ALPHA_VALS[dmAlphaIdx]);
            danmakuView.setSpeedSec(DM_SPEED_VALS[dmSpeedIdx]);
            danmakuView.setAreaPct(DM_AREA_VALS[dmAreaIdx]);
        }
    }

    /* ============================ 建界面 ============================ */

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        /* 底栏聚焦胶囊的放大/圆角溢出不能被根容器再裁一刀 */
        root.setClipChildren(false);
        root.setClipToPadding(false);

        /* 从 XML 膨胀：surface_type=surface_view（media3 1.11.1 只能经 XML 设置 surface 类型）。
           极米上 TextureView 播 HEVC Main10 4K 会花屏（绿紫条纹），SurfaceView 正常；
           抽屉毛玻璃的抓帧改走 PixelCopy，两种 Surface 都兼容。 */
        playerView = (PlayerView) android.view.LayoutInflater.from(this)
                .inflate(R.layout.view_live_player, root, false);
        playerView.setBackgroundColor(Color.BLACK);
        playerView.setKeepContentOnPlayerReset(true);
        root.addView(playerView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        playerView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (overlayVisible) setOverlay(false);
                else openOverlay(false);
            }
        });

        /* IJK 内核的画面层：默认隐藏，只有切到 IJK 时才显示。
           必须盖在 playerView 之上、弹幕之下。 */
        ijkSurface = new android.view.SurfaceView(this);
        ijkSurface.setVisibility(View.GONE);
        ijkSurface.getHolder().setFormat(android.graphics.PixelFormat.RGBX_8888);
        ijkSurface.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (overlayVisible) setOverlay(false);
                else openOverlay(false);
            }
        });
        root.addView(ijkSurface, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (!liveMode) {
            danmakuView = new DanmakuView(this);
            danmakuView.setDanmakuEnabled(dmOn == 0);
            danmakuView.setPlaying(true);
            root.addView(danmakuView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        /* 上 / 下两层渐变纱：白字压在任意画面上都读得清。
           底部这层多给一档中间色，从画面到玻璃面板之间过渡才不会出现一条硬边。 */
        topScrim = new View(this);
        topScrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x80000000, 0x2E000000, 0x00000000}));
        FrameLayout.LayoutParams lpTop = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(180));
        lpTop.gravity = Gravity.TOP;
        root.addView(topScrim, lpTop);

        scrim = new View(this);
        scrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xD9000000, 0x80000000, 0x2E000000, 0x00000000}));
        FrameLayout.LayoutParams lpScrim = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(460));
        lpScrim.gravity = Gravity.BOTTOM;
        root.addView(scrim, lpScrim);

        /* 底栏容器：整屏竖向排列，上面放一个 weight=1 的空 View 把内容顶到底部。
           信息卡和按钮条都挂在这上面，天然不会互相压住，也不靠 gravity 定位
           （FrameLayout 的 gravity 在个别电视的测量顺序下会跑位）。
           必须在 buildInfoBlock 之前建好 —— 信息卡是往它里面挂的。 */
        barLayer = new LinearLayout(this);
        barLayer.setOrientation(LinearLayout.VERTICAL);
        /* 2026-12-19：底部留白 30dp → 46dp。极米/多数电视开机后 HDMI / 投影画面
           有约 3%~5% 的过扫描（overscan），1080p 上就是 32~54px；原来底栏
           实际距屏幕底边只有约 54px，过扫描刚好把按钮行底部切掉一条。
           抬到 46dp（240dpi 下 69px）+ barPanel 6dp = 78px（约 7.2%），
           留出安全区后按钮整颗都在画面内。 */
        /* 旧版 .player-bar：左右 6vw、底 8vh。1080p 上 6vw≈115px、8vh≈86px，
           避开了电视过扫描；原先写死 48/52dp 在宽屏上左右偏窄、底部偏低 */
        int padH = (int) (getResources().getDisplayMetrics().widthPixels * 0.06f);
        int padB = (int) (getResources().getDisplayMetrics().heightPixels * 0.08f);
        barLayer.setPadding(padH, 0, padH, padB);
        barLayer.setClipChildren(false);
        barLayer.setClipToPadding(false);
        root.addView(barLayer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View push = new View(this);
        barLayer.addView(push, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        buildTopBar(root);
        buildInfoBlock(root);
        buildSeekOsd(root);

        loadingCard = new LinearLayout(this);
        loadingCard.setOrientation(LinearLayout.HORIZONTAL);
        loadingCard.setGravity(Gravity.CENTER);
        spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
        loadingCard.addView(spinner, new LinearLayout.LayoutParams(dp(52), dp(52)));
        loadingCard.setVisibility(View.GONE);
        FrameLayout.LayoutParams lpLoad = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpLoad.gravity = Gravity.CENTER;
        root.addView(loadingCard, lpLoad);

        playGlyph = new PlayGlyph(this);
        playGlyph.setPlaying(true);
        playGlyph.setAlpha(0f);
        FrameLayout.LayoutParams lpGlyph = new FrameLayout.LayoutParams(dp(104), dp(104));
        lpGlyph.gravity = Gravity.CENTER;
        root.addView(playGlyph, lpGlyph);

        buildErrorCard(root);
        buildMediaInfo(root);
        buildBottomBar(root);
        buildPopover(root);
        if (liveMode) {
            buildLivePanels(root);
            /* 点播那一套（顶部 / 底部 scrim、底栏、错误卡、加载卡、暂停图标、媒体信息、面板）
               在直播模式下全程不许出现 —— 不只是「不主动显示」，而是直接摘出画面。
               保留 View 实例（别处还有引用），只让它们彻底不参与绘制。 */
            hideVodLayers();
        }

        setContentView(root);
        paintControls();
        /* 字幕留白必须等 SubtitleView 真正量过尺寸之后再设，构造函数里设会被覆盖 */
        playerView.post(new Runnable() {
            @Override
            public void run() {
                applySubtitleInset();
            }
        });
    }

    /**
     * 字幕抬离底边。
     *
     * 浮层收起时字幕在常规位置（离底 48dp）；浮层展开时底栏要占掉下面约 1/4 屏，
     * 字幕必须整体让位，否则正好被进度条和按钮压住 —— 这是电视上看片最常见的
     * 「字幕被控件挡住」问题，所以两档位跟着浮层状态切。
     */
    private void applySubtitleInset() {
        if (playerView == null) return;
        try {
            androidx.media3.ui.SubtitleView sv = playerView.getSubtitleView();
            if (sv == null) return;
            sv.setBottomPaddingFraction(0.14f);
            ViewGroup.LayoutParams lp = sv.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ((ViewGroup.MarginLayoutParams) lp).bottomMargin =
                        overlayVisible ? dp(168) : dp(48);
            }
            sv.requestLayout();
        } catch (Throwable ignored) {
        }
    }

    /** 调试快照：把当前浮层自绘成 PNG 落到 files/snap.png（不依赖 screencap） */
    private void scheduleSnap() {
        if (!debugSnap) return;
        if (snapPending != null) handler.removeCallbacks(snapPending);
        snapPending = new Runnable() {
            @Override
            public void run() {
                try {
                    View v = findViewById(android.R.id.content);
                    if (v == null || v.getWidth() <= 0 || v.getHeight() <= 0) return;
                    android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                            v.getWidth(), v.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
                    android.graphics.Canvas c = new android.graphics.Canvas(bmp);
                    c.drawColor(0xFF0B0B0F);
                    v.draw(c);
                    java.io.File dir = getExternalFilesDir(null);
                    if (dir == null) dir = getFilesDir();
                    /* 先写临时文件再改名：截图脚本是另一路 adb 在读 snap.png，
                       直接原地写会让它读到半张图（PIL 报 truncated） */
                    java.io.File tmp = new java.io.File(dir, "snap.tmp.png");
                    java.io.FileOutputStream fo = new java.io.FileOutputStream(tmp);
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 92, fo);
                    fo.close();
                    bmp.recycle();
                    java.io.File out = new java.io.File(dir, "snap.png");
                    if (!tmp.renameTo(out)) {
                        out.delete();
                        tmp.renameTo(out);
                    }
                } catch (Throwable ignored) {
                }
            }
        };
        handler.postDelayed(snapPending, 500L);
    }

    /**
     * 调试：snap.on 存在时每 1.2 秒自绘一次。
     * MuMu 把 Activity 放在虚拟屏上，screencap 抓不到（Status -2），
     * 也没法用 input -d 发按键，所以只能让播放器自己定时把画面画出来。
     * 注意 SurfaceView 里的视频帧不走 View.draw，抓到的是黑底 + 浮层，
     * 看 UI 足够。
     */
    private void startSnapLoop() {
        if (!debugSnap) return;
        /* 直播用自己的文件名：MuMu 上点播 / 直播两个页面常常同时活着，
           两个定时器抢同一个 snap.png 会互相覆盖，截图拿到的永远是别人的帧 */
        final String name = liveMode ? "snap_live.png" : "snap.png";
        final Runnable loop = new Runnable() {
            @Override
            public void run() {
                try {
                    View v = findViewById(android.R.id.content);
                    if (v != null && v.getWidth() > 0 && v.getHeight() > 0) {
                        android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                                v.getWidth(), v.getHeight(),
                                android.graphics.Bitmap.Config.ARGB_8888);
                        android.graphics.Canvas c = new android.graphics.Canvas(bmp);
                        c.drawColor(0xFF0B0B0F);
                        v.draw(c);
                        java.io.File dir = getFilesDir();
                        java.io.FileOutputStream fo = new java.io.FileOutputStream(
                                new java.io.File(dir, "snap.png"));
                        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, fo);
                        fo.close();
                        bmp.recycle();
                    }
                } catch (Throwable ignored) {
                }
                handler.postDelayed(this, 1200L);
            }
        };
        handler.postDelayed(loop, 1500L);
    }

    /**
     * 简介卡：正在播放 · 来源 / 大标题 / 简介 / 继续播放 + 收藏。
     *
     * 位置挂在 barLayer 里、控制条正上方 —— 之前它是浮在画面左侧中央的一张裸文字，
     * 下面大片空白、跟底栏也没有关系，看着像「没排完版」。现在收进玻璃卡里、
     * 跟控制条组成一整块底部信息区，视觉上才是一个整体。
     */
    /**
     * 顶栏：左上「返回」、右上画质 / 解码。
     *
     * 之前播放页最上面是一条空的渐变纱，什么都不放 —— 屏幕上方三分之二是黑的，
     * 看着像没做完。补一行极淡的状态文字，既有「这是播放页」的上下文，
     * 又不跟画面抢注意力。这一行不进焦点树，遥控的焦点永远只在底栏里走。
     */
    private void buildTopBar(FrameLayout root) {
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setAlpha(0f);
        topBar.setPadding(dp(38), dp(28), dp(38), 0);

        /* 左上「返回」胶囊：旧版 .player-top .player-back 的 3.3rem 高 / 1.1rem 字 /
           白 14% 底 + 白 16% 描边。遥控器返回键照旧可用，这里只是给屏幕一个落点 */
        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextColor(0xEBFFFFFF);
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        back.getPaint().setFakeBoldText(true);
        back.setLetterSpacing(0.04f);
        back.setGravity(Gravity.CENTER);
        back.setSingleLine(true);
        back.setPadding(dp(19), 0, dp(19), 0);
        back.setBackground(cardBg(0x24FFFFFF, 21, 1, 0x29FFFFFF));
        back.setClickable(true);
        back.setFocusable(false);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        LinearLayout.LayoutParams lpBack = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        topBar.addView(back, lpBack);

        View gap = new View(this);
        topBar.addView(gap, new LinearLayout.LayoutParams(0, 1, 1f));

        /* 右上状态胶囊：和返回键同一套皮，内容仍是画质 / 解码 / 弹幕状态。
           旧版这个位置是一颗「杜比音效」静态胶囊，形制对齐、信息保真 */
        topMeta = new TextView(this);
        topMeta.setText("");
        topMeta.setTextColor(0xEBFFFFFF);
        topMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        topMeta.setLetterSpacing(0.05f);
        topMeta.setSingleLine(true);
        topMeta.setGravity(Gravity.CENTER);
        topMeta.setPadding(dp(19), 0, dp(19), 0);
        topMeta.setBackground(cardBg(0x24FFFFFF, 21, 1, 0x29FFFFFF));
        LinearLayout.LayoutParams lpMeta = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        topBar.addView(topMeta, lpMeta);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP;
        root.addView(topBar, lp);
    }

    /** 快进 / 快退时中央飘出来的时间胶囊（浮层收起也看得到） */
    private void buildSeekOsd(FrameLayout root) {
        seekOsd = new TextView(this);
        seekOsd.setTextColor(0xFFFFFFFF);
        seekOsd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        seekOsd.getPaint().setFakeBoldText(true);
        seekOsd.setLetterSpacing(0.04f);
        seekOsd.setGravity(Gravity.CENTER);
        seekOsd.setPadding(dp(22), dp(12), dp(22), dp(12));
        seekOsd.setBackground(cardBg(0xB3000000, 14, 1, 0x1FFFFFFF));
        seekOsd.setAlpha(0f);
        seekOsd.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER;
        lp.topMargin = dp(70);
        root.addView(seekOsd, lp);
    }

    /**
     * 简介块：以前是一张 560dp 宽的大灰卡，里面还塞了「继续播放 / 收藏」——
     * 那是详情页的东西，摆在播放器上既重复又压画面，一唤出浮层就像退回了详情页。
     * 现在只留排版本身：一行站点、一行片名、两行简介，没有底板，靠底部渐变纱托底。
     * 而且默认不再弹出来，按「更多 · 简介」才展开。
     */
    private void buildInfoBlock(FrameLayout root) {
        infoBlock = new LinearLayout(this);
        infoBlock.setOrientation(LinearLayout.VERTICAL);
        infoBlock.setAlpha(0f);
        infoBlock.setVisibility(View.GONE);
        infoBlock.setPadding(0, 0, dp(24), dp(18));

        infoLabel = new TextView(this);
        infoLabel.setTextColor(0x8CFFFFFF);
        infoLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        infoLabel.setLetterSpacing(0.1f);

        /* 旧版 .player-info h2：3.2rem / 800 / 行高 1.12，贴左下角 */
        titleView = new TextView(this);
        titleView.setText(mediaTitle);
        titleView.setTextColor(0xFFFFFFFF);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 41);
        titleView.getPaint().setFakeBoldText(true);
        titleView.setMaxLines(2);
        titleView.setLineSpacing(dp(3), 1f);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        infoBlock.addView(titleView);

        /* 旧版 .player-info .pi-meta：1.05rem / 白 62% */
        infoMeta = new TextView(this);
        infoMeta.setTextColor(0x9EFFFFFF);
        infoMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.4f);
        infoMeta.setLetterSpacing(0.03f);
        infoMeta.setMaxLines(1);
        infoMeta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lpMeta = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpMeta.topMargin = dp(8);
        infoBlock.addView(infoMeta, lpMeta);

        /* 旧版 .player-info .pi-hint：0.95rem / 白 38% */
        infoHint = new TextView(this);
        infoHint.setText("Media3 直连片源 · 支持 HLS / 4K 硬解 · 左右键快进");
        infoHint.setTextColor(0x61FFFFFF);
        infoHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        infoHint.setMaxLines(1);
        LinearLayout.LayoutParams lpHint = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpHint.topMargin = dp(6);
        infoBlock.addView(infoHint, lpHint);

        descView = new TextView(this);
        descView.setTextColor(0xA8FFFFFF);
        descView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        descView.setMaxLines(2);
        descView.setLineSpacing(dp(4), 1f);
        descView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lpDesc = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpDesc.topMargin = dp(10);
        infoBlock.addView(descView, lpDesc);

        int infoW = (int) (getResources().getDisplayMetrics().widthPixels * 0.52f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                infoW, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.LEFT;
        /* 贴着底栏：简介卡和底栏一起往下坐，别悬在半空 */
        lp.bottomMargin = dp(20);
        barLayer.addView(infoBlock, lp);
    }

    private void buildErrorCard(FrameLayout root) {
        errorCard = new LinearLayout(this);
        errorCard.setOrientation(LinearLayout.VERTICAL);
        errorCard.setPadding(dp(24), dp(20), dp(24), dp(22));
        /* 和「更多」面板同一套皮：同玻璃底、同 20dp 圆角、同描边、同高度。
           之前自带一套红描边玻璃还叠阴影，像系统 Material 弹窗乱入 ——
           错误信号留给标题的红色就够了，框本身不用再喊一遍 */
        /* 同一块深玻璃；错误信号由标题的亮红承担（深底上要用 0xFFFF8A80
           那档亮红，原来那种 #D64545 压近黑只剩一团暗块） */
        errorCard.setBackground(glassBg(20));
        errorCard.setElevation(dp(22));

        TextView t = new TextView(this);
        t.setText("播放失败");
        t.setTextColor(0xFFFF8A80);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        t.getPaint().setFakeBoldText(true);
        errorCard.addView(t);

        errorView = new TextView(this);
        errorView.setTextColor(0xCCF4F4F6);
        errorView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        errorView.setLineSpacing(dp(4), 1f);
        errorView.setPadding(0, dp(8), 0, 0);
        /* 均衡断行：默认策略贪心填满第一行，长错误码经常把最后一个字
           挤成孤行。BALANCED 会平衡各行长度，孤字成行基本消失 */
        errorView.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
        errorCard.addView(errorView);

        errorCard.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                dp(560), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER;   /* 真正的正中间：之前多塞了 60dp leftMargin，被推偏 */
        root.addView(errorCard, lp);
    }

    /** 右上角「媒体信息」：设置面板里点开才显示 */
    private void buildMediaInfo(FrameLayout root) {
        mediaInfoCard = new LinearLayout(this);
        mediaInfoCard.setOrientation(LinearLayout.VERTICAL);
        mediaInfoCard.setPadding(dp(18), dp(14), dp(18), dp(16));
        /* 同一块深玻璃：跟弹窗一套皮 */
        mediaInfoCard.setBackground(glassBg(14));
        mediaInfoCard.setVisibility(View.GONE);

        TextView t = new TextView(this);
        t.setText("媒体信息");
        t.setTextColor(C_GLASS_INK2);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setLetterSpacing(0.08f);
        mediaInfoCard.addView(t);

        formatView = new TextView(this);
        formatView.setTextColor(0xCCF4F4F6);
        formatView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        formatView.setLineSpacing(dp(4), 1f);
        formatView.setPadding(0, dp(7), 0, 0);
        mediaInfoCard.addView(formatView);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                dp(340), ViewGroup.LayoutParams.WRAP_CONTENT);
        /* 左上角：面板全都长在右下角，媒体信息卡以前也挤在右上，一开「设置」
           两张卡就叠在一起（信息透过面板看得见，字压字）。挪到左上彻底错开 */
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.leftMargin = dp(48);
        lp.topMargin = dp(88);
        root.addView(mediaInfoCard, lp);
    }

    /** 底栏：一块玻璃面板里装三行 —— 标题 / 进度 / 按钮 */
    private void buildBottomBar(FrameLayout root) {
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setAlpha(0f);
        /* 裁剪链补全：barPanel / ctrlRow / left / right 早已关闭裁剪，
           但 bottomBar 和 barLayer 还是默认 clipChildren=true，焦点态/描述字
           的溢出仍可能在这里被切掉一条 */
        bottomBar.setClipChildren(false);
        bottomBar.setClipToPadding(false);

        /* 面板本体。以前底栏是「无托盘」的裸排版，全压在渐变纱上，
           看着轻但控件之间没有边界，几十个文字按钮摊平了很难扫读。
           现在收进一块低对比玻璃里（近黑、极细描边），画面还能透上来，
           控件却有了一个明确的容器 —— 这是「简约」和「简陋」的差别。 */
        barPanel = new LinearLayout(this);
        barPanel.setOrientation(LinearLayout.VERTICAL);
        barPanel.setPadding(dp(2), dp(10), dp(2), dp(10));
        /* 聚焦按钮会 scale 放大 1.06，溢出自身边界上下各约 2px；
           ViewGroup 默认 clipChildren=true 会把这 2px 剪掉，
           白圆盘上下就出现一小段平边（第二次「被裁」的元凶）。
           从 barPanel 到按钮行整条链路都要关掉裁剪 */
        barPanel.setClipChildren(false);
        barPanel.setClipToPadding(false);
        /* 不要托盘：玻璃底拿掉，三行内容直接压在底部渐变纱上。
           可读性由 scrim 负责，画面透上来，视觉上少一层「盒子套盒子」 */ 
        barPanel.setBackground(null);
        bottomBar.addView(barPanel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        /* ── 第一行：集数胶囊 + 影片名 + 来源站 ───────────────────────── */
        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        /* 左侧留 4dp：徽章文字（徽章自身 9dp 内边距）正好落在按钮文字列上；
           右侧不留：来源文字要顶到时间码/胶囊背景的右列 */
        metaRow.setPadding(dp(6), 0, 0, 0);

        barBadge = new TextView(this);
        barBadge.setTextColor(0xE6FFFFFF);
        barBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        barBadge.getPaint().setFakeBoldText(true);
        barBadge.setLetterSpacing(0.04f);
        barBadge.setPadding(dp(9), dp(4), dp(9), dp(4));
        /* 集数用中性徽标，不再用亮绿：绿色只在进度条上出现一次，
           整屏就只有一个强调点，眼睛才知道该看哪儿 */
        barBadge.setBackground(cardBg(0x1FFFFFFF, 6, 1, 0x26FFFFFF));
        barBadge.setVisibility(View.GONE);
        metaRow.addView(barBadge);

        barTitle = new TextView(this);
        barTitle.setText(mediaTitle);
        barTitle.setTextColor(0xFFFFFFFF);
        barTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        barTitle.getPaint().setFakeBoldText(true);
        barTitle.setSingleLine(true);
        barTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lpBarTitle = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpBarTitle.leftMargin = dp(10);
        metaRow.addView(barTitle, lpBarTitle);

        barMeta = new TextView(this);
        barMeta.setTextColor(0x70FFFFFF);
        barMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        barMeta.setLetterSpacing(0.03f);
        barMeta.setSingleLine(true);
        barMeta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lpBarMeta = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBarMeta.leftMargin = dp(16);
        metaRow.addView(barMeta, lpBarMeta);

        /* 旧版底栏没有「片名 / 来源」这一行：标题在左下角 .player-info 里。
           metaRow 仍然建好（refreshBarInfo 会往里写），只是不再挂到面板上，
           同一句话只出现一次。 */

        /* ── 第二行：时间 · 进度线 · 总时长 ─────────────────────────── */
        seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);

        progress = new SeekLine(this);
        seekRow.addView(progress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(24)));

        LinearLayout.LayoutParams lpSeekRow = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpSeekRow.topMargin = dp(2);
        barPanel.addView(seekRow, lpSeekRow);

        /* ── 第三行：按钮（整体居中，播放键正好落在屏幕中线上） ───────── */
        timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);

        timeNow = new TextView(this);
        timeNow.setText("00:00");
        timeNow.setTextColor(0x94FFFFFF);
        timeNow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        timeNow.setMinWidth(dp(52));
        timeRow.addView(timeNow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View timeGap = new View(this);
        timeRow.addView(timeGap, new LinearLayout.LayoutParams(0, 1, 1f));

        timeTotal = new TextView(this);
        timeTotal.setText("00:00");
        timeTotal.setTextColor(0x94FFFFFF);
        timeTotal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        timeTotal.setMinWidth(dp(52));
        timeTotal.setGravity(Gravity.RIGHT);
        timeRow.addView(timeTotal);

        LinearLayout.LayoutParams lpTimeRow = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpTimeRow.topMargin = dp(4);
        barPanel.addView(timeRow, lpTimeRow);

        ctrlRow = new LinearLayout(this);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER);
        ctrlRow.setClipChildren(false);   // 同上：别剪聚焦放大的溢出部分
        ctrlRow.setClipToPadding(false);
        LinearLayout.LayoutParams lpCtrl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpCtrl.topMargin = dp(18);
        barPanel.addView(ctrlRow, lpCtrl);

        buildControls();

        barLayer.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void buildControls() {
        ctrlRow.removeAllViews();
        ctrlViews.clear();
        ctrlIds.clear();

        /* 旧版 .player-controls：居中一颗玻璃胶囊，里面 [播放主键] + 文字键，
           间距 1.5rem。不再左右分组铺满 —— 铺满时按钮散到屏幕两端，
           和「一台电视播放器」的观感不搭。 */
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setClipChildren(false);
        pill.setClipToPadding(false);
        pill.setPadding(dp(7), dp(6), dp(7), dp(6));
        pill.setBackground(cardBg(0x8C141416, 28, 1, 0x14FFFFFF));
        ctrlRow.addView(pill, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addCtrl(pill, C_PLAY, "");
        addCtrl(pill, C_SUB, "字幕");
        addCtrl(pill, C_EPISODE, "选集");
        addCtrl(pill, C_NEXT, "下一集");
        addCtrl(pill, C_SPEED, "1x");
        addCtrl(pill, C_DANMAKU, "弹幕");
        addCtrl(pill, C_KERNEL, "内核 " + V_KERNEL[kernelIdx]);
        addCtrl(pill, C_MORE, "更多");

        if (liveMode) {
            ctrlRow.setVisibility(View.GONE);
        }
    }

    /**
     * 按钮行里的一颗控件。
     *
     * 样式规则统一成两条，全行 7 颗无一例外：
     *   常态 —— 无底色、文字 13sp / 白 90%，只靠字间距和左右留白分开；
     *   聚焦 —— 实心白底 + 深字 + 放大 1.06。
     * 之前播放键是「白圆」，其它是「白胶囊」，同一种焦点两种长相，看着就乱。
     * 现在播放键只是尺寸大一号（46dp 对 42dp 高），焦点态跟其它完全一致。
     */
    private void addCtrl(LinearLayout parent, final int id, String text) {
        View v;
        if (id == C_PLAY) {
            final PlayGlyph g = new PlayGlyph(this);
            g.setPlaying(true);
            v = g;
        } else {
            TextView t = new TextView(this);
            t.setText(text);
            t.setTextColor(0xD1FFFFFF);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
            t.setSingleLine(true);
            t.setGravity(Gravity.CENTER);
            t.setLetterSpacing(0.04f);
            /* 旧版 .pl-text：3.2rem 高、左右 1.3rem、1rem 字 */
            t.setPadding(dp(17), 0, dp(17), 0);
            t.setMinHeight(dp(41));
            v = t;
        }
        v.setClickable(true);
        v.setFocusable(false);
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                focusRow = 1;
                ctrlFocus = id;
                paintControls();
                activateCtrl(id);
            }
        });
        /* 注意：PlayGlyph 是裸 View，WRAP_CONTENT 会让它在 AT_MOST 下吃满整行
           （View 的默认 onMeasure 就是这么干的），底栏会被撑到屏幕顶上。
           所以播放键必须给死尺寸（旧版主键 4rem = 51dp）。 */
        LinearLayout.LayoutParams lp;
        if (v instanceof PlayGlyph) {
            lp = new LinearLayout.LayoutParams(dp(51), dp(51));
        } else {
            lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(41));
        }
        lp.leftMargin = dp(9);
        lp.rightMargin = dp(9);
        parent.addView(v, lp);
        ctrlViews.add(v);
        ctrlIds.add(id);
    }

    private int ctrlIndexOf(int id) {
        for (int i = 0; i < ctrlIds.size(); i++) if (ctrlIds.get(i) == id) return i;
        return -1;
    }

    private void paintControls() {
        refreshBarInfo();
        progress.setFocused(overlayVisible && focusRow == 0 && panel == P_NONE);
        for (int i = 0; i < ctrlViews.size(); i++) {
            View v = ctrlViews.get(i);
            int id = ctrlIds.get(i);
            boolean focused = overlayVisible && panel == P_NONE && focusRow == 1 && id == ctrlFocus;
            if (v instanceof PlayGlyph) {
                PlayGlyph g = (PlayGlyph) v;
                /* 与 syncGlyph 同一套规则：片尾（STATE_ENDED）显示三角（重播语义），
                   两处字形永远一个长相，不会出现「底部三角、中央暂停条」的错位 */
                g.setPlaying(player != null && (player.isPlaying() || atEnd(player)));
                /* 焦点态是一颗白色圆：字形必须翻成深色，不然白压白等于消失。
                   旧版主键常态就是白圆，所以这里圆底常驻，只在聚焦时放大 */
                g.setInk(0xFF0B0B0F);
                g.setShadowOn(false);
                v.setBackground(cardBg(0xFFFFFFFF, 26));
                v.setScaleX(focused ? 1.08f : 1f);
                v.setScaleY(focused ? 1.08f : 1f);
                continue;
            }
            TextView t = (TextView) v;
            if (id == C_EPISODE) {
                t.setText(epLabel());
            } else if (id == C_SPEED) {
                t.setText(V_SPEED[speedIdx]);
            } else if (id == C_SUB) {
                t.setText(subIdx > 0 ? "字幕 开" : "字幕");
            } else if (id == C_DANMAKU) {
                t.setText(dmOn == 0 ? "弹幕 开" : "弹幕");
            } else if (id == C_NEXT) {
                t.setText("下一集");
            } else if (id == C_KERNEL) {
                t.setText("内核 " + V_KERNEL[kernelIdx]);
            }
            t.setTextColor(focused ? 0xFF0B0B0F : 0xE6FFFFFF);
            t.getPaint().setFakeBoldText(focused);
            t.setBackground(focused ? pillBg(0xFFFFFFFF, t) : null);
            t.setScaleX(1f);
            t.setScaleY(1f);
            t.setAlpha(id == C_NEXT && !hasNext() ? 0.35f : 1f);
        }
        scheduleSnap();
    }

    /** 底栏标题行：集数胶囊 + 片名 + 来源站。只在内容变了才 setText，避免每次移动焦点都重新排版 */
    private void refreshBarInfo() {
        if (barTitle != null) {
            String want = mediaTitle.isEmpty() ? "正在播放" : mediaTitle;
            if (!want.contentEquals(barTitle.getText().toString())) barTitle.setText(want);
        }
        if (barBadge != null) {
            String want = epNames.isEmpty() ? ""
                    : ("第 " + (epIndex >= 0 ? epIndex + 1 : 1) + " 集");
            if (want.isEmpty()) {
                if (barBadge.getVisibility() != View.GONE) barBadge.setVisibility(View.GONE);
            } else {
                if (!want.contentEquals(barBadge.getText().toString())) barBadge.setText(want);
                if (barBadge.getVisibility() != View.VISIBLE) barBadge.setVisibility(View.VISIBLE);
            }
        }
        if (barMeta != null) {
            StringBuilder sb = new StringBuilder();
            if (!siteName.isEmpty()) sb.append(siteName);
            if (!epNames.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append("共 ").append(epNames.size()).append(" 集");
            }
            String want = sb.toString();
            if (!want.contentEquals(barMeta.getText().toString())) barMeta.setText(want);
        }
        /* 信息块的「来源 · 第 N 集」跟着换集同步；标题行已从底栏挪到这里 */
        if (infoMeta != null) {
            StringBuilder m = new StringBuilder();
            if (!siteName.isEmpty()) m.append(siteName);
            if (!epNames.isEmpty()) {
                if (m.length() > 0) m.append(" · ");
                m.append("第 ").append(epIndex >= 0 ? epIndex + 1 : 1)
                        .append(" 集 / 共 ").append(epNames.size()).append(" 集");
            }
            if (m.length() == 0) m.append("直连片源");
            if (!m.toString().contentEquals(infoMeta.getText().toString())) {
                infoMeta.setText(m.toString());
            }
        }
    }

    private String epLabel() {
        if (epNames.isEmpty()) return "选集";
        int n = epIndex >= 0 ? epIndex + 1 : 1;
        return "选集 " + n + "/" + epNames.size();
    }

    private void refreshEpisodeLabel() {
        paintControls();
    }

    private boolean hasNext() {
        return !epNames.isEmpty() && epIndex >= 0 && epIndex + 1 < epNames.size();
    }

    /* ============================ 浮层 ============================ */

    private void openOverlay(boolean showInfo) {
        if (liveMode) return;   // 直播层有自己的 OSD / 抽屉，点播浮层一个像素都不许出
        overlayVisible = true;
        if (panel == P_NONE) {
            focusRow = 1;
            /* 底栏不再放播放键（暂停/播放由 OK 键专职），默认焦点给「选集」：
               按钮行第一颗，位置稳定不歧义 */
            ctrlFocus = C_EPISODE;
        }
        animate(scrim, true);
        animate(topScrim, true);
        animate(bottomBar, true);
        animate(topBar, true);
        /* 旧版浮层是「左下角信息块 + 底部控制条」常驻组合：唤出控件就把标题 /
           参数 / 提示一起亮出来，一唤出控件不再是光秃秃一条进度线。
           打开二级面板时让位给面板内容，避免两块文字叠在一起。 */
        if (panel == P_NONE) showInfoBlock(true);
        paintControls();
        syncGlyph();
        applySubtitleInset();
        scheduleHide();
    }

    private void setOverlay(boolean visible) {
        if (liveMode) return;
        if (visible) {
            openOverlay(false);
            return;
        }
        overlayVisible = false;
        closePanel();
        animate(scrim, false);
        animate(topScrim, false);
        animate(bottomBar, false);
        animate(topBar, false);
        showInfoBlock(false);
        paintControls();
        syncGlyph();
        applySubtitleInset();
        handler.removeCallbacks(hideOverlay);
    }

    private void showInfoBlock(boolean show) {
        if (infoBlock == null || liveMode) return;
        infoBlock.animate().cancel();
        if (show) {
            if (infoLabel != null) {
                infoLabel.setText(siteName.isEmpty() ? "简介" : "简介 · " + siteName);
            }
            if (titleView != null) {
                String want = mediaTitle.isEmpty() ? "正在播放" : mediaTitle;
                if (!want.contentEquals(titleView.getText().toString())) titleView.setText(want);
            }
            if (infoMeta != null) {
                StringBuilder m = new StringBuilder();
                if (!siteName.isEmpty()) m.append(siteName);
                if (!epNames.isEmpty()) {
                    if (m.length() > 0) m.append(" · ");
                    m.append("第 ").append(epIndex >= 0 ? epIndex + 1 : 1)
                            .append(" 集 / 共 ").append(epNames.size()).append(" 集");
                }
                if (m.length() == 0) m.append("直连片源");
                if (!m.toString().contentEquals(infoMeta.getText().toString())) {
                    infoMeta.setText(m.toString());
                }
            }
            if (descView != null) {
                String d = mediaDesc == null ? "" : mediaDesc.trim();
                /* 旧版信息块只有 标题 / 参数 / 提示 三行；没有简介时不留一行
                   「暂无剧情简介」凑数 */
                descView.setText(d);
                descView.setVisibility(d.isEmpty() ? View.GONE : View.VISIBLE);
            }
            infoBlock.setVisibility(View.VISIBLE);
            /* 卡片是插在控制条上面的，出现时整条会往上顶一格。
               给卡片加一点点上滑位移，这个位移才像是「长出来的」而不是「跳了一下」 */
            infoBlock.setTranslationY(dp(12));
            infoBlock.animate().alpha(1f).translationY(0f).setDuration(220L).start();
        } else {
            infoBlock.animate().alpha(0f).translationY(dp(12)).setDuration(180L).start();
            infoBlock.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (infoBlock != null && infoBlock.getAlpha() == 0f) {
                        infoBlock.setVisibility(View.GONE);
                        infoBlock.setTranslationY(0f);
                    }
                }
            }, 200L);
        }
    }

    /**
     * 快进 / 快退的即时反馈。
     *
     * dir = -1 后退，1 前进，0 只刷新文字（拖动进度条时用）。
     * 这颗胶囊是「遥控器上没有进度条」这件事的补丁：按住左右连跳时，
     * 只有它能让用户确认自己到底跳到哪一秒了。
     */
    private void showSeekOsd(int dir) {
        if (seekOsd == null || player == null) return;
        long dur = player.duration();
        if (dur <= 0) return;   // 直播没有可跳的时间轴
        /* 用「意图位置」而不是 position()：IJK 的 seek 落地前 position 还是旧值，
           否则连按几次右键、胶囊上的时间却一直原地不动，看着像没生效。 */
        long pos = pendingSeekMs >= 0 ? pendingSeekMs : Math.max(0L, player.position());
        /* 箭头只指向动作方向：快退只在左边出「«」，快进只在右边出「»」，
           两端都打箭头会让人以为「一次跳了两段」 */
        String pre = dir < 0 ? "« " : "";
        String suf = dir > 0 ? " »" : "";
        seekOsd.setText(pre + time(pos) + "  /  " + time(dur) + suf);
        seekOsd.setVisibility(View.VISIBLE);
        seekOsd.animate().cancel();
        seekOsd.animate().alpha(1f).setDuration(120L).start();
        if (seekOsdHide != null) handler.removeCallbacks(seekOsdHide);
        seekOsdHide = new Runnable() {
            @Override
            public void run() {
                if (seekOsd == null) return;
                seekOsd.animate().alpha(0f).setDuration(220L).withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (seekOsd != null && seekOsd.getAlpha() == 0f) {
                            seekOsd.setVisibility(View.GONE);
                        }
                    }
                }).start();
            }
        };
        handler.postDelayed(seekOsdHide, 2000L);
    }

    /** 顶栏右侧那一行状态：画质 · 解码 · 弹幕。只在真的变了才重排 */
    private void refreshTopBar() {
        if (topMeta == null) return;
        StringBuilder sb = new StringBuilder();
        int w = 0, h = 0;
        if (player != null) {
            PossiPlayer.MediaInfo mi = player.info();
            if (mi != null) {
                w = mi.w;
                h = mi.h;
            }
        }
        /* 判 4K 不能只看高度：4K 片源大多是裁幅宽银幕（3840×1608、3840×2160 都有），
           码流高度常常不到 2000，只按 h>=2000 会把真 4K 显示成 1080P。
           宽、高任一达标就够——反过来也让 1920×816 这种宽银幕 1080P 不会被误判成 720P。 */
        if (w >= 3300 || h >= 2000) sb.append("4K");
        else if (w >= 1600 || h >= 1000) sb.append("1080P");
        else if (w >= 1100 || h >= 700) sb.append("720P");
        if (sb.length() > 0) sb.append("   ·   ");
        sb.append(decodeLabel());
        if (!liveMode) sb.append("   ·   ").append(dmOn == 0 ? "弹幕开" : "弹幕关");
        String want = sb.toString();
        if (!want.contentEquals(topMeta.getText().toString())) topMeta.setText(want);
    }

    private void animate(View v, boolean show) {
        if (v == null) return;
        v.animate().cancel();
        /* 底栏多给一点点上滑位移：从下往上「推」出来，比单纯淡入有分量。           只在「从无到有」时做，否则连按 OK 会让底栏一抖一抖 */
        if (v == bottomBar) {
            if (show) {
                /* 从完全隐藏弹出时保留上滑起步；如果浮层还在半隐状态被再次唤出
                   （alpha >= 0.5，旧逻辑跳过这一支直接 alpha 动画），translationY
                   会永远停在 dp(18)，整条底栏永久往下偏 18dp 压到屏幕底边外。
                   现在无论从哪个 alpha 进来，都保证 translationY 归 0。 */
                if (v.getAlpha() < 0.5f) v.setTranslationY(dp(18));
                v.animate().alpha(1f).translationY(0f).setDuration(260L).start();
            } else {
                v.animate().alpha(0f).translationY(dp(18)).setDuration(180L).start();
            }
            return;
        }
        v.animate().alpha(show ? 1f : 0f).setDuration(200L).start();
    }

    private void scheduleHide() {
        handler.removeCallbacks(hideOverlay);
        if (debugPanel != 0) return;   // 调试模式下浮层常驻
        if (panel == P_NONE) handler.postDelayed(hideOverlay, HIDE_DELAY_MS);
    }

    /* ============================ 面板骨架 ============================ */

    private void buildPopover(FrameLayout root) {
        popover = new LinearLayout(this);
        popover.setOrientation(LinearLayout.VERTICAL);
        /* 深玻璃：弹窗统一皮（错误卡 / 媒体信息同款）。播放器的底栏、进度条、
           时间码本来就是白字压在暗纱上，弹窗跟上之后整屏只有一套语言，
           不再出现「画面全暗、只有弹窗是一张白纸」的对冲。
           但这里只能用「薄皮」：94% 不透明的黑会把下面的毛玻璃快照层彻底盖死，
           弹窗就又成了黑板 —— 磨砂质感全靠 mPopoverGlass 那层压暗后的画面 */
        popover.setBackground(glassBg(20));
        popover.setElevation(dp(22));
        popover.setPadding(dp(10), dp(10), dp(10), dp(8));
        popover.setVisibility(View.GONE);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(8), 0, dp(8), dp(6));

        popoverTitle = new TextView(this);
        popoverTitle.setTextColor(C_GLASS_INK);
        popoverTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        popoverTitle.getPaint().setFakeBoldText(true);
        head.addView(popoverTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        popoverHint = new TextView(this);
        popoverHint.setTextColor(C_GLASS_INK2);
        popoverHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        head.addView(popoverHint);
        popover.addView(head);

        /* 面板高度跟着内容走，但最多占屏幕的这么多 —— 内容少时不留大白框，
           内容多（比如 46 集的选集网格）时滚动，不会顶出屏幕 */
        int panelMaxH = getResources().getDisplayMetrics().heightPixels - dp(200) - dp(40);
        popoverScroll = new MaxScroll(this, panelMaxH);
        popoverScroll.setVerticalScrollBarEnabled(false);
        popoverList = new LinearLayout(this);
        popoverList.setOrientation(LinearLayout.VERTICAL);
        popoverScroll.addView(popoverList, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        popover.addView(popoverScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                dp(368), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.RIGHT | Gravity.BOTTOM;
        lp.rightMargin = dp(48);
        /* 贴着底栏上沿浮起来：缩小后整块往下坐一点，顶边不再顶到画面右上角 */
        lp.bottomMargin = dp(150);

        /* 毛玻璃层：与弹窗同位同尺寸，画在视频之上、弹窗之下。
           内容是打开瞬间的视频快照（模糊+压暗）——和抽屉/源面板同一套方案 A。
           没有它，glassBg 的半透明深底就是一块「挖掉的黑洞」，透出来的画面又亮又乱
           （用户截图圈出的就是这个）。尺寸要等弹窗量完才知道，由 layout 回调补算 */
        mPopoverGlass = new android.widget.ImageView(this);
        mPopoverGlass.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
        mPopoverGlass.setVisibility(View.GONE);
        mPopoverGlass.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(20));
            }
        });
        mPopoverGlass.setClipToOutline(true);
        /* 压在暗纱 / 底栏之上（它们晚于这一步加进 root，默认会盖住玻璃），
           但比弹窗的 22dp 低一档：玻璃在下、弹窗在上，阴影也顺理成章 */
        mPopoverGlass.setElevation(dp(21));
        root.addView(mPopoverGlass, new FrameLayout.LayoutParams(0, 0));

        root.addView(popover, lp);

        /* 每个面板内容不一样高（选集网格 / 字幕列表都是异步长出来的），
           尺寸一变就重抓一帧，玻璃永远贴着弹窗 */
        popover.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b,
                                       int ol, int ot, int or, int ob) {
                if (l == ol && t == ot && r == or && b == ob) return;
                applyPopoverGlass();
            }
        });
    }

    /** ScrollView 带最大高度：内容少时贴合内容，内容多时滚动，不会顶出屏幕 */
    private static class MaxScroll extends ScrollView {
        private final int maxH;

        MaxScroll(Context c, int maxH) {
            super(c);
            this.maxH = Math.max(maxH, 200);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec,
                    MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
        }
    }

    /** 顶级面板：从浮层/底栏直接打开，没有父级 */
    private void openPanel(int id) {
        openPanel(id, P_NONE);
    }

    /**
     * 带父级打开：panelParent 必须由调用点显式传入 —— 同一个面板既可能从
     * 「更多」进（三级，返回回「更多」），也可能从底栏/菜单键进（顶级，返回直接关），
     * 面板自己没法判断该归谁，只有打开那一刻的调用点知道。
     * 以前「更多」里的三级面板没传 parent，panelParent 一直是 P_NONE，
     * 按返回就整个菜单直接退出 —— 就是用户报的那个毛病。
     */
    private void openPanel(int id, int parent) {
        if (panel == id) {
            closePanel();
            return;
        }
        /* 记住祖父级：从 parent 面板里打开子面板时，parent 自己的父级
           就是退回 parent 之后的再上一级；顶级打开（parent=P_NONE）没有祖父 */
        panelGrand = (parent != P_NONE && panel == parent) ? panelParent : P_NONE;
        panelParent = parent;
        panel = id;
        panelFocus = 0;
        handler.removeCallbacks(hideOverlay);
        if (bottomBar != null) {
            bottomBar.animate().cancel();
            bottomBar.setAlpha(1f);
        }
        if (scrim != null) scrim.setAlpha(1f);
        if (topScrim != null) topScrim.setAlpha(1f);
        overlayVisible = true;
        showInfoBlock(false);
        buildPanel(id);
        popover.setVisibility(View.VISIBLE);
        /* 毛玻璃要等这一帧量完尺寸才铺得上；layout 回调里还会再补一次 */
        popover.post(new Runnable() {
            @Override
            public void run() {
                applyPopoverGlass();
            }
        });
        popover.animate().cancel();
        popover.animate().alpha(1f).setDuration(140L).start();
        /* 面板从右侧弹出来，错误卡片往左让一让，别被压住 */
        if (errorCard != null) errorCard.setTranslationX(-dp(160));
        paintControls();
    }

    private void closePanel() {
        if (panel == P_NONE) return;
        panel = P_NONE;
        panelParent = P_NONE;
        panelGrand = P_NONE;
        if (popover != null) popover.setVisibility(View.GONE);
        hideGlass(mPopoverGlass);
        if (mFrostFrame != null) {
            mFrostFrame.recycle();
            mFrostFrame = null;
        }
        if (errorCard != null) errorCard.setTranslationX(0);
        if (overlayVisible && panel == P_NONE) showInfoBlock(true);
        paintControls();
        scheduleHide();
    }

    /** 返回上一级：子面板退到父面板（父面板自己的父级也带上），顶级直接关闭 */
    private void backPanel() {
        if (panel == P_NONE) return;
        /* 以前这里先把 panel 清成 P_NONE 再调 closePanel()，而 closePanel 开头
           就是 if (panel == P_NONE) return —— 隐藏 popover 的代码永远跑不到，
           「更多」面板按返回就永远悬浮在屏幕上。保持 panel 原值交给 closePanel */
        int up = panelParent;
        int grand = panelGrand;
        panelGrand = P_NONE;
        if (up != P_NONE) openPanel(up, grand);
        else closePanel();
    }

    private void buildPanel(int id) {
        panelHint = null;
        panelRows.clear();
        panelViews.clear();
        panelValueViews.clear();
        popoverList.removeAllViews();
        epGrid = null;
        epChips.clear();

        switch (id) {
            case P_EPISODE: buildEpisodePanel(); return;
            case P_DANMAKU: buildDanmakuPanel(); break;
            case P_DM_CFG: buildDmCfgPanel(); break;
            case P_SUB: buildSubPanel(); break;
            case P_SUB_LIST: buildSubListPanel(); break;
            case P_SUB_SEARCH: buildSubSearchPanel(); break;
            case P_AUDIO: buildAudioPanel(); break;
            case P_SKIP: buildSkipPanel(); break;
            case P_SET: buildSetPanel(); break;
            case P_SPEED: buildSpeedPanel(); break;
            case P_STEP: buildStepPanel(); break;
            case P_MORE: buildMorePanel(); break;
            case P_KERNEL: buildKernelPanel(); break;
            case P_EXTERNAL: buildExternalPanel(); break;
            case P_EXTERNAL_ALL: buildExternalAllPanel(); break;
            default: break;
        }
        renderRows();
    }

    private Row row(int type, String label) {
        Row r = new Row();
        r.type = type;
        r.label = label;
        return r;
    }

    private void addRow(Row r) {
        panelRows.add(r);
    }

    /** 把 panelRows 画成竖列表（播放页弹窗统一深玻璃 + 亮字，见 C_GLASS_*） */
    private void renderRows() {
        popoverList.removeAllViews();
        panelViews.clear();
        panelValueViews.clear();
        boolean dark = true;
        /* 每次重画面板内容都会走到这里 —— 底皮必须和 buildPopover 保持一致用「薄皮」。
           这里以前是 glassBg（94% 不透明），一重建就把下面那层毛玻璃快照整个盖死：
           只有弹窗淡出的一瞬间才看得到玻璃（用户当场发现的就是这个现象） */
        popover.setBackground(glassBg(20));
        popoverTitle.setTextColor(C_GLASS_INK);
        popoverHint.setTextColor(C_GLASS_INK2);
        /* 面板可以自己指定提示：没指定的才用这条通用文案。
           以前无条件覆盖，buildKernelPanel 里写的「确认切换」永远显示不出来 */
        popoverHint.setText(panelHint != null ? panelHint : "上下选择 · 左右调整 · 返回关闭");

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        /* 内衬卡：比面板亮一档的白（6% 左右），把行列表从面板底上轻轻托出来。
           深底下不能用「更透的白」——那层会跟着画面一起变灰，边界反而糊掉 */
        card.setBackground(cardBg(0x12FFFFFF, 12, 1, 0x1AFFFFFF));
        card.setPadding(dp(4), dp(4), dp(4), dp(4));
        popoverList.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int firstFocusable = -1;
        for (int i = 0; i < panelRows.size(); i++) {
            Row r = panelRows.get(i);
            if (r.type == R_TITLE) {
                TextView t = new TextView(this);
                t.setText(r.label);
                t.setTextColor(dark ? C_GLASS_INK2 : C_INK3);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                t.setPadding(dp(12), dp(9), dp(12), dp(5));
                t.setLineSpacing(dp(2), 1f);
                popoverList.addView(t, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                panelViews.add(null);
                panelValueViews.add(null);
                continue;
            }
            if (firstFocusable < 0) firstFocusable = i;

            if (card.getChildCount() > 0) {
                View line = new View(this);
                line.setBackgroundColor(dark ? C_GLASS_LINE : C_LINE);
                LinearLayout.LayoutParams lpLine = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 1);
                lpLine.leftMargin = dp(12);
                lpLine.rightMargin = dp(12);
                card.addView(line, lpLine);
            }

            LinearLayout rowView = new LinearLayout(this);
            rowView.setOrientation(LinearLayout.HORIZONTAL);
            rowView.setGravity(Gravity.CENTER_VERTICAL);
            rowView.setPadding(dp(11), dp(9), dp(11), dp(9));

            TextView k = new TextView(this);
            k.setText(r.label);
            k.setTextColor(dark ? C_GLASS_INK : C_INK);
            k.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            k.setSingleLine(true);
            k.setEllipsize(android.text.TextUtils.TruncateAt.END);
            rowView.addView(k, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView v = new TextView(this);
            v.setTextColor(dark ? C_GLASS_INK2 : C_INK3);
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            v.setSingleLine(true);
            v.setGravity(Gravity.RIGHT);
            v.setMaxWidth(dp(220));
            v.setEllipsize(android.text.TextUtils.TruncateAt.END);
            rowView.addView(v);

            if (r.type == R_SWITCH) {
                v.setText(r.on ? "开" : "关");
            } else if (r.type == R_OPTION) {
                v.setText(r.checked ? "✓" : "");
            } else if (r.type == R_STEP || r.type == R_ACTION) {
                v.setText(r.value);
            }

            card.addView(rowView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            panelViews.add(rowView);
            panelValueViews.add(v);
        }

        if (panelFocus < 0 || panelFocus >= panelRows.size()
                || panelRows.get(panelFocus).type == R_TITLE) {
            panelFocus = Math.max(0, firstFocusable);
        }
        paintPanel();
    }

    private void paintPanel() {
        for (int i = 0; i < panelViews.size(); i++) {
            View rowView = panelViews.get(i);
            if (rowView == null) continue;
            boolean focused = i == panelFocus;
            /* 焦点行用反色实心白胶囊 + 深墨字：深玻璃面板里每一行都是半透的，
               唯一的实心块就是焦点，隔三米也看得出光标停在哪儿
               （白面板时代相反：面板是实的，焦点必须是唯一的实心黑块）。 */
            rowView.setBackground(focused ? cardBg(C_GLASS_SEL, 12) : null);
            if (rowView instanceof LinearLayout) {
                LinearLayout row = (LinearLayout) rowView;
                if (row.getChildCount() > 0 && row.getChildAt(0) instanceof TextView) {
                    ((TextView) row.getChildAt(0)).setTextColor(focused ? C_GLASS_SEL_INK : C_GLASS_INK);
                }
            }
            TextView v = panelValueViews.get(i);
            if (v != null) v.setTextColor(focused ? C_GLASS_SEL_INK2 : C_GLASS_INK2);
        }
        scrollPanelIntoView();
        scheduleSnap();
    }

    private void scrollPanelIntoView() {
        if (popoverScroll == null || panelFocus < 0 || panelFocus >= panelViews.size()) return;
        final View v = panelViews.get(panelFocus);
        if (v == null) return;
        popoverScroll.post(new Runnable() {
            @Override
            public void run() {
                int top = v.getTop() - (popoverScroll.getHeight() / 2 - v.getHeight() / 2);
                popoverScroll.smoothScrollTo(0, Math.max(0, top));
            }
        });
    }

    /* ============================ 各面板 ============================ */

    private void buildDanmakuPanel() {
        popoverTitle.setText("弹幕");
        Row sw = row(R_SWITCH, "开启弹幕");
        sw.on = dmOn == 0;
        sw.act = new Runnable() {
            @Override
            public void run() {
                dmOn = dmOn == 0 ? 1 : 0;
                if (danmakuView != null) {
                    danmakuView.setDanmakuEnabled(dmOn == 0);
                    if (dmOn == 0) loadDanmaku();
                }
                savePlayerPrefs();
            }
        };
        addRow(sw);

        Row cfg = row(R_ACTION, "显示设置");
        cfg.value = "›";
        cfg.act = new Runnable() {
            @Override
            public void run() {
                openPanel(P_DM_CFG, P_DANMAKU);
            }
        };
        addRow(cfg);

        addRow(row(R_TITLE, danmakuView != null && danmakuView.count() > 0
                ? "已载入 " + danmakuView.count() + " 条弹幕"
                : "当前片源还没有弹幕数据"));
    }

    private void buildDmCfgPanel() {
        popoverTitle.setText("显示设置");
        panelParent = P_DANMAKU;

        Row r1 = row(R_STEP, "字号大小");
        r1.value = V_DM_SIZE[dmSizeIdx];
        r1.act = new Runnable() {
            @Override
            public void run() {
                dmSizeIdx = stepVal(dmSizeIdx, V_DM_SIZE.length);
                if (danmakuView != null) danmakuView.setTextSizeSp(DM_SIZE_VALS[dmSizeIdx]);
                savePlayerPrefs();
                buildPanel(P_DM_CFG);
            }
        };
        addRow(r1);

        Row r2 = row(R_STEP, "不透明度");
        r2.value = V_DM_ALPHA[dmAlphaIdx];
        r2.act = new Runnable() {
            @Override
            public void run() {
                dmAlphaIdx = stepVal(dmAlphaIdx, V_DM_ALPHA.length);
                if (danmakuView != null) danmakuView.setAlphaPct(DM_ALPHA_VALS[dmAlphaIdx]);
                savePlayerPrefs();
                buildPanel(P_DM_CFG);
            }
        };
        addRow(r2);

        Row r3 = row(R_STEP, "速度");
        r3.value = V_DM_SPEED[dmSpeedIdx];
        r3.act = new Runnable() {
            @Override
            public void run() {
                dmSpeedIdx = stepVal(dmSpeedIdx, V_DM_SPEED.length);
                if (danmakuView != null) danmakuView.setSpeedSec(DM_SPEED_VALS[dmSpeedIdx]);
                savePlayerPrefs();
                buildPanel(P_DM_CFG);
            }
        };
        addRow(r3);

        Row r4 = row(R_STEP, "显示区域");
        r4.value = V_DM_AREA[dmAreaIdx];
        r4.act = new Runnable() {
            @Override
            public void run() {
                dmAreaIdx = stepVal(dmAreaIdx, V_DM_AREA.length);
                if (danmakuView != null) danmakuView.setAreaPct(DM_AREA_VALS[dmAreaIdx]);
                savePlayerPrefs();
                buildPanel(P_DM_CFG);
            }
        };
        addRow(r4);
    }

    private void buildSubPanel() {
        popoverTitle.setText("字幕");

        Row off = row(R_OPTION, "关闭字幕");
        off.checked = subIdx == 0 && extSubs.isEmpty();
        off.act = new Runnable() {
            @Override
            public void run() {
                subIdx = 0;
                detachExternalSubs();
                applySubtitle(0);
                buildPanel(P_SUB);
            }
        };
        addRow(off);

        Row list = row(R_ACTION, "字幕列表");
        int n = textLabels.size() + extSubs.size();
        list.value = (n == 0 ? "无内嵌轨" : n + " 条") + " ›";
        list.act = new Runnable() {
            @Override
            public void run() {
                openPanel(P_SUB_LIST, P_SUB);
            }
        };
        addRow(list);

        Row online = row(R_ACTION, "在线字幕");
        online.value = subStatus.isEmpty() ? "›" : subStatus;
        online.act = new Runnable() {
            @Override
            public void run() {
                subQuery = guessQuery();
                openPanel(P_SUB_SEARCH, P_SUB);
            }
        };
        addRow(online);

        Row imp = row(R_ACTION, "导入字幕文件");
        imp.value = "本地 srt / ass";
        imp.act = new Runnable() {
            @Override
            public void run() {
                pickSubtitleFile();
            }
        };
        addRow(imp);

        addRow(row(R_TITLE, "内嵌字幕轨来自片源本身；在线字幕要先在「在线字幕 · 凭据」里填一次 Token / API Key。"));
    }

    private void buildSubListPanel() {
        popoverTitle.setText("字幕列表");
        panelParent = P_SUB;

        if (textLabels.isEmpty() && extSubs.isEmpty()) {
            addRow(row(R_TITLE, "这个片源没有内嵌字幕轨，试试「在线字幕」。"));
        }
        for (int i = 0; i < textLabels.size(); i++) {
            final int idx = i + 1;
            Row r = row(R_OPTION, textLabels.get(i));
            r.checked = subIdx == idx;
            r.act = new Runnable() {
                @Override
                public void run() {
                    detachExternalSubs();
                    subIdx = idx;
                    applySubtitle(idx);
                    buildPanel(P_SUB_LIST);
                }
            };
            addRow(r);
        }
        for (int i = 0; i < extSubs.size(); i++) {
            final int idx = i;
            Row r = row(R_OPTION, "外挂 · " + extSubNames.get(i));
            r.checked = subIdx == 100 + idx;
            r.act = new Runnable() {
                @Override
                public void run() {
                    applyExternalSub(idx);
                    buildPanel(P_SUB_LIST);
                }
            };
            addRow(r);
        }
    }

    private void buildSubSearchPanel() {
        popoverTitle.setText("搜索字幕");
        panelParent = P_SUB;

        Row q = row(R_ACTION, "片名");
        q.value = subQuery.isEmpty() ? "点此用当前片名" : subQuery;
        q.act = new Runnable() {
            @Override
            public void run() {
                if (subQuery.isEmpty()) subQuery = guessQuery();
                runSubSearch();
            }
        };
        addRow(q);

        Row src = row(R_STEP, "字幕接口");
        src.value = SubSearch.P_ASSRT.equals(subProvider) ? "assrt 射手" : "OpenSubtitles";
        src.act = new Runnable() {
            @Override
            public void run() {
                subProvider = SubSearch.P_ASSRT.equals(subProvider)
                        ? SubSearch.P_OSUB : SubSearch.P_ASSRT;
                savePlayerPrefs();
                buildPanel(P_SUB_SEARCH);
            }
        };
        addRow(src);

        Row cred = row(R_ACTION, "凭据");
        boolean hasCred = SubSearch.P_ASSRT.equals(subProvider) ? !subToken.isEmpty() : !subKey.isEmpty();
        cred.value = hasCred ? "已配置" : "未配置 · 点此填写";
        cred.act = new Runnable() {
            @Override
            public void run() {
                editSubCredential();
            }
        };
        addRow(cred);

        Row go = row(R_ACTION, subSearching ? "搜索中…" : "开始搜索");
        go.value = "›";
        go.act = new Runnable() {
            @Override
            public void run() {
                runSubSearch();
            }
        };
        addRow(go);

        if (!subStatus.isEmpty()) {
            addRow(row(R_TITLE, subStatus));
        }
        for (int i = 0; i < subResults.size(); i++) {
            final SubSearch.Item it = subResults.get(i);
            Row r = row(R_ACTION, it.name);
            r.value = (it.lang.isEmpty() ? "" : it.lang + " ") + it.fmt;
            r.act = new Runnable() {
                @Override
                public void run() {
                    fetchSub(it);
                }
            };
            addRow(r);
        }
        if (subResults.isEmpty() && subStatus.isEmpty()) {
            addRow(row(R_TITLE, "先点「开始搜索」。结果按语种和格式列出，选中即下载并加载。"));
        }
    }

    private void buildAudioPanel() {
        popoverTitle.setText("音频");
        Row mute = row(R_SWITCH, "静音音频");
        mute.on = muted;
        mute.act = new Runnable() {
            @Override
            public void run() {
                muted = !muted;
                if (player != null) player.setVolume(muted ? 0f : 1f);
                buildPanel(P_AUDIO);
            }
        };
        addRow(mute);

        if (audioLabels.isEmpty()) {
            addRow(row(R_TITLE, "这个片源只有一条音轨"));
        }
        for (int i = 0; i < audioLabels.size(); i++) {
            final int idx = i + 1;
            Row r = row(R_OPTION, audioLabels.get(i));
            r.checked = audioIdx == idx;
            r.act = new Runnable() {
                @Override
                public void run() {
                    audioIdx = idx;
                    applyAudioTrack(idx);
                    buildPanel(P_AUDIO);
                }
            };
            addRow(r);
        }
    }

    private void buildSkipPanel() {
        popoverTitle.setText("跳过设置");
        Row mode = row(R_STEP, "跳过方式");
        mode.value = skipAuto ? "自动跳过" : "提示跳过";
        mode.act = new Runnable() {
            @Override
            public void run() {
                skipAuto = !skipAuto;
                savePlayerPrefs();
                buildPanel(P_SKIP);
            }
        };
        addRow(mode);

        Row head = row(R_ACTION, "跳过片头");
        head.value = headMs > 0 ? clock(headMs) : "未设置";
        head.act = new Runnable() {
            @Override
            public void run() {
                headMs = player == null ? 0 : Math.max(0, player.position());
                headSkipped = false;
                savePlayerPrefs();
                buildPanel(P_SKIP);
            }
        };
        addRow(head);

        Row headMark = row(R_ACTION, "标记当前为片头");
        headMark.value = "现在";
        headMark.act = head.act;
        addRow(headMark);

        Row tail = row(R_ACTION, "跳过片尾");
        tail.value = tailMs > 0 ? clock(tailMs) : "未设置";
        tail.act = new Runnable() {
            @Override
            public void run() {
                long dur = player == null ? 0 : player.duration();
                if (dur <= 0 || player == null) { tailMs = 0; return; }
                tailMs = Math.max(0, dur - player.position());
                tailSkipped = false;
                savePlayerPrefs();
                buildPanel(P_SKIP);
            }
        };
        addRow(tail);

        Row tailMark = row(R_ACTION, "标记当前为片尾");
        tailMark.value = "现在";
        tailMark.act = tail.act;
        addRow(tailMark);

        addRow(row(R_TITLE, "片头：起播后自动跳到该时间点。片尾：剩不到该时长直接结束。"));
    }

    /**
     * 「更多」：把主行放不下的低频项收进来。
     * 每一项都是一个入口，点进去还是原来那套子面板（返回键逐级退回），
     * 所以内容并没有减少，只是把「一眼要看清」和「偶尔才调」分了两层。
     */
    private void buildMorePanel() {
        popoverTitle.setText("更多");

        Row vol = row(R_SWITCH, "静音");
        vol.on = muted;
        vol.act = new Runnable() {
            @Override
            public void run() {
                muted = !muted;
                if (player != null) player.setVolume(muted ? 0f : 1f);
                buildPanel(P_MORE);
            }
        };
        addRow(vol);

        Row audio = row(R_ACTION, "音轨");
        audio.value = audioLabels.isEmpty() ? "默认" : (audioLabels.size() + " 条");
        audio.act = new Runnable() {
            @Override
            public void run() {
                refreshTrackLists();
                openPanel(P_AUDIO, P_MORE);
            }
        };
        addRow(audio);

        Row step = row(R_ACTION, "快进间隔");
        step.value = V_STEP[stepIdx] + " ›";
        step.act = new Runnable() {
            @Override
            public void run() {
                openPanel(P_STEP, P_MORE);
            }
        };
        addRow(step);

        Row skip = row(R_ACTION, "片头片尾");
        skip.value = (headMs > 0 || tailMs > 0 ? "已设置" : "未设置") + " ›";
        skip.act = new Runnable() {
            @Override
            public void run() {
                openPanel(P_SKIP, P_MORE);
            }
        };
        addRow(skip);

        Row set = row(R_ACTION, "播放设置");
        set.value = decodeLabel() + " ›";
        set.act = new Runnable() {
            @Override
            public void run() {
                refreshTrackLists();
                openPanel(P_SET, P_MORE);
            }
        };
        addRow(set);

        /* 「用其他播放器打开」不在这里重复摆一道：它已经在「播放设置 → 播放内核」
           列表最底下，两条路径进同一个面板，摆两次只会让「更多」多一行噪音 */
    }

    private void buildSetPanel() {
        popoverTitle.setText("设置");

        /* 两行各管一件事：内核 = 用哪个引擎，解码方式 = 硬解还是软解。
           去重去的是「用其他播放器打开」那条独立入口（它已收进内核菜单最底下），
           硬解 / 软解这个开关必须留在面板上，不能藏进二级菜单。 */
        Row ker = row(R_STEP, "播放内核");
        ker.value = V_KERNEL[kernelIdx] + " ›";
        ker.act = new Runnable() {
            @Override
            public void run() {
                /* 进二级菜单选，选中另一颗才真的切 —— 和底栏那颗内核按钮走同一张列表 */
                openPanel(P_KERNEL, P_SET);
            }
        };
        addRow(ker);

        Row dec = row(R_STEP, "解码方式");
        dec.value = decodeStepLabel() + " ⌄";
        dec.act = new Runnable() {
            @Override
            public void run() {
                decodeIdx = nextDecode(decodeIdx);
                savePlayerPrefs();
                restartWithDecoder();
                buildPanel(P_SET);
            }
        };
        addRow(dec);

        Row sc = row(R_STEP, "画面");
        sc.value = V_SCALE[scaleIdx] + " ⌄";
        sc.act = new Runnable() {
            @Override
            public void run() {
                scaleIdx = stepVal(scaleIdx, V_SCALE.length);
                applyScale();
                savePlayerPrefs();
                buildPanel(P_SET);
            }
        };
        addRow(sc);

        Row mi = row(R_SWITCH, "媒体信息");
        mi.on = mediaInfoCard != null && mediaInfoCard.getVisibility() == View.VISIBLE;
        mi.act = new Runnable() {
            @Override
            public void run() {
                boolean show = mediaInfoCard.getVisibility() != View.VISIBLE;
                mediaInfoCard.setVisibility(show ? View.VISIBLE : View.GONE);
                refreshFormat();
                buildPanel(P_SET);
            }
        };
        addRow(mi);

        addRow(row(R_TITLE, "自动：硬解优先，解不动自动降级重试；花屏 / 绿屏时改「软解」。"));
    }

    /** 设置面板里「解码方式」那一行显示什么：EXO 说自动/硬件解码/软件解码，IJK 只有硬 / 软两态 */
    private String decodeStepLabel() {
        if (kernelIdx == PossiPlayer.KERNEL_IJK) {
            return decodeIdx == 2 ? "软件解码" : "硬件解码";
        }
        return V_DECODE_LONG[decodeIdx];
    }

    /**
     * 换一档解码。IJK 只有两态（MediaCodec 硬解 / FFmpeg 软解），
     * 若也走三档循环，第一下按在 0→1 上画面和标签都不变，用户会以为按键失灵 —— 所以直接互切。
     */
    private int nextDecode(int cur) {
        if (kernelIdx == PossiPlayer.KERNEL_IJK) {
            return cur == 2 ? 0 : 2;
        }
        return (cur + 1) % V_DECODE.length;
    }

    private void buildSpeedPanel() {
        popoverTitle.setText("播放倍速");
        for (int i = 0; i < V_SPEED.length; i++) {
            final int idx = i;
            Row r = row(R_OPTION, V_SPEED[i]);
            r.checked = speedIdx == idx;
            r.act = new Runnable() {
                @Override
                public void run() {
                    speedIdx = idx;
                    if (player != null) player.setSpeed(SPEED_VALS[idx] / 1000f);
                    savePlayerPrefs();
                    buildPanel(P_SPEED);
                }
            };
            addRow(r);
        }
    }

    private void buildStepPanel() {
        popoverTitle.setText("快进步长");
        for (int i = 0; i < V_STEP.length; i++) {
            final int idx = i;
            Row r = row(R_OPTION, V_STEP[i]);
            r.checked = stepIdx == idx;
            r.act = new Runnable() {
                @Override
                public void run() {
                    stepIdx = idx;
                    savePlayerPrefs();
                    buildPanel(P_STEP);
                }
            };
            addRow(r);
        }
    }

    /* ---------------------------- 播放内核二级菜单 ---------------------------- */

    /**
     * 换内核 = 换解码引擎 = 当前这集必须重开，正在看的画面必然断一下。
     * 所以不再做成「点一下就地轮换」：点开先看这张列表，确认选中另一颗才真正切，
     * 选中的还是当前那颗就什么都不做（不会白断一次）。
     * 硬解 / 软解不在这张表里 —— 它是设置面板上的「解码方式」，两层分开。
     */
    private void buildKernelPanel() {
        popoverTitle.setText("播放内核");
        panelHint = "上下选择 · 确认切换（会重开当前画面）";
        for (int i = 0; i < V_KERNEL.length; i++) {
            final int idx = i;
            Row r = row(R_OPTION, kernelLabel(i));
            r.checked = kernelIdx == idx;
            r.act = new Runnable() {
                @Override
                public void run() {
                    /* 已经是这颗：只收起菜单，不重启解码 */
                    if (idx == kernelIdx) {
                        backPanel();
                        return;
                    }
                    kernelIdx = idx;
                    /* 换内核 = 换解码引擎，自动降级标记全部重置 */
                    ijkFallbackTried = false;
                    softFallbackTried = false;
                    ijkSoftTried = false;
                    savePlayerPrefs();
                    toast("播放内核：" + V_KERNEL[idx]);
                    paintControls();
                    backPanel();
                    restartWithDecoder();
                }
            };
            addRow(r);
        }

        /* 外部播放器入口就放这张列表最底下：它是「换个人来播」的最后一种，
           跟上面两颗内核同一个语义，不用在设置面板里再并排占一行。 */
        Row ext = row(R_ACTION, "用其他播放器打开");
        ext.value = "Kodi / 系统 ›";
        ext.act = new Runnable() {
            @Override
            public void run() {
                openPanel(P_EXTERNAL, P_KERNEL);
            }
        };
        addRow(ext);

        addRow(row(R_TITLE, "EXO：Media3，严格按芯片能力表，兼容性最稳。\n"
                + "IJK：ijkplayer + FFmpeg，绕开能力表兜底，更吃 CPU。"));
    }

    private String kernelLabel(int idx) {
        if (idx == PossiPlayer.KERNEL_IJK) return "IJK · ijkplayer / FFmpeg";
        return "EXO · Media3";
    }

    /* ---------------------------- 用其他播放器打开 ---------------------------- */

    /**
     * 交给系统/第三方播放器：这类外部应用拿不到我们在用的 http headers 和外挂字幕，
     * 所以只传原始地址；起播前先把自己暂停，免得两边同时出声。
     */
    private void buildExternalPanel() {
        popoverTitle.setText("用其他播放器打开");
        panelHint = "交给外部播放器后本页暂停 · 返回可继续";

        Row sys = row(R_ACTION, "系统播放器");
        sys.value = "系统默认 ›";
        sys.act = new Runnable() {
            @Override
            public void run() {
                launchSystemDefault();
            }
        };
        addRow(sys);

        for (int i = 0; i < V_PLAYERS.length; i++) {
            final String pkg = V_PLAYERS[i][0];
            final String name = V_PLAYERS[i][1];
            if (!appInstalled(pkg)) continue;
            Row r = row(R_ACTION, name);
            r.value = "打开 ›";
            r.act = new Runnable() {
                @Override
                public void run() {
                    launchExternal(pkg);
                }
            };
            addRow(r);
        }

        Row pick = row(R_ACTION, "选择其他应用…");
        pick.value = "全部应用 ›";
        pick.act = new Runnable() {
            @Override
            public void run() {
                openPanel(P_EXTERNAL_ALL, P_EXTERNAL);
            }
        };
        addRow(pick);

        addRow(row(R_TITLE, "外部播放器不接收登录 headers 与外挂字幕，"
                + "需要这些能力时请留在本播放器内。"));
    }

    /** 本机所有能接收视频的应用，用 Possi 深玻璃面板列出来（不再弹系统白底选择器） */
    private void buildExternalAllPanel() {
        popoverTitle.setText("选择其他应用");
        panelHint = "上下选择 · 确认打开 · 返回上一级";
        if (mediaUrl == null || mediaUrl.isEmpty()) {
            addRow(row(R_TITLE, "没有可播放的地址"));
            return;
        }
        try {
            java.util.LinkedHashMap<String, android.content.pm.ResolveInfo> map =
                    new java.util.LinkedHashMap<>();
            boolean live = isLivePlaylist(mediaUrl);
            String[] types = live
                    ? new String[]{"video/*", "application/x-mpegURL"}
                    : new String[]{"video/*"};
            /* 播放器的 intent-filter 大多限定了 http/https 等 scheme：
               只 setType 不带 data 会一条都匹配不到，探测地址也要给上 */
            Uri probeUri = Uri.parse(live
                    ? "http://localhost/probe.m3u8" : "http://localhost/probe.mp4");
            for (String type : types) {
                Intent probe = new Intent(Intent.ACTION_VIEW);
                probe.setDataAndType(probeUri, type);
                List<android.content.pm.ResolveInfo> part =
                        getPackageManager().queryIntentActivities(probe, 0);
                if (part == null) continue;
                for (android.content.pm.ResolveInfo ri : part) {
                    if (ri == null || ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (pkg == null || pkg.equals(getPackageName()) || map.containsKey(pkg)) continue;
                    map.put(pkg, ri);
                }
            }
            List<android.content.pm.ResolveInfo> all =
                    new ArrayList<>(map.values());
            java.util.Collections.sort(all, new java.util.Comparator<android.content.pm.ResolveInfo>() {
                @Override
                public int compare(android.content.pm.ResolveInfo a, android.content.pm.ResolveInfo b) {
                    String la = labelOf(a);
                    String lb = labelOf(b);
                    return la.compareToIgnoreCase(lb);
                }
            });
            for (android.content.pm.ResolveInfo ri : all) {
                final String pkg = ri.activityInfo.packageName;
                boolean canOpen = false;
                try {
                    canOpen = getPackageManager().resolveActivity(
                            externalIntent(pkg), 0) != null;
                } catch (Throwable ignored) {
                }
                if (!canOpen) continue;
                String label = labelOf(ri);
                if (label.isEmpty()) label = pkg;
                Row r = row(R_ACTION, label);
                r.value = "打开 ›";
                r.act = new Runnable() {
                    @Override
                    public void run() {
                        launchExternal(pkg);
                    }
                };
                addRow(r);
            }
        } catch (Throwable ignored) {
        }
        if (panelRows.isEmpty()) {
            addRow(row(R_TITLE, "没有找到其他可用的播放器"));
        }
        addRow(row(R_TITLE, "外部播放器不接收登录 headers 与外挂字幕，"
                + "需要这些能力时请留在本播放器内。"));
    }

    private String labelOf(android.content.pm.ResolveInfo ri) {
        try {
            if (ri == null) return "";
            CharSequence cs = ri.loadLabel(getPackageManager());
            return cs == null ? "" : cs.toString().trim();
        } catch (Throwable e) {
            return "";
        }
    }

    /** 常见可用的外部播放器：装了就列出来，没装的不显示 */
    private static final String[][] V_PLAYERS = {
            {"org.xbmc.kodi", "Kodi"},
            {"com.xgimi.gimiplayer", "极米播放器"},
            {"org.videolan.vlc", "VLC"},
            {"com.mxtech.videoplayer.ad", "MX Player"},
    };

    private boolean appInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * 本地文件必须先换成 content://：Android 7 起直接传 file:// 给外部应用，
     * startActivity 会抛 FileUriExposedException（「打开失败：file:// ... exposed beyond app」）。
     * 走 FileProvider 之后 Kodi / 极米播放器都能正常读到应用目录里的文件。
     */
    private Uri shareableUri(Uri src) {
        if (src == null || !"file".equalsIgnoreCase(src.getScheme())) return src;
        try {
            java.io.File f = new java.io.File(src.getPath() == null ? "" : src.getPath());
            if (!f.exists()) return src;
            return androidx.core.content.FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", f);
        } catch (Throwable e) {
            return src;
        }
    }

    /** 统一的外部播放 Intent：pkg=null 表示交给系统默认 */
    private Intent externalIntent(String pkg) {
        boolean live = isLivePlaylist(mediaUrl);
        Intent it = new Intent(Intent.ACTION_VIEW);
        it.setDataAndType(shareableUri(Uri.parse(mediaUrl)), live ? "application/x-mpegURL" : "video/*");
        if (pkg != null) it.setPackage(pkg);
        it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        /* 有些播放器会读这两个 extra（标题 / 起播位置），读不到也只是忽略 */
        if (mediaTitle != null && !mediaTitle.isEmpty()) it.putExtra("title", mediaTitle);
        try {
            if (player != null && player.position() > 3000) it.putExtra("position", player.position());
        } catch (Throwable ignored) {
        }
        return it;
    }

    /** 外部播放的调试日志（files/extdbg.txt，run-as 可读）：查「点了没反应」用 */
    private void extLog(String s) {
        try {
            java.io.FileWriter fw = new java.io.FileWriter(
                    new java.io.File(getFilesDir(), "extdbg.txt"), true);
            fw.append(new java.text.SimpleDateFormat("MM-dd HH:mm:ss")
                            .format(new java.util.Date()))
                    .append(' ').append(s).append('\n');
            fw.close();
        } catch (Throwable ignored) {
        }
    }

    private void launchExternal(String pkg) {
        if (mediaUrl == null || mediaUrl.isEmpty()) {
            toast("没有可播放的地址");
            return;
        }
        try {
            Intent it = externalIntent(pkg);
            extLog("launch pkg=" + pkg + " data=" + it.getData() + " type=" + it.getType());
            if (it.resolveActivity(getPackageManager()) == null) {
                extLog("no-resolve");
                toast(pkg == null ? "本机没有可用的系统播放器" : "没有找到 " + pkg);
                return;
            }
            /* 先把自己停住：外部播放器一起来，两边同时出声最难受 */
            if (player != null) player.setPlayWhenReady(false);
            startActivity(it);
            extLog("started ok");
            toast(pkg == null ? "已交给系统播放器" : "已用外部播放器打开");
        } catch (Throwable t) {
            extLog("fail " + t.getClass().getSimpleName() + ": " + t.getMessage());
            toast("打开失败：" + t.getMessage());
        }
    }

    /**
     * 「系统播放器」：能解析到明确的默认应用就直接交给它；
     * 多个应用都能接、系统自己也没默认时，不再让 Android 弹白底选择器，
     * 改为打开 Possi 自绘的应用列表（P_EXTERNAL_ALL）。
     */
    private void launchSystemDefault() {
        if (mediaUrl == null || mediaUrl.isEmpty()) {
            toast("没有可播放的地址");
            return;
        }
        try {
            Intent probe = externalIntent(null);
            android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(
                    probe, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null) {
                String name = ri.activityInfo.name == null ? "" : ri.activityInfo.name;
                String pkg = ri.activityInfo.packageName == null ? "" : ri.activityInfo.packageName;
                if (!name.contains("ResolverActivity") && !pkg.equals("android")
                        && !pkg.equals(getPackageName())) {
                    launchExternal(pkg);
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
        openPanel(P_EXTERNAL_ALL, P_EXTERNAL);
    }


    /* ---------------------------- 选集网格 ---------------------------- */

    private void buildEpisodePanel() {
        popoverTitle.setText("选集");
        panelParent = P_NONE;
        popoverHint.setText("上下左右选择 · 确认播放");

        popoverList.removeAllViews();
        if (epNames.isEmpty()) {
            TextView t = new TextView(this);
            t.setText("这个片源没有分集信息，按「下一集」也切不了。");
            t.setTextColor(C_GLASS_INK2);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            t.setPadding(dp(12), dp(12), dp(12), dp(12));
            popoverList.addView(t);
            return;
        }

        epGrid = new LinearLayout(this);
        epGrid.setOrientation(LinearLayout.VERTICAL);
        popoverList.addView(epGrid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout lineRow = null;
        for (int i = 0; i < epNames.size(); i++) {
            if (i % epGridCols == 0) {
                lineRow = new LinearLayout(this);
                lineRow.setOrientation(LinearLayout.HORIZONTAL);
                epGrid.addView(lineRow, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(String.valueOf(i + 1));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setPadding(0, dp(10), 0, dp(10));
            chip.setBackground(cardBg(C_GLASS_FILL, 10));
            chip.setTextColor(C_GLASS_INK);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    epGridFocus = idx;
                    paintEpGrid();
                    switchEpisode(idx);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = dp(3);
            lp.rightMargin = dp(3);
            lp.bottomMargin = dp(5);
            if (lineRow != null) lineRow.addView(chip, lp);
            epChips.add(chip);
        }

        epGridFocus = epIndex >= 0 ? epIndex : 0;
        paintEpGrid();
    }

    private void paintEpGrid() {
        for (int i = 0; i < epChips.size(); i++) {
            TextView c = epChips.get(i);
            boolean focused = i == epGridFocus;
            boolean playing = i == epIndex;
            if (focused) {
                c.setBackground(cardBg(C_GLASS_SEL, 10));
                c.setTextColor(C_GLASS_SEL_INK);
                c.getPaint().setFakeBoldText(true);
            } else if (playing) {
                /* 正在播的那集用黑白灰高亮，整套播放界面不再出现绿色 */
                c.setBackground(cardBg(0x33FFFFFF, 10, 1, 0x66FFFFFF));
                c.setTextColor(0xFFFFFFFF);
                c.getPaint().setFakeBoldText(true);
            } else {
                c.setBackground(cardBg(C_GLASS_FILL, 10));
                c.setTextColor(C_GLASS_INK);
                c.getPaint().setFakeBoldText(false);
            }
        }
        if (epGridFocus >= 0 && epGridFocus < epChips.size()) {
            final TextView c = epChips.get(epGridFocus);
            popoverScroll.post(new Runnable() {
                @Override
                public void run() {
                    int top = c.getTop() - (popoverScroll.getHeight() / 2 - c.getHeight() / 2);
                    popoverScroll.smoothScrollTo(0, Math.max(0, top));
                }
            });
        }
        scheduleSnap();
    }

    private void switchEpisode(int idx) {
        if (idx < 0 || idx >= epNames.size()) return;
        if (idx == epIndex) {
            closePanel();
            return;
        }
        closePanel();
        toast("正在切换到第 " + (idx + 1) + " 集…");
        /* 换集要重新问蜘蛛要播放地址，这件事只有数据层做得了：
           原生界面起播时挂了 epHandler，走它；网页版起播则走一遍页面链路
           （含跨线路回退），再 play2 回到这里。 */
        EpHandler h = epHandler;
        if (h != null) {
            try {
                h.onEp(idx);
                return;
            } catch (Throwable ignored) {
            }
        }
        MainActivity.evalJs("window.__possiPlayEp && window.__possiPlayEp(" + idx + ")");
    }

    private void nextEpisode() {
        if (hasNext()) switchEpisode(epIndex + 1);
        else toast("已经是最后一集了");
    }

    /* ============================ 面板按键 ============================ */

    private boolean handlePanelKey(int keyCode, KeyEvent event) {
        if (panel == P_EPISODE && !epChips.isEmpty()) {
            int total = epChips.size();
            int rows = (total + epGridCols - 1) / epGridCols;
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_LEFT: {
                    int col = epGridFocus % epGridCols;
                    if (col > 0) epGridFocus--;
                    else if (epGridFocus - epGridCols + 1 >= 0) epGridFocus -= (epGridCols - 1);
                    paintEpGrid();
                    return true;
                }
                case KeyEvent.KEYCODE_DPAD_RIGHT: {
                    int col = epGridFocus % epGridCols;
                    if (col < epGridCols - 1 && epGridFocus + 1 < total) epGridFocus++;
                    paintEpGrid();
                    return true;
                }
                case KeyEvent.KEYCODE_DPAD_UP: {
                    if (epGridFocus - epGridCols >= 0) epGridFocus -= epGridCols;
                    paintEpGrid();
                    return true;
                }
                case KeyEvent.KEYCODE_DPAD_DOWN: {
                    int next = epGridFocus + epGridCols;
                    if (next < total) epGridFocus = next;
                    else {
                        int lastRowStart = (rows - 1) * epGridCols;
                        if (epGridFocus < lastRowStart && lastRowStart < total) epGridFocus = total - 1;
                    }
                    paintEpGrid();
                    return true;
                }
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    switchEpisode(epGridFocus);
                    return true;
                case KeyEvent.KEYCODE_BACK:
                    closePanel();
                    return true;
                default:
                    return true;
            }
        }

        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
                movePanelFocus(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                movePanelFocus(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                stepPanelRow(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                stepPanelRow(1);
                return true;
            case KeyEvent.KEYCODE_BACK:
                backPanel();
                return true;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_INFO:
            case KeyEvent.KEYCODE_SETTINGS:
                closePanel();
                return true;
            default:
                return true;
        }
    }

    private void movePanelFocus(int dir) {
        int i = panelFocus + dir;
        while (i >= 0 && i < panelRows.size() && panelRows.get(i).type == R_TITLE) i += dir;
        if (i < 0 || i >= panelRows.size()) return;
        panelFocus = i;
        paintPanel();
    }

    private void stepPanelRow(int dir) {
        if (panelFocus < 0 || panelFocus >= panelRows.size()) return;
        Row r = panelRows.get(panelFocus);
        if (r.type == R_TITLE) return;
        panelDir = dir < 0 ? -1 : 1;
        if (r.act != null) r.act.run();
    }

    /* ============================ 按钮动作 ============================ */

    private void activateCtrl(int id) {
        switch (id) {
            case C_EPISODE:
                openPanel(P_EPISODE);
                break;
            case C_KERNEL:
                /* 只开二级菜单，不动解码 —— 真正切换在菜单里选中另一颗时才做 */
                openPanel(P_KERNEL, P_NONE);
                break;
            case C_MORE:
                openPanel(P_MORE);
                break;
            case C_VOLUME:
                muted = !muted;
                if (player != null) player.setVolume(muted ? 0f : 1f);
                paintControls();
                scheduleHide();
                break;
            case C_DESC:
                showInfoBlock(true);
                scheduleHide();
                break;
            case C_STEP:
                openPanel(P_STEP);
                break;
            case C_PLAY:
                togglePlay();
                break;
            case C_SPEED:
                openPanel(P_SPEED);
                break;
            case C_NEXT:
                nextEpisode();
                break;
            case C_DANMAKU:
                openPanel(P_DANMAKU);
                break;
            case C_SUB:
                refreshTrackLists();
                openPanel(P_SUB);
                break;
            case C_AUDIO:
                refreshTrackLists();
                openPanel(P_AUDIO);
                break;
            case C_SKIP:
                openPanel(P_SKIP);
                break;
            case C_SET:
                refreshTrackLists();
                openPanel(P_SET);
                break;
            default:
                break;
        }
    }

    /* ============================ 遥控 ============================ */

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        android.util.Log.d("PossiPlay", "onKeyDown code=" + keyCode + " panel=" + panel);
        if (liveMode) return false;   // 直播的键全部在 dispatchKeyEvent 里处理完
        if (panel != P_NONE) return handlePanelKey(keyCode, event);

        if (!overlayVisible) {
            switch (keyCode) {
                /* 浮层收起时 OK 直接暂停/播放 —— 这是电视上最顺手的动作。
                   以前 OK 只会把浮层唤出来，用户想暂停得「OK → 再 OK」，中间还容易点错，
                   体感就是「暂停不了」。唤出控件改由上下键负责（下面那一段）。 */
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_SPACE:
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_MEDIA_PLAY:
                case KeyEvent.KEYCODE_MEDIA_PAUSE:
                case KeyEvent.KEYCODE_HEADSETHOOK:
                    togglePlay();
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_MEDIA_REWIND:
                    seekBy(-STEP_VALS[stepIdx]);
                    /* 只飘时间胶囊，不把整条底栏唤出来：
                       按住连跳时底栏一直在闪，反而看不清跳到哪了 */
                    showSeekOsd(-1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                    seekBy(STEP_VALS[stepIdx]);
                    showSeekOsd(1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    openOverlay(true);
                    return true;
                case KeyEvent.KEYCODE_MENU:
                case KeyEvent.KEYCODE_INFO:
                case KeyEvent.KEYCODE_SETTINGS:
                    openOverlay(false);
                    openPanel(P_SET);
                    return true;
                case KeyEvent.KEYCODE_BACK:
                    finish();
                    return true;
                default:
                    return super.onKeyDown(keyCode, event);
            }
        }

        /* 浮层展开 */
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (focusRow == 0) {
                    seekBy(-STEP_VALS[stepIdx]);
                } else {
                    int i = ctrlIndexOf(ctrlFocus);
                    if (i > 0) ctrlFocus = ctrlIds.get(i - 1);
                    showInfoBlock(false);
                    paintControls();
                }
                scheduleHide();
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (focusRow == 0) {
                    seekBy(STEP_VALS[stepIdx]);
                } else {
                    int i = ctrlIndexOf(ctrlFocus);
                    if (i >= 0 && i < ctrlIds.size() - 1) ctrlFocus = ctrlIds.get(i + 1);
                    showInfoBlock(false);
                    paintControls();
                }
                scheduleHide();
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                focusRow = 0;
                showInfoBlock(false);
                paintControls();
                scheduleHide();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                focusRow = 1;
                showInfoBlock(false);
                paintControls();
                scheduleHide();
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_SPACE:
                showInfoBlock(false);
                if (focusRow == 0) togglePlay();
                else activateCtrl(ctrlFocus);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                togglePlay();
                return true;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_INFO:
            case KeyEvent.KEYCODE_SETTINGS:
                openPanel(P_SET);
                return true;
            case KeyEvent.KEYCODE_BACK:
                setOverlay(false);
                return true;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    /**
     * PlayerView 自己挂着点击监听，会把 OK / 确认键当成一次点击吃掉。
     * 在视图树之前把播放类按键截下来，直接交给我们的状态机。
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        /* 直播：全部按键在这里拦（K1），只认 ACTION_DOWN；ACTION_UP 只做「已消费」不落逻辑 */
        if (liveMode) return liveKeyDispatch(event);
        if (event.getAction() != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event);
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_SPACE:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
                return onKeyDown(event.getKeyCode(), event);
            default:
                return super.dispatchKeyEvent(event);
        }
    }

    /* ============================ 播放控制 ============================ */

    private void togglePlay() {
        if (player == null) return;
        /* 判断用 playWhenReady，不能用 isPlaying()：
           isPlaying() 在「缓冲中 / 刚起播」时也是 false，用它会把暂停误判成「该播放了」，
           按下去看着就是没反应 —— 这就是用户说的「不能暂停」。
           真正的开关是 playWhenReady：它才是用户按出来的那个意图。 */
        boolean wantPlay = !player.playWhenReady();
        if (wantPlay) {
            if (player.state() == PossiPlayer.S_ENDED) player.seekTo(0);
            player.play();
        } else {
            /* 暂停 = 用户想「看一下」：浮层（底栏+进度条）必须跟着弹出来。
               要在 pause() 之前唤浮层 —— onIsPlayingChanged 是同步回调，
               等它跑的时候 overlayVisible 已经是 true，简介才挂得上去；
               要是先暂停，回调里看到的还是浮层收起状态，简介就丢了。
               焦点留在进度条行：用户接着按 OK 是「继续播放」，
               落在按钮行的话 OK 会变成打开选集面板，语义就反了 */
            if (!overlayVisible) openOverlay(false);
            focusRow = 0;
            player.pause();
        }
        /* 简介的展开 / 收起统一由 onIsPlayingChanged 驱动，这里不再手动碰 */
        if (danmakuView != null) danmakuView.setPlaying(wantPlay);
        syncGlyph();
        paintControls();
        /* 暂停时简介就地展开 —— 用户停下就是为了「看看这是在放什么」，
           自动收起计时必须取消，否则 4.5 秒后浮层带着简介一起消失，根本读不完。
           恢复播放才重新挂上自动收起。 */
        if (wantPlay) {
            if (overlayVisible) scheduleHide();
        } else {
            handler.removeCallbacks(hideOverlay);
        }
        updateProgress();
    }

    private void seekBy(long deltaMs) {
        if (player == null) return;
        long dur = player.duration();
        /* 基准优先用「还没落地的目标」：见 pendingSeekMs 的注释。
           这样按住右键连发 N 次，是一档一档真正往前叠，而不是每次都在旧位置重算。 */
        long base = pendingSeekMs > 0 ? pendingSeekMs : Math.max(0L, player.position());
        long target = base + deltaMs;
        if (target < 0) target = 0;
        if (dur > 0 && target > dur) target = dur;
        player.seekTo(target);
        pendingSeekMs = target;
        pendingSeekAt = android.os.SystemClock.uptimeMillis();
        if (danmakuView != null) danmakuView.setPosition(target);
        updateProgress();
    }

    /** 是否已停在片尾：自然播完（ENDED）或暂停在 位置==时长，两种都算 */
    private boolean atEnd(PossiPlayer p) {
        if (p == null) return false;
        if (p.state() == PossiPlayer.S_ENDED) return true;
        long dur = p.duration();
        return dur > 0 && p.position() >= dur - 250L;
    }

    private void syncGlyph() {
        if (playGlyph == null || player == null) return;
        if (liveMode) { playGlyph.setAlpha(0f); return; }
        int state = player.state();
        boolean ready = state == PossiPlayer.S_READY || state == PossiPlayer.S_ENDED;
        boolean playing = player.isPlaying();
        /* 浮层里的白色主键已经承担播放/暂停语义；旧版播放器中央没有第二颗图标，
           浮层弹出时把中央字形收掉，避免「一个暂停态两处按钮」 */
        boolean show = ready && !playing && !overlayVisible
                && (errorCard == null || errorCard.getVisibility() != View.VISIBLE);
        /* 停在片尾（STATE_ENDED，或暂停在 位置==时长）时 isPlaying 是 false，
           照画就是两根暂停条；但此刻按 OK 是「重播」，显示三角才对语义 */
        playGlyph.setPlaying(playing || atEnd(player));
        playGlyph.setAlpha(show ? 1f : 0f);
    }

    private void updateProgress() {
        if (player == null) return;
        long pos = Math.max(0L, player.position());
        /* 结算「意图位置」：position 追到目标附近就说明 seek 落地了，清掉；
           迟迟追不上（源不支持跳转 / 跳转失败）也按超时清掉，免得之后快退还拿旧目标当基准。 */
        if (pendingSeekMs >= 0) {
            long idle = android.os.SystemClock.uptimeMillis() - pendingSeekAt;
            if (Math.abs(pos - pendingSeekMs) <= 2000L || idle > 8000L) pendingSeekMs = -1;
        }
        long dur = player.duration();
        boolean live = dur <= 0;

        if (live) {
            progress.setLive(true);
            progress.setVisibility(View.GONE);
            timeNow.setVisibility(View.GONE);
            timeTotal.setVisibility(View.GONE);
            /* 整行一起收：只把三个子控件 GONE 掉，行高虽然归零，
               上面那 14dp 间距还在，底栏会多出一条没来由的空隙 */
            if (seekRow != null) seekRow.setVisibility(View.GONE);
            if (timeRow != null) timeRow.setVisibility(View.GONE);
        } else {
            progress.setLive(false);
            progress.setVisibility(View.VISIBLE);
            timeNow.setVisibility(View.VISIBLE);
            timeTotal.setVisibility(View.VISIBLE);
            if (seekRow != null) seekRow.setVisibility(View.VISIBLE);
            if (timeRow != null) timeRow.setVisibility(View.VISIBLE);
            /* 先喂缓冲再喂已播：SeekLine 内部会把缓冲比例夹到不小于已播 */
            progress.setBuffered(dur > 0 ? (float) player.bufferedPosition() / (float) dur : 0f);
            progress.setRatio(dur > 0 ? (float) pos / (float) dur : 0f);
            timeNow.setText(time(pos));
            timeTotal.setText(time(dur));
        }
        /* 中央字形的形状和透明度都在 syncGlyph 里定，这里不要再单独碰形状：
           以前只改形状不改 alpha，暂停残留的中央三角会在恢复播放后一直挂着 */
        syncGlyph();
        /* 画质要等 Media3 解析出 Format 才有，只靠 refreshFormat 会一直停在「硬解」 */
        refreshTopBar();
    }

    private String time(long ms) {
        if (ms <= 0) return "00:00";
        long total = ms / 1000L;
        long h = total / 3600L;
        long m = (total % 3600L) / 60L;
        long s = total % 60L;
        if (h > 0) return String.format("%d:%02d:%02d", h, m, s);
        return String.format("%02d:%02d", m, s);
    }

    private String clock(long ms) {
        if (ms <= 0) return "00:00:00";
        long total = ms / 1000L;
        return String.format("%02d:%02d:%02d", total / 3600L, (total % 3600L) / 60L, total % 60L);
    }

    private void syncDanmaku() {
        if (player == null || liveMode) return;
        long pos = Math.max(0L, player.position());
        long dur = player.duration();

        if (danmakuView != null) {
            danmakuView.setPosition(pos);
            danmakuView.setPlaying(player.isPlaying());
        }

        if (headMs > 0 && !headSkipped && dur > headMs * 2 && pos < headMs) {
            headSkipped = true;
            player.seekTo(headMs);
            if (danmakuView != null) danmakuView.setPosition(headMs);
            return;
        }
        if (headMs <= 0) headSkipped = true;

        if (tailMs > 0 && !tailSkipped && dur > tailMs * 2 && dur - pos < tailMs && pos > 0) {
            tailSkipped = true;
            if (skipAuto) {
                player.seekTo(dur);
            } else if (overlayVisible && panel == P_NONE) {
                toast("还剩不到 " + (tailMs / 1000) + " 秒，按「跳过」直接结束");
            }
        }
        if (tailMs <= 0) tailSkipped = true;
    }

    /* ============================ 起播 ============================ */

    /** 接管详情小窗交过来的 ExoPlayer：画面/声音直接接着播，不重新解析地址也不重新缓冲 */
    private boolean adoptHandoffPlayer() {
        androidx.media3.common.Player p = MainActivity.takeFullHandoff();
        if (p == null || !(p instanceof androidx.media3.exoplayer.ExoPlayer)) return false;
        if (ijkSurface != null) ijkSurface.setVisibility(View.GONE);
        if (playerView != null) playerView.setVisibility(View.VISIBLE);
        ExoPlayerCore core = new ExoPlayerCore(this, playerView, qualityIdx, bufferSec, decodeIdx);
        core.setListener(coreListener);
        core.adopt((androidx.media3.exoplayer.ExoPlayer) p);
        player = core;
        kernelIdx = PossiPlayer.KERNEL_EXO;
        resumeMs = 0;
        commonStartTail();
        try {
            p.setPlayWhenReady(true);
            p.play();
        } catch (Throwable ignored) {
        }
        coreListener.onStateChanged(core.state());
        updateProgress();
        return true;
    }

    private void startPlayback(String url, String headers) {
        /* 自动(0) / 硬解(1) 都走 MediaCodec；只有软解(2) 才让 IJK 走 FFmpeg。
           以前这里写的是 decodeIdx == 0：一旦用户手动选了「硬解」，IJK 反而被当成
           软解起播，4K 直接卡成幻灯片 —— 这是 IJK 明显比影视仓卡的根因之一。 */
        startPlayback(url, headers, decodeIdx != 2);
    }

    private void startPlayback(String url, String headers, boolean hardware) {
        /* 换片 / 换线路后旧的「意图位置」必须作废，否则第一次快进会从上一部片的位置起步 */
        pendingSeekMs = -1;
        pendingSeekAt = 0;
        debugKernelLog(url);
        if (kernelIdx == PossiPlayer.KERNEL_IJK && IjkPlayerCore.available()) {
            startIjk(url, headers, hardware);
        } else {
            startExo(url, headers, hardware);
        }
    }

    /** 调试：把内核决策写到 files/ijkdbg.txt（run-as 可读），定位内核切换问题用 */
    private void debugKernelLog(String url) {
        try {
            java.io.FileWriter fw = new java.io.FileWriter(
                    new java.io.File(getFilesDir(), "ijkdbg.txt"), true);
            fw.append(java.text.SimpleDateFormat.getDateTimeInstance()
                    .format(new java.util.Date()))
              .append(" kernel=").append(String.valueOf(kernelIdx))
              .append(" ijkAvail=").append(String.valueOf(IjkPlayerCore.available()))
              .append(" extra=").append(getIntent() == null ? "null"
                      : String.valueOf(getIntent().getStringExtra(EXTRA_EXTRA)))
              .append(" url=").append(url == null ? "null" : url.substring(0, Math.min(60, url.length())))
              .append('\n');
            fw.close();
        } catch (Throwable ignored) {
        }
    }

    private void startExo(String url, String headers, boolean hardware) {
        if (ijkSurface != null) ijkSurface.setVisibility(View.GONE);
        if (playerView != null) playerView.setVisibility(View.VISIBLE);
        ExoPlayerCore core = new ExoPlayerCore(this, playerView, qualityIdx, bufferSec, decodeIdx);
        core.setListener(coreListener);
        core.prepare(url, parseHeaders(headers), resumeMs, true, extSubs, extSubNames);
        player = core;
        resumeMs = 0;
        commonStartTail();
    }

    private void startIjk(String url, String headers, boolean hardware) {
        /* SurfaceView 的 surface 位于 View 层之下，playerView 的不透明黑底会把它盖住，
           所以 IJK 起播时把 playerView 收起来，让 IJK 的 SurfaceView 露出来 */
        if (ijkSurface != null) ijkSurface.setVisibility(View.VISIBLE);
        if (playerView != null) playerView.setVisibility(View.INVISIBLE);
        IjkPlayerCore core = new IjkPlayerCore(this, ijkSurface, hardware);
        core.setListener(coreListener);
        if (extSubs != null && !extSubs.isEmpty()) {
            toast("IJK 内核暂不支持外挂字幕，已忽略");
        }
        core.prepare(url, parseHeaders(headers), resumeMs, true, null, null);
        player = core;
        resumeMs = 0;
        commonStartTail();
    }

    /** 两条内核共用的一条起播尾巴：速度 / 静音 / 弹幕 / 信息刷新 */
    private void commonStartTail() {
        if (speedIdx >= 0 && speedIdx < SPEED_VALS.length) {
            player.setSpeed(SPEED_VALS[speedIdx] / 1000f);
        }
        player.setVolume(muted ? 0f : 1f);
        headSkipped = false;
        tailSkipped = false;
        applyScale();
        refreshFormat();
        refreshTrackLists();
        if (!liveMode && danmakuView != null && dmOn == 0) loadDanmaku();
    }

    /** 内核回调统一入口（EXO / IJK 的监听都汇到这里） */
    private final PossiPlayer.Listener coreListener = new PossiPlayer.Listener() {
        @Override
        public void onStateChanged(int state) {
            updateProgress();
            if (loadingCard != null && !liveMode) {
                loadingCard.setVisibility(
                        state == PossiPlayer.S_BUFFERING ? View.VISIBLE : View.GONE);
            }
            if (state == PossiPlayer.S_READY && errorCard != null) {
                if (!liveMode) errorCard.setVisibility(View.GONE);
            }
            if (liveMode) {
                liveOnStateChanged(state);
            } else {
                if (state == PossiPlayer.S_READY) scheduleHide();
            }
            syncGlyph();
            paintControls();
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            updateProgress();
            syncGlyph();
            paintControls();
            if (isPlaying) {
                showInfoBlock(false);
                scheduleHide();
                return;
            }
            /* 暂停 = 用户想「看一下这是在放什么」：简介就地展开。
               收口到播放器状态，覆盖一切暂停来源（OK 键 / 焦点丢失 / 音频抢占）。
               缓冲中（playWhenReady=true 但还在 BUFFERING）不算暂停，不弹简介；
               浮层收起时也不弹 —— 收起态的暂停只有中央一颗字形。 */
            int pst = player != null ? player.state() : PossiPlayer.S_IDLE;
            boolean userPaused = (pst == PossiPlayer.S_READY
                    && !(player != null && player.playWhenReady()))
                    || pst == PossiPlayer.S_ENDED;
            if (player != null && overlayVisible && !liveMode && userPaused) {
                showInfoBlock(true);
                handler.removeCallbacks(hideOverlay);
            }
        }

        @Override
        public void onVideoSizeChanged(int w, int h) {
            videoW = w;
            videoH = h;
            refreshFormat();
        }

        @Override
        public void onTracksChanged() {
            refreshFormat();
            if (panel == P_SUB || panel == P_SUB_LIST || panel == P_AUDIO) buildPanel(panel);
        }

        @Override
        public void onError(String codeName, String message, boolean decodeError) {
            handleCoreError(codeName, message, decodeError);
        }
    };

    /**
     * 内核报错的处理链（点播）：
     *   1) EXO 解不动（4K 超能力表这类）→ 自动切 IJK（FFmpeg 软解兜底）重试一次；
     *   2) IJK 不可用才走老链路：降软解重试一次；
     *   3) 都不行才弹错误卡。
     */
    private void handleCoreError(String codeName, String message, boolean decodeError) {
        if (liveMode) {
            liveOnError();
            return;
        }
        if (decodeError && player != null && player.kernel() == PossiPlayer.KERNEL_EXO
                && !ijkFallbackTried && IjkPlayerCore.available()) {
            ijkFallbackTried = true;
            kernelIdx = PossiPlayer.KERNEL_IJK;
            savePlayerPrefs();
            toast("硬解不支持这个片源，已自动切 IJK（FFmpeg）内核");
            long pos = player.position();
            boolean wasPlaying = player.isPlaying() || player.playWhenReady();
            releaseCore();
            startPlayback(mediaUrl, mediaHeaders, decodeIdx != 2);
            if (player != null) {
                if (pos > 0) player.seekTo(pos);
                player.setPlayWhenReady(wasPlaying);
            }
            return;
        }
        if (decodeError && player != null && player.kernel() == PossiPlayer.KERNEL_EXO
                && decodeIdx != 2 && !softFallbackTried) {
            softFallbackTried = true;
            decodeIdx = 2;
            savePlayerPrefs();
            toast("硬解不支持这个片源，已自动切软解");
            handler.post(new Runnable() {
                @Override
                public void run() {
                    restartWithDecoder();
                }
            });
            return;
        }
        /* IJK 硬解失败（芯片解不了 / 花屏 / 报错）：自动落 FFmpeg 软解重试一次，
           不要直接把错误卡甩给用户 —— 以前这里少了一层兜底，IJK 报错就等于播放结束。 */
        if (player != null && player.kernel() == PossiPlayer.KERNEL_IJK
                && decodeIdx != 2 && !ijkSoftTried) {
            ijkSoftTried = true;
            final long pos = player.position();
            final boolean wasPlaying = player.isPlaying() || player.playWhenReady();
            decodeIdx = 2;
            toast("IJK 硬解失败，已自动切 FFmpeg 软解重试");
            handler.post(new Runnable() {
                @Override
                public void run() {
                    releaseCore();
                    startPlayback(mediaUrl, mediaHeaders, false);
                    if (player != null) {
                        if (pos > 0) player.seekTo(pos);
                        player.setPlayWhenReady(wasPlaying);
                    }
                }
            });
            return;
        }
        showError(codeName, message);
    }

    /** 释放当前内核（EXO 要先从 PlayerView 摘下来再 release） */
    private void releaseCore() {
        if (player == null) return;
        try {
            playerView.setPlayer(null);
        } catch (Throwable ignored) {
        }
        try {
            player.release();
        } catch (Throwable ignored) {
        }
        player = null;
    }

    /** 把当前地址丢给系统里注册的第三方播放器（本机装了 MX Player / 影视仓类才有用） */
    /** 老的单入口：保留给按键/快捷路径用，实现已经统一到 launchExternal */
    private void openSystemPlayer() {
        launchExternal(null);
    }

    private static boolean isLivePlaylist(String url) {
        String u = url == null ? "" : url.toLowerCase();
        return u.contains(".m3u8") || u.contains("/m3u8") || u.contains(".mpd");
    }

    private Map<String, String> parseHeaders(String raw) {
        Map<String, String> props = new HashMap<>();
        props.put("User-Agent", Net.UA_DEFAULT);
        if (raw == null || raw.trim().isEmpty()) return props;
        String[] lines = raw.split("\\r?\\n");
        for (String line : lines) {
            int idx = line.indexOf(':');
            if (idx <= 0) continue;
            String key = line.substring(0, idx).trim();
            String value = line.substring(idx + 1).trim();
            if (key.isEmpty() || value.isEmpty()) continue;
            if ("user-agent".equalsIgnoreCase(key)) props.put("User-Agent", value);
            else props.put(key, value);
        }
        return props;
    }

    private void refreshFormat() {
        if (formatView == null) return;
        if (player == null) {
            formatView.setText("");
            return;
        }
        PossiPlayer.MediaInfo mi = player.info();
        StringBuilder sb = new StringBuilder();
        if (mi != null && mi.hasVideo()) {
            if (mi.w > 0 && mi.h > 0) sb.append("分辨率 ").append(mi.w).append(" × ").append(mi.h);
            if (!mi.videoCodec.isEmpty()) {
                if (sb.length() > 0) sb.append("    ");
                sb.append("编码 ").append(mi.videoCodec.toUpperCase());
            }
            if (mi.fps > 0) {
                if (sb.length() > 0) sb.append("    ");
                sb.append("帧率 ").append(String.format("%.3f", mi.fps)).append(" fps");
            }
        }
        if (mi != null && !mi.audioCodec.isEmpty()) {
            if (sb.length() > 0) sb.append("\n");
            sb.append("音频 ").append(mi.audioCodec.toUpperCase());
            if (mi.channels > 0) sb.append(" · ").append(mi.channels).append("ch");
            if (mi.sampleRate > 0) sb.append(" · ").append(mi.sampleRate).append("Hz");
        }
        sb.append("\n解码 ").append(decodeLabel());
        sb.append("    画面 ").append(V_SCALE[scaleIdx]);
        formatView.setText(sb.toString());
        refreshTopBar();
    }

    /** 顶栏 / 信息卡里的解码描述：EXO 显示解码模式，IJK 显示内核名 + mediacodec 状态 */
    private String decodeLabel() {
        if (kernelIdx == PossiPlayer.KERNEL_IJK) {
            return "IJK·" + (decodeIdx == 2 ? "FFmpeg" : "MC");
        }
        return V_DECODE[decodeIdx];
    }

    private void showError(String codeName, String message) {
        if (errorCard == null) return;
        if (loadingCard != null) loadingCard.setVisibility(View.GONE);
        String msg = codeName == null ? "UNKNOWN" : codeName;
        if (message != null && !message.isEmpty()) {
            msg += "\n" + message;
        }
        msg += "\n\n正在为你自动聚搜其他可用片源…";
        errorView.setText(msg);
        errorCard.setVisibility(View.VISIBLE);
        if (playGlyph != null) playGlyph.setAlpha(0f);
        openOverlay(false);
        /* 播放彻底失败（EXO→IJK→软解都试过）：通知页面按片名并发聚搜其他站点，
           找到可用线路会直接 play2 回来（singleTop，本页无缝换源）。 */
        if (!liveMode && !autoSwitchDispatched) {
            autoSwitchDispatched = true;
            final String t = mediaTitle;
            final String ep = mediaEpName;
            final String site = siteName;
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        MainActivity.notifyPlayError(t, ep, site);
                    } catch (Throwable ignored) {
                    }
                    if (!finishing) {
                        try {
                            finish();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }, 1200L);
        }
    }

    /* ============================ 画面 / 解码 ============================ */

    private void applyScale() {
        if (playerView == null) return;
        androidx.media3.ui.AspectRatioFrameLayout frame =
                playerView.findViewById(androidx.media3.ui.R.id.exo_content_frame);
        if (frame == null) return;
        boolean ijk = player != null && player.kernel() == PossiPlayer.KERNEL_IJK;
        /* EXO：PlayerView 会自己把视频宽高比喂给 content frame，这里保持 0 即可；
           IJK：没人喂，得手动给 —— 包含模式尤其需要，否则 4K 会被拉满屏 */
        float videoAspect = ijk && videoW > 0 && videoH > 0 ? (float) videoW / (float) videoH : 0f;
        switch (scaleIdx) {
            case 1:  /* 拉伸：铺满，不保持比例 */
                frame.setAspectRatio(0f);
                frame.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL);
                break;
            case 2:  /* 覆盖：铺满并裁掉多余 */
                frame.setAspectRatio(videoAspect);
                frame.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
                break;
            default: /* 包含：按片源比例完整显示 */
                frame.setAspectRatio(videoAspect);
                frame.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT);
                break;
        }
        playerView.requestLayout();
    }

    private void restartWithDecoder() {
        if (player == null || mediaUrl.isEmpty()) return;
        long pos = player.position();
        boolean wasPlaying = player.isPlaying() || player.playWhenReady();
        releaseCore();
        startPlayback(mediaUrl, mediaHeaders, decodeIdx != 2);
        if (player != null) {
            player.seekTo(pos);
            player.setPlayWhenReady(wasPlaying);
        }
    }

    /* ============================ 音轨 / 字幕轨 ============================ */

    private void refreshTrackLists() {
        audioGroups.clear();
        textGroups.clear();
        audioLabels.clear();
        textLabels.clear();
        if (player == null || !player.supportsTracks()) return;
        androidx.media3.common.Tracks tracks = player.currentTracks();
        for (androidx.media3.common.Tracks.Group g : tracks.getGroups()) {
            int type = g.getType();
            if (type != C.TRACK_TYPE_AUDIO && type != C.TRACK_TYPE_TEXT) continue;
            if (!g.isSupported()) continue;
            if (type == C.TRACK_TYPE_AUDIO) {
                audioGroups.add(g);
                audioLabels.add(trackLabel(g, "音轨 " + (audioLabels.size() + 1), true));
            } else {
                textGroups.add(g);
                textLabels.add(trackLabel(g, "字幕 " + (textLabels.size() + 1), false));
            }
        }
        if (audioIdx >= Math.max(1, audioLabels.size())) audioIdx = 0;
        if (subIdx > textLabels.size()) subIdx = 0;
    }

    private String trackLabel(androidx.media3.common.Tracks.Group g, String fallback, boolean audio) {
        try {
            Format f = g.getTrackFormat(0);
            StringBuilder sb = new StringBuilder();
            String label = f.label;
            if (label != null && !label.trim().isEmpty()) sb.append(label.trim());
            if (f.language != null && !f.language.trim().isEmpty()
                    && !"und".equalsIgnoreCase(f.language.trim())) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(f.language.toUpperCase());
            }
            if (audio) {
                String ac = f.sampleMimeType == null ? "" : f.sampleMimeType;
                if (ac.indexOf('/') > 0) ac = ac.substring(ac.indexOf('/') + 1);
                if (!ac.isEmpty()) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(ac.toUpperCase());
                }
                if (f.channelCount > 0) sb.append(" · ").append(f.channelCount).append("ch");
            }
            return sb.length() > 0 ? sb.toString() : fallback;
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    private void applyAudioTrack(int idx) {
        if (player == null || !player.supportsTracks()) return;
        androidx.media3.common.TrackSelectionParameters.Builder b =
                player.trackSelectionParameters().buildUpon();
        b.clearOverridesOfType(C.TRACK_TYPE_AUDIO);
        if (idx > 0 && idx <= audioGroups.size()) {
            b.setOverrideForType(new androidx.media3.common.TrackSelectionOverride(
                    audioGroups.get(idx - 1).getMediaTrackGroup(), 0));
        }
        player.setTrackSelectionParameters(b.build());
    }

    /** 外挂字幕刚挂上时轨道表还没刷新，不能按 index 指定 —— 只把「文字轨」打开，交给默认标记 */
    private void enableSubtitleAuto() {
        if (player == null || !player.supportsTracks()) return;
        androidx.media3.common.TrackSelectionParameters.Builder b =
                player.trackSelectionParameters().buildUpon();
        b.clearOverridesOfType(C.TRACK_TYPE_TEXT);
        b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false);
        player.setTrackSelectionParameters(b.build());
    }

    private void applySubtitle(int idx) {
        if (player == null || !player.supportsTracks()) return;
        androidx.media3.common.TrackSelectionParameters.Builder b =
                player.trackSelectionParameters().buildUpon();
        b.clearOverridesOfType(C.TRACK_TYPE_TEXT);
        if (idx <= 0 || idx > textGroups.size()) {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
        } else {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false);
            b.setOverrideForType(new androidx.media3.common.TrackSelectionOverride(
                    textGroups.get(idx - 1).getMediaTrackGroup(), 0));
        }
        player.setTrackSelectionParameters(b.build());
    }

    /* ---------------- 外挂字幕 ---------------- */

    private void detachExternalSubs() {
        if (extSubs.isEmpty()) return;
        extSubs.clear();
        extSubNames.clear();
        reloadMediaItemKeepingPosition();
    }

    /** 外挂字幕换 / 加之后要重建 MediaItem，位置和播放状态带过去 */
    private void reloadMediaItemKeepingPosition() {
        if (player == null || mediaUrl.isEmpty()) return;
        long pos = player.position();
        boolean wasPlaying = player.isPlaying() || player.playWhenReady();
        player.reload(mediaUrl, pos, wasPlaying);
        player.setPlayWhenReady(wasPlaying);
    }

    private void applyExternalSub(int idx) {
        if (idx < 0 || idx >= extSubs.size()) return;
        subIdx = 100 + idx;
        reloadMediaItemKeepingPosition();
        enableSubtitleAuto();
        toast("已加载外挂字幕：" + extSubNames.get(idx));
    }

    private void attachExternalSub(File f, String mime) {
        if (f == null || !f.exists()) return;
        String name = f.getName();
        extSubs.add(f);
        extSubNames.add(name);
        subIdx = 100 + extSubs.size() - 1;
        reloadMediaItemKeepingPosition();
        enableSubtitleAuto();
        toast("已加载字幕：" + name);
    }

    /** 片名 → 搜索关键词：去掉扩展名、分辨率、压制组这些噪音 */
    private String guessQuery() {
        String s = mediaTitle == null ? "" : mediaTitle;
        s = s.replaceAll("(?i)\\.(mp4|mkv|ts|avi|mov|flv|webm|m4v)$", "");
        s = s.replaceAll("(?i)\\b(2160p|1080p|720p|480p|4k|web-?dl|bluray|hdtv|h\\.?265|h\\.?264|x265|x264|hevc|avc|aac|dts|ddp?\\d?\\.?\\d?)\\b", " ");
        s = s.replaceAll("[\\[\\]【】()（）]", " ");
        s = s.replaceAll("\\s+", " ").trim();
        if (s.length() > 40) s = s.substring(0, 40).trim();
        return s;
    }

    /* ---------------- 本地字幕文件 ---------------- */

    private static final int REQ_SUB_FILE = 2001;

    private void pickSubtitleFile() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_SUB_FILE);
        } catch (Throwable t) {
            toast("这台设备没有文件选择器，可以改用「在线字幕」");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_SUB_FILE) return;
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        java.io.InputStream in = null;
        java.io.FileOutputStream fo = null;
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) throw new Exception("打不开这个文件");
            File dir = new File(getCacheDir(), "sub");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "local_" + System.currentTimeMillis() + guessExt(uri));
            fo = new java.io.FileOutputStream(f);
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) fo.write(buf, 0, r);
            fo.close();
            fo = null;
            in.close();
            in = null;
            attachExternalSub(f, SubSearch.mimeOf(f.getName()));
            closePanel();
        } catch (Throwable t) {
            toast("读取字幕文件失败：" + (t.getMessage() == null ? "未知错误" : t.getMessage()));
        } finally {
            try { if (fo != null) fo.close(); } catch (Throwable ignored) {}
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
        }
    }

    private String guessExt(Uri uri) {
        String n = uri.getLastPathSegment();
        if (n != null) {
            String l = n.toLowerCase();
            if (l.endsWith(".ass")) return ".ass";
            if (l.endsWith(".ssa")) return ".ssa";
            if (l.endsWith(".vtt")) return ".vtt";
        }
        return ".srt";
    }

    /* ---------------- 字幕接口凭据 ---------------- */

    private void editSubCredential() {
        final boolean assrt = SubSearch.P_ASSRT.equals(subProvider);
        PossiInputDialog.show(this,
                assrt ? "assrt 射手 · Token" : "OpenSubtitles · API Key",
                assrt
                        ? "在 assrt.net 注册后，用户面板里能看到 API 密钥（免费额度 20 次/分钟）"
                        : "在 opensubtitles.com 注册后，API 页面里可以生成 Key",
                assrt ? subToken : subKey,
                assrt ? "assrt Token（32 位）" : "OpenSubtitles API Key",
                new PossiInputDialog.Callback() {
                    @Override
                    public void onResult(String text) {
                        if (text == null) return;
                        String v = text.trim();
                        if (assrt) subToken = v;
                        else subKey = v;
                        savePlayerPrefs();
                        subStatus = v.isEmpty() ? "" : "凭据已保存，点「开始搜索」试试";
                        buildPanel(P_SUB_SEARCH);
                    }
                });
    }

    private void runSubSearch() {
        if (subQuery.isEmpty()) subQuery = guessQuery();
        subSearching = true;
        subStatus = "正在搜索「" + subQuery + "」…";
        subResults = new ArrayList<>();
        buildPanel(P_SUB_SEARCH);
        final String key = SubSearch.P_ASSRT.equals(subProvider) ? subToken : subKey;
        SubSearch.search(subProvider, key, subQuery, new SubSearch.ListCb() {
            @Override
            public void onList(final List<SubSearch.Item> items, final String error) {
                /* SubSearch 的回调在 possi-sub-search 后台线程上跑，
                   直接 buildPanel 会抛 CalledFromWrongThreadException（一点就崩），
                   必须回到主线程再动界面 */
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        subSearching = false;
                        if (error != null) {
                            subStatus = error;
                            subResults = new ArrayList<>();
                        } else {
                            subResults = items == null ? new ArrayList<SubSearch.Item>() : items;
                            subStatus = "找到 " + subResults.size() + " 条";
                        }
                        if (panel == P_SUB_SEARCH) buildPanel(P_SUB_SEARCH);
                    }
                });
            }
        });
    }

    private void fetchSub(SubSearch.Item it) {
        subStatus = "正在下载…";
        buildPanel(P_SUB_SEARCH);
        final String key = SubSearch.P_ASSRT.equals(subProvider) ? subToken : subKey;
        SubSearch.fetch(subProvider, key, it, new SubSearch.FileCb() {
            @Override
            public void onFile(final File file, final String mime, final String error) {
                /* 同上：下载也在后台线程，界面操作必须回主线程 */
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (error != null) {
                            subStatus = error;
                            buildPanel(P_SUB_SEARCH);
                            return;
                        }
                        subStatus = "已加载";
                        attachExternalSub(file, mime);
                        closePanel();
                    }
                });
            }
        });
    }

    /* ============================ 弹幕 ============================ */

    private void loadDanmaku() {
        if (danmakuView == null || mediaUrl.isEmpty()) return;
        if (danmakuView.count() > 0) return;
        final String url = mediaUrl;
        String t0 = getIntent().getStringExtra(EXTRA_TITLE);
        final String name = t0 == null ? "" : t0;
        List<String> apis = new ArrayList<>();
        String raw = danmakuApi == null ? "" : danmakuApi.trim();
        if (!raw.isEmpty()) {
            String[] parts = raw.split("\\|\\|");
            for (String p : parts) {
                if (!p.trim().isEmpty()) apis.add(p.trim());
            }
        }
        Danmaku.loadMulti(url, name, apis, new Danmaku.Callback() {
            @Override
            public void onResult(final List<DanmakuView.Item> items, final String error) {
                /* 弹幕也是后台线程拉回来的，界面操作一律回主线程 */
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (danmakuView == null) return;
                        if (items == null || items.isEmpty()) {
                            if (dmOn == 0) {
                                dmOn = 1;
                                danmakuView.setDanmakuEnabled(false);
                                if (panel == P_DANMAKU) buildPanel(P_DANMAKU);
                            }
                            return;
                        }
                        danmakuView.setItems(items);
                        danmakuView.setDanmakuEnabled(dmOn == 0);
                        if (panel == P_DANMAKU) buildPanel(P_DANMAKU);
                    }
                });
            }
        });
    }

    /* ============================ 收藏 ============================ */

    /** 续播记录里的封面：超大 data URI 会把 SharedPreferences 撑爆（一张几百 KB），宁可不存 */
    private String resumePosterValue() {
        if (mediaPoster == null || mediaPoster.isEmpty()) return "";
        if (mediaPoster.startsWith("data:") && mediaPoster.length() > 4096) return "";
        return mediaPoster;
    }

    private void addToMyList() {
        if (mediaTitle.isEmpty()) return;
        try {
            android.content.SharedPreferences sp =
                    getSharedPreferences(MainActivity.PREFS_RESUME, MODE_PRIVATE);
            org.json.JSONArray arr = new org.json.JSONArray(sp.getString("list", "[]"));
            String id = String.valueOf((mediaTitle + "|" + mediaUrl).hashCode());
            org.json.JSONObject it = new org.json.JSONObject();
            it.put("id", id);
            it.put("title", mediaTitle);
            it.put("url", mediaUrl);
            it.put("pos", player == null ? 0 : player.position());
            it.put("dur", player == null ? 0 : player.duration());
            String rp = resumePosterValue();
            if (!rp.isEmpty()) it.put("poster", rp);
            it.put("at", System.currentTimeMillis());
            org.json.JSONArray out = new org.json.JSONArray();
            out.put(it);
            int kept = 0;
            for (int i = 0; i < arr.length() && kept < 19; i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o == null || id.equals(o.optString("id", ""))) continue;
                out.put(o);
                kept++;
            }
            sp.edit().putString("list", out.toString()).apply();
            toast("已加入「继续观看」");
        } catch (Throwable ignored) {
        }
    }

    /* ============================ 直播 · Edge Rule ============================ */
    /* 契约：spec/01-visual.md（几何/颜色/字号）+ spec/02-interaction.md（键位/状态/时序）。
       尺寸一律走 L()：按「屏高 / 540」归一，避免各盒子 density 差异把 40sp 台号放大成 80sp。 */

    private int L(float v) {
        return Math.round(v * liveScale);
    }

    private View hLine(int color) {
        View v = new View(this);
        v.setBackgroundColor(color);
        return v;
    }

    private void addSpace(LinearLayout parent, int hDp) {
        View v = new View(this);
        parent.addView(v, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, L(hDp)));
    }

    private void buildLivePanels(FrameLayout root) {
        liveScale = getResources().getDisplayMetrics().heightPixels / 540f;
        /* 色板必须在建 View 之前定好：后面每个 TextView / 分隔线都是直接读字段上色的 */
        applyLitTheme(isLightTheme());
        if (liveScale <= 0f) liveScale = 1f;
        buildOsdBand(root);
        buildDrawer(root);
        buildSourcePanel(root);
        buildGroups();
        applyFilter();
        rebuildTabs();
        rebuildCells();
        rebuildSourceRows();
        updateCount();
        updatePreview();
    }

    /** 点播那一套全部摘出画面：直播里一个像素都不许出现 */
    private void hideVodLayers() {
        View[] vs = {scrim, topScrim, topBar, barLayer, bottomBar,
                loadingCard, playGlyph, errorCard, mediaInfoCard, popover};
        for (View v : vs) {
            if (v == null) continue;
            v.animate().cancel();
            v.setAlpha(0f);
            v.setVisibility(View.GONE);
        }
        overlayVisible = false;
    }

    /* ---------------------------- OSD 带 ---------------------------- */

    private void buildOsdBand(FrameLayout root) {
        mOsdBand = new FrameLayout(this);
        /* 不能用 GradientDrawable 的两色均分：频道名落在带内 36% 高度处，
           均分渐变在那里只有 0.29 不透明度，压在白色画面上是 181 灰底配白字（≈1.8:1，读不了）。
           改成带位置的线性渐变，30% 处就到 70% 黑，让文字所在的整段都压得住亮画面。 */
        View bandBg = new View(this) {
            private final android.graphics.Paint p = new android.graphics.Paint();
            @Override
            protected void onDraw(android.graphics.Canvas c) {
                if (getHeight() <= 0) return;
                p.setShader(new android.graphics.LinearGradient(
                        0, 0, 0, getHeight(),
                        new int[]{L_OSD_TOP, L_OSD_MID, L_OSD_BOT},
                        new float[]{0f, 0.30f, 1f},
                        android.graphics.Shader.TileMode.CLAMP));
                c.drawRect(0, 0, getWidth(), getHeight(), p);
            }
        };
        mOsdBand.addView(bandBg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mOsdBand.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, L(156));
        lp.gravity = Gravity.BOTTOM;          // 540 - 156 = 384，正好落在契约上
        root.addView(mOsdBand, lp);

        osdNum = new TextView(this);
        osdNum.setTextColor(L_INK);
        osdNum.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(40));
        osdNum.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        osdNum.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        osdNum.setLetterSpacing(0.02f);
        osdNum.setIncludeFontPadding(false);
        osdNum.setSingleLine(true);
        FrameLayout.LayoutParams lpn = new FrameLayout.LayoutParams(L(88), L(48));
        lpn.leftMargin = L(32);
        lpn.topMargin = L(54);
        mOsdBand.addView(osdNum, lpn);

        osdVRule = new View(this);
        osdVRule.setBackgroundColor(L_LINE);
        FrameLayout.LayoutParams lpv = new FrameLayout.LayoutParams(L(1), L(40));
        lpv.leftMargin = L(136);
        lpv.topMargin = L(64);
        mOsdBand.addView(osdVRule, lpv);

        osdName = new TextView(this);
        osdName.setTextColor(L_INK);
        osdName.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(26));
        osdName.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        osdName.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        osdName.setIncludeFontPadding(false);
        osdName.setSingleLine(true);
        osdName.setEllipsize(TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams lpt = new FrameLayout.LayoutParams(L(480), L(34));
        lpt.leftMargin = L(156);
        lpt.topMargin = L(56);
        mOsdBand.addView(osdName, lpt);

        /* HINT 模式专用：台号位与竖线都不画，文字缩回 x=32（01 §5.1） */
        osdHint = new TextView(this);
        osdHint.setTextColor(L_INK);
        osdHint.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(20));
        osdHint.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        osdHint.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        osdHint.setIncludeFontPadding(false);
        osdHint.setSingleLine(true);
        osdHint.setVisibility(View.GONE);
        FrameLayout.LayoutParams lph = new FrameLayout.LayoutParams(L(480), L(34));
        lph.leftMargin = L(32);
        lph.topMargin = L(56);
        mOsdBand.addView(osdHint, lph);

        osdMeta = new TextView(this);
        /* 元信息是必需信息（分组·源名）且是全 UI 最小字号，压在亮画面 36~70% 段
           用 L_INK3 只有 3.2:1；提到 L_INK2 得 5.8:1，仍明显低于频道名，层级不变 */
        osdMeta.setTextColor(L_INK2);
        osdMeta.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(13));
        osdMeta.setLetterSpacing(0.01f);
        osdMeta.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        osdMeta.setIncludeFontPadding(false);
        osdMeta.setSingleLine(true);
        FrameLayout.LayoutParams lpm = new FrameLayout.LayoutParams(L(480), L(20));
        lpm.leftMargin = L(156);
        lpm.topMargin = L(96);
        mOsdBand.addView(osdMeta, lpm);

        /* ERROR 模式：元信息位换成「2dp 危险色竖条 + 一句话」 */
        osdMetaRow = new FrameLayout(this);
        osdMetaRow.setVisibility(View.GONE);
        FrameLayout.LayoutParams lpe = new FrameLayout.LayoutParams(L(480), L(20));
        lpe.leftMargin = L(156);
        lpe.topMargin = L(96);
        mOsdBand.addView(osdMetaRow, lpe);

        osdDangerBar = new View(this);
        osdDangerBar.setBackgroundColor(L_DANGER);
        FrameLayout.LayoutParams lpd = new FrameLayout.LayoutParams(L(2), L(14));
        lpd.leftMargin = 0;
        lpd.topMargin = L(3);
        osdMetaRow.addView(osdDangerBar, lpd);

        osdErrText = new TextView(this);
        osdErrText.setTextColor(L_INK3);
        osdErrText.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(13));
        osdErrText.setIncludeFontPadding(false);
        osdErrText.setSingleLine(true);
        osdErrText.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams lptx = new FrameLayout.LayoutParams(L(460), L(20));
        lptx.leftMargin = L(10);
        osdMetaRow.addView(osdErrText, lptx);
    }

    private void bandEnter() {
        mOsdBand.setVisibility(View.VISIBLE);
        mOsdBand.animate().cancel();
        mOsdBand.setAlpha(0f);
        mOsdBand.setTranslationY(L(10));
        mOsdBand.animate().alpha(1f).translationY(0f).setDuration(160)
                .setInterpolator(new DecelerateInterpolator(2f)).start();
        if (liveLayer == LL_IDLE) liveLayer = LL_OSD;
    }

    /** 连按换台的「续期」：不重播进场，只让台号往上顶一下（01 §6.2） */
    private void bandTick() {
        osdNum.animate().cancel();
        osdNum.setAlpha(0.45f);
        osdNum.setTranslationY(-L(6));
        osdNum.animate().alpha(1f).translationY(0f).setDuration(120)
                .setInterpolator(new DecelerateInterpolator(2f)).start();
    }

    private void showBandChannel(int index, boolean tick) {
        if (index < 0 || index >= chName.size()) return;
        boolean up = mOsdBand.getVisibility() == View.VISIBLE;
        bandMode = BAND_CHANNEL;
        osdNum.setVisibility(View.VISIBLE);
        osdVRule.setVisibility(View.VISIBLE);
        osdName.setVisibility(View.VISIBLE);
        osdHint.setVisibility(View.GONE);
        osdMeta.setVisibility(View.VISIBLE);
        osdMetaRow.setVisibility(View.GONE);
        renderChannel(index);
        if (!up) bandEnter();
        else if (tick) bandTick();
        if (liveLayer == LL_IDLE) liveLayer = LL_OSD;
    }

    private void renderChannel(int index) {
        if (index < 0 || index >= chName.size()) return;
        osdNum.setText(String.valueOf(index + 1));
        String n = chName.get(index);
        osdName.setText(n);
        osdName.setTextColor(L_INK);
        osdName.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        osdName.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(n.length() <= 10 ? 26f : 22f));
        osdMeta.setText(metaOf(index) + (tuning ? " ·  载入中" : ""));
    }

    private void showBandError(int index) {
        if (index < 0 || index >= chName.size()) index = mPlayingIndex;
        if (index < 0 || index >= chName.size()) return;
        boolean up = mOsdBand.getVisibility() == View.VISIBLE;
        bandMode = BAND_ERROR;
        tuning = false;
        osdNum.setVisibility(View.VISIBLE);
        osdVRule.setVisibility(View.VISIBLE);
        osdName.setVisibility(View.VISIBLE);
        osdHint.setVisibility(View.GONE);
        osdMeta.setVisibility(View.GONE);
        osdMetaRow.setVisibility(View.VISIBLE);
        errExitArmed = false;
        osdErrText.setText(ERR_TEXT);
        osdNum.setText(String.valueOf(index + 1));
        String n = chName.get(index);
        osdName.setText(n);
        osdName.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(n.length() <= 10 ? 26f : 22f));
        if (!up) bandEnter();
        cancelHideTimer();          // ERROR 常驻，永不自动隐藏
        cancelWatchdog();
        if (liveLayer == LL_IDLE) liveLayer = LL_OSD;
    }

    private static final String ERR_TEXT = "直播源无响应 · 按 OK 重试";

    /** F4：错误态里 OK = 用同一条地址重试，band 留在 ERROR，元信息后缀「重试中」 */
    private void retryCurrentChannel() {
        if (!isPlayable(mPlayingIndex)) return;
        errExitArmed = false;
        handler.removeCallbacks(errExitRunnable);
        bandMode = BAND_ERROR;
        osdMetaRow.setVisibility(View.VISIBLE);
        osdErrText.setText("直播源无响应 ·  重试中");
        tuning = true;
        if (player != null) {
            String u = forceError ? DEAD_URL : chUrl.get(mPlayingIndex);
            android.util.Log.i("PossiLive", "startPlay num=" + (mPlayingIndex + 1) + " retry=1");
            player.reload(u, 0, true);
        }
        startWatchdog(8000);
    }

    /** F4：错误态里 BACK = 退出确认，但主行一个字不动，只把元信息行换成提示 */
    private void armErrorExit() {
        if (errExitArmed) {
            handler.removeCallbacks(errExitRunnable);
            finish();
            return;
        }
        errExitArmed = true;
        osdErrText.setText("再按一次退出");
        handler.removeCallbacks(errExitRunnable);
        handler.postDelayed(errExitRunnable, 2000L);
    }

    private final Runnable errExitRunnable = new Runnable() {
        @Override
        public void run() {
            if (!liveMode) return;
            errExitArmed = false;
            if (bandMode == BAND_ERROR) osdErrText.setText(ERR_TEXT);
        }
    };

    private void showBandHint() {
        boolean up = mOsdBand.getVisibility() == View.VISIBLE;
        bandMode = BAND_HINT;
        osdNum.setVisibility(View.GONE);
        osdVRule.setVisibility(View.GONE);
        osdName.setVisibility(View.GONE);
        osdMeta.setVisibility(View.GONE);
        osdMetaRow.setVisibility(View.GONE);
        osdHint.setVisibility(View.VISIBLE);
        osdHint.setText("再按一次退出");
        if (!up) bandEnter();
        if (liveLayer == LL_IDLE) liveLayer = LL_OSD;
    }

    private void renderDigit() {
        bandMode = BAND_DIGIT;
        osdNum.setVisibility(View.VISIBLE);
        osdVRule.setVisibility(View.VISIBLE);
        osdName.setVisibility(View.VISIBLE);
        osdHint.setVisibility(View.GONE);
        osdMetaRow.setVisibility(View.GONE);
        osdNum.setText(digitBuf.length() == 0 ? "" : digitBuf.toString());
        if (digitResolved >= 0) {
            String n = chName.get(digitResolved);
            osdName.setText(n);
            osdName.setTextColor(L_INK);
            osdName.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            osdName.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(n.length() <= 10 ? 26f : 22f));
            osdMeta.setVisibility(View.VISIBLE);
            osdMeta.setText(metaOf(digitResolved) + " ·  输入中");
        } else {
            osdName.setText("无此台号");
            osdName.setTextColor(L_INK3);        // 输错不是系统错误，不用 L_DANGER
            osdName.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            osdName.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(13));
            osdMeta.setVisibility(View.GONE);
        }
        if (mOsdBand.getVisibility() != View.VISIBLE) bandEnter();
        if (liveLayer == LL_IDLE) liveLayer = LL_OSD;
    }

    private void hideBand() {
        bandMode = BAND_NONE;
        cancelHideTimer();
        final int token = ++bandToken;
        mOsdBand.animate().cancel();
        mOsdBand.animate().alpha(0f).translationY(L(4)).setDuration(220)
                .setInterpolator(new AccelerateInterpolator(1.5f))
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (token == bandToken && mOsdBand != null) {
                            mOsdBand.setVisibility(View.GONE);
                            mOsdBand.setTranslationY(0f);
                        }
                    }
                }).start();
        if (liveLayer == LL_OSD) liveLayer = LL_IDLE;
    }

    /** 立刻收起（进抽屉 / 开源面板前用，P5 要求不同屏） */
    private void hideBandNow() {
        bandMode = BAND_NONE;
        cancelHideTimer();
        bandToken++;
        mOsdBand.animate().cancel();
        mOsdBand.setAlpha(0f);
        mOsdBand.setTranslationY(0f);
        mOsdBand.setVisibility(View.GONE);
        if (liveLayer == LL_OSD) liveLayer = LL_IDLE;
    }

    private void startHideTimer(int ms) {
        cancelHideTimer();
        handler.postDelayed(hideBandRunnable, ms);
    }

    private void cancelHideTimer() {
        handler.removeCallbacks(hideBandRunnable);
    }

    /* ---------------------------- 抽屉 ---------------------------- */

    private void buildDrawer(FrameLayout root) {
        mDrawerScrim = new View(this);
        /* 透明：玻璃面板直接浮在原画面上（参考图式），不再有灰色底层。
           scrim 保留结构是为了 open/close 的淡入淡出与 Z 序不重排 */
        mDrawerScrim.setBackgroundColor(0x00000000);
        mDrawerScrim.setVisibility(View.GONE);
        FrameLayout.LayoutParams lps = new FrameLayout.LayoutParams(
                L(472), ViewGroup.LayoutParams.MATCH_PARENT);
        lps.gravity = Gravity.LEFT | Gravity.TOP;
        root.addView(mDrawerScrim, lps);

        /* 毛玻璃层：与面板同位同尺寸（32,24,420,492），内容是打开瞬间的视频快照（模糊+压暗），
           圆角用 outline 裁切；在 scrim 之上、面板内容之下 */
        mDrawerGlass = new android.widget.ImageView(this);
        mDrawerGlass.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
        mDrawerGlass.setVisibility(View.GONE);
        mDrawerGlass.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                /* 对齐主界面 sheet 圆角：--r-sheet 1.8rem = 14.4dp（设计基准 960dp） */
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), L(14));
            }
        });
        mDrawerGlass.setClipToOutline(true);
        FrameLayout.LayoutParams lpgGlass = new FrameLayout.LayoutParams(L(420), L(492));
        lpgGlass.gravity = Gravity.LEFT | Gravity.TOP;
        lpgGlass.leftMargin = L(32);
        lpgGlass.topMargin = L(24);
        root.addView(mDrawerGlass, lpgGlass);

        mDrawerRoot = new LinearLayout(this);
        mDrawerRoot.setOrientation(LinearLayout.VERTICAL);
        mDrawerRoot.setVisibility(View.GONE);
        FrameLayout.LayoutParams lpr = new FrameLayout.LayoutParams(L(420), L(492));
        lpr.gravity = Gravity.LEFT | Gravity.TOP;
        lpr.leftMargin = L(32);
        lpr.topMargin = L(24);
        root.addView(mDrawerRoot, lpr);

        /* 低配皮肤：面板自带深玻璃渐变底，不再靠视频快照毛玻璃撑底，返回时不留残影 */
        GradientDrawable drawBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xF016171B, 0xE60D0E11});
        drawBg.setCornerRadius(L(14));
        drawBg.setStroke(L(1), 0x29FFFFFF);
        mDrawerRoot.setBackground(drawBg);

        /* 标题行：y24 → 76 */
        FrameLayout head = new FrameLayout(this);
        mDrawerRoot.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, L(52)));

        TextView title = new TextView(this);
        title.setText("直播");
        title.setTextColor(L_INK);
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(22));
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setIncludeFontPadding(false);
        title.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams lpti = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, L(30));
        lpti.leftMargin = L(20);
        lpti.topMargin = L(6);
        head.addView(title, lpti);

        drawCount = new TextView(this);
        drawCount.setTextColor(L_INK4);
        drawCount.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(13));
        drawCount.setLetterSpacing(0.04f);
        drawCount.setIncludeFontPadding(false);
        drawCount.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        drawCount.setSingleLine(true);
        FrameLayout.LayoutParams lpc = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, L(18));
        lpc.gravity = Gravity.RIGHT | Gravity.TOP;
        lpc.rightMargin = L(20);
        lpc.topMargin = L(12);
        head.addView(drawCount, lpc);

        mDrawerRoot.addView(hLine(L_LINE), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, L(1)));
        addSpace(mDrawerRoot, 11);

        tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        tabScroll.setFillViewport(false);
        tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setGravity(Gravity.CENTER_VERTICAL);
        tabRow.setPadding(L(20), 0, L(20), 0);
        tabScroll.addView(tabRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mDrawerRoot.addView(tabScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, L(36)));

        mDrawerRoot.addView(hLine(L_LINE_SOFT), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, L(1)));
        addSpace(mDrawerRoot, 11);

        FrameLayout gridWrap = new FrameLayout(this);
        LinearLayout.LayoutParams lpg = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, L(304));
        lpg.leftMargin = L(20);
        lpg.rightMargin = L(20);
        mDrawerRoot.addView(gridWrap, lpg);

        gridScroll = new ScrollView(this);
        gridScroll.setVerticalScrollBarEnabled(false);
        gridScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        gridWrap.addView(gridScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        gridList = new LinearLayout(this);
        gridList.setOrientation(LinearLayout.VERTICAL);
        gridScroll.addView(gridList, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        gridScroll.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override
            public void onScrollChange(View v, int sx, int sy, int ox, int oy) {
                mScrollPending = true;
                handler.removeCallbacks(scrollSettleRunnable);
                handler.postDelayed(scrollSettleRunnable, 60);
            }
        });

        gridEmpty = new LinearLayout(this);
        ((LinearLayout) gridEmpty).setOrientation(LinearLayout.VERTICAL);
        ((LinearLayout) gridEmpty).setGravity(Gravity.CENTER_HORIZONTAL);
        gridEmpty.setVisibility(View.GONE);
        FrameLayout.LayoutParams lpe = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpe.gravity = Gravity.CENTER;
        gridWrap.addView(gridEmpty, lpe);

        View eLine = new View(this);
        eLine.setBackgroundColor(L_LINE);
        LinearLayout.LayoutParams lpel = new LinearLayout.LayoutParams(L(24), L(1));
        lpel.gravity = Gravity.CENTER_HORIZONTAL;
        gridEmpty.addView(eLine, lpel);

        TextView eTxt = new TextView(this);
        eTxt.setText("该分组暂无频道");
        eTxt.setTextColor(L_INK3);
        eTxt.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(15));
        eTxt.setIncludeFontPadding(false);
        LinearLayout.LayoutParams lpet = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpet.gravity = Gravity.CENTER_HORIZONTAL;
        lpet.topMargin = L(12);
        gridEmpty.addView(eTxt, lpet);

        addSpace(mDrawerRoot, 4);
        mDrawerRoot.addView(hLine(L_LINE), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, L(1)));
        addSpace(mDrawerRoot, 11);

        previewBar = new FrameLayout(this);
        LinearLayout.LayoutParams lpp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, L(60));
        lpp.leftMargin = L(20);
        lpp.rightMargin = L(20);
        mDrawerRoot.addView(previewBar, lpp);

        pvLogo = new FrameLayout(this);
        GradientDrawable logoBg = new GradientDrawable();
        logoBg.setColor(Color.TRANSPARENT);
        logoBg.setCornerRadius(L(3));
        logoBg.setStroke(L(1), L_LINE);
        pvLogo.setBackground(logoBg);
        FrameLayout.LayoutParams lpl = new FrameLayout.LayoutParams(L(36), L(36));
        lpl.leftMargin = 0;
        lpl.topMargin = L(12);
        previewBar.addView(pvLogo, lpl);

        pvLogoText = new TextView(this);
        pvLogoText.setTextColor(L_INK);
        pvLogoText.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pvLogoText.setLetterSpacing(-0.02f);
        pvLogoText.setIncludeFontPadding(false);
        pvLogoText.setGravity(Gravity.CENTER);
        pvLogoText.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(15));
        pvLogo.addView(pvLogoText, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        pvName = new TextView(this);
        pvName.setTextColor(L_INK);
        pvName.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(15));
        pvName.setIncludeFontPadding(false);
        pvName.setSingleLine(true);
        pvName.setEllipsize(TextUtils.TruncateAt.END);
        pvName.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams lpn2 = new FrameLayout.LayoutParams(L(332), L(20));
        lpn2.leftMargin = L(48);
        lpn2.topMargin = L(4);
        previewBar.addView(pvName, lpn2);

        pvMeta = new TextView(this);
        pvMeta.setTextColor(L_INK3);
        pvMeta.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(13));
        pvMeta.setIncludeFontPadding(false);
        pvMeta.setSingleLine(true);
        pvMeta.setEllipsize(TextUtils.TruncateAt.END);
        pvMeta.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams lpm2 = new FrameLayout.LayoutParams(L(332), L(18));
        lpm2.leftMargin = L(48);
        lpm2.topMargin = L(24);
        previewBar.addView(pvMeta, lpm2);

        pvEmpty = new TextView(this);
        pvEmpty.setText("这个分组还没有频道");
        pvEmpty.setTextColor(L_INK3);
        pvEmpty.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(13));
        pvEmpty.setIncludeFontPadding(false);
        pvEmpty.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        pvEmpty.setVisibility(View.GONE);
        FrameLayout.LayoutParams lpn3 = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        previewBar.addView(pvEmpty, lpn3);
    }

    private void rebuildTabs() {
        if (tabRow == null) return;
        tabRow.removeAllViews();
        tabViews.clear();
        tabLines.clear();
        for (int i = 0; i < mGroups.size(); i++) {
            final int idx = i;
            FrameLayout box = new FrameLayout(this);
            TextView tv = new TextView(this);
            tv.setText(mGroups.get(i));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(15));
            tv.setIncludeFontPadding(false);
            tv.setSingleLine(true);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(L(10), 0, L(10), 0);
            box.addView(tv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

            View ln = new View(this);
            FrameLayout.LayoutParams lpl = new FrameLayout.LayoutParams(L(30), L(1));
            lpl.gravity = Gravity.BOTTOM | Gravity.LEFT;
            lpl.leftMargin = L(12);
            box.addView(ln, lpl);

            box.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (liveLayer != LL_DRAWER) return;
                    mLastTab = idx;
                    tabFocused = true;
                    commitGroup();
                }
            });

            LinearLayout.LayoutParams lpb = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
            if (i > 0) lpb.leftMargin = L(16);
            tabRow.addView(box, lpb);
            tabViews.add(tv);
            tabLines.add(ln);
        }
        paintTabs();
    }

    private boolean drawerVisible() {
        return liveLayer == LL_DRAWER || (liveLayer == LL_SOURCE && srcFromDrawer);
    }

    /**
     * U1：下划线是「归属」，不是「焦点」。
     * line = (焦点在分组栏) ? mLastTab : mActiveGroup —— 任何时刻最多 1 条，永远 2dp L_INK。
     * 焦点 tab 的文字颜色不许动（保持 L_INK3），焦点只由这条线表达。
     */
    private void paintTabs() {
        int active = mGroups.indexOf(mActiveGroup);
        int lineAt = tabFocused ? mLastTab : active;
        for (int i = 0; i < tabViews.size(); i++) {
            TextView tv = tabViews.get(i);
            View ln = tabLines.get(i);
            boolean on = (i == active);
            tv.setTextColor(on ? L_INK : L_INK3);
            tv.setTypeface(Typeface.DEFAULT, on ? Typeface.BOLD : Typeface.NORMAL);
            if (i == lineAt) {
                float tw = tv.getPaint().measureText(tv.getText().toString());
                FrameLayout.LayoutParams lpl = (FrameLayout.LayoutParams) ln.getLayoutParams();
                lpl.height = L(2);
                /* 活跃分组是 700 粗体，线去掉 4dp 收在字形下方；非活跃按字宽 */
                lpl.width = Math.max(L(8), Math.round(tw) - (on ? L(4) : 0));
                ln.setLayoutParams(lpl);
                ln.setBackgroundColor(L_INK);
                ln.setVisibility(View.VISIBLE);
            } else {
                ln.setVisibility(View.INVISIBLE);
            }
        }
    }

    private void followTabScroll() {
        if (tabScroll == null || mLastTab < 0 || mLastTab >= tabViews.size()) return;
        final View box = (View) tabViews.get(mLastTab).getParent();
        tabScroll.post(new Runnable() {
            @Override
            public void run() {
                int sx = tabScroll.getScrollX();
                int left = box.getLeft();
                int right = box.getRight();
                int vw = tabScroll.getWidth() - L(20);
                if (left < sx) scrollTabTo(left, 120);
                else if (right > sx + vw) scrollTabTo(right - vw, 120);
            }
        });
    }

    private void scrollTabTo(int x, int ms) {
        int max = Math.max(0, tabRow.getWidth() - tabScroll.getWidth());
        int to = Math.max(0, Math.min(max, x));
        tabScroll.smoothScrollTo(to, 0);
    }

    private void rebuildCells() {
        if (gridList == null) return;
        gridList.removeAllViews();
        cells.clear();
        int n = mFiltered.size();
        for (int p = 0; p < n; p += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.TOP);
            gridList.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, L(44)));
            row.addView(makeCell(p), new LinearLayout.LayoutParams(L(184), L(40)));
            if (p + 1 < n) {
                View gap = new View(this);
                LinearLayout.LayoutParams lpg = new LinearLayout.LayoutParams(L(12), L(1));
                row.addView(gap, lpg);
                row.addView(makeCell(p + 1), new LinearLayout.LayoutParams(L(184), L(40)));
            }
        }
        gridEmpty.setVisibility(n == 0 ? View.VISIBLE : View.GONE);
    }

    private View makeCell(final int cellPos) {
        final int index = mFiltered.get(cellPos);
        Cell c = new Cell();
        c.index = index;

        FrameLayout box = new FrameLayout(this);
        c.root = box;

        c.fill = new GradientDrawable();
        c.fill.setColor(L_FOCUS);
        c.fill.setCornerRadius(L(2));
        c.fill.setAlpha(0);
        box.setBackground(c.fill);

        c.bar = new View(this);
        FrameLayout.LayoutParams lpb = new FrameLayout.LayoutParams(L(2), L(14));
        lpb.leftMargin = 0;
        lpb.topMargin = L(13);
        box.addView(c.bar, lpb);

        c.num = new TextView(this);
        c.num.setText(String.valueOf(index + 1));
        c.num.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(14));
        c.num.setLetterSpacing(0.02f);
        c.num.setIncludeFontPadding(false);
        c.num.setSingleLine(true);
        c.num.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams lpn = new FrameLayout.LayoutParams(L(36), L(20));
        lpn.leftMargin = L(6);
        lpn.topMargin = L(8);
        box.addView(c.num, lpn);

        c.name = new TextView(this);
        c.name.setText(chName.get(index));
        c.name.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(16));
        c.name.setIncludeFontPadding(false);
        c.name.setSingleLine(true);
        c.name.setEllipsize(TextUtils.TruncateAt.END);
        c.name.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams lpt = new FrameLayout.LayoutParams(L(134), L(20));
        lpt.leftMargin = L(50);
        lpt.topMargin = L(8);
        box.addView(c.name, lpt);

        box.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (liveLayer != LL_DRAWER) return;
                setFocus(cellPos);
                tabFocused = false;
                mAnchorRow = mFocusRow;
                mAnchorCol = mFocusCol;
                anchorValid = true;
                paintCells();
                updatePreview();
                if (isPlayable(index)) closeDrawerAndPlay(index);
                else previewNoUrlFlash();
            }
        });

        cells.add(c);
        return box;
    }

    /** 唯一样式出口（X3：禁止在焦点迁移时只手改文字颜色） */
    private void applyCellStyle(Cell c, boolean playing, boolean focused) {
        boolean inv = focused;
        boolean dim = !inv && !playing;
        int ink;
        if (inv) ink = L_INK_INV;
        else if (!isPlayable(c.index)) ink = L_INK4;
        else ink = playing ? L_INK : L_INK2;

        c.num.setTextColor(ink);
        c.name.setTextColor(ink);
        int style = (!dim || inv) ? Typeface.BOLD : Typeface.NORMAL;
        c.num.setTypeface(Typeface.DEFAULT, style);
        c.name.setTypeface(Typeface.DEFAULT, style);

        c.bar.setVisibility(playing ? View.VISIBLE : View.GONE);
        c.bar.setBackgroundColor(inv ? L_INK_INV : L_INK);

        animFill(c, focused ? 230 : 0);
    }

    private void animFill(final Cell c, final int to) {
        if (c.fillAlpha == to) return;
        ValueAnimator a = ValueAnimator.ofInt(c.fillAlpha, to);
        a.setDuration(90);
        a.setInterpolator(new DecelerateInterpolator(2.5f));
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator an) {
                c.fillAlpha = (Integer) an.getAnimatedValue();
                c.fill.setAlpha(c.fillAlpha);
            }
        });
        a.start();
    }

    private void paintCells() {
        int p = pos();
        for (int i = 0; i < cells.size(); i++) {
            Cell c = cells.get(i);
            boolean playing = c.index == mPlayingIndex;
            boolean focused = drawerVisible() && !tabFocused && i == p;
            applyCellStyle(c, playing, focused);
        }
    }

    private int pos() {
        return mFocusRow * 2 + mFocusCol;
    }

    private void setFocus(int p) {
        if (p < 0) p = 0;
        mFocusRow = p / 2;
        mFocusCol = p % 2;
    }

    private void clampFocus() {
        int n = mFiltered.size();
        if (n <= 0) {
            mFocusRow = 0;
            mFocusCol = 0;
            anchorValid = false;
            return;
        }
        int p = Math.max(0, Math.min(n - 1, pos()));
        setFocus(p);
        mAnchorRow = mFocusRow;
        mAnchorCol = mFocusCol;
        anchorValid = true;
    }

    private void updateCount() {
        if (drawCount != null) drawCount.setText(String.valueOf(mFiltered.size()));
    }

    private void updatePreview() {
        if (pvName == null) return;
        int idx = idxAtAnchor();
        if (idx < 0) {
            pvLogo.setVisibility(View.GONE);
            pvName.setVisibility(View.GONE);
            pvMeta.setVisibility(View.GONE);
            pvEmpty.setVisibility(View.VISIBLE);
            return;
        }
        pvEmpty.setVisibility(View.GONE);
        pvLogo.setVisibility(View.VISIBLE);
        pvName.setVisibility(View.VISIBLE);
        pvMeta.setVisibility(View.VISIBLE);
        String logo = logoOf(idx);
        pvLogoText.setText(logo);
        pvLogoText.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(logo.length() <= 1 ? 15f : 12f));
        pvName.setText(chName.get(idx));
        String meta = groupOf(idx) + " · " + srcLabel() + " · " + (idx + 1);
        if (!isPlayable(idx)) meta = "无可用地址";
        pvMeta.setText(meta);
        pvMeta.setTextColor(L_INK2);
    }

    private void previewNoUrlFlash() {
        if (pvMeta == null) return;
        pvMeta.setTextColor(L_INK);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (pvMeta != null) pvMeta.setTextColor(L_INK2);
            }
        }, 1200L);
    }

    private int idxAtAnchor() {
        if (!anchorValid) return -1;
        int p = mAnchorRow * 2 + mAnchorCol;
        if (p < 0 || p >= mFiltered.size()) return -1;
        return mFiltered.get(p);
    }

    private String srcLabel() {
        if (srcIndex >= 0 && srcIndex < srcName.size()) return srcName.get(srcIndex);
        return "直播";
    }

    private String metaOf(int index) {
        return groupOf(index) + " · " + srcLabel();
    }

    private String groupOf(int index) {
        if (index < 0 || index >= chGroup.size()) return "未分组";
        String g = chGroup.get(index);
        return g == null || g.trim().isEmpty() ? "未分组" : g.trim();
    }

    private boolean isPlayable(int index) {
        return index >= 0 && index < chUrl.size() && !chUrl.get(index).isEmpty();
    }

    private int firstPlayable() {
        for (int i = 0; i < chUrl.size(); i++) {
            if (isPlayable(i)) return i;
        }
        return -1;
    }

    private int rowCount() {
        return (mFiltered.size() + 1) / 2;
    }

    /** 台标占位取名（01 §7.3） */
    private String logoOf(int index) {
        String n = index >= 0 && index < chLogo.size() ? chLogo.get(index) : "";
        if (n != null && !n.trim().isEmpty()) n = n.trim();
        else n = index < chName.size() ? chName.get(index) : "";
        if (n == null || n.trim().isEmpty()) return "—";
        n = n.trim();
        char c = n.charAt(0);
        if (c < 128 && Character.isLetter(c)) {
            return n.substring(0, Math.min(2, n.length())).toUpperCase();
        }
        if (Character.isDigit(c)) {
            int k = 0;
            while (k < n.length() && k < 2 && Character.isDigit(n.charAt(k))) k++;
            return n.substring(0, k);
        }
        if (n.length() >= 4) return n.substring(0, 1);
        return n.substring(0, Math.min(2, n.length()));
    }

    /* ---------------------------- 分组 / 过滤 ---------------------------- */

    private void buildGroups() {
        mGroups.clear();
        mGroups.add("全部");
        /* payload 里的 groups 是「声明顺序 + 允许空组」用：分组本身还是从频道里推出来的，
           声明只是把顺序固定住，并能表达一个 0 台的分组（验收空态要用） */
        for (int i = 0; i < declaredGroups.size(); i++) {
            String g = declaredGroups.get(i);
            if (!g.isEmpty() && !mGroups.contains(g)) mGroups.add(g);
        }
        for (int i = 0; i < chName.size(); i++) {
            String g = groupOf(i);
            if (!mGroups.contains(g)) mGroups.add(g);
        }
    }

    private void applyFilter() {
        mFiltered.clear();
        for (int i = 0; i < chName.size(); i++) {
            if ("全部".equals(mActiveGroup) || groupOf(i).equals(mActiveGroup)) mFiltered.add(i);
        }
    }

    /* ---------------------------- 打开 / 关闭 ---------------------------- */

    private void liveBegin() {
        mPlayingIndex = liveIndex;
        mPendingIndex = liveIndex;
        tuning = true;
        liveLayer = LL_IDLE;
        showBandChannel(mPlayingIndex, false);
        renderChannel(mPlayingIndex);
        cancelHideTimer();          // X2：计时起点是 STATE_READY，不是 keyDown
        startWatchdog(8000);
        if (debugPanel != 0) liveDebug(debugPanel);
    }

    /**
     * 截图专用的「直接停在某状态」开关（dbgPanel）：
     *   1 = 抽屉   2 = 源面板   3 = OSD 常驻   4 = 数字输入「2」   5 = 退出确认   6 = 空分组
     * 配合 dbgTab 可以把抽屉直接落到指定分组。
     */
    private void liveDebug(int which) {
        if (which == 1 || which == 6) {
            openDrawer();
            cancelHideTimer();
            if (which == 6) {
                int empty = -1;
                for (int i = 0; i < mGroups.size(); i++) {
                    int cnt = 0;
                    for (int j = 0; j < chName.size(); j++) {
                        if (groupOf(j).equals(mGroups.get(i))) cnt++;
                    }
                    if (cnt == 0) { empty = i; break; }
                }
                dbgTab = empty;
            }
            if (dbgTab >= 0 && dbgTab < mGroups.size()) {
                mLastTab = dbgTab;
                mActiveGroup = mGroups.get(dbgTab);
                applyFilter();
                rebuildCells();
                clipAnchor();
                paintTabs();
                paintCells();
                updateCount();
                updatePreview();
                if (gridScroll != null) gridScroll.scrollTo(0, 0);
                if (tabScroll != null && mLastTab < tabViews.size()) {
                    View box = (View) tabViews.get(mLastTab).getParent();
                    tabScroll.scrollTo(Math.max(0, box.getLeft() - L(20)), 0);
                }
            }
        } else if (which == 2) {
            openSource();
        } else if (which == 3) {
            showBandChannel(mPlayingIndex, false);
            cancelHideTimer();
        } else if (which == 4) {
            handleDigit(2);
            cancelDigitTimer();          // 停住，别 1.5s 后自己提交
            cancelHideTimer();
        } else if (which == 5) {
            armExit();
            handler.removeCallbacks(exitRunnable);   // 停住提示，方便截
            cancelHideTimer();
        }
    }

    private void openDrawer() {
        if (liveLayer == LL_DRAWER) return;
        flushPendingQuietly();
        hideBandNow();
        cancelHideTimer();
        cancelDigit(false);

        /* D4：分组 := 当前播放台所属组；焦点 := 该台在过滤结果里的位置 */
        String g = groupOf(mPlayingIndex);
        if (!mGroups.contains(g)) g = "全部";
        mActiveGroup = g;
        applyFilter();
        int p = mFiltered.indexOf(mPlayingIndex);
        if (mFiltered.isEmpty()) {
            tabFocused = true;
            mFocusRow = 0;
            mFocusCol = 0;
            mAnchorRow = 0;
            mAnchorCol = 0;
            anchorValid = false;
        } else {
            tabFocused = false;
            setFocus(p < 0 ? 0 : p);
            mAnchorRow = mFocusRow;
            mAnchorCol = mFocusCol;
            anchorValid = true;
        }
        mLastTab = Math.max(0, mGroups.indexOf(mActiveGroup));
        rebuildTabs();
        rebuildCells();
        paintTabs();
        paintCells();
        updateCount();
        updatePreview();

        final int row = mFocusRow;
        final Runnable place = new Runnable() {
            @Override
            public void run() {
                if (gridScroll == null) return;
                gridScroll.scrollTo(0, targetScrollFor(row));
                if (tabScroll != null && mLastTab >= 0 && mLastTab < tabViews.size()) {
                    View box = (View) tabViews.get(mLastTab).getParent();
                    int max = Math.max(0, tabRow.getWidth() - tabScroll.getWidth());
                    tabScroll.scrollTo(Math.max(0, Math.min(max, box.getLeft() - L(20))), 0);
                }
            }
        };
        gridScroll.post(place);
        gridScroll.postDelayed(place, 60L);

        liveLayer = LL_DRAWER;
        applyDrawerGlass();
        mDrawerScrim.setVisibility(View.VISIBLE);
        mDrawerScrim.setAlpha(0f);
        mDrawerScrim.animate().alpha(1f).setDuration(220)
                .setInterpolator(new DecelerateInterpolator(2f)).start();
        mDrawerRoot.setVisibility(View.VISIBLE);
        mDrawerRoot.setAlpha(0f);
        mDrawerRoot.setTranslationX(-L(20));
        mDrawerRoot.animate().alpha(1f).translationX(0f).setDuration(220)
                .setInterpolator(new DecelerateInterpolator(2f)).start();
    }

    /* ---- 毛玻璃（方案 A：静态快照）----
       打开瞬间从 TextureView 抓一帧 → 裁出目标面板背后的区域 → 低分辨率再放大（两次带插值
       的缩放 ≈ 高斯模糊）→ 压暗 60% → 铺底。之后零持续开销；每次打开重新抓。 */

    private void applyDrawerGlass() {
        applyGlass(mDrawerGlass, 32, 24, 420, 492);
    }

    private void applySourceGlass() {
        applyGlass(mSourceGlass, 260, 80, 440, 380);
    }

    private void applyGlass(android.widget.ImageView target, int dx, int dy, int dw, int dh) {
        /* 毛玻璃快照已移除：抽屉 / 源面板自带深玻璃渐变底，这层只做兜底清空 */
        if (target == null) return;
        target.setImageDrawable(null);
        target.setVisibility(View.GONE);
    }

    /* frame 是全屏帧；区域在设计空间 960x540 里按 dp 给 */
    private android.graphics.Bitmap frostFromFrame(android.graphics.Bitmap frame,
                                                   int dx, int dy, int dw, int dh) {
        try {
            int fw = frame.getWidth(), fh = frame.getHeight();
            int cx = Math.min(fw - 2, (int) (fw * dx / 960f));
            int cy = Math.min(fh - 2, (int) (fh * dy / 540f));
            int cw = Math.min(fw - cx, (int) (fw * dw / 960f));
            int ch = Math.min(fh - cy, (int) (fh * dh / 540f));
            if (cw < 8 || ch < 8) return null;
            android.graphics.Bitmap crop = android.graphics.Bitmap.createBitmap(frame, cx, cy, cw, ch);
            android.graphics.Bitmap down = android.graphics.Bitmap.createScaledBitmap(
                    crop, Math.max(8, cw / 4), Math.max(8, ch / 4), true);
            android.graphics.Bitmap up = android.graphics.Bitmap.createScaledBitmap(
                    down, L(dw), L(dh), true);
            if (up != down) down.recycle();
            if (up != crop) crop.recycle();
            /* 压暗 60%：纯白画面下玻璃底 ≈ 40% 灰，白字对比 ≥5:1（禁令 9d 孤立文本 ≥4.5） */
            android.graphics.Canvas c = new android.graphics.Canvas(up);
            c.drawColor(L_GLASS_DIM, android.graphics.PorterDuff.Mode.SRC_OVER);
            return up;
        } catch (Throwable t) {
            return null;
        }
    }

    /* ---- 弹窗毛玻璃：按弹窗在画面上的真实像素位置裁一块快照 ---- */
    private void applyPopoverGlass() {
        /* 毛玻璃快照已移除：弹窗自带深玻璃渐变底（glassBg），这层不再铺视频画面 */
        if (mPopoverGlass != null) {
            mPopoverGlass.setImageDrawable(null);
            mPopoverGlass.setVisibility(View.GONE);
        }
    }

    /** 打开弹窗**之前**抓一屏缩小帧：TextureView 直接读；SurfaceView（EXO 的 surface_view / IJK）走 PixelCopy */
    private void captureFrostFrame() {
        View src = null;
        boolean isSurface = false;
        if (ijkSurface != null && ijkSurface.getVisibility() == View.VISIBLE) {
            src = ijkSurface;
            isSurface = true;
        } else if (playerView != null) {
            View vs = playerView.getVideoSurfaceView();
            if (vs instanceof android.view.TextureView) {
                src = vs;
            } else if (vs instanceof android.view.SurfaceView) {
                src = vs;
                isSurface = true;
            }
        }
        if (src == null) return;
        int vw = src.getWidth(), vh = src.getHeight();
        if (vw <= 32 || vh <= 32) return;
        final int tw = Math.max(8, vw / 8), th = Math.max(8, vh / 8);
        final float sx = tw / (float) vw, sy = th / (float) vh;
        int[] tl = new int[2];
        src.getLocationOnScreen(tl);

        if (!isSurface) {
            android.graphics.Bitmap small = null;
            try {
                small = ((android.view.TextureView) src).getBitmap(tw, th);
            } catch (Throwable ignored) {
                small = null;
            }
            if (small != null) setFrostFrame(small, sx, sy, tl[0], tl[1]);
            return;
        }

        if (android.os.Build.VERSION.SDK_INT < 24) return;
        final android.graphics.Bitmap small = android.graphics.Bitmap.createBitmap(
                tw, th, android.graphics.Bitmap.Config.ARGB_8888);
        try {
            android.view.PixelCopy.request((android.view.SurfaceView) src, small,
                    new android.view.PixelCopy.OnPixelCopyFinishedListener() {
                        @Override
                        public void onPixelCopyFinished(int result) {
                            if (result == android.view.PixelCopy.SUCCESS) {
                                setFrostFrame(small, sx, sy, tl[0], tl[1]);
                            }
                        }
                    }, new android.os.Handler(getMainLooper()));
        } catch (Throwable ignored) {
        }
    }

    private void setFrostFrame(android.graphics.Bitmap small, float sx, float sy,
                               int srcX, int srcY) {
        if (mFrostFrame != null && mFrostFrame != small) mFrostFrame.recycle();
        mFrostFrame = small;
        mFrostSx = sx;
        mFrostSy = sy;
        mFrostSrcX = srcX;
        mFrostSrcY = srcY;
        mFrostAt = android.os.SystemClock.uptimeMillis();
        applyPopoverGlass();
    }

    /** 用裁好的画面帧铺底，再淡入 */
    private void frostPopover(android.graphics.Bitmap small, float sx, float sy,
                              int dx, int dy, int w, int h) {
        android.graphics.Bitmap frost = frostFromRect(small, sx, sy, dx, dy, w, h, 0x80000000);
        if (frost == null) {
            popoverGlassFallback();
            return;
        }
        mPopoverGlass.setImageBitmap(frost);
        showPopoverGlass();
    }

    /** 抓不到帧（未起播 / 内核不给画面）：实心深底兜底，别让字悬在花画面上 */
    private void popoverGlassFallback() {
        GradientDrawable fb = new GradientDrawable();
        fb.setColor(0xE61A1A1C);
        fb.setCornerRadius(dp(20));
        mPopoverGlass.setImageDrawable(fb);
        showPopoverGlass();
    }

    private void showPopoverGlass() {
        if (mPopoverGlass.getVisibility() != View.VISIBLE) {
            mPopoverGlass.setVisibility(View.VISIBLE);
            mPopoverGlass.setAlpha(0f);
            mPopoverGlass.animate().alpha(1f).setDuration(180)
                    .setInterpolator(new DecelerateInterpolator(2f)).start();
        }
    }

    /** frame 是缩小的整屏帧；按「画面像素 → 帧像素」的比例裁出弹窗背后那一块 */
    private android.graphics.Bitmap frostFromRect(android.graphics.Bitmap frame,
                                                  float sx, float sy,
                                                  int dx, int dy, int w, int h) {
        return frostFromRect(frame, sx, sy, dx, dy, w, h, L_GLASS_DIM);
    }

    /** 压暗色单独给：抽屉用 60% 黑；弹窗要更「透」一点才看得出磨砂，用 50% */
    private android.graphics.Bitmap frostFromRect(android.graphics.Bitmap frame,
                                                  float sx, float sy,
                                                  int dx, int dy, int w, int h,
                                                  int dimColor) {
        try {
            int fw = frame.getWidth(), fh = frame.getHeight();
            int cx = Math.max(0, Math.min(fw - 2, Math.round(dx * sx)));
            int cy = Math.max(0, Math.min(fh - 2, Math.round(dy * sy)));
            int cw = Math.max(2, Math.min(fw - cx, Math.round(w * sx)));
            int ch = Math.max(2, Math.min(fh - cy, Math.round(h * sy)));
            android.graphics.Bitmap crop = android.graphics.Bitmap.createBitmap(frame, cx, cy, cw, ch);
            /* 缩小 /4 再放大回弹窗尺寸：两次带插值的缩放 ≈ 高斯模糊（同抽屉那套） */
            android.graphics.Bitmap down = android.graphics.Bitmap.createScaledBitmap(
                    crop, Math.max(4, cw / 4), Math.max(4, ch / 4), true);
            android.graphics.Bitmap up = android.graphics.Bitmap.createScaledBitmap(down, w, h, true);
            if (up != down) down.recycle();
            if (up != crop) crop.recycle();
            android.graphics.Canvas c = new android.graphics.Canvas(up);
            c.drawColor(dimColor, android.graphics.PorterDuff.Mode.SRC_OVER);
            return up;
        } catch (Throwable t) {
            return null;
        }
    }

    private void hideGlass(final android.widget.ImageView target) {
        if (target == null) return;
        /* 立即收起：以前是 160ms 淡出，而弹窗是瞬间消失的，旧快照就在原位残留闪一下。
           现在面板自带底皮、这层永不显示，直接清图 + GONE */
        target.animate().cancel();
        target.setImageDrawable(null);
        target.setVisibility(View.GONE);
    }

    private int targetScrollFor(int row) {
        int maxY = Math.max(0, rowCount() * L(44) - L(4) - L(304));
        int y = row * L(44) - L(132);
        return Math.max(0, Math.min(maxY, y));
    }

    private void closeDrawer(boolean rollback) {
        if (liveLayer != LL_DRAWER) return;
        liveLayer = LL_IDLE;
        if (rollback) {
            handler.removeCallbacks(commitRunnable);
            commitScheduled = false;
            mPendingIndex = mPlayingIndex;   // M4：BACK = 撤销
        }
        mDrawerScrim.animate().alpha(0f).setDuration(160)
                .setInterpolator(new AccelerateInterpolator(1.5f))
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (mDrawerScrim != null) mDrawerScrim.setVisibility(View.GONE);
                    }
                }).start();
        hideGlass(mDrawerGlass);
        mDrawerRoot.animate().alpha(0f).setDuration(160)
                .setInterpolator(new AccelerateInterpolator(1.5f))
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (mDrawerRoot != null) mDrawerRoot.setVisibility(View.GONE);
                    }
                }).start();
    }

    /** 选台：抽屉退场 160ms 结束之后，band 才进场并起播（A5 串行闸门） */
    private void closeDrawerAndPlay(final int index) {
        if (liveLayer != LL_DRAWER) return;
        liveLayer = LL_IDLE;
        handler.removeCallbacks(commitRunnable);
        commitScheduled = false;
        mPendingIndex = index;
        mDrawerScrim.animate().alpha(0f).setDuration(160)
                .setInterpolator(new AccelerateInterpolator(1.5f))
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (mDrawerScrim != null) mDrawerScrim.setVisibility(View.GONE);
                    }
                }).start();
        hideGlass(mDrawerGlass);
        mDrawerRoot.animate().alpha(0f).setDuration(160)
                .setInterpolator(new AccelerateInterpolator(1.5f))
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (mDrawerRoot != null) mDrawerRoot.setVisibility(View.GONE);
                        handler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                showBandChannel(index, false);
                                startChannel(index);
                            }
                        }, 10L);
                    }
                }).start();
    }

    private void commitGroup() {
        if (mLastTab < 0 || mLastTab >= mGroups.size()) return;
        mActiveGroup = mGroups.get(mLastTab);
        applyFilter();
        mAnchorCol = mFocusCol;
        mAnchorRow = 0;
        anchorValid = !mFiltered.isEmpty();
        clipAnchor();
        rebuildCells();
        paintTabs();
        paintCells();
        updateCount();
        updatePreview();
        gridScroll.scrollTo(0, 0);
        /* 内容 120ms alpha 闪一下，不做左右滑动 */
        gridList.animate().cancel();
        gridList.setAlpha(1f);
        gridList.animate().alpha(0.4f).setDuration(60)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (gridList != null) gridList.animate().alpha(1f).setDuration(60).start();
                    }
                }).start();
    }

    private void clipAnchor() {
        int n = mFiltered.size();
        if (n <= 0) {
            anchorValid = false;
            return;
        }
        int p = mAnchorRow * 2 + mAnchorCol;
        if (p >= n) {
            mAnchorRow = 0;
            mAnchorCol = Math.min(mAnchorCol, (n - 1) % 2);
        }
        anchorValid = true;
    }

    /* ---------------------------- 网格焦点 ---------------------------- */

    private void moveGrid(int dir) {
        int n = mFiltered.size();
        if (n <= 0) return;
        int p = pos();
        if (dir < 0) {
            if (mFocusRow == 0) {
                /* ▲ at row 0 → 分组栏；锚点固定在 (0, col) */
                mAnchorRow = 0;
                mAnchorCol = mFocusCol;
                anchorValid = true;
                tabFocused = true;
                mLastTab = Math.max(0, mGroups.indexOf(mActiveGroup));
                paintTabs();
                paintCells();
                followTabScroll();
                updatePreview();
                return;
            }
            setFocus(p - 2);
        } else {
            if (p + 2 >= n) {
                flashDead();
                return;
            }
            setFocus(p + 2);
        }
        tabFocused = false;
        mAnchorRow = mFocusRow;
        mAnchorCol = mFocusCol;
        anchorValid = true;
        paintCells();
        followScroll();
        updatePreview();
    }

    private void moveGridH(int dir) {
        int n = mFiltered.size();
        if (n <= 0) return;
        int p = pos();
        if (dir < 0) {
            if (p == 0) {           // CR-2：只有第 1 行第 1 列按 ◀ 才关抽屉
                closeDrawer(true);
                return;
            }
            setFocus(p - 1);
        } else {
            if (p >= n - 1) {
                flashDead();
                return;
            }
            setFocus(p + 1);
        }
        tabFocused = false;
        mAnchorRow = mFocusRow;
        mAnchorCol = mFocusCol;
        anchorValid = true;
        paintCells();
        followScroll();
        updatePreview();
    }

    /** 死位：不弹提示、不震动，只让焦点块呼吸一次（01 §3.4） */
    private void flashDead() {
        int p = pos();
        if (p < 0 || p >= cells.size()) return;
        final Cell c = cells.get(p);
        if (c.fillAlpha == 0) return;
        ValueAnimator a = ValueAnimator.ofInt(230, 165, 230);
        a.setDuration(90);
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator an) {
                c.fillAlpha = (Integer) an.getAnimatedValue();
                c.fill.setAlpha(c.fillAlpha);
            }
        });
        a.start();
    }

    private void followScroll() {
        if (gridScroll == null) return;
        int cellTop = mFocusRow * L(44);
        int cellBot = cellTop + L(40);
        int sy = gridScroll.getScrollY();
        int vh = L(304);
        int deadLo = sy + vh / 3;
        int deadHi = sy + vh * 2 / 3;
        if (cellTop >= deadLo && cellBot <= deadHi) return;   // 中部 1/3 死区不滚
        int target = targetScrollFor(mFocusRow);
        if (target == sy) return;
        smoothScrollY(target);
    }

    private void smoothScrollY(int target) {
        ValueAnimator a = ValueAnimator.ofInt(gridScroll.getScrollY(), target);
        a.setDuration(180);
        a.setInterpolator(new DecelerateInterpolator(3f));
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator an) {
                if (gridScroll != null) gridScroll.scrollTo(0, (Integer) an.getAnimatedValue());
            }
        });
        a.start();
    }

    /* ---------------------------- 换台（pending / commit） ---------------------------- */

    private void tuneBy(int dir, KeyEvent ev) {
        if (chName.isEmpty()) return;
        long t = ev == null ? 0L : ev.getEventTime();
        if (ev != null && ev.getRepeatCount() == 0) mRepeatAnchor = t;
        long el = ev == null ? 0L : (t - mRepeatAnchor);
        int step = el < 1000 ? 1 : el < 2200 ? 2 : el < 3600 ? 4 : 8;

        int next = stepPlayable(mPendingIndex, dir, step);
        if (next < 0) return;
        mPendingIndex = next;
        showBandChannel(next, true);
        cancelHideTimer();
        scheduleCommit();
    }

    private int stepPlayable(int from, int dir, int step) {
        int n = chUrl.size();
        if (n == 0) return -1;
        if (firstPlayable() < 0) return -1;
        int idx = from < 0 ? 0 : from;
        int moved = 0;
        int guard = 0;
        while (moved < step && guard++ < n * 4) {
            idx = ((idx + dir) % n + n) % n;
            if (isPlayable(idx)) moved++;
        }
        return idx;
    }

    private void scheduleCommit() {
        handler.removeCallbacks(commitRunnable);
        commitScheduled = true;
        handler.postDelayed(commitRunnable, 400);
    }

    private void commitPending() {
        commitScheduled = false;
        if (mPendingIndex != mPlayingIndex) {
            startChannel(mPendingIndex);
        }
    }

    /** OK / MENU / INFO / 数字键之前先把 pending 落定，消除 400ms 幽灵延迟（M5/M6） */
    private void flushPending() {
        if (!commitScheduled) return;
        handler.removeCallbacks(commitRunnable);
        commitPending();
    }

    private void flushPendingQuietly() {
        flushPending();
    }

    private static final String DEAD_URL = "http://127.0.0.1:1/dead.m3u8";

    private void startChannel(int index) {
        if (!isPlayable(index)) return;
        mPlayingIndex = index;
        mPendingIndex = index;
        liveIndex = index;
        if (player != null) {
            String playUrl = forceError ? DEAD_URL : chUrl.get(index);
            player.reload(playUrl, 0, true);
            /* 验收脚本靠这一行数「真正起播了几次」，用来验 400ms 合并窗口有没有写穿。
               只在真正交给播放器的地方打，不要打到 switchChannel / stepPending 上。 */
            android.util.Log.i("PossiLive", "startPlay num=" + (index + 1));
        }
        tuning = true;
        showBandChannel(index, false);
        renderChannel(index);           // 带「·  载入中」
        cancelHideTimer();
        startWatchdog(8000);
    }

    private void startWatchdog(int ms) {
        cancelWatchdog();
        handler.postDelayed(watchdogRunnable, ms);
    }

    private void cancelWatchdog() {
        handler.removeCallbacks(watchdogRunnable);
    }

    private void liveOnStateChanged(int state) {
        if (state == PossiPlayer.S_READY) {
            cancelWatchdog();
            tuning = false;
            if (bandMode == BAND_CHANNEL) {
                renderChannel(mPlayingIndex);
                if (debugPanel <= 0 && !digitActive && !exitArmed) startHideTimer(2000);
            } else if (bandMode == BAND_ERROR) {
                showBandChannel(mPlayingIndex, false);
                if (debugPanel <= 0) startHideTimer(2000);
            }
        }
    }

    private void liveOnError() {
        cancelWatchdog();
        tuning = false;
        if (bandMode == BAND_DIGIT) return;    // 数字输入中不打断
        showBandError(mPlayingIndex);
    }

    /* ---------------------------- 数字直选 ---------------------------- */

    private void handleDigit(int d) {
        if (d == 0 && !digitActive) return;     // 首位 0 忽略且不进入输入态
        if (!digitActive) {
            digitActive = true;
            digitBuf.setLength(0);
        }
        if (digitBuf.length() >= 3) digitBuf.setLength(0);   // 第 4 位：丢弃旧缓冲重开
        digitBuf.append((char) ('0' + d));
        resolveDigit();
        renderDigit();
        cancelDigitTimer();
        if (digitBuf.length() >= 3) {
            commitDigit();
            return;
        }
        handler.postDelayed(digitRunnable, 1500);
    }

    private void resolveDigit() {
        digitResolved = -1;
        if (digitBuf.length() == 0) return;
        int v;
        try {
            v = Integer.parseInt(digitBuf.toString());
        } catch (Throwable t) {
            return;
        }
        if (v >= 1 && v <= chUrl.size() && isPlayable(v - 1)) digitResolved = v - 1;
    }

    private void commitDigit() {
        cancelDigitTimer();
        if (!digitActive) return;
        digitActive = false;
        final int idx = digitResolved;
        if (idx < 0) {
            /* 输错不是系统错误：800ms 后整带淡出回 S0 */
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (bandMode == BAND_DIGIT) hideBand();
                }
            }, 800L);
            digitBuf.setLength(0);
            return;
        }
        mPendingIndex = idx;
        handler.removeCallbacks(commitRunnable);
        digitBuf.setLength(0);
        startChannel(idx);          // A4：0 延迟
    }

    private void cancelDigit(boolean hide) {
        cancelDigitTimer();
        digitActive = false;
        digitBuf.setLength(0);
        digitResolved = -1;
        if (hide && bandMode == BAND_DIGIT) hideBand();
    }

    private void cancelDigitTimer() {
        handler.removeCallbacks(digitRunnable);
    }

    /* ---------------------------- 退出确认 ---------------------------- */

    private void armExit() {
        prevBandMode = (bandMode == BAND_HINT) ? prevBandMode : bandMode;
        showBandHint();
        exitArmed = true;
        handler.removeCallbacks(exitRunnable);
        handler.postDelayed(exitRunnable, 2000L);
    }

    private void cancelExit() {
        if (!exitArmed) return;
        exitArmed = false;
        handler.removeCallbacks(exitRunnable);
    }

    /* ---------------------------- 源面板 ---------------------------- */

    private void buildSourcePanel(FrameLayout root) {
        mSourceDim = new View(this);
        mSourceDim.setBackgroundColor(0x00000000);   // 透明：与抽屉同款，玻璃面板浮在原画面上
        mSourceDim.setVisibility(View.GONE);
        root.addView(mSourceDim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        /* 源面板毛玻璃层：与面板同位（260,80,440,380），打开瞬间抓帧模糊铺底 */
        mSourceGlass = new android.widget.ImageView(this);
        mSourceGlass.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
        mSourceGlass.setVisibility(View.GONE);
        mSourceGlass.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), L(14));
            }
        });
        mSourceGlass.setClipToOutline(true);
        FrameLayout.LayoutParams lpsg = new FrameLayout.LayoutParams(L(440), L(380));
        lpsg.gravity = Gravity.LEFT | Gravity.TOP;
        lpsg.leftMargin = L(260);
        lpsg.topMargin = L(80);
        root.addView(mSourceGlass, lpsg);

        mSourcePanel = new LinearLayout(this);
        mSourcePanel.setOrientation(LinearLayout.VERTICAL);
        /* 面板自身透明（玻璃承载底色），只留 1dp 描边勾轮廓；圆角与玻璃一致 */
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x00000000);
        bg.setCornerRadius(L(14));
        bg.setStroke(L(1), L_LINE);
        mSourcePanel.setBackground(bg);
        mSourcePanel.setVisibility(View.GONE);
        FrameLayout.LayoutParams lpp = new FrameLayout.LayoutParams(L(440), L(380));
        lpp.gravity = Gravity.LEFT | Gravity.TOP;
        lpp.leftMargin = L(260);
        lpp.topMargin = L(80);
        root.addView(mSourcePanel, lpp);

        FrameLayout head = new FrameLayout(this);
        mSourcePanel.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, L(60)));

        TextView t = new TextView(this);
        t.setText("直播源");
        t.setTextColor(L_INK);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(20));
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        t.setIncludeFontPadding(false);
        t.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams lpt = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, L(28));
        lpt.leftMargin = L(20);
        lpt.topMargin = L(16);
        head.addView(t, lpt);

        final TextView cnt = new TextView(this);
        cnt.setText(String.valueOf(srcName.size()));
        cnt.setTextColor(L_INK4);
        cnt.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(13));
        cnt.setIncludeFontPadding(false);
        cnt.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams lpc = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, L(18));
        lpc.gravity = Gravity.RIGHT | Gravity.TOP;
        lpc.rightMargin = L(20);
        lpc.topMargin = L(20);
        head.addView(cnt, lpc);

        mSourcePanel.addView(hLine(L_LINE), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, L(1)));

        ScrollView sc = new ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        sc.setOverScrollMode(View.OVER_SCROLL_NEVER);
        mSourcePanel.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        srcBox = new LinearLayout(this);
        srcBox.setOrientation(LinearLayout.VERTICAL);
        srcBox.setPadding(0, L(4), 0, 0);
        sc.addView(srcBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void rebuildSourceRows() {
        if (srcBox == null) return;
        srcBox.removeAllViews();
        srcRowFills.clear();
        srcRowTexts.clear();
        srcRowChecks.clear();
        for (int i = 0; i < srcName.size(); i++) {
            final int idx = i;
            FrameLayout row = new FrameLayout(this);

            View fill = new View(this);
            GradientDrawable fg = new GradientDrawable();
            fg.setColor(L_FOCUS);
            fg.setCornerRadius(L(2));
            fill.setBackground(fg);
            fill.setVisibility(View.GONE);
            FrameLayout.LayoutParams lpf = new FrameLayout.LayoutParams(L(432), L(36));
            lpf.leftMargin = L(4);
            lpf.topMargin = L(4);
            row.addView(fill, lpf);

            TextView tv = new TextView(this);
            tv.setText(srcName.get(i));
            tv.setTextColor(L_INK2);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(16));
            tv.setIncludeFontPadding(false);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
            FrameLayout.LayoutParams lpt = new FrameLayout.LayoutParams(L(360), L(44));
            lpt.leftMargin = L(20);
            row.addView(tv, lpt);

            TextView ck = new TextView(this);
            ck.setText("✓");
            ck.setTextColor(L_INK);
            ck.setTextSize(TypedValue.COMPLEX_UNIT_PX, L(16));
            ck.setIncludeFontPadding(false);
            ck.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            FrameLayout.LayoutParams lpc = new FrameLayout.LayoutParams(L(24), L(44));
            lpc.gravity = Gravity.RIGHT;
            lpc.rightMargin = L(20);
            row.addView(ck, lpc);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (liveLayer != LL_SOURCE) return;
                    srcFocus = idx;
                    pickSourceRow(idx);
                }
            });

            srcBox.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, L(44)));
            srcRowFills.add(fill);
            srcRowTexts.add(tv);
            srcRowChecks.add(ck);
        }
        paintSourceRows();
    }

    private void paintSourceRows() {
        for (int i = 0; i < srcRowTexts.size(); i++) {
            boolean focused = liveLayer == LL_SOURCE && i == srcFocus;
            boolean current = i == srcIndex;
            srcRowFills.get(i).setVisibility(focused ? View.VISIBLE : View.GONE);
            TextView tv = srcRowTexts.get(i);
            tv.setTextColor(focused ? L_INK_INV : (current ? L_INK : L_INK2));
            tv.setTypeface(Typeface.DEFAULT, focused ? Typeface.BOLD : Typeface.NORMAL);
            srcRowChecks.get(i).setVisibility(current ? View.VISIBLE : View.INVISIBLE);
            srcRowChecks.get(i).setTextColor(focused ? L_INK_INV : L_INK);
        }
    }

    private void openSource() {
        if (srcName.size() <= 1) return;      // E3：单源时按键消费但不弹面板
        srcFromDrawer = (liveLayer == LL_DRAWER);
        cancelHideTimer();
        cancelDigit(true);
        cancelExit();
        srcFocus = Math.max(0, Math.min(srcName.size() - 1, srcIndex));
        liveLayer = LL_SOURCE;
        paintSourceRows();
        if (!srcFromDrawer) hideBandNow();
        applySourceGlass();
        mSourceDim.setVisibility(View.VISIBLE);
        mSourceDim.setAlpha(0f);
        mSourceDim.animate().alpha(1f).setDuration(180)
                .setInterpolator(new DecelerateInterpolator(2f)).start();
        mSourcePanel.setVisibility(View.VISIBLE);
        mSourcePanel.setAlpha(0f);
        mSourcePanel.setScaleX(0.97f);
        mSourcePanel.setScaleY(0.97f);
        mSourcePanel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180)
                .setInterpolator(new DecelerateInterpolator(2f)).start();
    }

    private void closeSource() {
        if (liveLayer != LL_SOURCE) return;
        liveLayer = srcFromDrawer ? LL_DRAWER : LL_IDLE;
        hideGlass(mSourceGlass);
        mSourceDim.animate().alpha(0f).setDuration(140)
                .setInterpolator(new AccelerateInterpolator(1.5f))
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (mSourceDim != null) mSourceDim.setVisibility(View.GONE);
                    }
                }).start();
        mSourcePanel.animate().alpha(0f).setDuration(140)
                .setInterpolator(new AccelerateInterpolator(1.5f))
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (mSourcePanel != null) mSourcePanel.setVisibility(View.GONE);
                    }
                }).start();
        paintSourceRows();
        paintTabs();
        paintCells();
    }

    private void moveSourceFocus(int d) {
        if (srcName.isEmpty()) return;
        srcFocus = Math.max(0, Math.min(srcName.size() - 1, srcFocus + d));
        paintSourceRows();
    }

    private void pickSourceRow(int index) {
        if (index == srcIndex) {
            closeSource();            // ※7：同源只关面板，不重启
            return;
        }
        Intent data = new Intent();
        data.putExtra(EXTRA_LIVE_SOURCE_INDEX, index);
        setResult(RESULT_OK, data);
        finish();
    }

    /* ---------------------------- 按键 ---------------------------- */

    private boolean liveKeyDispatch(KeyEvent e) {
        int k = e.getKeyCode();
        if (!isLiveKey(k)) return false;
        if (e.getAction() == KeyEvent.ACTION_UP) return true;   // K1：UP 只清理，不落逻辑
        return handleLiveKey(k, e);
    }

    private boolean isLiveKey(int k) {
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SETTINGS:
            case KeyEvent.KEYCODE_INFO:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                return true;
            default:
                return k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9;
        }
    }

    private boolean handleLiveKey(int keyCode, KeyEvent event) {
        int repeat = event == null ? 0 : event.getRepeatCount();
        boolean isRepeat = repeat > 0;
        mScrollPending = false;      // K6：滚动挂起绝不吞键

        /* 错误态的退出确认同样「任何非 BACK 键立即作废」 */
        if (errExitArmed && keyCode != KeyEvent.KEYCODE_BACK) {
            errExitArmed = false;
            handler.removeCallbacks(errExitRunnable);
            if (bandMode == BAND_ERROR) osdErrText.setText(ERR_TEXT);
        }

        /* 退出确认窗口：任何非 BACK 键立即作废（D5） */
        if (exitArmed && keyCode != KeyEvent.KEYCODE_BACK) {
            cancelExit();
            if (prevBandMode == BAND_ERROR) showBandError(mPlayingIndex);
            else if (prevBandMode == BAND_NONE) hideBand();
            else showBandChannel(mPlayingIndex, false);
        }

        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN: {
                int d = (keyCode == KeyEvent.KEYCODE_DPAD_UP
                        || keyCode == KeyEvent.KEYCODE_CHANNEL_UP) ? -1 : 1;
                if (liveLayer == LL_SOURCE) {
                    moveSourceFocus(d);
                    return true;
                }
                if (liveLayer == LL_DRAWER) {
                    if (tabFocused) {
                        if (d > 0) leaveTabToGrid();
                        return true;
                    }
                    if (d < 0 && mFocusRow == 0) {
                        moveGrid(-1);
                        return true;
                    }
                    moveGrid(d);
                    return true;
                }
                if (digitActive) cancelDigit(false);
                tuneBy(d, event);
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_LEFT: {
                if (liveLayer == LL_SOURCE) {
                    closeSource();
                    return true;
                }
                if (liveLayer == LL_DRAWER) {
                    if (tabFocused) {
                        if (mLastTab > 0) {
                            mLastTab--;
                            paintTabs();
                            followTabScroll();
                        }
                        return true;
                    }
                    moveGridH(-1);
                    return true;
                }
                cancelDigit(true);
                openDrawer();
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_RIGHT: {
                if (liveLayer == LL_SOURCE) return true;
                if (liveLayer == LL_DRAWER) {
                    if (tabFocused) {
                        if (mLastTab < mGroups.size() - 1) {
                            mLastTab++;
                            paintTabs();
                            followTabScroll();
                        }
                        return true;
                    }
                    moveGridH(1);
                    return true;
                }
                return true;         // S0/S1：消费无动作
            }
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER: {
                if (isRepeat) return true;   // K2
                if (liveLayer == LL_SOURCE) {
                    pickSourceRow(srcFocus);
                    return true;
                }
                if (liveLayer == LL_DRAWER) {
                    if (tabFocused) {
                        commitGroup();
                        return true;
                    }
                    int p = pos();
                    if (p < 0 || p >= mFiltered.size()) return true;
                    int idx = mFiltered.get(p);
                    if (!isPlayable(idx)) {
                        previewNoUrlFlash();     // E4/※5：不关抽屉
                        return true;
                    }
                    closeDrawerAndPlay(idx);
                    return true;
                }
                if (digitActive) {
                    commitDigit();
                    return true;
                }
                if (bandMode == BAND_ERROR) {
                    retryCurrentChannel();       // F4：OK = 重试当前台，不开源面板
                    return true;
                }
                flushPending();
                openDrawer();
                return true;
            }
            case KeyEvent.KEYCODE_BACK: {
                if (isRepeat) return true;       // K2
                if (liveLayer == LL_SOURCE) {
                    closeSource();
                    return true;
                }
                if (liveLayer == LL_DRAWER) {
                    closeDrawer(true);
                    return true;
                }
                if (digitActive) {
                    cancelDigit(true);           // 输错了想撤，不等于要退出
                    return true;
                }
                if (bandMode == BAND_ERROR) {
                    armErrorExit();              // F4：错误态 BACK 不计入常规退出确认
                    return true;
                }
                if (exitArmed) {
                    handler.removeCallbacks(exitRunnable);
                    finish();
                    return true;
                }
                armExit();
                return true;
            }
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SETTINGS: {
                if (isRepeat) return true;
                if (liveLayer == LL_SOURCE) {
                    closeSource();
                    return true;
                }
                if (srcName.size() <= 1) return true;
                flushPending();
                openSource();
                return true;
            }
            case KeyEvent.KEYCODE_INFO:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: {
                if (isRepeat) return true;
                if (liveLayer != LL_IDLE && liveLayer != LL_OSD) return true;
                cancelDigit(true);
                flushPending();
                showBandChannel(mPlayingIndex, false);
                if (debugPanel <= 0) startHideTimer(2000);
                return true;
            }
            default: {
                if (keyCode < KeyEvent.KEYCODE_0 || keyCode > KeyEvent.KEYCODE_9) return false;
                if (isRepeat) return true;       // K3：长按 8 不能输入 88
                if (liveLayer == LL_DRAWER || liveLayer == LL_SOURCE) return true;
                if (exitArmed) {
                    cancelExit();
                    hideBand();
                }
                handleDigit(keyCode - KeyEvent.KEYCODE_0);
                return true;
            }
        }
    }

    /** ▼ 从分组栏回网格：落回锚点（视觉 §3.4：不要重置到第 1 列） */
    private void leaveTabToGrid() {
        if (mFiltered.isEmpty()) return;
        clipAnchor();
        int p = mAnchorRow * 2 + mAnchorCol;
        if (p >= mFiltered.size()) p = 0;
        setFocus(p);
        tabFocused = false;
        paintTabs();
        paintCells();
        followScroll();
        updatePreview();
    }

    /* ---------------------------- 数据 ---------------------------- */

    /**
     * 直播频道表的三条注入通道，按可靠性排序。
     *
     * `adb shell am start --es possi.live '<JSON>'` 会把参数交给设备端 shell 再解析一次，
     * 频道名里的空格（"CCTV-5 体育"）必然被拆碎 —— 症状是"看着传进去了但解析失败"。
     * 所以优先走文件，其次 base64，最后才是原始串。
     *
     * path 规则：绝对路径直接用；相对路径按应用私有目录（getFilesDir）解析，
     * 因为 Android 11+ 的分区存储下 /sdcard 下的自定义目录读不到。
     */
    private String readLiveJson() {
        String p = getIntent().getStringExtra("possi.live.path");
        if (p != null && !p.isEmpty()) {
            try {
                /* 相对路径按应用私有目录解析；"files/xxx" 这种写法要剥掉前缀，
                   否则会拼成 files/files/xxx（验收脚本最容易踩的一个坑） */
                String rel = p.startsWith("files/") ? p.substring(6) : p;
                java.io.File f = p.charAt(0) == '/' ? new java.io.File(p) : new java.io.File(getFilesDir(), rel);
                if (f.exists()) {
                    java.io.FileInputStream in = new java.io.FileInputStream(f);
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    in.close();
                    return new String(bo.toByteArray(), "UTF-8");
                }
                android.util.Log.w("PossiLive", "fixture not found: " + f.getAbsolutePath());
            } catch (Throwable e) {
                android.util.Log.w("PossiLive", "fixture read fail: " + e);
            }
        }
        String b64 = getIntent().getStringExtra("possi.live.b64");
        if (b64 != null && !b64.isEmpty()) {
            try {
                return new String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), "UTF-8");
            } catch (Throwable e) {
                android.util.Log.w("PossiLive", "fixture b64 fail: " + e);
            }
        }
        return getIntent().getStringExtra(EXTRA_LIVE);
    }

    private boolean parseLive(String json) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(json);
            liveIndex = o.optInt("index", 0);
            srcIndex = Math.max(0, o.optInt("sourceIndex", 0));
            org.json.JSONArray chs = o.optJSONArray("channels");
            if (chs != null) {
                for (int i = 0; i < chs.length(); i++) {
                    org.json.JSONObject c = chs.optJSONObject(i);
                    if (c == null) continue;
                    /* 无地址的台也要保留：网格里照常显示（E4），只有换台序列跳过它 */
                    chUrl.add(c.optString("url", ""));
                    chName.add(c.optString("name", "频道 " + (i + 1)));
                    chGroup.add(c.optString("group", ""));
                    chLogo.add(c.optString("logo", ""));
                }
            }
            org.json.JSONArray srcs = o.optJSONArray("sources");
            if (srcs != null) {
                for (int i = 0; i < srcs.length(); i++) {
                    org.json.JSONObject s = srcs.optJSONObject(i);
                    if (s == null) continue;
                    srcName.add(s.optString("name", "源 " + (i + 1)));
                    srcKey.add(s.optString("key", ""));
                }
            }
            org.json.JSONArray gs = o.optJSONArray("groups");
            for (int i = 0; gs != null && i < gs.length(); i++) {
                String g = gs.optString(i, "").trim();
                if (!g.isEmpty()) declaredGroups.add(g);
            }
            if (srcIndex >= srcName.size()) srcIndex = 0;
            return chName.size() > 0;
        } catch (Throwable e) {
            android.util.Log.w("PossiLive", "fixture parse fail: " + e);
            return false;
        }
    }

    /* ============================ 继续观看 / 工具 ============================ */

    private void saveResume() {
        if (liveMode || player == null || mediaUrl.isEmpty()) return;
        try {
            long pos = player.position();
            long dur = player.duration();
            if (dur <= 0) return;
            String id = String.valueOf((mediaTitle + "|" + mediaUrl).hashCode());
            android.content.SharedPreferences sp =
                    getSharedPreferences(MainActivity.PREFS_RESUME, MODE_PRIVATE);
            org.json.JSONArray arr = new org.json.JSONArray(sp.getString("list", "[]"));
            org.json.JSONArray out = new org.json.JSONArray();
            boolean finished = pos > dur - 90000L || pos > dur * 0.97;
            if (!finished && pos > 30000L) {
                org.json.JSONObject it = new org.json.JSONObject();
                it.put("id", id);
                it.put("title", mediaTitle);
                it.put("url", mediaUrl);
                it.put("pos", pos);
                it.put("dur", dur);
                String rp = resumePosterValue();
                if (!rp.isEmpty()) it.put("poster", rp);
                /* 请求头一并存下：详情页预览窗要用这条记录的原地址续播，
                   不少 m3u8 少了 Referer / Cookie 就 403，只存地址等于播不出来 */
                if (!mediaHeaders.isEmpty()) it.put("header", mediaHeaders);
                /* 集名 + 线路：详情页预览窗要按「同一集」重新解析地址再 seek，
                   直链本身带时效签名，过几天就过期了 */
                if (!mediaEpName.isEmpty()) it.put("epName", mediaEpName);
                if (!mediaLineFrom.isEmpty()) it.put("from", mediaLineFrom);
                it.put("at", System.currentTimeMillis());
                out.put(it);
            }
            int kept = 0;
            for (int i = 0; i < arr.length() && kept < 19; i++) {
                org.json.JSONObject it = arr.optJSONObject(i);
                if (it == null) continue;
                if (id.equals(it.optString("id", ""))) continue;
                out.put(it);
                kept++;
            }
            sp.edit().putString("list", out.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    /** R_STEP 行按左右调档：方向由 panelDir 带进来 */
    private int stepVal(int cur, int n) {
        return cycle(cur, n, panelDir);
    }

    private int cycle(int cur, int n, int dir) {
        if (n <= 1) return 0;
        int v = cur + dir;
        if (v < 0) v = n - 1;
        if (v >= n) v = 0;
        return v;
    }

    /** 聚焦胶囊背景：圆角半径按控件实际高度钳到不超过 height/2，杜绝平边/缺底 */
    private GradientDrawable pillBg(int fill, View v) {
        float r = dp(18);
        int h = v != null ? v.getHeight() : 0;
        if (h > 0 && r > h / 2f) r = h / 2f;
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(r);
        return d;
    }

    private GradientDrawable cardBg(int fill, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private GradientDrawable cardBg(int fill, int radiusDp, int strokeDp, int strokeColor) {
        GradientDrawable d = cardBg(fill, radiusDp);
        d.setStroke(dp(strokeDp), strokeColor);
        return d;
    }

    /** 玻璃面板：竖向渐变 + 细描边 + 圆角。浮层底栏 / 简介卡共用 */
    private GradientDrawable glassBg(int topColor, int bottomColor, int radiusDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{topColor, bottomColor});
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), strokeColor);
        return d;
    }

    /** 白色半透磨砂玻璃（弹窗统一皮）：上层近实白、往下渐透，暗画面上像磨砂，
        亮画面也不糊字；一圈白描边是玻璃的「棱」。Android 8 没有系统模糊，
        用高透白渐变模拟磨砂质感，文字一律用深墨色保证对比度 */
    private GradientDrawable frostBg(int radiusDp) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xEFFFFFFF, 0xD9F2F4F8});
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), 0x66FFFFFF);
        return d;
    }

    /** 深玻璃（播放器弹窗统一皮）：近黑半透、上浅下深、一圈 1dp 白描边。
        渐变方向跟画面一致（上亮下暗）—— 玻璃的厚度感全靠这条渐变，
        纯色版本在亮画面上会像一块「挖掉的黑洞」。
        最上层 alpha 只到 E0：还能透出一点画面，但不至于让字压在亮画面上失读。 */
    private GradientDrawable glassBg(int radiusDp) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xF016171B, 0xE60D0E11});
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), 0x29FFFFFF);
        return d;
    }

    /** 弹窗玻璃薄皮：只留一层很淡的渐变 + 一圈白描边，好让下面的毛玻璃快照透上来。
        真正的「磨砂 + 压暗」在 mPopoverGlass（压暗 60%），这一层再压 94% 黑就白做了 */
    private GradientDrawable popoverGlassBg(int radiusDp) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x3D16171B, 0x260D0E11});
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), 0x40FFFFFF);
        return d;
    }

    /** 主强调色（跟主界面同一个柠檬绿）：只在最重要的那颗按钮上用 */
    private GradientDrawable limeBg(int radiusDp) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xFFB8FF4E, 0xFF6BE02C});
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String msg) {
        PossiToast.show(this, msg);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) goFullscreen();
    }

    private void goFullscreen() {
        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    protected void onPause() {
        super.onPause();
        /* 从详情页过来、按返回缩回小窗：播放器要原样交回去，
           这里先别暂停，等小窗接住继续播，声音/进度都不中断 */
        boolean handingBack = isFinishing() && fromDetail && !liveMode;
        if (player != null && !handingBack) player.pause();
    }

    @Override
    protected void onStop() {
        saveResume();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        finishing = true;
        handler.removeCallbacksAndMessages(null);
        if (danmakuView != null) {
            danmakuView.release();
            danmakuView = null;
        }
        if (playerView != null) playerView.setPlayer(null);
        /* 从详情页点进来的点播，按返回不是要「停」，而是要「缩回左上角」：
           把正在播的这个播放器实例直接交给主页面小窗接着播，
           同一进程、同一个 ExoPlayer，画面和声音都不用重新拉流。
           内核不是 EXO（IJK 传不过去）或已经播完则交给页面按进度重新起播。 */
        boolean errored = errorCard != null && errorCard.getVisibility() == View.VISIBLE;
        if (isFinishing() && fromDetail && !liveMode && player != null
                && player.kernel() == PossiPlayer.KERNEL_EXO
                && player.state() != PossiPlayer.S_ENDED
                && !errored) {
            try {
                androidx.media3.exoplayer.ExoPlayer handed =
                        ((ExoPlayerCore) player).detachForHandoff();
                if (handed != null) MainActivity.offerHandoff(handed);
            } catch (Throwable ignored) {
            }
        }
        if (player != null) {
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        super.onDestroy();
    }
}
