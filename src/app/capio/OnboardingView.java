package app.capio;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 三屏引导：介绍 / 能力 / 权限 */
public class OnboardingView extends LinearLayout {

    public interface DoneListener { void onDone(); }

    private final Activity act;
    private final DoneListener done;
    private LinearLayout pages;
    private LinearLayout dots;
    private TextView btnNext;
    private int index;

    public OnboardingView(Activity a, DoneListener d) {
        super(a);
        this.act = a;
        this.done = d;
        build();
    }

    private void build() {
        setOrientation(VERTICAL);
        setBackgroundColor(act.getColor(R.color.bg));

        TextView skip = new TextView(act);
        skip.setText("跳过");
        skip.setTextSize(15);
        skip.setTextColor(act.getColor(R.color.text_dim));
        skip.setGravity(Gravity.END);
        skip.setPadding(dp(20), dp(18), dp(20), 0);
        skip.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        addView(skip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        pages = new LinearLayout(act);
        pages.setOrientation(VERTICAL);
        pages.setPadding(dp(24), 0, dp(24), dp(16));
        pages.addView(page1());
        android.widget.ScrollView scroller = new android.widget.ScrollView(act);
        scroller.addView(pages);
        addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dots = new LinearLayout(act);
        dots.setGravity(Gravity.CENTER);
        for (int i = 0; i < 4; i++) {
            View dot = new View(act);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(0xFFFFFFFF);
            dot.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(7), dp(7));
            lp.rightMargin = dp(7);
            dot.setAlpha(i == 0 ? 1f : 0.25f);
            dots.addView(dot, lp);
        }
        addView(dots);

        btnNext = new TextView(act);
        btnNext.setText("下一步");
        btnNext.setTextSize(17);
        btnNext.setTextColor(0xFF000000);
        btnNext.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(act.getColor(R.color.text));
        bg.setCornerRadius(dp(14));
        btnNext.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        lp.setMargins(dp(24), dp(20), dp(24), dp(28));
        btnNext.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { next(); }
        });
        addView(btnNext, lp);
    }

    private void next() {
        if (index >= 3) { finish(); return; }
        index++;
        pages.removeAllViews();
        if (index == 1) pages.addView(pageTerms());
        else if (index == 2) pages.addView(page2());
        else pages.addView(page3());
        for (int i = 0; i < dots.getChildCount(); i++) {
            dots.getChildAt(i).setAlpha(i == index ? 1f : 0.25f);
        }
        btnNext.setText(index == 3 ? "开始使用" : "下一步");
        animateIn(pages);
    }

    private void animateIn(View v) {
        v.setAlpha(0f);
        v.setTranslationY(dp(24));
        v.animate().alpha(1f).translationY(0).setDuration(280)
                .setInterpolator(new DecelerateInterpolator(1.5f)).start();
    }

    private void finish() {
        if (done != null) done.onDone();
    }

    private TextView h1(String t) {
        TextView v = new TextView(act);
        v.setText(t);
        v.setTextSize(26);
        v.setTextColor(act.getColor(R.color.text));
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setLineSpacing(dp(4), 1f);
        return v;
    }

    private TextView h2(String t) {
        TextView v = new TextView(act);
        v.setText(t);
        v.setTextSize(14);
        v.setTextColor(act.getColor(R.color.text_dim));
        v.setLineSpacing(dp(5), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        v.setLayoutParams(lp);
        return v;
    }

    private View page1() {
        LinearLayout p = new LinearLayout(act);
        p.setOrientation(VERTICAL);
        p.setGravity(Gravity.CENTER_VERTICAL);
        p.setGravity(Gravity.CENTER_HORIZONTAL);
        android.widget.ImageView logo = new android.widget.ImageView(act);
        logo.setImageResource(R.drawable.ic_launcher_foreground);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(96), dp(96));
        llp.topMargin = dp(40);
        p.addView(logo, llp);
        TextView name = new TextView(act);
        name.setText("Capio"); name.setTextSize(34); name.setTextColor(act.getColor(R.color.text));
        name.setTypeface(Typeface.DEFAULT_BOLD); name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(16), 0, 0);
        p.addView(name);
        TextView ver = new TextView(act);
        ver.setText("v" + version() + " · 安卓录屏"); ver.setTextSize(13);
        ver.setTextColor(act.getColor(R.color.text_dim)); ver.setGravity(Gravity.CENTER);
        p.addView(ver);
        TextView slogan = new TextView(act);
        slogan.setText("真帧率 · 真码率 · 把上限如实告诉你");
        slogan.setTextSize(16); slogan.setTextColor(act.getColor(R.color.text));
        slogan.setGravity(Gravity.CENTER); slogan.setPadding(0, dp(26), 0, 0);
        p.addView(slogan);
        TextView chips = new TextView(act);
        chips.setText("H.264 / H.265   ·   120fps   ·   自动调参   ·   完全免费");
        chips.setTextSize(13); chips.setTextColor(act.getColor(R.color.text_dim));
        chips.setGravity(Gravity.CENTER); chips.setPadding(0, dp(14), 0, 0);
        p.addView(chips);
        return p;
    }

    private String version() {
        try {
            return act.getPackageManager().getPackageInfo(act.getPackageName(), 0).versionName;
        } catch (Throwable t) { return "?"; }
    }

    private View pageTerms() {
        LinearLayout p = new LinearLayout(act);
        p.setOrientation(VERTICAL);
        p.addView(h1("使用前请阅读"));
        p.addView(h2("Capio 是开源工具，以下是使用条款与免责说明。"));
        String[][] blocks = {
                {"用户协议", "Capio 是一个开源的安卓屏幕录制工具，可以录下你自己的屏幕内容。\n\n"
                        + "录制他人作品、他人画面、涉密内容前，请先取得对方允许。"
                        + "本应用不提供任何绕过平台限制或版权保护的能力。"},
                {"免责声明", "① 你录下的画面，版权仍然属于原作者，不因为录下来就归你。\n\n"
                        + "② 能不能发布、能不能商用，取决于原作者和平台规则，需要你自己确认。\n\n"
                        + "③ 因录制、使用、传播所产生的后果，由使用者本人承担，开发者不承担连带责任。\n\n"
                        + "④ 本软件按现状提供。遇到录制失败、文件损坏这类问题请反馈，我们会修复；"
                        + "但不同机型的硬件能力差异很大，无法承诺所有功能在所有设备上都可用。"
                        + "重要内容建议自行备份。"},
                {"开源协议", "本项目基于 MIT 协议开源：可以自由使用、修改、再发布，"
                        + "但需保留原作者的版权声明，且作者不为使用后果负责。"}
        };
        for (String[] b : blocks) {
            LinearLayout card = new LinearLayout(act);
            card.setOrientation(VERTICAL);
            card.setBackgroundResource(R.drawable.bg_card);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            TextView tt = new TextView(act);
            tt.setText(b[0]); tt.setTextSize(15); tt.setTextColor(act.getColor(R.color.text));
            tt.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(tt);
            TextView dd = new TextView(act);
            dd.setText(b[1]); dd.setTextSize(12); dd.setTextColor(act.getColor(R.color.text_dim));
            dd.setLineSpacing(dp(3), 1f); dd.setPadding(0, dp(6), 0, 0);
            card.addView(dd);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(10);
            p.addView(card, lp);
        }
        return p;
    }

    private View page2() {
        LinearLayout p = new LinearLayout(act);
        p.setOrientation(VERTICAL);
        p.setGravity(Gravity.CENTER_VERTICAL);
        p.addView(h1("能做什么"));
        String[] items = {
                "分辨率 / 帧率 / 码率 全部可控",
                "H.264 与 H.265 硬件编码",
                "麦克风 / 系统内录 / 混音",
                "自动调参：画质、平衡、帧率",
                "自动分段，达上限无缝续录",
                "悬浮球一点即停",
                "触摸点与无障碍圆点",
                "视频库 + 秒保存的视频裁剪"
        };
        for (int i = 0; i < items.length; i++) {
            TextView t = new TextView(act);
            t.setText("·  " + items[i]);
            t.setTextSize(15);
            t.setTextColor(act.getColor(R.color.text_dim));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(10);
            p.addView(t, lp);
            t.setAlpha(0f);
            t.animate().alpha(1f).setStartDelay(60L * i).setDuration(220).start();
        }
        return p;
    }

    private View page3() {
        LinearLayout p = new LinearLayout(act);
        p.setOrientation(VERTICAL);
        p.addView(h1("权限准备"));
        p.addView(h2("下面几项都可以跳过；只有「后台运行」必须开启，否则息屏后录制会被系统冻结。"));

        addPerm(p, "后台运行（必要）", "把 Capio 加入「忽略电池优化」白名单，否则息屏或切后台后录制可能被暂停",
                new OnClickListener() {
                    @Override public void onClick(View v) {
                        try {
                            android.content.Intent i = new android.content.Intent(
                                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    android.net.Uri.parse("package:" + act.getPackageName()));
                            act.startActivity(i);
                        } catch (Throwable t) {
                            toast("打不开电池优化设置：" + t.getClass().getSimpleName());
                        }
                    }
                }, batteryOk());

        addPerm(p, "麦克风", "只在选择「麦克风」或「混音」时需要", new OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    act.requestPermissions(new String[]{
                            android.Manifest.permission.RECORD_AUDIO}, 0x91);
                } catch (Throwable t) { toast("申请麦克风失败：" + t.getMessage()); }
            }
        }, micOk());

        addPerm(p, "后台弹出界面（部分机型）", "部分机型需要：控制中心瓷砖和快捷方式才能在后台弹出选区/授权（系统不提供检测，请手动确认）", new OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    act.startActivity(new android.content.Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:" + act.getPackageName())));
                } catch (Throwable t) { toast("打不开应用详情：" + t.getMessage()); }
            }
        }, false);

        addPerm(p, "通知", "录制计时与停止按钮常驻通知栏", new OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    act.startActivity(new android.content.Intent(
                            android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, act.getPackageName()));
                } catch (Throwable t) { toast("打不开通知设置：" + t.getMessage()); }
            }
        }, notifyOk());

        if (android.os.Build.VERSION.SDK_INT >= 36) {
            addPerm(p, "实时动态（Android 16+）",
                    "允许后，录制时状态栏胶囊/岛会显示「录制中」；需要系统支持实时动态",
                    new OnClickListener() {
                        @Override public void onClick(View v) {
                            if (!LiveUpdates.openSettings(act)) toast("打不开实时动态设置");
                        }
                    }, LiveUpdates.canPost(act));
        }

        addPerm(p, "显示在其他应用的上层", "悬浮球需要；不开启不影响录制", new OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    act.startActivity(new android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:" + act.getPackageName())));
                } catch (Throwable t) { toast("打不开悬浮窗设置：" + t.getMessage()); }
            }
        }, android.provider.Settings.canDrawOverlays(act));

        addPerm(p, "修改系统设置", "触摸点、强制 120Hz 需要（部分机型无效）", new OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    act.startActivity(new android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                            android.net.Uri.parse("package:" + act.getPackageName())));
                } catch (Throwable t) { toast("打不开系统设置：" + t.getMessage()); }
            }
        }, android.provider.Settings.System.canWrite(act));
        return p;
    }

    private void addPerm(LinearLayout parent, String title, String desc,
                         OnClickListener open, boolean granted) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView tt = new TextView(act);
        tt.setText(title);
        tt.setTextSize(15);
        tt.setTextColor(act.getColor(R.color.text));
        tt.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(tt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView go = new TextView(act);
        go.setText(granted ? "已开启 ✓" : "去设置 ›");
        go.setTextSize(13);
        go.setTextColor(act.getColor(granted ? R.color.text_dim : R.color.text));
        go.setPadding(dp(10), dp(5), dp(10), dp(5));
        GradientDrawable g = new GradientDrawable();
        g.setColor(act.getColor(R.color.card2));
        g.setCornerRadius(dp(8));
        go.setBackground(g);
        if (!granted) go.setOnClickListener(open);
        head.addView(go);
        card.addView(head);

        TextView dd = new TextView(act);
        dd.setText(desc);
        dd.setTextSize(12);
        dd.setTextColor(act.getColor(R.color.text_dim));
        dd.setLineSpacing(dp(2), 1f);
        dd.setPadding(0, dp(6), 0, 0);
        card.addView(dd);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        parent.addView(card, lp);
    }

    /** 从系统设置返回后刷新授权状态 */
    public void refreshPerms() {
        if (index != 3) return;
        pages.removeAllViews();
        pages.addView(page3());
    }

    private void toast(String m) {
        android.widget.Toast.makeText(act, m, android.widget.Toast.LENGTH_SHORT).show();
    }

    private boolean batteryOk() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager)
                    act.getSystemService(Activity.POWER_SERVICE);
            return pm.isIgnoringBatteryOptimizations(act.getPackageName());
        } catch (Throwable t) { return false; }
    }

    private boolean micOk() {
        try {
            return act.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) { return false; }
    }

    private boolean notifyOk() {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    act.getSystemService(Activity.NOTIFICATION_SERVICE);
            return nm.areNotificationsEnabled();
        } catch (Throwable t) { return false; }
    }

    private int dp(int v) {
        return Math.round(act.getResources().getDisplayMetrics().density * v);
    }
}
