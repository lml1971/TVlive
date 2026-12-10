package com.maoge.tv;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

public final class Prefs {

    /** 内置地址不写在源码里：优先用构建期注入值，否则用混淆常量还原。 */
    public static final String DEFAULT_LIVE = fallback(BuildConfig.DEFAULT_LIVE_URL,
            "BRUbFxYXW1kKCUIXF0IMD0MCAApKRQACHRJVSEpfFQFDBgYTDVgWAx4EHQQKQwATAxVBBApAWxoADV5eUhxbAhtOHQIDXlseCAALFEpAFR8DThsRS1kMAg==");
    public static final String DEFAULT_VOD = fallback(BuildConfig.DEFAULT_VOD_URL,
            "BRUbFxYXW1kBDANWXBpFWA4CGBJLThdZ");

    private static String fallback(String injected, String encoded) {
        if (injected != null && !injected.trim().isEmpty()) return injected.trim();
        return decode(encoded);
    }

    private static String decode(String encoded) {
        try {
            byte[] key = "maoge-tv".getBytes("UTF-8");
            byte[] data = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT);
            byte[] out = new byte[data.length];
            for (int i = 0; i < data.length; i++) out[i] = (byte) (data[i] ^ key[i % key.length]);
            return new String(out, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    // 直播源模式：内置 / 点播配置里的 lives / JS-PY 脚本
    public static final String LIVE_MODE_BUILTIN = "builtin";
    public static final String LIVE_MODE_CONFIG = "config";
    public static final String LIVE_MODE_SCRIPT = "script";

    private static final String NAME = "maoge_tv";

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static String liveUrl(Context c) {
        String v = sp(c).getString("live_url", "");
        return v == null || v.trim().isEmpty() ? DEFAULT_LIVE : v.trim();
    }

    public static void setLiveUrl(Context c, String v) {
        sp(c).edit().putString("live_url", v).apply();
    }

    public static String vodUrl(Context c) {
        String v = sp(c).getString("vod_url", "");
        return v == null || v.trim().isEmpty() ? DEFAULT_VOD : v.trim();
    }

    public static void setVodUrl(Context c, String v) {
        sp(c).edit().putString("vod_url", v).apply();
    }

    public static String customLiveUrl(Context c) {
        String v = sp(c).getString("live_url", "");
        return v == null ? "" : v.trim();
    }

    public static String customVodUrl(Context c) {
        String v = sp(c).getString("vod_url", "");
        return v == null ? "" : v.trim();
    }

    public static List<String> extraLives(Context c) {
        return lines(sp(c).getString("extra_lives", ""));
    }

    public static void setExtraLives(Context c, String v) {
        sp(c).edit().putString("extra_lives", v == null ? "" : v.trim()).apply();
    }

    public static List<String> extraVods(Context c) {
        return lines(sp(c).getString("extra_vods", ""));
    }

    public static void setExtraVods(Context c, String v) {
        sp(c).edit().putString("extra_vods", v == null ? "" : v.trim()).apply();
    }

    public static String lastLiveGroup(Context c) {
        return sp(c).getString("last_group", "");
    }

    public static String lastLiveChannel(Context c) {
        return sp(c).getString("last_channel", "");
    }

    public static int lastLiveSource(Context c) {
        return sp(c).getInt("last_source", 0);
    }

    public static void setLastLive(Context c, String group, String channel, int source) {
        sp(c).edit()
                .putString("last_group", group)
                .putString("last_channel", channel)
                .putInt("last_source", source)
                .apply();
    }

    public static String lastVodSite(Context c) {
        return sp(c).getString("last_vod_site", "");
    }

    public static void setLastVodSite(Context c, String key) {
        sp(c).edit().putString("last_vod_site", key).apply();
    }

    public static String lastVodLine(Context c) {
        return sp(c).getString("last_vod_line", "");
    }

    public static void setLastVodLine(Context c, String url) {
        sp(c).edit().putString("last_vod_line", url == null ? "" : url).apply();
    }

    public static String liveScript(Context c) {
        String v = sp(c).getString("live_script", "");
        return v == null ? "" : v.trim();
    }

    public static void setLiveScript(Context c, String v) {
        sp(c).edit().putString("live_script", v == null ? "" : v.trim()).apply();
    }

    public static String liveMode(Context c) {
        String v = sp(c).getString("live_mode", LIVE_MODE_BUILTIN);
        if (LIVE_MODE_CONFIG.equals(v) || LIVE_MODE_SCRIPT.equals(v) || LIVE_MODE_BUILTIN.equals(v)) {
            return v;
        }
        return LIVE_MODE_BUILTIN;
    }

    public static void setLiveMode(Context c, String v) {
        sp(c).edit().putString("live_mode", v == null ? LIVE_MODE_BUILTIN : v).apply();
    }

    public static String liveModeLabel(String mode) {
        if (LIVE_MODE_CONFIG.equals(mode)) return "配置直播";
        if (LIVE_MODE_SCRIPT.equals(mode)) return "脚本直播";
        return "内置直播";
    }

    // ---- 当日失效源记忆，避免每次开机都先撞一遍 ----

    private static String today() {
        return new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                .format(new java.util.Date());
    }

    public static void markBadSite(Context c, String key) {
        if (key == null || key.isEmpty()) return;
        java.util.Set<String> old = sp(c).getStringSet("bad_sites",
                java.util.Collections.<String>emptySet());
        java.util.Set<String> set = new java.util.HashSet<>(old);
        java.util.Iterator<String> it = set.iterator();
        while (it.hasNext()) {
            if (!it.next().startsWith(today() + "|")) it.remove();
        }
        set.add(today() + "|" + key);
        sp(c).edit().putStringSet("bad_sites", set).apply();
    }

    public static boolean isBadSite(Context c, String key) {
        if (key == null || key.isEmpty()) return false;
        java.util.Set<String> set = sp(c).getStringSet("bad_sites",
                java.util.Collections.<String>emptySet());
        return set.contains(today() + "|" + key);
    }

    public static void clearBadSites(Context c) {
        sp(c).edit().remove("bad_sites").apply();
    }

    private static List<String> lines(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String line : raw.split("\\r?\\n")) {
            String s = line.trim();
            if (!s.isEmpty() && !out.contains(s)) out.add(s);
        }
        return out;
    }
}
