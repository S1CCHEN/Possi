package com.possi.tvbox;

import android.content.Context;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;

import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.ui.PlayerView;

import java.io.File;
import java.util.List;
import java.util.Map;

import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/**
 * PossiPlayer 的 IJK（bilibili ijkplayer / FFmpeg）实现。
 *
 * 定位：兜底内核。FFmpeg 不查芯片能力表，4K H.264 这类 EXO 直接拒绝的片源
 * 也能出画面（软解，机器弱时可能卡顿，但「能播」优先）。
 * mediacodec 开关跟随解码模式：自动/硬解 = 开（能硬就硬，硬不动自动落软解），
 * 软解 = 关（纯 FFmpeg，规避个别机器 MediaCodec 的花屏 / 绿屏）。
 *
 * IJK 侧不做音轨 / 字幕轨切换、外挂字幕、画质档位（supportsTracks() = false）。
 */
public class IjkPlayerCore implements PossiPlayer {

    private final Context ctx;
    private final android.view.SurfaceView surfaceView;
    private final boolean hardware;

    private IjkMediaPlayer mp;
    private Listener listener;
    private android.view.SurfaceHolder holder;
    private int state = S_IDLE;
    private boolean playWhenReady = true;
    private float speed = 1f;
    /** 已经下发到 native 的倍速；1x 时不要无谓调用 setSpeed（会拉起 soundtouch 重采样链） */
    private float appliedSpeed = 1f;
    private float volume = 1f;
    private int bufferedPct;
    private boolean prepared;
    /** prepare 完成前收到的 seekTo（续播位置 / 起播前快进）：FFmpeg 会直接丢掉，先存着等 onPrepared 落地 */
    private long pendingSeekMs = -1;
    /** Surface 还没就绪时先把 prepareAsync 挂住，等 surfaceCreated 再发 */
    private boolean pendingPrepare;
    private final MediaInfo info = new MediaInfo();

    /**
     * @param sv IJK 专用的 SurfaceView。必须用 SurfaceView 而不是 media3 PlayerView 里的 TextureView：
     *           实测（极米 Android 8.0 / armeabi-v7a）硬解 4K 时 IJK 能解出帧（onVideoSizeChanged
     *           3840x2160、onPrepared 都正常、时间码在走），但 TextureView 那条路画面全黑。
     */
    public IjkPlayerCore(Context ctx, android.view.SurfaceView sv, boolean hardware) {
        this.ctx = ctx;
        this.surfaceView = sv;
        this.hardware = hardware;
    }

    /** 探测 so 是否能加载起来（AAR 没打进包 / ABI 不对时返回 false，上层回退 EXO） */
    public static boolean available() {
        try {
            IjkMediaPlayer.loadLibrariesOnce(null);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private IjkMediaPlayer build(String url, Map<String, String> headers) throws java.io.IOException {
        IjkMediaPlayer p = new IjkMediaPlayer();

        /* 起播参数对齐影视仓（TVBox）实测流畅的配置：
           - skip_loop_filter=48：软解时跳过全部环路滤波，解码速度大幅提升（画质几乎无损）
           - fflags=fastseek + enable-accurate-seek=0：seek 秒到位（牺牲一点精度）
           - overlay-format=YV12：软解输出走 YV12，省掉 RGB 转换
           - framedrop=1：跟不上就丢帧，宁可掉帧不许卡死
           - soundtouch=1：倍速不变调
           - mediacodec-hevc=1：H.265 也走硬解
           - dns_cache_timeout：DNS 缓存 10 分钟，起播少一次解析 */
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "start-on-prepared", 0);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec", hardware ? 1 : 0);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-auto-rotate", hardware ? 1 : 0);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-handle-resolution-change",
                hardware ? 1 : 0);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-hevc", hardware ? 1 : 0);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "opensles", 0);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "framedrop", 1);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "soundtouch", 1);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "overlay-format", 842225234L);
        /* seek 快先于准：inaccurate seek 起播/拖动都快很多 */
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "enable-accurate-seek", 0);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_loop_filter", 48);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "reconnect", 1);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "fflags", "fastseek");
        /* 原来这里是 0（照着影视仓参数抄的）。但 0 等于告诉 FFmpeg「这个 HTTP 源不支持
           Range 请求」，demuxer 于是判定整条流不可 seek：快进 / 续播发的 seekTo 被静默丢掉，
           表现出来就是「拖到 20 分，加载一会儿还在原位置播」。真正的 HTTP 源基本都支持
           Range，打开它 seek 才真的生效，中途重取数据也能按字节定位，少一次从头重连。 */
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "http-detect-range-support", 1);
        /* 中途断流（片源分片超时 / CDN 抖动）扛一下：流式源也重连，最多等 5 秒再判失败。
           原来只有 reconnect=1，只对「一开始连不上」有效，播到一半掉流就直接卡住。 */
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "reconnect_streamed", 1);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "reconnect_delay_max", 5);
        /* 缓冲期先攒数据再往外吐，避免「播两秒、卡一秒」的锯齿 */
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "packet-buffering", 1);
        /* 起播探测别磨蹭：probesize 512KB / analyzemaxduration 100ms（只有 0.1 秒，不是会让
           prepare 死等的几十秒），让 IJK 兜底路径也能快点出第一帧 */
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "probesize", 524288);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "analyzemaxduration", 100);
        p.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "dns_cache_timeout", 600000000L);
        /* 注意：不要动 probesize / analyzemaxduration / max-buffer-size 到几十秒级。
           实测（2026-10-29 真机）给 analyzemaxduration 设几十秒会让 IJK 死等数据，
           prepare 永不返回（表现就是纯黑屏）；影视仓那套参数本来就没这三项。 */

        /* IJK 的 FFmpeg 原生栈：https 直接拉会报 -10000（老版 FFmpeg 没编 TLS / 验签过不了），
           自定义请求头也只在首跳生效；统一改走本机 /relay HTTP 中继：
           Java 侧拉上游（HTTPS 证书、重定向、Range、Referer/Cookie、DoH 都能用），
           m3u8 会被改写成每个分片继续走中继。http 源在未开 DoH 时保持直连，少一跳。 */
        Map<String, String> hh = headers;
        String realUrl = ProxyServer.mediaRelayUrl(url, hh, false);
        boolean relayed = realUrl != null && !realUrl.equals(url);
        if (relayed) {
            dbg("relay " + realUrl);
            p.setDataSource(realUrl);
        } else if (hh != null && !hh.isEmpty()) {
            p.setDataSource(url, hh);
        } else {
            p.setDataSource(url);
        }
        return p;
    }

    /** 调试：和 PlayerActivity 共用 files/ijkdbg.txt，定位 IJK 起播卡点 */
    private void dbg(String msg) {
        try {
            java.io.FileWriter fw = new java.io.FileWriter(
                    new java.io.File(ctx.getFilesDir(), "ijkdbg.txt"), true);
            fw.append("[IJK] ").append(msg).append('\n');
            fw.close();
        } catch (Throwable ignored) {
        }
    }

    /** 把播放画面挂到 PlayerView 的 TextureView 上 */
    /** 把播放画面挂到 IJK 专用的 SurfaceView 上（硬解必须走 SurfaceView，TextureView 实测黑屏） */
    public void attachSurface() {
        if (surfaceView == null) {
            dbg("attachSurface: surfaceView is null");
            return;
        }
        holder = surfaceView.getHolder();
        holder.addCallback(new android.view.SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(android.view.SurfaceHolder h) {
                dbg("surfaceCreated valid=" + h.getSurface().isValid());
                if (mp != null) {
                    try {
                        mp.setDisplay(h);
                        dbg("setDisplay OK (created)");
                    } catch (Throwable t) {
                        dbg("setDisplay FAILED " + t);
                    }
                }
                if (pendingPrepare && mp != null) {
                    pendingPrepare = false;
                    startPrepare();
                }
            }

            @Override
            public void surfaceChanged(android.view.SurfaceHolder h, int format, int w, int hh) {
                dbg("surfaceChanged " + w + "x" + hh);
                if (mp != null) {
                    try {
                        mp.setDisplay(h);
                    } catch (Throwable ignored) {
                    }
                }
            }

            @Override
            public void surfaceDestroyed(android.view.SurfaceHolder h) {
                dbg("surfaceDestroyed");
                if (mp != null) {
                    try {
                        mp.setDisplay(null);
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
        /* SurfaceView 已经可见时 surfaceCreated 不会再回调，直接绑一次 */
        android.view.Surface s = holder.getSurface();
        dbg("attachSurface surfaceValid=" + (s != null && s.isValid()));
        if (s != null && s.isValid() && mp != null) {
            try {
                mp.setDisplay(holder);
                dbg("setDisplay OK (immediate)");
            } catch (Throwable t) {
                dbg("setDisplay FAILED " + t);
            }
        }
    }

    private void bindSurface() {
        if (mp == null || holder == null) return;
        try {
            android.view.Surface s = holder.getSurface();
            if (s != null && s.isValid()) {
                mp.setDisplay(holder);
                dbg("bindSurface setDisplay OK");
            } else {
                dbg("bindSurface waiting surface");
            }
        } catch (Throwable t) {
            dbg("bindSurface FAILED " + t);
        }
    }
    public void prepare(String url, Map<String, String> headers, long resumeMs, boolean play,
                        List<File> extSubs, List<String> extSubNames) {
        releasePlayer();
        state = S_IDLE;
        prepared = false;
        pendingSeekMs = -1;
        pendingPrepare = false;
        bufferedPct = 0;
        appliedSpeed = 1f;
        playWhenReady = play;

        try {
            mp = build(url, headers);
            dbg("built ok hw=" + hardware);
        } catch (Throwable t) {
            dbg("build FAILED " + t);
            if (listener != null) {
                listener.onError("IJK_SET_DATASOURCE_FAILED",
                        t == null ? "" : String.valueOf(t), false);
            }
            return;
        }

        mp.setOnPreparedListener(new IMediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(IMediaPlayer i) {
                dbg("onPrepared");
                prepared = true;
                state = S_READY;
                parseMeta();
                /* prepare 之前的 seek（续播 / 起播前快进）在这里才真正落地，否则从头播 */
                if (pendingSeekMs >= 0) {
                    long t = pendingSeekMs;
                    pendingSeekMs = -1;
                    dbg("apply pending seek " + t);
                    try { mp.seekTo(t); } catch (Throwable ignored) { }
                }
                if (playWhenReady) {
                    try { mp.start(); } catch (Throwable ignored) { }
                }
                if (listener != null) listener.onStateChanged(S_READY);
            }
        });
        mp.setOnInfoListener(new IMediaPlayer.OnInfoListener() {
            @Override
            public boolean onInfo(IMediaPlayer i, int what, int extra) {
                dbg("onInfo what=" + what + " extra=" + extra);
                int ns = -1;
                if (what == IMediaPlayer.MEDIA_INFO_BUFFERING_START) ns = S_BUFFERING;
                else if (what == IMediaPlayer.MEDIA_INFO_BUFFERING_END
                        || what == IMediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) ns = S_READY;
                if (ns >= 0 && ns != state) {
                    state = ns;
                    if (listener != null) listener.onStateChanged(ns);
                }
                return false;
            }
        });
        mp.setOnCompletionListener(new IMediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(IMediaPlayer i) {
                dbg("onCompletion");
                state = S_ENDED;
                if (listener != null) listener.onStateChanged(S_ENDED);
            }
        });
        mp.setOnErrorListener(new IMediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(IMediaPlayer i, int what, int extra) {
                dbg("onError what=" + what + " extra=" + extra);
                state = S_IDLE;
                if (listener != null) {
                    listener.onError("IJK_ERROR_" + what + "/" + extra,
                            "IJK 内核播放失败（what=" + what + " extra=" + extra + "）", false);
                }
                return true;
            }
        });
        mp.setOnVideoSizeChangedListener(new IMediaPlayer.OnVideoSizeChangedListener() {
            @Override
            public void onVideoSizeChanged(IMediaPlayer i, int w, int h,
                                           int sarNum, int sarDen) {
                int vw = w, vh = h;
                if (sarNum > 0 && sarDen > 0 && sarNum != sarDen) {
                    vw = Math.round(w * ((float) sarNum / (float) sarDen));
                }
                dbg("onVideoSizeChanged " + vw + "x" + vh);
                info.w = vw;
                info.h = vh;
                parseMeta();
                if (listener != null) listener.onVideoSizeChanged(vw, vh);
            }
        });
        mp.setOnBufferingUpdateListener(new IMediaPlayer.OnBufferingUpdateListener() {
            @Override
            public void onBufferingUpdate(IMediaPlayer i, int percent) {
                bufferedPct = percent;
            }
        });

        attachSurface();
        bindSurface();
        /* Surface 还没准备好就 prepareAsync，FFmpeg 会直接吐 IJK_ERROR -10000
           （=播放器还没来得及挂上显示面）。上一条片子的 SurfaceView 正在销毁、
           新的还没创建出来的那几十毫秒最容易撞上，先挂住，等 surfaceCreated 再起播。 */
        if (holder != null && holder.getSurface() != null && holder.getSurface().isValid()) {
            startPrepare();
        } else {
            pendingPrepare = true;
            dbg("surface not ready, defer prepareAsync");
        }
        if (resumeMs > 0) seekTo(resumeMs);
        if (Math.abs(speed - 1f) > 0.001f) {
            appliedSpeed = -1f;
            setSpeed(speed);
        }
        setVolume(volume);
    }

    /** 真正把 prepareAsync 发出去（Surface 就绪时调用） */
    private void startPrepare() {
        if (mp == null) return;
        dbg("calling prepareAsync");
        try {
            mp.prepareAsync();
        } catch (Throwable t) {
            dbg("prepareAsync FAILED " + t);
            if (listener != null) {
                listener.onError("IJK_PREPARE_FAILED",
                        t == null ? "" : String.valueOf(t), false);
            }
        }
    }

    /** 从 IjkMediaMeta 的流列表里抠编码 / 分辨率 / 帧率 / 音频参数 */
    private void parseMeta() {
        try {
            tv.danmaku.ijk.media.player.IjkMediaMeta meta =
                    tv.danmaku.ijk.media.player.IjkMediaMeta.parse(mp.getMediaMeta());
            if (meta == null || meta.mStreams == null) return;
            for (int i = 0; i < meta.mStreams.size(); i++) {
                tv.danmaku.ijk.media.player.IjkMediaMeta.IjkStreamMeta sm = meta.mStreams.get(i);
                if (sm == null) continue;
                String type = sm.mType == null ? "" : sm.mType;
                if (type.contains("video")) {
                    info.videoCodec = safe(info.videoCodec, safe(sm.mCodecName, null));
                    if (sm.mWidth > 0) info.w = sm.mWidth;
                    if (sm.mHeight > 0) info.h = sm.mHeight;
                    if (sm.mFpsDen > 0) info.fps = (float) sm.mFpsNum / (float) sm.mFpsDen;
                } else if (type.contains("audio")) {
                    info.audioCodec = safe(info.audioCodec, safe(sm.mCodecName, null));
                    if (sm.mSampleRate > 0) info.sampleRate = sm.mSampleRate;
                    info.channels = Math.max(1, Long.bitCount(sm.mChannelLayout));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static String safe(String a, String b) {
        if (a != null && !a.trim().isEmpty()) return a.trim();
        if (b != null && !b.trim().isEmpty()) return b.trim();
        return "";
    }

    @Override
    public void reload(String url, long pos, boolean play) {
        prepare(url, null, pos, play, null, null);
    }

    @Override
    public int kernel() { return KERNEL_IJK; }

    @Override
    public boolean supportsTracks() { return false; }

    @Override
    public void setListener(Listener l) { this.listener = l; }

    @Override
    public int state() { return state; }

    @Override
    public boolean isPlaying() {
        try {
            return mp != null && mp.isPlaying();
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public boolean playWhenReady() { return playWhenReady; }

    @Override
    public void setPlayWhenReady(boolean b) {
        playWhenReady = b;
        if (mp == null || !prepared) return;
        try {
            if (b) {
                if (!mp.isPlaying()) mp.start();
            } else {
                if (mp.isPlaying()) mp.pause();
            }
        } catch (Throwable ignored) { }
    }

    @Override
    public long position() {
        try {
            return mp == null ? 0L : Math.max(0L, mp.getCurrentPosition());
        } catch (Throwable t) {
            return 0L;
        }
    }

    @Override
    public long duration() {
        try {
            return mp == null ? 0L : mp.getDuration();
        } catch (Throwable t) {
            return 0L;
        }
    }

    @Override
    public long bufferedPosition() {
        long d = duration();
        return d > 0 ? d * Math.min(100, Math.max(0, bufferedPct)) / 100L : 0L;
    }

    @Override
    public void seekTo(long ms) {
        if (ms < 0) ms = 0;
        /* prepare 没结束（或播放器还没建出来）时 mp.seekTo 会被 FFmpeg 直接丢掉，
           这就是「续播位置不对 / 刚起播就快进无效」的来源 —— 先记账，onPrepared 再落地。 */
        if (mp == null || !prepared) {
            pendingSeekMs = ms;
            dbg("seek deferred to " + ms);
            return;
        }
        try {
            mp.seekTo(ms);
        } catch (Throwable ignored) { }
    }

    @Override
    public void play() { setPlayWhenReady(true); }

    @Override
    public void pause() { setPlayWhenReady(false); }

    @Override
    public void setSpeed(float f) {
        speed = f;
        /* commonStartTail 每次起播都会无条件调一次 setSpeed(1f)。IJK 的 setSpeed
           会初始化 SoundTouch 变速重采样，1x 也走一遍容易让音画不同步 / 掉帧；
           只有倍速真的变了才下发 native。 */
        if (mp == null || android.os.Build.VERSION.SDK_INT < 23) return;
        if (Math.abs(f - appliedSpeed) < 0.001f) return;
        try {
            mp.setSpeed(f);
            appliedSpeed = f;
        } catch (Throwable ignored) { }
    }

    @Override
    public void setVolume(float v) {
        volume = v;
        try {
            if (mp != null) mp.setVolume(v, v);
        } catch (Throwable ignored) { }
    }

    @Override
    public MediaInfo info() { return info; }

    private void releasePlayer() {
        if (mp != null) {
            try { mp.stop(); } catch (Throwable ignored) { }
            try { mp.release(); } catch (Throwable ignored) { }
            mp = null;
        }
    }

    @Override
    public void release() {
        releasePlayer();
        holder = null;
    }

    /** 音轨 / 字幕面板在 IJK 内核下不可用：给空轨道 + 原样参数 */
    public Tracks currentTracks() {
        return new Tracks(new java.util.ArrayList<Tracks.Group>());
    }

    public TrackSelectionParameters trackSelectionParameters() {
        try {
            return TrackSelectionParameters.getDefaults(ctx);
        } catch (Throwable t) {
            return TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT;
        }
    }

    public void setTrackSelectionParameters(TrackSelectionParameters p) { /* IJK 不支持 */ }
}
