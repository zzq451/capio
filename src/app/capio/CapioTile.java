package app.capio;

import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * 控制中心快捷开关：空闲时点开 App，录制中点一下直接停。
 */
public class CapioTile extends TileService {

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
            openApp();
        }
        refresh();
    }

    private void openApp() {
        Intent i = new Intent(this, QuickStartActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivityAndCollapse(i);
        } catch (Throwable t) {
            try { startActivity(i); } catch (Throwable ignore) { }
        }
    }

    /** 让系统重新回调 onStartListening，从而刷新瓷砖 */
    public static void poke(android.content.Context c) {
        try {
            TileService.requestListeningState(c,
                    new android.content.ComponentName(c, CapioTile.class));
        } catch (Throwable ignore) {
        }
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
        boolean recording = st == RecordService.ST_RECORDING;
        boolean busy = st != RecordService.ST_IDLE;
        tile.setState(recording ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(recording ? "录制中" : "Capio");
        try {
            tile.setIcon(Icon.createWithResource(this, R.drawable.ic_tile));
        } catch (Throwable ignore) {
        }
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                String sub = "";
                if (recording && RecordService.liveFps > 0) {
                    sub = Math.round(RecordService.liveFps) + " fps";
                }
                tile.setSubtitle(sub);
            } catch (Throwable ignore) {
            }
        }
        tile.updateTile();
    }
}
