package app.capio;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * 极小的 root 通道：只用来在录制期间把面板刷新率钉在 120Hz。
 * 不提供任意命令入口，只跑固定的三条 settings。
 */
public class RootHelper {

    public static String lastReport = "";

    public static String su(String cmd) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            BufferedReader er = new BufferedReader(new InputStreamReader(p.getErrorStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append(' ');
            while ((line = er.readLine()) != null) sb.append("[err]").append(line).append(' ');
            p.waitFor();
            return sb.toString().trim();
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName();
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignore) { }
            }
        }
    }

    public static boolean hasRoot() {
        return su("id").contains("uid=0");
    }

    /** 录制开始：把刷新率下限/上限都钉到 120 */
    private static final String[] VENDOR_KEYS = {
            "huawei_screen_refresh", "oppo_screen_refresh_rate",
            "screen_refresh_rate", "miui_screen_refresh_rate"
    };
    private static final java.util.HashMap<String, String> prevVendor =
            new java.util.HashMap<String, String>();

    public static String force120() {
        StringBuilder sb = new StringBuilder();
        sb.append("id=").append(su("id")).append('\n');
        sb.append("put min_refresh_rate=").append(su("settings put system min_refresh_rate 120")).append('\n');
        sb.append("put peak_refresh_rate=").append(su("settings put system peak_refresh_rate 120")).append('\n');
        sb.append("read min=").append(su("settings get system min_refresh_rate")).append('\n');
        sb.append("read peak=").append(su("settings get system peak_refresh_rate")).append('\n');
        String all = su("settings list system");
        if (all != null) {
            for (String line : all.split("\n")) {
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String k = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).trim();
                if (!k.toLowerCase().contains("refresh") || !v.matches("\\d+")) continue;
                if (k.equals("min_refresh_rate") || k.equals("peak_refresh_rate")) continue;
                if (prevVendor.containsKey(k)) continue;
                prevVendor.put(k, v);
                su("settings put system " + k + " 120");
                sb.append("vendor ").append(k).append(": ").append(v)
                  .append(" -> ").append(su("settings get system " + k)).append('\n');
            }
        }
        lastReport = sb.toString();
        return lastReport;
    }

    /** 录制结束：恢复系统自己决定刷新率 */
    public static void release() {
        su("settings delete system min_refresh_rate");
        su("settings delete system peak_refresh_rate");
        for (java.util.Map.Entry<String, String> e : prevVendor.entrySet()) {
            su("settings put system " + e.getKey() + " " + e.getValue());
        }
        prevVendor.clear();
    }
}
