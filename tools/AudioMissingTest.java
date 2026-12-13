/** 模拟：音频轨永不出现时，视频必须照样能开录（带消费者，模拟真实时序）*/
public class AudioMissingTest {
    public static void main(String[] a) {
        final int[] written = {0};
        final MuxQueue q = new MuxQueue(30, new MuxQueue.Sink() {
            public void write(MuxQueue.Frame f) { written[0]++; }
        });
        Thread w = new Thread(new Runnable() {
            public void run() { while (q.poll() != null) { } }
        });
        w.start();
        for (int i = 0; i < 100; i++) {
            q.push(new MuxQueue.Frame(MuxQueue.TRACK_VIDEO, i * 8333L, 100, 0));
            while (q.pendingVideo() > 8) {
                try { Thread.sleep(1); } catch (InterruptedException e) { break; }
            }
        }
        q.close();
        try { w.join(3000); } catch (InterruptedException e) { }
        boolean ok = written[0] == 100;
        System.out.println((ok ? "  PASS  " : "  FAIL  ")
                + "无音频时视频照常写入（" + written[0] + "/100，丢 " + q.droppedVideo + "）");
        if (!ok) System.exit(1);
    }
}
