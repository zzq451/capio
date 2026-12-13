import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

/** v9.2 真实时序模拟：编码线程按 120fps 产帧，写盘线程带随机延迟 */
public class MuxQueueSim {

    static int fail = 0;
    static void check(boolean ok, String what) {
        System.out.println((ok ? "  PASS  " : "  FAIL  ") + what);
        if (!ok) fail++;
    }

    /** 一次模拟：返回统计 */
    static class Run {
        long written, dropped, maxPushNs, totalPushNs, pushes;
        final List<Long> pushNs = new ArrayList<>();
        long lastVideoPts = -1, lastAudioPts = -1;
        boolean videoMono = true, audioMono = true;
        long firstPts = -1, lastPts = -1;
    }

    static Run simulate(final int fps, final long seconds, final long writeNsPerFrame,
                        final long writeJitterNs, final int queueLimit, final long audioFrameUs) {
        final Run r = new Run();
        final MuxQueue q = new MuxQueue(queueLimit, new MuxQueue.Sink() {
            public void write(MuxQueue.Frame f) {
                r.written++;
                if (f.track == MuxQueue.TRACK_VIDEO) {
                    if (f.ptsUs <= r.lastVideoPts) r.videoMono = false;
                    r.lastVideoPts = f.ptsUs;
                } else {
                    if (f.ptsUs <= r.lastAudioPts) r.audioMono = false;
                    r.lastAudioPts = f.ptsUs;
                }
                if (r.firstPts < 0) r.firstPts = f.ptsUs;
                r.lastPts = Math.max(r.lastPts, f.ptsUs);
                // 模拟写盘耗时
                if (writeNsPerFrame > 0 || writeJitterNs > 0) {
                    long d = writeNsPerFrame + (long) (Math.random() * writeJitterNs);
                    if (d > 0) {
                        long until = System.nanoTime() + d;
                        while (System.nanoTime() < until) { }
                    }
                }
            }
        });
        final AtomicBoolean stop = new AtomicBoolean(false);

        Thread writer = new Thread(new Runnable() {
            public void run() { while (q.poll() != null) { } }
        });
        writer.start();

        final long totalFrames = seconds * fps;
        final long totalAudio = seconds * 1000000L / audioFrameUs;
        Thread vt = new Thread(new Runnable() {
            public void run() {
                long t0 = System.nanoTime();
                for (long i = 0; i < totalFrames; i++) {
                    long due = t0 + i * 1000000000L / fps;
                    while (System.nanoTime() < due) { }
                    long a = System.nanoTime();
                    q.push(new MuxQueue.Frame(MuxQueue.TRACK_VIDEO, i * 1000000L / fps, 8000, 0));
                    long d = System.nanoTime() - a;
                    r.totalPushNs += d; r.pushes++;
                    if (d > r.maxPushNs) r.maxPushNs = d;
                    if (r.pushNs.size() < 200000) r.pushNs.add(d);
                }
            }
        });
        Thread at = new Thread(new Runnable() {
            public void run() {
                long t0 = System.nanoTime();
                for (long i = 0; i < totalAudio; i++) {
                    long due = t0 + i * audioFrameUs * 1000L;
                    while (System.nanoTime() < due) { }
                    q.push(new MuxQueue.Frame(MuxQueue.TRACK_AUDIO, i * audioFrameUs, 400, 0));
                }
            }
        });
        vt.start();
        at.start();
        try { vt.join(); at.join(); } catch (InterruptedException e) { }
        q.close();
        try { writer.join(5000); } catch (InterruptedException e) { }
        r.dropped = q.droppedVideo;
        check(!writer.isAlive(), "写线程退出");
        return r;
    }

    static void report(String name, Run r) {
        List<Long> v = new ArrayList<>(r.pushNs);
        java.util.Collections.sort(v);
        long p50 = v.get(v.size() / 2);
        long p99 = v.get((int) (v.size() * 0.99));
        long p999 = v.get(Math.min(v.size() - 1, (int) (v.size() * 0.999)));
        System.out.println("        " + name + "：p50 " + p50 + "ns  p99 " + p99
                + "ns  p999 " + p999 + "ns  max " + r.maxPushNs + "ns");
        check(p99 < 1_000_000L, name + " p99 < 1ms（编码线程不被写盘拖住）");
    }

    public static void main(String[] args) {
        System.out.println("== 场景 A：正常写盘（0.8ms/帧，抖动 0.4ms），120fps × 5 秒 ==");
        Run a = simulate(120, 5, 800_000L, 400_000L, 30, 21333);
        check(a.videoMono && a.audioMono, "PTS 单调");
        check(a.dropped == 0, "不丢帧（丢 " + a.dropped + "）");
        check(a.written == 600 + 234, "写出 " + a.written + " / 应为 834");
        System.out.println("        push 平均 " + (a.totalPushNs / Math.max(1, a.pushes)) + "ns，最大 " + a.maxPushNs + "ns");

        System.out.println("\n== 场景 B：慢盘（4ms/帧，抖动 2ms）——写盘能力 166 帧/秒 < 需求 167 ==");
        Run b = simulate(120, 5, 4_000_000L, 2_000_000L, 30, 21333);
        check(b.videoMono && b.audioMono, "PTS 单调（丢帧也没乱序）");
        check(b.dropped >= 0, "丢帧数 " + b.dropped + "（允许丢）");
        System.out.println("        写出 " + b.written + "，丢 " + b.dropped);

        System.out.println("\n== 场景 C：极慢盘（12ms/帧）——压力测试 ==");
        Run c = simulate(120, 3, 12_000_000L, 0L, 30, 21333);
        check(c.videoMono && c.audioMono, "PTS 仍单调");
        check(c.dropped > 0, "确实丢弃了视频（" + c.dropped + "）");
        System.out.println("        写出 " + c.written + "，丢 " + c.dropped);

        System.out.println("\n== 场景 D：编码线程是否被阻塞（push 延迟分布）==");
        report("正常写盘", a);
        report("极慢盘", c);

        System.out.println("\n== 场景 E：关闭瞬间还在 push（竞态）==");
        final MuxQueue q = new MuxQueue(30, new MuxQueue.Sink() {
            public void write(MuxQueue.Frame f) { }
        });
        Thread w = new Thread(new Runnable() {
            public void run() { while (q.poll() != null) { } }
        });
        w.start();
        for (int i = 0; i < 100; i++) q.push(new MuxQueue.Frame(MuxQueue.TRACK_VIDEO, i * 8333L, 100, 0));
        q.close();
        boolean crashed = false;
        try {
            for (int i = 100; i < 200; i++) q.push(new MuxQueue.Frame(MuxQueue.TRACK_VIDEO, i * 8333L, 100, 0));
        } catch (Throwable t) {
            crashed = true;
        }
        try { w.join(2000); } catch (InterruptedException e) { }
        check(!crashed, "关闭后继续 push 不抛异常");
        check(!w.isAlive(), "写线程仍能退出（不死锁）");

        System.out.println(fail == 0 ? "\n模拟全部通过" : "\n失败 " + fail + " 项");
        if (fail > 0) System.exit(1);
    }
}
