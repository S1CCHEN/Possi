package com.possi.tvbox;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * Possi · 播放内核抽象。
 *
 * PlayerActivity 只认这个接口，底下可以挂两种内核：
 *   ExoPlayerCore —— Media3/EXO：能力表严格、音轨字幕完善、画质档位可用；
 *   IjkPlayerCore —— bilibili IjkPlayer（FFmpeg）：不查能力表，
 *                    4K H.264 这类「芯片说解不动」的片源靠软解硬扛（影视仓同款路数）。
 *
 * 约定：
 *   duration() <= 0 一律视为「时长未知」（直播流），上层据此切 LIVE 展示；
 *   状态常量与 Media3 的 Player.STATE_* 一一对应，方便两边互译。
 */
public interface PossiPlayer {

    int KERNEL_EXO = 0;
    int KERNEL_IJK = 1;

    /* 与 androidx.media3.common.Player.STATE_* 对齐 */
    int S_IDLE = 0;
    int S_BUFFERING = 1;
    int S_READY = 2;
    int S_ENDED = 3;

    /** 内核给上层的回调；全部在主线程 */
    interface Listener {
        void onStateChanged(int state);
        void onIsPlayingChanged(boolean playing);
        /** IJK 内核下 applyScale 需要手动喂宽高比，所以把尺寸带出来 */
        void onVideoSizeChanged(int w, int h);
        /** EXO：onTracksChanged；IJK 不产生此回调 */
        void onTracksChanged();
        void onError(String codeName, String message, boolean decodeError);
    }

    /** 顶栏 / 媒体信息卡要展示的解码产物信息 */
    class MediaInfo {
        public String videoCodec = "";
        public int w, h;
        public float fps;
        public String audioCodec = "";
        public int channels, sampleRate;

        public boolean hasVideo() { return w > 0 && h > 0; }
    }

    int kernel();

    /** EXO true；IJK 暂不支持音轨/字幕轨切换 */
    boolean supportsTracks();

    void setListener(Listener l);

    /**
     * 起播（同一内核实例重复调用 = 换片源）。
     * @param extSubs 外挂字幕文件（仅 EXO 生效；传 null/空 = 无）
     */
    void prepare(String url, Map<String, String> headers, long resumeMs, boolean play,
                 List<File> extSubs, List<String> extSubNames);

    /** 外挂字幕变化 / 直播换台：同地址重建，位置和播放态带过去 */
    void reload(String url, long pos, boolean play);

    int state();
    boolean isPlaying();
    boolean playWhenReady();
    void setPlayWhenReady(boolean b);

    long position();
    /** 时长未知（直播）返回 <= 0 */
    long duration();
    long bufferedPosition();

    void seekTo(long ms);
    void play();
    void pause();
    void setSpeed(float f);
    void setVolume(float v);

    MediaInfo info();

    /* ---- 轨道相关：仅 EXO 有真实现，IJK 给空轨道 / 原样参数（面板侧用 supportsTracks 拦） ---- */

    androidx.media3.common.Tracks currentTracks();

    androidx.media3.common.TrackSelectionParameters trackSelectionParameters();

    void setTrackSelectionParameters(androidx.media3.common.TrackSelectionParameters p);

    void release();
}
