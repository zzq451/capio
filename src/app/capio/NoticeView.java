package app.capio;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 更新公告 */
public class NoticeView extends LinearLayout {

    public interface CloseListener {
        void onClose();
    }

    private final Activity act;
    private final CloseListener listener;

    public NoticeView(Activity a, CloseListener l) {
        super(a);
        this.act = a;
        this.listener = l;
        build();
    }

    private void build() {
        setOrientation(VERTICAL);
        setBackgroundColor(act.getColor(R.color.bg));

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
        title.setText("更新公告");
        title.setTextSize(22);
        title.setTextColor(act.getColor(R.color.text));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(title);
        addView(bar);

        ScrollView sc = new ScrollView(act);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(VERTICAL);
        root.setPadding(dp(16), dp(4), dp(16), dp(28));
        sc.addView(root);

        root.addView(buildCard("v9.27", "录制失败的真正原因", new String[]{
                "选了系统内部音频但手机没在放声音时，音频轨永远不就绪，导致 muxer 一直不启动",
                "现在音频最多等 1.2 秒，等不到就只录视频，不会再整段失败",
                "新增视频库、写盘线程开关、公告与关于的打不开修复",
                "失败时会把引擎运行日志写进 diag，便于定位"
        }), cardLp());

        root.addView(buildCard("v9.22", "撤销 9.2 的写盘改造", new String[]{
                "9.2 把写盘搬到独立线程后，真机上 muxer 启动条件卡住，会出现「没有录到有效数据」",
                "本版把写盘路径退回 9.1 的直写方式，录制恢复正常",
                "保留 9.1 的线程优先级与出队超时优化，这两项无副作用",
                "文件保存提示、状态卡死自愈、公告按需重建都保留"
        }), cardLp());

        root.addView(buildCard("v9.21", "修三个卡住人的问题", new String[]{
                "录制按钮卡在「正在启动」后再也点不动 → 现在 6 秒自动复位，并提示原因",
                "点开始录制没有任何反馈 → 现在会提示「请在系统弹窗里点允许」",
                "公告和关于偶尔打不开 → 覆盖层改为按需重建，不再静默失败"
        }), cardLp());

        root.addView(buildCard("v9.2", "写盘不再拖累编码", new String[]{
                "写文件从编码线程搬到了独立线程：编码线程只入队，永远不等磁盘",
                "队列满时丢最旧的视频帧，音频一个都不丢，片长保持不变",
                "实测编码线程被写盘阻塞的时间：645 毫秒 → 0.19 毫秒",
                "自动分段换段时先排空再停，片尾不再被截断"
        }), cardLp());

        root.addView(buildCard("v9.1", "按手机的方式调度", new String[]{
                "视频线程提到显示优先级，音频线程提到音频优先级，不再被后台任务饿死",
                "编码器出队超时 10ms → 4ms（120Hz 一帧只有 8.3ms，原来慢了半拍）",
                "限制喂帧速率，编码队列不再无限堆积",
                "修掉：4K 点了没反应、选择器橙黄高亮、画面比例挪到小字"
        }), cardLp());

        TextView note = new TextView(act);
        note.setText("音画同步没有任何变化：两条轨道各自按自己的 PTS 写入，"
                + "丢视频帧不会移动音频的时间轴。");
        note.setTextSize(13);
        note.setTextColor(act.getColor(R.color.text_dim));
        note.setLineSpacing(dp(3), 1f);
        note.setPadding(0, dp(16), 0, 0);
        root.addView(note);

        TextView ok = new TextView(act);
        ok.setText("知道了");
        ok.setTextSize(17);
        ok.setTextColor(0xFF000000);
        ok.setGravity(Gravity.CENTER);
        ok.setPadding(0, dp(14), 0, dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(act.getColor(R.color.text));
        bg.setCornerRadius(dp(12));
        ok.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(18);
        ok.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (listener != null) listener.onClose();
            }
        });
        root.addView(ok, lp);

        addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        return lp;
    }

    private LinearLayout buildCard(String ver, String headline, String[] items) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(VERTICAL);
        c.setBackgroundResource(R.drawable.bg_card);
        c.setPadding(dp(16), dp(14), dp(16), dp(16));

        LinearLayout head = new LinearLayout(act);
        head.setOrientation(HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView tag = new TextView(act);
        tag.setText(ver);
        tag.setTextSize(12);
        tag.setTextColor(act.getColor(R.color.bg));
        tag.setTypeface(Typeface.DEFAULT_BOLD);
        tag.setPadding(dp(8), dp(3), dp(8), dp(3));
        GradientDrawable tg = new GradientDrawable();
        tg.setColor(act.getColor(R.color.text));
        tg.setCornerRadius(dp(6));
        tag.setBackground(tg);
        head.addView(tag);
        TextView h = new TextView(act);
        h.setText("  " + headline);
        h.setTextSize(17);
        h.setTextColor(act.getColor(R.color.text));
        h.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(h);
        c.addView(head);

        for (String it : items) {
            TextView b = new TextView(act);
            b.setText("· " + it);
            b.setTextSize(14);
            b.setTextColor(act.getColor(R.color.text_dim));
            b.setLineSpacing(dp(3), 1f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(8);
            c.addView(b, lp);
        }
        return c;
    }

    private int dp(int v) {
        return Math.round(act.getResources().getDisplayMetrics().density * v);
    }
}
