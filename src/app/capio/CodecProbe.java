package app.capio;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.util.Range;

/**
 * 编码器能力查询与选码器。
 *
 * 为什么要自己挑：MediaCodec.createEncoderByType() 只按 MIME 找「第一个」匹配的编码器，
 * 在不少机型上会落到软件编码器（或能力受限的那一个）上，表现就是分辨率被压到 1080p 附近、
 * 帧率上不去。这里显式按「支持目标尺寸 → 硬件 → 像素能力」挑，并把结果告诉用户。
 */
public class CodecProbe {

    public static final class Info {
        public boolean found;
        public String name = "";
        public boolean hardware;
        public int minW, maxW, minH, maxH;
        public double maxFps;
        public String text = "";
    }

    public static final class Plan {
        public String codecName;
        public boolean hardware;
        public int w, h, fps;
        public int capW, capH;
        public boolean adjusted;
        public String encoderText = "";
    }

    // ------------------------------------------------------------------ 基础

    private static boolean hasType(MediaCodecInfo ci, String mime) {
        try {
            String[] types = ci.getSupportedTypes();
            for (int i = 0; i < types.length; i++) {
                if (types[i].equalsIgnoreCase(mime)) return true;
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    private static MediaCodecInfo.VideoCapabilities vcOf(MediaCodecInfo ci, String mime) {
        try {
            MediaCodecInfo.CodecCapabilities caps = ci.getCapabilitiesForType(mime);
            return caps == null ? null : caps.getVideoCapabilities();
        } catch (Throwable t) {
            return null;
        }
    }

    private static long areaOf(MediaCodecInfo.VideoCapabilities vc) {
        try {
            return (long) vc.getSupportedWidths().getUpper() * vc.getSupportedHeights().getUpper();
        } catch (Throwable t) {
            return 0;
        }
    }

    private static boolean sizeOk(MediaCodecInfo.VideoCapabilities vc, int w, int h) {
        if (w < 32 || h < 32) return false;
        try {
            return vc.isSizeSupported(w, h);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean rateOk(MediaCodecInfo.VideoCapabilities vc, int w, int h, int fps) {
        try {
            Range<Double> r = vc.getSupportedFrameRatesFor(w, h);
            return fps <= r.getUpper() + 0.5;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 挑一个最适合的编码器。
     * 打分：能编目标尺寸 +4、能编目标帧率 +4、硬件 +2；同分比像素能力。
     */
    private static MediaCodecInfo choose(String mime, int w, int h, int fps) {
        MediaCodecInfo best = null;
        MediaCodecInfo.VideoCapabilities bestVc = null;
        int bestScore = -1;
        long bestArea = -1;
        try {
            MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
            MediaCodecInfo[] all = list.getCodecInfos();
            for (int i = 0; i < all.length; i++) {
                MediaCodecInfo ci = all[i];
                try {
                    if (!ci.isEncoder()) continue;
                } catch (Throwable t) {
                    continue;
                }
                if (!hasType(ci, mime)) continue;
                MediaCodecInfo.VideoCapabilities vc = vcOf(ci, mime);
                if (vc == null) continue;

                boolean sOk = (w > 0 && h > 0) && sizeOk(vc, w, h);
                boolean rOk = sOk && fps > 0 && rateOk(vc, w, h, fps);
                boolean hw;
                try {
                    hw = ci.isHardwareAccelerated();
                } catch (Throwable t) {
                    hw = false;
                }
                int score = (sOk ? 4 : 0) + (rOk ? 4 : 0) + (hw ? 2 : 0);
                long area = areaOf(vc);

                if (score > bestScore || (score == bestScore && area > bestArea)) {
                    bestScore = score;
                    bestArea = area;
                    best = ci;
                    bestVc = vc;
                }
            }
        } catch (Throwable ignore) {
        }
        return best;
    }

    // ------------------------------------------------------------------ 对外

    /** 界面展示用：这台机某编码格式的最强编码器能力 */
    public static Info probe(String mime) {
        Info out = new Info();
        MediaCodecInfo ci = choose(mime, 0, 0, 0);
        if (ci == null) {
            out.text = "系统里没有可用的编码器";
            return out;
        }
        MediaCodecInfo.VideoCapabilities vc = vcOf(ci, mime);
        if (vc == null) {
            out.text = "读取编码器能力失败";
            return out;
        }
        try {
            out.found = true;
            out.name = ci.getName();
            try {
                out.hardware = ci.isHardwareAccelerated();
            } catch (Throwable ignore) {
            }
            out.minW = vc.getSupportedWidths().getLower();
            out.maxW = vc.getSupportedWidths().getUpper();
            out.minH = vc.getSupportedHeights().getLower();
            out.maxH = vc.getSupportedHeights().getUpper();
            out.maxFps = vc.getSupportedFrameRates().getUpper();
            out.text = (out.hardware ? "硬件" : "软件") + " · " + shortName(out.name)
                    + " · 最大 " + out.maxW + "×" + out.maxH
                    + " · " + Math.round(out.maxFps) + "fps";
        } catch (Throwable t) {
            out.found = false;
            out.text = "读取编码器能力失败";
        }
        return out;
    }

    /** 决定实际怎么编：选码器 + 把尺寸/帧率收进它的能力范围 */
    public static Plan plan(String mime, int w, int h, int fps) {
        Plan p = new Plan();
        int ew = even(w);
        int eh = even(h);
        int ef = fps > 0 ? fps : 30;
        if (app.capio.RecorderConfig.noClamp) {
            // 用户关掉收口（不想掉分辨率）：保留尺寸，把帧率降到该编码器在该尺寸下能做到的最大值
            p.w = ew; p.h = eh; p.fps = ef; p.adjusted = false;
            MediaCodecInfo ci = choose(mime, ew, eh, ef);
            if (ci == null) ci = choose(mime, ew, eh, Math.min(ef, 30));
            if (ci == null) ci = choose(mime, ew, eh, 15);
            if (ci != null) {
                p.codecName = ci.getName();
                try { p.hardware = ci.isHardwareAccelerated(); } catch (Throwable ignore) { }
                MediaCodecInfo.VideoCapabilities vc = vcOf(ci, mime);
                try {
                    Range<Double> fr = vc.getSupportedFrameRatesFor(ew, eh);
                    if (fr != null && fr.getUpper() != null && !app.capio.RecorderConfig.noClampFps) {
                        int up = (int) Math.floor(fr.getUpper());
                        if (up >= 1 && p.fps > up) {
                            p.fps = up;
                            p.adjusted = true;      // 只降了帧率，分辨率没变
                        }
                    }
                } catch (Throwable ignore) { }
            }
            return p;
        }

        MediaCodecInfo ci = choose(mime, ew, eh, ef);
        if (ci == null) {
            p.w = ew;
            p.h = eh;
            p.fps = ef;
            return p;
        }
        MediaCodecInfo.VideoCapabilities vc = vcOf(ci, mime);
        p.codecName = ci.getName();
        try {
            p.hardware = ci.isHardwareAccelerated();
        } catch (Throwable ignore) {
        }

        int wa = 16;
        int ha = 16;
        try {
            wa = Math.max(2, vc.getWidthAlignment());
            ha = Math.max(2, vc.getHeightAlignment());
            p.capW = vc.getSupportedWidths().getUpper();
            p.capH = vc.getSupportedHeights().getUpper();
        } catch (Throwable ignore) {
        }

        int tw = alignDown(ew, wa);
        int th = alignDown(eh, ha);
        boolean ok = sizeOk(vc, tw, th);

        if (!ok) {
            // 先按编码器上限等比收
            try {
                int capH = vc.getSupportedHeights().getUpper();
                int capW = vc.getSupportedWidths().getUpper();
                if (th > capH) {
                    double k = capH / (double) th;
                    tw = alignDown((int) Math.round(tw * k), wa);
                    th = alignDown(capH, ha);
                }
                if (tw > capW) {
                    double k = capW / (double) tw;
                    th = alignDown((int) Math.round(th * k), ha);
                    tw = alignDown(capW, wa);
                }
                ok = sizeOk(vc, tw, th);
            } catch (Throwable ignore) {
            }
        }

        if (!ok) {
            double s = 1.0;
            for (int i = 0; i < 90; i++) {
                s *= 0.97;
                int cw = alignDown((int) Math.round(ew * s), wa);
                int ch = alignDown((int) Math.round(eh * s), ha);
                if (cw < 32 || ch < 32) break;
                if (sizeOk(vc, cw, ch)) {
                    tw = cw;
                    th = ch;
                    ok = true;
                    break;
                }
            }
        }

        if (!ok) {
            tw = alignDown(Math.min(ew, 1280), wa);
            th = alignDown(Math.min(eh, 720), ha);
        }

        // 实测：上报高度上限 2176 的编码器仍能编 1080x2340 原生竖屏（别的录屏软件也是这么录的），
        // 只要请求的就是屏幕本身尺寸，就按原生放行，不再误收口
        if (!ok && ew == app.capio.RecorderConfig.screenW
                && eh == app.capio.RecorderConfig.screenH) {
            tw = ew;
            th = eh;
            ok = true;
        }

        int tf = ef;
        try {
            Range<Double> fr = vc.getSupportedFrameRatesFor(tw, th);
            if (!app.capio.RecorderConfig.noClampFps && tf > fr.getUpper()) {
                tf = (int) Math.max(1, Math.floor(fr.getUpper()));
            }
        } catch (Throwable ignore) {
        }

        p.w = tw;
        p.h = th;
        p.fps = tf;
        p.adjusted = (tw != ew || th != eh || tf != ef);
        p.encoderText = (p.hardware ? "硬件" : "软件") + " · " + shortName(p.codecName);        return p;
    }

    private static String shortName(String name) {
        if (name == null) return "?";
        return name.replace(".encoder", "").replace(".hisi", "").replace(".qti", "");
    }

    private static int alignDown(int v, int align) {
        if (align < 2) align = 2;
        int r = v - (v % align);
        return r < 2 ? 2 : r;
    }

    private static int even(int v) {
        if (v < 2) return 2;
        return (v & 1) == 0 ? v : v - 1;
    }
}
