package app.capio;

import android.media.MediaFormat;

/**
 * 一次录制的全部参数，通过 int[] 在 Activity 与 Service 之间传递。
 */
public class RecorderConfig {

    public static final int TRACK_V = 0;
    public static final int TRACK_A = 1;

    public static final int AUDIO_NONE = 0;
    public static final int AUDIO_MIC = 1;
    public static final int AUDIO_INTERNAL = 2;
    public static final int AUDIO_BOTH = 3;

    public static final int CODEC_AVC = 0;
    public static final int CODEC_HEVC = 1;

    public int width = 1080;
    public int height = 2340;
    public int dpi = 480;
    public int fps = 30;
    public int bitrate = 8000000;
    public int audio = AUDIO_NONE;
    public int codec = CODEC_AVC;
    public int audioBitrate = 128000;
    public int sampleRate = 44100;
    public int channels = 2;
    public int delaySec = 0;
    public int forceHz = 0;
    /** 0=VBR(默认) 1=CQ(画质优先) 2=CBR(恒定码率) */
    public int bitrateMode = 0;
    /** 1 = 固定帧率（补帧） */
    public int cfr = 0;
    /** 自动分段：达到多少 MB 换新文件，0 = 不分段 */
    public int splitMb = 0;
    /** 1 = 用系统 show_touches 把触点画进录像 */
    public int showTouches = 0;
    /** 1 = 写盘走独立线程（v9.2 方案） */
    public int muxThread = 0;

    /**
     * 区域录制：{x, y, w, h}，屏幕像素坐标；null 或长度 &lt; 4 表示全屏。
     * 放在静态字段上，这样不用改 int[] 配置数组的签名。
     */
    public static int[] cropRect = null;
    public static boolean noClamp = false;   // true = 分辨率不收口
    public static boolean noClampFps = false; // true = 帧率不收口
    public static int screenW = 0, screenH = 0;  // 屏幕分辨率，用于「原生尺寸」例外

    public static final int IDX_W = 0;
    public static final int IDX_H = 1;
    public static final int IDX_DPI = 2;
    public static final int IDX_FPS = 3;
    public static final int IDX_BITRATE = 4;
    public static final int IDX_AUDIO = 5;
    public static final int IDX_CODEC = 6;
    public static final int IDX_ABR = 7;
    public static final int IDX_SR = 8;
    public static final int IDX_CH = 9;
    public static final int IDX_DELAY = 10;
    public static final int IDX_FORCEHZ = 11;
    public static final int IDX_BRMODE = 12;
    public static final int IDX_CFR = 13;
    public static final int IDX_SPLIT = 14;
    public static final int IDX_TOUCH = 15;
    public static final int IDX_MUXTH = 16;

    public int[] toArray() {
        return new int[]{width, height, dpi, fps, bitrate, audio, codec,
                audioBitrate, sampleRate, channels, delaySec, forceHz, bitrateMode, cfr, splitMb, showTouches, muxThread};
    }

    public static RecorderConfig fromArray(int[] a) {
        RecorderConfig c = new RecorderConfig();
        if (a == null || a.length < 17) return c;
        c.width = even(a[IDX_W]);
        c.height = even(a[IDX_H]);
        c.dpi = a[IDX_DPI] > 0 ? a[IDX_DPI] : 480;
        c.fps = a[IDX_FPS] > 0 ? a[IDX_FPS] : 30;
        c.bitrate = a[IDX_BITRATE] > 0 ? a[IDX_BITRATE] : 8000000;
        c.audio = a[IDX_AUDIO];
        c.codec = a[IDX_CODEC];
        c.audioBitrate = a[IDX_ABR] > 0 ? a[IDX_ABR] : 128000;
        c.sampleRate = (a[IDX_SR] == 48000) ? 48000 : 44100;
        c.channels = (a[IDX_CH] == 1) ? 1 : 2;
        c.delaySec = Math.max(0, a[IDX_DELAY]);
        c.forceHz = a[IDX_FORCEHZ];
        c.bitrateMode = a[IDX_BRMODE];
        c.cfr = a[IDX_CFR];
        c.splitMb = Math.max(0, a[IDX_SPLIT]);
        c.showTouches = a[IDX_TOUCH];
        c.muxThread = a[IDX_MUXTH];
        return c;
    }

    private static int even(int v) {
        if (v < 2) return 2;
        return (v & 1) == 0 ? v : v - 1;
    }

    public String videoMime() {
        return codec == CODEC_HEVC ? MediaFormat.MIMETYPE_VIDEO_HEVC : MediaFormat.MIMETYPE_VIDEO_AVC;
    }

    public String codecLabel() {
        return codec == CODEC_HEVC ? "H.265" : "H.264";
    }

    public String audioLabel() {
        switch (audio) {
            case AUDIO_MIC: return "麦克风";
            case AUDIO_INTERNAL: return "系统音频";
            case AUDIO_BOTH: return "混音";
            default: return "无音频";
        }
    }
}
