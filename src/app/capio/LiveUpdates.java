package app.capio;

import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Android 16（API 36）实时动态 / 上岛引导 */
public final class LiveUpdates {
    private LiveUpdates() { }

    public static boolean supported() {
        return Build.VERSION.SDK_INT >= 36;
    }

    public static boolean canPost(Context c) {
        if (!supported()) return false;
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            java.lang.reflect.Method m = android.app.NotificationManager.class
                    .getMethod("canPostPromotedNotifications");
            return Boolean.TRUE.equals(m.invoke(nm));
        } catch (Throwable t) {
            return false;
        }
    }

    /** 打开系统里「Capio 的实时动态」开关页 */
    public static boolean openSettings(Context c) {
        if (!supported()) return false;
        try {
            String action = "android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS";
            String extra = "android.provider.extra.APP_PACKAGE";
            try {
                Class<?> sc = android.provider.Settings.class;
                action = String.valueOf(sc.getField("ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS").get(null));
                extra = String.valueOf(sc.getField("EXTRA_APP_PACKAGE").get(null));
            } catch (Throwable ignore) { }
            Intent i = new Intent(action);
            i.putExtra(extra, c.getPackageName());
            if (!(c instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
