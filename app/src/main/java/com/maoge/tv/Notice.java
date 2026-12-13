package com.maoge.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * 顶部跑马灯：内容放在仓库 notice.txt 里，改文本即可生效，不需要发版。
 * 文件格式：
 *   interval=30   # 每轮滚动之间的间隔秒数
 *   speed=55      # 滚动速度 dp/秒
 *   欢迎使用茂哥影视
 *   告别广电收费，极简看电视！
 */
final class Notice {

    private static final String TAG = "Notice";
    private static final String SP = "maoge_tv";
    private static final String[] URLS = {
            "https://gh-proxy.com/https://raw.githubusercontent.com/lml1971/TVlive/refs/heads/main/notice.txt",
            "https://raw.githubusercontent.com/lml1971/TVlive/refs/heads/main/notice.txt"
    };
    private static final long TTL = 3600_000L;
    private static final String DEFAULT_TEXT = "告别广电收费，极简看电视！";

    private static volatile boolean loading;
    private static final List<Runnable> WAITERS = new ArrayList<>();
    private static String text = DEFAULT_TEXT;
    private static long intervalSec = 30;
    private static long speedDp = 55;
    private static long fetchedAt;
    private static boolean cacheRead;

    private Notice() {
    }

    static synchronized String text() {
        return text;
    }

    static synchronized long intervalMs() {
        return intervalSec * 1000L;
    }

    static synchronized long speedDp() {
        return speedDp;
    }

    /** 优先读本地缓存，超过 1 小时再后台拉取仓库文本。done 可能在任意线程回调。 */
    static void load(Context context, Runnable done) {
        final Context app = context.getApplicationContext();
        synchronized (Notice.class) {
            if (!cacheRead) readCache(app);
            if (System.currentTimeMillis() - fetchedAt < TTL && done != null) {
                done.run();
                return;
            }
            if (done != null) WAITERS.add(done);
            if (loading) return;
            loading = true;
        }
        new Thread(() -> {
            boolean ok = false;
            for (String url : URLS) {
                try {
                    ok = apply(Net.getSmart(url));
                    if (ok) break;
                } catch (Exception e) {
                    Log.w(TAG, "notice fetch failed " + url + ": " + e.getMessage());
                }
            }
            synchronized (Notice.class) {
                loading = false;
                if (ok) {
                    fetchedAt = System.currentTimeMillis();
                    saveCache(app);
                }
                List<Runnable> callbacks = new ArrayList<>(WAITERS);
                WAITERS.clear();
                for (Runnable r : callbacks) {
                    try {
                        r.run();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "notice-sync").start();
    }

    private static boolean apply(String raw) {
        if (raw == null || raw.trim().isEmpty()) return false;
        long interval = intervalSec;
        long speed = speedDp;
        StringBuilder sb = new StringBuilder();
        for (String line : raw.split("\\r?\\n")) {
            String s = line.trim();
            if (s.isEmpty() || s.startsWith("#") || s.startsWith("//")) continue;
            String low = s.toLowerCase();
            if (low.startsWith("interval=")) {
                interval = parseLong(s.substring(9), interval);
                continue;
            }
            if (low.startsWith("speed=")) {
                speed = parseLong(s.substring(6), speed);
                continue;
            }
            if (low.startsWith("间隔=")) {
                interval = parseLong(s.substring(3), interval);
                continue;
            }
            if (low.startsWith("速度=")) {
                speed = parseLong(s.substring(3), speed);
                continue;
            }
            if (sb.length() > 0) sb.append("    ·    ");
            sb.append(s);
        }
        if (sb.length() == 0) return false;
        synchronized (Notice.class) {
            text = sb.toString();
            intervalSec = Math.max(5, Math.min(600, interval));
            speedDp = Math.max(20, Math.min(200, speed));
        }
        return true;
    }

    private static long parseLong(String s, long def) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    private static void readCache(Context c) {
        cacheRead = true;
        SharedPreferences p = sp(c);
        text = p.getString("notice_text", DEFAULT_TEXT);
        if (text == null || text.trim().isEmpty()) text = DEFAULT_TEXT;
        intervalSec = Math.max(5, Math.min(600, p.getLong("notice_interval", 30)));
        speedDp = Math.max(20, Math.min(200, p.getLong("notice_speed", 55)));
        fetchedAt = p.getLong("notice_at", 0);
    }

    private static void saveCache(Context c) {
        sp(c).edit()
                .putString("notice_text", text)
                .putLong("notice_interval", intervalSec)
                .putLong("notice_speed", speedDp)
                .putLong("notice_at", fetchedAt)
                .apply();
    }
}
