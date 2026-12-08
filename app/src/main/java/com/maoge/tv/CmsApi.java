package com.maoge.tv;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class CmsApi {

    private CmsApi() {
    }

    public static List<VodCategory> categories(VodSite site) throws Exception {
        String text = fetch(site, "ac=list");
        List<VodCategory> classes = CmsParser.parseClasses(text);
        if (classes.isEmpty()) {
            String alt = fetch(site, "ac=videolist&pg=1");
            classes = CmsParser.parseClasses(alt);
        }
        return classes;
    }

    public static List<VodItem> list(VodSite site, String tid, int page) throws Exception {
        StringBuilder q = new StringBuilder("ac=videolist&pg=").append(Math.max(1, page));
        if (tid != null && !tid.isEmpty()) q.append("&t=").append(Net.encode(tid));
        List<VodItem> items = CmsParser.parseList(fetch(site, q.toString()), site);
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
        List<VodItem> items = CmsParser.parseList(fetch(site, q), site);
        if (items.isEmpty()) {
            items = CmsParser.parseList(fetch(site, "ac=detail&wd=" + wd + "&pg=" + Math.max(1, page)), site);
        }
        return items;
    }

    public static VodDetail detail(VodSite site, String id) throws Exception {
        String ids = Net.encode(id == null ? "" : id);
        VodDetail detail = CmsParser.parseDetail(fetch(site, "ac=videolist&ids=" + ids), site);
        if (detail.sources.isEmpty() && detail.name.isEmpty()) {
            detail = CmsParser.parseDetail(fetch(site, "ac=detail&ids=" + ids), site);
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
                throw new IOException("接口返回网页");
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
