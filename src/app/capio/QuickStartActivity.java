package app.capio;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.widget.Toast;

/**
 * 透明启动页：从快捷开关进来时用。
 * 不显示任何界面，只弹系统的录屏授权框，允许后直接开录，然后自己关掉。
 */
public class QuickStartActivity extends Activity {

    private static final int REQ = 0x77;
    private int[] cfg;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (RecordService.state != RecordService.ST_IDLE) {
            finish();
            return;
        }
        cfg = loadCfg();
        if (cfg == null) {
            // 还没保存过参数：退回到正常界面，让用户先设一次
            try {
                startActivity(new Intent(this, MainActivity.class));
            } catch (Throwable ignore) {
            }
            finish();
            return;
        }
        try {
            MediaProjectionManager mpm =
                    (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ);
        } catch (Throwable t) {
            Toast.makeText(this, "无法发起录屏授权：" + t, Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private int[] loadCfg() {
        try {
            String raw = getSharedPreferences("capio_settings", MODE_PRIVATE)
                    .getString("lastCfg", "");
            if (raw == null || raw.length() == 0) return null;
            String[] parts = raw.split(",");
            if (parts.length < 16) return null;
            int[] out = new int[parts.length];
            for (int i = 0; i < parts.length; i++) out[i] = Integer.parseInt(parts[i].trim());
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ) {
            finish();
            return;
        }
        if (resultCode != RESULT_OK || data == null || cfg == null) {
            finish();
            return;
        }
        Intent i = new Intent(this, RecordService.class)
                .setAction(RecordService.ACTION_START)
                .putExtra(RecordService.EXTRA_CODE, resultCode)
                .putExtra(RecordService.EXTRA_DATA, data)
                .putExtra(RecordService.EXTRA_CFG, cfg);
        try {
            startForegroundService(i);
        } catch (Throwable t) {
            Toast.makeText(this, "启动失败：" + t, Toast.LENGTH_SHORT).show();
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
