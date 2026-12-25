package com.maoge.tv;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * akiralereal/iptv 本机服务：首次按需下载 Node 运行时和服务端，之后从磁盘启动。
 * APK 只含 Java 启动器；运行时、服务端和频道数据均在 filesDir 下，不进入安装包。
 */
final class IptvServer {

    static final String MODE = "iptv";
    static final String LABEL = "聚合直播源（本机服务）";
    private static final String PLAYLIST = "http://127.0.0.1:1905/interface.m3u";
    private static final String STATUS = "http://127.0.0.1:1905/api/system-config";
    private static final String RAW_PACKAGE =
            "https://raw.githubusercontent.com/akiralereal/iptv/main/package.json";
    private static final String TAG = "IptvServer";
    private static final Object INSTALL_LOCK = new Object();
    private static final AtomicBoolean AUTO_CHECK_RUNNING = new AtomicBoolean();
    private static final long DAY_MS = 24L * 60 * 60 * 1000;
    private static final long RESTART_SAFE_MS = 10L * 60 * 1000;
    private static final int RANGE_THREADS = 4;

    /** 下载阶段 current/total 均为真实字节数；total <= 0 表示服务端未提供总长度。 */
    interface ProgressListener {
        void onProgress(String stage, long current, long total);

        void onDone();
    }

    private IptvServer() {
    }

    static File runtimeDir(Context c) {
        return new File(c.getFilesDir(), "iptv-runtime");
    }

    static File codeDir(Context c) {
        return new File(c.getFilesDir(), "iptv-server");
    }

    static File dataDir(Context c) {
        return new File(c.getFilesDir(), "iptv-data");
    }

    /** 在后台线程调用；只有用户选中该源才会进入首次安装流程。 */
    static List<LiveGroup> loadGroups(Context context) throws Exception {
        return loadGroups(context, null);
    }

    static List<LiveGroup> loadGroups(Context context, ProgressListener listener) throws Exception {
        Context app = context.getApplicationContext();
        boolean firstInstall = !isInstalled(app);
        synchronized (INSTALL_LOCK) {
            ensureCompatible();
            if (!isInstalled(app)) {
                install(app, listener);
            } else {
                // 待更新包只能在服务停止、且下次启动前安装，运行中仅下载不替换。
                installPendingIfSafe(app, listener);
                updateIfNeeded(app, listener);
                installPendingIfSafe(app, listener);
            }
            app.getSharedPreferences("iptv_server", Context.MODE_PRIVATE).edit()
                    .putLong("last_start", System.currentTimeMillis()).apply();
            app.startService(new Intent(app, IptvNodeService.class));
        }
        done(listener);

        // 上次成功解析的频道列表：服务还在抓源时先用它把分组显示出来。
        File cache = new File(app.getFilesDir(), "iptv-playlist.m3u");
        if (!firstInstall && cache.isFile()) {
            try {
                List<LiveGroup> cached = LiveParser.parse(readSmall(cache), PLAYLIST);
                if (!cached.isEmpty()) {
                    // 先出分组，频道列表在后台刷新，下次进入即为最新。
                    new Thread(() -> refreshCache(cache), "iptv-cache").start();
                    return cached;
                }
            } catch (Exception ignored) {
            }
        }
        long wait = firstInstall ? 240_000L : 60_000L;
        long deadline = System.currentTimeMillis() + wait;
        Exception last = null;
        while (System.currentTimeMillis() < deadline) {
            try {
                String text = Net.getQuick(PLAYLIST);
                List<LiveGroup> groups = LiveParser.parse(text, PLAYLIST);
                if (!groups.isEmpty()) {
                    writeSmall(cache, text);
                    return groups;
                }
                last = new IOException("服务端正在首次更新频道");
            } catch (Exception e) {
                last = e;
            }
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        try {
            List<LiveGroup> cached = LiveParser.parse(readSmall(cache), PLAYLIST);
            if (!cached.isEmpty()) return cached;
        } catch (Exception ignored) {
        }
        String detail = readSmall(new File(app.getFilesDir(), "iptv-node-error.txt"));
        if (!detail.isEmpty()) throw new IOException("聚合服务启动失败：" + detail);
        throw new IOException("聚合服务已启动，正在后台更新频道，请稍后重试"
                + (last == null || last.getMessage() == null ? "" : "（" + last.getMessage() + "）"));
    }

    /** 后台刷新频道列表缓存，供下次进入立即显示。 */
    private static void refreshCache(File cache) {
        try {
            for (int i = 0; i < 30; i++) {
                try {
                    String text = Net.getQuick(PLAYLIST);
                    if (!LiveParser.parse(text, PLAYLIST).isEmpty()) {
                        writeSmall(cache, text);
                        return;
                    }
                } catch (Exception ignored) {
                }
                Thread.sleep(3000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static boolean isInstalled(Context app) {
        File runtime = runtimeDir(app);
        return new File(runtime, ".ready").isFile()
                && new File(runtime, "libc++_shared.so").isFile()
                && new File(runtime, "libnode.so").isFile()
                && new File(runtime, "libnodejs-bridge.so").isFile()
                && new File(codeDir(app), "bootstrap.mjs").isFile()
                && new File(codeDir(app), "app.js").isFile();
    }

    /** 主进程启动时调用；未手动安装过的设备不会发起任何安装或更新下载。 */
    static void checkForUpdatesOnStartup(Context context) {
        Context app = context.getApplicationContext();
        if (!isInstalled(app) || !AUTO_CHECK_RUNNING.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                synchronized (INSTALL_LOCK) {
                    if (!isInstalled(app)) return;
                    installPendingIfSafe(app, null);
                    updateIfNeeded(app, null);
                    installPendingIfSafe(app, null);
                }
            } catch (Throwable t) {
                Log.w(TAG, "startup update check skipped: " + t);
            } finally {
                AUTO_CHECK_RUNNING.set(false);
            }
        }, "iptv-update-check").start();
    }

    private static void ensureCompatible() throws IOException {
        if (Build.VERSION.SDK_INT < 24) throw new IOException("本机服务需要 Android 7.0 及以上");
        if (abi().isEmpty()) throw new IOException("本机服务暂只支持 ARM32 / ARM64 设备");
        try {
            long page = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE);
            if (page > 4096) throw new IOException("当前设备的 16KB 内存页与 Node 运行时不兼容");
        } catch (IOException e) {
            throw e;
        } catch (Throwable ignored) {
            // 取不到页大小时继续尝试，由独立服务进程隔离原生异常。
        }
    }

    private static String abi() {
        for (String abi : Build.SUPPORTED_ABIS) {
            if ("arm64-v8a".equals(abi)) return abi;
        }
        for (String abi : Build.SUPPORTED_ABIS) {
            if ("armeabi-v7a".equals(abi)) return abi;
        }
        return "";
    }

    // ---------------- 首次安装 ----------------

    private static void install(Context app, ProgressListener listener) throws Exception {
        progress(listener, "正在下载服务端");
        String abi = abi();
        String asset = "https://github.com/joelee7928/ysp-tv/releases/download/v2.0.5/"
                + "YSP-TV-v2.0.5-" + abi + ".apk";
        File apk = new File(app.getFilesDir(), "iptv-runtime.apk");
        download(app, asset, apk, 210L * 1024 * 1024, listener, "正在下载服务端");

        progress(listener, "正在安装服务端");
        File runtime = runtimeDir(app);
        File code = codeDir(app);
        delete(runtime);
        delete(code);
        if (!runtime.mkdirs() || !code.mkdirs()) throw new IOException("无法创建服务目录");

        File serverZip = new File(app.getFilesDir(), "iptv-server.zip");
        try (ZipFile zip = new ZipFile(apk)) {
            extractEntry(zip, "lib/" + abi + "/libnode.so", new File(runtime, "libnode.so"));
            extractEntry(zip, "lib/" + abi + "/libnodejs-bridge.so",
                    new File(runtime, "libnodejs-bridge.so"));
            extractEntry(zip, "lib/" + abi + "/libc++_shared.so",
                    new File(runtime, "libc++_shared.so"));
            extractEntry(zip, "assets/iptv.zip", serverZip);
        }
        try (InputStream in = new FileInputStream(serverZip)) {
            unzip(in, code);
        }
        if (!new File(code, "app.js").isFile() || !new File(code, "bootstrap.mjs").isFile()) {
            throw new IOException("服务端包不完整");
        }
        for (File f : runtime.listFiles()) {
            if (f.getName().endsWith(".so")) {
                f.setReadable(true, false);
                f.setExecutable(true, false);
                f.setWritable(false, false); // Android 14 要求只读的动态代码文件
            }
        }
        writeSmall(new File(runtime, ".ready"), "ysp-v2.0.5-" + abi);
        app.getSharedPreferences("iptv_server", Context.MODE_PRIVATE).edit()
                .putLong("last_check", System.currentTimeMillis()).apply();
        clearPending(app);
        serverZip.delete();
        apk.delete();
        Log.i(TAG, "IPTV runtime and server installed");
    }

    private static void extractEntry(ZipFile zip, String name, File dst) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) throw new IOException("下载包缺少 " + name);
        extractEntry(zip, entry, dst);
    }

    private static void extractEntry(ZipFile zip, ZipEntry entry, File dst) throws IOException {
        try (InputStream in = zip.getInputStream(entry); OutputStream out = new FileOutputStream(dst)) {
            copy(in, out);
        }
    }

    // ---------------- 服务端更新 ----------------

    /** 调用方持有 INSTALL_LOCK；每天最多查询一次，运行中下载的包留待冷启动安装。 */
    private static void updateIfNeeded(Context app, ProgressListener listener) {
        SharedPreferences sp = app.getSharedPreferences("iptv_server", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (now - sp.getLong("last_check", 0) < DAY_MS) return;
        progress(listener, "正在检查服务端升级");
        sp.edit().putLong("last_check", now).apply();
        try {
            String remoteText = GhMirrors.fetchRawText(app, RAW_PACKAGE);
            if (remoteText == null || remoteText.trim().isEmpty()) return;
            JSONObject remote = new JSONObject(remoteText);
            String latest = remote.optString("version", "");
            File code = codeDir(app);
            JSONObject local = new JSONObject(readSmall(new File(code, "package.json")));
            String current = local.optString("version", "");
            if (latest.isEmpty() || !newer(latest, current)) return;
            // 依赖变化时不能简单保留旧 node_modules，继续使用可运行的旧版。
            if (!sameDependencies(local.optJSONObject("dependencies"),
                    remote.optJSONObject("dependencies"))) {
                Log.w(TAG, "server dependencies changed, keep working version " + current);
                return;
            }
            File zip = pendingUpdate(app);
            if (latest.equals(sp.getString("pending_version", "")) && zip.isFile()) {
                installPendingIfSafe(app, listener);
                return;
            }
            String url = "https://github.com/akiralereal/iptv/archive/refs/tags/v" + latest + ".zip";
            download(app, url, zip, 210L * 1024 * 1024, listener, "正在升级服务端");
            sp.edit().putString("pending_version", latest).apply();
            Log.i(TAG, "IPTV server update downloaded " + current + " -> " + latest);
            installPendingIfSafe(app, listener);
        } catch (Throwable t) {
            Log.w(TAG, "server update skipped: " + t);
        }
    }

    private static File pendingUpdate(Context app) {
        return new File(app.getFilesDir(), "iptv-update.zip");
    }

    private static boolean canReplaceNow(Context app) {
        long lastStart = app.getSharedPreferences("iptv_server", Context.MODE_PRIVATE)
                .getLong("last_start", 0);
        return System.currentTimeMillis() - lastStart > RESTART_SAFE_MS && !alive(app);
    }

    private static void installPendingIfSafe(Context app, ProgressListener listener) {
        File zip = pendingUpdate(app);
        if (!zip.isFile() || !canReplaceNow(app)) return;
        SharedPreferences sp = app.getSharedPreferences("iptv_server", Context.MODE_PRIVATE);
        String latest = sp.getString("pending_version", "");
        if (latest == null || latest.isEmpty()) {
            clearPending(app);
            return;
        }
        String current = "";
        try {
            File code = codeDir(app);
            JSONObject local = new JSONObject(readSmall(new File(code, "package.json")));
            current = local.optString("version", "");
            if (!newer(latest, current)) {
                clearPending(app);
                return;
            }
            replaceServer(app, code, zip, listener);
            clearPending(app);
            Log.i(TAG, "IPTV server updated " + current + " -> " + latest);
        } catch (Throwable t) {
            // 损坏或无法安装的待更新包不反复阻塞旧版服务启动，次日再重新检查。
            clearPending(app);
            Log.w(TAG, "pending server update skipped: " + t);
        }
    }

    private static void clearPending(Context app) {
        pendingUpdate(app).delete();
        app.getSharedPreferences("iptv_server", Context.MODE_PRIVATE).edit()
                .remove("pending_version").apply();
    }

    private static void replaceServer(Context app, File code, File zip,
                                      ProgressListener listener) throws Exception {

        File temp = new File(app.getFilesDir(), "iptv-update");
        delete(temp);
        if (!temp.mkdirs()) throw new IOException("无法创建更新目录");
        try (InputStream in = new FileInputStream(zip)) {
            unzip(in, temp);
        }
        File[] children = temp.listFiles();
        if (children == null || children.length != 1 || !children[0].isDirectory()) {
            throw new IOException("更新包目录异常");
        }
        File src = children[0];
        if (!new File(src, "app.js").isFile()) throw new IOException("更新包缺少 app.js");


        File backup = new File(app.getFilesDir(), "iptv-server-old");
        delete(backup);
        if (!code.renameTo(backup)) throw new IOException("无法备份旧服务端");
        if (!src.renameTo(code)) {
            backup.renameTo(code);
            throw new IOException("无法替换服务端");
        }
        File modules = new File(backup, "node_modules");
        if (modules.isDirectory()) modules.renameTo(new File(code, "node_modules"));
        File bootstrap = new File(backup, "bootstrap.mjs");
        if (bootstrap.isFile()) {
            try (InputStream in = new FileInputStream(bootstrap);
                 OutputStream out = new FileOutputStream(new File(code, "bootstrap.mjs"))) {
                copy(in, out);
            }
        }
        delete(backup);
        delete(temp);
    }

    private static boolean sameDependencies(JSONObject a, JSONObject b) {
        if (a == null || b == null || a.length() != b.length()) return false;
        java.util.Iterator<String> it = a.keys();
        while (it.hasNext()) {
            String key = it.next();
            if (!a.optString(key, "").equals(b.optString(key, ""))) return false;
        }
        return true;
    }

    private static boolean newer(String a, String b) {
        if (b == null || b.isEmpty()) return true;
        int[] x = versionParts(a), y = versionParts(b);
        for (int i = 0; i < 3; i++) {
            if (x[i] != y[i]) return x[i] > y[i];
        }
        return false;
    }

    private static int[] versionParts(String value) {
        int[] out = new int[3];
        String v = value == null ? "" : value.trim().replaceFirst("^v", "");
        String[] parts = v.split("[.\\-]");
        for (int i = 0; i < 3 && i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i]);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    // ---------------- 下载与文件 ----------------

    private static boolean alive(Context app) {
        try {
            String text = Net.getQuick(STATUS);
            return text != null && text.trim().startsWith("{");
        } catch (Exception e) {
            return false;
        }
    }

    private static void download(Context app, String asset, File dst, long maxBytes,
                                 ProgressListener listener, String stage) throws IOException {
        IOException last = null;

        List<String[]> lines = new ArrayList<>(GhMirrors.downloadLines(app, asset));
        for (String[] line : lines) {
            File part = new File(dst.getPath() + ".part");
            try {
                downloadTo(line[1], part, maxBytes, listener, stage);
                try (ZipFile ignored = new ZipFile(part)) {
                    // 能打开 ZIP 才接收，避免把镜像错误页保存成安装包。
                }
                if (dst.exists() && !dst.delete()) throw new IOException("无法清理旧下载");
                if (!part.renameTo(dst)) throw new IOException("无法保存下载文件");
                return;
            } catch (Exception e) {
                last = e instanceof IOException ? (IOException) e : new IOException(String.valueOf(e));
                part.delete();
                Log.w(TAG, "download failed via " + line[0] + ": " + e.getMessage());
            }
        }
        throw new IOException("服务包下载失败" + (last == null ? "" : "：" + last.getMessage()), last);
    }

    private static void downloadTo(String url, File dst, long maxBytes,
                                   ProgressListener listener, String stage) throws IOException {
        OkHttpClient client = Net.player().newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(0, TimeUnit.MILLISECONDS).build();
        long rangeTotal = -1;
        Request probe = new Request.Builder().url(url)
                .header("User-Agent", Net.UA)
                .header("Accept-Encoding", "identity")
                .header("Range", "bytes=0-0").build();
        try (Response response = client.newCall(probe).execute()) {
            // 只有明确的 206 + Content-Range 总长度才启用分块，200 等响应直接回退。
            if (response.code() == 206) rangeTotal = contentRangeTotal(response, 0, 0);
        } catch (IOException e) {
            Log.w(TAG, "range probe unavailable, use single connection: " + e.getMessage());
        }
        if (rangeTotal > 0) {
            if (rangeTotal > maxBytes) throw new IOException("文件过大");
            try {
                downloadRanges(client, url, dst, rangeTotal, listener, stage);
                return;
            } catch (IOException e) {
                if (Thread.currentThread().isInterrupted()) throw e;
                Log.w(TAG, "range download failed, use single connection: " + e.getMessage());
            }
        }
        downloadSingle(client, url, dst, maxBytes, listener, stage);
    }

    private static void downloadRanges(OkHttpClient client, String url, File dst, long total,
                                       ProgressListener listener, String stage) throws IOException {
        try (RandomAccessFile output = new RandomAccessFile(dst, "rw")) {
            output.setLength(total);
        }
        int workers = (int) Math.min(RANGE_THREADS, total);
        DownloadReporter reporter = new DownloadReporter(listener, stage, total);
        reporter.start();
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        try {
            List<Callable<Void>> jobs = new ArrayList<>();
            for (int i = 0; i < workers; i++) {
                long start = total * i / workers;
                long end = total * (i + 1) / workers - 1;
                jobs.add(() -> {
                    downloadRange(client, url, dst, start, end, total, reporter);
                    return null;
                });
            }
            List<Future<Void>> futures = pool.invokeAll(jobs);
            IOException failure = null;
            for (Future<Void> future : futures) {
                try {
                    future.get();
                } catch (ExecutionException e) {
                    if (failure == null) failure = new IOException("分块下载失败", e.getCause());
                }
            }
            if (failure != null) throw failure;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("分块下载已中断", e);
        } finally {
            pool.shutdownNow();
        }
        if (dst.length() != total) throw new IOException("分块下载长度异常");
        reporter.finish();
    }

    private static void downloadRange(OkHttpClient client, String url, File dst,
                                      long start, long end, long total,
                                      DownloadReporter reporter) throws IOException {
        Request request = new Request.Builder().url(url)
                .header("User-Agent", Net.UA)
                .header("Accept-Encoding", "identity")
                .header("Range", "bytes=" + start + "-" + end).build();
        try (Response response = client.newCall(request).execute()) {
            if (response.code() != 206) throw new IOException("分块响应 HTTP " + response.code());
            if (contentRangeTotal(response, start, end) != total) {
                throw new IOException("分块 Content-Range 异常");
            }
            ResponseBody body = response.body();
            if (body == null) throw new IOException("分块内容为空");
            long expected = end - start + 1;
            if (body.contentLength() >= 0 && body.contentLength() != expected) {
                throw new IOException("分块长度异常");
            }
            try (InputStream in = body.byteStream();
                 RandomAccessFile out = new RandomAccessFile(dst, "rw")) {
                out.seek(start);
                byte[] buf = new byte[64 * 1024];
                long written = 0;
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (written + n > expected) throw new IOException("分块内容超过范围");
                    out.write(buf, 0, n);
                    written += n;
                    reporter.add(n);
                }
                if (written != expected) throw new IOException("分块下载不完整");
            }
        }
    }

    private static long contentRangeTotal(Response response, long start, long end) {
        try {
            String value = response.header("Content-Range");
            if (value == null) return -1;
            String[] parts = value.trim().split("\\s+");
            if (parts.length != 2 || !"bytes".equalsIgnoreCase(parts[0])) return -1;
            String[] rangeAndTotal = parts[1].split("/", -1);
            if (rangeAndTotal.length != 2) return -1;
            String[] bounds = rangeAndTotal[0].split("-", -1);
            if (bounds.length != 2) return -1;
            long actualStart = Long.parseLong(bounds[0]);
            long actualEnd = Long.parseLong(bounds[1]);
            long total = Long.parseLong(rangeAndTotal[1]);
            if (actualStart != start || actualEnd != end || actualEnd < actualStart
                    || total <= 0 || actualEnd >= total) return -1;
            return total;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static void downloadSingle(OkHttpClient client, String url, File dst, long maxBytes,
                                       ProgressListener listener, String stage) throws IOException {
        Request request = new Request.Builder().url(url)
                .header("User-Agent", Net.UA)
                .header("Accept-Encoding", "identity").build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) throw new IOException("HTTP " + response.code());
            ResponseBody body = response.body();
            if (body == null) throw new IOException("下载内容为空");
            long expected = body.contentLength();
            if (expected > maxBytes) throw new IOException("文件过大");
            DownloadReporter reporter = new DownloadReporter(listener, stage, expected);
            reporter.start();
            long total = 0;
            try (InputStream in = body.byteStream(); OutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > maxBytes) throw new IOException("文件超过限制");
                    out.write(buf, 0, n);
                    reporter.add(n);
                }
            }
            if (expected >= 0 && total != expected) throw new IOException("下载长度不完整");
            reporter.finish();
        }
    }

    private static final class DownloadReporter {
        private final ProgressListener listener;
        private final String stage;
        private final long total;
        private long current;
        private int lastPercent = -1;
        private long lastReportAt;

        DownloadReporter(ProgressListener listener, String stage, long total) {
            this.listener = listener;
            this.stage = stage;
            this.total = total > 0 ? total : -1;
        }

        synchronized void start() {
            lastReportAt = System.currentTimeMillis();
            lastPercent = total > 0 ? 0 : -1;
            progress(listener, stage, 0, total);
        }

        synchronized void add(int count) {
            current += count;
            int percent = total > 0 ? (int) Math.min(100, current * 100 / total) : -1;
            long now = System.currentTimeMillis();
            if (percent != lastPercent || now - lastReportAt >= 150) {
                lastPercent = percent;
                lastReportAt = now;
                progress(listener, stage, current, total);
            }
        }

        synchronized void finish() throws IOException {
            if (total > 0 && current != total) throw new IOException("下载字节数不完整");
            progress(listener, stage, current, total);
        }
    }

    private static void progress(ProgressListener listener, String stage) {
        progress(listener, stage, 0, -1);
    }

    private static void progress(ProgressListener listener, String stage, long current, long total) {
        if (listener == null) return;
        try {
            listener.onProgress(stage, current, total);
        } catch (Throwable ignored) {
        }
    }

    private static void done(ProgressListener listener) {
        if (listener == null) return;
        try {
            listener.onDone();
        } catch (Throwable ignored) {
        }
    }

    private static void unzip(InputStream input, File dst) throws IOException {
        String base = dst.getCanonicalPath() + File.separator;
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry entry;
            byte[] buf = new byte[64 * 1024];
            while ((entry = zip.getNextEntry()) != null) {
                File out = new File(dst, entry.getName().replace('\\', '/'));
                if (!out.getCanonicalPath().startsWith(base)) throw new IOException("非法压缩包路径");
                if (entry.isDirectory()) {
                    if (!out.isDirectory() && !out.mkdirs()) throw new IOException("无法创建目录");
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("无法创建目录");
                }
                try (OutputStream os = new FileOutputStream(out)) {
                    int n;
                    while ((n = zip.read(buf)) != -1) os.write(buf, 0, n);
                }
                zip.closeEntry();
            }
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
    }

    private static String readSmall(File file) {
        if (file == null || !file.isFile() || file.length() > 2 * 1024 * 1024) return "";
        try (FileInputStream in = new FileInputStream(file)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            copy(in, out);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static void writeSmall(File file, String value) throws IOException {
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void delete(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) delete(child);
        }
        file.delete();
    }
}
