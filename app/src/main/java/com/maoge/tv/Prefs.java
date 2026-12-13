package com.maoge.tv;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

public final class Prefs {

    public static final String DEFAULT_LIVE =
            "https://gh-proxy.com/https://raw.githubusercontent.com/lml1971/tv/refs/heads/main/tv.txt";
    public static final String DEFAULT_VOD = "https://lml1971.ccwu.cc/";
    /** 内置大师兄点播脚本，未自定义时默认使用并作为首选线路。 */
    public static final String DEFAULT_VOD_SCRIPT =
            "https://gh-proxy.com/https://raw.githubusercontent.com/lml1971/tv/refs/heads/main/dsxv1.0.3.py";
    /** 内置直播脚本，未自定义时默认使用。 */
    public static final String DEFAULT_LIVE_SCRIPT =
            "https://ysp.999.team/ysp-live-latest.py";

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

    /** 实际使用的点播脚本：用户自定义优先，留空使用内置大师兄。 */
    public static String vodScript(Context c) {
        String v = sp(c).getString("vod_script", "");
        return v == null || v.trim().isEmpty() ? DEFAULT_VOD_SCRIPT : v.trim();
    }

    /** 设置页只显示用户自定义地址，避免把内置地址当成用户配置。 */
    public static String customVodScript(Context c) {
        String v = sp(c).getString("vod_script", "");
        return v == null ? "" : v.trim();
    }

    public static void setVodScript(Context c, String v) {
        sp(c).edit().putString("vod_script", v == null ? "" : v.trim()).apply();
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
        return v == null || v.trim().isEmpty() ? DEFAULT_LIVE_SCRIPT : v.trim();
    }

    /** 用户自定义的直播脚本地址（为空表示使用内置脚本）。 */
    public static String customLiveScript(Context c) {
        String v = sp(c).getString("live_script", "");
        return v == null ? "" : v.trim();
    }

    public static void setLiveScript(Context c, String v) {
        sp(c).edit().putString("live_script", v == null ? "" : v.trim()).apply();
    }

    public static String liveMode(Context c) {
        String v = sp(c).getString("live_mode", LIVE_MODE_SCRIPT);
        if (LIVE_MODE_CONFIG.equals(v) || LIVE_MODE_SCRIPT.equals(v) || LIVE_MODE_BUILTIN.equals(v)) {
            return v;
        }
        return LIVE_MODE_SCRIPT;
    }

    public static void setLiveMode(Context c, String v) {
        sp(c).edit().putString("live_mode", v == null ? LIVE_MODE_SCRIPT : v).apply();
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

    public static int skipIntro(Context c, String key) {
        return sp(c).getInt("skip_intro_" + Util.md5(key), 0);
    }

    public static int skipOutro(Context c, String key) {
        return sp(c).getInt("skip_outro_" + Util.md5(key), 0);
    }

    public static void setSkipTimes(Context c, String key, int intro, int outro) {
        sp(c).edit()
                .putInt("skip_intro_" + Util.md5(key), Math.max(0, intro))
                .putInt("skip_outro_" + Util.md5(key), Math.max(0, outro))
                .apply();
    }

    /** 常驻播放倍速，切集和重进播放器都沿用。 */
    public static float speed(Context c) {
        return sp(c).getFloat("play_speed", 1f);
    }

    public static void setSpeed(Context c, float speed) {
        sp(c).edit().putFloat("play_speed", speed).apply();
    }

    /** 每个站点记住上次选中的播放源（线路）名称。 */
    public static String lastVodSource(Context c, String siteKey) {
        if (siteKey == null || siteKey.isEmpty()) return "";
        return sp(c).getString("last_vod_src_" + Util.md5(siteKey), "");
    }

    public static void setLastVodSource(Context c, String siteKey, String sourceName) {
        if (siteKey == null || siteKey.isEmpty()) return;
        if (sourceName == null || sourceName.trim().isEmpty()) return;
        sp(c).edit().putString("last_vod_src_" + Util.md5(siteKey), sourceName.trim()).apply();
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
