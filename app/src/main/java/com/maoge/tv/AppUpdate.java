package com.maoge.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.util.Log;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * GitHub Releases 自动更新：查询最新 release，比较版本号，提示下载 APK。
 */
public final class AppUpdate {

    private static final String TAG = "AppUpdate";
    private static final String FILE_PROVIDER_AUTH = "com.maoge.tv.fileprovider";

    /** 下载中标记：避免界面重建后重复弹更新框、打断正在进行的下载。 */
    private static volatile boolean downloading;

    private AppUpdate() {}

    /**
     * 检查更新。manual=false 时受「自动更新」开关控制，默认关闭；
     * manual=true（设置页手动点检查更新）始终执行，并在无更新/失败时给出提示。
     */
    public static void check(Activity activity, boolean manual) {
        if (activity == null) return;
        if (!manual && !Prefs.autoUpdate(activity)) return;
        if (downloading) {
            if (manual) Util.toast(activity, "正在下载更新，请稍候");
            return;
        }
        new Thread(() -> {
            try {
                String current = currentVersion(activity);
                JSONObject release = GhMirrors.fetchLatestRelease(activity);
                if (release == null) {
                    if (manual) toast(activity, "检查更新失败，请稍后重试");
                    return;
                }
                String tag = release.optString("tag_name", "");
                // tag_name 可能是 "v1.0.20" 或 "1.0.20"
                if (parseRunNumber(tag) <= 0 || parseRunNumber(current) <= 0) {
                    if (manual) toast(activity, "无法识别版本号");
                    return;
                }
                if (compareVersions(tag, current) <= 0) { // 已是最新
                    if (manual) toast(activity, "已是最新版本");
                    return;
                }
                String downloadUrl = findApkUrl(release);
                if (downloadUrl == null || downloadUrl.isEmpty()) {
                    if (manual) toast(activity, "未找到安装包");
                    return;
                }
                String note = release.optString("body", "");
                runOnUiThread(activity, () -> showUpdateDialog(activity, tag, downloadUrl, note));
            } catch (Exception e) {
                Log.w(TAG, "check failed: " + e.getMessage());
                if (manual) toast(activity, "检查更新失败：" + e.getMessage());
            }
        }, "app-update").start();
    }

    private static void toast(Activity activity, String msg) {
        runOnUiThread(activity, () -> Util.toast(activity, msg));
    }

    private static void showUpdateDialog(Activity activity, String tag, String url, String note) {
        new AlertDialog.Builder(activity)
                .setTitle("发现新版本 " + tag)
                .setMessage(note.isEmpty() ? "是否下载更新？" : (note.length() > 200 ? note.substring(0, 200) + "…" : note))
                .setPositiveButton("下载安装", (d, which) -> downloadAndInstall(activity, url, tag))
                .setNegativeButton("稍后", null)
                .show();
    }

    private static void downloadAndInstall(Activity activity, String url, String tag) {
        if (activity == null || activity.isFinishing()) return;
        int pad = (int) (16 * activity.getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        TextView info = new TextView(activity);
        info.setText("准备下载…");
        box.addView(info, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setIndeterminate(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = pad / 2;
        box.addView(bar, lp);

        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("下载更新 " + tag)
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("取消", (d, w) -> cancelled.set(true))
                .show();

        new Thread(() -> {
            final long[] lastUi = {0};
            downloading = true;
            try {
                File apk = downloadApk(activity, url, tag, new ProgressListener() {
                    @Override
                    public void onProgress(long done, long total, long startMs) throws IOException {
                        if (cancelled.get()) throw new CancelledException();
                        long now = System.currentTimeMillis();
                        if (done < total && now - lastUi[0] < 300) return;
                        lastUi[0] = now;
                        runOnUiThread(activity, () -> updateProgress(bar, info, done, total, startMs));
                    }

                    @Override
                    public void onAttempt(String label) {
                        runOnUiThread(activity, () -> {
                            if (dialog.isShowing()) dialog.setTitle("下载更新 " + tag + " · " + label);
                        });
                    }
                });
                runOnUiThread(activity, () -> {
                    dialog.dismiss();
                    installApk(activity, apk);
                });
            } catch (CancelledException e) {
                runOnUiThread(activity, () -> {
                    dialog.dismiss();
                    Util.toast(activity, "已取消下载");
                });
            } catch (Exception e) {
                Log.e(TAG, "download failed", e);
                final String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(activity, () -> {
                    dialog.dismiss();
                    showError(activity, msg);
                });
            } finally {
                downloading = false;
            }
        }, "apk-download").start();
    }

    private static void updateProgress(ProgressBar bar, TextView info,
                                       long done, long total, long startMs) {
        if (total > 0) {
            int pct = (int) Math.min(100, done * 100 / total);
            bar.setIndeterminate(false);
            bar.setProgress(pct);
            long sec = Math.max(1, (System.currentTimeMillis() - startMs) / 1000);
            info.setText(pct + "%   " + size(done) + " / " + size(total)
                    + "   " + size(done / sec) + "/s");
        } else {
            bar.setIndeterminate(true);
            info.setText("已下载 " + size(done));
        }
    }

    private static String size(long b) {
        if (b >= 1024L * 1024) return String.format(Locale.US, "%.1fMB", b / 1024.0 / 1024.0);
        return String.format(Locale.US, "%.0fKB", b / 1024.0);
    }

    private interface ProgressListener {
        void onProgress(long done, long total, long startMs) throws IOException;

        default void onAttempt(String label) {
        }
    }

    private static final class CancelledException extends IOException {
        CancelledException() {
            super("已取消");
        }
    }

    private static File downloadApk(Context ctx, String url, String tag,
                                    ProgressListener listener) throws IOException {
        // 使用应用内部存储，无需 WRITE_EXTERNAL_STORAGE 权限；
        // 外部存储不可用时退到内部 files/Download（FileProvider 已声明该目录），绝不放到 cache
        File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) dir = new File(ctx.getFilesDir(), "Download");
        if (!dir.exists()) dir.mkdirs();
        File apk = new File(dir, "TVlive-" + tag + ".apk");
        if (apk.exists()) {
            // 只有能正常解析的完整安装包才复用，避免把上次中断的残缺包拿去安装
            if (isValidApk(ctx, apk)) {
                listener.onProgress(apk.length(), apk.length(), System.currentTimeMillis() - 1000);
                return apk;
            }
            //noinspection ResultOfMethodCallIgnored
            apk.delete();
        }
        // 先写临时文件，校验通过后再改名为正式 APK
        File part = new File(dir, apk.getName() + ".part");

        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true)
                .build();
        // 按测速结果：最快镜像优先，其余依次，全部失败再直连原始 GitHub 地址
        java.util.List<String[]> lines = GhMirrors.downloadLines(ctx, url);
        IOException last = null;
        for (String[] line : lines) {
            listener.onAttempt(line[0]);
            try {
                downloadTo(client, line[1], part, listener);
                if (!isValidApk(ctx, part)) throw new IOException("安装包不完整");
                //noinspection ResultOfMethodCallIgnored
                if (apk.exists()) apk.delete();
                if (!part.renameTo(apk)) {
                    copyTo(part, apk);
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                }
                return apk;
            } catch (IOException e) {
                //noinspection ResultOfMethodCallIgnored
                if (part.exists()) part.delete();
                if (e instanceof CancelledException) throw e;
                last = e;
                Log.w(TAG, "download via " + line[1] + " failed: " + e.getMessage());
            }
        }
        throw last == null ? new IOException("下载失败") : last;
    }

    /** 安装包必须能被系统解析、包名匹配，且版本不低于当前，避免残缺包或降级包。 */
    private static boolean isValidApk(Context ctx, File f) {
        if (f == null || !f.exists() || f.length() < 1024 * 1024) return false;
        try {
            PackageInfo pi = ctx.getPackageManager()
                    .getPackageArchiveInfo(f.getAbsolutePath(), 0);
            if (pi == null || !ctx.getPackageName().equals(pi.packageName)) return false;
            int self = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionCode;
            return pi.versionCode >= self;
        } catch (Exception e) {
            return false;
        }
    }

    private static void copyTo(File src, File dst) throws IOException {
        try (InputStream in = new java.io.FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
        if (dst.length() != src.length()) throw new IOException("写入不完整");
    }

    private static void downloadTo(OkHttpClient client, String url, File apk,
                                   ProgressListener listener) throws IOException {
        Request req = new Request.Builder().url(url)
                .header("User-Agent", Net.UA)
                .build();
        try (Response resp = client.newCall(req).execute()) {
            if (!resp.isSuccessful()) throw new IOException("HTTP " + resp.code());
            ResponseBody body = resp.body();
            if (body == null) throw new IOException("empty body");
            long total = body.contentLength();
            // 空间不足时提前失败，避免写到 99% 才报错
            if (total > 0) {
                long usable = apk.getParentFile() == null ? 0 : apk.getParentFile().getUsableSpace();
                if (usable > 0 && usable < total + 8L * 1024 * 1024) {
                    throw new IOException("存储空间不足，请清理后再试");
                }
            }
            long done = 0;
            long startMs = System.currentTimeMillis();
            try (InputStream in = body.byteStream();
                 OutputStream out = new FileOutputStream(apk)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    done += n;
                    listener.onProgress(done, total, startMs);
                }
            }
            if (total > 0 && done != total) throw new IOException("下载不完整");
        }
    }

    private static void installApk(Activity activity, File apk) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && !activity.getPackageManager().canRequestPackageInstalls()) {
                // 跳转到"允许安装未知应用"设置页
                try {
                    Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                    intent.setData(Uri.parse("package:" + activity.getPackageName()));
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    activity.startActivity(intent);
                    Util.toast(activity, "请允许安装，然后重新点击下载");
                } catch (Exception e) {
                    Util.toast(activity, "请到系统设置中允许安装未知应用后重试");
                }
                return;
            }

            Uri apkUri;
            // 用 application context：即使下载期间界面被重建/销毁，也能继续拉起安装
            Context app = activity.getApplicationContext();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                apkUri = FileProvider.getUriForFile(app, FILE_PROVIDER_AUTH, apk);
            } else {
                apkUri = Uri.fromFile(apk);
            }
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            if (intent.resolveActivity(activity.getPackageManager()) == null) {
                // 部分电视盒子没有 ACTION_VIEW 的安装器，尝试旧式动作
                intent = new Intent(Intent.ACTION_INSTALL_PACKAGE);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                intent.setData(apkUri);
                if (intent.resolveActivity(activity.getPackageManager()) == null) {
                    throw new IllegalStateException("未找到系统安装程序");
                }
            }
            app.startActivity(intent);
        } catch (Exception e) {
            // 安装器启动失败时不能把异常抛到主线程，否则整个应用会退出
            Log.e(TAG, "install failed", e);
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            Util.toast(activity, "无法启动安装：" + msg + "，安装包已保存，可用文件管理器打开");
        }
    }

    /** 下载失败时弹出可读的错误框，而不是一闪而过的 toast，避免用户以为"更新自己退出了"。 */
    private static void showError(Activity activity, String msg) {
        if (activity == null || activity.isFinishing()) return;
        try {
            new AlertDialog.Builder(activity)
                    .setTitle("更新未完成")
                    .setMessage(msg + "\n\n请稍后重试；若多次失败，可到 GitHub 发布页手动下载。")
                    .setPositiveButton("知道了", null)
                    .show();
        } catch (Exception e) {
            Util.toast(activity, "更新失败：" + msg);
        }
    }

    private static String findApkUrl(JSONObject release) {
        JSONArray assets = release.optJSONArray("assets");
        if (assets == null) return null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a == null) continue;
            String name = a.optString("name", "");
            if (name.endsWith(".apk")) {
                return a.optString("browser_download_url", "");
            }
        }
        // 兜底：取第一个 asset
        if (assets.length() > 0) {
            JSONObject a = assets.optJSONObject(0);
            return a == null ? null : a.optString("browser_download_url", "");
        }
        return null;
    }

    /** 按主、次、修订号逐段比较，避免把 v2.1.1 误判为低于 v2.0.123。 */
    private static int compareVersions(String left, String right) {
        String[] a = left == null ? new String[0] : left.replace("v", "").trim().split("\\.");
        String[] b = right == null ? new String[0] : right.replace("v", "").trim().split("\\.");
        int count = Math.max(a.length, b.length);
        for (int i = 0; i < count; i++) {
            int av = i < a.length ? versionPart(a[i]) : 0;
            int bv = i < b.length ? versionPart(b[i]) : 0;
            if (av != bv) return Integer.compare(av, bv);
        }
        return 0;
    }

    private static int versionPart(String value) {
        String digits = value == null ? "" : value.replaceAll("[^0-9].*$", "");
        if (digits.isEmpty()) return 0;
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    /** 从类似 "v2.1.1" 或 "2.1.1" 中提取第三段，用于校验版本格式。 */
    private static int parseRunNumber(String version) {
        if (version == null) return 0;
        String v = version.replace("v", "").trim();
        String[] parts = v.split("\\.");
        if (parts.length >= 3) {
            try { return Integer.parseInt(parts[2]); } catch (Exception ignored) {}
        }
        return 0;
    }

    private static String currentVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName == null ? "" : pi.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    private static void runOnUiThread(Activity activity, Runnable r) {
        if (activity == null) return;
        activity.runOnUiThread(r);
    }
}
