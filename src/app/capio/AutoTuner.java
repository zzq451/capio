package app.capio;

/**
 * 自动调参：按「设备能力 + 实测吞吐」算出该用什么尺寸/帧率/码率。
 *
 * 输入：画布方向、屏幕刷新率、编码器上限、实测像素吞吐（兆像素/秒）。
 * 两种取向：
 *   - 画质优先：先把尺寸拉满，帧率保 60；超预算才缩尺寸
 *   - 帧率优先：先把帧率钉到屏幕刷新率，再找预算内最大尺寸
 */
public class AutoTuner {

    /** 兜底吞吐（兆像素/秒）：1004x2176@58 ≈ 127 */
    public static final double DEFAULT_MPPS = 130.0;
    /** 实测到的最好吞吐，会随着录制被更新 */
    public static volatile double measuredMpps = 0;

    public static final class Result {
        public int w, h, fps, bitrate;
        public String why = "";
    }

    public static final int MODE_QUALITY = 0;
    public static final int MODE_BALANCED = 1;
    public static final int MODE_FPS = 2;

    public static Result tune(int mode, int canvasW, int canvasH,
                              float panelHz, int capW, int capH) {
        double base = measuredMpps > 40 ? Math.max(measuredMpps, 90) : DEFAULT_MPPS;
        Result r = new Result();
        double panel = panelHz > 30f ? Math.round(panelHz) : 60;

        double maxScale = 1.0;
        if (capW > 0 && capH > 0) {
            maxScale = Math.min(1.0, Math.min(capW / (double) canvasW, capH / (double) canvasH));
        }

        // 留 8% 容差：略超预算不会真的掉帧，但能保住满尺寸
        double budget = base * 1e6 * 1.08;
        int fps;
        double scale = maxScale;
        double bpp;

        if (mode == MODE_FPS) {
            fps = (int) panel;
            bpp = 0.18;
        } else {
            // 画质/平衡都不追高刷新率，稳定 60 帧
            fps = (int) Math.min(60, panel);
            bpp = (mode == MODE_QUALITY) ? 0.35 : 0.20;
        }
        while (scale > 0.25 && px(canvasW, canvasH, scale) * fps > budget) {
            scale *= 0.98;
        }

        r.w = even((int) Math.round(canvasW * scale));
        r.h = even((int) Math.round(canvasH * scale));
        r.fps = fps;

        double pps = (double) r.w * r.h * r.fps;
        long want = (long) (pps * bpp);   // bit/s
        r.bitrate = stepBitrate(want);

        StringBuilder why = new StringBuilder();
        why.append(mode == MODE_QUALITY ? "画质优先" : (mode == MODE_BALANCED ? "平衡" : "帧率优先"))
                .append("：");
        why.append(r.w).append('×').append(r.h).append(" @").append(r.fps).append("fps");
        why.append(" · ").append(r.bitrate / 1000000).append(" Mbps");
        why.append("。依据：屏幕 ").append(Math.round(panel)).append("Hz，");
        why.append("编码器上限 ").append(capW).append('×').append(capH).append("，");
        why.append("实测吞吐约 ").append(Math.round(base)).append(" 兆像素/秒");
        r.why = why.toString();
        return r;
    }

    private static double px(int w, int h, double scale) {
        return (double) w * scale * h * scale;
    }

    private static int stepBitrate(long want) {
        int[] steps = {4, 8, 16, 30, 60, 100, 150, 200};
        for (int i = 0; i < steps.length; i++) {
            if (want <= (long) steps[i] * 1000000) return steps[i] * 1000000;
        }
        return 200 * 1000000;
    }

    private static int even(int v) {
        if (v < 2) return 2;
        return (v & 1) == 0 ? v : v - 1;
    }
}
