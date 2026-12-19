package com.maoge.tv;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class CmsApi {

    private CmsApi() {
    }

    /** 分类探测的每一步结果，供源诊断页展示，用来区分“站点没给分类”和“请求失败”。 */
    public static volatile String lastTrace = "";

    public static List<VodCategory> categories(VodSite site) {
        final String[] queries = {"ac=list", "ac=videolist&pg=1", "ac=detail&pg=1",
                "ac=videolist&pg=1", "ac=detail&pg=1"};
        final boolean[] fromList = {false, false, false, true, true};
        final List<List<VodCategory>> found = new ArrayList<>();
        final String[] trace = new String[queries.length];
        for (int i = 0; i < queries.length; i++) found.add(new ArrayList<>());

        // 并发探测：任一接口不通也不会把整页卡在“正在读取分类…”，单步最长 13 秒
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(queries.length);
        for (int i = 0; i < queries.length; i++) {
            final int idx = i;
            pool.execute(() -> {
                String q = queries[idx];
                try {
                    String text = Net.getQuick(buildUrl(site, q));
                    List<VodCategory> list = fromList[idx]
                            ? CmsParser.classesFromList(text)
                            : CmsParser.parseClasses(text);
                    trace[idx] = q + " → " + (list.isEmpty() ? "无 class" : list.size() + " 个分类");
                    found.get(idx).addAll(list);
                } catch (Exception e) {
                    String msg = e.getMessage();
                    if (msg == null || msg.isEmpty()) msg = e.getClass().getSimpleName();
                    trace[idx] = q + " → " + msg;
                }
            });
        }
        pool.shutdown();
        try {
            pool.awaitTermination(14, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < queries.length; i++) {
            if (trace[i] == null) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(trace[i]);
        }
        lastTrace = sb.toString();

        // 优先 class 字段，其次从影片条目反推
        for (int i = 0; i < queries.length; i++) {
            if (!found.get(i).isEmpty()) return new ArrayList<>(found.get(i));
        }
        return new ArrayList<>();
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
