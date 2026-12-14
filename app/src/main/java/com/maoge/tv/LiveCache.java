package com.maoge.tv;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 直播磁盘缓存：只缓存「播放列表原文」，不缓存解析后的节目。
 * 开机用与在线加载相同的 LiveParser 重新解析，避免把旧地址当成已解析结果直接播放；
 * 脚本直播的脚本执行结果就是 m3u/txt，缓存它可省掉脚本执行等待。
 */
final class LiveCache {

    private static final String TAG = "LiveCache";
    private static final String FILE = "live_cache.json";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "live-cache");
        t.setDaemon(true);
        return t;
    });

    private LiveCache() {
    }

    /** 模式 + 接口序号 + 接口列表共同作为 key，换源或增删接口后旧缓存自动失效。 */
    private static String key(Context c) {
        String mode = Prefs.liveMode(c);
        return mode + ":" + Prefs.liveSourceIndex(c, mode)
                + "|" + Prefs.liveScripts(c)
                + "|" + Prefs.liveUrls(c)
                + "|" + Prefs.vodUrls(c)
                + "|" + Prefs.lastVodLine(c);
    }

    static String loadText(Context c) {
        File f = new File(c.getFilesDir(), FILE);
        if (!f.exists()) return null;
        // 超过 7 天的列表大概率已整体失效，直接走正常加载
        if (System.currentTimeMillis() - f.lastModified() > 7L * 24 * 3600 * 1000) return null;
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
            if (!key(c).equals(root.optString("key"))) return null;
            String list = root.optString("list");
            return list == null || list.trim().isEmpty() ? null : list;
        } catch (Throwable e) {
            Log.w(TAG, "read cache failed: " + e);
            return null;
        }
    }

    static void saveText(Context c, String list) {
        if (list == null || list.trim().isEmpty()) return;
        final String key = key(c);
        final Context app = c.getApplicationContext();
        IO.execute(() -> {
            try {
                JSONObject root = new JSONObject();
                root.put("key", key);
                root.put("time", System.currentTimeMillis());
                root.put("list", list);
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
                Log.w(TAG, "write cache failed: " + e);
            }
        });
    }

    /** 把频道列表序列化成标准 m3u 原文，供下次开机重新解析。 */
    static String toText(List<LiveGroup> groups) {
        if (groups == null || groups.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("#EXTM3U\n");
        for (LiveGroup g : groups) {
            for (Channel c : g.channels) {
                for (String url : c.urls) {
                    if (url == null || url.trim().isEmpty()) continue;
                    sb.append("#EXTINF:-1 tvg-name=\"").append(escape(c.name))
                            .append("\" group-title=\"").append(escape(g.name)).append('"');
                    if (c.logo != null && !c.logo.isEmpty()) {
                        sb.append(" tvg-logo=\"").append(escape(c.logo)).append('"');
                    }
                    sb.append(',').append(c.name).append('\n');
                    sb.append(url).append('\n');
                }
            }
        }
        return sb.toString();
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("\"", "'").replace("\n", " ").replace(",", "，");
    }

    static void clear(Context c) {
        new File(c.getFilesDir(), FILE).delete();
    }
}
