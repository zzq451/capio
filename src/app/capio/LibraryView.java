package app.capio;

import android.app.Activity;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 录制好的视频列表 */
public class LibraryView extends LinearLayout {

    public interface CloseListener {
        void onClose();
    }

    private final Activity act;
    private final CloseListener listener;

    public LibraryView(Activity a, CloseListener l) {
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
        title.setText("视频");
        title.setTextSize(22);
        title.setTextColor(act.getColor(R.color.text));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(title);
        addView(bar);

        ScrollView sc = new ScrollView(act);
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(VERTICAL);
        list.setPadding(dp(14), 0, dp(14), dp(24));
        sc.addView(list);
        addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        int n = load(list);
        if (n == 0) {
            TextView empty = new TextView(act);
            empty.setText("还没有录制过视频。\n录好的片子会出现在这里。");
            empty.setTextSize(15);
            empty.setTextColor(act.getColor(R.color.text_dim));
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(80), 0, 0);
            empty.setLineSpacing(dp(4), 1f);
            list.addView(empty);
        }
    }

    private int load(LinearLayout list) {
        int count = 0;
        Cursor c = null;
        try {
            Uri coll = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            String[] proj = {
                    MediaStore.Video.Media._ID,
                    MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.DURATION,
                    MediaStore.Video.Media.SIZE,
                    MediaStore.Video.Media.WIDTH,
                    MediaStore.Video.Media.HEIGHT
            };
            c = act.getContentResolver().query(coll, proj,
                    MediaStore.Video.Media.DISPLAY_NAME + " LIKE ?",
                    new String[]{"Capio_%"}, MediaStore.Video.Media.DATE_ADDED + " DESC");
            if (c == null) return 0;
            while (c.moveToNext() && count < 200) {
                long id = c.getLong(0);
                String name = c.getString(1);
                long dur = c.getLong(2);
                long size = c.getLong(3);
                int w = c.getInt(4);
                int h = c.getInt(5);
                addRow(list, id, name, dur, size, w, h);
                count++;
            }
        } catch (Throwable t) {
            android.util.Log.w("Capio", "library query", t);
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignore) { }
        }
        return count;
    }

    private void addRow(LinearLayout list, long id, String name, long durMs,
                        long size, int w, int h) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(HORIZONTAL);
        row.setBackgroundResource(R.drawable.bg_card);
        row.setPadding(dp(10), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);

        ImageView thumb = new ImageView(act);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable ph = new GradientDrawable();
        ph.setColor(act.getColor(R.color.card2));
        ph.setCornerRadius(dp(8));
        thumb.setBackground(ph);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(104), dp(64));
        row.addView(thumb, tlp);
        try {
            Bitmap bm = act.getContentResolver().loadThumbnail(
                    ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id),
                    new Size(320, 200), null);
            if (bm != null) thumb.setImageBitmap(bm);
        } catch (Throwable ignore) {
        }

        LinearLayout info = new LinearLayout(act);
        info.setOrientation(VERTICAL);
        info.setPadding(dp(12), 0, 0, 0);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        ilp.gravity = Gravity.CENTER_VERTICAL;
        row.addView(info, ilp);

        TextView trim = new TextView(act);
        trim.setText("裁剪");
        trim.setTextSize(13);
        trim.setTextColor(act.getColor(R.color.text));
        trim.setGravity(Gravity.CENTER);
        trim.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable tg = new GradientDrawable();
        tg.setColor(act.getColor(R.color.card2));
        tg.setCornerRadius(dp(8));
        trim.setBackground(tg);
        row.addView(trim);

        TextView nm = new TextView(act);
        nm.setText(name);
        nm.setTextSize(15);
        nm.setTextColor(act.getColor(R.color.text));
        nm.setMaxLines(1);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        info.addView(nm);

        TextView meta = new TextView(act);
        meta.setText(metaText(durMs, size, w, h));
        meta.setTextSize(12);
        meta.setTextColor(act.getColor(R.color.text_dim));
        meta.setPadding(0, dp(4), 0, 0);
        info.addView(meta);

        final Uri uri = ContentUris.withAppendedId(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
        trim.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                android.content.Intent ti = new android.content.Intent(act, TrimActivity.class);
                ti.setData(ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id));
                try { act.startActivity(ti); } catch (Throwable t) {
                    android.widget.Toast.makeText(act, "打不开裁剪器",
                            android.widget.Toast.LENGTH_SHORT).show();
                }
            }
        });
        row.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(uri, "video/mp4");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    act.startActivity(i);
                } catch (Throwable t) {
                    android.widget.Toast.makeText(act, "没有可用的播放器",
                            android.widget.Toast.LENGTH_SHORT).show();
                }
            }
        });
        list.addView(row, lp);
    }

    private String metaText(long durMs, long size, int w, int h) {
        long s = Math.max(0, durMs / 1000);
        String dur = String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60);
        String res = (w > 0 && h > 0) ? (w + "×" + h) : "";
        String mb = String.format(java.util.Locale.US, "%.1f MB", size / 1048576.0);
        StringBuilder sb = new StringBuilder("时长 ").append(dur);
        if (res.length() > 0) sb.append("  ·  ").append(res);
        sb.append("  ·  ").append(mb);
        return sb.toString();
    }

    private int dp(int v) {
        return Math.round(act.getResources().getDisplayMetrics().density * v);
    }
}
