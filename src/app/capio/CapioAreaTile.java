package app.capio;

import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** 控制中心「区域录制」快捷开关：空闲时按已保存的区域设置直接开录，录制中停止 */
public class CapioAreaTile extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        refresh();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (stateNow() != RecordService.ST_IDLE) {
            try {
                startService(new Intent(this, RecordService.class)
                        .setAction(RecordService.ACTION_STOP));
            } catch (Throwable ignore) {
            }
        } else {
            Intent i = new Intent(this, QuickStartActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            try {
                startActivityAndCollapse(i);
            } catch (Throwable t) {
                try { startActivity(i); } catch (Throwable ignore) { }
            }
        }
        refresh();
    }

    private int stateNow() {
        try {
            return getSharedPreferences("capio_settings", MODE_PRIVATE)
                    .getInt("recState", RecordService.ST_IDLE);
        } catch (Throwable t) {
            return RecordService.state;
        }
    }

    private void refresh() {
        Tile tile = getQsTile();
        if (tile == null) return;
        int st = stateNow();
        tile.setState(st == RecordService.ST_RECORDING ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(st == RecordService.ST_RECORDING ? "区域录制中" : "Capio 区域");
        tile.updateTile();
    }
}
