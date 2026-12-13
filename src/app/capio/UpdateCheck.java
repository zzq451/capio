package app.capio;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 走 GitHub Releases API 检查更新，无需服务器 */
public final class UpdateCheck {

    private static final String API =
            "https://api.github.com/repos/zzq451/capio/releases/latest";
    // 国内直连 GitHub API 常常超时，备用静态 JSON 走 jsDelivr CDN
    private static final String FALLBACK =
            "https://cdn.jsdelivr.net/gh/zzq451/capio@main/version.json";
    public static final String REPO = "https://github.com/zzq451/capio";

    public interface Callback {
        void onResult(String latestTag, String releaseUrl, String error);
    }

    private static String[] tryFallback() {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(FALLBACK).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            if (c.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            String b = sb.toString();
            Matcher v = Pattern.compile("\"version\"\\s*:\\s*\"([^\"]+)\"").matcher(b);
            Matcher a = Pattern.compile("\"apk\"\\s*:\\s*\"([^\"]+)\"").matcher(b);
            if (v.find()) return new String[]{ v.group(1), a.find() ? a.group(1) : REPO };
        } catch (Throwable ignore) {
        } finally {
            if (c != null) try { c.disconnect(); } catch (Throwable ignore) { }
        }
        return null;
    }

    public static void run(final Callback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                String tag = null, url = REPO, err = null;
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL(API).openConnection();
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(8000);
                    c.setRequestProperty("Accept", "application/vnd.github+json");
                    c.setRequestProperty("User-Agent", "Capio-UpdateCheck");
                    if (c.getResponseCode() != 200) {
                        err = "HTTP " + c.getResponseCode();
                    } else {
                        StringBuilder sb = new StringBuilder();
                        BufferedReader r = new BufferedReader(
                                new InputStreamReader(c.getInputStream(), "UTF-8"));
                        String line;
                        while ((line = r.readLine()) != null) sb.append(line);
                        r.close();
                        String body = sb.toString();
                        Matcher m = Pattern.compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").matcher(body);
                        if (m.find()) tag = m.group(1);
                        Matcher apk = Pattern.compile(
                                "\"browser_download_url\"\\s*:\\s*\"([^\"]+\\.apk)\"").matcher(body);
                        Matcher page = Pattern.compile("\"html_url\"\\s*:\\s*\"([^\"]+)\"").matcher(body);
                        if (apk.find()) url = apk.group(1);
                        else if (page.find()) url = page.group(1);
                        if (tag == null) err = "解析失败";
                    }
                } catch (Throwable t) {
                    err = t.getClass().getSimpleName();
                    String[] f = tryFallback();
                    if (f != null) { tag = f[0]; url = f[1]; err = null; }
                } finally {
                    if (c != null) try { c.disconnect(); } catch (Throwable ignore) { }
                }
                cb.onResult(tag, url, err);
            }
        }).start();
    }
}
