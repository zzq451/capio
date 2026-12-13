package app.capio;

/** 强制 120Hz：优先 root，其次 Shizuku(shell)。只跑固定的 settings 命令。 */
public class ForceHz {

    public static String lastReport = "";

    public static String force() {
        StringBuilder sb = new StringBuilder();
        String r = "";
        try {
            r = RootHelper.force120();
        } catch (Throwable t) {
            r = "ERR:" + t.getClass().getSimpleName();
        }
        if (r != null && r.contains("uid=0")) {
            lastReport = "通道=root\n" + r;
            return lastReport;
        }
        String s = "";
        try {
            s = ShizukuShell.force120();
        } catch (Throwable t) {
            s = "ERR:" + t.getClass().getSimpleName();
        }
        if (s != null && s.contains("uid=2000")) {
            lastReport = "通道=shizuku\n" + s;
            return lastReport;
        }
        lastReport = "两条通道都没成功\nroot:\n" + r + "\nshizuku:\n" + s;
        return lastReport;
    }

    /** 通用：先 root 再 Shizuku，跑一条固定命令 */
    public static String run(String cmd) {
        try {
            String r = RootHelper.su("id");
            if (r != null && r.contains("uid=0")) return RootHelper.su(cmd);
        } catch (Throwable ignore) {
        }
        try {
            return ShizukuShell.exec(cmd);
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName();
        }
    }

    public static void release() {
        try { RootHelper.release(); } catch (Throwable ignore) { }
        try { ShizukuShell.release(); } catch (Throwable ignore) { }
    }
}
