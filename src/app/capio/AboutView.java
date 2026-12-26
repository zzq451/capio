package app.capio;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 关于页内容（嵌在主界面里的一层，不是独立 Activity） */
public class AboutView extends LinearLayout {

    public interface CloseListener {
        void onClose();
    }

    private final Activity act;
    private final CloseListener listener;
    private Runnable supportOpener;
    private Runnable onboardOpener;
    private Runnable updateOpener;
    private Runnable feedbackOpener;
    private LinearLayout root;
    private String version = "?";

    public void setFeedbackOpener(Runnable r) {
        this.feedbackOpener = r;
    }

    public void setUpdateOpener(Runnable r) {
        this.updateOpener = r;
    }

    public void setOnboardOpener(Runnable r) {
        this.onboardOpener = r;
    }

    public void setSupportOpener(Runnable r) {
        this.supportOpener = r;
    }

    public AboutView(Activity a, CloseListener l) {
        super(a);
        this.act = a;
        this.listener = l;
        build();
    }

    private void build() {
        setOrientation(VERTICAL);
        setBackgroundColor(act.getColor(R.color.bg));
        try {
            version = act.getPackageManager().getPackageInfo(act.getPackageName(), 0).versionName;
        } catch (Throwable ignore) {
        }

        // 顶栏
        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(10), dp(16), dp(10));
        TextView back = new TextView(act);
        back.setText("‹");
        back.setTextSize(28);
        back.setTextColor(act.getColor(R.color.text));
        back.setGravity(Gravity.CENTER);
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        back.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (listener != null) listener.onClose();
            }
        });
        bar.addView(back);
        TextView title = new TextView(act);
        title.setText("关于");
        title.setTextSize(22);
        title.setTextColor(act.getColor(R.color.text));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(title);
        addView(bar);

        ScrollView sc = new ScrollView(act);
        root = new LinearLayout(act);
        root.setOrientation(VERTICAL);
        root.setPadding(dp(16), 0, dp(16), dp(28));
        sc.addView(root);

        ImageView logo = new ImageView(act);
        logo.setImageResource(R.drawable.ic_launcher_foreground);
        LinearLayout.LayoutParams lpLogo = new LinearLayout.LayoutParams(dp(80), dp(80));
        lpLogo.gravity = Gravity.CENTER_HORIZONTAL;
        lpLogo.topMargin = dp(12);
        root.addView(logo, lpLogo);

        center("Capio", 28, act.getColor(R.color.text), true, dp(12));
        center("v" + version + " · " + act.getPackageName(), 13,
                act.getColor(R.color.text_dim), false, dp(4));
        center("一个不糊弄人的安卓录屏", 14, act.getColor(R.color.text_dim), false, dp(16));

        card("应用简介",
                "Capio 把「实际录到了什么」摊开给你看：真实帧率、真实码率、编码器能吃多大、"
                        + "为什么画质会降。\n\n大多数录屏只给你三档码率和一个说不清的质量滑块，"
                        + "这里所有参数都是明码标价，做不到的事会直接告诉你。");

        card("功能特性",
                "编码器预检 — 开录前查 VideoCapabilities，把上限写出来；吃不下就等比收口并标注\n\n"
                        + "真帧率显示 — 录制中显示「屏 120Hz · 录入 118fps」，录完自报帧数\n\n"
                        + "码率自由 — 2 Mbps 到 400 Mbps，VBR / CQ（画质优先）/ CBR 三种模式\n\n"
                        + "音频全控 — 麦克风 / 系统内录 / 混音，64–320 kbps，44.1/48 kHz，单声道/立体声\n\n"
                        + "自动调参 — 画质 / 平衡 / 帧率三档，按实测像素吞吐自己算\n\n"
                        + "自动分段 — 达到大小上限，用同一份录屏授权续录下一段\n\n"
                        + "悬浮球 — 录制时浮在屏幕上，拖动移动，单击停止\n\n"
                        + "触点显示 — 系统 show_touches（root / Shizuku）或无障碍圆点（免 root）");

        chips("技术栈", new String[]{"MediaProjection", "MediaCodec", "MediaMuxer",
                "AudioPlaybackCapture", "Shizuku 13.1.5", "Java 8", "aapt2 + d8", "零第三方依赖"});

        card("关于那些数字",
                "编码器支持的最大尺寸与帧率、屏幕刷新率、实测像素吞吐，全部由 App 在运行时"
                        + "从系统读出并显示在主界面上——这里不写死任何数字。换一台设备，读到的就是"
                        + "那台设备的真实能力；读不到或有冲突，App 会直接告诉你，而不是偷偷降质。");

        card("免责声明",
                "本应用仅用于录制你有权录制的内容。请遵守所在地法律法规与他人隐私，"
                        + "不要用于未经许可的录制与传播。因使用本应用产生的一切后果由使用者自行承担。");

        row("意见反馈", "", new OnClickListener() {
            @Override public void onClick(View v) {
                if (feedbackOpener != null) feedbackOpener.run();
            }
        });
        row("检查更新", "", new OnClickListener() {
            @Override public void onClick(View v) {
                if (updateOpener != null) updateOpener.run();
            }
        });
        row("重新查看引导", "", new OnClickListener() {
            @Override public void onClick(View v) {
                if (onboardOpener != null) onboardOpener.run();
            }
        });
        row("支持开发", "", new OnClickListener() {
            @Override public void onClick(View v) {
                if (supportOpener != null) supportOpener.run();
            }
        });
        row("开源协议", "MIT", new OnClickListener() {
            @Override public void onClick(View v) { showLicense(); }
        });
        row("更新日志", "", new OnClickListener() {
            @Override public void onClick(View v) { showChangelog(); }
        });
        row("项目主页", "查看", new OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    act.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse("https://github.com/zzq451/capio")));
                } catch (Throwable ignore) {
                }
            }
        });
        row("恢复默认参数", "", new OnClickListener() {
            @Override public void onClick(View v) { resetSettings(); }
        });

        center("Capio v" + version + " · 手写 Java · 无 Gradle 无 AndroidX",
                12, act.getColor(R.color.text_ter), false, dp(22));

        addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void center(String text, int sp, int color, boolean bold, int top) {
        TextView t = new TextView(act);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = top;
        root.addView(t, lp);
    }

    private void card(String title, String body) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(VERTICAL);
        c.setBackgroundResource(R.drawable.bg_card);
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);

        TextView t = new TextView(act);
        t.setText(title);
        t.setTextSize(13);
        t.setTextColor(act.getColor(R.color.text_dim));
        t.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(t);

        TextView b = new TextView(act);
        b.setText(body);
        b.setTextSize(14);
        b.setTextColor(act.getColor(R.color.text_dim));
        b.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.topMargin = dp(8);
        c.addView(b, lp2);
        root.addView(c, lp);
    }

    private void chips(String title, String[] items) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(VERTICAL);
        c.setBackgroundResource(R.drawable.bg_card);
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);

        TextView t = new TextView(act);
        t.setText(title);
        t.setTextSize(13);
        t.setTextColor(act.getColor(R.color.text_dim));
        t.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(t);

        LinearLayout wrap = new LinearLayout(act);
        wrap.setOrientation(VERTICAL);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.topMargin = dp(10);
        c.addView(wrap, lp2);

        LinearLayout line = null;
        for (int i = 0; i < items.length; i++) {
            if (i % 2 == 0) {
                line = new LinearLayout(act);
                line.setOrientation(HORIZONTAL);
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                l.topMargin = i == 0 ? 0 : dp(8);
                wrap.addView(line, l);
            }
            TextView chip = new TextView(act);
            chip.setText(items[i]);
            chip.setTextSize(13);
            chip.setTextColor(act.getColor(R.color.text));
            chip.setPadding(dp(12), dp(8), dp(12), dp(8));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(act.getColor(R.color.card2));
            bg.setCornerRadius(dp(8));
            chip.setBackground(bg);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            cl.rightMargin = (i % 2 == 0) ? dp(8) : 0;
            line.addView(chip, cl);
        }
        root.addView(c, lp);
    }

    private void row(String label, String value, OnClickListener click) {
        LinearLayout r = new LinearLayout(act);
        r.setOrientation(HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(56));
        r.setPadding(dp(16), 0, dp(16), 0);
        r.setBackgroundResource(R.drawable.bg_card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);

        TextView l = new TextView(act);
        l.setText(label);
        l.setTextSize(17);
        l.setTextColor(act.getColor(R.color.text));
        r.addView(l, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView v = new TextView(act);
        v.setText(value);
        v.setTextSize(15);
        v.setTextColor(act.getColor(R.color.text_dim));
        r.addView(v);

        if (click != null) {
            r.setClickable(true);
            r.setOnClickListener(click);
            TextView chev = new TextView(act);
            chev.setText("›");
            chev.setTextSize(18);
            chev.setPadding(dp(8), 0, 0, 0);
            chev.setTextColor(act.getColor(R.color.text_ter));
            r.addView(chev);
        }
        root.addView(r, lp);
    }

    private int dp(int v) {
        return Math.round(act.getResources().getDisplayMetrics().density * v);
    }

    private void showLicense() {
        new android.app.AlertDialog.Builder(act)
                .setTitle("MIT License")
                .setMessage("Copyright (c) 2026 Capio contributors\n\n"
                        + "Permission is hereby granted, free of charge, to any person obtaining a copy "
                        + "of this software and associated documentation files, to deal in the Software "
                        + "without restriction, including without limitation the rights to use, copy, "
                        + "modify, merge, publish, distribute, sublicense, and/or sell copies.\n\n"
                        + "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND.")
                .setPositiveButton("知道了", null)
                .show();
    }

    private void showChangelog() {
        new android.app.AlertDialog.Builder(act)
                .setTitle("更新日志")
                .setMessage("v9.95.11 Android 16 实时动态（状态栏胶囊「录制中」）；引导页权限卡 + 开录提示可一键开启实时动态；意见反馈自动附带诊断与 ROM 版本；诊断加 liveUpdate；清理旧命名统一 Capio\n"
                        + "v9.95.1 意见反馈弹窗修复（类型选项不再被说明遮住）；含 2K 档、按屏幕刷新率动态帧率、分辨率/帧率双收口开关、高码率抬 Level、反馈邮箱\n"
                        + "v9.95 引导页新增「后台弹出界面」权限项（部分机型）；自定码率上限收口到 120 Mbps，避免 200M 花屏\n"
                        + "v9.94 文案：强制 120Hz 改为「强制到达设置帧率」；提示同步更新\n"
                        + "v9.93 新增各厂商「岛」适配层（默认空实现，不影响现有录制与通知）\n"
                        + "v9.92 强制120Hz：动态探测系统里所有含 refresh 的键（存在才写、停止恢复），覆盖 vivo 等厂商\n"
                        + "v9.91 强制120Hz：自动识别厂商刷新率键（huawei_screen_refresh 等），存在才写，停止恢复原值\n"
                        + "v9.90 强制120Hz 探测日志：列出系统里带 refresh/fps 的键\n"
                        + "v9.89 修复开强制120Hz在无 root 时没走 Shizuku/root 回退；触摸点授权后也走同一通道\n"
                        + "v9.88 录制结束后发一条静默通知（只在通知栏显示，不响不弹），为灵动岛类展示预留\\n"
                        + "v9.87 横竖屏切换自动适配选区界面，1920×1080 横屏居中不再被缩成 1026\n"
                        + "v9.86 选区新增「居中」按钮；数值框只填宽高时自动等比居中\n"
                        + "v9.85 选区新增「数值…」输入（左,上,宽,高）；修复录制中控制中心无法停止\n"
                        + "v9.84 选区窗口强制贴边，遮罩真正盖住状态栏与刘海\n"
                        + "v9.83 贴边矩形自动内缩 36dp，四角手柄不再落在屏幕边缘；区域瓷砖先选区再授权\n"
                        + "v9.82 控制中心状态以录制服务为准并自动纠正残留，瓷砖不再卡「录制中」\n"
                        + "v9.81 选区支持双指捏合缩小 / 张开放大\n"
                        + "v9.80 修复自定义选区拖不动（拖动未重绘）；留 10% 边距；顶部加预设按钮；新增「Capio 区域设置」瓷砖\n"
                        + "v9.79 区域录制支持自定义选区（拖四角/拖动整体）；新增控制中心「Capio 区域」快捷开关\\n"
                        + "v9.78 重写区域录制 GL 管线：收到第一帧真实画面前不再往编码器送黑帧（修复成片首帧恒黑、首帧亮度自检恒 0 的根因）；OES 裁剪先画进中间 FBO 再贴给编码器，每步检查返回值并用 glReadPixels 探针确认采样；2.5 秒没有 swap 成功直接判失败；成片全黑自动丢弃并报错\n"
                        + "v9.77 区域录制全黑真正修好：片元着色器改用 samplerExternalOES 采样 OES 外部纹理（原来写成 sampler2D，驱动不报错但采样恒为黑）；纹理变换矩阵改为每帧刷新；心跳改 500ms 并给出「真新帧」计数；getTimestamp 长期为 0 时直接判定上游无帧并明确报错，不再产出黑片\n"
                        + "v9.76 区域录制真正修好：着色器补上纹理变换矩阵（黑屏根因），帧时间戳改按墙钟量化（录几秒变 24 秒的根因），渲染层日志不再丢失；录完自动核对成片时长与首帧亮度\n"
                        + "v9.75 区域录制修复黑屏与时长异常（时间戳基准、纹理变换矩阵）\\n"
                        + "v9.74 区域录制重写渲染层：全部 EGL 操作搬进渲染线程，"
                        + "补 RECORDABLE 配置与整屏缓冲区尺寸，逐步日志可定位卡在哪一层\n"
                        + "v9.73 尝试修复区域录制（EGL 跨线程 makeCurrent）\n"
                        + "v9.72 新增区域录制（上半/下半/左半/右半）\n"
                        + "v9.68 关于页新增「检查更新」：有新版直接下载，无需跳转商店\n"
                        + "v9.67 关于页新增项目主页入口\n"
                        + "v9.65 更新日志补全；色彩链路通过 BT.601 标记修正\n"
                        + "v9.64 修复画面发灰/发黑：色彩标记改为 BT.601 与实际编码一致\n"
                        + "v9.62 显式设置 Profile / Level 5.1，码率能到设定值\n"
                        + "v9.60 分辨率下方给出超限建议\n"
                        + "v9.57 新增码率模式（VBR / CBR / CQ）\n"
                        + "v9.54 裁剪器抽帧走本地缓存，拖动更跟手\n"
                        + "v9.51 裁剪器新增画面预览\n"
                        + "v9.45 新增四屏启动引导（介绍/条款/能力/权限）\n"
                        + "v9.39 新增视频裁剪器（流复制，秒保存）\n"
                        + "v9.32 控制中心瓷砖改为读落盘状态\n"
                        + "v9.25 新增视频库\n"
                        + "v9.27 音频轨超时后自动改为只录视频；新增引擎运行日志\n"
                        + "v9.26 修公告/视频库打不开（覆盖层没设可见）\n"
                        + "v9.25 新增视频库：列出录制好的片子，可点开播放\n"
                        + "v9.24 写盘线程加开关，可自行对比\n"
                        + "v9.22 回退写盘线程改造，修复「没有录到有效数据」\n"
                        + "v9.21 修录制按钮卡死、公告打不开、开始录制无提示\n"
                        + "v9.2 写盘搬到独立线程（编码不再被磁盘拖住）+ 缓冲池\n"
                        + "v9.1 按手机调度：线程优先级、出队 4ms、限制喂帧\n"
                        + "v9.0 4K 可选、画面比例小字、透明波纹\n"
                        + "v8.6 支持开发页直跳、无动效；分辨率不再放大；显示画面比例\n"
                        + "v8.5 支持开发页改为上下展开\n"
                        + "v8.4 新增「支持开发」（赞赏码，可保存到相册）\n"
                        + "v8.3 修复关于页无法返回的问题\n"
                        + "v8.1 关于页改为界面内覆盖层（无窗口切换）\n"
                        + "v8.0 修返回闪帧\n"
                        + "v7.8 圆形揭示转场\n"
                        + "v7.0 右上角设置入口\n"
                        + "v6.9 上一条统计持久化\n"
                        + "v6.8 实际帧率说明、音频单位修正\n"
                        + "v6.7 无障碍拆成授权行 + 开关\n"
                        + "v6.5 悬浮球\n"
                        + "v6.3 无障碍触点（免 root）\n"
                        + "v6.0 WRITE_SETTINGS 免 root 通道\n"
                        + "v5.6 触摸点、自动分段\n"
                        + "v5.4 参数自动记忆\n"
                        + "v5.3 选择器锚定放大\n"
                        + "v5.0 更名 Capio\n"
                        + "v3.3 三档自动调参\n"
                        + "v3.0 编码器预检")
                .setPositiveButton("关闭", null)
                .show();
    }

    private void resetSettings() {
        new android.app.AlertDialog.Builder(act)
                .setTitle("恢复默认参数？")
                .setMessage("所有选项恢复初始值，不影响已录的文件。")
                .setPositiveButton("恢复", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        try {
                            act.getSharedPreferences("capio_settings", android.content.Context.MODE_PRIVATE)
                                    .edit().clear().apply();
                        } catch (Throwable ignore) {
                        }
                        android.widget.Toast.makeText(act, "已恢复默认，回主界面生效",
                                android.widget.Toast.LENGTH_SHORT).show();
                        if (listener != null) listener.onClose();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
