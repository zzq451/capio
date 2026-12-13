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

    public static String force120() {
        StringBuilder sb = new StringBuilder();
        sb.append("uid=").append(exec("id")).append('\n');
        sb.append("put min=").append(exec("settings put system min_refresh_rate 120")).append('\n');
        sb.append("put peak=").append(exec("settings put system peak_refresh_rate 120")).append('\n');
        sb.append("get min=").append(exec("settings get system min_refresh_rate")).append('\n');
        sb.append("get peak=").append(exec("settings get system peak_refresh_rate")).append('\n');
        lastReport = sb.toString();
        return lastReport;
    }

    public static void release() {
        exec("settings delete system min_refresh_rate");
        exec("settings delete system peak_refresh_rate");
    }
}
