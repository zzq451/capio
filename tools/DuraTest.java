import java.util.concurrent.atomic.AtomicLong;

public class DuraTest {
    static int fail = 0;
    static void check(boolean ok, String what) {
        System.out.println((ok ? "  PASS  " : "  FAIL  ") + what);
        if (!ok) fail++;
    }

    /** 写盘极慢时，影片时长必须仍然覆盖整段录制 */
    static void durationPreserved(long writeNs, int queueLimit) {
        final AtomicLong lastVideoPts = new AtomicLong(-1);
        final AtomicLong count = new AtomicLong();
        final MuxQueue q = new MuxQueue(queueLimit, new MuxQueue.Sink() {
            public void write(MuxQueue.Frame f) {
                count.incrementAndGet();
                if (f.track == MuxQueue.TRACK_VIDEO) lastVideoPts.set(f.ptsUs);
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
        final int fps = 120, seconds = 4;
        for (int i = 0; i < fps * seconds; i++) {
            q.push(new MuxQueue.Frame(MuxQueue.TRACK_VIDEO, i * 1000000L / fps, 8000, 0));
        }
        q.close();
        try { w.join(8000); } catch (InterruptedException e) { }
        long expectLast = (fps * seconds - 1) * 1000000L / fps;    // ≈ 3.99 秒
        long gotMs = lastVideoPts.get() / 1000;
        check(Math.abs(lastVideoPts.get() - expectLast) < 100000L,
                "写盘 " + (writeNs / 1000) + "µs/帧：末帧 PTS " + gotMs + "ms ≈ " + (expectLast / 1000) + "ms（未截尾）");
        System.out.println("        写出 " + count.get() + " 帧，丢 " + q.droppedVideo);
    }

    public static void main(String[] a) {
        System.out.println("== 时长完整性（4 秒 / 120fps / 480 帧）==");
        durationPreserved(0, 30);
        durationPreserved(2_000_000L, 30);
        durationPreserved(10_000_000L, 30);
        durationPreserved(10_000_000L, 8);
        System.out.println(fail == 0 ? "\n通过" : "\n失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
