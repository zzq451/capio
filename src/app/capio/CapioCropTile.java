package app.capio;

import android.content.Intent;
import android.service.quicksettings.TileService;

/** 控制中心「Capio 区域设置」：点一下打开区域选择（上下左右预设 / 自定义拖动） */
public class CapioCropTile extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        refresh();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (RecState.current(this) != RecordService.ST_IDLE) {
            // 录制中不允许改区域，提示稍后
            android.widget.Toast.makeText(this, "正在录制，先停止再调整区域",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(this, CropSelectActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivityAndCollapse(i);
        } catch (Throwable t) {
            try { startActivity(i); } catch (Throwable ignore) { }
        }
    }

    private void refresh() {
        android.service.quicksettings.Tile tile = getQsTile();
        if (tile == null) return;
        String tag = "全屏";
        try {
            int m = getSharedPreferences("capio_settings", MODE_PRIVATE).getInt("cropMode", 0);
            String[] names = {"全屏", "上半", "下半", "左半", "右半", "自定义"};
            tag = names[Math.max(0, Math.min(m, names.length - 1))];
        } catch (Throwable ignore) { }
        tile.setLabel("区域: " + tag);
        tile.setState(android.service.quicksettings.Tile.STATE_INACTIVE);
        tile.updateTile();
    }
}
