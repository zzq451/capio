package app.capio;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.FileDescriptor;
import java.nio.ByteBuffer;

/** 视频裁剪：流复制，不重编码，秒保存 */
public class TrimActivity extends Activity {

    private Uri src;
    private long durMs;
    private SeekBar sbStart, sbEnd;
    private TextView tvInfo, tvRange;
    private android.widget.Button btnSave;
    private android.widget.ImageView thumb;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try {
            src = getIntent().getData();
            if (src == null) { finish(); return; }
        } catch (Throwable t) { finish(); return; }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.bg));
        root.setPadding(dp(16), dp(12), dp(16), dp(16));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹"); back.setTextSize(28); back.setTextColor(getColor(R.color.text));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText("视频裁剪器"); title.setTextSize(20); title.setTextColor(getColor(R.color.text));
        bar.addView(title);
        root.addView(bar);

        thumb = new android.widget.ImageView(this);
        thumb.setBackgroundColor(0xFF111111);
        thumb.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams lpP = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(230));
        lpP.topMargin = dp(12);
        root.addView(thumb, lpP);

        tvInfo = new TextView(this);
        tvInfo.setTextColor(getColor(R.color.text_dim));
        tvInfo.setTextSize(13);
        tvInfo.setPadding(0, dp(12), 0, dp(4));
        root.addView(tvInfo);

        TextView lbl1 = new TextView(this);
        lbl1.setText("起点"); lbl1.setTextColor(getColor(R.color.text)); lbl1.setTextSize(14);
        root.addView(lbl1);
        sbStart = new SeekBar(this);
        root.addView(sbStart, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView lbl2 = new TextView(this);
        lbl2.setText("终点"); lbl2.setTextColor(getColor(R.color.text)); lbl2.setTextSize(14);
        root.addView(lbl2);
        sbEnd = new SeekBar(this);
        root.addView(sbEnd, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvRange = new TextView(this);
        tvRange.setTextColor(getColor(R.color.text));
        tvRange.setTextSize(16);
        tvRange.setPadding(0, dp(14), 0, dp(14));
        root.addView(tvRange);

        btnSave = new android.widget.Button(this);
        btnSave.setText("保存为新文件");
        root.addView(btnSave, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        setContentView(root);

        readDuration();
        sbStart.setMax((int) durMs);
        sbEnd.setMax((int) durMs);
        sbEnd.setProgress((int) durMs);
        SeekBar.OnSeekBarChangeListener l = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) {
                lastTouchedStart = (s == sbStart);
                if (sbEnd.getProgress() < sbStart.getProgress()) {
                    if (s == sbStart) sbStart.setProgress(sbEnd.getProgress());
                    else sbEnd.setProgress(sbStart.getProgress());
                }
                update();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) {
                wantExact = true;
                showFrameAt(s.getProgress());
                s.postDelayed(new Runnable() {
                    @Override public void run() { wantExact = false; }
                }, 400);
            }
        };
        sbStart.setOnSeekBarChangeListener(l);
        sbEnd.setOnSeekBarChangeListener(l);
        btnSave.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doTrim(); }
        });

        update();
    }

    private boolean lastTouchedStart = true;

    private final java.util.concurrent.ExecutorService frameExec =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile long frameSeq;
    private android.media.MediaMetadataRetriever retriever;
    private String localPath;
    private boolean wantExact;

    private final java.util.concurrent.atomic.AtomicLong wantMs =
            new java.util.concurrent.atomic.AtomicLong(-1);
    private volatile boolean pulling;

    private void showFrameAt(long ms) {
        wantMs.set(ms);
        if (pulling) return;
        pulling = true;
        frameExec.execute(puller);
    }

    private final Runnable puller = new Runnable() {
        @Override public void run() {
            while (true) {
                long ms = wantMs.getAndSet(-1);
                if (ms < 0) break;
                android.graphics.Bitmap bm = null;
                try {
                    if (retriever == null) {
                        retriever = new android.media.MediaMetadataRetriever();
                        retriever.setDataSource(ensureLocal());
                    }
                    bm = retriever.getFrameAtTime(ms * 1000L,
                            android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                } catch (Throwable t) {
                    retriever = null;
                }
                final android.graphics.Bitmap b = bm;
                if (b != null) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { thumb.setImageBitmap(b); }
                    });
                }
            }
            pulling = false;
        }
    };

    /** 把源文件复制到私有缓存，避免每次抽帧都走 MediaStore 远程读 */
    private synchronized String ensureLocal() throws java.io.IOException {
        if (localPath != null && new java.io.File(localPath).length() > 0) return localPath;
        java.io.File f = new java.io.File(getCacheDir(), "trim_src.mp4");
        java.io.InputStream in = getContentResolver().openInputStream(src);
        java.io.FileOutputStream out = new java.io.FileOutputStream(f);
        byte[] buf = new byte[128 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        out.close();
        localPath = f.getAbsolutePath();
        return localPath;
    }

    private void readDuration() {
        android.media.MediaExtractor ex = new android.media.MediaExtractor();
        try {
            ex.setDataSource(getApplicationContext(), src, null);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                android.media.MediaFormat f = ex.getTrackFormat(i);
                if (f.getString(android.media.MediaFormat.KEY_MIME).startsWith("video/")) {
                    durMs = f.getLong(android.media.MediaFormat.KEY_DURATION) / 1000L;
                    break;
                }
            }
        } catch (Throwable t) {
            Toast.makeText(this, "无法读取视频：" + t.getMessage(), Toast.LENGTH_LONG).show();
        } finally {
            try { ex.release(); } catch (Throwable ignore) { }
        }
        if (durMs <= 0) durMs = 1000;
        tvInfo.setText("原片时长 " + mmss(durMs) + "  ·  拖动滑块看画面");
    }

    private void update() {
        long s = sbStart.getProgress(), e = sbEnd.getProgress();
        tvRange.setText(mmss(s) + "  →  " + mmss(e) + "   共 " + mmss(e - s));
        showFrameAt(lastTouchedStart ? s : e);
    }

    private static String mmss(long ms) {
        long s = ms / 1000;
        return String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60);
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    private void doTrim() {
        final long sUs = sbStart.getProgress() * 1000L;
        final long eUs = sbEnd.getProgress() * 1000L;
        if (eUs - sUs < 500000L) {
            Toast.makeText(this, "至少裁剪 0.5 秒", Toast.LENGTH_SHORT).show();
            return;
        }
        btnSave.setEnabled(false);
        btnSave.setText("处理中…");
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override public void run() {
                String err = null;
                try {
                    err = trim(sUs, eUs);
                } catch (Throwable t) {
                    err = t.getMessage();
                }
                final String e = err;
                h.post(new Runnable() {
                    @Override public void run() {
                        btnSave.setEnabled(true);
                        btnSave.setText("保存为新文件");
                        Toast.makeText(TrimActivity.this,
                                e == null ? "已保存" : ("失败：" + e), Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    private String trim(long sUs, long eUs) {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer muxer = null;
        android.os.ParcelFileDescriptor pfd = null;
        try {
            ex.setDataSource(getApplicationContext(), src, null);
            int vIdx = -1, aIdx = -1;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                String m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if (m.startsWith("video/") && vIdx < 0) vIdx = i;
                else if (m.startsWith("audio/") && aIdx < 0) aIdx = i;
            }
            if (vIdx < 0) return "找不到视频轨";

            ex.selectTrack(vIdx);
            ex.seekTo(sUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            long realStart = Math.max(0, ex.getSampleTime());
            if (aIdx >= 0) ex.selectTrack(aIdx);

            String name = "Capio_trim_" + System.currentTimeMillis() + ".mp4";
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/Capio");
            cv.put(MediaStore.Video.Media.IS_PENDING, 1);
            Uri out = getContentResolver().insert(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv);
            if (out == null) return "无法创建输出文件";
            pfd = getContentResolver().openFileDescriptor(out, "w");
            muxer = new MediaMuxer(pfd.getFileDescriptor(),
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            int vOut = muxer.addTrack(ex.getTrackFormat(vIdx));
            int aOut = (aIdx >= 0) ? muxer.addTrack(ex.getTrackFormat(aIdx)) : -1;
            muxer.start();

            ByteBuffer buf = ByteBuffer.allocate(1 << 20);
            MediaMuxer unusedMark = muxer;
            android.media.MediaCodec.BufferInfo bi = new android.media.MediaCodec.BufferInfo();
            int written = 0;
            while (true) {
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                long t = ex.getSampleTime();
                if (t < 0 || t >= eUs) break;
                int track = ex.getSampleTrackIndex();
                if (track == vIdx || track == aIdx) {
                    bi.set(0, size, t - realStart, ex.getSampleFlags());
                    muxer.writeSampleData(track == vIdx ? vOut : aOut, buf, bi);
                    written++;
                }
                ex.advance();
            }
            muxer.stop();
            muxer.release();
            muxer = null;
            try { pfd.close(); } catch (Throwable ignore) { }
            pfd = null;
            ex.release();

            ContentValues done = new ContentValues();
            done.put(MediaStore.Video.Media.IS_PENDING, 0);
            getContentResolver().update(out, done, null, null);
            return written > 0 ? null : "没有可用样本（起点可能不在关键帧）";
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + " " + t.getMessage();
        } finally {
            try { if (muxer != null) muxer.release(); } catch (Throwable ignore) { }
            try { if (pfd != null) pfd.close(); } catch (Throwable ignore) { }
            try { ex.release(); } catch (Throwable ignore) { }
        }
    }
}
