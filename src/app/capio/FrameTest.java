package app.capio;

import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 帧率自检：同一块 MediaProjection，分别测
 *   1) 只把镜像接到 ImageReader 上（不编码）—— 镜像能吐多少帧
 *   2) 镜像接到编码器（不写文件）—— 编码链路能吐多少帧
 * 有了这两个数，就能判断瓶颈在镜像侧还是编码侧。
 */
public class FrameTest {

    private static final String TAG = "OBSRec";

    private static final class Counter {
        final AtomicInteger n = new AtomicInteger();
    }

    /** 只镜像，不编码；返回实测帧数 */
    public static int mirrorFrames(MediaProjection projection, int w, int h, int dpi, int ms) {
        ImageReader reader = null;
        VirtualDisplay vd = null;
        HandlerThread ht = null;
        try {
            ht = new HandlerThread("frame-test");
            ht.start();
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
            final Counter c = new Counter();
            reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override
                public void onImageAvailable(ImageReader r) {
                    try {
                        Image img = r.acquireLatestImage();
                        if (img != null) {
                            c.n.incrementAndGet();
                            img.close();
                        }
                    } catch (Throwable ignore) {
                    }
                }
            }, new Handler(ht.getLooper()));

            vd = projection.createVirtualDisplay("ft-mirror", w, h, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, null);

            SystemClock.sleep(400);
            c.n.set(0);
            SystemClock.sleep(ms);
            return c.n.get();
        } catch (Throwable t) {
            Log.w(TAG, "mirrorFrames failed", t);
            return -1;
        } finally {
            if (vd != null) try { vd.release(); } catch (Throwable ignore) { }
            if (reader != null) try { reader.close(); } catch (Throwable ignore) { }
            if (ht != null) {
                try { ht.quitSafely(); } catch (Throwable ignore) { }
            }
        }
    }

    /** 镜像 + 编码（不写文件）；返回编码器输出的帧数 */
    public static int encodeFrames(MediaProjection projection, String mime, String codecName,
                                   int w, int h, int fps, int dpi, int ms) {
        MediaCodec codec = null;
        Surface surface = null;
        VirtualDisplay vd = null;
        HandlerThread ht = null;
        try {
            MediaFormat f = MediaFormat.createVideoFormat(mime, w, h);
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            f.setInteger(MediaFormat.KEY_BIT_RATE, 40000000);
            f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
            try {
                f.setInteger(MediaFormat.KEY_OPERATING_RATE, fps);
            } catch (Throwable ignore) {
            }

            if (codecName != null) {
                try {
                    codec = MediaCodec.createByCodecName(codecName);
                } catch (Throwable t) {
                    codec = null;
                }
            }
            if (codec == null) codec = MediaCodec.createEncoderByType(mime);
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface = codec.createInputSurface();
            codec.start();

            vd = projection.createVirtualDisplay("ft-enc", w, h, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null);

            SystemClock.sleep(400);
            final Counter c = new Counter();
            final MediaCodec fc = codec;
            ht = new HandlerThread("frame-test-enc");
            ht.start();
            final long endAt = SystemClock.elapsedRealtime() + ms;

            Thread drain = new Thread(new Runnable() {
                @Override
                public void run() {
                    MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                    while (SystemClock.elapsedRealtime() < endAt) {
                        try {
                            int idx = fc.dequeueOutputBuffer(info, 10000);
                            if (idx >= 0) {
                                if (info.size > 0) c.n.incrementAndGet();
                                fc.releaseOutputBuffer(idx, false);
                            }
                        } catch (Throwable t) {
                            break;
                        }
                    }
                }
            }, "frame-test-drain");
            drain.start();
            drain.join(ms + 3000);
            return c.n.get();
        } catch (Throwable t) {
            Log.w(TAG, "encodeFrames failed", t);
            return -1;
        } finally {
            if (vd != null) try { vd.release(); } catch (Throwable ignore) { }
            if (surface != null) try { surface.release(); } catch (Throwable ignore) { }
            if (codec != null) {
                try { codec.stop(); } catch (Throwable ignore) { }
                try { codec.release(); } catch (Throwable ignore) { }
            }
            if (ht != null) {
                try { ht.quitSafely(); } catch (Throwable ignore) { }
            }
        }
    }

    /** 跑完整套，返回给人看的报告 */
    public static String runAll(MediaProjection projection, int dpi, int ms) {
        StringBuilder sb = new StringBuilder();
        int[][] sizes = new int[][]{
                {1004, 2176},   // 竖屏（原生缩放）
                {2340, 1080},   // 横屏原生
        };
        String[] names = new String[]{"竖屏 1004x2176", "横屏 2340x1080"};

        for (int i = 0; i < sizes.length; i++) {
            int w = sizes[i][0];
            int h = sizes[i][1];
            int mirror = mirrorFrames(projection, w, h, dpi, ms);
            int enc = encodeFrames(projection, MediaFormat.MIMETYPE_VIDEO_HEVC,
                    null, w, h, 120, dpi, ms);
            int encAvc = encodeFrames(projection, MediaFormat.MIMETYPE_VIDEO_AVC,
                    null, w, h, 120, dpi, ms);
            sb.append(names[i])
                    .append("  镜像 ").append(rate(mirror, ms))
                    .append("  |  H.265 编码 ").append(rate(enc, ms))
                    .append("  |  H.264 编码 ").append(rate(encAvc, ms))
                    .append('\n');
        }
        return sb.toString();
    }

    private static String rate(int frames, int ms) {
        if (frames < 0) return "失败";
        return Math.round(frames * 1000f / ms) + "fps";
    }
}
