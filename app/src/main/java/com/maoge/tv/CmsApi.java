package com.maoge.tv;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class CmsApi {

    private CmsApi() {
    }

    public static List<VodCategory> categories(VodSite site) throws Exception {
        // 1) 接口直接返回 class 字段：按 ac=list → videolist → detail 逐级尝试
        for (String q : new String[]{"ac=list", "ac=videolist&pg=1", "ac=detail&pg=1"}) {
            List<VodCategory> classes = classesQuietly(site, q, false);
            if (!classes.isEmpty()) return classes;
        }
        // 2) 接口不返回 class，只在影片条目里带 type_id/type_name，从列表反推（JSON / XML 都支持）
        for (String q : new String[]{"ac=videolist&pg=1", "ac=detail&pg=1"}) {
            List<VodCategory> classes = classesQuietly(site, q, true);
            if (!classes.isEmpty()) return classes;
        }
        return new ArrayList<>();
    }

    /** 单次探测失败（网页、超时、空内容）不影响下一级尝试。 */
    private static List<VodCategory> classesQuietly(VodSite site, String query, boolean fromList) {
        try {
            String text = fetch(site, query);
            return fromList ? CmsParser.classesFromList(text) : CmsParser.parseClasses(text);
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public static List<VodItem> list(VodSite site, String tid, int page) throws Exception {
        StringBuilder q = new StringBuilder("ac=videolist&pg=").append(Math.max(1, page));
        if (tid != null && !tid.isEmpty()) q.append("&t=").append(Net.encode(tid));
        List<VodItem> items = new ArrayList<>();
        try {
            items = CmsParser.parseList(fetch(site, q.toString()), site);
        } catch (IOException ignored) {
        }
        if (items.isEmpty()) {
            StringBuilder q2 = new StringBuilder("ac=detail&pg=").append(Math.max(1, page));
            if (tid != null && !tid.isEmpty()) q2.append("&t=").append(Net.encode(tid));
            items = CmsParser.parseList(fetch(site, q2.toString()), site);
        }
        return items;
    }

    public static List<VodItem> search(VodSite site, String word, int page) throws Exception {
        String wd = Net.encode(word == null ? "" : word.trim());
        String q = "ac=videolist&wd=" + wd + "&pg=" + Math.max(1, page);
        List<VodItem> items = new ArrayList<>();
        try {
            items = CmsParser.parseList(fetch(site, q), site);
        } catch (IOException ignored) {
        }
        if (items.isEmpty()) {
            items = CmsParser.parseList(fetch(site, "ac=detail&wd=" + wd + "&pg=" + Math.max(1, page)), site);
        }
        return items;
    }

    public static VodDetail detail(VodSite site, String id) throws Exception {
        String ids = Net.encode(id == null ? "" : id);
        VodDetail detail = null;
        try {
            detail = CmsParser.parseDetail(fetch(site, "ac=videolist&ids=" + ids), site);
        } catch (IOException ignored) {
        }
        if (detail == null || detail.sources.isEmpty()) {
            VodDetail alt = CmsParser.parseDetail(fetch(site, "ac=detail&ids=" + ids), site);
            if (detail == null || !alt.sources.isEmpty() || !alt.name.isEmpty()) detail = alt;
        }
        return detail;
    }

    static String buildUrl(VodSite site, String query) {
        String api = site.api == null ? "" : site.api.trim();
        int hash = api.indexOf('#');
        if (hash > 0) api = api.substring(0, hash);
        while (api.endsWith("?")) api = api.substring(0, api.length() - 1);
        String sep = api.contains("?") ? "&" : "?";
        return api + sep + query;
    }

    private static String fetch(VodSite site, String query) throws IOException {
        String url = buildUrl(site, query);
        String text = Net.get(url);
        String t = text == null ? "" : text.trim();
        if (t.startsWith("\uFEFF")) t = t.substring(1).trim();
        if (t.startsWith("{") || t.startsWith("[")) return t;
        if (t.startsWith("<")) {
            String low = t.substring(0, Math.min(200, t.length())).toLowerCase();
            if (low.contains("<!doctype html") || low.contains("<html")) {
                String title = org.jsoup.Jsoup.parse(t).title().replaceAll("\\s+", " ").trim();
                if (title.length() > 80) title = title.substring(0, 80) + "…";
                throw new IOException("接口返回网页" + (title.isEmpty() ? "" : "：" + title));
            }
            return t;
        }
        String snippet = t.length() > 36 ? t.substring(0, 36) : t;
        throw new IOException("接口返回异常: " + (snippet.isEmpty() ? "空内容" : snippet));
    }

    public static List<VodItem> searchMany(List<VodSite> sites, String word,
                                           int perSite, List<VodSite> usedSites) {
        List<VodItem> out = new ArrayList<>();
        for (VodSite site : sites) {
            try {
                List<VodItem> r = search(site, word, 1);
                if (r.isEmpty()) continue;
                if (usedSites != null) usedSites.add(site);
                int n = 0;
                for (VodItem item : r) {
                    out.add(item);
                    if (++n >= perSite) break;
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }
}
