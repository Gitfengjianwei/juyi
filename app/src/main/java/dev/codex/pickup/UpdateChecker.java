package dev.codex.pickup;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** GitHub Releases 自更新：查询最新版本、下载 APK、校验签名与包名、调起系统安装器。 */
final class UpdateChecker {
    private static final String TAG = "JuYiUpdate";
    private static final String DEFAULT_REPO = "Gitfengjianwei/juyi";

    interface Callback {
        void onResult(String message, Release release);
    }

    record Release(String version, int versionCode, String apkUrl, String sha256, long size, String notes) {}

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static String repo(Activity activity) {
        String saved = activity.getSharedPreferences("settings", Activity.MODE_PRIVATE).getString("update_repo", "");
        return saved == null || saved.isBlank() ? DEFAULT_REPO : saved.trim();
    }

    static void setManifest(Activity activity, String url) {
        activity.getSharedPreferences("settings", Activity.MODE_PRIVATE).edit().putString("update_manifest", url.trim()).apply();
    }

    static String manifest(Activity activity) {
        return activity.getSharedPreferences("settings", Activity.MODE_PRIVATE).getString("update_manifest", "");
    }

    static void setRepo(Activity activity, String repo) {
        activity.getSharedPreferences("settings", Activity.MODE_PRIVATE).edit().putString("update_repo", repo.trim()).apply();
    }

    static void check(Activity activity, Callback callback) {
        String repo = repo(activity);
        String manifest = activity.getSharedPreferences("settings", Activity.MODE_PRIVATE).getString("update_manifest", "");
        Thread worker = new Thread(() -> {
            try {
                Log.i(TAG, "JuYiUpdate phase: query start repo=" + repo + " manifest=" + manifest);
                Release latest = (manifest == null || manifest.isBlank())
                    ? fetchLatest(repo) : fetchManifest(manifest);
                int current = currentCode(activity);
                if (latest == null) {
                    deliver(callback, "未找到 " + repo + " 的 Release（请先在 GitHub 发布）。", null);
                    return;
                }
                String installedName = currentName(activity);
                boolean newer = latest.versionCode() > current
                    || (latest.versionCode() == 0 && versionToCode(latest.version()) > versionToCode(installedName));
                if (!newer) {
                    Log.i(TAG, "JuYiUpdate phase: already latest " + installedName);
                deliver(callback, "已是最新版本 " + installedName, null);
                    return;
                }
                Log.i(TAG, "JuYiUpdate phase: found " + latest.version() + " code=" + latest.versionCode() + " size=" + latest.size());
                deliver(callback, "发现新版本 " + latest.version() + "（" + formatSize(latest.size()) + "）\n"
                    + (latest.notes() == null || latest.notes().isBlank() ? "" : latest.notes() + "\n")
                    + "正在下载…", latest);
                install(activity, latest, callback);
            } catch (Exception e) {
                Log.w(TAG, "check failed", e);
                deliver(callback, "检查更新失败：" + e.getMessage(), null);
            }
        }, "JuYiUpdate");
        worker.setDaemon(true);
        worker.start();
    }

    private static Release fetchManifest(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", "Juyi-Android/1.1");
        int code = conn.getResponseCode();
        if (code != 200) {
            conn.disconnect();
            throw new IllegalStateException("更新服务返回 " + code);
        }
        JSONObject json;
        try (InputStream in = conn.getInputStream()) {
            json = new JSONObject(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        } finally {
            conn.disconnect();
        }
        String apkUrl = json.optString("apkUrl", "");
        if (apkUrl.isEmpty()) throw new IllegalStateException("更新清单缺少 apkUrl");
        return new Release(json.optString("versionName", ""), json.optInt("versionCode", 0), apkUrl,
            json.optString("sha256", ""), json.optLong("size", 0), json.optString("notes", ""));
    }

    private static Release fetchLatest(String repo) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL("https://api.github.com/repos/" + repo + "/releases/latest").openConnection();
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", "Juyi-Android/1.1");
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        int code = conn.getResponseCode();
        if (code != 200) {
            conn.disconnect();
            throw new IllegalStateException("GitHub 返回 " + code + "（仓库或 Release 不存在）");
        }
        JSONObject json;
        try (InputStream in = conn.getInputStream()) {
            json = new JSONObject(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        } finally {
            conn.disconnect();
        }
        String tag = json.optString("tag_name", "");
        String body = json.optString("body", "");
        int versionCode = parseCode(body, tag);
        String apkUrl = "", sha256 = "";
        long size = 0;
        JSONArray assets = json.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                String name = asset.optString("name", "");
                if (!name.toLowerCase(Locale.ROOT).endsWith(".apk")) continue;
                apkUrl = asset.optString("browser_download_url", "");
                size = asset.optLong("size", 0);
                String digest = asset.optString("digest", "");
                if (digest.startsWith("sha256:")) sha256 = digest.substring(7);
                break;
            }
        }
        if (apkUrl.isEmpty()) return null;
        return new Release(tag.isEmpty() ? versionCode + "" : tag, versionCode, apkUrl, sha256, size, body);
    }

    private static void install(Activity activity, Release release, Callback callback) throws Exception {
        boolean canInstall = Build.VERSION.SDK_INT < 26 || activity.getPackageManager().canRequestPackageInstalls();
        if (!canInstall) {
            deliver(callback, "已下载新版本，但系统需要你允许「安装未知应用」：\n请在接下来的设置页允许聚驿安装应用，然后返回点「检查更新」完成安装。", release);
            MAIN.post(() -> openInstallPermissionSettings(activity));
            return;
        }
        File dir = new File(activity.getCacheDir(), "update");
        dir.mkdirs();
        File apk = new File(dir, "juyi-update.apk");
        Log.i(TAG, "JuYiUpdate phase: download start -> " + release.apkUrl());
        HttpURLConnection conn = (HttpURLConnection) new URL(release.apkUrl()).openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(60000);
        conn.setRequestProperty("User-Agent", "Juyi-Android/1.1");
        int code = conn.getResponseCode();
        if (code != 200) throw new IllegalStateException("下载返回 " + code);
        long total = conn.getContentLengthLong();
        long written = 0;
        try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(apk)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                written += n;
                if (total > 0 && written % (4 * 1024 * 1024) < buf.length) {
                    deliver(callback, "正在下载新版本 " + release.version() + " … " + (written * 100 / total) + "%", release);
                }
            }
        } finally {
            conn.disconnect();
        }

        Log.i(TAG, "JuYiUpdate phase: downloaded bytes=" + written);
        if (written < 100_000) throw new IllegalStateException("下载文件过小");
        if (!release.sha256().isEmpty()) {
            String actual = sha256(apk);
            if (!actual.equalsIgnoreCase(release.sha256())) {
                apk.delete();
                throw new IllegalStateException("SHA-256 校验失败，已放弃安装");
            }
        }
        var info = activity.getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_ACTIVITIES);
        if (info == null || !activity.getPackageName().equals(info.packageName) || info.versionCode <= currentCode(activity)) {
            apk.delete();
            throw new IllegalStateException("安装包校验失败（包名或版本不匹配）");
        }
        Log.i(TAG, "JuYiUpdate phase: verified, launching installer");
        deliver(callback, "下载完成，正在打开安装器…", release);
        MAIN.post(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW);
                intent.setType("application/vnd.android.package-archive");
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                intent.setData(FileProvider.getUriForFile(activity, activity.getPackageName() + ".fileprovider", apk));
                activity.startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(activity, "调起安装器失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private static void openInstallPermissionSettings(Activity activity) {
        try {
            activity.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                android.net.Uri.parse("package:" + activity.getPackageName())));
        } catch (Exception ignored) {
            activity.startActivity(new Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS));
        }
    }

    private static void deliver(Callback callback, String message, Release release) {
        MAIN.post(() -> callback.onResult(message, release));
    }

    private static int currentCode(Activity activity) {
        try { return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionCode; }
        catch (Exception e) { return 0; }
    }

    private static String currentName(Activity activity) {
        try { return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName; }
        catch (Exception e) { return ""; }
    }

    private static int parseCode(String body, String tag) {
        Matcher m = Pattern.compile("versionCode\\s*[:=]\\s*(\\d+)", Pattern.CASE_INSENSITIVE).matcher(body);
        if (m.find()) return Integer.parseInt(m.group(1));
        return versionToCode(tag);
    }

    private static int versionToCode(String version) {
        Matcher m = Pattern.compile("v?(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?").matcher(version == null ? "" : version.trim());
        if (!m.find()) return 0;
        int major = parseInt(m.group(1)), minor = parseInt(m.group(2)), patch = parseInt(m.group(3));
        return major * 10000 + minor * 100 + patch;
    }

    private static int parseInt(String s) { return s == null ? 0 : Integer.parseInt(s); }



    private static String formatSize(long bytes) {
        return bytes <= 0 ? "" : String.format(Locale.CHINA, "%.1f MB", bytes / 1024.0 / 1024.0);
    }

    private static String sha256(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new java.io.FileInputStream(file)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }
}
