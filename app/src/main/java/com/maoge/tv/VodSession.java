package com.maoge.tv;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.Gson;

/**
 * 当前点播会话：选中站点、影片、详情与集数。
 * 详情会落盘一份，页面被系统回收或进程重启后仍能恢复详情页，避免“播一会详情页丢失”。
 */
public final class VodSession {

    private static final String SP = "maoge_tv";
    private static final String KEY = "vod_session";
    private static final Gson GSON = new Gson();

    public static VodSite site;
    public static VodItem item;
    public static VodDetail detail;
    public static int sourceIndex;
    public static int episodeIndex;

    private VodSession() {
    }

    private static class Snapshot {
        VodSite site;
        VodItem item;
        VodDetail detail;
        int sourceIndex;
        int episodeIndex;
    }

    /** 释放点播会话持有的详情数据，避免静态字段长期占用内存。 */
    public static void clear() {
        site = null;
        item = null;
        detail = null;
        sourceIndex = 0;
        episodeIndex = 0;
    }

    /** 回到首页：清空内存与磁盘上的会话快照。 */
    public static void clear(Context c) {
        clear();
        if (c == null) return;
        try {
            sp(c).edit().remove(KEY).apply();
        } catch (Exception ignored) {
        }
    }

    /** 保存当前会话快照（详情 + 站点 + 集数），供进程回收后恢复。 */
    public static void save(Context c) {
        if (c == null || detail == null) return;
        Snapshot s = new Snapshot();
        s.site = site != null ? site : detail.site;
        s.item = item;
        s.detail = detail;
        s.sourceIndex = sourceIndex;
        s.episodeIndex = episodeIndex;
        try {
            sp(c).edit().putString(KEY, GSON.toJson(s)).apply();
        } catch (Exception ignored) {
        }
    }

    /** 静态会话缺失时从磁盘恢复；返回是否恢复出可用详情。 */
    public static boolean restore(Context c) {
        if (c == null) return false;
        if (detail != null) return true;
        try {
            String json = sp(c).getString(KEY, "");
            if (json == null || json.isEmpty()) return false;
            Snapshot s = GSON.fromJson(json, Snapshot.class);
            if (s == null || s.detail == null) return false;
            if (site == null) site = s.site != null ? s.site : s.detail.site;
            if (item == null) item = s.item;
            detail = s.detail;
            sourceIndex = s.sourceIndex;
            episodeIndex = s.episodeIndex;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }
}
