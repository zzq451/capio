import java.util.ArrayList;
import java.util.List;

public class MuxQueueTest {

    static int fail = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  PASS  " : "  FAIL  ") + what);
        if (!ok) fail++;
    }

    public static void main(String[] a) {
        testOrdering();
        testOverload();
        testAudioNeverDropped();
        testEosFlush();
        testRealtime();
        System.out.println(fail == 0 ? "\n全部通过" : "\n失败 " + fail + " 项");
        if (fail > 0) System.exit(1);
    }

    /** 1. 两条轨道各自 PTS 必须严格递增，否则 muxer 会报错 */
    static void testOrdering() {
        System.out.println("[1] PTS 单调性");
        final List<MuxQueue.Frame> out = new ArrayList<>();
        MuxQueue q = new MuxQueue(30, new MuxQueue.Sink() {
            public void write(MuxQueue.Frame f) { out.add(f); }
        });
        // 视频 120fps，音频 48000/1024≈21.3ms 一帧；写线程同时消费（真实场景）
        final MuxQueue qq = q;
        Thread writer = new Thread(new Runnable() {
            public void run() { while (qq.poll() != null) { } }
        });
        writer.start();
        long vt = 0, at = 0;
        for (int i = 0; i < 600; i++) {
            q.push(new MuxQueue.Frame(MuxQueue.TRACK_VIDEO, vt, 8000, 0));
            vt += 8333;
            if (i % 24 == 0) {
                q.push(new MuxQueue.Frame(MuxQueue.TRACK_AUDIO, at, 400, 0));
                at += 20000;
            }
            while (q.pendingVideo() > 8) {
                try { Thread.sleep(1); } catch (InterruptedException e) { break; }
            }
        }
        q.close();
        try { writer.join(3000); } catch (InterruptedException e) { }
        long lastV = -1, lastA = -1;
        boolean mono = true;
        for (MuxQueue.Frame x : out) {
            if (x.track == MuxQueue.TRACK_VIDEO) {
                if (x.ptsUs <= lastV) mono = false;
                lastV = x.ptsUs;
            } else {
                if (x.ptsUs <= lastA) mono = false;
                lastA = x.ptsUs;
            }
        }
        check(mono, "每轨 PTS 严格递增");
        check(q.droppedVideo == 0, "正常速率下不丢帧（丢 " + q.droppedVideo + "）");
        check(out.size() == 600 + 25, "写出 " + out.size() + " / 应为 625");
    }

    /** 2. 编码快于写盘：队列有界，超限丢视频 */
    static void testOverload() {
        System.out.println("[2] 过载有界");
        final int[] written = {0};
        MuxQueue q = new MuxQueue(30, new MuxQueue.Sink() {
            public void write(MuxQueue.Frame f) { written[0]++; }
        });
        int maxSeen = 0;
        for (int i = 0; i < 5000; i++) {
            q.push(new MuxQueue.Frame(MuxQueue.TRACK_VIDEO, i * 8333L, 8000, 0));
            maxSeen = Math.max(maxSeen, q.pendingVideo());
        }
        check(maxSeen <= 30, "队列上限生效（峰值 " + maxSeen + " ≤ 30）");
        check(q.droppedVideo > 0, "过载时确实丢弃了视频帧（丢 " + q.droppedVideo + "）");
    }

    /** 3. 音频永不因队列满被丢 */
    static void testAudioNeverDropped() {
        System.out.println("[3] 音频不丢");
        MuxQueue q = new MuxQueue(8, new MuxQueue.Sink() {
            public void write(MuxQueue.Frame f) { }
        });
        for (int i = 0; i < 100; i++) {
            q.push(new MuxQueue.Frame(MuxQueue.TRACK_AUDIO, i * 20000L, 400, 0));
        }
        check(q.pendingAudio() == 100, "音频全部留在队列（" + q.pendingAudio() + " 帧）");
        check(q.droppedVideo == 0, "没有误丢任何东西");
    }

    /** 4. 关闭后剩余帧必须全部吐出（否则短片尾丢帧） */
    static void testEosFlush() {
        System.out.println("[4] 关闭时排空");
        final int[] n = {0};
        MuxQueue q = new MuxQueue(30, new MuxQueue.Sink() {
            public void write(MuxQueue.Frame f) { n[0]++; }
        });
        // 先进队、不消费，然后关闭，再排空（模拟"记录结束瞬间"）
        for (int i = 0; i < 20; i++) q.push(new MuxQueue.Frame(MuxQueue.TRACK_VIDEO, i * 8333L, 100, 0));
        for (int i = 0; i < 10; i++) q.push(new MuxQueue.Frame(MuxQueue.TRACK_AUDIO, i * 20000L, 100, 0));
        q.close();
        while (q.poll() != null) { }
        check(n[0] == 30, "关闭后写出 " + n[0] + " / 30 帧，无残留");
    }

    /** 5. 真·并发：生产者多线程 + 消费者单线程，检查不崩不卡 */
    static void testRealtime() throws RuntimeException {
        System.out.println("[5] 并发压测");
        final int[] n = {0};
        final long[] lastV = {-1};
        final boolean[] mono = {true};
        final MuxQueue q = new MuxQueue(30, new MuxQueue.Sink() {
            public void write(MuxQueue.Frame f) {
                n[0]++;
                if (f.track == MuxQueue.TRACK_VIDEO) {
                    if (f.ptsUs <= lastV[0]) mono[0] = false;
                    lastV[0] = f.ptsUs;
                }
            }
        });
        Thread writer = new Thread(new Runnable() {
            public void run() { while (q.poll() != null) { } }
        });
        writer.start();
        Thread vt = new Thread(new Runnable() {
            public void run() {
                for (int i = 0; i < 20000; i++) {
                    q.push(new MuxQueue.Frame(MuxQueue.TRACK_VIDEO, i * 8333L, 8000, 0));
                    if (i % 300 == 0) {
                        try { Thread.sleep(1); } catch (InterruptedException e) { }
                    }
                }
            }
        });
        Thread at = new Thread(new Runnable() {
            public void run() {
                for (int i = 0; i < 1500; i++) {
                    q.push(new MuxQueue.Frame(MuxQueue.TRACK_AUDIO, i * 20000L, 400, 0));
                    try { Thread.sleep(2); } catch (InterruptedException e) { }
                }
            }
        });
        long t0 = System.currentTimeMillis();
        vt.start();
        at.start();
        try {
            vt.join(); at.join();
        } catch (InterruptedException e) { }
        q.close();
        try { writer.join(3000); } catch (InterruptedException e) { }
        long ms = System.currentTimeMillis() - t0;
        check(writer.isAlive() == false, "写线程正常退出");
        check(mono[0], "并发下视频 PTS 仍然单调");
        check(q.pendingVideo() == 0 && q.pendingAudio() == 0, "结束时队列已排空");
        System.out.println("        用时 " + ms + "ms，写出 " + n[0] + " 帧，丢 " + q.droppedVideo);
    }
}
