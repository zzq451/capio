package app.capio;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 区域选择：四周留边（避免贴边难拖），支持拖四角/拖内部，顶部提供预设 */
public class CropSelectActivity extends Activity {

    public static final String EXTRA_X = "cx";
    public static final String EXTRA_Y = "cy";
    public static final String EXTRA_W = "cw";
    public static final String EXTRA_H = "ch";
    public static final String EXTRA_MODE = "mode";

    private int screenW, screenH;
    private RectF rect;
    private TextView hint;
    private SelectView sv;
    private int dragMode = 0;
    private float downX, downY, startL, startT, startR, startB, slop;
    private int savedMode = 5;
    private boolean scaleMode;
    private float startDist, baseL, baseT, baseR, baseB, cx0, cy0;
    private float baseW, baseH;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // 让窗口真的盖住状态栏/刘海区域（仅靠主题的 windowFullscreen 在 translucent 下不生效）
        try {
            getWindow().setFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            getWindow().setAttributes(lp);
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        } catch (Throwable ignore) {
        }
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        slop = 32 * dm.density;

        SharedPreferences p = getSharedPreferences("capio_settings", MODE_PRIVATE);
        int mode = p.getInt("cropMode", 0);
        savedMode = mode;
        RectF init = initRect(mode, p);
        rect = init;

        FrameLayout root = new FrameLayout(this);

        sv = new SelectView();
        sv.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(sv);
        sv.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                return handleTouch(e);
            }
        });

        // 顶部：预设按钮 —— 点一下直接应用并关闭
        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        presets.setGravity(Gravity.CENTER);
        presets.setPadding(dp(8), dp(18), dp(8), 0);
        String[] labels = {"全屏", "上半", "下半", "左半", "右半"};
        final int[] modes = {0, 1, 2, 3, 4};
        for (int i = 0; i < labels.length; i++) {
            final int m = modes[i];
            TextView btn = new TextView(this);
            btn.setText(labels[i]);
            btn.setTextSize(14);
            btn.setTextColor(0xFFFFFFFF);
            btn.setGravity(Gravity.CENTER);
            btn.setPadding(dp(12), dp(9), dp(12), dp(9));
            btn.setBackgroundResource(R.drawable.bg_card);
            btn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { applyPreset(m); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(4), 0, dp(4), 0);
            presets.addView(btn, lp);
        }
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.TOP;
        plp.topMargin = dp(28);
        root.addView(presets, plp);

        // 底部：尺寸 + 取消/确定
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER);
        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextColor(0xFFFFFFFF);
        cancel.setTextSize(17);
        cancel.setPadding(dp(26), dp(12), dp(26), dp(12));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setResult(RESULT_CANCELED); finish(); }
        });
        TextView ok = new TextView(this);
        ok.setText("确定");
        ok.setTextColor(0xFFFFFFFF);
        ok.setTextSize(17);
        ok.setPadding(dp(26), dp(12), dp(26), dp(12));
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { saveCustom(); }
        });
        TextView num = new TextView(this);
        num.setText("数值…");
        num.setTextColor(0xFFFFFFFF);
        num.setTextSize(17);
        num.setPadding(dp(26), dp(12), dp(26), dp(12));
        num.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { askNumbers(); }
        });
        TextView center = new TextView(this);
        center.setText("居中");
        center.setTextColor(0xFFFFFFFF);
        center.setTextSize(17);
        center.setPadding(dp(22), dp(12), dp(22), dp(12));
        center.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { centerRect(); }
        });
        bottom.addView(cancel);
        bottom.addView(num);
        bottom.addView(center);
        bottom.addView(ok);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.BOTTOM;
        blp.bottomMargin = dp(56);
        root.addView(bottom, blp);

        hint = new TextView(this);
        hint.setTextColor(0xFFFFFFFF);
        hint.setTextSize(14);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(20);
        root.addView(hint, hlp);

        setContentView(root);
        updateHint();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration cfg) {
        super.onConfigurationChanged(cfg);
        // 横竖屏切换后重新取屏幕尺寸，并把选区夹回新屏幕范围内
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        if (rect != null) {
            if (rect.width() > screenW) rect.right = rect.left + screenW;
            if (rect.height() > screenH) rect.bottom = rect.top + screenH;
            rect = clamp(rect);
            updateHint();
            if (sv != null) sv.invalidate();
        }
    }

    private RectF initRect(int mode, SharedPreferences p) {
        if (mode == 5) {
            String cc = p.getString("cropCustom", "");
            if (cc != null && cc.length() > 0) {
                String[] parts = cc.split(",");
                if (parts.length >= 4) {
                    try {
                        int x = Integer.parseInt(parts[0].trim());
                        int y = Integer.parseInt(parts[1].trim());
                        int w = Integer.parseInt(parts[2].trim());
                        int h = Integer.parseInt(parts[3].trim());
                        int left = x, top = y, right = x + w, bottom = y + h;
                        RectF r0 = new RectF(left, top, right, bottom);
                        int ins = dp(36);
                        if (r0.left < ins || r0.top < ins || r0.right > screenW - ins || r0.bottom > screenH - ins) {
                            RectF in = new RectF(Math.max(ins, r0.left), Math.max(ins, r0.top),
                                    Math.min(screenW - ins, r0.right), Math.min(screenH - ins, r0.bottom));
                            if (in.width() > slop * 2 && in.height() > slop * 2) r0 = in;
                        }
                        return clamp(r0);
                    } catch (Throwable ignore) { }
                }
            }
        }
        // 预设或首次：留出边距，避免贴边难拖
        int padX = Math.round(screenW * 0.10f);
        int padY = Math.round(screenH * 0.10f);
        int left = padX, top = padY, right = screenW - padX, bottom = screenH - padY;
        if (mode == 1) bottom = top + (bottom - top) / 2;
        else if (mode == 2) top = top + (bottom - top) / 2;
        else if (mode == 3) right = left + (right - left) / 2;
        else if (mode == 4) left = left + (right - left) / 2;
        RectF r = new RectF(left, top, right, bottom);
        // 自定义矩形若贴边，向内收一圈，否则四角手柄正好落在屏幕边缘不好拉
        int inset = dp(36);
        if (r.left < inset || r.top < inset || r.right > screenW - inset || r.bottom > screenH - inset) {
            RectF in = new RectF(Math.max(inset, r.left), Math.max(inset, r.top),
                    Math.min(screenW - inset, r.right), Math.min(screenH - inset, r.bottom));
            if (in.width() > slop * 2 && in.height() > slop * 2) r = in;
        }
        return clamp(r);
    }

    private RectF clamp(RectF r) {
        r.left = Math.max(0, Math.min(r.left, screenW - 2));
        r.top = Math.max(0, Math.min(r.top, screenH - 2));
        r.right = Math.max(r.left + 2, Math.min(r.right, screenW));
        r.bottom = Math.max(r.top + 2, Math.min(r.bottom, screenH));
        return r;
    }

    private void applyPreset(int mode) {
        SharedPreferences p = getSharedPreferences("capio_settings", MODE_PRIVATE);
        p.edit().putInt("cropMode", mode).apply();
        // 预设模式下清掉自定义，保证主界面显示与选择一致
        if (mode != 5) p.edit().remove("cropCustom").apply();
        Intent out = new Intent();
        out.putExtra(EXTRA_MODE, mode);
        setResult(RESULT_OK, out);
        startRecordIfFromTile();
        finish();
    }

    private void startRecordIfFromTile() {
        try {
            if (getIntent() != null && getIntent().getBooleanExtra("startAfter", false)) {
                startActivity(new Intent(this, QuickStartActivity.class));
            }
        } catch (Throwable ignore) {
        }
    }

    private void saveCustom() {
        SharedPreferences p = getSharedPreferences("capio_settings", MODE_PRIVATE);
        p.edit().putInt("cropMode", 5)
                .putString("cropCustom", Math.round(rect.left) + ","
                        + Math.round(rect.top) + ","
                        + Math.round(rect.width()) + ","
                        + Math.round(rect.height()))
                .apply();
        Intent out = new Intent();
        out.putExtra(EXTRA_MODE, 5);
        out.putExtra(EXTRA_X, Math.round(rect.left));
        out.putExtra(EXTRA_Y, Math.round(rect.top));
        out.putExtra(EXTRA_W, Math.round(rect.width()));
        out.putExtra(EXTRA_H, Math.round(rect.height()));
        setResult(RESULT_OK, out);
        startRecordIfFromTile();
        finish();
    }

    private void askNumbers() {
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        et.setText(Math.round(rect.left) + "," + Math.round(rect.top) + ","
                + Math.round(rect.width()) + "," + Math.round(rect.height()));
        new android.app.AlertDialog.Builder(this)
                .setTitle("输入 左,上,宽,高（像素）")
                .setView(et)
                .setPositiveButton("确定", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        try {
                            String[] p = et.getText().toString().trim().split("[,，xX*\\s]+");
                            if (p.length == 2) {
                                // 只给宽高 → 等比缩放到屏幕内并居中
                                int cw = Integer.parseInt(p[0].trim());
                                int ch = Integer.parseInt(p[1].trim());
                                if (cw < 2) cw = 2;
                                if (ch < 2) ch = 2;
                                float k = Math.min(1f, Math.min((float) screenW / cw, (float) screenH / ch));
                                cw = Math.round(cw * k);
                                ch = Math.round(ch * k);
                                float l = (screenW - cw) / 2f, t = (screenH - ch) / 2f;
                                rect = clamp(new RectF(l, t, l + cw, t + ch));
                                updateHint();
                                sv.invalidate();
                                return;
                            }
                            if (p.length >= 4) {
                                int x = Integer.parseInt(p[0].trim());
                                int y = Integer.parseInt(p[1].trim());
                                int cw = Integer.parseInt(p[2].trim());
                                int ch = Integer.parseInt(p[3].trim());
                                if (cw < 2) cw = 2;
                                if (ch < 2) ch = 2;
                                rect = clamp(new RectF(x, y, x + cw, y + ch));
                                updateHint();
                                sv.invalidate();
                            }
                        } catch (Throwable ignore) { }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void centerRect() {
        float w = rect.width(), h = rect.height();
        float l = (screenW - w) / 2f, t = (screenH - h) / 2f;
        rect = clamp(new RectF(l, t, l + w, t + h));
        updateHint();
        sv.invalidate();
    }

    private void updateHint() {
        hint.setText(Math.round(rect.width()) + " × " + Math.round(rect.height())
                + "   (" + Math.round(rect.left) + ", " + Math.round(rect.top) + ")"
                + "\n双指捏合缩小 / 张开放大，拖动移动，拖四角改大小");
    }

    private boolean handleTouch(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                scaleMode = false;
                downX = e.getX(); downY = e.getY();
                startL = rect.left; startT = rect.top; startR = rect.right; startB = rect.bottom;
                dragMode = hitTest(e.getX(), e.getY());
                return true;

            case MotionEvent.ACTION_POINTER_DOWN:
                if (e.getPointerCount() >= 2) {
                    // 两指：进入缩放模式（往里缩=缩小，往外张=放大）
                    scaleMode = true;
                    dragMode = 0;
                    float x0 = e.getX(0), y0 = e.getY(0);
                    float x1 = e.getX(1), y1 = e.getY(1);
                    startDist = (float) Math.hypot(x1 - x0, y1 - y0);
                    if (startDist < 8f) startDist = 8f;
                    baseL = rect.left; baseT = rect.top; baseR = rect.right; baseB = rect.bottom;
                    baseW = rect.width(); baseH = rect.height();
                    cx0 = (baseL + baseR) / 2f;
                    cy0 = (baseT + baseB) / 2f;
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                if (scaleMode && e.getPointerCount() >= 2) {
                    float x0 = e.getX(0), y0 = e.getY(0);
                    float x1 = e.getX(1), y1 = e.getY(1);
                    float d = (float) Math.hypot(x1 - x0, y1 - y0);
                    float ratio = d / startDist;
                    float w = baseW * ratio, h = baseH * ratio;
                    w = Math.max(slop, Math.min(w, screenW));
                    h = Math.max(slop, Math.min(h, screenH));
                    float l = cx0 - w / 2f, t = cy0 - h / 2f;
                    RectF r = new RectF(l, t, l + w, t + h);
                    // 不越过屏幕
                    if (r.left < 0) r.offset(-r.left, 0);
                    if (r.top < 0) r.offset(0, -r.top);
                    if (r.right > screenW) r.offset(screenW - r.right, 0);
                    if (r.bottom > screenH) r.offset(0, screenH - r.bottom);
                    rect = r;
                    updateHint();
                    sv.invalidate();
                    return true;
                }
                if (dragMode == 0) return true;
                float dx = e.getX() - downX, dy = e.getY() - downY;
                RectF rr = new RectF(startL, startT, startR, startB);
                if (dragMode == 1) {
                    rr.offset(dx, dy);
                    if (rr.left < 0) rr.offset(-rr.left, 0);
                    if (rr.top < 0) rr.offset(0, -rr.top);
                    if (rr.right > screenW) rr.offset(screenW - rr.right, 0);
                    if (rr.bottom > screenH) rr.offset(0, screenH - rr.bottom);
                } else {
                    if (dragMode == 2 || dragMode == 4) rr.left = Math.min(startL + dx, rr.right - slop);
                    if (dragMode == 3 || dragMode == 5) rr.right = Math.max(startR + dx, rr.left + slop);
                    if (dragMode == 2 || dragMode == 3) rr.top = Math.min(startT + dy, rr.bottom - slop);
                    if (dragMode == 4 || dragMode == 5) rr.bottom = Math.max(startB + dy, rr.top + slop);
                    clamp(rr);
                }
                rect = rr;
                updateHint();
                sv.invalidate();
                return true;

            case MotionEvent.ACTION_POINTER_UP:
                // 抬起一根手指后回到单指状态，避免莫名跳动
                scaleMode = false;
                dragMode = 0;
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragMode = 0;
                scaleMode = false;
                return true;
        }
        return false;
    }

    private int hitTest(float x, float y) {
        float r = slop;
        if (Math.abs(x - rect.left) < r && Math.abs(y - rect.top) < r) return 2;
        if (Math.abs(x - rect.right) < r && Math.abs(y - rect.top) < r) return 3;
        if (Math.abs(x - rect.left) < r && Math.abs(y - rect.bottom) < r) return 4;
        if (Math.abs(x - rect.right) < r && Math.abs(y - rect.bottom) < r) return 5;
        if (rect.contains(x, y)) return 1;
        return 0;
    }

    private class SelectView extends View {
        private final Paint dim = new Paint();
        private final Paint border = new Paint();
        private final Paint handle = new Paint();
        private final Paint fill = new Paint();

        SelectView() {
            super(CropSelectActivity.this);
            dim.setColor(0x99000000);
            border.setColor(0xFFFFFFFF);
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(dp(2));
            handle.setColor(0xFFFFFFFF);
            fill.setColor(0x33FFFFFF);
            fill.setStyle(Paint.Style.FILL);
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            c.drawRect(0, 0, getWidth(), getHeight(), dim);
            c.drawRect(rect, fill);
            c.drawRect(rect, border);
            float s = dp(10);
            c.drawCircle(rect.left, rect.top, s, handle);
            c.drawCircle(rect.right, rect.top, s, handle);
            c.drawCircle(rect.left, rect.bottom, s, handle);
            c.drawCircle(rect.right, rect.bottom, s, handle);
        }
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}
