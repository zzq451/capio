package app.capio;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.content.ContentValues;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.Surface;

import java.io.IOException;
import java.util.ArrayDeque;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 屏幕录制核心：MediaProjection -> VirtualDisplay -> MediaCodec(H.264/H.265) -> MediaMuxer(MP4)。
 * 音频：麦克风 / 系统内录 / 两者混音，采样率、声道、码率都可配。
 */
public class RecorderEngine {

    public static String lastRunLog = "";
    private final StringBuilder runLog = new StringBuilder();
    private synchronized void note(String s) {
        runLog.append('[').append(SystemClock.elapsedRealtime() - startWall).append("ms] ")
              .append(s).append('\n');
        if (runLog.length() > 12000) {
            runLog.delete(0, runLog.length() - 10000);
        }
    }

    public interface Callback {
        void onStarted();
        /** path 为 null 表示失败，error 说明原因；frames/durationMs 是实际录到的量 */
        void onFinished(String path, String error, int frames, long durationMs);
        /** 达到分段上限：本段结束，但录屏授权保留给下一段 */
        void onSegmentFull();
    }

    private static final String TAG = "OBSRec";
    private static final String OUT_SUBDIR = "Movies/Capio";

    private final Context ctx;
    private final RecorderConfig cfg;
    private final MediaProjection projection;
    private final Callback cb;

    private MediaCodec vCodec;
    private MediaCodec aCodec;
    private Surface vSurface;
    private VirtualDisplay vDisplay;
    /** 区域录制渲染层；null = 全屏直通 */
    private CropRenderer cropRenderer;
    /** 本次是否真的在跑区域录制（回退全屏后置 false） */
    private volatile boolean cropActive;
    /** 收尾时保存的裁剪渲染统计，用于零帧判定与错误文案 */
    private long cropFramesFinal;
    private long cropUpstreamFinal;
    private String cropStatsFinal = "";
    /** 编码器实际吃下的尺寸（区域模式下是裁剪后尺寸） */
    private int encW, encH;
    /** VirtualDisplay 的镜像尺寸（区域模式下是整屏尺寸） */
    private int vdW, vdH;
    private int cropPX, cropPY, cropPW, cropPH;
    private float cropRX, cropRY, cropRW, cropRH;
    private MediaMuxer muxer;
    private ParcelFileDescriptor pfd;
    private Uri outUri;
    private String outPath;

    private AudioRecord micRec;
    private AudioRecord sysRec;
    private int sysChannels = 2;

    private final Object muxLock = new Object();
    private boolean muxerStarted;
    private MuxSink sink;
    private int vTrack = -1;
    private int aTrack = -1;

    private final Object doneLock = new Object();
    private int threadTotal = 1;
    private int threadDone = 0;
    private boolean released;

    private volatile boolean stopRequested;
    private volatile boolean started;
    private volatile String abortReason;

    // ---- 视频 PTS 单位识别 ----
    // 部分机型的 surface 输入时间戳是纳秒，直接当微秒交给 MediaMuxer，
    // 播放器会把 6 秒的片子显示成 1 小时 50 分（×1000）。这里用真实时间对照判定单位。
    private static final int PEND_MAX = 6;
    private final long[] pendPts = new long[PEND_MAX];
    private final int[] pendFlags = new int[PEND_MAX];
    private final byte[][] pendData = new byte[PEND_MAX][];
    private int pendCount;
    private double ptsScale;        // 0 = 未判定；1 = 微秒；1000 = 纳秒
    private long firstRawPts = -1L;
    private long firstWallUs = -1L;
    private long lastPtsUs = -1L;
    private volatile String vErr;
    private volatile long bytesWritten;
    private volatile boolean keepProjection;
    private boolean segmentNotified;
    private volatile int vFrames;
    private int encPtsLogged;
    /** 实际写进 MP4 的第一/最后一个视频 PTS（微秒），收尾时打印，用来核对成片时长 */
    private long firstWrittenPts = -1L;
    private long lastWrittenPtsDst = -1L;
    private byte[] lastFrameBytes;
    private long lastSlot = -1L;
    private final long startWall = SystemClock.elapsedRealtime();

    public RecorderEngine(Context ctx, RecorderConfig cfg, MediaProjection projection, Callback cb) {
        this.ctx = ctx.getApplicationContext();
        this.cfg = cfg;
        this.projection = projection;
        this.cb = cb;
    }

    // ---------------------------------------------------------------- start

    public void start() throws Exception {
        note("start w=" + cfg.width + " h=" + cfg.height + " fps=" + cfg.fps
                + " br=" + cfg.bitrate + " codec=" + cfg.codec + " audio=" + cfg.audio
                + " muxThread=" + cfg.muxThread);
        createOutputFile();

        // ---- 区域录制：编码器只吃裁剪后的尺寸，VirtualDisplay 仍镜像整屏 ----
        int[] crop = RecorderConfig.cropRect;
        boolean cropOn = crop != null && crop.length >= 4 && crop[2] > 1 && crop[3] > 1;
        int screenW = cfg.width, screenH = cfg.height;
        if (cropOn) {
            // 裁剪矩形是屏幕像素坐标，比例必须按真实屏幕算，不能用输出分辨率
            try {
                DisplayManager dmgr = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
                Display dsp = (dmgr == null) ? null : dmgr.getDisplay(Display.DEFAULT_DISPLAY);
                DisplayMetrics dm = new DisplayMetrics();
                if (dsp != null) {
                    dsp.getRealMetrics(dm);
                    if (dm.widthPixels > 1 && dm.heightPixels > 1) {
                        screenW = dm.widthPixels;
                        screenH = dm.heightPixels;
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "real screen size failed", t);
            }
            cropPW = Math.max(2, Math.min(crop[2], screenW));
            cropPH = Math.max(2, Math.min(crop[3], screenH));
            cropPX = Math.max(0, Math.min(crop[0], screenW - cropPW));
            cropPY = Math.max(0, Math.min(crop[1], screenH - cropPH));
            CodecProbe.Plan cp = CodecProbe.plan(cfg.videoMime(), cropPW, cropPH, cfg.fps);
            encW = (((cp.w > 1) ? cp.w : cropPW)) & ~1;
            encH = (((cp.h > 1) ? cp.h : cropPH)) & ~1;
            if (encW < 2 || encH < 2) {
                cropOn = false;   // 裁剪区域小到编不了，当全屏处理
            }
        }
        if (cropOn) {
            cropRX = (float) cropPX / screenW;
            cropRY = (float) cropPY / screenH;
            cropRW = (float) cropPW / screenW;
            cropRH = (float) cropPH / screenH;
            vdW = screenW;
            vdH = screenH;
            note("crop rect=" + cropPX + "," + cropPY + " " + cropPW + "x" + cropPH
                    + " → enc=" + encW + "x" + encH + "，镜像整屏 " + screenW + "x" + screenH);
        } else {
            cropRenderer = null;
            encW = cfg.width;
            encH = cfg.height;
            vdW = cfg.width;
            vdH = cfg.height;
        }
        createVideoEncoder(encW, encH);

        // 音频编码器 + 采集端
        if (cfg.audio != RecorderConfig.AUDIO_NONE) {
            setupAudioEncoder();
            setupAudioRecords();
            if (micRec == null && sysRec == null) {
                Log.w(TAG, "no audio source available, fall back to video only");
                aCodec.release();
                aCodec = null;
            }
        }

        muxer = new MediaMuxer(pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        if (cfg.muxThread == 1) {
            sink = new MuxSink(muxer, aCodec != null);
            sink.start();
        }


        vCodec.start();
        note("video encoder started, input surface valid="
                + (vSurface != null && vSurface.isValid()) + "（区域模式=GL 窗口面）");
        if (aCodec != null) {
            aCodec.start();
            if (micRec != null) {
                try { micRec.startRecording(); } catch (Throwable t) { Log.w(TAG, "mic start", t); }
            }
            if (sysRec != null) {
                try { sysRec.startRecording(); } catch (Throwable t) { Log.w(TAG, "sys start", t); }
            }
        }

        // 区域录制：屏幕镜像先过 CropRenderer 裁剪，再进编码器
        Surface vdSurface = vSurface;
        if (cropOn) {
            try {
                // 缓冲区用整屏尺寸，编码器尺寸只决定输出面大小
                CropRenderer cr = new CropRenderer(cropRX, cropRY, cropRW, cropRH,
                        encW, encH, vdW, vdH, cfg.fps, new CropRenderer.Reporter() {
                            // 必须显式写外层类名：匿名类自己也有 note()，直接调 note(s)
                            // 会变成递归调用自己 → StackOverflowError 被 CropRenderer
                            // 里的 catch(Throwable) 吞掉，渲染层的日志全丢（v9.75 就是这毛病）
                            @Override public void note(String s) { RecorderEngine.this.note(s); }
                        });
                cr.start(vSurface);
                Surface in = cr.getInputSurface();
                if (in == null) throw new IOException("CropRenderer 没有产出输入面");
                cropRenderer = cr;
                cropActive = true;
                vdSurface = in;
                note("crop 校验 EGL 窗口面==编码器输入面:"
                        + (cr.getEncoderSurface() == vSurface)
                        + " 编码器面有效=" + vSurface.isValid()
                        + " 裁剪输入面有效=" + in.isValid()
                        + " 两者不同=" + (in != vSurface));
                note("crop renderer ok " + encW + "x" + encH + " uv="
                        + cropRX + "," + cropRY + "," + cropRW + "," + cropRH);
                Log.i(TAG, "crop renderer ok " + encW + "x" + encH
                        + " buf=" + vdW + "x" + vdH);
            } catch (Throwable t) {
                // 裁剪渲染起不来也不能让整场录制失败：退回全屏
                Log.e(TAG, "crop renderer start failed, fallback full screen", t);
                note("区域渲染启动失败，回退全屏：" + t);
                if (cropRenderer != null) {
                    try { cropRenderer.stop(); } catch (Throwable ignore) { }
                    cropRenderer = null;
                }
                cropActive = false;
                vdSurface = rebuildFullscreenEncoder();
                cropOn = false;
            }
        }

        note("createVirtualDisplay " + vdW + "x" + vdH + "@" + cfg.dpi
                + (cropOn ? "（裁剪 " + encW + "x" + encH + "）" : ""));
        vDisplay = projection.createVirtualDisplay("OBSRec", vdW, vdH, cfg.dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, vdSurface, null, null);

        try {
            if (Build.VERSION.SDK_INT >= 30 && vSurface != null) {
                vSurface.setFrameRate(cfg.fps, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE);
            }
        } catch (Throwable ignore) {
        }

        if (stopRequested) {
            releaseDisplay();
        }

        threadTotal = (aCodec != null) ? 2 : 1;
        threadDone = 0;
        started = true;

        Thread vt = new Thread(new Runnable() {
            @Override public void run() { videoLoop(); }
        }, "obs-video");
        vt.start();

        if (aCodec != null) {
            Thread at = new Thread(new Runnable() {
                @Override public void run() { audioLoop(); }
            }, "obs-audio");
            at.start();
        }

        cb.onStarted();
    }

    public int getFrameCount() {
        return vFrames;
    }

    public long getElapsedMs() {
        return Math.max(0, SystemClock.elapsedRealtime() - startWall);
    }

    /** 达到上限：结束本段但保留 MediaProjection */
    public void requestSegmentStop() {
        keepProjection = true;
        requestStop();
    }

    private void checkSegment() {
        if (cfg.splitMb <= 0 || segmentNotified) return;
        if (bytesWritten >= (long) cfg.splitMb * 1024L * 1024L) {
            segmentNotified = true;
            try { cb.onSegmentFull(); } catch (Throwable ignore) { }
        }
    }

    public void requestStop() {
        stopRequested = true;
        releaseDisplay();
    }

    /** start() 抛异常时的兜底清理，reason 会显示给用户 */
    public void abort(String reason) {
        abortReason = reason;
        stopRequested = true;
        releaseDisplay();
        finishUp();
    }

    /** 区域渲染失败时的兜底：视频编码器按整屏尺寸重建，继续全屏录制 */
    private Surface rebuildFullscreenEncoder() throws IOException {
        try { if (vCodec != null) vCodec.stop(); } catch (Throwable t) { }
        try { if (vCodec != null) vCodec.release(); } catch (Throwable t) { }
        vCodec = null;
        try { if (vSurface != null) vSurface.release(); } catch (Throwable t) { }
        vSurface = null;
        encW = cfg.width;
        encH = cfg.height;
        vdW = cfg.width;
        vdH = cfg.height;
        note("fallback encoder " + encW + "x" + encH);
        createVideoEncoder(encW, encH);
        vCodec.start();
        return vSurface;
    }

    private void releaseDisplay() {
        if (vDisplay != null) {
            try { vDisplay.release(); } catch (Throwable t) { Log.w(TAG, "vd release", t); }
            vDisplay = null;
        }
    }


    /** 按给定尺寸搭视频编码器：configure + 输入面。区域模式与全屏回退都走这里 */
    private void createVideoEncoder(int w, int h) throws IOException {
        MediaFormat vf = MediaFormat.createVideoFormat(cfg.videoMime(), w, h);
        vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        vf.setInteger(MediaFormat.KEY_BIT_RATE, cfg.bitrate);
        try { vf.setInteger("max-bitrate", cfg.bitrate); } catch (Throwable ignore) { }
        // 显式抬高 profile / level：低 Level 对码率有硬上限，会挡住高码率
        try {
            int hiBit = cfg.bitrate > 100000000 ? 1 : 0;
            if (cfg.codec == RecorderConfig.CODEC_HEVC) {
                vf.setInteger(MediaFormat.KEY_PROFILE,
                        android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain);
                vf.setInteger(MediaFormat.KEY_LEVEL, hiBit == 1
                        ? android.media.MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel61
                        : android.media.MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel51);
            } else {
                vf.setInteger(MediaFormat.KEY_PROFILE,
                        android.media.MediaCodecInfo.CodecProfileLevel.AVCProfileHigh);
                vf.setInteger(MediaFormat.KEY_LEVEL, hiBit == 1
                        ? android.media.MediaCodecInfo.CodecProfileLevel.AVCLevel52
                        : android.media.MediaCodecInfo.CodecProfileLevel.AVCLevel51);
            }
        } catch (Throwable ignore) { }
        // 录屏是 BT.709 全范围；不声明的话编码器默认按 BT.601 限制范围写，画面会发灰发闷
        try {
            vf.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC);
            vf.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
            vf.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
        } catch (Throwable ignore) { }
        vf.setInteger(MediaFormat.KEY_FRAME_RATE, cfg.fps);
        vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        // 告诉编码器目标工作帧率，让它别自己降频摸鱼
        try {
            vf.setInteger(MediaFormat.KEY_OPERATING_RATE, cfg.fps);
            vf.setInteger(MediaFormat.KEY_PRIORITY, 0);
        } catch (Throwable ignore) {
        }
        // 高通/部分厂商支持：告诉编码器每秒最多喂多少帧，防止队列堆到 OOM
        try {
            vf.setInteger("max-fps-to-encoder", cfg.fps);
        } catch (Throwable ignore) {
        }
        try {
            if (cfg.bitrateMode == 1) {
                vf.setInteger(MediaFormat.KEY_BITRATE_MODE,
                        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ);
            } else if (cfg.bitrateMode == 2) {
                vf.setInteger(MediaFormat.KEY_BITRATE_MODE,
                        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
            } else {
                vf.setInteger(MediaFormat.KEY_BITRATE_MODE,
                        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR);
            }
        } catch (Throwable ignore) {
        }
        CodecProbe.Plan plan = CodecProbe.plan(cfg.videoMime(), w, h, cfg.fps);
        try {
            if (plan.codecName != null) {
                vCodec = MediaCodec.createByCodecName(plan.codecName);
                Log.i(TAG, "encoder = " + plan.codecName + " hw=" + plan.hardware);
            } else {
                vCodec = MediaCodec.createEncoderByType(cfg.videoMime());
            }
        } catch (Throwable t) {
            Log.w(TAG, "createByCodecName failed, fallback: " + plan.codecName, t);
            vCodec = MediaCodec.createEncoderByType(cfg.videoMime());
        }
        try {
            vCodec.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        } catch (Throwable t) {
            Log.w(TAG, "configure with mode failed, retry VBR", t);
            try {
                vCodec.reset();
                vf.setInteger(MediaFormat.KEY_BITRATE_MODE,
                        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR);
                vCodec.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            } catch (Throwable t2) {
                throw new IOException("编码器配置失败：" + t2.getMessage());
            }
        }
        vSurface = vCodec.createInputSurface();
        note("encoder=" + (plan.codecName == null ? "?" : plan.codecName) + " surface ok");
        // Android 10+ 的镜像默认 60Hz；这里把生产者帧率意图书上报，尽量把合成率拉上去
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                vSurface.setFrameRate(cfg.fps, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE);
                Log.i(TAG, "setFrameRate(" + cfg.fps + ") ok");
            }
        } catch (Throwable t) {
            Log.w(TAG, "setFrameRate failed", t);
        }

    }

    // ------------------------------------------------------------- 输出文件

    private void createOutputFile() throws IOException {
        String name = "Capio_"
                + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4";
        ContentResolver cr = ctx.getContentResolver();
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.Video.Media.DISPLAY_NAME, name);
        cv.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        cv.put(MediaStore.Video.Media.RELATIVE_PATH, OUT_SUBDIR);
        cv.put(MediaStore.Video.Media.IS_PENDING, 1);
        outUri = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), cv);
        if (outUri == null) throw new IOException("无法创建媒体库文件（存储不可用？）");
        pfd = cr.openFileDescriptor(outUri, "rw");
        if (pfd == null) throw new IOException("无法打开输出文件描述符");
        outPath = OUT_SUBDIR + "/" + name;
    }

    // ----------------------------------------------------------------- 音频

    private void setupAudioEncoder() throws IOException {
        MediaFormat af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,
                cfg.sampleRate, cfg.channels);
        af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        af.setInteger(MediaFormat.KEY_BIT_RATE, cfg.audioBitrate);
        af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        aCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        aCodec.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
    }

    private void setupAudioRecords() {
        boolean wantMic = cfg.audio == RecorderConfig.AUDIO_MIC || cfg.audio == RecorderConfig.AUDIO_BOTH;
        boolean wantSys = cfg.audio == RecorderConfig.AUDIO_INTERNAL || cfg.audio == RecorderConfig.AUDIO_BOTH;
        sysChannels = cfg.channels;

        if (wantMic) {
            int min = AudioRecord.getMinBufferSize(cfg.sampleRate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min > 0) {
                try {
                    AudioFormat f = new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(cfg.sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build();
                    AudioRecord rec = new AudioRecord.Builder()
                            .setAudioSource(MediaRecorder.AudioSource.MIC)
                            .setAudioFormat(f)
                            .setBufferSizeInBytes(min * 4)
                            .build();
                    if (rec.getState() == AudioRecord.STATE_INITIALIZED) {
                        micRec = rec;
                    } else {
                        rec.release();
                        Log.w(TAG, "mic AudioRecord not initialized");
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "mic init failed", t);
                }
            } else {
                Log.w(TAG, "mic unsupported sample rate " + cfg.sampleRate);
            }
        }

        if (wantSys) {
            int mask = (sysChannels == 2) ? AudioFormat.CHANNEL_IN_STEREO : AudioFormat.CHANNEL_IN_MONO;
            int min = AudioRecord.getMinBufferSize(cfg.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) min = 8192;
            try {
                AudioPlaybackCaptureConfiguration apc =
                        new AudioPlaybackCaptureConfiguration.Builder(projection)
                                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                                .build();
                AudioFormat f = new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(cfg.sampleRate)
                        .setChannelMask(mask)
                        .build();
                AudioRecord rec = new AudioRecord.Builder()
                        .setAudioFormat(f)
                        .setBufferSizeInBytes(min * 4)
                        .setAudioPlaybackCaptureConfig(apc)
                        .build();
                if (rec.getState() == AudioRecord.STATE_INITIALIZED) {
                    sysRec = rec;
                } else {
                    rec.release();
                    Log.w(TAG, "playback capture not initialized");
                }
            } catch (Throwable t) {
                Log.w(TAG, "playback capture init failed", t);
            }
        }
    }

    private void audioLoop() {
        final int ch = cfg.channels;
        final int block = 1024;
        short[] micBuf = (micRec != null) ? new short[block] : null;
        short[] sysBuf = (sysRec != null) ? new short[block * sysChannels] : null;
        byte[] pcm = new byte[block * ch * 2];
        long framesFed = 0;
        boolean eosSent = false;
        long eosDeadline = 0;

        try {
            while (true) {
                if (drainAudio()) break;   // 看到 EOS，收工

                if (eosSent) {
                    if (SystemClock.elapsedRealtime() > eosDeadline) break;
                    sleepQuiet(10);
                    continue;
                }
                if (stopRequested) {
                    queueAudioEos(framesFed);
                    eosSent = true;
                    eosDeadline = SystemClock.elapsedRealtime() + 2000;
                    continue;
                }

                int micFrames = 0;
                int sysFrames = 0;
                if (micRec != null) micFrames = readSamples(micRec, micBuf, block);
                if (sysRec != null) sysFrames = readSamples(sysRec, sysBuf, block * sysChannels) / sysChannels;

                int frames;
                if (micRec != null && sysRec != null) frames = Math.min(micFrames, sysFrames);
                else if (micRec != null) frames = micFrames;
                else frames = sysFrames;

                if (frames <= 0) {
                    sleepQuiet(3);
                    continue;
                }

                for (int i = 0; i < frames; i++) {
                    int l = 0;
                    int r = 0;
                    if (sysBuf != null) {
                        if (sysChannels == 2) {
                            l += sysBuf[i * 2];
                            r += sysBuf[i * 2 + 1];
                        } else {
                            int v = sysBuf[i];
                            l += v;
                            r += v;
                        }
                    }
                    if (micBuf != null) {
                        int m = micBuf[i];
                        l += m;
                        r += m;
                    }
                    l = clamp(l);
                    r = clamp(r);

                    if (ch == 2) {
                        pcm[i * 4] = (byte) (l & 0xFF);
                        pcm[i * 4 + 1] = (byte) ((l >> 8) & 0xFF);
                        pcm[i * 4 + 2] = (byte) (r & 0xFF);
                        pcm[i * 4 + 3] = (byte) ((r >> 8) & 0xFF);
                    } else {
                        int m = clamp((l + r) / 2);
                        pcm[i * 2] = (byte) (m & 0xFF);
                        pcm[i * 2 + 1] = (byte) ((m >> 8) & 0xFF);
                    }
                }

                long ptsUs = framesFed * 1000000L / cfg.sampleRate;
                if (!queueAudio(pcm, frames * ch * 2, ptsUs, false)) break;
                framesFed += frames;
            }
        } catch (Throwable t) {
            Log.e(TAG, "audio loop error", t);
        } finally {
            onThreadDone();
        }
    }

    private static int readSamples(AudioRecord rec, short[] buf, int count) {
        if (buf == null) return 0;
        try {
            int n = rec.read(buf, 0, Math.min(count, buf.length));
            return n > 0 ? n : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static int clamp(int v) {
        if (v > 32767) return 32767;
        if (v < -32768) return -32768;
        return v;
    }

    private boolean queueAudio(byte[] data, int len, long ptsUs, boolean eos) {
        try {
            int idx = -1;
            for (int i = 0; i < 30 && idx < 0; i++) {
                idx = aCodec.dequeueInputBuffer(10000);
            }
            if (idx < 0) return false;
            ByteBuffer in = aCodec.getInputBuffer(idx);
            if (in == null) return false;
            in.clear();
            if (data != null && len > 0) in.put(data, 0, len);
            aCodec.queueInputBuffer(idx, 0, (data == null ? 0 : len), ptsUs,
                    eos ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "queue audio", t);
            return false;
        }
    }

    private void queueAudioEos(long framesFed) {
        queueAudio(null, 0, framesFed * 1000000L / cfg.sampleRate + 20000L, true);
    }

    /** @return true 表示已经收到 EOS，可以结束 */
    private boolean drainAudio() {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
        } catch (Throwable ignore) {
        }
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        try {
            while (true) {
                int idx = aCodec.dequeueOutputBuffer(info, 0);
                if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) return false;
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (sink != null) {
                        sink.setFormat(RecorderConfig.TRACK_A, aCodec.getOutputFormat());
                    } else {
                        synchronized (muxLock) {
                            aTrack = muxer.addTrack(aCodec.getOutputFormat());
                        }
                        maybeStartMuxer();
                    }
                    continue;
                }
                if (idx < 0) continue;
                ByteBuffer bb = aCodec.getOutputBuffer(idx);
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;
                if (bb != null && info.size > 0) {
                    bb.position(info.offset);
                    bb.limit(info.offset + info.size);
                    if (sink != null) {
                        byte[] buf = sink.alloc(info.size, false);
                        bb.get(buf, 0, info.size);
                        sink.pushAudio(buf, info.size, info.presentationTimeUs, info.flags);
                        bytesWritten += info.size;
                        checkSegment();
                    } else if (!audioDisabled) {
                        synchronized (muxLock) {
                            if (muxerStarted && aTrack >= 0) {
                                muxer.writeSampleData(aTrack, bb, info);
                                bytesWritten += info.size;
                                checkSegment();
                            }
                        }
                    }
                }
                aCodec.releaseOutputBuffer(idx, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return true;
            }
        } catch (Throwable t) {
            Log.e(TAG, "drain audio", t);
            return true;
        }
    }

    // ----------------------------------------------------------------- 视频

    private void videoLoop() {
        // 手机做法：视频 drain 线程提到显示优先级，别被后台任务饿死
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
        } catch (Throwable ignore) {
        }
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean eosSent = false;
        long eosDeadline = 0;
        try {
            while (true) {
                int idx = vCodec.dequeueOutputBuffer(info, 4000);
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    note("video format changed");
                    if (sink != null) {
                        sink.setFormat(RecorderConfig.TRACK_V, vCodec.getOutputFormat());
                    } else {
                        synchronized (muxLock) {
                            vTrack = muxer.addTrack(vCodec.getOutputFormat());
                            vTrackReadyAt = 0;
                        }
                        maybeStartMuxer();
                    }
                } else if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (eosSent && SystemClock.elapsedRealtime() > eosDeadline) break;
                    // 区域录制：上游长期没有真帧（SurfaceTexture.getTimestamp() 一直为 0）
                    // → 立即判定「屏幕镜像没把画面送进裁剪层」，给明确中文错误，不产出黑片
                    CropRenderer crS = cropRenderer;
                    if (!eosSent && cropActive && crS != null && abortReason == null
                            && crS.upstreamSilent() && crS.incoming() == 0
                            && SystemClock.elapsedRealtime() - startWall > 2500) {
                        String st = crS.stats();
                        abortReason = "区域录制没有收到屏幕画面：屏幕镜像的帧没有进入裁剪层"
                                + "（getTimestamp() 一直为 0），本次录制已停止，不会产出黑片。"
                                + "请重试；若一直如此请改用全屏录制。[" + st + "]";
                        note("crop watchdog：上游无帧（getTimestamp 恒 0） " + st);
                        stopRequested = true;
                    }
                    // 区域录制：GL 路径 2.5 秒内一次 swap 都没成功，直接判失败，
                    // 绝不产出黑片（以 swap 成功次数为准）
                    CropRenderer cr0 = cropRenderer;
                    if (!eosSent && abortReason == null && cropActive && cr0 != null
                            && SystemClock.elapsedRealtime() - startWall > 2500) {
                        if (cr0.frames() == 0) {
                            String st = cr0.stats();
                            abortReason = "区域录制 GL 管线 2.5 秒内没有送出任何有效帧"
                                    + "（swap 成功=0），本次录制已停止，不会产出黑片。"
                                    + "请重试；若仍失败请改用全屏录制。[" + st + "]";
                            note("crop watchdog：GL 零 swap " + st);
                            stopRequested = true;
                        }
                    }
                    if (!eosSent && vFrames == 0
                            && SystemClock.elapsedRealtime() - startWall > 3000) {
                        // configure 成功但一帧都不吐：这组分辨率/帧率编码器吃不下
                        vErr = "编码器 3 秒内没有输出任何帧，"
                                + encW + "×" + encH + "@" + cfg.fps
                                + " 这组参数可能不被支持";
                        abortReason = vErr;
                        stopRequested = true;
                    }
                } else if (idx >= 0) {
                    ByteBuffer bb = vCodec.getOutputBuffer(idx);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;

                    long rawPts = info.presentationTimeUs;
                    long nowUs = SystemClock.elapsedRealtimeNanos() / 1000L;
                    if (firstRawPts < 0) {
                        firstRawPts = rawPts;
                        firstWallUs = nowUs;
                    }
                    // 前 3 帧把「编码器给的时间戳」与「真实经过时间」并排打出来：
                    // 两者成比例就说明时间轴是对的，成片时长会如实反映录制时长
                    if (encPtsLogged < 3) {
                        encPtsLogged++;
                        note("enc pts #" + encPtsLogged + "=" + rawPts + "us 首帧基准="
                                + firstRawPts + "us 相对=" + (rawPts - firstRawPts)
                                + "us 真实经过=" + (nowUs - firstWallUs) + "us");
                    }

                    if (!muxerStarted) maybeStartMuxer();
                    if (vFrames == 0 && info.size > 0) note("first video buffer size=" + info.size);
                    if (bb != null && info.size > 0) {
                        if (ptsScale <= 0) {
                            // 单位还没定：先攒几帧，用「真实经过时间」对照 PTS 增量
                            if (pendCount < PEND_MAX) {
                                byte[] copy = new byte[info.size];
                                bb.position(info.offset);
                                bb.limit(info.offset + info.size);
                                bb.get(copy);
                                pendPts[pendCount] = rawPts;
                                pendFlags[pendCount] = info.flags;
                                pendData[pendCount] = copy;
                                pendCount++;
                                long wallDelta = nowUs - firstWallUs;
                                if (pendCount >= 2 && wallDelta >= 100000L) {
                                    ptsScale = decidePtsScale(rawPts - firstRawPts, wallDelta);
                                } else if (pendCount >= PEND_MAX) {
                                    ptsScale = decidePtsScale(rawPts - firstRawPts, Math.max(wallDelta, 1L));
                                }
                            }
                            if (ptsScale > 0) {
                                flushPendingVideo();
                            }
                        } else {
                            bb.position(info.offset);
                            bb.limit(info.offset + info.size);
                            long pts = (long) ((rawPts - firstRawPts) / ptsScale);
                            if (cfg.cfr == 1) {
                                nextPts(pts);
                                writeVideoCfr(bb, info.size, pts, info.flags);
                            } else {
                                writeVideo(bb, info.size, nextPts(pts), info.flags);
                            }
                        }
                    }

                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (eos && ptsScale <= 0 && pendCount > 0) {
                        // 片子太短还没来得及判单位：单帧按微秒收尾
                        ptsScale = 1.0;
                        flushPendingVideo();
                    }
                    vCodec.releaseOutputBuffer(idx, false);
                    if (eos) break;
                }

                if (!eosSent && stopRequested) {
                    try {
                        vCodec.signalEndOfInputStream();
                    } catch (Throwable t) {
                        Log.w(TAG, "signalEOS", t);
                    }
                    eosSent = true;
                    eosDeadline = SystemClock.elapsedRealtime() + 2500;
                }
            }
        } catch (Throwable t) {
            note("video loop error " + t);
            Log.e(TAG, "video loop error", t);
            vErr = "视频编码出错：" + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : " " + t.getMessage());
        } finally {
            onThreadDone();
        }
    }

    private static double decidePtsScale(long rawDelta, long wallDelta) {
        if (wallDelta <= 0) return 1.0;
        double ratio = (double) rawDelta / (double) wallDelta;
        // 同一段时间，纳秒会比微秒大 1000 倍；差 100 倍以上、且绝对值也不小，才认定是纳秒
        // （防止编码器一次吐出多帧时，取帧间隔抖动把微秒误判成纳秒）
        return (ratio > 100.0 && rawDelta >= 1000000L) ? 1000.0 : 1.0;
    }

    private long nextPts(long pts) {
        if (pts <= lastPtsUs) pts = lastPtsUs + 1;
        lastPtsUs = pts;
        return pts;
    }

    private void writeVideo(ByteBuffer data, int size, long ptsUs, int flags) {
        if (firstWrittenPts < 0) firstWrittenPts = ptsUs;
        lastWrittenPtsDst = ptsUs;
        if (sink != null) {
            byte[] buf = sink.alloc(size, true);
            data.position(0);
            data.limit(size);
            data.get(buf, 0, size);
            vFrames++;
            bytesWritten += size;
            sink.pushVideo(buf, size, ptsUs, flags);
            checkSegment();
            return;
        }
        MediaCodec.BufferInfo out = new MediaCodec.BufferInfo();
        out.set(0, size, ptsUs, flags);
        synchronized (muxLock) {
            if (muxerStarted && vTrack >= 0) {
                muxer.writeSampleData(vTrack, data, out);
                vFrames++;
                bytesWritten += size;
                checkSegment();
            }
        }
    }

    /** 固定帧率模式：按 1/fps 的槽位补重复帧，让文件变成恒定帧率 */
    private void writeVideoCfr(ByteBuffer data, int size, long rawPtsUs, int flags) {
        long interval = 1000000L / Math.max(1, cfg.fps);
        long slot = Math.round(rawPtsUs / (double) interval);
        if (lastSlot >= 0 && slot <= lastSlot) slot = lastSlot + 1;
        if (lastSlot >= 0) {
            for (long t = lastSlot + 1; t < slot; t++) {
                if (lastFrameBytes != null) {
                    writeVideo(ByteBuffer.wrap(lastFrameBytes), lastFrameBytes.length, t * interval, 0);
                }
            }
        }
        // 留一份当前帧，供后面补空位
        byte[] copy = new byte[size];
        data.position(0);
        data.limit(size);
        data.get(copy);
        lastFrameBytes = copy;
        writeVideo(ByteBuffer.wrap(copy), copy.length, slot * interval, flags);
        lastSlot = slot;
    }

    private void flushPendingVideo() {
        for (int k = 0; k < pendCount; k++) {
            long pts = (long) ((pendPts[k] - firstRawPts) / ptsScale);
            writeVideo(ByteBuffer.wrap(pendData[k]), pendData[k].length, nextPts(pts), pendFlags[k]);
            pendData[k] = null;
        }
        pendCount = 0;
    }

    private volatile long vTrackReadyAt;
    private volatile boolean audioDisabled;

    private void maybeStartMuxer() {
        synchronized (muxLock) {
            if (muxerStarted) return;
            if (vTrack < 0) return;
            if (vTrackReadyAt == 0) vTrackReadyAt = SystemClock.elapsedRealtime();
            if (aCodec != null && aTrack < 0) {
                // 音频轨迟迟不来（内录不到声音时很常见）：等 1.2 秒就先只录视频
                if (SystemClock.elapsedRealtime() - vTrackReadyAt < 1200) return;
                audioDisabled = true;
                Log.w(TAG, "audio track timeout, recording video only");
            }
            muxer.start();
            muxerStarted = true;
        }
    }


    // ------------------------------------------------------------ 写盘线程（v9.2）
    /**
     * MediaMuxer 只在一个线程里被碰：addTrack / start / writeSampleData / stop。
     * 编码线程只往队列里丢数据，永不阻塞（队列满了丢最旧的视频帧，音频不丢）。
     */
    private final class MuxSink {
        private static final int V_LIMIT = 30;
        private static final int A_LIMIT = 60;

        private final class Item {
            int track;
            byte[] data;
            int len;
            long ptsUs;
            int flags;
            MediaFormat fmt;
        }

        private final ArrayDeque<Item> vq = new ArrayDeque<>();
        private final ArrayDeque<Item> aq = new ArrayDeque<>();
        private final Object lock = new Object();
        private final MediaMuxer muxer;
        private final boolean needAudio;
        private Thread thread;
        private boolean closed, started, failed;
        private String error;
        private int vTrack = -1, aTrack = -1;
        private long droppedVideo;
        long aPushed, aDropped, aWritten;
        // 缓冲池：复用 byte[]，避免 120fps 下每秒上百次分配引发 GC 卡顿
        private final ArrayDeque<byte[]> pool = new ArrayDeque<>();
        private static final int POOL_MAX = 48;

        MuxSink(MediaMuxer m, boolean needAudio) {
            this.muxer = m;
            this.needAudio = needAudio;
        }

        void start() {
            thread = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        android.os.Process.setThreadPriority(
                                android.os.Process.THREAD_PRIORITY_BACKGROUND);
                    } catch (Throwable ignore) {
                    }
                    loop();
                }
            }, "capio-mux");
            thread.start();
        }

        boolean isStarted() {
            synchronized (lock) { return started; }
        }

        String failure() {
            synchronized (lock) { return error; }
        }

        void setFormat(int track, MediaFormat f) {
            Item it = new Item();
            it.track = track;
            it.fmt = f;
            synchronized (lock) {
                (track == RecorderConfig.TRACK_V ? vq : aq).add(it);
                lock.notifyAll();
            }
        }

        /** 编码线程调用：从池里取一块缓冲，把 codec buffer 拷进去 */
        byte[] alloc(int size, boolean video) {
            synchronized (pool) {
                byte[] b = pool.pollFirst();
                if (b != null && b.length >= size) return b;
            }
            return new byte[size];
        }

        void recycle(byte[] b) {
            if (b == null) return;
            synchronized (pool) {
                if (pool.size() < POOL_MAX) pool.addLast(b);
            }
        }

        void pushVideo(byte[] d, int len, long ptsUs, int flags) {
            Item it = new Item();
            it.track = RecorderConfig.TRACK_V;
            it.data = d;
            it.len = len;
            it.ptsUs = ptsUs;
            it.flags = flags;
            synchronized (lock) {
                if (vq.size() >= V_LIMIT) {
                    Item old = vq.pollFirst();
                    if (old != null && old.fmt == null) {
                        droppedVideo++;
                        recycle(old.data);
                    } else if (old != null) {
                        vq.addFirst(old);          // 格式帧不能丢
                    }
                }
                vq.add(it);
                lock.notifyAll();
            }
        }

        void pushAudio(byte[] d, int len, long ptsUs, int flags) {
            Item it = new Item();
            it.track = RecorderConfig.TRACK_A;
            it.data = d;
            it.len = len;
            it.ptsUs = ptsUs;
            it.flags = flags;
            synchronized (lock) {
                if (audioGaveUp || started && aTrack < 0) { aDropped++; recycle(d); return; }
                if (aq.size() >= A_LIMIT) { aDropped++; recycle(d); return; }
                aq.add(it);
                lock.notifyAll();
            }
        }

        void close() {
            synchronized (lock) {
                closed = true;
                lock.notifyAll();
            }
        }

        /** 关闭并等写线程排空；返回是否正常 */
        boolean closeAndWait(long ms) {
            close();
            try {
                if (thread != null) thread.join(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return thread != null && !thread.isAlive() && !failed;
        }

        private Item take() {
            synchronized (lock) {
                while (true) {
                    Item v = vq.peekFirst();
                    Item a = aq.peekFirst();

                    // 格式帧永远优先（启动前必须先处理完）
                    if (v != null && v.fmt != null) return vq.pollFirst();
                    if (a != null && a.fmt != null) return aq.pollFirst();

                    if (started) {
                        // 已启动：数据帧按 PTS 交错
                        Item pick = null;
                        if (v != null && a != null) {
                            pick = (v.ptsUs <= a.ptsUs + 40000L) ? vq.pollFirst() : aq.pollFirst();
                        } else if (v != null) {
                            pick = vq.pollFirst();
                        } else if (a != null) {
                            pick = aq.pollFirst();
                        }
                        if (pick != null) return pick;
                    } else {
                        // 未启动：数据帧原地不动（关键：不能取出再塞回去，否则自旋）
                        if (firstDataAt == 0 && (v != null || a != null)) {
                            firstDataAt = SystemClock.elapsedRealtime();
                        }
                        if (firstDataAt != 0
                                && SystemClock.elapsedRealtime() - firstDataAt > 1500) {
                            audioGaveUp = true;     // 音频不来了，先只录视频
                            try {
                                tryStart();
                            } catch (Throwable t) {
                                failed = true;
                                error = "muxer 启动失败：" + t.getMessage();
                                return null;
                            }
                        }
                    }

                    if (closed) {
                        if (!started) return null;                  // 没启动就结束，数据丢弃
                        if (vq.isEmpty() && aq.isEmpty()) return null;
                    }
                    try {
                        lock.wait(20);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return null;
                    }
                }
            }
        }

        private long lastWrittenPts = -1000000L;
        private long firstDataAt;
        private boolean audioGaveUp;

        private void tryStart() throws Exception {
            if (started) return;
            if (vTrack < 0) return;
            if (needAudio && aTrack < 0 && !audioGaveUp) return;
            muxer.start();
            started = true;
        }

        private void loop() {
            try {
                while (true) {
                    Item it = take();
                    if (it == null) break;
                    if (it.fmt != null) {
                        if (started) {
                            if (it.track == RecorderConfig.TRACK_A) {
                                audioGaveUp = true;
                                Log.w(TAG, "音频轨晚于启动到达，本次不录声音");
                            }
                            continue;
                        }
                        if (it.track == RecorderConfig.TRACK_V) vTrack = muxer.addTrack(it.fmt);
                        else aTrack = muxer.addTrack(it.fmt);
                        tryStart();
                        continue;
                    }
                    if (!started) {
                        tryStart();
                        continue;
                    }
                    MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
                    bi.set(0, it.data.length, it.ptsUs, it.flags);
                    muxer.writeSampleData(it.track == RecorderConfig.TRACK_V ? vTrack : aTrack,
                            ByteBuffer.wrap(it.data, 0, it.len), bi);
                    lastWrittenPts = Math.max(lastWrittenPts, it.ptsUs);
                    if (it.track == RecorderConfig.TRACK_A) aWritten++;
                    recycle(it.data);
                }
                if (started) {
                    try { muxer.stop(); } catch (Throwable t) {
                        synchronized (lock) {
                            failed = true;
                            error = "muxer 停止失败：" + t.getMessage();
                        }
                    }
                }
            } catch (Throwable t) {
                synchronized (lock) {
                    failed = true;
                    error = "写盘线程出错：" + t.getClass().getSimpleName()
                            + (t.getMessage() == null ? "" : " " + t.getMessage());
                }
                Log.e(TAG, "mux sink failed", t);
            }
        }
    }

    // --------------------------------------------------------------- 收尾

    private void onThreadDone() {
        boolean last;
        synchronized (doneLock) {
            threadDone++;
            last = threadDone >= threadTotal;
        }
        if (last) finishUp();
    }

    private void finishUp() {
        synchronized (doneLock) {
            if (released) return;
            released = true;
        }

        boolean ok;

        releaseDisplay();

        // 先停裁剪渲染层（它往编码器面里画），再stop编码器
        if (cropRenderer != null) {
            cropFramesFinal = cropRenderer.frames();
            cropUpstreamFinal = cropRenderer.incoming();
            cropStatsFinal = cropRenderer.stats();
            try { cropRenderer.stop(); } catch (Throwable t) { Log.w(TAG, "crop renderer stop", t); }
            note("crop frames=" + cropFramesFinal + " " + cropStatsFinal);
            cropRenderer = null;
        }

        try { if (vCodec != null) vCodec.stop(); } catch (Throwable t) { }
        try { if (vCodec != null) vCodec.release(); } catch (Throwable t) { }
        vCodec = null;

        try { if (vSurface != null) vSurface.release(); } catch (Throwable t) { }
        vSurface = null;

        stopRecord(micRec);
        micRec = null;
        stopRecord(sysRec);
        sysRec = null;

        try { if (aCodec != null) aCodec.stop(); } catch (Throwable t) { }
        try { if (aCodec != null) aCodec.release(); } catch (Throwable t) { }
        aCodec = null;

        ok = (sink != null) ? sink.isStarted() : muxerStarted;
        if (sink != null) {
            note("sink audio pushed=" + (sink == null ? 0 : sink.aPushed)
                    + " written=" + (sink == null ? 0 : sink.aWritten)
                    + " dropped=" + (sink == null ? 0 : sink.aDropped));
            boolean fine = sink.closeAndWait(4000);
            if (sink.failure() != null) vErr = sink.failure();
            if (!fine) ok = false;
            sink = null;
        }
        synchronized (muxLock) {
            try {
                if (muxer != null && muxerStarted) muxer.stop();
            } catch (Throwable t) {
                Log.e(TAG, "muxer stop failed", t);
                ok = false;
            }
            try { if (muxer != null) muxer.release(); } catch (Throwable t) { }
            muxer = null;
            muxerStarted = false;
        }

        try { if (pfd != null) pfd.close(); } catch (Throwable t) { }
        pfd = null;

        // 区域录制没有画面（渲染层零帧，或屏幕镜像根本没送帧）：绝不保存空文件
        if (cropActive && (cropFramesFinal == 0 || cropUpstreamFinal == 0)) {
            ok = false;
            if (vErr == null || vErr.length() == 0) {
                String st = (cropStatsFinal.length() == 0) ? "渲染层没有启动" : cropStatsFinal;
                vErr = "区域录制没有产生任何画面（" + st
                        + "），已丢弃空文件；详情见 diag.txt 里的 crop 日志";
            }
        }

        try {
            ContentResolver cr = ctx.getContentResolver();
            if (outUri != null && ok) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Video.Media.IS_PENDING, 0);
                cr.update(outUri, cv, null, null);
                // 区域录制：发布后立刻自检成片（时长 + 首帧/中段亮度），全黑直接判失败并删掉
                if (cropActive) {
                    String cropErr = verifyCropOutput();
                    if (cropErr != null) {
                        ok = false;
                        vErr = cropErr;
                    }
                }
            }
            if (outUri != null && !ok) {
                cr.delete(outUri, null, null);
            }
        } catch (Throwable t) {
            Log.w(TAG, "mediastore finalize", t);
        }

        if (ok) {
            note("v pts 首=" + firstWrittenPts + "us 末=" + lastWrittenPtsDst + "us 共 "
                    + vFrames + " 帧 → 视频时长约 "
                    + Math.max(0, (lastWrittenPtsDst - firstWrittenPts) / 1000L) + "ms");
        }

        if (!keepProjection) {
            try { projection.stop(); } catch (Throwable t) { }
        }

        String err;
        if (ok) {
            err = null;
        } else if (abortReason != null && abortReason.length() > 0) {
            err = abortReason;
        } else if (vErr != null && vErr.length() > 0) {
            err = vErr;
        } else {
            err = "没有录到有效数据（编码器未输出帧）"
                    + (cfg.muxThread == 1 ? "；可关闭「写盘线程」开关再试" : "");
        }
        long durMs = Math.max(0, SystemClock.elapsedRealtime() - startWall);
        note("finish ok=" + ok + " frames=" + vFrames + " err=" + err
                + " muxStarted=" + muxerStarted + " audioDisabled=" + audioDisabled);
        lastRunLog = runLog.toString();
        cb.onFinished(ok ? outPath : null, err, vFrames, durMs);
    }

    /**
     * 区域录制成片自检：读回刚写好的 MP4，打印时长/尺寸与首帧、中段 4×4 亮度分布。
     * 返回 null 表示画面正常（或无法解码、无法判定）；返回非 null 表示整片全黑，
     * 调用方必须判失败并删除文件。
     */
    private String verifyCropOutput() {
        if (!cropActive || outUri == null) return null;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(ctx, outUri);
            String dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            String w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            long durMs = 0;
            try { durMs = Long.parseLong(dur); } catch (Throwable ignore) { }
            note("crop 成片自检 时长=" + dur + "ms 尺寸=" + w + "x" + h
                    + " 实际录制=" + (SystemClock.elapsedRealtime() - startWall) + "ms"
                    + "（以文件时长对实际录制时长为准）");

            long avgFirst = -1, avgMid = -1;
            Bitmap b0 = r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b0 == null) {
                note("crop 成片自检 首帧解码失败（拿不到第一帧）");
            } else {
                avgFirst = logFrameGrid("首帧", b0);
                b0.recycle();
            }
            if (durMs > 300) {
                Bitmap bm = r.getFrameAtTime((durMs / 2) * 1000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (bm != null) {
                    avgMid = logFrameGrid("中段", bm);
                    bm.recycle();
                }
            }
            if (avgFirst < 0 && avgMid < 0) {
                note("crop 成片自检 首帧与中段均解码失败，无法确认是否黑片");
                return null;
            }
            boolean firstBlack = avgFirst >= 0 && avgFirst <= 3;
            boolean midBlack = avgMid >= 0 && avgMid <= 3;
            if (firstBlack && (avgMid < 0 || midBlack)) {
                String err = "区域录制成片全黑（首帧亮度平均=" + avgFirst
                        + "，中段=" + avgMid + "），已丢弃；GL 统计："
                        + (cropStatsFinal.length() == 0 ? "无" : cropStatsFinal);
                note("crop 成片自检 " + err);
                return err;
            }
            note("crop 成片自检 画面正常 首帧平均=" + avgFirst
                    + " 中段平均=" + avgMid);
            return null;
        } catch (Throwable t) {
            note("crop 成片自检失败：" + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : " " + t.getMessage()));
            return null;
        } finally {
            try { r.release(); } catch (Throwable ignore) { }
        }
    }

    /** 4×4 网格平均亮度写日志，返回平均亮度 */
    private long logFrameGrid(String label, Bitmap bm) {
        int gw = 4, gh = 4;
        StringBuilder sb = new StringBuilder(64);
        long all = 0;
        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                int x0 = gx * bm.getWidth() / gw;
                int x1 = Math.max(x0 + 1, (gx + 1) * bm.getWidth() / gw);
                int y0 = gy * bm.getHeight() / gh;
                int y1 = Math.max(y0 + 1, (gy + 1) * bm.getHeight() / gh);
                long sum = 0;
                int n = 0;
                for (int y = y0; y < y1; y += 4) {
                    for (int x = x0; x < x1; x += 4) {
                        int c = bm.getPixel(x, y);
                        sum += ((c >> 16 & 0xFF) * 299 + (c >> 8 & 0xFF) * 587
                                + (c & 0xFF) * 114) / 1000;
                        n++;
                    }
                }
                long v = n == 0 ? 0 : sum / n;
                all += v;
                sb.append(v).append(gx == gw - 1 ? (gy == gh - 1 ? "" : "/") : ",");
            }
        }
        long avg = all / (gw * gh);
        note("crop 成片自检 " + label + "亮度(4x4)=" + sb + " 平均=" + avg
                + (avg <= 3 ? " ← 整帧全黑（取样或着色器没出画面）" : ""));
        return avg;
    }

    private static void stopRecord(AudioRecord rec) {        if (rec == null) return;
        try {
            if (rec.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) rec.stop();
        } catch (Throwable t) { }
        try { rec.release(); } catch (Throwable t) { }
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
