package com.maoge.tv;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

public final class Prefs {

    public static final String DEFAULT_LIVE =
            "https://gh-proxy.com/https://raw.githubusercontent.com/lml1971/tv/refs/heads/main/tv.txt";
    public static final String DEFAULT_VOD =
            "https://gh-proxy.com/https://raw.githubusercontent.com/lml1971/tv/refs/heads/main/maoge.txt";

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
