package app.capio;

import android.content.Context;
import android.provider.Settings;

/**
 * 「修改系统设置」权限通道：有 WRITE_SETTINGS 时无需 root 就能写系统设置。
 * 用来开关触摸点、钉住刷新率。
 */
public class SysSettings {

    public static boolean canWrite(Context c) {
        try {
            return Settings.System.canWrite(c);
        } catch (Throwable t) {
            return false;
        }
    }

    public static int getInt(Context c, String key, int def) {
        try {
            return Settings.System.getInt(c.getContentResolver(), key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    public static boolean putInt(Context c, String key, int v) {
        try {
            return Settings.System.putInt(c.getContentResolver(), key, v);
        } catch (Throwable t) {
            return false;
        }
    }
}
