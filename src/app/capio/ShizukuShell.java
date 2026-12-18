package app.capio;

import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.io.InputStream;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;

/**
 * Shizuku 通道：借用 Shizuku 的 shell(uid=2000) 权限执行固定的 settings 命令。
 * 只跑固定命令，不开放任意输入。
 */
public class ShizukuShell {

    public static String lastReport = "";

    public static boolean alive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasPermission() {
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void requestPermission(int code) {
        try {
            Shizuku.requestPermission(code);
        } catch (Throwable ignore) {
        }
    }

    private static IShizukuService service() {
        IBinder b = Shizuku.getBinder();
        if (b == null) return null;
        return IShizukuService.Stub.asInterface(new ShizukuBinderWrapper(b));
    }

    /** 用 shell 跑一条命令，返回 stdout */
    public static String exec(String cmd) {
        IShizukuService svc = service();
        if (svc == null) return "ERR:no-service";
        ParcelFileDescriptor out = null;
        ParcelFileDescriptor err = null;
        try {
            IRemoteProcess p = svc.newProcess(new String[]{"sh", "-c", cmd}, null, null);
            if (p == null) return "ERR:no-process";
            out = p.getInputStream();
            err = p.getErrorStream();
            StringBuilder sb = new StringBuilder();
            InputStream is = new FileInputStream(out.getFileDescriptor());
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) {
                sb.append(new String(buf, 0, n));
            }
            InputStream es = new FileInputStream(err.getFileDescriptor());
            while ((n = es.read(buf)) > 0) {
                sb.append("[err]").append(new String(buf, 0, n));
            }
            p.waitFor();
            return sb.toString().trim();
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName();
        } finally {
            if (out != null) try { out.close(); } catch (Throwable ignore) { }
            if (err != null) try { err.close(); } catch (Throwable ignore) { }
        }
    }

    // 各厂商的刷新率键：存在才写（不会凭空创建新键），写之前记下原值以便恢复
    private static final String[] VENDOR_KEYS = {
            "huawei_screen_refresh", "oppo_screen_refresh_rate",
            "screen_refresh_rate", "miui_screen_refresh_rate"
    };
    private static final java.util.HashMap<String, String> prevVendor =
            new java.util.HashMap<String, String>();

    public static String force120() {
        StringBuilder sb = new StringBuilder();
        sb.append("uid=").append(exec("id")).append('\n');
        sb.append("put min=").append(exec("settings put system min_refresh_rate 120")).append('\n');
        sb.append("put peak=").append(exec("settings put system peak_refresh_rate 120")).append('\n');
        sb.append("get min=").append(exec("settings get system min_refresh_rate")).append('\n');
        sb.append("get peak=").append(exec("settings get system peak_refresh_rate")).append('\n');
        // 通用探测：系统里所有名字带 refresh 的数值键都试一遍（存在且是数字才写），
        // 覆盖华为/OPPO/小米/vivo 等各家私有键，无需写死
        String all = exec("settings list system");
        if (all != null) {
            for (String line : all.split("\n")) {
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String k = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).trim();
                String lk = k.toLowerCase();
                if (!lk.contains("refresh") || !v.matches("\\d+")) continue;
                if (k.equals("min_refresh_rate") || k.equals("peak_refresh_rate")) continue;
                if (prevVendor.containsKey(k)) continue;
                prevVendor.put(k, v);
                exec("settings put system " + k + " 120");
                sb.append("vendor ").append(k).append(": ").append(v).append(" -> ")
                        .append(exec("settings get system " + k)).append('\n');
            }
        }
        lastReport = sb.toString();
        return lastReport;
    }

    public static void release() {
        exec("settings delete system min_refresh_rate");
        exec("settings delete system peak_refresh_rate");
        for (java.util.Map.Entry<String, String> e : prevVendor.entrySet()) {
            exec("settings put system " + e.getKey() + " " + e.getValue());
        }
        prevVendor.clear();
    }
}
