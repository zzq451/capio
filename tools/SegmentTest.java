import java.util.ArrayList;
import java.util.List;

/** 验证「自动分段」与写盘队列的交接协议：排空 → 停 muxer → 新段 */
public class SegmentTest {
    static int fail = 0;
    static void check(boolean ok, String what) {
        System.out.println((ok ? "  PASS  " : "  FAIL  ") + what);
        if (!ok) fail++;
    }

    static class FakeMuxer {
        final String name;
        boolean started, stopped;
        int frames;
        long lastVideoPts = -1;
        boolean wroteAfterStop = false;
        FakeMuxer(String n) { name = n; }
        void start() { started = true; }
        void write(MuxQueue.Frame f) {
            if (stopped) { wroteAfterStop = true; return; }
            if (!started) throw new IllegalStateException("write before start");
            frames++;
            if (f.track == MuxQueue.TRACK_VIDEO) lastVideoPts = f.ptsUs;
        }
        void stop() { stopped = true; }
    }

    /** 一段：生产者灌 N 帧，然后关闭队列、排空、停 muxer */
    static void runSegment(FakeMuxer mx, int frames, long startPts, long writeNs, int limit) {
        final MuxQueue q = new MuxQueue(limit, new MuxQueue.Sink() {
            public void write(MuxQueue.Frame f) {
                mx.write(f);
                if (writeNs > 0) {
                    long until = System.nanoTime() + writeNs;
                    while (System.nanoTime() < until) { }
                }
            }
        });
        Thread w = new Thread(new Runnable() {
            public void run() { while (q.poll() != null) { } }
        });
        w.start();
        mx.start();
        long base = startPts;
        for (int i = 0; i < frames; i++) {
            q.push(new MuxQueue.Frame(MuxQueue.TRACK_VIDEO, base + i * 8333L, 8000, 0));
        }
        q.close();                                  // 1. 停止入队
        try { w.join(8000); } catch (InterruptedException e) { }   // 2. 等写线程排空
        mx.stop();                                  // 3. 才停 muxer
    }

    public static void main(String[] a) {
        System.out.println("== 两段连续录制（每段 300 帧，写盘 2ms/帧）==");
        FakeMuxer m1 = new FakeMuxer("seg1");
        FakeMuxer m2 = new FakeMuxer("seg2");
        runSegment(m1, 300, 0, 2_000_000L, 30);
        runSegment(m2, 300, 3_000_000L, 2_000_000L, 30);

        check(!m1.wroteAfterStop && !m2.wroteAfterStop, "停止后没有任何写入（否则 muxer 会抛异常）");
        check(m1.started && m1.stopped, "段1 正常 start/stop");
        check(m2.started && m2.stopped, "段2 正常 start/stop");
        long expect1 = 299 * 8333L;
        check(Math.abs(m1.lastVideoPts - expect1) < 20000, "段1 末帧 PTS " + (m1.lastVideoPts / 1000) + "ms ≈ " + (expect1 / 1000) + "ms（写盘慢也不截尾）");
        long expect2 = 3000000L + 299 * 8333L;
        check(Math.abs(m2.lastVideoPts - expect2) < 20000, "段2 末帧 PTS " + (m2.lastVideoPts / 1000) + "ms ≈ " + (expect2 / 1000) + "ms");
        check(m1.frames <= 300 && m2.frames <= 300, "帧没有串到别的段（段1 " + m1.frames + "，段2 " + m2.frames + "）");
        System.out.println(fail == 0 ? "\n通过" : "\n失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
