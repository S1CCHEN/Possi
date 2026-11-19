package com.possi.tvbox;

import android.content.Context;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.util.Range;

import java.io.File;
import java.io.FileWriter;
import java.util.Locale;

/**
 * 解码能力探针：把系统实际汇报的媒体解码能力（profile / level / 尺寸 / 帧率上限）
 * 落到 files/codec_caps.txt，用于定位「片源明明在厂商能力表范围内、EXO 却判超能力」的问题。
 *
 * Android 的 MediaCodecInfo 会同时给出两套信息：
 *  - 厂商 xml（/vendor/etc/media_codecs.xml）里的 Limit
 *  - CodecCapabilities 里按 profile/level 展开的 VideoCapabilities
 * EXO 判 NO_EXCEEDS_CAPABILITIES 只认后者，所以常出现「xml 写着支持、EXO 说不支持」。
 */
public final class CodecProbe {

    private CodecProbe() {
    }

    private static boolean dumped;

    /** 只 dump 一次（每次进程启动），失败静默 */
    public static synchronized void dumpOnce(Context ctx) {
        if (dumped) return;
        dumped = true;
        try {
            File f = new File(ctx.getFilesDir(), "codec_caps.txt");
            FileWriter fw = new FileWriter(f, false);
            fw.append("=== MediaCodec capabilities dump ===\n");
            MediaCodecList list = new MediaCodecList(MediaCodecList.ALL_CODECS);
            for (MediaCodecInfo info : list.getCodecInfos()) {
                if (info.isEncoder()) continue;
                String[] types = info.getSupportedTypes();
                for (String t : types) {
                    if (!t.startsWith("video/")) continue;
                    MediaCodecInfo.CodecCapabilities caps;
                    try {
                        caps = info.getCapabilitiesForType(t);
                    } catch (Throwable e) {
                        continue;
                    }
                    if (caps == null) continue;
                    appendInfo(fw, info.getName(), t, caps);
                }
            }
            fw.append("\n=== probe done ===\n");
            fw.close();
        } catch (Throwable ignored) {
        }
    }

    private static void appendInfo(FileWriter fw, String name, String type,
                                   MediaCodecInfo.CodecCapabilities caps) {
        try {
            fw.append("\n-- ").append(name).append("  [").append(type).append("]\n");

            MediaCodecInfo.VideoCapabilities vc = caps.getVideoCapabilities();
            if (vc != null) {
                Range<Integer> w = vc.getSupportedWidths();
                Range<Integer> h = vc.getSupportedHeights();
                fw.append("   widths  : ").append(w.toString()).append('\n');
                fw.append("   heights : ").append(h.toString()).append('\n');
                fw.append("   frameRates: ").append(vc.getSupportedFrameRates() == null
                        ? "-" : vc.getSupportedFrameRates().toString()).append('\n');

                int[][] probeSizes = {{3840, 2160}, {1920, 1080}};
                for (int[] s : probeSizes) {
                    boolean sizeOk = false;
                    try {
                        sizeOk = vc.isSizeSupported(s[0], s[1]);
                    } catch (Throwable ignored) {
                    }
                    fw.append("   isSizeSupported(").append(String.valueOf(s[0])).append("x").append(String.valueOf(s[1]))
                      .append(") = ").append(String.valueOf(sizeOk));
                    if (sizeOk) {
                        try {
                            Range<Double> fr = vc.getAchievableFrameRatesFor(s[0], s[1]);
                            fw.append("   achievableFps=")
                              .append(fr == null ? "-" : fr.toString());
                        } catch (Throwable e) {
                            fw.append("   achievableFps=<err ").append(e.getClass().getSimpleName())
                              .append('>');
                        }
                        /* 25fps 与 30fps 单独判一下（Studio 级 4K 常是 25/24fps） */
                        for (double fps : new double[]{23.976, 24.0, 25.0, 30.0, 50.0, 60.0}) {
                            try {
                                fw.append("  ").append(String.format(Locale.US, "%.3f", fps))
                                  .append("fps=")
                                  .append(String.valueOf(vc.areSizeAndRateSupported(s[0], s[1], fps)));
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                    fw.append('\n');
                }
            }

            MediaCodecInfo.CodecProfileLevel[] pls = caps.profileLevels;
            if (pls != null) {
                fw.append("   profiles/levels:\n");
                for (MediaCodecInfo.CodecProfileLevel pl : pls) {
                    fw.append("      profile=0x")
                      .append(Integer.toHexString(pl.profile))
                      .append(" (")
                      .append(profileName(type, pl.profile))
                      .append(")  level=0x")
                      .append(Integer.toHexString(pl.level))
                      .append(" (")
                      .append(levelName(type, pl.level))
                      .append(")\n");
                }
            }
            if (caps.colorFormats != null) {
                fw.append("   colorFormats=").append(String.valueOf(caps.colorFormats.length)).append(" kinds\n");
            }
        } catch (Throwable ignored) {
        }
    }

    /** avc1.640034 之类：AVCLevel 用 CodecProfileLevel 常量名 */
    private static String profileName(String type, int p) {
        if (MediaFormat.MIMETYPE_VIDEO_AVC.equals(type)) {
            switch (p) {
                case MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline: return "Baseline";
                case MediaCodecInfo.CodecProfileLevel.AVCProfileMain: return "Main";
                case MediaCodecInfo.CodecProfileLevel.AVCProfileExtended: return "Extended";
                case MediaCodecInfo.CodecProfileLevel.AVCProfileHigh: return "High";
                case MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10: return "High10";
                case MediaCodecInfo.CodecProfileLevel.AVCProfileHigh422: return "High422";
                case MediaCodecInfo.CodecProfileLevel.AVCProfileHigh444: return "High444";
                default: return "?";
            }
        }
        if (MediaFormat.MIMETYPE_VIDEO_HEVC.equals(type)) {
            switch (p) {
                case MediaCodecInfo.CodecProfileLevel.HEVCProfileMain: return "Main";
                case MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10: return "Main10";
                case MediaCodecInfo.CodecProfileLevel.HEVCProfileMainStill: return "MainStill";
                default: return "?";
            }
        }
        return "?";
    }

    private static String levelName(String type, int l) {
        /* 直接给出 AVC 的 level 数值：AVCLevel52 = 0x4000 起偏移，用查表更准 */
        if (MediaFormat.MIMETYPE_VIDEO_AVC.equals(type)) {
            switch (l) {
                case MediaCodecInfo.CodecProfileLevel.AVCLevel1: return "1";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel1b: return "1b";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel11: return "1.1";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel12: return "1.2";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel13: return "1.3";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel2: return "2";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel21: return "2.1";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel22: return "2.2";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel3: return "3";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel31: return "3.1";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel32: return "3.2";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel4: return "4";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel41: return "4.1";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel42: return "4.2";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel5: return "5";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel51: return "5.1";
                case MediaCodecInfo.CodecProfileLevel.AVCLevel52: return "5.2";
                default: return "?";
            }
        }
        if (MediaFormat.MIMETYPE_VIDEO_HEVC.equals(type)) {
            switch (l) {
                case MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel1:
                case MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel1: return "L1";
                case MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel2:
                case MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel2: return "L2";
                case MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel21:
                case MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel21: return "L2.1";
                case MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel3:
                case MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel3: return "L3";
                case MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel31:
                case MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel31: return "L3.1";
                case MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel4:
                case MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel4: return "L4";
                case MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel41:
                case MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel41: return "L4.1";
                case MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel5:
                case MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel5: return "L5";
                case MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel51:
                case MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel51: return "L5.1";
                case MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel52:
                case MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel52: return "L5.2";
                case MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel6:
                case MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel6: return "L6";
                case MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel61:
                case MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel61: return "L6.1";
                case MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel62:
                case MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel62: return "L6.2";
                default: return "?";
            }
        }
        return "?";
    }
}
