package com.maoge.tv;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 直播磁盘缓存：只缓存远程脚本源码，避免每次启动重复下载脚本。
 * 频道列表和播放地址一律不缓存，避免用旧地址起播导致失败。
 */
final class LiveCache {

    private static final String TAG = "LiveCache";
    private static final String FILE = "live_script.json";
    /** 旧版列表缓存，启动时清理。 */
    private static final String LEGACY = "live_cache.json";
    /** 脚本源码有效期，过期后重新下载；下载失败仍可用旧源码执行。 */
    private static final long TTL = 6L * 3600 * 1000;

    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "live-cache");
        t.setDaemon(true);
        return t;
    });

    private LiveCache() {
    }

    /** 删除旧版“播放列表”缓存，它会导致用过期地址起播。 */
    static void clearLegacy(Context c) {
        try {
            File f = new File(c.getFilesDir(), LEGACY);
            if (f.exists() && !f.delete()) Log.w(TAG, "delete legacy cache failed");
        } catch (Throwable e) {
            Log.w(TAG, "delete legacy cache failed: " + e);
        }
    }

    /** 设置页“清空缓存”：脚本源码与旧列表缓存一起清掉。 */
    static void clear(Context c) {
        clearLegacy(c);
        try {
            File f = new File(c.getFilesDir(), FILE);
            if (f.exists()) f.delete();
        } catch (Throwable e) {
            Log.w(TAG, "clear script cache failed: " + e);
        }
    }

    /** 未过期的脚本源码；没有则返回 null。 */
    static String code(Context c, String url) {
        return read(c, url, true);
    }

    /** 任意时间的脚本源码，网络失败时兜底。 */
    static String anyCode(Context c, String url) {
        return read(c, url, false);
    }

    private static String read(Context c, String url, boolean checkTtl) {
        if (url == null || url.trim().isEmpty()) return null;
        File f = new File(c.getFilesDir(), FILE);
        if (!f.exists()) return null;
        try {
            byte[] data = new byte[(int) f.length()];
            try (InputStream in = new FileInputStream(f)) {
                int off = 0;
                while (off < data.length) {
                    int n = in.read(data, off, data.length - off);
                    if (n < 0) break;
                    off += n;
                }
            }
            JSONObject root = new JSONObject(new String(data, StandardCharsets.UTF_8));
            if (!url.equals(root.optString("url"))) return null;
            if (checkTtl && System.currentTimeMillis() - root.optLong("time") > TTL) return null;
            String code = root.optString("code", "");
            return code.trim().isEmpty() ? null : code;
        } catch (Throwable e) {
            Log.w(TAG, "read script cache failed: " + e);
            return null;
        }
    }

    static void saveCode(Context c, String url, String code) {
        if (url == null || url.trim().isEmpty()) return;
        if (code == null || code.trim().isEmpty()) return;
        final String u = url;
        final String src = code;
        final Context app = c.getApplicationContext();
        IO.execute(() -> {
            try {
                JSONObject root = new JSONObject();
                root.put("url", u);
                root.put("time", System.currentTimeMillis());
                root.put("code", src);
                byte[] bytes = root.toString().getBytes(StandardCharsets.UTF_8);

                File f = new File(app.getFilesDir(), FILE);
                File tmp = new File(app.getFilesDir(), FILE + ".tmp");
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(bytes);
                }
                if (!tmp.renameTo(f)) {
                    try (FileOutputStream out = new FileOutputStream(f)) {
                        out.write(bytes);
                    }
                    tmp.delete();
                }
            } catch (Throwable e) {
                Log.w(TAG, "write script cache failed: " + e);
            }
        });
    }
}
