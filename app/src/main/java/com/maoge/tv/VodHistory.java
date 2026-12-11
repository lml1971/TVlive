package com.maoge.tv;

import android.content.Context;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** 点播播放历史：保存详情与播放进度，可单条删除或清空。 */
public final class VodHistory {

    public static class Entry {
        public String key = "";
        public String title = "";
        public String episode = "";
        public String pic = "";
        public String siteName = "";
        public String detailJson = "";
        public int sourceIndex;
        public int episodeIndex;
        public long position;
        public long updatedAt;
    }

    private static final String SP_KEY = "vod_history";
    private static final int MAX = 30;
    private static final Gson GSON = new Gson();

    private VodHistory() {
    }

    public static List<Entry> all(Context c) {
        String json = c.getApplicationContext()
                .getSharedPreferences("maoge_tv", Context.MODE_PRIVATE)
                .getString(SP_KEY, "");
        if (json == null || json.isEmpty()) return new ArrayList<>();
        try {
            List<Entry> list = GSON.fromJson(json, new TypeToken<List<Entry>>() {
            }.getType());
            if (list == null) return new ArrayList<>();
            // 旧历史里可能残留成人条目，读取时一并过滤
            List<Entry> out = new ArrayList<>();
            for (Entry e : list) {
                if (e != null && !VodFilter.isAdult(e.title)) out.add(e);
            }
            return out;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public static void save(Context c, VodDetail detail, VodSite site,
                            int sourceIndex, int episodeIndex, long position) {
        if (detail == null) return;
        String title = detail.name == null ? "" : detail.name.trim();
        if (title.isEmpty() && VodSession.item != null && VodSession.item.name != null) {
            title = VodSession.item.name.trim();
        }
        if (title.isEmpty()) return;
        if (VodFilter.isAdult(title)) return; // 成人内容不写入播放历史
        VodSite realSite = detail.site != null ? detail.site : site;

        Entry e = new Entry();
        e.key = (realSite == null ? "" : realSite.key) + "|" + title;
        e.title = title;
        e.pic = detail.pic == null || detail.pic.isEmpty()
                ? (VodSession.item == null ? "" : VodSession.item.pic) : detail.pic;
        e.siteName = realSite == null ? "" : realSite.name;
        e.sourceIndex = sourceIndex;
        e.episodeIndex = episodeIndex;
        e.position = Math.max(0, position);
        e.updatedAt = System.currentTimeMillis();
        VodDetail.VodSource src = detail.source(sourceIndex);
        if (src != null && episodeIndex >= 0 && episodeIndex < src.episodes.size()) {
            VodDetail.Episode ep = src.episodes.get(episodeIndex);
            e.episode = ep.name == null ? "" : ep.name;
        }
        try {
            e.detailJson = GSON.toJson(detail);
        } catch (Exception ex) {
            return;
        }

        List<Entry> list = all(c);
        Iterator<Entry> it = list.iterator();
        while (it.hasNext()) {
            Entry old = it.next();
            if (old == null || e.key.equals(old.key)) it.remove();
        }
        list.add(0, e);
        while (list.size() > MAX) list.remove(list.size() - 1);
        persist(c, list);
    }

    public static VodDetail detailOf(Entry e) {
        if (e == null || e.detailJson == null || e.detailJson.isEmpty()) return null;
        try {
            return GSON.fromJson(e.detailJson, VodDetail.class);
        } catch (Exception ex) {
            return null;
        }
    }

    public static void delete(Context c, String key) {
        List<Entry> list = all(c);
        Iterator<Entry> it = list.iterator();
        while (it.hasNext()) {
            Entry old = it.next();
            if (old == null || key.equals(old.key)) it.remove();
        }
        persist(c, list);
    }

    public static void clear(Context c) {
        c.getApplicationContext()
                .getSharedPreferences("maoge_tv", Context.MODE_PRIVATE)
                .edit().remove(SP_KEY).apply();
    }

    private static void persist(Context c, List<Entry> list) {
        c.getApplicationContext()
                .getSharedPreferences("maoge_tv", Context.MODE_PRIVATE)
                .edit().putString(SP_KEY, GSON.toJson(list)).apply();
    }
}
