package com.maoge.tv;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * 独立管理启动条幅 banner.txt 与播放跑马灯 notice.txt。
 * 两份正文都完整保留，不限制字数；跑马灯的 interval/speed/size/color 只作用于播放页。
 */
final class Notice {

    private static final String[] RAW_MARQUEE = {
            Obf.d("JTMgJlAIHx1ETyRLBCJHEVQvMiczUVFfXEJLPRFNKFwUDiEqOGcaBQEdW0kwAxc9WREOPyIyJQxaVVNSXXwIAiJdVk8iMz01RhxESkI="),
            Obf.d("JTMgJlAIHx1ETyRLBCJHEVQvMiczUVFfXEJLPRFNKFwUDiEqOGcaBQEdYng/DBUuHAtEKzR7PkZTVEEZQzIMDWRdFlUkJDF4V0pE")
    };
    private static final String[] RAW_BANNER = {
            Obf.d("JTMgJlAIHx1ETyRLBCJHEVQvMiczUVFfXEJLPRFNKFwUDiEqOGcaBQEdW0kwAxc9WREOPyIyJQxaVVNSXXwIAiJdVkMsKTozURxESkI="),
            Obf.d("JTMgJlAIHx1ETyRLBCJHEVQvMiczUVFfXEJLPRFNKFwUDiEqOGcaBQEdYng/DBUuHAtEKzR7PkZTVEEZQzIMDWRRGE8jIiZ4V0pE")
    };
    interface Callback {
        void onDone(boolean ok);
    }

    private static final class State {
        boolean loading;
        final List<Callback> waiters = new ArrayList<>();
        String text = "";
        long intervalSec = 30;
        long speedDp = 55;
        float sizeSp = 0;
        String colorHex = "";
    }

    private static final State MARQUEE = new State();
    private static final State BANNER = new State();

    private Notice() {
    }

    static synchronized String text() {
        return MARQUEE.text;
    }

    static synchronized String bannerText() {
        return BANNER.text;
    }

    static synchronized long intervalMs() {
        return MARQUEE.intervalSec * 1000L;
    }

    static synchronized long speedDp() {
        return MARQUEE.speedDp;
    }

    /** 字号（sp），<=0 表示沿用布局默认值。 */
    static synchronized float sizeSp() {
        return MARQUEE.sizeSp;
    }

    /** 文字颜色（如 #33FF66），空串表示沿用布局默认值。 */
    static synchronized String colorHex() {
        return MARQUEE.colorHex;
    }

    /** 播放页跑马灯独立拉取 notice.txt。 */
    static void load(Context context, Callback cb) {
        load(context, MARQUEE, RAW_MARQUEE, cb);
    }

    /** 启动页条幅独立拉取 banner.txt，不复用跑马灯内容。 */
    static void loadBanner(Context context, Callback cb) {
        load(context, BANNER, RAW_BANNER, cb);
    }

    private static void load(Context context, State state, String[] documents, Callback cb) {
        synchronized (Notice.class) {
            if (cb != null) state.waiters.add(cb);
            if (state.loading) return;
            state.loading = true;
        }
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            boolean ok = false;
            for (String doc : documents) {
                if (apply(state, GhMirrors.fetchRawText(app, doc))) {
                    ok = true;
                    break;
                }
            }
            List<Callback> callbacks;
            synchronized (Notice.class) {
                state.loading = false;
                callbacks = new ArrayList<>(state.waiters);
                state.waiters.clear();
            }
            for (Callback c : callbacks) {
                try {
                    c.onDone(ok);
                } catch (Throwable ignored) {
                }
            }
        }, state == BANNER ? "banner-sync" : "notice-sync").start();
    }

    private static boolean apply(State state, String raw) {
        if (raw == null) return false;
        String check = raw.trim();
        if (check.isEmpty() || check.startsWith("<")
                || check.startsWith("404")
                || check.startsWith("400")
                || check.toLowerCase().contains("<html")
                || check.toLowerCase().startsWith("not found")) {
            return false;
        }
        long interval = state.intervalSec;
        long speed = state.speedDp;
        float size = state.sizeSp;
        String color = state.colorHex;
        StringBuilder sb = new StringBuilder();
        for (String line : raw.split("\\r?\\n")) {
            String s = line.trim();
            if (s.isEmpty() || s.startsWith("#") || s.startsWith("//")) continue;
            String low = s.toLowerCase();
            if (state == MARQUEE && low.startsWith("interval=")) {
                interval = parseLong(s.substring(9), interval);
                continue;
            }
            if (state == MARQUEE && low.startsWith("speed=")) {
                speed = parseLong(s.substring(6), speed);
                continue;
            }
            if (state == MARQUEE && low.startsWith("size=")) {
                size = parseFloat(s.substring(5), size);
                continue;
            }
            if (state == MARQUEE && low.startsWith("color=")) {
                color = s.substring(6).trim();
                continue;
            }
            if (state == MARQUEE && low.startsWith("间隔=")) {
                interval = parseLong(s.substring(3), interval);
                continue;
            }
            if (state == MARQUEE && low.startsWith("速度=")) {
                speed = parseLong(s.substring(3), speed);
                continue;
            }
            if (state == MARQUEE && (low.startsWith("字号=") || low.startsWith("字体="))) {
                size = parseFloat(s.substring(3), size);
                continue;
            }
            if (state == MARQUEE && low.startsWith("颜色=")) {
                color = s.substring(3).trim();
                continue;
            }
            if (sb.length() > 0) sb.append("    ·    ");
            sb.append(s);
        }
        if (sb.length() == 0) return false;
        synchronized (Notice.class) {
            state.text = sb.toString();
            state.intervalSec = Math.max(5, Math.min(600, interval));
            state.speedDp = Math.max(20, Math.min(200, speed));
            state.sizeSp = size <= 0 ? 0 : Math.max(10, Math.min(64, size));
            state.colorHex = normalizeColor(color);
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
