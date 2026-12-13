package app.capio;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.Iterator;

/**
 * 无障碍触点：监听「控件被点按」事件，在点击位置画一个淡出的圆。
 * 注意：Android 11 的无障碍拿不到原始触摸坐标（onMotionEvent 是 API 34 才有），
 * 所以只能覆盖「点按到可识别控件」的情况，游戏里的滑动/长按拖动不会出现。
 */
public class TouchDotService extends AccessibilityService {

    private WindowManager wm;
    private DotView view;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        try {
            wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            view = new DotView();
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            wm.addView(view, lp);
        } catch (Throwable ignore) {
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || view == null) return;
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_VIEW_CLICKED
                && type != AccessibilityEvent.TYPE_VIEW_LONG_CLICKED) return;
        // 必须用户自己把「无障碍触点」开关打开才画
        try {
            if (!getSharedPreferences("capio_settings", MODE_PRIVATE)
                    .getBoolean("accDot", false)) return;
        } catch (Throwable ignore) {
            return;
        }
        try {
            AccessibilityNodeInfo node = event.getSource();
            if (node == null) return;
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (r.width() <= 0 || r.height() <= 0) return;
            view.addDot(r.centerX(), r.centerY());
        } catch (Throwable ignore) {
        }
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        try {
            if (wm != null && view != null) wm.removeView(view);
        } catch (Throwable ignore) {
        }
        view = null;
        super.onDestroy();
    }

    /** 全屏透明层：只负责画点，不接收触摸 */
    private class DotView extends View {
        private final ArrayList<float[]> dots = new ArrayList<>();  // x, y, bornMs
        private final Paint outer = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint inner = new Paint(Paint.ANTI_ALIAS_FLAG);

        DotView() {
            super(TouchDotService.this);
            outer.setStyle(Paint.Style.STROKE);
            outer.setStrokeWidth(dp(2.5f));
            inner.setStyle(Paint.Style.FILL);
            outer.setColor(0xFFFFFFFF);
            inner.setColor(0x66FF453A);
        }

        void addDot(float x, float y) {
            dots.add(new float[]{x, y, SystemClock.uptimeMillis()});
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDraw(Canvas c) {
            long now = SystemClock.uptimeMillis();
            Iterator<float[]> it = dots.iterator();
            while (it.hasNext()) {
                float[] d = it.next();
                float life = (now - d[2]) / 600f;
                if (life >= 1f) {
                    it.remove();
                    continue;
                }
                float a = 1f - life;
                outer.setAlpha((int) (255 * a));
                inner.setAlpha((int) (102 * a));
                float r = dp(13) * (1f + 0.25f * life);
                c.drawCircle(d[0], d[1], r, inner);
                c.drawCircle(d[0], d[1], r, outer);
            }
            if (!dots.isEmpty()) postInvalidateOnAnimation();
        }

        private float dp(float v) {
            return v * getResources().getDisplayMetrics().density;
        }
    }
}
