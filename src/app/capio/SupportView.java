package app.capio;

import android.app.Activity;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;

/** 支持开发：赞赏码 */
public class SupportView extends LinearLayout {

    public interface CloseListener {
        void onClose();
    }

    private final Activity act;
    private final CloseListener listener;

    public SupportView(Activity a, CloseListener l) {
        super(a);
        this.act = a;
        this.listener = l;
        build();
    }

    private void build() {
        setOrientation(VERTICAL);
        setBackgroundColor(act.getColor(R.color.bg));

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
        title.setText("支持开发");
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

        // 标题卡
        LinearLayout hero = new LinearLayout(act);
        hero.setOrientation(VERTICAL);
        hero.setPadding(dp(18), dp(18), dp(18), dp(18));
        GradientDrawable hg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF232A3A, 0xFF2C2436});
        hg.setCornerRadius(dp(14));
        hero.setBackground(hg);

        TextView h1 = new TextView(act);
        h1.setText("支持开发");
        h1.setTextSize(20);
        h1.setTextColor(act.getColor(R.color.text));
        h1.setTypeface(Typeface.DEFAULT_BOLD);
        hero.addView(h1);

        TextView h2 = new TextView(act);
        h2.setText("你的支持，是持续维护与更新的动力");
        h2.setTextSize(14);
        h2.setTextColor(act.getColor(R.color.text_dim));
        h2.setPadding(0, dp(6), 0, 0);
        hero.addView(h2);
        root.addView(hero, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 赞赏码卡
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(20), dp(20), dp(20), dp(20));
        LinearLayout.LayoutParams lpCard = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpCard.topMargin = dp(12);


        final android.widget.ViewFlipper flip = new android.widget.ViewFlipper(act);
        flip.setInAnimation(android.view.animation.AnimationUtils.loadAnimation(act, android.R.anim.slide_in_left));
        flip.setOutAnimation(android.view.animation.AnimationUtils.loadAnimation(act, android.R.anim.slide_out_right));
        flip.addView(qrPage("", R.drawable.support_qr, "非常感谢您的支持！"));
        flip.addView(qrPage("我们的测试员", R.drawable.support_qr2, "非常感谢您对我们 EERUX 工作室的支持！"));
        card.addView(flip, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final android.view.GestureDetector gd = new android.view.GestureDetector(act,
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override public boolean onSingleTapUp(android.view.MotionEvent e) {
                        flip.showNext();      // 点击也能切换
                        return true;
                    }

                    @Override public boolean onFling(android.view.MotionEvent a, android.view.MotionEvent b,
                                                     float vx, float vy) {
                        float dx = b.getX() - a.getX();
                        if (Math.abs(dx) > 80) {
                            if (dx < 0) { flip.setInAnimation(android.view.animation.AnimationUtils.loadAnimation(act, android.R.anim.slide_in_left));
                                          flip.setOutAnimation(android.view.animation.AnimationUtils.loadAnimation(act, android.R.anim.slide_out_right)); }
                            else { flip.setInAnimation(android.view.animation.AnimationUtils.loadAnimation(act, android.R.anim.slide_in_left));
                                   flip.setOutAnimation(android.view.animation.AnimationUtils.loadAnimation(act, android.R.anim.slide_out_right)); }
                            flip.showNext();
                            return true;
                        }
                        return false;
                    }
                });
        flip.setOnTouchListener(new OnTouchListener() {
            @Override public boolean onTouch(View v, android.view.MotionEvent e) {
                gd.onTouchEvent(e);
                return true;
            }
        });

        TextView hint = new TextView(act);
        hint.setText("左右滑动或点一下切换");
        hint.setTextSize(12);
        hint.setTextColor(act.getColor(R.color.text_dim));
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(12), 0, 0);
        card.addView(hint);

        ImageView qr = new ImageView(act);
        qr.setImageResource(R.drawable.support_qr);
        qr.setAdjustViewBounds(true);
        int side = Math.min(dp(300), act.getResources().getDisplayMetrics().widthPixels - dp(120));
        LinearLayout.LayoutParams lpQr = new LinearLayout.LayoutParams(side, side);
        qr.setBackgroundColor(0xFFFFFFFF);
        qr.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable qbg = new GradientDrawable();
        qbg.setColor(0xFFFFFFFF);
        qbg.setCornerRadius(dp(12));
        qr.setBackground(qbg);
        // 单张版本已被上方滑动卡片取代



        root.addView(card, lpCard);

        // 保存按钮
        TextView save = new TextView(act);
        save.setText("保存二维码到相册");
        save.setTextSize(17);
        save.setTextColor(0xFF000000);
        save.setGravity(Gravity.CENTER);
        save.setPadding(0, dp(14), 0, dp(14));
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(act.getColor(R.color.text));
        sbg.setCornerRadius(dp(12));
        save.setBackground(sbg);
        LinearLayout.LayoutParams lpSave = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpSave.topMargin = dp(16);
        save.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { saveQr(); }
        });
        root.addView(save, lpSave);

        // 说明
        TextView note = new TextView(act);
        note.setText("Capio 完全免费，所有功能无需捐赠即可使用。如果你觉得它帮到了你，"
                + "愿意的话可以扫码表达一下心意。");
        note.setTextSize(13);
        note.setTextColor(act.getColor(R.color.text_dim));
        note.setLineSpacing(dp(3), 1f);
        note.setPadding(0, dp(18), 0, 0);
        root.addView(note);

        addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private LinearLayout qrPage(String title, final int resId, String caption) {
        LinearLayout page = new LinearLayout(act);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView t = new TextView(act);
        t.setText(title);
        t.setTextSize(16);
        t.setTextColor(act.getColor(R.color.text));
        t.setTypeface(Typeface.DEFAULT_BOLD);
        page.addView(t);

        ImageView iv = new ImageView(act);
        iv.setImageResource(resId);
        iv.setAdjustViewBounds(true);
        int side = Math.min(dp(300), act.getResources().getDisplayMetrics().widthPixels - dp(120));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(side, side);
        lp.topMargin = dp(14);
        iv.setBackgroundColor(0xFFFFFFFF);
        iv.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFFFFF);
        bg.setCornerRadius(dp(12));
        iv.setBackground(bg);
        page.addView(iv, lp);

        TextView c = new TextView(act);
        c.setText(caption);
        c.setTextSize(13);
        c.setTextColor(act.getColor(R.color.text_dim));
        c.setGravity(Gravity.CENTER);
        c.setPadding(0, dp(14), 0, 0);
        page.addView(c);
        return page;
    }

    private void saveQr() {
        try {
            Bitmap bm = BitmapFactory.decodeResource(act.getResources(), R.drawable.support_qr);
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, "Capio_support_qr.png");
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "image/png");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Capio");
            Uri uri = act.getContentResolver().insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) {
                Toast.makeText(act, "保存失败：无法创建文件", Toast.LENGTH_SHORT).show();
                return;
            }
            OutputStream os = act.getContentResolver().openOutputStream(uri);
            bm.compress(Bitmap.CompressFormat.PNG, 100, os);
            os.close();
            Toast.makeText(act, "已保存到 相册/Pictures/Capio", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(act, "保存失败：" + t.getClass().getSimpleName(), Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int v) {
        return Math.round(act.getResources().getDisplayMetrics().density * v);
    }
}
