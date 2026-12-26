package app.capio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.util.Log;

/**
 * 前台服务：持有 MediaProjection，把录制参数交给 RecorderEngine。
 * 支持开始前倒计时；通知栏带「停止」按钮，切后台也不断。
 */
public class RecordService extends Service {

    private static final String TAG = "Capio";

    public static final String ACTION_START = "app.capio.action.START";
    public static final String ACTION_STOP = "app.capio.action.STOP";
    public static final String ACTION_TEST = "app.capio.action.TEST";
    public static final String EXTRA_CODE = "code";
    public static final String EXTRA_DATA = "data";
    public static final String EXTRA_CFG = "cfg";

    public static final int ST_IDLE = 0;
    public static final int ST_PREPARING = 1;
    public static final int ST_RECORDING = 2;
    public static final int ST_STOPPING = 3;

    /** 供界面读取的静态状态（同进程） */
    public static volatile int state = ST_IDLE;
    public static volatile long startedAtElapsed = 0L;
    public static volatile int countdownLeft = 0;
    public static volatile String lastFile = "";
    public static volatile String lastError = "";
    public static volatile String lastStats = "";
    public static volatile float liveFps = 0f;
    public static volatile float panelHz = 0f;
    public static volatile String lastSelfTest = "";
    public static volatile String rootForceReport = "";

    public interface Listener {
        void onRecordingStateChanged();
    }

    public static volatile Listener listener;

    private static final String CHANNEL_ID = "recording";
    private static final String CHANNEL_DONE = "capio_done";
    private static final int NOTIF_DONE = 0x4F53;
    private static final int NOTIF_ID = 0x4F52;

    private HandlerThread bgThread;
    private Handler bg;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private RecorderEngine engine;
    private boolean reported;
    private boolean forceHzUsed;
    private long lastHzRetry;
    private MediaProjection projection;
    private RecorderConfig activeCfg;
    private boolean segmentNext;
    private String prevShowTouches;
    private boolean touchesSet;
    private boolean touchesBySettings;
    private int prevTouches;
    private boolean hzBySettings;
    private WindowManager wm;
    private View ball;
    private WindowManager.LayoutParams ballLp;
    private int prevMinHz = -1;
    private int prevPeakHz = -1;
    private int startCode;
    private Intent startData;
    private int[] startCfg;

    private final MediaProjection.Callback projCallback = new MediaProjection.Callback() {
        @Override
        public void onStop() {
            ui.post(new Runnable() {
                @Override public void run() {
                    if (state == ST_RECORDING || state == ST_PREPARING) {
                        stopRecording();
                    }
                }
            });
        }
    };

    private final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (state == ST_RECORDING) {
                long ms = SystemClock.elapsedRealtime() - startedAtElapsed;
                RecorderEngine e = engine;
                if (e != null) {
                    long el = e.getElapsedMs();
                    liveFps = el > 500 ? (float) (e.getFrameCount() * 1000.0 / el) : 0f;
                }
                panelHz = readPanelHz();
                // 系统录屏时会偷偷把面板压回 60Hz：强制帧率开着就每 3 秒重写一次，试着顶回去
                if (forceHzUsed && panelHz > 0 && panelHz < 100f
                        && SystemClock.elapsedRealtime() - lastHzRetry > 3000) {
                    lastHzRetry = SystemClock.elapsedRealtime();
                    bg.post(new Runnable() {
                        @Override public void run() { ForceHz.force(); }
                    });
                }
                StringBuilder line = new StringBuilder("正在录屏  ").append(mmss(ms));
                if (panelHz > 0) line.append("  ·  屏 ").append(Math.round(panelHz)).append("Hz");
                if (liveFps > 0) line.append("  ·  录入 ").append(Math.round(liveFps)).append("fps");
                updateNotification(line.toString());
                notifyListener();
                ui.postDelayed(this, 1000);
            }
        }
    };

    private final Runnable countdownTick = new Runnable() {
        @Override
        public void run() {
            if (state != ST_PREPARING) return;
            if (countdownLeft > 0) {
                updateNotification(countdownLeft + " 秒后开始录屏…");
                notifyListener();
                countdownLeft--;
                ui.postDelayed(this, 1000);
            } else {
                countdownLeft = 0;
                notifyListener();
                begin();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            float saved = getSharedPreferences("capio", MODE_PRIVATE).getFloat("mpps", 0f);
            if (saved > AutoTuner.measuredMpps) AutoTuner.measuredMpps = saved;
        } catch (Throwable ignore) {
        }
        // 恢复上次的统计 / 自检结果，重启后界面上还在
        try {
            android.content.SharedPreferences p = getSharedPreferences("capio_settings", MODE_PRIVATE);
            lastStats = p.getString("lastStats", "");
            lastFile = p.getString("lastFile", "");
            lastSelfTest = p.getString("lastSelfTest", "");
        } catch (Throwable ignore) {
        }
        bgThread = new HandlerThread("capio-bg");
        bgThread.start();
        bg = new Handler(bgThread.getLooper());
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();

        if (ACTION_STOP.equals(action)) {
            stopRecording();
            return START_NOT_STICKY;
        }
        if (ACTION_TEST.equals(action)) {
            return handleSelfTest(intent);
        }
        if (!ACTION_START.equals(action)) {
            return START_NOT_STICKY;
        }
        if (state != ST_IDLE) {
            return START_NOT_STICKY;
        }

        startCode = intent.getIntExtra(EXTRA_CODE, 0);
        startData = intent.getParcelableExtra(EXTRA_DATA);
        startCfg = intent.getIntArrayExtra(EXTRA_CFG);
        if (startData == null || startCfg == null) {
            Log.w(TAG, "missing projection data");
            stopSelf();
            return START_NOT_STICKY;
        }

        goForeground("正在准备…");
        state = ST_PREPARING;
        publishState();
        reported = false;
        notifyListener();

        int delay = 0;
        if (startCfg.length > RecorderConfig.IDX_DELAY) delay = startCfg[RecorderConfig.IDX_DELAY];
        if (delay > 0) {
            countdownLeft = delay;
            ui.post(countdownTick);
        } else {
            ui.post(new Runnable() {
                @Override public void run() { begin(); }
            });
        }
        return START_NOT_STICKY;
    }

    private int handleSelfTest(Intent intent) {
        if (state != ST_IDLE) return START_NOT_STICKY;
        final int code = intent.getIntExtra(EXTRA_CODE, 0);
        final Intent data = intent.getParcelableExtra(EXTRA_DATA);
        if (data == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        goForeground("能力自检中…");
        state = ST_PREPARING;
        reported = false;
        lastSelfTest = "";
        notifyListener();

        ui.post(new Runnable() {
            @Override public void run() {
                MediaProjectionManager mpm =
                        (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                final MediaProjection p;
                try {
                    p = mpm.getMediaProjection(code, data);
                } catch (Throwable t) {
                    finish(null, "自检：获取录屏授权失败", false);
                    return;
                }
                if (p == null) {
                    finish(null, "自检：获取录屏授权失败", false);
                    return;
                }
                bg.post(new Runnable() {
                    @Override public void run() {
                        String r;
                        try {
                            r = "（自检时屏幕刷新率 " + Math.round(readPanelHz()) + "Hz）\n"
                                    + FrameTest.runAll(p, 480, 2000);
                        } catch (Throwable t) {
                            r = "自检失败：" + t;
                        }
                        try { p.stop(); } catch (Throwable ignore) { }
                        final String rr = r;
                        ui.post(new Runnable() {
                            @Override public void run() {
                                lastSelfTest = rr;
                                try {
                                    getSharedPreferences("capio_settings", MODE_PRIVATE).edit()
                                            .putString("lastSelfTest", rr).apply();
                                } catch (Throwable ignore) {
                                }
                                finish(null, null, true);
                            }
                        });
                    }
                });
            }
        });
        return START_NOT_STICKY;
    }

    private void begin() {
        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        MediaProjection projection = null;
        try {
            projection = mpm.getMediaProjection(startCode, startData);
        } catch (Throwable t) {
            Log.e(TAG, "getMediaProjection", t);
        }
        if (projection == null) {
            finish(null, "获取录屏授权失败（授权可能已过期，请重新开始）", false);
            return;
        }
        projection.registerCallback(projCallback, ui);

        final RecorderConfig cfg = RecorderConfig.fromArray(startCfg);
        forceHzUsed = cfg.forceHz == 1;
        this.projection = projection;
        this.activeCfg = cfg;

        if (cfg.forceHz == 1) {
            bg.post(new Runnable() {
                @Override public void run() {
                    StringBuilder rep = new StringBuilder("== 强制120Hz ==\n");
                    rep.append("canWrite=").append(SysSettings.canWrite(RecordService.this)).append('\n');
                    if (SysSettings.canWrite(RecordService.this)) {
                        prevMinHz = SysSettings.getInt(RecordService.this, "min_refresh_rate", -1);
                        prevPeakHz = SysSettings.getInt(RecordService.this, "peak_refresh_rate", -1);
                        String e1 = "", e2 = "";
                        boolean o1 = false, o2 = false;
                        try {
                            o1 = android.provider.Settings.System.putInt(
                                    getContentResolver(), "min_refresh_rate", 120);
                        } catch (Throwable t) { e1 = String.valueOf(t.getMessage()); }
                        try {
                            o2 = android.provider.Settings.System.putInt(
                                    getContentResolver(), "peak_refresh_rate", 120);
                        } catch (Throwable t) { e2 = String.valueOf(t.getMessage()); }
                        hzBySettings = o1 || o2;
                        rep.append("put min=").append(o1).append(" e=").append(e1)
                           .append(" | put peak=").append(o2).append(" e=").append(e2).append('\n')
                           .append("readback min=").append(SysSettings.getInt(RecordService.this, "min_refresh_rate", -1))
                           .append(" peak=").append(SysSettings.getInt(RecordService.this, "peak_refresh_rate", -1))
                           .append('\n');
                    }
                    if (!hzBySettings) {
                        String fr = ForceHz.force();
                        rep.append("fallback ForceHz:\n").append(fr).append('\n');
                        hzBySettings = fr != null && fr.contains("通道=");
                        // 华为/荣耀不认 AOSP 的 min/peak_refresh_rate，把设备里所有带 refresh/fps 的键列出来，
                        // 方便找准厂商键后写进去
                        rep.append("keys:\n")
                           .append(ForceHz.run("settings list system | grep -i -E 'refresh|fps|rate'")).append('\n')
                           .append(ForceHz.run("settings list global | grep -i -E 'refresh|fps'")).append('\n');
                    }
                    rootForceReport = rep.toString();
                    Log.i(TAG, rep.toString());
                    Log.i(TAG, "force120: " + rootForceReport);
                }
            });
        }
        if (cfg.showTouches == 1) {
            bg.post(new Runnable() {
                @Override public void run() {
                    StringBuilder rep = new StringBuilder("== 触摸点 ==\n");
                    try {
                        rep.append("canWrite=").append(SysSettings.canWrite(RecordService.this)).append('\n');
                        if (SysSettings.canWrite(RecordService.this)) {
                            prevTouches = SysSettings.getInt(RecordService.this, "show_touches", 0);
                            String err = "";
                            boolean ok = false;
                            try {
                                ok = android.provider.Settings.System.putInt(
                                        getContentResolver(), "show_touches", 1);
                            } catch (Throwable t) {
                                err = t.getClass().getSimpleName() + ":" + t.getMessage();
                            }
                            touchesBySettings = ok;
                            touchesSet = true;
                            rep.append("putInt=").append(ok)
                               .append(" err=").append(err)
                               .append(" readback=").append(SysSettings.getInt(RecordService.this, "show_touches", -1))
                               .append('\n');
                            if (ok && SysSettings.getInt(RecordService.this, "show_touches", 0) == 1) {
                                rootForceReport = (rootForceReport == null ? "" : rootForceReport) + rep.toString();
                                return;
                            }
                        }
                        prevShowTouches = ForceHz.run("settings get system show_touches");
                        String r1 = ForceHz.run("settings put system show_touches 1");
                        String rb = ForceHz.run("settings get system show_touches");
                        touchesBySettings = false;
                        rep.append("su/shizuku put=[").append(r1).append("] readback=[").append(rb).append("]\n");
                        touchesSet = true;
                        rootForceReport = (rootForceReport == null ? "" : rootForceReport) + rep.toString();
                        Log.i(TAG, rep.toString());
                    } catch (Throwable t) {
                        rep.append("异常 ").append(t).append('\n');
                        rootForceReport = rep.toString();
                    }
                }
            });
        }

        startEngine(cfg);
    }

    private final RecorderEngine.Callback engineCb = new RecorderEngine.Callback() {
        @Override public void onStarted() {
            ui.post(new Runnable() {
                @Override public void run() {
                    if (reported) return;
                    state = ST_RECORDING;
                    publishState();
                    Island.recordingStart();
                    countdownLeft = 0;
                    startedAtElapsed = SystemClock.elapsedRealtime();
                    showBall();
                    notifyListener();
                    ui.removeCallbacks(timerTick);
                    ui.post(timerTick);
                }
            });
        }

        @Override public void onFinished(final String path, final String error,
                                         final int frames, final long durMs) {
            final RecorderConfig cfg = activeCfg;
            final String stats = (cfg == null) ? "" : describeStats(cfg, frames, durMs);
            if (cfg != null && frames > 0 && durMs > 0) {
                double mpps = (double) cfg.width * cfg.height * frames * 1000.0 / durMs / 1e6;
                if (mpps > AutoTuner.measuredMpps) {
                    AutoTuner.measuredMpps = mpps;
                    try {
                        getSharedPreferences("capio", MODE_PRIVATE).edit()
                                .putFloat("mpps", (float) mpps).apply();
                    } catch (Throwable ignore) {
                    }
                }
            }
            ui.post(new Runnable() {
                @Override public void run() {
                    lastStats = stats;
                    boolean canContinue = segmentNext && error == null && projection != null;
                    segmentNext = false;
                    if (canContinue) {
                        // 同一份录屏授权，接着录下一段
                        if (activeCfg != null) startEngine(activeCfg);
                        return;
                    }
                    finish(path, error, false);
                }
            });
        }

        @Override public void onSegmentFull() {
            ui.post(new Runnable() {
                @Override public void run() {
                    if (state != ST_RECORDING || engine == null) return;
                    segmentNext = true;
                    updateNotification("分段中，马上继续…");
                    final RecorderEngine e = engine;
                    bg.post(new Runnable() {
                        @Override public void run() { e.requestSegmentStop(); }
                    });
                }
            });
        }
    };

    private void startEngine(RecorderConfig cfg) {
        reported = false;
        final RecorderEngine eng = new RecorderEngine(this, cfg, projection, engineCb);
        engine = eng;
        bg.post(new Runnable() {
            @Override
            public void run() {
                try {
                    eng.start();
                } catch (final Throwable t) {
                    Log.e(TAG, "engine start failed", t);
                    String msg = t.getMessage() == null ? "" : t.getMessage();
                    eng.abort("启动失败：" + t.getClass().getSimpleName()
                            + (msg.length() > 0 ? "（" + msg + "）" : "")
                            + "。分辨率/帧率/码率超过编码器能力时会这样，试着降到 1080P 或 60 帧");
                }
            }
        });
    }

    private static String describeStats(RecorderConfig cfg, int frames, long durMs) {
        if (frames <= 0 || durMs <= 0) return "";
        double fps = frames * 1000.0 / durMs;
        return cfg.width + "×" + cfg.height
                + "  ·  " + String.format(java.util.Locale.US, "%.1f", durMs / 1000.0) + " 秒"
                + "  ·  " + frames + " 帧"
                + "  ·  实际 " + String.format(java.util.Locale.US, "%.1f", fps) + " fps"
                + "（设置 " + cfg.fps + "）";
    }

    private void stopRecording() {
        if (state == ST_IDLE) return;
        ui.removeCallbacks(countdownTick);
        ui.removeCallbacks(timerTick);
        countdownLeft = 0;

        RecorderEngine e = engine;
        if (e == null) {
            // 倒计时/准备阶段就被停掉，什么也没录，安安静静收场
            finish(null, null, true);
            return;
        }
        state = ST_STOPPING;
        notifyListener();
        updateNotification("正在保存…");
        final RecorderEngine fe = e;
        bg.post(new Runnable() {
            @Override public void run() { fe.requestStop(); }
        });
    }

    private void finish(String path, String error, boolean quiet) {
        if (reported) return;
        reported = true;

        ui.removeCallbacks(countdownTick);
        ui.removeCallbacks(timerTick);
        countdownLeft = 0;

        if (path != null && path.length() > 0) {
            lastFile = path;
            lastError = "";
            try {
                getSharedPreferences("capio_settings", MODE_PRIVATE).edit()
                        .putString("lastFile", path).apply();
            } catch (Throwable ignore) {
            }
        } else {
            lastFile = "";
            lastError = quiet ? "" : ((error == null || error.length() == 0) ? "录制失败" : error);
        }
        engine = null;
        state = ST_IDLE;
        publishState();
        startedAtElapsed = 0;
        hideBall();
        liveFps = 0f;
        panelHz = 0f;
        notifyListener();

        if (touchesSet) {
            final boolean viaSettings = touchesBySettings;
            final int prev = prevTouches;
            final String prevRaw = (prevShowTouches == null || prevShowTouches.contains("null")
                    || prevShowTouches.trim().length() == 0) ? "0" : prevShowTouches.trim();
            bg.post(new Runnable() {
                @Override public void run() {
                    if (viaSettings) {
                        SysSettings.putInt(RecordService.this, "show_touches", prev);
                    } else {
                        ForceHz.run("settings put system show_touches " + prevRaw);
                    }
                }
            });
            touchesSet = false;
        }
        if (hzBySettings) {
            final int pm = prevMinHz;
            final int pp = prevPeakHz;
            bg.post(new Runnable() {
                @Override public void run() {
                    SysSettings.putInt(RecordService.this, "min_refresh_rate", pm < 0 ? 0 : pm);
                    SysSettings.putInt(RecordService.this, "peak_refresh_rate", pp < 0 ? 0 : pp);
                }
            });
            hzBySettings = false;
        }
        if (forceHzUsed) {
            final boolean used = true;
            bg.post(new Runnable() {
                @Override public void run() {
                    try { ForceHz.release(); } catch (Throwable ignore) { }
                }
            });
        }
        try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Throwable t) { }
        if (!quiet && path != null && path.length() > 0) notifyDone(path);
        stopSelf();
    }

    private float readPanelHz() {
        try {
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
            android.view.Display d = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
            return d == null ? 0f : d.getRefreshRate();
        } catch (Throwable t) {
            return 0f;
        }
    }

    private void showBall() {
        if (ball != null) return;
        try {
            boolean on = getSharedPreferences("capio_settings", MODE_PRIVATE)
                    .getBoolean("ball", false);
            if (!on || !Settings.canDrawOverlays(this)) return;
            wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            ball = new Ball(this);
            int size = dp(54);
            ballLp = new WindowManager.LayoutParams(size, size,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            ballLp.gravity = Gravity.TOP | Gravity.START;
            ballLp.x = getResources().getDisplayMetrics().widthPixels - size - dp(12);
            ballLp.y = getResources().getDisplayMetrics().heightPixels / 2;
            wm.addView(ball, ballLp);
        } catch (Throwable t) {
            Log.w(TAG, "showBall failed", t);
            ball = null;
        }
    }

    private void hideBall() {
        try {
            if (wm != null && ball != null) wm.removeView(ball);
        } catch (Throwable ignore) {
        }
        ball = null;
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    /** 悬浮球：拖动移动，单击停止 */
    private class Ball extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF sq = new RectF();
        private float downX, downY;
        private int startX, startY;
        private boolean moved;

        Ball(android.content.Context c) {
            super(c);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(getResources().getDisplayMetrics().density * 1.2f);
            ring.setColor(0x66FFFFFF);
            fill.setColor(0xF21C1C1E);
            core.setColor(0xFFFFFFFF);
        }

        @Override
        protected void onDraw(Canvas c) {
            float r = Math.min(getWidth(), getHeight()) / 2f - dp(1);
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, r, fill);
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, r, ring);
            float s = dp(7);
            sq.set(getWidth() / 2f - s, getHeight() / 2f - s,
                    getWidth() / 2f + s, getHeight() / 2f + s);
            c.drawRoundRect(sq, dp(2), dp(2), core);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = ballLp.x;
                    startY = ballLp.y;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX;
                    float dy = e.getRawY() - downY;
                    if (Math.abs(dx) > dp(4) || Math.abs(dy) > dp(4)) moved = true;
                    ballLp.x = startX + (int) dx;
                    ballLp.y = startY + (int) dy;
                    try { wm.updateViewLayout(ball, ballLp); } catch (Throwable ignore) { }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (!moved) stopRecording();
                    return true;
            }
            return super.onTouchEvent(e);
        }
    }

    private void publishState() {
        try {
            getSharedPreferences("capio_settings", MODE_PRIVATE)
                    .edit().putInt("recState", state).apply();
        } catch (Throwable ignore) {
        }
        CapioTile.poke(this);
    }

    private void notifyListener() {
        Listener l = listener;
        if (l != null) {
            try { l.onRecordingStateChanged(); } catch (Throwable t) { }
        }
    }

    // ----------------------------------------------------------- 通知

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        try { nm.cancel(NOTIF_DONE); } catch (Throwable ignore) { }
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "录屏状态",
                NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        NotificationChannel done = new NotificationChannel(CHANNEL_DONE, "录制完成",
                NotificationManager.IMPORTANCE_LOW);
        done.setDescription("录制完成后在通知栏显示，不响铃不弹横幅");
        done.setShowBadge(false);
        done.enableVibration(false);
        done.enableLights(false);
        done.setSound(null, null);
        done.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(done);
    }

    private void goForeground(String text) {
        Notification n = buildNotification(text);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    /** 录制完成后的静默通知：只在通知栏显示，为灵动岛/胶囊类展示留入口 */
    private void notifyDone(String path) {
        try {
            if (path == null || path.length() == 0) return;
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            String name = path;
            int slash = name.lastIndexOf('/');
            if (slash >= 0 && slash + 1 < name.length()) name = name.substring(slash + 1);

            Intent open = new Intent(this, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 12, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            Notification.Builder b = new Notification.Builder(this, CHANNEL_DONE)
                    .setSmallIcon(R.drawable.ic_notif)
                    .setContentTitle("录制完成")
                    .setContentText(name)
                    .setSubText("Capio")
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(true)
                    .setContentIntent(pi)
                    .setPriority(Notification.PRIORITY_LOW);
            nm.notify(NOTIF_DONE, b.build());
            Island.recordingDone(name, 0);
        } catch (Throwable ignore) {
        }
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        try { nm.notify(NOTIF_ID, buildNotification(text)); } catch (Throwable t) { }
    }

    /** Android 16 实时动态诊断：权限 + 系统是否真的把我们的通知标成 promoted */
    public static String promotionDiag(android.content.Context c) {
        if (Build.VERSION.SDK_INT < 36) {
            return "sdk=" + Build.VERSION.SDK_INT + " (<36，未启用)";
        }
        StringBuilder sb = new StringBuilder("sdk=").append(Build.VERSION.SDK_INT);
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
            java.lang.reflect.Method m = NotificationManager.class
                    .getMethod("canPostPromotedNotifications");
            sb.append(" canPost=").append(m.invoke(nm));
        } catch (Throwable t) {
            sb.append(" canPost=ERR:").append(t.getClass().getSimpleName());
        }
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
            int flagVal = Notification.class.getField("FLAG_PROMOTED_ONGOING").getInt(null);
            sb.append(" flagVal=0x").append(Integer.toHexString(flagVal));
            statusLoop:
            {
                android.service.notification.StatusBarNotification[] list = nm.getActiveNotifications();
                for (android.service.notification.StatusBarNotification sbn : list) {
                    if (sbn.getId() == NOTIF_ID) {
                        int fl = sbn.getNotification().flags;
                        sb.append(" found=1 promoted=")
                          .append((fl & flagVal) != 0 ? 1 : 0)
                          .append(" flags=0x").append(Integer.toHexString(fl))
                          .append(" shortCritical=")
                          .append(shortCriticalOf(sbn.getNotification()));
                        break statusLoop;
                    }
                }
                sb.append(" found=0");
            }
        } catch (Throwable t) {
            sb.append(" state=ERR:").append(t.getClass().getSimpleName());
        }
        return sb.toString();
    }

    private static String shortCriticalOf(Notification n) {
        try {
            Object v = n.getClass().getMethod("getShortCriticalText").invoke(n);
            return String.valueOf(v);
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName();
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 10, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, RecordService.class).setAction(ACTION_STOP);
        PendingIntent ps = PendingIntent.getService(this, 11, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("Capio · 录屏中")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(pi)
                .setPriority(Notification.PRIORITY_LOW);
        b.addAction(new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_notif), "停止", ps).build());
        // Android 16（API 36）实时动态 / 上岛：请求升级为 promoted ongoing，并在状态栏胶囊显示「录制中」
        if (Build.VERSION.SDK_INT >= 36) {
            try {
                android.os.Bundle ex = new android.os.Bundle();
                ex.putBoolean("android.requestPromotedOngoing", true);
                b.addExtras(ex);
            } catch (Throwable ignore) { }
            try {
                java.lang.reflect.Method m = Notification.Builder.class
                        .getMethod("setShortCriticalText", String.class);
                m.invoke(b, "录制中");
            } catch (Throwable ignore) { }
        }
        return b.build();
    }

    private static String mmss(long ms) {
        long s = ms / 1000;
        return String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60);
    }

    @Override
    public void onDestroy() {
        hideBall();
        ui.removeCallbacks(timerTick);
        ui.removeCallbacks(countdownTick);
        RecorderEngine e = engine;
        if (e != null) {
            try { e.requestStop(); } catch (Throwable t) { }
        }
        if (bgThread != null) {
            bgThread.quitSafely();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
