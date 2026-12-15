package app.capio;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.content.Intent;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 自定义区域：全屏透明，拖矩形四角或内部，确定后把像素坐标带回去 */
public class CropSelectActivity extends Activity {

    public static final String EXTRA_X = "cx";
    public static final String EXTRA_Y = "cy";
    public static final String EXTRA_W = "cw";
    public static final String EXTRA_H = "ch";

    private int screenW, screenH;
    private RectF rect;
    private TextView hint;
    private int dragMode = 0;   // 0=无 1=移动 2=左上 3=右上 4=左下 5=右下
    private float downX, downY, startL, startT, startR, startB, slop;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        slop = 24 * dm.density;

        IntentData init = readInit();
        rect = new RectF(init.x, init.y, init.x + init.w, init.y + init.h);

        FrameLayout root = new FrameLayout(this);

        final SelectView sv = new SelectView();
        sv.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(sv);
        sv.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                return handleTouch(e);
            }
        });

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(android.view.Gravity.CENTER);
        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextColor(0xFFFFFFFF);
        cancel.setTextSize(16);
        cancel.setPadding(dp(22), dp(12), dp(22), dp(12));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setResult(RESULT_CANCELED); finish(); }
        });
        TextView ok = new TextView(this);
        ok.setText("确定");
        ok.setTextColor(0xFFFFFFFF);
        ok.setTextSize(16);
        ok.setPadding(dp(22), dp(12), dp(22), dp(12));
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent out = new Intent();
                out.putExtra(EXTRA_X, Math.round(rect.left));
                out.putExtra(EXTRA_Y, Math.round(rect.top));
                out.putExtra(EXTRA_W, Math.round(rect.width()));
                out.putExtra(EXTRA_H, Math.round(rect.height()));
                setResult(RESULT_OK, out);
                finish();
            }
        });
        bar.addView(cancel);
        bar.addView(ok);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = android.view.Gravity.BOTTOM;
        blp.bottomMargin = dp(36);
        root.addView(bar, blp);

        hint = new TextView(this);
        hint.setTextColor(0xFFFFFFFF);
        hint.setTextSize(14);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(24);
        root.addView(hint, hlp);

        setContentView(root);
        updateHint();
    }

    private static class IntentData { float x, y, w, h; }

    private IntentData readInit() {
        IntentData d = new IntentData();
        Intent i = getIntent();
        int w = screenW, h = screenH;
        int x = 0, y = 0;
        if (i != null) {
            w = i.getIntExtra(EXTRA_W, w);
            h = i.getIntExtra(EXTRA_H, h);
            x = i.getIntExtra(EXTRA_X, 0);
            y = i.getIntExtra(EXTRA_Y, 0);
        }
        if (w <= 0 || h <= 0) { w = screenW; h = screenH; x = 0; y = 0; }
        w = Math.min(w, screenW);
        h = Math.min(h, screenH);
        x = Math.max(0, Math.min(x, screenW - w));
        y = Math.max(0, Math.min(y, screenH - h));
        d.x = x; d.y = y; d.w = w; d.h = h;
        return d;
    }

    private void updateHint() {
        hint.setText(Math.round(rect.width()) + " × " + Math.round(rect.height())
                + "   (" + Math.round(rect.left) + ", " + Math.round(rect.top) + ")");
    }

    private boolean handleTouch(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY();
                startL = rect.left; startT = rect.top; startR = rect.right; startB = rect.bottom;
                dragMode = hitTest(e.getX(), e.getY());
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = e.getX() - downX, dy = e.getY() - downY;
                RectF r = new RectF(startL, startT, startR, startB);
                if (dragMode == 1) {
                    r.offset(dx, dy);
                    if (r.left < 0) r.offset(-r.left, 0);
                    if (r.top < 0) r.offset(0, -r.top);
                    if (r.right > screenW) r.offset(screenW - r.right, 0);
                    if (r.bottom > screenH) r.offset(0, screenH - r.bottom);
                } else if (dragMode >= 2) {
                    if (dragMode == 2 || dragMode == 4) r.left = Math.min(startL + dx, r.right - slop);
                    if (dragMode == 3 || dragMode == 5) r.right = Math.max(startR + dx, r.left + slop);
                    if (dragMode == 2 || dragMode == 3) r.top = Math.min(startT + dy, r.bottom - slop);
                    if (dragMode == 4 || dragMode == 5) r.bottom = Math.max(startB + dy, r.top + slop);
                    r.left = Math.max(0, r.left);
                    r.top = Math.max(0, r.top);
                    r.right = Math.min(screenW, r.right);
                    r.bottom = Math.min(screenH, r.bottom);
                }
                rect = r;
                updateHint();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragMode = 0;
                return true;
        }
        return false;
    }

    /** 0 无 / 1 移动 / 2-5 四角 */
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

        SelectView() {
            super(CropSelectActivity.this);
            dim.setColor(0x88000000);
            border.setColor(0xFFFFFFFF);
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(dp(2));
            handle.setColor(0xFFFFFFFF);
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            c.drawRect(0, 0, getWidth(), getHeight(), dim);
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
