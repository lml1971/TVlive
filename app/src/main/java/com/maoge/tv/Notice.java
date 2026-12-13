package com.maoge.tv;

import android.content.Context;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 顶部跑马灯内容：每次进入直播/点播页都重新拉取仓库 notice.txt，
 * 多加速线路并发竞速，谁先返回用谁；只在内存保存，不落地、不写 SharedPreferences。
 * 文件格式：
 *   interval=30   # 每轮滚动间隔秒数
 *   speed=55      # 滚动速度 dp/秒
 *   消息内容
 */
final class Notice {

    private static final String TAG = "Notice";
    private static final String RAW =
            "https://raw.githubusercontent.com/lml1971/TVlive/refs/heads/main/notice.txt";
    /** 加速线路并发竞速，直连作为最后一路。 */
    private static final String[] PREFIX = {
            "https://gh-proxy.com/",
            "https://ghfast.top/",
            "https://gh-proxy.org/",
            "https://ghproxy.net/",
            "https://mirror.ghproxy.com/",
            ""
    };
    private static final long TIMEOUT_MS = 12_000L;

    interface Callback {
        void onDone(boolean ok);
    }

    private static volatile boolean loading;
    private static final List<Callback> WAITERS = new ArrayList<>();
    private static String text = "";
    private static long intervalSec = 30;
    private static long speedDp = 55;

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

    /** 强制拉取最新内容；拉到后才回调 true，调用方再开始跑马灯。 */
    static void load(Context context, Callback cb) {
        synchronized (Notice.class) {
            if (cb != null) WAITERS.add(cb);
            if (loading) return;
            loading = true;
        }
        final long stamp = System.currentTimeMillis();
        ExecutorService pool = Executors.newFixedThreadPool(PREFIX.length);
        final CompletionService<String> cs = new ExecutorCompletionService<>(pool);
        for (final String prefix : PREFIX) {
            cs.submit(() -> {
                try {
                    return Net.getQuick(prefix + RAW + "?t=" + stamp);
                } catch (Exception e) {
                    return null;
                }
            });
        }
        new Thread(() -> {
            boolean ok = false;
            long deadline = System.currentTimeMillis() + TIMEOUT_MS;
            try {
                for (int i = 0; i < PREFIX.length; i++) {
                    long remain = deadline - System.currentTimeMillis();
                    if (remain <= 0) break;
                    Future<String> f = cs.poll(remain, TimeUnit.MILLISECONDS);
                    if (f == null) break;
                    String body = f.get();
                    if (apply(body)) {
                        ok = true;
                        break;
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "notice race failed: " + e.getMessage());
            } finally {
                pool.shutdownNow();
            }
            List<Callback> callbacks;
            synchronized (Notice.class) {
                loading = false;
                callbacks = new ArrayList<>(WAITERS);
                WAITERS.clear();
            }
            for (Callback c : callbacks) {
                try {
                    c.onDone(ok);
                } catch (Throwable ignored) {
                }
            }
        }, "notice-sync").start();
    }

    private static boolean apply(String raw) {
        if (raw == null) return false;
        String check = raw.trim();
        if (check.isEmpty() || check.startsWith("<")
                || check.toLowerCase().contains("<html")) {
            return false;
        }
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
}
