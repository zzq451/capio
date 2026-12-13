import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * v9.2 的核心：把 MediaMuxer 的写入从编码线程剥离出来。
 * 纯 Java、无 Android 依赖，可单独跑测试。
 *
 * 规则：
 *  - 视频/音频各自有序队列
 *  - 写线程按 PTS 交错取（谁的头更早就写谁）
 *  - 队列超限时丢最旧的「视频」帧，绝不动音频
 */
public final class MuxQueue {

    public static final int TRACK_VIDEO = 0;
    public static final int TRACK_AUDIO = 1;

    public static final class Frame {
        public final int track;
        public final long ptsUs;
        public final int bytes;
        public final int flags;

        Frame(int track, long ptsUs, int bytes, int flags) {
            this.track = track;
            this.ptsUs = ptsUs;
            this.bytes = bytes;
            this.flags = flags;
        }
    }

    public interface Sink {
        void write(Frame f);
    }

    private final ArrayDeque<Frame> video = new ArrayDeque<>();
    private final ArrayDeque<Frame> audio = new ArrayDeque<>();
    private final int limit;
    private final Sink sink;

    public long droppedVideo = 0;
    public long written = 0;
    private boolean closed = false;

    public MuxQueue(int limit, Sink sink) {
        this.limit = Math.max(4, limit);
        this.sink = sink;
    }

    /** 编码线程调用：永不阻塞，满了就丢最旧视频帧 */
    public synchronized void push(Frame f) {
        ArrayDeque<Frame> q = (f.track == TRACK_VIDEO) ? video : audio;
        if (q.size() >= limit) {
            if (f.track == TRACK_VIDEO) {
                // 丢最旧的一帧，保留最新的：时长完整，中间留缺口
                video.pollFirst();
                droppedVideo++;
            }
            // 音频不能随便丢：丢音频会让 A/V 越走越偏，宁可让出队加速
        }
        q.add(f);
        notifyAll();
    }

    /**
     * 写线程调用：阻塞等待，直到能取一帧或关闭。
     * 关键：取帧在锁内，写盘在锁外——否则慢盘会把编码线程一起拖死。
     */
    public Frame poll() {
        Frame f = take();
        if (f == null) return null;
        written++;
        sink.write(f);      // 锁外写盘
        return f;
    }

    private synchronized Frame take() {
        while (true) {
            Frame f = pick();
            if (f != null) return f;
            if (closed) return null;
            try {
                wait(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }

    /** 关闭后写线程把剩余帧吐完再退出 */
    public synchronized void close() {
        closed = true;
        notifyAll();
    }

    public synchronized int pendingVideo() { return video.size(); }
    public synchronized int pendingAudio() { return audio.size(); }

    private Frame pick() {
        Frame v = video.peekFirst();
        Frame a = audio.peekFirst();
        Frame f;
        if (v != null && a != null) {
            // 两边都有：谁 PTS 早写谁；差距小于 40ms 时优先视频，避免音频抢占
            if (v.ptsUs <= a.ptsUs + 40000L) f = video.pollFirst();
            else f = audio.pollFirst();
        } else if (v != null) {
            f = video.pollFirst();
        } else if (a != null) {
            f = audio.pollFirst();
        } else {
            return null;
        }
        return f;
    }
}
