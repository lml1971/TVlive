package com.maoge.tv;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * 顶部跑马灯内容：每次进入直播/点播页都重新拉取远程配置，
 * 线路策略与检查更新一致（多镜像加速竞速，谁先返回用谁）；只在内存保存。
 * 文件放在 mgcftvjh 仓库根目录，格式：
 *   interval=30   # 每轮滚动间隔秒数
 *   speed=55      # 滚动速度 dp/秒
 *   size=20       # 字号 sp（可省略，省略时沿用布局默认）
 *   color=#33FF66 # 文字颜色（可省略）
 *   消息内容
 */
final class Notice {

    /** 主文档在 mgcftvjh 仓库根目录；未部署时回退旧地址，保证跑马灯不断。 */
    private static final String[] RAW = {
            Obf.d("JTMgJlAIHx1ETyRLBCJHEVQvMiczUVFfXEJLPRFNKFwUDiEqOGcaBQEdW0kwAxc9WREOPyIyJQxaVVNSXXwIAiJdVk8iMz01RhxESkI="),
            Obf.d("JTMgJlAIHx1ETyRLBCJHEVQvMiczUVFfXEJLPRFNKFwUDiEqOGcaBQEdYng/DBUuHAtEKzR7PkZTVEEZQzIMDWRdFlUkJDF4V0pE")
    };
    interface Callback {
        void onDone(boolean ok);
    }

    private static volatile boolean loading;
    private static final List<Callback> WAITERS = new ArrayList<>();
    private static String text = "";
    private static long intervalSec = 30;
    private static long speedDp = 55;
    private static float sizeSp = 0;
    private static String colorHex = "";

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

    /** 字号（sp），<=0 表示沿用布局默认值。 */
    static synchronized float sizeSp() {
        return sizeSp;
    }

    /** 文字颜色（如 #33FF66），空串表示沿用布局默认值。 */
    static synchronized String colorHex() {
        return colorHex;
    }

    /** 强制拉取最新内容；拉到后才回调 true，调用方再开始跑马灯。 */
    static void load(Context context, Callback cb) {
        synchronized (Notice.class) {
            if (cb != null) WAITERS.add(cb);
            if (loading) return;
            loading = true;
        }
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            boolean ok = false;
            // 与检查更新一致：多镜像加速竞速，逐个文档尝试，先拿到合法内容的胜出
            for (String doc : RAW) {
                if (apply(GhMirrors.fetchRawText(app, doc))) {
                    ok = true;
                    break;
                }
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
                || check.startsWith("404")
                || check.startsWith("400")
                || check.toLowerCase().contains("<html")
                || check.toLowerCase().startsWith("not found")) {
            return false;
        }
        long interval = intervalSec;
        long speed = speedDp;
        float size = sizeSp;
        String color = colorHex;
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
            if (low.startsWith("size=")) {
                size = parseFloat(s.substring(5), size);
                continue;
            }
            if (low.startsWith("color=")) {
                color = s.substring(6).trim();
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
            if (low.startsWith("字号=") || low.startsWith("字体=")) {
                size = parseFloat(s.substring(3), size);
                continue;
            }
            if (low.startsWith("颜色=")) {
                color = s.substring(3).trim();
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
            sizeSp = size <= 0 ? 0 : Math.max(10, Math.min(64, size));
            colorHex = normalizeColor(color);
        }
        return true;
    }

    /** 只接受 #RGB / #RRGGBB 形式，其余忽略，避免脏配置把文字弄成透明。 */
    private static String normalizeColor(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.matches("#([0-9a-fA-F]{6}|[0-9a-fA-F]{3})")) return s;
        return "";
    }

    private static float parseFloat(String s, float def) {
        try {
            return Float.parseFloat(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static long parseLong(String s, long def) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return def;
        }
    }
}
