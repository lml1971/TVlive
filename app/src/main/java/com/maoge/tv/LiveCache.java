package com.maoge.tv;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 直播分组磁盘缓存。
 * 脚本/配置直播首次加载要跑脚本或解析远程列表，开机等待明显；
 * 先播上次缓存的分组，再后台刷新，可把出图时间压到起播缓冲级别。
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

    /** 模式 + 脚本地址共同作为 key，换源或换脚本后旧缓存自动失效。 */
    private static String key(Context c) {
        return Prefs.liveMode(c) + "|" + Prefs.liveScript(c);
    }

    static List<LiveGroup> load(Context c) {
        File f = new File(c.getFilesDir(), FILE);
        if (!f.exists()) return null;
        // 超过 7 天的缓存地址大概率已失效，直接走正常加载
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
            JSONArray gs = root.optJSONArray("groups");
            if (gs == null) return null;
            List<LiveGroup> out = new ArrayList<>();
            for (int i = 0; i < gs.length(); i++) {
                JSONObject g = gs.optJSONObject(i);
                if (g == null) continue;
                LiveGroup group = new LiveGroup(g.optString("name"));
                JSONArray cs = g.optJSONArray("channels");
                if (cs != null) {
                    for (int j = 0; j < cs.length(); j++) {
                        JSONObject ch = cs.optJSONObject(j);
                        if (ch == null) continue;
                        Channel channel = new Channel(ch.optString("name"), group.name);
                        JSONArray us = ch.optJSONArray("urls");
                        if (us != null) {
                            for (int k = 0; k < us.length(); k++) channel.addUrl(us.optString(k));
                        }
                        if (!channel.urls.isEmpty()) group.channels.add(channel);
                    }
                }
                out.add(group);
            }
            return out.isEmpty() ? null : out;
        } catch (Throwable e) {
            Log.w(TAG, "read cache failed: " + e);
            return null;
        }
    }

    static void save(Context c, List<LiveGroup> groups) {
        if (groups == null || groups.isEmpty()) return;
        final String key = key(c);
        final Context app = c.getApplicationContext();
        IO.execute(() -> {
            try {
                JSONArray gs = new JSONArray();
                for (LiveGroup group : groups) {
                    JSONObject g = new JSONObject();
                    g.put("name", group.name);
                    JSONArray cs = new JSONArray();
                    for (Channel channel : group.channels) {
                        JSONObject ch = new JSONObject();
                        ch.put("name", channel.name);
                        JSONArray us = new JSONArray();
                        for (String url : channel.urls) us.put(url);
                        ch.put("urls", us);
                        cs.put(ch);
                    }
                    g.put("channels", cs);
                    gs.put(g);
                }
                JSONObject root = new JSONObject();
                root.put("key", key);
                root.put("time", System.currentTimeMillis());
                root.put("groups", gs);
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

    static void clear(Context c) {
        new File(c.getFilesDir(), FILE).delete();
    }
}
