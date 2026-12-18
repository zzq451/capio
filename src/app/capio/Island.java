package app.capio;

/**
 * 各厂商「岛」（vivo 原子岛 / 华为实况窗 / 小米焦点通知）的适配层。
 * 默认是空实现：没有拿到厂商开放能力时什么都不做，不影响录制与通知。
 * 以后拿到某家的 SDK/权限，只需实现 Adapter 并调用 Island.setAdapter()。
 */
public final class Island {

    public interface Adapter {
        void onRecordingStart();
        void onRecordingDone(String fileName, long durationMs);
    }

    private static final Adapter NOOP = new Adapter() {
        @Override public void onRecordingStart() { }
        @Override public void onRecordingDone(String fileName, long durationMs) { }
    };

    private static volatile Adapter adapter = NOOP;

    public static void setAdapter(Adapter a) {
        adapter = (a == null) ? NOOP : a;
    }

    public static void recordingStart() {
        try { adapter.onRecordingStart(); } catch (Throwable ignore) { }
    }

    public static void recordingDone(String fileName, long durationMs) {
        try { adapter.onRecordingDone(fileName, durationMs); } catch (Throwable ignore) { }
    }
}
