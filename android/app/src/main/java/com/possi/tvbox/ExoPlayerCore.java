package com.possi.tvbox;

import android.content.Context;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.ui.PlayerView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * PossiPlayer 的 EXO（Media3）实现：原有 startPlayback 逻辑原样搬进来，
 * 能力表严格但音轨 / 字幕 / 画质档位功能最全。
 */
public class ExoPlayerCore implements PossiPlayer {

    private final Context ctx;
    private final PlayerView playerView;
    private final int qualityIdx;
    private final int bufferSec;
    private final int decodeIdx;

    private ExoPlayer player;
    private Listener listener;
    private List<File> extSubs = new ArrayList<>();
    private List<String> extSubNames = new ArrayList<>();
    private float speed = 1f;
    private float volume = 1f;
    private boolean playWhenReady = true;
    private final MediaInfo info = new MediaInfo();
    /** 挂在这个 ExoPlayer 上的监听：交棒/释放时要摘掉，不能越叠越多 */
    private Player.Listener attachedListener;

    public ExoPlayerCore(Context ctx, PlayerView playerView,
                         int qualityIdx, int bufferSec, int decodeIdx) {
        this.ctx = ctx;
        this.playerView = playerView;
        this.qualityIdx = qualityIdx;
        this.bufferSec = bufferSec;
        this.decodeIdx = decodeIdx;
    }

    private ExoPlayer build(String url, Map<String, String> props) {
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setDefaultRequestProperties(props)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(20000);

        /* 磁盘缓存：看过的分片落盘（上限 512MB，LRU 淘汰），弱网/回看/拖动时少重新拉流。
           开关在设置 · 高级 · 视频缓存；关掉时直接走上游，不落盘。 */
        DataSource.Factory upstream = MediaCache.enabled(ctx) ? MediaCache.wrap(ctx, http) : http;

        DefaultRenderersFactory renderers = new DefaultRenderersFactory(ctx)
                .setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER);
        if (decodeIdx == 2) {
            renderers.setMediaCodecSelector(
                    androidx.media3.exoplayer.mediacodec.MediaCodecSelector.PREFER_SOFTWARE);
        }

        int bufMax = bufferSec > 0 ? Math.max(8000, bufferSec * 1000) : 25000;
        int bufMin = Math.min(15000, bufMax / 2);
        /* 4K 码率比 1080P 高一截：默认 40MB 目标缓冲在高码率下只能撑一两秒。
           按时长估一个 2MB/s 的预算，32~80MB 之间；同时把起播/重缓冲门槛压低，
           少一点「缓冲够了又卡住」的锯齿。backBuffer 清零，老盒子内存留给前向缓冲。 */
        int targetBytes = Math.min(80 * 1024 * 1024,
                Math.max(32 * 1024 * 1024, (bufMax / 1000) * 2 * 1024 * 1024));
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(bufMin, bufMax, 1200, 2500)
                .setTargetBufferBytes(targetBytes)
                .setBackBuffer(0, false)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build();

        DefaultTrackSelector trackSelector = new DefaultTrackSelector(ctx);
        int[] qs = PlayerActivity.Q_SIZE[Math.max(0, Math.min(PlayerActivity.Q_SIZE.length - 1, qualityIdx))];
        if (qs[0] > 0) {
            trackSelector.setParameters(trackSelector.buildUponParameters()
                    .setMaxVideoSize(qs[0], qs[1]));
        }

        ExoPlayer p = new ExoPlayer.Builder(ctx, renderers)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(upstream))
                .setLoadControl(loadControl)
                .setTrackSelector(trackSelector)
                .setHandleAudioBecomingNoisy(true)
                .build();
        /* 拖动/起播续播按最近关键帧定位：长 GOP 片源（电视剧/综艺常见）不用再等解码器
           一路解到目标帧，进度条拖完几乎立刻出画面。 */
        try {
            p.setSeekParameters(SeekParameters.CLOSEST_SYNC);
        } catch (Throwable ignored) {
        }

        p.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), true);
        return p;
    }

    private MediaItem buildMediaItem(String url) {
        MediaItem.Builder b = new MediaItem.Builder().setUri(url);
        if (extSubs != null && !extSubs.isEmpty()) {
            List<MediaItem.SubtitleConfiguration> subs = new ArrayList<>();
            for (int i = 0; i < extSubs.size(); i++) {
                File f = extSubs.get(i);
                subs.add(new MediaItem.SubtitleConfiguration.Builder(android.net.Uri.fromFile(f))
                        .setMimeType(SubSearch.mimeOf(f.getName()))
                        .setLanguage("zh")
                        .setLabel(extSubNames.get(i))
                        .setSelectionFlags(i == extSubs.size() - 1 ? C.SELECTION_FLAG_DEFAULT : 0)
                        .build());
            }
            b.setSubtitleConfigurations(subs);
        }
        return b.build();
    }

    @Override
    public void prepare(String url, Map<String, String> headers, long resumeMs, boolean play,
                        List<File> subs, List<String> subNames) {
        this.extSubs = subs == null ? new ArrayList<File>() : subs;
        this.extSubNames = subNames == null ? new ArrayList<String>() : subNames;
        if (player != null) {
            try { player.release(); } catch (Throwable ignored) { }
            player = null;
        }
        player = build(url, headers);
        attachPlayer(player, true);

        playerView.setPlayer(player);
        player.setMediaItem(buildMediaItem(url));
        if (resumeMs > 0) player.seekTo(resumeMs);
        player.prepare();
        player.setPlayWhenReady(play);
        player.setPlaybackSpeed(speed);
        player.setVolume(volume);
    }

    /**
     * 接管详情小窗交过来的那个 ExoPlayer（同一个实例，已在播 / 已缓冲）：
     * 不重建、不重新拉流，只把监听和画面层换到全屏 PlayerView 上。
     */
    public void adopt(ExoPlayer existing) {
        if (existing == null) return;
        if (player != null && player != existing) {
            detachListener();
            try { player.release(); } catch (Throwable ignored) { }
        }
        player = existing;
        attachPlayer(existing, false);
        try {
            int[] qs = PlayerActivity.Q_SIZE[Math.max(0, Math.min(PlayerActivity.Q_SIZE.length - 1, qualityIdx))];
            if (qs[0] > 0) {
                existing.setTrackSelectionParameters(
                        existing.getTrackSelectionParameters().buildUpon()
                                .setMaxVideoSize(qs[0], qs[1]).build());
            }
        } catch (Throwable ignored) {
        }
        try { readTracks(existing.getCurrentTracks()); } catch (Throwable ignored) { }
        try { playerView.setPlayer(existing); } catch (Throwable ignored) { }
        existing.setPlaybackSpeed(speed);
        existing.setVolume(volume);
    }

    private void attachPlayer(ExoPlayer p, boolean fullBuild) {
        detachListener();
        attachedListener = new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (listener != null) listener.onStateChanged(toS(state));
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (listener != null) listener.onIsPlayingChanged(isPlaying);
            }

            @Override
            public void onVideoSizeChanged(androidx.media3.common.VideoSize vs) {
                info.w = vs.width;
                info.h = vs.height;
                if (vs.pixelWidthHeightRatio > 0 && vs.pixelWidthHeightRatio != 1f) {
                    info.w = Math.round(vs.width * vs.pixelWidthHeightRatio);
                }
                if (listener != null) listener.onVideoSizeChanged(info.w, info.h);
            }

            @Override
            public void onTracksChanged(Tracks tracks) {
                readTracks(tracks);
                if (listener != null) listener.onTracksChanged();
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                if (listener == null) return;
                boolean decode = error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED
                        || error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                        || error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
                        || error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED;
                String msg = error.getErrorCodeName();
                if (error.getMessage() != null && !error.getMessage().isEmpty()) {
                    msg += "\n" + error.getMessage();
                }
                listener.onError(msg, "", decode);
            }
        };
        p.addListener(attachedListener);
    }

    private void readTracks(Tracks tracks) {
        try {
            for (Tracks.Group g : tracks.getGroups()) {
                if (g.getType() == C.TRACK_TYPE_VIDEO && g.isSupported()) {
                    androidx.media3.common.Format f = g.getTrackFormat(0);
                    info.w = f.width;
                    info.h = f.height;
                    info.videoCodec = codecShort(f);
                }
                if (g.getType() == C.TRACK_TYPE_AUDIO && g.isSupported()) {
                    androidx.media3.common.Format f = g.getTrackFormat(0);
                    info.audioCodec = codecShort(f);
                    info.channels = f.channelCount;
                    info.sampleRate = f.sampleRate;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void detachListener() {
        if (player != null && attachedListener != null) {
            try { player.removeListener(attachedListener); } catch (Throwable ignored) { }
        }
        attachedListener = null;
    }

    private static String codecShort(androidx.media3.common.Format f) {
        String c = f.sampleMimeType == null ? "" : f.sampleMimeType;
        if (f.codecs != null && !f.codecs.isEmpty()) c = f.codecs;
        if (c.indexOf('/') > 0) c = c.substring(c.indexOf('/') + 1);
        return c;
    }

    private static int toS(int exoState) {
        switch (exoState) {
            case Player.STATE_BUFFERING: return S_BUFFERING;
            case Player.STATE_READY: return S_READY;
            case Player.STATE_ENDED: return S_ENDED;
            default: return S_IDLE;
        }
    }

    @Override
    public void reload(String url, long pos, boolean play) {
        if (player == null) return;
        player.setMediaItem(buildMediaItem(url));
        player.prepare();
        player.seekTo(pos);
        player.setPlayWhenReady(play);
    }

    @Override
    public int kernel() { return KERNEL_EXO; }

    @Override
    public boolean supportsTracks() { return true; }

    @Override
    public void setListener(Listener l) { this.listener = l; }

    @Override
    public int state() {
        return player == null ? S_IDLE : toS(player.getPlaybackState());
    }

    @Override
    public boolean isPlaying() { return player != null && player.isPlaying(); }

    @Override
    public boolean playWhenReady() { return player != null && player.getPlayWhenReady(); }

    @Override
    public void setPlayWhenReady(boolean b) {
        playWhenReady = b;
        if (player != null) player.setPlayWhenReady(b);
    }

    @Override
    public long position() { return player == null ? 0L : Math.max(0L, player.getCurrentPosition()); }

    @Override
    public long duration() {
        if (player == null) return 0L;
        long d = player.getDuration();
        return d == C.TIME_UNSET ? 0L : d;
    }

    @Override
    public long bufferedPosition() { return player == null ? 0L : player.getBufferedPosition(); }

    @Override
    public void seekTo(long ms) { if (player != null) player.seekTo(ms); }

    @Override
    public void play() { if (player != null) player.play(); }

    @Override
    public void pause() { if (player != null) player.pause(); }

    @Override
    public void setSpeed(float f) {
        speed = f;
        if (player != null) player.setPlaybackSpeed(f);
    }

    @Override
    public void setVolume(float v) {
        volume = v;
        if (player != null) player.setVolume(v);
    }

    @Override
    public MediaInfo info() { return info; }

    /**
     * 把正在播的播放器交给主页面小窗继续播（同一个进程，画面/声音不用重拉流）。
     * 这里只解除与本页 PlayerView 的绑定、摘掉监听，**不**释放播放器：
     * 所有权转给调用方，本对象的 release() 之后不会再动它。
     */
    public ExoPlayer detachForHandoff() {
        listener = null;
        detachListener();
        try {
            playerView.setPlayer(null);
        } catch (Throwable ignored) {
        }
        ExoPlayer p = player;
        player = null;
        return p;
    }

    @Override
    public void release() {
        detachListener();
        try {
            playerView.setPlayer(null);
        } catch (Throwable ignored) {
        }
        if (player != null) {
            try { player.release(); } catch (Throwable ignored) { }
            player = null;
        }
    }

    /** 供音轨 / 字幕面板继续使用 media3 原生轨道参数 */
    public TrackSelectionParameters trackSelectionParameters() {
        return player == null
                ? TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT
                : player.getTrackSelectionParameters();
    }

    public void setTrackSelectionParameters(TrackSelectionParameters p) {
        if (player != null) player.setTrackSelectionParameters(p);
    }

    public Tracks currentTracks() {
        return player == null ? new Tracks(new java.util.ArrayList<Tracks.Group>()) : player.getCurrentTracks();
    }
}
