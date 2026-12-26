package app.capio;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.database.Cursor;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.MediaFormat;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Build;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.Window;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.ScrollView;
import android.widget.CheckBox;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.ViewAnimationUtils;
import android.widget.FrameLayout;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;

public class MainActivity extends Activity {

    private static final int REQ_CAPTURE = 0x51;
    private static final int REQ_CROP = 0x62;
    private static final int REQ_AUDIO_PERM = 0x52;
    private static final int REQ_NOTIF_PERM = 0x53;
    private static final int REQ_SHIZUKU = 0x54;
    private static final int REQ_ABOUT = 0x60;
    private FrameLayout overlay;
    private AboutView aboutView;
    private SupportView supportView;
    private NoticeView noticeView;
    private LibraryView libraryView;
    private OnboardingView onboardView;
    private static final String PREF = "capio_settings";
    /** 还没有仓库时留空；填上后关于页那行会变成可点 */
    private static final String GITHUB_URL = "";

    private static final int[] RES_IDS = {R.id.rRes480, R.id.rRes720, R.id.rRes1080,
            R.id.rRes2k, R.id.rRes4k, R.id.rResNative};
    private static final int[] FPS_IDS = {R.id.rFps15, R.id.rFps24, R.id.rFps30,
            R.id.rFps60, R.id.rFps90, R.id.rFps120};
    private static final int[] BR_IDS = {R.id.rBr4, R.id.rBr8, R.id.rBr16,
            R.id.rBr30, R.id.rBr60, R.id.rBr100};
    private static final int[] ABR_IDS = {R.id.rAbr64, R.id.rAbr128, R.id.rAbr192,
            R.id.rAbr256, R.id.rAbr320};
    private static final int[] CODE_IDS = {R.id.rCodecHevc, R.id.rCodecAvc};
    private static final int[] MODE_IDS = {R.id.rModeQuality, R.id.rModeBalanced,
            R.id.rModeFps, R.id.rModeManual};
    private static final int[] ORI_IDS = {R.id.rOriAuto, R.id.rOriPortrait, R.id.rOriLandscape};
    private static final int[] AUDIO_IDS = {R.id.rAudioNone, R.id.rAudioMic,
            R.id.rAudioInternal, R.id.rAudioBoth};
    private static final int[] SR_IDS = {R.id.rSr441, R.id.rSr48};
    private static final int[] CH_IDS = {R.id.rChMono, R.id.rChStereo};
    private static final int[] DELAY_IDS = {R.id.rDelay0, R.id.rDelay3, R.id.rDelay5};
    private final Runnable saveTask = new Runnable() {
        @Override public void run() { saveSettingsNow(); }
    };
    private volatile boolean rootAvailable;
    private static final String POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS";

    private RadioGroup rgRes;
    private RadioGroup rgOri;
    private RadioGroup rgMode;
    private RadioGroup rgFps;
    private RadioGroup rgBitrate;
    private RadioGroup rgCodec;
    private RadioGroup rgAudio;
    private RadioGroup rgAbr;
    private RadioGroup rgSr;
    private RadioGroup rgCh;
    private RadioGroup rgDelay;

    private EditText etResolution;
    private EditText etBitrate;

    private TextView tvResHint;
    private TextView tvOriHint;
    private TextView tvSelfTest;
    private Button btnSelfTest;
    private Switch swRootHz;
    private Switch swCq;
    private Switch swCfr;
    private Switch swClamp;
    private Switch swClampFps;
    private Switch swTouches;
    private Switch swSplit;
    private Switch swBall;
    private Switch swMuxThread;
    private Switch swAccDot;
    private TextView valSplitSize;
    private TextView tvResRatio;
    private View rowBrMode;
    private TextView valBrMode;
    private int brMode = 0;
    private TextView valSysPerm;
    private TextView valAccDot;
    private View rowAccDot;
    private View rowSysPerm;
    private View rowSplitSize;
    private int splitSizeIdx = 0;
    private static final int[] SPLIT_MB = {100, 256, 512, 1024};
    private static final String[] SPLIT_LABEL = {"100 MB", "256 MB", "512 MB", "1 GB"};
    private View rowCrop;
    private TextView valCrop;
    /** 0=全屏 1=上半 2=下半 3=左半 4=右半 */
    private int cropMode = 0;
    private final java.util.ArrayList<Integer> extraFpsIds = new java.util.ArrayList<Integer>();
    private final java.util.ArrayList<Integer> extraFpsVals = new java.util.ArrayList<Integer>();
    private static final String[] CROP_LABEL =
            {"全屏", "上半屏", "下半屏", "左半屏", "右半屏", "自定义…"};
    private int[] cropCustomRect;
    private View probeAnim;
    private TextView tvRootHint;
    private TextView tvModeHint;
    private View manualGroup;
    private TextView valResolution, valFps, valBitrate, valCodec;
    private View rowResolution, rowFps, rowBitrate, rowCodec;
    private volatile String rootReport = "";
    private TextView tvFpsHint;
    private TextView tvCodecHint;
    private TextView tvAudioHint;
    private TextView tvDelayHint;
    private TextView tvInfo;
    private TextView tvTimer;
    private Button btnRecord;
    private View liveDot;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private int screenW = 1080;
    private int screenH = 2340;
    private int screenDpi = 480;
    private float refreshRate = 60f;
    private volatile float gravX, gravY;
    private SensorManager sensorManager;
    private SensorEventListener gravListener;
    private boolean pendingStart;
    private long stateSince;
    private int lastStateSeen = -1;
    private String lastShownError = "";
    private String lastFileShown = "";
    private String lastSelfTestShown = "";
    private boolean testMode;
    private ValueAnimator probeAnimator;
    private boolean lastBusy;
    private boolean prevBusyForToast;

    private volatile CodecProbe.Info avcCap;
    private volatile CodecProbe.Info hevcCap;
    private boolean probing;
    private String fitKey = "";
    private String autoKey = "";
    private AutoTuner.Result autoVal;
    private CodecProbe.Plan planVal;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refreshState();
            ui.postDelayed(this, 400);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        requestHighRefresh();
        readScreenSize();
        bindViews();
        addExtraFpsOptions();
        applyDefaults();
        setupOverlay();
        wireListeners();
        loadSettings();
        updateInfo();
        refreshState();
        startProbe();
        startOrientationSensor();
    }

    /** 让本窗口请求 120Hz；否则自检时被录画面只有 60Hz，测不出镜像上限 */
    private void requestHighRefresh() {
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.preferredRefreshRate = refreshRate > 1f ? refreshRate : 120f;
            getWindow().setAttributes(lp);
        } catch (Throwable ignore) {
        }
    }

    private void startOrientationSensor() {
        try {
            sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
            Sensor acc = sensorManager == null ? null : sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (acc == null) return;
            gravListener = new SensorEventListener() {
                @Override public void onSensorChanged(SensorEvent e) {
                    if (e.values.length >= 2) {
                        gravX = e.values[0];
                        gravY = e.values[1];
                    }
                }
                @Override public void onAccuracyChanged(Sensor s, int a) { }
            };
            sensorManager.registerListener(gravListener, acc, SensorManager.SENSOR_DELAY_NORMAL);
        } catch (Throwable ignore) {
        }
    }

    /** 自动方向：靠重力判断手机是横着还是竖着 */
    private boolean isLandscapeNow() {
        int id = rgOri.getCheckedRadioButtonId();
        if (id == R.id.rOriLandscape) return true;
        if (id == R.id.rOriPortrait) return false;
        return Math.abs(gravX) > Math.abs(gravY) * 1.3f;
    }

    private void startProbe() {
        if (probing) return;
        probing = true;
        new Thread(new Runnable() {
            @Override public void run() {
                final CodecProbe.Info a = CodecProbe.probe(MediaFormat.MIMETYPE_VIDEO_AVC);
                final CodecProbe.Info h = CodecProbe.probe(MediaFormat.MIMETYPE_VIDEO_HEVC);
                ui.post(new Runnable() {
                    @Override public void run() {
                        avcCap = a;
                        hevcCap = h;
                        updateCodecHint();
                        fitKey = "";
                        updateInfo();
                        writeDiag();
                        probeRoot();
                    }
                });
            }
        }, "codec-probe").start();
    }

    private static String mimeOf(int codec) {
        return codec == RecorderConfig.CODEC_HEVC
                ? MediaFormat.MIMETYPE_VIDEO_HEVC
                : MediaFormat.MIMETYPE_VIDEO_AVC;
    }

    /** 按编码器真实能力收口：选码器 + 尺寸/帧率 */
    private CodecProbe.Plan planFor(int w, int h, int fps) {
        String mime = mimeOf(pickCodec());
        String key = mime + "|" + w + "|" + h + "|" + fps
                + "|" + (RecorderConfig.noClamp ? 1 : 0)
                + "|" + (RecorderConfig.noClampFps ? 1 : 0);
        if (key.equals(fitKey) && planVal != null) return planVal;
        planVal = CodecProbe.plan(mime, w, h, fps);
        fitKey = key;
        return planVal;
    }

    private void updateCodecHint() {
        StringBuilder sb = new StringBuilder("H.265 同画质体积约省一半，部分老播放器/剪辑软件不认；"
                + "拿不准就用 H.264");
        CodecProbe.Info h = hevcCap;
        CodecProbe.Info a = avcCap;
        if (h != null && h.found) sb.append("\nH.265 ").append(h.text);
        if (a != null && a.found) sb.append("\nH.264 ").append(a.text);
        tvCodecHint.setText(sb.toString());
    }

    private void readScreenSize() {
        try {
            Display d = getWindowManager().getDefaultDisplay();
            DisplayMetrics m = new DisplayMetrics();
            d.getRealMetrics(m);
            screenW = m.widthPixels;
            screenH = m.heightPixels;
            screenDpi = m.densityDpi > 0 ? m.densityDpi : 480;
            float r = d.getRefreshRate();
            if (r > 1f) refreshRate = r;
        } catch (Throwable ignored) {
        }
    }

    private void bindViews() {
        rgRes = (RadioGroup) findViewById(R.id.rgRes);
        rgOri = (RadioGroup) findViewById(R.id.rgOrientation);
        rgMode = (RadioGroup) findViewById(R.id.rgMode);
        tvModeHint = (TextView) findViewById(R.id.tvModeHint);
        manualGroup = findViewById(R.id.manualGroup);
        valResolution = (TextView) findViewById(R.id.valResolution);
        valFps = (TextView) findViewById(R.id.valFps);
        valBitrate = (TextView) findViewById(R.id.valBitrate);
        valCodec = (TextView) findViewById(R.id.valCodec);
        rowResolution = findViewById(R.id.rowResolution);
        rowFps = findViewById(R.id.rowFps);
        rowBitrate = findViewById(R.id.rowBitrate);
        rowCodec = findViewById(R.id.rowCodec);
        rgFps = (RadioGroup) findViewById(R.id.rgFps);
        rgBitrate = (RadioGroup) findViewById(R.id.rgBitrate);
        rgCodec = (RadioGroup) findViewById(R.id.rgCodec);
        rgAudio = (RadioGroup) findViewById(R.id.rgAudio);
        rgAbr = (RadioGroup) findViewById(R.id.rgAbr);
        rgSr = (RadioGroup) findViewById(R.id.rgSr);
        rgCh = (RadioGroup) findViewById(R.id.rgCh);
        rgDelay = (RadioGroup) findViewById(R.id.rgDelay);

        etResolution = (EditText) findViewById(R.id.etResolution);
        etBitrate = (EditText) findViewById(R.id.etBitrate);

        tvResHint = (TextView) findViewById(R.id.tvResHint);
        tvOriHint = (TextView) findViewById(R.id.tvOriHint);
        tvSelfTest = (TextView) findViewById(R.id.tvSelfTest);
        btnSelfTest = (Button) findViewById(R.id.btnSelfTest);
        probeAnim = findViewById(R.id.probeAnim);
        swRootHz = (Switch) findViewById(R.id.swRootHz);
        swCq = new Switch(this);   // CQ 已并入码率模式
        swCfr = (Switch) findViewById(R.id.swCfr);
        swClamp = (Switch) findViewById(R.id.swClamp);
        swClampFps = (Switch) findViewById(R.id.swClampFps);
        swTouches = (Switch) findViewById(R.id.swTouches);
        swSplit = (Switch) findViewById(R.id.swSplit);
        swBall = (Switch) findViewById(R.id.swBall);
        swMuxThread = (Switch) findViewById(R.id.swMuxThread);
        swAccDot = (Switch) findViewById(R.id.swAccDot);
        valSplitSize = (TextView) findViewById(R.id.valSplitSize);
        tvResRatio = (TextView) findViewById(R.id.tvResRatio);
        rowBrMode = findViewById(R.id.rowBrMode);
        valBrMode = (TextView) findViewById(R.id.valBrMode);
        rowSplitSize = findViewById(R.id.rowSplitSize);
        rowCrop = findViewById(R.id.rowCrop);
        valCrop = (TextView) findViewById(R.id.valCrop);

        rowSysPerm = findViewById(R.id.rowSysPerm);
        valSysPerm = (TextView) findViewById(R.id.valSysPerm);
        rowAccDot = findViewById(R.id.rowAccDot);
        valAccDot = (TextView) findViewById(R.id.valAccDot);
        tvRootHint = (TextView) findViewById(R.id.tvRootHint);
        tvFpsHint = (TextView) findViewById(R.id.tvFpsHint);
        tvCodecHint = (TextView) findViewById(R.id.tvCodecHint);
        tvAudioHint = (TextView) findViewById(R.id.tvAudioHint);
        tvDelayHint = (TextView) findViewById(R.id.tvDelayHint);
        tvInfo = (TextView) findViewById(R.id.tvInfo);
        tvTimer = (TextView) findViewById(R.id.tvTimer);
        btnRecord = (Button) findViewById(R.id.btnRecord);
        liveDot = findViewById(R.id.liveDot);
        findViewById(R.id.btnSettings).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showAbout(); }
        });
        findViewById(R.id.btnNotice).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showNotice(); }
        });
        findViewById(R.id.btnLibrary).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showLibrary(); }
        });
        try {
            if (!getSharedPreferences(PREF, MODE_PRIVATE).getBoolean("onboarded", false)) {
                findViewById(R.id.btnSettings).postDelayed(new Runnable() {
                    @Override public void run() { showOnboarding(); }
                }, 300);
            }
        } catch (Throwable ignore) {
        }
        // 本次版本第一次打开：自动弹一次公告
        try {
            String seen = getSharedPreferences(PREF, MODE_PRIVATE).getString("noticeSeen", "");
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            if (!String.valueOf(v).equals(seen)) {
                findViewById(R.id.btnNotice).postDelayed(new Runnable() {
                    @Override public void run() {
                        showNotice();
                        if (noticeView != null) {
                            try {
                                getSharedPreferences(PREF, MODE_PRIVATE).edit()
                                        .putString("noticeSeen", String.valueOf(v)).apply();
                            } catch (Throwable ignore) {
                            }
                        }
                    }
                }, 500);
            }
        } catch (Throwable ignore) {
        }
    }

    /** 按屏幕支持的刷新率补充 >120 的帧率选项（144/165/240 等） */
    private void addExtraFpsOptions() {
        try {
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
            android.view.Display d = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
            if (d == null) return;
            android.view.Display.Mode[] modes = d.getSupportedModes();
            java.util.TreeSet<Integer> set = new java.util.TreeSet<Integer>();
            for (android.view.Display.Mode m : modes) {
                int hz = Math.round(m.getRefreshRate());
                if (hz > 120 && hz <= 360) set.add(hz);
            }
            for (int hz : set) {
                android.widget.RadioButton rb = new android.widget.RadioButton(this);
                int id = android.view.View.generateViewId();
                rb.setId(id);
                rb.setText(hz + " fps");
                rb.setTextSize(14);
                rb.setTextColor(getColor(R.color.text));
                rb.setMinHeight(dp(44));
                rgFps.addView(rb);
                extraFpsIds.add(id);
                extraFpsVals.add(hz);
            }
        } catch (Throwable ignore) {
        }
    }

    private void applyDefaults() {
        swMuxThread.setChecked(false);
        swMuxThread.setVisibility(View.GONE);
        rgMode.check(R.id.rModeQuality);
        rgOri.check(R.id.rOriAuto);
        rgRes.check(R.id.rRes1080);
        rgFps.check(R.id.rFps120);
        rgBitrate.check(R.id.rBr30);
        rgCodec.check(R.id.rCodecHevc);
        rgAudio.check(R.id.rAudioInternal);
        rgAbr.check(R.id.rAbr128);
        rgSr.check(R.id.rSr48);
        rgCh.check(R.id.rChStereo);
        rgDelay.check(R.id.rDelay0);

        tvCodecHint.setText("H.265 同画质体积约省一半，部分老播放器/剪辑软件不认；"
                + "拿不准就用 H.264");
        tvOriHint.setText("横屏录游戏必须选横屏/自动：画布和游戏同方向，镜像不用旋转，帧率才上得去；"
                + "自动 = 按手机当前朝向判断");
        tvAudioHint.setText("系统音频 = 录 App 播放的声音（Android 10+）；通话和部分音乐 App 会禁止被录");
        tvDelayHint.setText("倒计时在录屏授权的弹窗之后开始，够时间切到要录的界面");
        tvFpsHint.setText("屏幕刷新率 " + Math.round(refreshRate) + " Hz；比它高的帧率不会多出真实画面");
    }

    private void wireListeners() {
        RadioGroup.OnCheckedChangeListener l = new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                updateInfo();
            }
        };
        rgRes.setOnCheckedChangeListener(l);
        rgOri.setOnCheckedChangeListener(l);
        rgMode.setOnCheckedChangeListener(l);
        swCq.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean v) { updateInfo(); }
        });
        swCfr.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean v) { updateInfo(); }
        });
        swClamp.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean v) {
                RecorderConfig.noClamp = !v;
                updateInfo();
            }
        });
        swClampFps.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean v) {
                RecorderConfig.noClampFps = !v;
                updateInfo();
            }
        });
        rgFps.setOnCheckedChangeListener(l);
        rgBitrate.setOnCheckedChangeListener(l);
        rgCodec.setOnCheckedChangeListener(l);
        rgAudio.setOnCheckedChangeListener(l);
        rgAbr.setOnCheckedChangeListener(l);
        rgSr.setOnCheckedChangeListener(l);
        rgCh.setOnCheckedChangeListener(l);
        rgDelay.setOnCheckedChangeListener(l);

        TextWatcher w = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { updateInfo(); }
        };
        etResolution.addTextChangedListener(w);
        etBitrate.addTextChangedListener(w);

        swRootHz.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                if (!checked) return;
                if (!rootAvailable && ShizukuShell.alive() && !ShizukuShell.hasPermission()) {
                    try { ShizukuShell.requestPermission(REQ_SHIZUKU); }
                    catch (Throwable t) { toast("申请 Shizuku 授权失败：" + t); }
                }
            }
        });
        try {
            rikka.shizuku.Shizuku.addRequestPermissionResultListener(
                    new rikka.shizuku.Shizuku.OnRequestPermissionResultListener() {
                @Override public void onRequestPermissionResult(int requestCode, int grantResult) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            toast(grantResult == PackageManager.PERMISSION_GRANTED
                                    ? "Shizuku 已授权" : "Shizuku 授权被拒绝");
                            probeRoot();
                        }
                    });
                }
            });
        } catch (Throwable ignore) {
        }
        rowResolution.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPicker(0); }
        });
        rowFps.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPicker(1); }
        });
        rowBitrate.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPicker(2); }
        });
        rowCodec.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPicker(3); }
        });
        rowBrMode.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPicker(5); }
        });
        rowSplitSize.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPicker(4); }
        });
        rowCrop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPicker(6); }
        });
        rowAccDot.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    Toast.makeText(MainActivity.this,
                            "在系统设置里开启「Capio 触点」并允许，然后回来自己打开下面的开关",
                            Toast.LENGTH_LONG).show();
                } catch (Throwable t) {
                    Toast.makeText(MainActivity.this, "打不开无障碍设置：" + t, Toast.LENGTH_SHORT).show();
                }
            }
        });
        rowSysPerm.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS);
                    i.setData(android.net.Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                    Toast.makeText(MainActivity.this,
                            "打开「允许修改系统设置」后，触摸点和强制120Hz 就不用 root 了",
                            Toast.LENGTH_LONG).show();
                } catch (Throwable t) {
                    Toast.makeText(MainActivity.this, "打不开设置：" + t, Toast.LENGTH_SHORT).show();
                }
            }
        });
        android.widget.CompoundButton.OnCheckedChangeListener swL =
                new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean v) {
                updateInfo();
            }
        };
        swSplit.setOnCheckedChangeListener(swL);
        swBall.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean v) {
                if (v && !android.provider.Settings.canDrawOverlays(MainActivity.this)) {
                    try {
                        Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
                        i.setData(android.net.Uri.parse("package:" + getPackageName()));
                        startActivity(i);
                        Toast.makeText(MainActivity.this,
                                "需要「显示在其他应用的上层」权限才能显示悬浮球",
                                Toast.LENGTH_LONG).show();
                    } catch (Throwable t) {
                        Toast.makeText(MainActivity.this, "打不开设置：" + t, Toast.LENGTH_SHORT).show();
                    }
                }
                updateInfo();
            }
        });
        swTouches.setOnCheckedChangeListener(swL);
        swMuxThread.setOnCheckedChangeListener(swL);
        swAccDot.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                if (on && !accEnabled()) {
                    b.setChecked(false);
                    Toast.makeText(MainActivity.this,
                            "请先点上面的「无障碍」，在系统设置里授权 Capio 触点，再回来手动打开",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                updateInfo();
            }
        });
        btnSelfTest.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (RecordService.state != RecordService.ST_IDLE) {
                    Toast.makeText(MainActivity.this, "正在录制/自检中", Toast.LENGTH_SHORT).show();
                    return;
                }
                testMode = true;
                requestHighRefresh();
                startProjectionRequest();
            }
        });
        btnRecord.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int st = RecordService.state;
                if (st == RecordService.ST_IDLE) {
                    beginRecord();
                } else if (st == RecordService.ST_PREPARING || st == RecordService.ST_STOPPING) {
                    // 卡在中间态：超过 6 秒就强制复位，让用户能重新开始
                    if (SystemClock.elapsedRealtime() - stateSince > 6000) {
                        RecordService.state = RecordService.ST_IDLE;
                        stateSince = SystemClock.elapsedRealtime();
                        Toast.makeText(MainActivity.this, "上次启动没成功，已复位，请再点一次",
                                Toast.LENGTH_SHORT).show();
                        refreshState();
                    } else {
                        Toast.makeText(MainActivity.this, "正在启动，请稍候…",
                                Toast.LENGTH_SHORT).show();
                    }
                } else {
                    sendStop();
                }
            }
        });
    }

    /** 列出某种 MIME 下所有编码器及其能力 */
    private static String listEncoders(String mime) {
        StringBuilder sb = new StringBuilder();
        try {
            android.media.MediaCodecList list =
                    new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS);
            android.media.MediaCodecInfo[] all = list.getCodecInfos();
            for (int i = 0; i < all.length; i++) {
                android.media.MediaCodecInfo ci = all[i];
                if (!ci.isEncoder()) continue;
                boolean has = false;
                String[] types = ci.getSupportedTypes();
                for (int k = 0; k < types.length; k++) {
                    if (types[k].equalsIgnoreCase(mime)) { has = true; break; }
                }
                if (!has) continue;
                android.media.MediaCodecInfo.VideoCapabilities vc =
                        ci.getCapabilitiesForType(mime).getVideoCapabilities();
                if (vc == null) continue;
                boolean hw = false;
                try { hw = ci.isHardwareAccelerated(); } catch (Throwable ignore) { }
                boolean s2340 = false;
                boolean s3840 = false;
                try { s2340 = vc.isSizeSupported(1080, 2340); } catch (Throwable ignore) { }
                try { s3840 = vc.isSizeSupported(1772, 3840); } catch (Throwable ignore) { }
                sb.append(mime.endsWith("hevc") ? "enc-h265 " : "enc-h264 ")
                        .append(ci.getName())
                        .append(hw ? " hw" : " sw")
                        .append(" max=").append(vc.getSupportedWidths().getUpper())
                        .append('x').append(vc.getSupportedHeights().getUpper())
                        .append(" fps=").append(Math.round(vc.getSupportedFrameRates().getUpper()))
                        .append(" align=").append(vc.getWidthAlignment())
                        .append('x').append(vc.getHeightAlignment())
                        .append(" 1080x2340=").append(s2340)
                        .append(" 1772x3840=").append(s3840)
                        .append('\n');
            }
        } catch (Throwable t) {
            sb.append("list failed ").append(t).append('\n');
        }
        return sb.toString();
    }

    /** 把屏幕/编码器实况写进 Download/Capio/diag.txt，方便排查 */
    private void probeRoot() {
        new Thread(new Runnable() {
            @Override public void run() {
                final boolean ok;
                final String rep;
                try {
                    ok = RootHelper.hasRoot();
                    rootAvailable = ok;
                    rep = ok ? RootHelper.su("settings get system peak_refresh_rate") : "无";
                } catch (Throwable t) {
                    ui.post(new Runnable() { @Override public void run() {
                        tvRootHint.setText("root 探测失败：" + t.getClass().getSimpleName());
                    }});
                    return;
                }
                final boolean szAlive;
                final boolean szPerm;
                try {
                    szAlive = ShizukuShell.alive();
                    szPerm = szAlive && ShizukuShell.hasPermission();
                } catch (Throwable t) {
                    throw new RuntimeException(t);
                }
                ui.post(new Runnable() {
                    @Override public void run() {
                        rootReport = (ok ? "root=√" : "root=×")
                                + " shizuku=" + (szAlive ? (szPerm ? "已授权" : "未授权") : "未运行");
                        StringBuilder h = new StringBuilder();
                        h.append("root：").append(ok ? "已授权（su）" : "无");
                        h.append(" · Shizuku：").append(!szAlive ? "未运行"
                                : (szPerm ? "已授权(shell)" : "未授权"));
                        if (!ok && !szPerm && szAlive) {
                            h.append("\n开关打开时会向 Shizuku 申请授权，弹窗点「允许」");
                        }
                        if (!ok && !szAlive && !szPerm) {
                            h.append("\n两条通道都不可用：请在设置 → 设备能力授权里连上 root 或 Shizuku");
                        }
                        tvRootHint.setText(h.toString());
                        writeDiag();
                    }
                });
            }
        }, "root-probe").start();
    }

    private String lastDiagText = "";

    /** 读厂商 ROM 版本：getprop 全量按关键词筛（覆盖各大魔改系统）+ Build.DISPLAY 兜底 */
    private static String romInfo() {
        StringBuilder out = new StringBuilder();
        try {
            Process p = Runtime.getRuntime().exec("getprop");
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            String[] kws = {"emui", "magic", "harmony", "miui", "hyperos", "oplus", "oppo",
                    "vivo", "oneui", "flyme", "nubia", "redmagic", "myos", "zui", "legion",
                    "lenovo", "asus", "rog", "zenui"};
            String line;
            int n = 0;
            while ((line = r.readLine()) != null) {
                String l = line.toLowerCase(java.util.Locale.US);
                boolean hit = false;
                for (String k : kws) {
                    if (l.contains(k)) { hit = true; break; }
                }
                if (!hit) continue;
                line = line.trim();
                if (line.length() > 120) line = line.substring(0, 120);
                if (out.length() > 0) out.append(" | ");
                out.append(line);
                if (++n >= 8) break;
            }
            r.close();
            try { p.destroy(); } catch (Throwable ignore) { }
        } catch (Throwable ignore) { }
        return out.length() == 0 ? "-" : out.toString();
    }

    private String diagForFeedback() {
        try { writeDiag(); } catch (Throwable ignore) { }
        String d = lastDiagText == null ? "" : lastDiagText;
        if (d.length() > 6000) d = d.substring(0, 6000) + "\n...(截断)";
        return d;
    }

    private void writeDiag() {
        StringBuilder sb = new StringBuilder();
        try {
            sb.append("Capio diag v").append(getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName).append('\n');
        } catch (Throwable ignore) {
            sb.append("Capio diag\n");
        }
        sb.append("model=").append(Build.MODEL).append(" android=").append(Build.VERSION.RELEASE)
                .append("(").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("brand=").append(Build.MANUFACTURER).append(" display=")
                .append(Build.DISPLAY).append(" incremental=")
                .append(Build.VERSION.INCREMENTAL).append('\n');
        sb.append("rom=").append(romInfo()).append('\n');
        sb.append("switches: hz=").append(swRootHz.isChecked() ? 1 : 0)
                .append(" touches=").append(swTouches.isChecked() ? 1 : 0)
                .append(" split=").append(swSplit.isChecked() ? SPLIT_MB[splitSizeIdx] : 0)
                .append(" canWrite=").append(SysSettings.canWrite(this) ? 1 : 0).append('\n');
        sb.append("lastErr=").append(RecordService.lastError).append('\n');
        sb.append("--- engine log ---\n").append(RecorderEngine.lastRunLog).append('\n');
        sb.append("lastFile=").append(RecordService.lastFile).append('\n');
        // 颜色检测：读回刚录完文件的色彩元数据 + 屏幕比例，判断竖屏偏色是否出在文件标记/缩放路径
        try {
            if (RecordService.lastFile != null && RecordService.lastFile.length() > 0) {
                android.media.MediaExtractor ex = new android.media.MediaExtractor();
                String fp = RecordService.lastFile;
                if (!fp.startsWith("/")) fp = "/storage/emulated/0/" + fp;
                ex.setDataSource(fp);
                for (int ti = 0; ti < ex.getTrackCount(); ti++) {
                    android.media.MediaFormat mf = ex.getTrackFormat(ti);
                    String mime = mf.getString(android.media.MediaFormat.KEY_MIME);
                    if (mime == null || !mime.startsWith("video/")) continue;
                    int cw = mf.containsKey(android.media.MediaFormat.KEY_WIDTH)
                            ? mf.getInteger(android.media.MediaFormat.KEY_WIDTH) : 0;
                    int ch = mf.containsKey(android.media.MediaFormat.KEY_HEIGHT)
                            ? mf.getInteger(android.media.MediaFormat.KEY_HEIGHT) : 0;
                    int st = mf.containsKey(android.media.MediaFormat.KEY_COLOR_STANDARD)
                            ? mf.getInteger(android.media.MediaFormat.KEY_COLOR_STANDARD) : -1;
                    int tr = mf.containsKey(android.media.MediaFormat.KEY_COLOR_TRANSFER)
                            ? mf.getInteger(android.media.MediaFormat.KEY_COLOR_TRANSFER) : -1;
                    int rg = mf.containsKey(android.media.MediaFormat.KEY_COLOR_RANGE)
                            ? mf.getInteger(android.media.MediaFormat.KEY_COLOR_RANGE) : -1;
                    sb.append("colorCheck: ").append(cw).append('x').append(ch)
                            .append(" standard=").append(st)
                            .append(" transfer=").append(tr)
                            .append(" range=").append(rg)
                            .append(" portrait=").append(ch > cw ? 1 : 0).append('\n');
                }
                ex.release();
            }
        } catch (Throwable t) {
            sb.append("colorCheck: err=").append(t).append('\n');
        }
        try {
            int[] c = buildCfg();
            sb.append("cfg=");
            for (int i = 0; i < c.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(c[i]);
            }
            sb.append('\n');
        } catch (Throwable ignore) {
        }
        sb.append("liveUpdate=").append(RecordService.promotionDiag(this)).append('\n');
        lastDiagText = sb.toString();
        sb.append("root=").append(rootReport)
                .append(" toggle=").append(swRootHz.isChecked() ? 1 : 0)
                .append(" forceReport=").append(RecordService.rootForceReport).append('\n');
        sb.append("screen=").append(screenW).append('x').append(screenH)
                .append(" dpr=").append(screenDpi)
                .append(" refresh=").append(refreshRate).append("Hz\n");
        CodecProbe.Info a = avcCap;
        CodecProbe.Info h = hevcCap;
        sb.append("avc: ").append(a == null ? "probing" : a.text).append('\n');
        sb.append("hevc: ").append(h == null ? "probing" : h.text).append('\n');

        sb.append(listEncoders(MediaFormat.MIMETYPE_VIDEO_AVC));
        sb.append(listEncoders(MediaFormat.MIMETYPE_VIDEO_HEVC));

        int[][] cases = new int[][]{
                {even(screenW), even(screenH), 60, RecorderConfig.CODEC_HEVC},
                {even(screenW), even(screenH), 120, RecorderConfig.CODEC_HEVC},
                {1772, 3840, 120, RecorderConfig.CODEC_HEVC},
                {1772, 3840, 60, RecorderConfig.CODEC_HEVC},
                {3840, 2160, 60, RecorderConfig.CODEC_HEVC},
                {1772, 3840, 60, RecorderConfig.CODEC_AVC},
        };
        for (int i = 0; i < cases.length; i++) {
            int codec = cases[i][3];
            CodecProbe.Plan pl = CodecProbe.plan(mimeOf(codec), cases[i][0], cases[i][1], cases[i][2]);
            sb.append("plan ").append(codec == RecorderConfig.CODEC_HEVC ? "H265" : "H264")
                    .append(" ").append(cases[i][0]).append('x').append(cases[i][1])
                    .append('@').append(cases[i][2]).append(" -> ")
                    .append(pl.w).append('x').append(pl.h).append('@').append(pl.fps)
                    .append(" adjusted=").append(pl.adjusted)
                    .append(" codec=").append(pl.codecName)
                    .append(" hw=").append(pl.hardware)
                    .append('\n');
        }
        String stats = RecordService.lastStats;
        if (stats != null && stats.length() > 0) sb.append("last=").append(stats).append('\n');
        String st = RecordService.lastSelfTest;
        if (st != null && st.length() > 0) sb.append("selftest=\n").append(st).append('\n');

        ContentResolver cr = getContentResolver();
        Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        try {
            Cursor c = cr.query(coll, new String[]{MediaStore.MediaColumns._ID},
                    MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?", new String[]{"diag%"}, null);
            if (c != null) {
                while (c.moveToNext()) {
                    cr.delete(ContentUris.withAppendedId(coll, c.getLong(0)), null, null);
                }
                c.close();
            }
        } catch (Throwable ignore) {
        }
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, "diag.txt");
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Capio");
            Uri uri = cr.insert(coll, cv);
            if (uri == null) return;
            OutputStream os = cr.openOutputStream(uri);
            if (os == null) return;
            os.write(sb.toString().getBytes("UTF-8"));
            os.flush();
            os.close();
        } catch (Throwable ignore) {
        }
    }

    /** 当前设置最终会传成什么参数（快捷开关也读这份） */
    private int[] buildCfg() {
        int[] size = pickSize();
        if (size == null) size = new int[]{even(screenW), even(screenH)};
        CodecProbe.Plan eff = planFor(size[0], size[1], pickFps());
        return new int[]{
                eff.w, eff.h, screenDpi, eff.fps, pickBitrate(), pickAudio(), pickCodec(),
                pickAbr(), pickSampleRate(), pickChannels(), pickDelay(),
                swRootHz.isChecked() ? 1 : 0,
                brMode == 1 ? 2 : (brMode == 2 ? 1 : 0),   // UI: VBR/CBR/CQ → 引擎: VBR=0 CQ=1 CBR=2
                swCfr.isChecked() ? 1 : 0,
                swSplit.isChecked() ? SPLIT_MB[splitSizeIdx] : 0,
                swTouches.isChecked() ? 1 : 0,
                0   /* v9.56: 写盘线程方案暂停，强制走直写 */
        };
    }

    /** 关于：名字、版本、技术说明、恢复默认 */
    // ------------------------------------------------------------ 设置持久化

    private static int indexOf(int[] ids, int checkedId) {
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] == checkedId) return i;
        }
        return -1;
    }

    private void checkIfIn(int[] ids, int idx) {
        if (idx < 0 || idx >= ids.length) return;
        View v = findViewById(ids[idx]);
        if (v instanceof android.widget.RadioButton) {
            ((android.widget.RadioButton) v).setChecked(true);
        }
    }

    private void saveLastCfg() {
        try {
            int[] c = buildCfg();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < c.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(c[i]);
            }
            getSharedPreferences(PREF, MODE_PRIVATE).edit()
                    .putString("lastCfg", sb.toString()).apply();
        } catch (Throwable ignore) {
        }
    }

    private void saveSettingsNow() {
        try {
            getSharedPreferences(PREF, MODE_PRIVATE).edit()
                    .putInt("mode", indexOf(MODE_IDS, rgMode.getCheckedRadioButtonId()))
                    .putInt("ori", indexOf(ORI_IDS, rgOri.getCheckedRadioButtonId()))
                    .putInt("res", indexOf(RES_IDS, rgRes.getCheckedRadioButtonId()))
                    .putString("resCustom", etResolution.getText().toString())
                    .putInt("fps", fpsIndex())
                    .putInt("br", indexOf(BR_IDS, rgBitrate.getCheckedRadioButtonId()))
                    .putInt("brMode", brMode)
                    .putString("brCustom", etBitrate.getText().toString())
                    .putInt("codec", indexOf(CODE_IDS, rgCodec.getCheckedRadioButtonId()))
                    .putInt("audio", indexOf(AUDIO_IDS, rgAudio.getCheckedRadioButtonId()))
                    .putInt("abr", indexOf(ABR_IDS, rgAbr.getCheckedRadioButtonId()))
                    .putInt("sr", indexOf(SR_IDS, rgSr.getCheckedRadioButtonId()))
                    .putInt("ch", indexOf(CH_IDS, rgCh.getCheckedRadioButtonId()))
                    .putInt("delay", indexOf(DELAY_IDS, rgDelay.getCheckedRadioButtonId()))
                    .putBoolean("cq", swCq.isChecked())
                    .putBoolean("cfr", swCfr.isChecked())
                    .putBoolean("noClamp", !swClamp.isChecked())
                    .putBoolean("noClampFps", !swClampFps.isChecked())
                    .putBoolean("rootHz", swRootHz.isChecked())
                    .putBoolean("touches", swTouches.isChecked())
                    .putBoolean("split", swSplit.isChecked())
                    .putBoolean("ball", swBall.isChecked())
                    .putBoolean("accDot", swAccDot.isChecked())
                    .putBoolean("muxThread", swMuxThread.isChecked())
                    .putInt("splitIdx", splitSizeIdx)
                    .putInt("cropMode", cropMode)
                    .putString("cropCustom", cropCustomRect == null ? "" :
                            cropCustomRect[0] + "," + cropCustomRect[1] + ","
                                    + cropCustomRect[2] + "," + cropCustomRect[3])
                    .apply();
        } catch (Throwable ignore) {
        }
    }

    private void loadSettings() {
        try {
            android.content.SharedPreferences p = getSharedPreferences(PREF, MODE_PRIVATE);
            if (!p.contains("mode")) return;
            checkIfIn(MODE_IDS, p.getInt("mode", 0));
            checkIfIn(ORI_IDS, p.getInt("ori", 0));
            checkIfIn(RES_IDS, p.getInt("res", 2));
            String rc = p.getString("resCustom", "");
            if (rc != null && rc.length() > 0) etResolution.setText(rc);
            {
                int fi = p.getInt("fps", 3);
                if (fi >= 0 && fi < FPS_IDS.length) checkIfIn(FPS_IDS, fi);
                else if (fi - FPS_IDS.length >= 0 && fi - FPS_IDS.length < extraFpsIds.size()) {
                    rgFps.check(extraFpsIds.get(fi - FPS_IDS.length));
                }
            }
            checkIfIn(BR_IDS, p.getInt("br", 3));
            brMode = p.getInt("brMode", 0);
            String bc = p.getString("brCustom", "");
            if (bc != null && bc.length() > 0) etBitrate.setText(bc);
            checkIfIn(CODE_IDS, p.getInt("codec", 0));
            checkIfIn(AUDIO_IDS, p.getInt("audio", 0));
            checkIfIn(ABR_IDS, p.getInt("abr", 1));
            checkIfIn(SR_IDS, p.getInt("sr", 1));
            checkIfIn(CH_IDS, p.getInt("ch", 1));
            checkIfIn(DELAY_IDS, p.getInt("delay", 0));
            swCq.setChecked(p.getBoolean("cq", false));
            swCfr.setChecked(p.getBoolean("cfr", false));
            swClamp.setChecked(!p.getBoolean("noClamp", false));
            swClampFps.setChecked(!p.getBoolean("noClampFps", false));
            swRootHz.setChecked(p.getBoolean("rootHz", false));
            swTouches.setChecked(p.getBoolean("touches", false));
            swSplit.setChecked(p.getBoolean("split", false));
            swBall.setChecked(p.getBoolean("ball", false));
            swAccDot.setChecked(p.getBoolean("accDot", false));
            swMuxThread.setChecked(p.getBoolean("muxThread", false));
            splitSizeIdx = Math.max(0, Math.min(SPLIT_MB.length - 1, p.getInt("splitIdx", 0)));
            cropMode = Math.max(0, Math.min(CROP_LABEL.length - 1, p.getInt("cropMode", 0)));
            String cc = p.getString("cropCustom", "");
            if (cc != null && cc.length() > 0) {
                String[] parts = cc.split(",");
                if (parts.length >= 4) {
                    try {
                        cropCustomRect = new int[]{Integer.parseInt(parts[0].trim()),
                                Integer.parseInt(parts[1].trim()),
                                Integer.parseInt(parts[2].trim()),
                                Integer.parseInt(parts[3].trim())};
                    } catch (Throwable ignore) { }
                }
            }
            applyCrop();
        } catch (Throwable ignore) {
        }
    }

    private void resetSettings() {
        try {
            getSharedPreferences(PREF, MODE_PRIVATE).edit().clear().apply();
        } catch (Throwable ignore) {
        }
        swMuxThread.setChecked(false);
        swMuxThread.setVisibility(View.GONE);
        rgMode.check(R.id.rModeQuality);
        rgOri.check(R.id.rOriAuto);
        rgRes.check(R.id.rRes1080);
        etResolution.setText("");
        rgFps.check(R.id.rFps60);
        rgBitrate.check(R.id.rBr30);
        etBitrate.setText("");
        rgCodec.check(R.id.rCodecHevc);
        rgAudio.check(R.id.rAudioNone);
        rgAbr.check(R.id.rAbr128);
        rgSr.check(R.id.rSr48);
        rgCh.check(R.id.rChStereo);
        rgDelay.check(R.id.rDelay0);
        swCq.setChecked(false);
        swCfr.setChecked(false);
        swClamp.setChecked(true);
        swClampFps.setChecked(true);
        swRootHz.setChecked(false);
        swTouches.setChecked(false);
        swSplit.setChecked(false);
        swBall.setChecked(false);
        swAccDot.setChecked(false);
        swMuxThread.setChecked(false);
        swMuxThread.setVisibility(View.GONE);
        splitSizeIdx = 0;
        cropMode = 0;
        cropCustomRect = null;
        applyCrop();
        updateInfo();
        Toast.makeText(this, "已恢复默认参数", Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------ 选择器

    private void showPicker(final int kind) {
        if (autoMode()) {
            Toast.makeText(this, "自动模式下参数由设备决定；想自己改请切到「手动」", Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] items;
        int checked = 0;
        String title;
        View anchor;
        switch (kind) {
            case 0:
                title = "分辨率";
                items = new String[]{"480P", "720P", "1080P", "2K", "4K", "原始", "自定义…"};
                checked = resIndex();
                anchor = rowResolution;
                break;
            case 1: {
                title = "帧率";
                int[] base = {15, 24, 30, 60, 90, 120};
                String[] all = new String[base.length + extraFpsVals.size()];
                for (int i = 0; i < base.length; i++) all[i] = base[i] + " fps";
                for (int i = 0; i < extraFpsVals.size(); i++) {
                    all[base.length + i] = extraFpsVals.get(i) + " fps";
                }
                items = all;
                checked = fpsIndex();
                anchor = rowFps;
                break;
            }
            case 2:
                title = "码率";
                items = new String[]{"4 Mbps", "8 Mbps", "16 Mbps", "30 Mbps", "60 Mbps", "100 Mbps", "自定义…"};
                checked = brIndex();
                anchor = rowBitrate;
                break;
            case 3:
                title = "视频编码";
                items = new String[]{"H.265 / HEVC（省体积）", "H.264 / AVC（兼容好）"};
                checked = pickCodec() == RecorderConfig.CODEC_HEVC ? 0 : 1;
                anchor = rowCodec;
                break;
            case 5:
                title = "码率模式";
                items = new String[]{"可变码率 VBR（省体积）", "恒定码率 CBR（码率给足）", "画质优先 CQ"};
                checked = brMode;
                anchor = rowBrMode;
                break;
            case 6:
                title = "区域录制";
                items = CROP_LABEL;
                checked = cropMode;
                anchor = rowCrop;
                break;
            default:
                title = "分段大小";
                items = SPLIT_LABEL;
                checked = splitSizeIdx;
                anchor = rowSplitSize;
                break;
        }
        showSheet(kind, title, items, checked, anchor);
    }

    /** 从点击行位置放大展开的选择器：300ms，先快后慢 */
    private void showSheet(final int kind, String title, final String[] items,
                           int checked, final View anchor) {
        final Dialog dlg = new Dialog(this, R.style.PickerDialogTheme);
        final LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_sheet);

        int padH = dp(16);
        TextView head = new TextView(this);
        head.setText(title);
        head.setTextColor(getColor(R.color.text_dim));
        head.setTextSize(13);
        head.setPadding(padH, dp(14), padH, dp(8));
        card.addView(head);

        ScrollView sc = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < items.length; i++) {
            final int which = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(48));
            row.setPadding(padH, 0, padH, 0);
            row.setBackgroundResource(R.drawable.row_ripple);

            TextView label = new TextView(this);
            label.setText(items[i]);
            label.setTextSize(17);
            label.setTextColor(getColor(R.color.text));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            row.addView(label, lp);

            TextView tick = new TextView(this);
            tick.setText("✓");
            tick.setTextSize(17);
            tick.setTextColor(getColor(R.color.text));
            tick.setVisibility(i == checked ? View.VISIBLE : View.INVISIBLE);
            row.addView(tick);

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dismissSheet(dlg, card, new Runnable() {
                        @Override public void run() { applyPick(kind, which); }
                    });
                }
            });
            list.addView(row);
        }
        sc.addView(list);
        card.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        card.setPadding(0, 0, 0, dp(8));

        dlg.setContentView(card);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = (int) (getResources().getDisplayMetrics().widthPixels * 0.86f);
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.CENTER;
            w.setAttributes(lp);
        }
        dlg.show();

        // 以锚点中心为缩放原点
        final int[] a = new int[2];
        final int[] c = new int[2];
        anchor.getLocationOnScreen(a);
        card.getLocationOnScreen(c);
        card.setPivotX(a[0] + anchor.getWidth() / 2f - c[0]);
        card.setPivotY(a[1] + anchor.getHeight() / 2f - c[1]);
        card.setScaleX(0.82f);
        card.setScaleY(0.82f);
        card.setAlpha(0f);
        card.animate()
                .scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(300)
                .setInterpolator(new DecelerateInterpolator(1.8f))
                .start();
    }

    private void dismissSheet(final Dialog dlg, final View card, final Runnable after) {
        card.animate()
                .scaleX(0.94f).scaleY(0.94f).alpha(0f)
                .setDuration(140)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        try { dlg.dismiss(); } catch (Throwable ignore) { }
                        if (after != null) after.run();
                    }
                }).start();
    }

    // ------------------------------------------------------------ 关于（界面内覆盖）

    /** 把视图加进覆盖层，并确保整层可见 */
    private boolean pushOverlay(View v) {
        if (!ensureOverlay()) return false;
        overlay.setVisibility(View.VISIBLE);
        overlay.addView(v, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        return true;
    }

    /** 移除后如果层空了就隐藏 */
    private void popOverlay(View v) {
        try { overlay.removeView(v); } catch (Throwable ignore) { }
        if (overlay != null && overlay.getChildCount() == 0) {
            overlay.setVisibility(View.GONE);
        }
    }

    private boolean ensureOverlay() {
        if (overlay == null) setupOverlay();
        return overlay != null;
    }

    private void setupOverlay() {
        if (overlay != null) return;
        try {
            ViewGroup content = (ViewGroup) findViewById(android.R.id.content);
            if (content == null || content.getChildCount() == 0) return;
            View page = content.getChildAt(0);
            content.removeViewAt(0);
            FrameLayout wrap = new FrameLayout(this);
            wrap.addView(page, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            overlay = new FrameLayout(this);
            overlay.setVisibility(View.GONE);
            overlay.setClickable(true);
            wrap.addView(overlay, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            content.addView(wrap, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        } catch (Throwable ignore) {
        }
    }

    private int[] gearPoint() {
        View gear = findViewById(R.id.btnSettings);
        int[] gl = new int[2];
        int[] ol = new int[2];
        gear.getLocationOnScreen(gl);
        overlay.getLocationOnScreen(ol);
        int cx = gl[0] + gear.getWidth() / 2 - ol[0];
        int cy = gl[1] + gear.getHeight() / 2 - ol[1];
        return new int[]{cx, cy, Math.max(dp(16), Math.min(gear.getWidth(), gear.getHeight()) / 2)};
    }

    private float coverR(int cx, int cy) {
        int w = overlay.getWidth();
        int h = overlay.getHeight();
        if (w <= 0 || h <= 0) {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            w = dm.widthPixels;
            h = dm.heightPixels;
        }
        double dx = Math.max(cx, w - cx);
        double dy = Math.max(cy, h - cy);
        return (float) Math.hypot(dx, dy);
    }

    private void showAbout() {
        if (aboutView != null) return;
        if (!ensureOverlay()) {
            Toast.makeText(this, "关于打开失败：界面容器未就绪", Toast.LENGTH_SHORT).show();
            return;
        }
        hideDone = false;
        overlay.setAlpha(1f);
        aboutView = new AboutView(this, new AboutView.CloseListener() {
            @Override public void onClose() { hideAbout(); }
        });
        aboutView.setSupportOpener(new Runnable() {
            @Override public void run() { showSupport(); }
        });
        aboutView.setFeedbackOpener(new Runnable() {
            @Override public void run() { showFeedback(); }
        });
        aboutView.setUpdateOpener(new Runnable() {
            @Override public void run() { checkUpdate(); }
        });
        aboutView.setOnboardOpener(new Runnable() {
            @Override public void run() { showOnboardingFromAbout(); }
        });
        overlay.removeAllViews();
        overlay.addView(aboutView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        overlay.setVisibility(View.VISIBLE);
        final int[] p = gearPoint();
        overlay.post(new Runnable() {
            @Override public void run() {
                try {
                    android.animation.Animator an = ViewAnimationUtils.createCircularReveal(
                            overlay, p[0], p[1], p[2], coverR(p[0], p[1]));
                    an.setDuration(340);
                    an.setInterpolator(new DecelerateInterpolator(1.7f));
                    an.start();
                } catch (Throwable t) {
                    // 动画不可用时直接显示完整内容，绝不留在"半个圆"状态
                    try {
                        overlay.setClipToOutline(false);
                    } catch (Throwable ignore) {
                    }
                }
            }
        });
    }

    private void hideAbout() {
        if (overlay == null) return;
        aboutView = null;
        final int[] p = gearPoint();
        // 保险：不管动画发生什么，260+160ms 后一定收掉
        ui.postDelayed(new Runnable() {
            @Override public void run() { finishHide(); }
        }, 420);
        try {
            android.animation.Animator an = ViewAnimationUtils.createCircularReveal(
                    overlay, p[0], p[1], coverR(p[0], p[1]), Math.max(dp(12), p[2]));
            an.setDuration(240);
            an.setInterpolator(new android.view.animation.AccelerateInterpolator(1.6f));
            an.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    finishHide();
                }
            });
            an.start();
        } catch (Throwable t) {
            finishHide();
        }
    }

    private boolean hideDone;

    private void finishHide() {
        if (hideDone) return;
        hideDone = true;
        try {
            if (overlay != null) {
                overlay.removeAllViews();
                overlay.setVisibility(View.GONE);
                overlay.setAlpha(1f);
            }
        } catch (Throwable ignore) {
        }
        spinGear();
    }

    /** 意见反馈：选类型 → 填内容 → 打开 GitHub Issues 新建页（预填标题/正文） */
    private void showFeedback() {
        final String[] types = {"Bug 反馈", "功能建议", "优化 / 其他"};
        new AlertDialog.Builder(this)
                .setTitle("意见反馈")
                .setItems(types, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        showFeedbackInput(types[which]);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showFeedbackInput(final String type) {
        final EditText et = new EditText(this);
        et.setHint("遇到什么问题 / 想加什么功能，越具体越好…");
        et.setMinLines(4);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        new AlertDialog.Builder(this)
                .setTitle(type)
                .setMessage("可直接提交到 GitHub，或发邮件到 1599487358@qq.com")
                .setView(et)
                .setNeutralButton("发邮件", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            // 把收件人/标题/正文都放进 mailto URI（很多邮箱客户端不读 EXTRA_*）
                            String mbody = "[" + type + "]\n" + et.getText().toString()
                                    + "\n\n---\n版本: " + versionName()
                                    + "\n机型: " + android.os.Build.MODEL
                                    + "\n系统: Android " + android.os.Build.VERSION.RELEASE
                                    + "\n\n--- 诊断信息 ---\n" + diagForFeedback();
                            String mailUri = "mailto:1599487358@qq.com"
                                    + "?subject=" + android.net.Uri.encode("Capio " + type)
                                    + "&body=" + android.net.Uri.encode(mbody);
                            Intent m = new Intent(Intent.ACTION_SENDTO,
                                    android.net.Uri.parse(mailUri));
                            m.putExtra(Intent.EXTRA_SUBJECT, "Capio " + type);
                            m.putExtra(Intent.EXTRA_TEXT, mbody);
                            // 让用户选任意邮件客户端（QQ / Gmail / 系统邮件 等都能发）
                            startActivity(Intent.createChooser(m, "选择邮件应用"));
                        } catch (Throwable t) {
                            Toast.makeText(MainActivity.this,
                                    "没有可用的邮件应用，请手动发送到 1599487358@qq.com", Toast.LENGTH_LONG).show();
                        }
                    }
                })
                .setPositiveButton("提交", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String text = et.getText().toString().trim();
                        if (text.length() == 0) {
                            Toast.makeText(MainActivity.this, "还没写内容", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        String body = "[" + type + "]\n" + text
                                + "\n\n---\n版本: " + versionName()
                                + "\n机型: " + android.os.Build.MODEL
                                + "\n系统: Android " + android.os.Build.VERSION.RELEASE
                                + "\n\n--- 诊断信息 ---\n" + diagForFeedback();
                        try {
                            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                    getSystemService(CLIPBOARD_SERVICE);
                            if (cm != null) cm.setPrimaryClip(
                                    android.content.ClipData.newPlainText("capio-feedback", body));
                        } catch (Throwable ignore) { }
                        try {
                            String url = "https://github.com/zzq451/capio/issues/new"
                                    + "?title=" + android.net.Uri.encode("[" + type + "]")
                                    + "&body=" + android.net.Uri.encode(body);
                            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
                        } catch (Throwable t) {
                            Toast.makeText(MainActivity.this,
                                    "已复制到剪贴板，可手动发到 GitHub Issues", Toast.LENGTH_LONG).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void checkUpdate() {
        Toast.makeText(this, "正在检查更新…", Toast.LENGTH_SHORT).show();
        final String cur = versionName();
        UpdateCheck.run(new UpdateCheck.Callback() {
            @Override public void onResult(final String tag, final String url, final String err) {
                runOnUiThread(new Runnable() {
                    @Override public void run() { handleUpdateResult(tag, url, err); }
                });
            }

            private void handleUpdateResult(String tag, String url, String err) {
                if (isFinishing() || isDestroyed()) return;
                if (err != null) {
                    Toast.makeText(MainActivity.this, "检查失败：" + err, Toast.LENGTH_LONG).show();
                    return;
                }
                if (tag == null) return;
                final String latest = tag.replaceAll("^[vV]", "");
                if (latest.equals(cur)) {
                    Toast.makeText(MainActivity.this, "已是最新版本 v" + cur, Toast.LENGTH_SHORT).show();
                    return;
                }
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("发现新版本 " + tag)
                        .setMessage("当前 v" + cur + " → " + tag)
                        .setPositiveButton("下载新版", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) {
                                try {
                                    startActivity(new Intent(Intent.ACTION_VIEW,
                                            android.net.Uri.parse(url)));
                                } catch (Throwable ignore) { }
                            }
                        })
                        .setNegativeButton("以后再说", null)
                        .show();
            }
        });
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) { return "?"; }
    }

    private void showOnboardingFromAbout() {
        // 先关掉关于，再显示引导
        hideAbout();
        ui.postDelayed(new Runnable() {
            @Override public void run() { showOnboarding(); }
        }, 320);
    }

    private void showOnboarding() {
        if (onboardView != null) return;
        if (!ensureOverlay()) return;
        onboardView = new OnboardingView(this, new OnboardingView.DoneListener() {
            @Override public void onDone() { hideOverlayAll(); }
        });
        pushOverlay(onboardView);
    }

    private void hideOverlayAll() {
        onboardView = null;
        if (overlay != null) {
            overlay.removeAllViews();
            overlay.setVisibility(View.GONE);
        }
        try {
            getSharedPreferences(PREF, MODE_PRIVATE).edit()
                    .putBoolean("onboarded", true).apply();
        } catch (Throwable ignore) {
        }
    }

    private void showLibrary() {
        if (libraryView != null) return;
        if (!ensureOverlay()) {
            Toast.makeText(this, "视频库打开失败", Toast.LENGTH_SHORT).show();
            return;
        }
        libraryView = new LibraryView(this, new LibraryView.CloseListener() {
            @Override public void onClose() { hideLibrary(); }
        });
        if (!pushOverlay(libraryView)) {
            libraryView = null;
            Toast.makeText(this, "视频库打开失败", Toast.LENGTH_SHORT).show();
        }
    }

    private void hideLibrary() {
        if (libraryView == null) return;
        final View v = libraryView;
        libraryView = null;
        popOverlay(v);
    }

    private void showNotice() {
        if (noticeView != null) return;
        if (!ensureOverlay()) {
            Toast.makeText(this, "公告打开失败：界面容器未就绪", Toast.LENGTH_SHORT).show();
            return;
        }
        noticeView = new NoticeView(this, new NoticeView.CloseListener() {
            @Override public void onClose() { hideNotice(); }
        });
        if (!pushOverlay(noticeView)) {
            noticeView = null;
            Toast.makeText(this, "公告打开失败", Toast.LENGTH_SHORT).show();
        }
    }

    private void hideNotice() {
        if (noticeView == null) return;
        final View v = noticeView;
        noticeView = null;
        popOverlay(v);
    }

    private void showSupport() {
        if (supportView != null) return;
        if (!ensureOverlay()) return;
        supportView = new SupportView(this, new SupportView.CloseListener() {
            @Override public void onClose() { hideSupport(); }
        });
        if (!pushOverlay(supportView)) {
            supportView = null;
        }
    }

    private void hideSupport() {
        if (supportView == null) return;
        final View v = supportView;
        supportView = null;
        popOverlay(v);
    }

    @Override
    public void onBackPressed() {
        if (libraryView != null) {
            hideLibrary();
            return;
        }
        if (noticeView != null) {
            hideNotice();
            return;
        }
        if (supportView != null) {
            hideSupport();
            return;
        }
        if (aboutView != null) {
            hideAbout();
            return;
        }
        super.onBackPressed();
    }

    /** 从关于页收回的瞬间，齿轮转一圈 */
    private void spinGear() {
        final View gear = findViewById(R.id.btnSettings);
        if (gear == null) return;
        doSpin(gear);
    }

    private void doSpin(final View gear) {
        try {
            gear.setPivotX(gear.getWidth() / 2f);
            gear.setPivotY(gear.getHeight() / 2f);
            gear.setRotation(0f);
            gear.animate()
                    .rotation(360f)
                    .setDuration(420)
                    .setInterpolator(new DecelerateInterpolator(1.6f))
                    .withEndAction(new Runnable() {
                        @Override public void run() { gear.setRotation(0f); }
                    })
                    .start();
        } catch (Throwable ignore) {
        }
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    private void applyPick(int kind, int which) {
        switch (kind) {
            case 0:
                switch (which) {
                    case 0: rgRes.check(R.id.rRes480); break;
                    case 1: rgRes.check(R.id.rRes720); break;
                    case 2: rgRes.check(R.id.rRes1080); break;
                    case 3: rgRes.check(R.id.rRes2k); break;
                    case 4: rgRes.check(R.id.rRes4k); break;
                    case 5: rgRes.check(R.id.rResNative); break;
                    default: askCustomResolution(); break;
                }
                break;
            case 1: {
                int[] ids = {R.id.rFps15, R.id.rFps24, R.id.rFps30, R.id.rFps60, R.id.rFps90, R.id.rFps120};
                if (which < ids.length) {
                    rgFps.check(ids[Math.max(0, which)]);
                } else {
                    int i = which - ids.length;
                    if (i >= 0 && i < extraFpsIds.size()) rgFps.check(extraFpsIds.get(i));
                }
                break;
            }
            case 2:
                switch (which) {
                    case 0: rgBitrate.check(R.id.rBr4); break;
                    case 1: rgBitrate.check(R.id.rBr8); break;
                    case 2: rgBitrate.check(R.id.rBr16); break;
                    case 3: rgBitrate.check(R.id.rBr30); break;
                    case 4: rgBitrate.check(R.id.rBr60); break;
                    case 5: rgBitrate.check(R.id.rBr100); break;
                    default: askCustomBitrate(); break;
                }
                break;
            case 3:
                rgCodec.check(which == 0 ? R.id.rCodecHevc : R.id.rCodecAvc);
                break;
            case 5:
                brMode = which;
                break;
            case 6:
                if (which == 5) {
                    Intent ci = new Intent(MainActivity.this, CropSelectActivity.class);
                    if (cropCustomRect != null && cropCustomRect.length >= 4) {
                        ci.putExtra(CropSelectActivity.EXTRA_X, cropCustomRect[0])
                          .putExtra(CropSelectActivity.EXTRA_Y, cropCustomRect[1])
                          .putExtra(CropSelectActivity.EXTRA_W, cropCustomRect[2])
                          .putExtra(CropSelectActivity.EXTRA_H, cropCustomRect[3]);
                    }
                    startActivityForResult(ci, REQ_CROP);
                    return;
                }
                cropMode = Math.max(0, Math.min(4, which));
                applyCrop();
                break;
            default:
                splitSizeIdx = Math.max(0, Math.min(SPLIT_MB.length - 1, which));
                break;
        }
        updateInfo();
    }

    /**
     * 把「区域录制」选择落到引擎读取的静态字段上。
     * 屏幕像素坐标 {x, y, w, h}；全屏时置 null（引擎走原来的直通逻辑）。
     */
    private void applyCrop() {
        RecorderConfig.cropRect = cropRectFor(cropMode);
    }

    private int[] cropRectFor(int mode) {
        if (mode <= 0) return null;
        int w = even(screenW);
        int h = even(screenH);
        int halfW = even(w / 2);
        int halfH = even(h / 2);
        switch (mode) {
            case 1:  return new int[]{0, 0, w, halfH};                    // 上半
            case 2:  return new int[]{0, h - halfH, w, halfH};            // 下半
            case 3:  return new int[]{0, 0, halfW, h};                    // 左半
            case 4:  return new int[]{w - halfW, 0, halfW, h};            // 右半
            default: return cropCustomRect;                              // 自定义
        }
    }

    private void askCustomResolution() {
        final EditText input = new EditText(this);
        input.setHint("宽x高，例如 1080x2340");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        input.setText(etResolution.getText().toString());
        new AlertDialog.Builder(this)
                .setTitle("自定义分辨率")
                .setView(input)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        etResolution.setText(input.getText().toString().trim());
                        updateInfo();
                    }
                })
                .setNeutralButton("清除", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        etResolution.setText("");
                        updateInfo();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void askCustomBitrate() {
        final EditText input = new EditText(this);
        input.setHint("kbps，例如 80000");
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setText(etBitrate.getText().toString());
        new AlertDialog.Builder(this)
                .setTitle("自定义码率")
                .setView(input)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        etBitrate.setText(input.getText().toString().trim());
                        updateInfo();
                    }
                })
                .setNeutralButton("清除", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        etBitrate.setText("");
                        updateInfo();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private int resIndex() {
        int id = rgRes.getCheckedRadioButtonId();
        if (id == R.id.rRes480) return 0;
        if (id == R.id.rRes720) return 1;
        if (id == R.id.rRes2k) return 3;
        if (id == R.id.rRes4k) return 4;
        if (id == R.id.rResNative) return 5;
        return 2;
    }

    private int fpsIndex() {
        int id = rgFps.getCheckedRadioButtonId();
        if (id == R.id.rFps15) return 0;
        if (id == R.id.rFps24) return 1;
        if (id == R.id.rFps30) return 2;
        if (id == R.id.rFps90) return 4;
        if (id == R.id.rFps120) return 5;
        for (int i = 0; i < extraFpsIds.size(); i++) {
            if (extraFpsIds.get(i) == id) return 6 + i;
        }
        return 3;
    }

    private int brIndex() {
        int id = rgBitrate.getCheckedRadioButtonId();
        if (id == R.id.rBr4) return 0;
        if (id == R.id.rBr8) return 1;
        if (id == R.id.rBr16) return 2;
        if (id == R.id.rBr60) return 4;
        if (id == R.id.rBr100) return 5;
        return 3;
    }

    /** 把宽高换算成常见比例标签，便于跨机型理解 */
    static String ratioLabel(int w, int h) {
        if (w <= 0 || h <= 0) return "";
        double r = (double) Math.max(w, h) / Math.min(w, h);
        double[][] table = {{16, 9}, {18, 9}, {19.5, 9}, {20, 9}, {21, 9},
                {4, 3}, {3, 2}, {16, 10}, {5, 4}};
        String best = null;
        double bestDiff = 1e9;
        for (double[] t : table) {
            double v = t[0] / t[1];
            double d = Math.abs(v - r);
            if (d < bestDiff) {
                bestDiff = d;
                String a = (t[0] == Math.rint(t[0])) ? String.valueOf((int) t[0]) : String.valueOf(t[0]);
                String b = (t[1] == Math.rint(t[1])) ? String.valueOf((int) t[1]) : String.valueOf(t[1]);
                best = a + ":" + b;
            }
        }
        if (best != null && bestDiff < 0.08) return best;
        return String.format(java.util.Locale.US, "%.2f:1", r);
    }

    private void updatePickerValues(int[] size, int fps, int br, int codec) {
        if (size == null) {
            valResolution.setText("格式错误");
            if (tvResRatio != null) tvResRatio.setText("");
        } else {
            valResolution.setText(size[0] + "×" + size[1]);
            if (tvResRatio != null) {
                StringBuilder sb = new StringBuilder("画面比例 ")
                        .append(ratioLabel(size[0], size[1]))
                        .append(" · ").append(size[0] > size[1] ? "横屏" : "竖屏");
                if (planVal != null && planVal.adjusted
                        && (planVal.w != size[0] || planVal.h != size[1])) {
                    sb.append(" · 已收口 ").append(planVal.w).append("×").append(planVal.h);
                    sb.append("，建议改选较低一档");
                }
                double mpps = (double) planVal.w * planVal.h * fps / 1e6;
                if (mpps > 200) {
                    sb.append(" · 此组合超出编码能力（")
                      .append(Math.round(mpps)).append(" MP/s），建议降帧率或选 720P");
                }
                tvResRatio.setText(sb.toString());
                tvResRatio.setText(sb.toString());
            }
        }
        valFps.setText(fps + " fps");
        valBitrate.setText(bitrateText(br));
        valCodec.setText(codec == RecorderConfig.CODEC_HEVC ? "H.265" : "H.264");
        if (valBrMode != null) {
            valBrMode.setText(brMode == 0 ? "VBR" : (brMode == 1 ? "CBR" : "CQ"));
        }
        if (valSplitSize != null) {
            valSplitSize.setText(SPLIT_LABEL[splitSizeIdx]);
            rowSplitSize.setEnabled(swSplit.isChecked());
            rowSplitSize.setAlpha(swSplit.isChecked() ? 1f : 0.45f);
        }
        if (valCrop != null) {
            int[] cr = cropRectFor(cropMode);
            valCrop.setText(cr == null ? CROP_LABEL[0]
                    : CROP_LABEL[Math.min(cropMode, CROP_LABEL.length - 1)] + " " + cr[2] + "×" + cr[3]);
        }
        boolean enabled = !autoMode();
        for (View v : new View[]{rowResolution, rowFps, rowBitrate, rowCodec}) {
            if (v != null) {
                v.setEnabled(enabled);
                v.setAlpha(enabled ? 1f : 0.45f);
            }
        }
    }

    // ------------------------------------------------------------ 参数收集

    private boolean autoMode() {
        return rgMode.getCheckedRadioButtonId() != R.id.rModeManual;
    }

    private int autoKind() {
        int id = rgMode.getCheckedRadioButtonId();
        if (id == R.id.rModeFps) return AutoTuner.MODE_FPS;
        if (id == R.id.rModeBalanced) return AutoTuner.MODE_BALANCED;
        return AutoTuner.MODE_QUALITY;
    }

    private AutoTuner.Result autoResult() {
        int shortSide = Math.min(screenW, screenH);
        int longSide = Math.max(screenW, screenH);
        boolean landscape = isLandscapeNow();
        int cw = landscape ? longSide : shortSide;
        int ch = landscape ? shortSide : longSide;
        CodecProbe.Plan pl = planFor(cw, ch, 120);
        int capW = pl.capW > 0 ? pl.capW : 4096;
        int capH = pl.capH > 0 ? pl.capH : 2176;
        String key = "auto|" + autoKind() + "|" + cw + "x" + ch + "|" + capW + "x" + capH
                + "|" + Math.round(refreshRate) + "|" + Math.round(AutoTuner.measuredMpps);
        if (key.equals(autoKey) && autoVal != null) return autoVal;
        autoVal = AutoTuner.tune(autoKind(), cw, ch, refreshRate, capW, capH);
        autoKey = key;
        return autoVal;
    }

    /** @return null 表示自定义分辨率写错了 */
    private int[] pickSize() {
        if (autoMode()) {
            AutoTuner.Result r = autoResult();
            return new int[]{r.w, r.h};
        }
        String custom = etResolution.getText().toString().trim();
        if (custom.length() > 0) {
            // 填了自定义就只认它；写错了返回 null，界面会提示
            return parseCustomSize(custom);
        }

        int shortSide = Math.min(screenW, screenH);
        int longSide = Math.max(screenW, screenH);
        boolean landscape = isLandscapeNow();
        int canvasW = landscape ? longSide : shortSide;
        int canvasH = landscape ? shortSide : longSide;

        int id = rgRes.getCheckedRadioButtonId();
        int canvasShort = Math.min(canvasW, canvasH);
        int canvasLong = Math.max(canvasW, canvasH);
        double scale;
        if (id == R.id.rRes480) {
            scale = 480.0 / canvasShort;
        } else if (id == R.id.rRes720) {
            scale = 720.0 / canvasShort;
        } else if (id == R.id.rRes1080) {
            scale = 1080.0 / canvasShort;
        } else if (id == R.id.rRes4k) {
            scale = 3840.0 / canvasLong;
        } else if (id == R.id.rRes2k) {
            scale = 1440.0 / canvasShort;
        } else {
            return new int[]{even(canvasW), even(canvasH)};
        }
        // 480/720/1080 这几个预设超过屏幕时保持 1:1（无意义放大）；
        // 4K 是用户显式要求，允许放大，最终由编码器上限决定
        if (scale > 1.0 && id != R.id.rRes4k && id != R.id.rRes2k) scale = 1.0;
        int w = (int) Math.round(canvasW * scale);
        int h = (int) Math.round(canvasH * scale);
        return new int[]{even(w), even(h)};
    }

    private static int[] parseCustomSize(String raw) {
        String s = raw.toLowerCase().replace('×', 'x').replace('*', 'x')
                .replace(',', 'x').replace(' ', 'x');
        String[] parts = s.split("x");
        if (parts.length != 2) return null;
        try {
            int w = Integer.parseInt(parts[0].trim());
            int h = Integer.parseInt(parts[1].trim());
            if (w < 16 || h < 16 || w > 8192 || h > 8192) return null;
            return new int[]{even(w), even(h)};
        } catch (Throwable t) {
            return null;
        }
    }

    private static int even(int v) {
        if (v < 2) return 2;
        return (v & 1) == 0 ? v : v - 1;
    }

    private int pickFps() {
        if (autoMode()) return autoResult().fps;
        int id = rgFps.getCheckedRadioButtonId();
        if (id == R.id.rFps15) return 15;
        if (id == R.id.rFps24) return 24;
        if (id == R.id.rFps30) return 30;
        if (id == R.id.rFps60) return 60;
        if (id == R.id.rFps90) return 90;
        for (int i = 0; i < extraFpsIds.size(); i++) {
            if (extraFpsIds.get(i) == id) return extraFpsVals.get(i);
        }
        return 120;
    }

    private int pickBitrate() {
        if (autoMode()) return autoResult().bitrate;
        String raw = etBitrate.getText().toString().trim();
        if (raw.length() > 0) {
            try {
                int v = Integer.parseInt(raw);
                if (v >= 200 && v <= 400000) return v;
            } catch (Throwable ignored) {
            }
        }
        int id = rgBitrate.getCheckedRadioButtonId();
        if (id == R.id.rBr4) return 4000000;
        if (id == R.id.rBr8) return 8000000;
        if (id == R.id.rBr16) return 16000000;
        if (id == R.id.rBr60) return 60000000;
        if (id == R.id.rBr100) return 100000000;
        return 30000000;
    }

    private int pickCodec() {
        return rgCodec.getCheckedRadioButtonId() == R.id.rCodecAvc
                ? RecorderConfig.CODEC_AVC : RecorderConfig.CODEC_HEVC;
    }

    private int pickAudio() {
        int id = rgAudio.getCheckedRadioButtonId();
        if (id == R.id.rAudioMic) return RecorderConfig.AUDIO_MIC;
        if (id == R.id.rAudioInternal) return RecorderConfig.AUDIO_INTERNAL;
        if (id == R.id.rAudioBoth) return RecorderConfig.AUDIO_BOTH;
        return RecorderConfig.AUDIO_NONE;
    }

    private int pickAbr() {
        int id = rgAbr.getCheckedRadioButtonId();
        if (id == R.id.rAbr64) return 64000;
        if (id == R.id.rAbr192) return 192000;
        if (id == R.id.rAbr256) return 256000;
        if (id == R.id.rAbr320) return 320000;
        return 128000;
    }

    private int pickSampleRate() {
        return rgSr.getCheckedRadioButtonId() == R.id.rSr441 ? 44100 : 48000;
    }

    private int pickChannels() {
        return rgCh.getCheckedRadioButtonId() == R.id.rChMono ? 1 : 2;
    }

    private int pickDelay() {
        int id = rgDelay.getCheckedRadioButtonId();
        if (id == R.id.rDelay3) return 3;
        if (id == R.id.rDelay5) return 5;
        return 0;
    }

    private static String bitrateText(int br) {
        if (br >= 1000000) {
            if (br % 1000000 == 0) return (br / 1000000) + " Mbps";
            return String.format(LocaleHolder.US, "%.1f Mbps", br / 1000000.0);
        }
        return br + " kbps";
    }

    private static String mbPerMinText(int br) {
        return String.format(LocaleHolder.US, "%.0f", br / 8.0 / 1024.0 * 60.0);
    }

    private void updateInfo() {
        if (swClamp != null) RecorderConfig.noClamp = !swClamp.isChecked();
        if (swClampFps != null) RecorderConfig.noClampFps = !swClampFps.isChecked();
        int[] s = pickSize();
        int fps = pickFps();
        CodecProbe.Plan eff = (s == null) ? null : planFor(s[0], s[1], fps);
        int br = pickBitrate();
        int audio = pickAudio();
        int abr = pickAbr();
        int sr = pickSampleRate();
        int ch = pickChannels();

        String custom = etResolution.getText().toString().trim();
        boolean customBad = custom.length() > 0 && parseCustomSize(custom) == null;

        StringBuilder sb = new StringBuilder();
        if (s == null || customBad || eff == null) {
            sb.append("输出  分辨率格式不对，写成 宽x高（如 1080x2340）");
        } else {
            sb.append("输出  ").append(eff.w).append(" × ").append(eff.h)
                    .append("  ·  ").append(eff.fps).append(" fps")
                    .append("  ·  ").append(bitrateText(br))
                    .append("  ·  ").append(pickCodec() == RecorderConfig.CODEC_HEVC ? "H.265" : "H.264")
                    .append(swCq.isChecked() ? "  ·  CQ画质优先" : "");
        }
        sb.append("\n音频  ");
        if (audio == RecorderConfig.AUDIO_NONE) {
            sb.append("无（MP4 不含音轨）");
        } else {
            sb.append(audio == RecorderConfig.AUDIO_MIC ? "麦克风"
                    : audio == RecorderConfig.AUDIO_INTERNAL ? "系统内部音频"
                    : "麦克风 + 系统音频");
            sb.append("  ·  AAC ").append((abr / 1000) + " kbps")
                    .append(" / ").append(sr).append(" Hz / ")
                    .append(ch == 1 ? "单声道" : "立体声");
        }
        if (eff != null && eff.encoderText != null) {
            sb.append("\n编码  ").append(eff.encoderText);
        }
        sb.append("\n保存  内部存储/Movies/Capio/");
        String stats = RecordService.lastStats;
        if (stats != null && stats.length() > 0) {
            sb.append("\n上一条  ").append(stats);
            sb.append("\n为什么不是 ").append(pickFps()).append(" fps：录屏只在屏幕内容变化时才")
              .append("产生新帧。画面不动 = 不产帧，动得快 = 帧数多，所以每条录制的实际帧率都不同，")
              .append("它反映的是那段时间屏幕真实刷新了多少次，不是编码器能跑多快。");
        }
        if (pickDelay() > 0) {
            sb.append("  ·  倒计时 ").append(pickDelay()).append(" 秒");
        }
        tvInfo.setText(sb.toString());
        updatePickerValues(s, (eff != null ? eff.fps : fps), br, pickCodec());
        ui.removeCallbacks(saveTask);
        ui.postDelayed(saveTask, 500);
        saveLastCfg();

        if (autoMode()) {
            AutoTuner.Result ar = autoResult();
            tvModeHint.setText(ar.why + "（下面的手动项不生效）");
        } else {
            tvModeHint.setText("手动：所有参数自己定；拿不准就用左边的自动");
        }

        if (s != null && !customBad && eff != null) {
            int shortOut = Math.min(eff.w, eff.h);
            String note;
            if (eff.adjusted) {
                note = "  ·  编码器吃不下原参数，已收到 " + eff.w + "×" + eff.h
                        + " @" + eff.fps + "fps"
                        + (eff.capH > 0 && eff.capH < s[1]
                            ? "（编码器最高 " + eff.capH + " 高，屏幕 " + s[1] + " 高必然要缩）" : "");
            } else if (shortOut > Math.min(screenW, screenH)) {
                note = "  ·  比屏幕大，属于放大（不会凭空变清晰，方便后期裁切/统一规格）";
            } else if (shortOut == Math.min(screenW, screenH)) {
                note = "  ·  等于屏幕原分辨率";
            } else {
                note = "  ·  缩小，省空间";
            }
            tvResHint.setText("屏幕 " + screenW + " × " + screenH + "，每分钟约 "
                    + mbPerMinText(br) + " MB（视频码率估算）" + note);
        } else {
            tvResHint.setText("屏幕 " + screenW + " × " + screenH + "；自定义格式：宽x高");
        }

        // 像素吞吐预算：本机实测约 228 兆像素/秒（2340×1080@90 = 1920×1080@110）
        double pixelRate = (eff == null) ? 0 : (eff.w * (double) eff.h * eff.fps / 1e6);
        String budget;
        if (pixelRate > 240) {
            int suggest = (int) Math.floor(228e6 / (eff.w * (double) eff.h));
            budget = "本机吞吐上限约 228 兆像素/秒：这个尺寸最高约 " + Math.max(1, suggest)
                    + " 帧，要 120 帧请降到约 190 万像素（横屏 1920×1004 / 竖屏 940×2040 / 720P）";
        } else if (pixelRate > 0) {
            budget = "像素吞吐 " + Math.round(pixelRate) + " 兆/秒（本机实测上限约 228）";
        } else {
            budget = "";
        }

        int fpsOut = (eff != null) ? eff.fps : fps;
        if (fpsOut > Math.round(refreshRate)) {
            tvFpsHint.setText("屏幕刷新率只有 " + Math.round(refreshRate)
                    + " Hz，选 " + fpsOut + " fps 会有重复帧；高 fps 主要给 120Hz 屏用"
                    + (budget.length() > 0 ? "\n" + budget : ""));
        } else {
            tvFpsHint.setText("屏幕刷新率 " + Math.round(refreshRate)
                    + " Hz，当前帧率不超过它；静态画面不产生新帧，实际帧率见底部「上一条」"
                    + (budget.length() > 0 ? "\n" + budget : ""));
        }
    }

    /** 避免依赖 Locale 构造；这里固定用 US 保证小数点是点 */
    private static final class LocaleHolder {
        static final java.util.Locale US = java.util.Locale.US;
    }

    // ------------------------------------------------------------ 状态刷新

    private void refreshState() {
        int st = RecordService.state;
        boolean recording = st == RecordService.ST_RECORDING;
        if (st != lastStateSeen) {
            lastStateSeen = st;
            stateSince = SystemClock.elapsedRealtime();
        }
        boolean busy = st != RecordService.ST_IDLE;

        if (recording) {
            long ms = SystemClock.elapsedRealtime() - RecordService.startedAtElapsed;
            float lf = RecordService.liveFps;
            float hz = RecordService.panelHz;
            StringBuilder t = new StringBuilder(mmss(ms));
            if (hz > 0) t.append("\n屏 ").append(Math.round(hz)).append("Hz");
            if (lf > 0) t.append("\n录入 ").append(Math.round(lf)).append("fps");
            tvTimer.setText(t.toString());
            tvTimer.setTextColor(getColor(R.color.record));
            btnRecord.setText("停止录制");
            btnRecord.setBackgroundResource(R.drawable.bg_btn_stop);
            btnRecord.setEnabled(true);
            liveDot.setBackgroundResource(R.drawable.dot_red);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            tvTimer.setText("00:00");
            tvTimer.setTextColor(getColor(R.color.text_dim));
            liveDot.setBackgroundResource(R.drawable.dot_idle);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (st == RecordService.ST_STOPPING) {
                btnRecord.setText("保存中…");
                btnRecord.setBackgroundResource(R.drawable.bg_btn_stop);
                btnRecord.setEnabled(false);
            } else if (st == RecordService.ST_PREPARING) {
                int left = RecordService.countdownLeft;
                btnRecord.setText(left > 0 ? (left + " 秒后开始…") : "准备中…");
                btnRecord.setBackgroundResource(R.drawable.bg_btn_record);
                btnRecord.setEnabled(false);
            } else {
                btnRecord.setText("开始录制");
                btnRecord.setBackgroundResource(R.drawable.bg_btn_record);
                btnRecord.setEnabled(true);
            }
        }

        boolean auto = autoMode();
        if (manualGroup != null) setEnabledRecursive(manualGroup, !auto && !busy);
        if (valSysPerm != null) {
            boolean w = SysSettings.canWrite(this);
            valSysPerm.setText(w ? "已授权" : "未授权");
            valSysPerm.setTextColor(getColor(w ? R.color.text : R.color.text_dim));
        }
        if (valAccDot != null) {
            boolean on = accEnabled();
            valAccDot.setText(on ? "已授权" : "未授权");
            valAccDot.setTextColor(getColor(on ? R.color.text : R.color.text_dim));
        }
        if (busy != lastBusy) {
            lastBusy = busy;
            setEnabledRecursive(findViewById(R.id.cards), !busy);
        }

        String err = RecordService.lastError;
        if (err != null && err.length() > 0 && !err.equals(lastShownError)) {
            lastShownError = err;
            Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            writeDiag();          // 先把错误落盘再清掉提示
        }

        String selfTest = RecordService.lastSelfTest;
        if (selfTest != null && selfTest.length() > 0 && !selfTest.equals(lastSelfTestShown)) {
            lastSelfTestShown = selfTest;
            tvSelfTest.setText("自检结果（镜像 / 编码上限）\n" + selfTest);
            if (probeAnim != null) probeAnim.setVisibility(View.GONE);
            writeDiag();
        }

        String file = RecordService.lastFile;
        // 只在「录制中 → 已停止」这一刻提示，避免录制中冒出来
        if (prevBusyForToast && !busy && file != null && file.length() > 0
                && !file.equals(lastFileShown)) {
            lastFileShown = file;
            String name = file;
            int slash = name.lastIndexOf('/');
            if (slash >= 0 && slash + 1 < name.length()) name = name.substring(slash + 1);
            Toast.makeText(this, "已保存  " + name, Toast.LENGTH_SHORT).show();
            writeDiag();
        }
        prevBusyForToast = busy;
    }

    private void startProbeAnimation() {
        try {
            if (probeAnim != null) probeAnim.setVisibility(View.VISIBLE);
            if (probeAnimator != null) probeAnimator.cancel();
            probeAnimator = ValueAnimator.ofFloat(0f, 1f);
            probeAnimator.setDuration(700);
            probeAnimator.setRepeatCount(30);
            probeAnimator.setRepeatMode(ValueAnimator.REVERSE);
            final float span = 600f;
            probeAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    float f = (Float) a.getAnimatedValue();
                    probeAnim.setTranslationX(f * span);
                }
            });
            probeAnimator.start();
        } catch (Throwable ignore) {
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    /** 无障碍服务是否已启用 */
    private boolean accEnabled() {
        try {
            String s = android.provider.Settings.Secure.getString(getContentResolver(),
                    android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return s != null && s.contains(getPackageName() + "/" + TouchDotService.class.getName());
        } catch (Throwable t) {
            return false;
        }
    }

    private void setEnabledRecursive(View v, boolean enabled) {
        if (v == null) return;
        v.setEnabled(enabled);
        v.setAlpha(enabled ? 1f : 0.45f);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                setEnabledRecursive(g.getChildAt(i), enabled);
            }
        }
    }

    private static String mmss(long ms) {
        long s = ms / 1000;
        return String.format(LocaleHolder.US, "%02d:%02d", s / 60, s % 60);
    }

    // ------------------------------------------------------------ 启动录制

    private void startProjectionRequest() {
        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        try {
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
        } catch (Throwable t) {
            Toast.makeText(this, "无法发起录屏授权：" + t, Toast.LENGTH_LONG).show();
        }
    }

    private void beginRecord() {
        if (RecordService.state != RecordService.ST_IDLE) {
            Toast.makeText(this, "录制服务仍在收尾，请稍候再试", Toast.LENGTH_SHORT).show();
            return;
        }
        if (pickSize() == null) {
            Toast.makeText(this, "自定义分辨率写成 宽x高，例如 1080x2340", Toast.LENGTH_LONG).show();
            return;
        }
        if (LiveUpdates.supported() && !LiveUpdates.canPost(this)
                && !getSharedPreferences("capio_settings", MODE_PRIVATE)
                        .getBoolean("livePrompted", false)) {
            getSharedPreferences("capio_settings", MODE_PRIVATE).edit()
                    .putBoolean("livePrompted", true).apply();
            new AlertDialog.Builder(this)
                    .setTitle("开启实时动态？")
                    .setMessage("Android 16 的状态栏胶囊 / 岛可以显示「录制中」。\n系统默认不允许，需要你在设置里为 Capio 打开「实时动态」。")
                    .setPositiveButton("去开启", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            if (!LiveUpdates.openSettings(MainActivity.this)) {
                                Toast.makeText(MainActivity.this, "打不开实时动态设置",
                                        Toast.LENGTH_SHORT).show();
                            }
                        }
                    })
                    .setNegativeButton("这次先不", null)
                    .show();
            return;
        }
        if (pickAudio() != RecorderConfig.AUDIO_NONE
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            pendingStart = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO_PERM);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{POST_NOTIFICATIONS}, REQ_NOTIF_PERM);
        }
        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        try {
            Toast.makeText(this, "请在系统弹窗里点「允许」开始录制", Toast.LENGTH_SHORT).show();
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
        } catch (Throwable t) {
            Toast.makeText(this, "无法发起录屏授权：" + t, Toast.LENGTH_LONG).show();
        }
    }

    private void sendStop() {
        try {
            Intent i = new Intent(this, RecordService.class).setAction(RecordService.ACTION_STOP);
            startService(i);
        } catch (Throwable t) {
            Toast.makeText(this, "停止失败：" + t, Toast.LENGTH_LONG).show();
        }
        ui.postDelayed(new Runnable() {
            @Override public void run() { refreshState(); }
        }, 150);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CROP) {
            if (resultCode == RESULT_OK && data != null) {
                int m = data.getIntExtra(CropSelectActivity.EXTRA_MODE, -1);
                if (m >= 0 && m <= 4) {
                    cropMode = m;
                    applyCrop();
                    updateInfo();
                    return;
                }
                int x = Math.max(0, data.getIntExtra(CropSelectActivity.EXTRA_X, 0));
                int y = Math.max(0, data.getIntExtra(CropSelectActivity.EXTRA_Y, 0));
                int w = Math.max(2, data.getIntExtra(CropSelectActivity.EXTRA_W, 0));
                int h = Math.max(2, data.getIntExtra(CropSelectActivity.EXTRA_H, 0));
                cropCustomRect = new int[]{x, y, w, h};
                cropMode = 5;
                applyCrop();
                updateInfo();
            }
            return;
        }
        if (requestCode == REQ_ABOUT) {
            spinGear();
            return;
        }
        if (requestCode != REQ_CAPTURE) return;
        if (resultCode != RESULT_OK || data == null) {
            Toast.makeText(this, "已取消录屏授权", Toast.LENGTH_SHORT).show();
            return;
        }
        if (testMode) {
            testMode = false;
            startProbeAnimation();
            Intent t = new Intent(this, RecordService.class)
                    .setAction(RecordService.ACTION_TEST)
                    .putExtra(RecordService.EXTRA_CODE, resultCode)
                    .putExtra(RecordService.EXTRA_DATA, data);
            try {
                startForegroundService(t);
            } catch (Throwable ex) {
                Toast.makeText(this, "启动自检失败：" + ex, Toast.LENGTH_LONG).show();
            }
            toast("自检开始，请保持本界面显示（约 12 秒）");
            return;
        }
        if (pickSize() == null) {
            Toast.makeText(this, "分辨率参数不正确", Toast.LENGTH_SHORT).show();
            return;
        }
        int[] cfg = buildCfg();
        Intent i = new Intent(this, RecordService.class)
                .setAction(RecordService.ACTION_START)
                .putExtra(RecordService.EXTRA_CODE, resultCode)
                .putExtra(RecordService.EXTRA_DATA, data)
                .putExtra(RecordService.EXTRA_CFG, cfg);
        try {
            startForegroundService(i);
        } catch (Throwable t) {
            Toast.makeText(this, "启动录制服务失败：" + t, Toast.LENGTH_LONG).show();
            return;
        }
        ui.postDelayed(new Runnable() {
            @Override public void run() { refreshState(); }
        }, 300);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO_PERM) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (!granted) {
                rgAudio.check(R.id.rAudioNone);
                Toast.makeText(this, "没有录音权限，这次只录画面", Toast.LENGTH_LONG).show();
            }
            if (pendingStart) {
                pendingStart = false;
                beginRecord();
            }
        }
    }

    // ------------------------------------------------------------ 生命周期

    @Override
    protected void onResume() {
        super.onResume();
        try {
            if (onboardView != null) onboardView.refreshPerms();
        } catch (Throwable ignore) {
        }
        RecordService.listener = new RecordService.Listener() {
            @Override public void onRecordingStateChanged() {
                ui.post(new Runnable() {
                    @Override public void run() { refreshState(); }
                });
            }
        };
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    @Override
    protected void onPause() {
        RecordService.listener = null;
        ui.removeCallbacks(tick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        try {
            if (sensorManager != null && gravListener != null) {
                sensorManager.unregisterListener(gravListener);
            }
        } catch (Throwable ignore) {
        }
        super.onDestroy();
    }
}
