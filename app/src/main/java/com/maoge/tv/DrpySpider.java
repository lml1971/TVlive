package com.maoge.tv;

import org.mozilla.javascript.Context;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;
import org.jsoup.select.Elements;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * drpy 规则引擎（纯 Java 实现标准字段）。
 * 支持 rule 中的 host/homeUrl/url/searchUrl/class_name/class_url/一级/二级/搜索。
 * 依赖 drpy2 库内函数的规则（js: 代码）会给出明确提示。
 */
public final class DrpySpider {

    private static final long TTL = 30 * 60 * 1000L;
    private static final Map<String, Cached> CACHE = new HashMap<>();

    private DrpySpider() {
    }

    static class Cached {
        Rule rule;
        long time;
    }

    static class Rule {
        String host = "";
        String homeUrl = "";
        String url = "";
        String searchUrl = "";
        String listSel = "";
        String searchSel = "";
        String play = "";
        final List<String> classNames = new ArrayList<>();
        final List<String> classUrls = new ArrayList<>();
        DetailRule detail;
    }

    static class DetailRule {
        String title = "";
        String desc = "";
        String content = "";
        String img = "";
        String tabs = "";
        String tabText = "";
        String lists = "";
        String listText = "";
        String listUrl = "";
        boolean direct;
    }

    public static List<VodCategory> categories(VodSite site) throws Exception {
        Rule r = rule(site);
        List<VodCategory> out = new ArrayList<>();
        if (r.classNames.isEmpty()) {
            out.add(new VodCategory("", "全部"));
            return out;
        }
        for (int i = 0; i < r.classNames.size(); i++) {
            String name = r.classNames.get(i);
            if (name.isEmpty()) continue;
            String id = i < r.classUrls.size() ? r.classUrls.get(i) : "";
            out.add(new VodCategory(id, name));
        }
        return out;
    }

    public static List<VodItem> list(VodSite site, String tid, int page) throws Exception {
        Rule r = rule(site);
        String url = pageUrl(r, tid == null ? "" : tid, Math.max(1, page), null);
        if (url.isEmpty()) throw new Exception("drpy 规则缺少列表地址");
        String html = Net.get(url);
        List<VodItem> items = parseItems(html, r, url, site, r.listSel);
        if (items.isEmpty()) throw new Exception("drpy 列表解析为空，可能规则需要专用引擎");
        return items;
    }

    public static List<VodItem> search(VodSite site, String word, int page) throws Exception {
        Rule r = rule(site);
        if (r.searchUrl.isEmpty() && r.searchSel.isEmpty()) throw new Exception("该 drpy 规则不支持搜索");
        String url = pageUrl(r, "", Math.max(1, page), word);
        String html = Net.get(url);
        String sel = r.searchSel.isEmpty() ? r.listSel : r.searchSel;
        List<VodItem> items = parseItems(html, r, url, site, sel);
        if (items.isEmpty()) throw new Exception("drpy 搜索没有结果");
        return items;
    }

    public static VodDetail detail(VodSite site, String id) throws Exception {
        Rule r = rule(site);
        VodDetail detail = new VodDetail();
        detail.site = site;
        detail.id = id;
        if (id == null || id.trim().isEmpty()) throw new Exception("缺少详情地址");

        String url = id.trim();
        if (!url.startsWith("http")) url = Util.abs(r.host, url);
        detail.id = url;

        DetailRule d = r.detail;
        if (d == null || d.direct) {
            VodDetail.VodSource src = new VodDetail.VodSource("免费分享");
            src.episodes.add(new VodDetail.Episode("播放", url));
            detail.sources.add(src);
            detail.name = "";
            return detail;
        }

        String html = Net.get(url);
        String titleSel = d.title;
        if (!titleSel.isEmpty()) {
            String[] ps = titleSel.split(";");
            detail.name = Pdf.pdfh(html, ps[0]).trim();
            if (ps.length > 1) detail.remarks = Pdf.pdfh(html, ps[1]).trim();
        }
        if (!d.desc.isEmpty()) {
            String[] ps = d.desc.split(";");
            if (ps.length > 0) detail.remarks = firstNonEmpty(Pdf.pdfh(html, ps[0]).trim(), detail.remarks);
            if (ps.length > 1) detail.year = Pdf.pdfh(html, ps[1]).trim();
            if (ps.length > 2) detail.area = Pdf.pdfh(html, ps[2]).trim();
            if (ps.length > 3) detail.actor = Pdf.pdfh(html, ps[3]).trim();
            if (ps.length > 4) detail.director = Pdf.pdfh(html, ps[4]).trim();
        }
        if (!d.content.isEmpty()) {
            String[] ps = d.content.split(";");
            detail.desc = Pdf.pdfh(html, ps[0]).trim();
        }
        if (!d.img.isEmpty()) {
            String[] ps = d.img.split(";");
            detail.pic = Pdf.pd(html, ps[0], url);
        }

        List<String> froms = new ArrayList<>();
        if (d.tabs.isEmpty()) {
            froms.add("免费分享");
        } else {
            String tabSel = d.tabs.split(";")[0];
            Elements tabs = Pdf.select(html, tabSel);
            String tabText = d.tabText.isEmpty() ? "body&&Text" : d.tabText;
            Map<String, Integer> seen = new LinkedHashMap<>();
            for (org.jsoup.nodes.Element el : tabs) {
                String name = Pdf.pdfh(el.outerHtml(), tabText).trim();
                if (name.isEmpty()) name = "线路";
                int n = seen.containsKey(name) ? seen.get(name) + 1 : 1;
                seen.put(name, n);
                froms.add(n > 1 ? name + n : name);
            }
            if (froms.isEmpty()) froms.add("免费分享");
        }

        if (d.lists.isEmpty()) {
            if (detail.name.isEmpty() && detail.sources.isEmpty()) throw new Exception("该 drpy 规则没有可播放列表");
            return detail;
        }
        if (d.lists.startsWith("js:") || d.tabs.startsWith("js:")) {
            throw new Exception("该 drpy 规则依赖 js 代码，暂不支持");
        }

        String textSel = d.listText.isEmpty() ? "body&&Text" : d.listText;
        String urlSel = d.listUrl.isEmpty() ? "a&&href" : d.listUrl;

        for (int i = 0; i < froms.size(); i++) {
            String from = froms.get(i);
            String listSel = d.lists.replace("#idv", from).replace("#id", String.valueOf(i));
            Elements els = Pdf.select(html, listSel);
            if (els.isEmpty() && i > 0) continue;
            VodDetail.VodSource src = new VodDetail.VodSource(from);
            int seq = 0;
            for (org.jsoup.nodes.Element el : els) {
                String htmlEl = el.outerHtml();
                String name = Pdf.pdfh(htmlEl, textSel).trim();
                String u = Pdf.pd(htmlEl, urlSel, url);
                if (u.isEmpty()) continue;
                if (name.isEmpty()) name = "第" + (++seq) + "集";
                src.episodes.add(new VodDetail.Episode(Util.stripHtml(name), u));
            }
            if (!src.episodes.isEmpty()) detail.sources.add(src);
        }

        if (detail.sources.isEmpty()) throw new Exception("drpy 规则没有解析到播放地址");
        return detail;
    }

    /** 解析出最终可播放地址（普通直链或从详情页提取 m3u8/mp4）。 */
    public static String play(VodSite site, String flag, String id) throws Exception {
        Rule r = rule(site);
        String url = id == null ? "" : id.trim();
        if (url.isEmpty()) return "";
        if (!url.startsWith("http")) url = Util.abs(r.host, url);
        if (isMedia(url)) return url;

        String html = Net.get(url);
        if (!r.play.isEmpty() && !r.play.startsWith("js:")) {
            String sel = r.play;
            int and = sel.indexOf("&&");
            if (and > 0 || sel.startsWith(".") || sel.startsWith("#")) {
                String v = Pdf.pd(html, sel, url);
                if (!v.isEmpty()) return v;
            }
        }
        String found = regexMedia(html);
        return found.isEmpty() ? url : found;
    }

    static boolean isMedia(String url) {
        String u = url.toLowerCase(Locale.US);
        int q = u.indexOf('?');
        if (q > 0) u = u.substring(0, q);
        return u.endsWith(".m3u8") || u.endsWith(".mp4") || u.endsWith(".flv")
                || u.endsWith(".mkv") || u.endsWith(".ts") || u.endsWith(".m4a")
                || u.contains("m3u8");
    }

    private static String regexMedia(String html) {
        if (html == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("https?://[^\"'\\s<>]+?\\.(?:m3u8|mp4|flv|mkv)(?:\\?[^\"'\\s<>]*)?",
                        java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(html.replace("\\/", "/"));
        if (m.find()) return m.group().replace("&amp;", "&");
        return "";
    }

    private static String firstNonEmpty(String a, String b) {
        return a == null || a.isEmpty() ? b : a;
    }

    private static List<VodItem> parseItems(String html, Rule r, String pageUrl,
                                            VodSite site, String selector) {
        List<VodItem> out = new ArrayList<>();
        if (selector == null || selector.trim().isEmpty()) return out;
        String[] ps = selector.split(";");
        if (ps.length < 3) return out;
        String listSel = ps[0];
        String titleSel = ps.length > 1 ? ps[1] : "";
        String urlSel = ps.length > 2 ? ps[2] : "";
        String picSel = ps.length > 3 ? ps[3] : "";
        String descSel = ps.length > 4 ? ps[4] : "";

        Elements els = Pdf.select(html, listSel);
        for (org.jsoup.nodes.Element el : els) {
            String eh = el.outerHtml();
            String name = Pdf.pdfh(eh, titleSel).trim();
            String url = Pdf.pd(eh, urlSel, pageUrl);
            if (name.isEmpty() || url.isEmpty()) continue;
            VodItem item = new VodItem();
            item.name = Util.stripHtml(name);
            item.id = url;
            item.pic = picSel.isEmpty() ? "" : Pdf.pd(eh, picSel, pageUrl);
            item.remarks = descSel.isEmpty() ? "" : Pdf.pdfh(eh, descSel).trim();
            item.site = site;
            out.add(item);
        }
        return out;
    }

    private static String pageUrl(Rule r, String tid, int pg, String word) {
        String tpl;
        if (word != null) {
            tpl = r.searchUrl;
            if (tpl.isEmpty()) return "";
            tpl = tpl.replace("**", Net.encode(word));
        } else {
            tpl = tid.isEmpty() && !r.homeUrl.isEmpty() ? r.homeUrl : r.url;
            if (tpl.isEmpty()) tpl = r.homeUrl;
            if (tpl.isEmpty()) return "";
            tpl = tpl.replace("fyclass", tid == null ? "" : tid);
        }
        tpl = tpl.replace("fypage", String.valueOf(pg));
        if (tpl.startsWith("//")) return "https:" + tpl;
        return Util.abs(r.host, tpl);
    }

    static Rule rule(VodSite site) throws Exception {
        String key = site.api + "|" + site.ext;
        synchronized (CACHE) {
            Cached c = CACHE.get(key);
            if (c != null && System.currentTimeMillis() - c.time < TTL) return c.rule;
        }
        String codeUrl = site.isDrpy() && !site.ext.isEmpty() ? site.ext : site.api;
        if (codeUrl == null || codeUrl.isEmpty()) throw new Exception("drpy 规则地址为空");
        String code = Net.get(codeUrl);
        if (code == null || code.trim().isEmpty()) throw new Exception("drpy 规则下载为空");
        Rule r = parseRule(site, code);
        synchronized (CACHE) {
            Cached c = new Cached();
            c.rule = r;
            c.time = System.currentTimeMillis();
            CACHE.put(key, c);
        }
        return r;
    }

    private static String engineUrl;
    private static String engineCode;

    /** 下载 drpy2 引擎（api 字段指向的 drpy2.min.js），同一地址只取一次。 */
    private static synchronized String engineCode(VodSite site) {
        String api = site.api == null ? "" : site.api;
        if (!api.contains("drpy") || !api.startsWith("http")) return "";
        if (api.equals(engineUrl)) return engineCode == null ? "" : engineCode;
        try {
            String c = Net.get(api);
            if (c != null && c.length() > 1000) {
                engineUrl = api;
                engineCode = c;
                return c;
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    /** 尝试加载规则同目录（或 drpy 引擎同目录）的 muban.js 模板库。 */
    private static String mubanCode(VodSite site) {
        String codeUrl = site.isDrpy() && !site.ext.isEmpty() ? site.ext : site.api;
        String[] bases = {site.api, codeUrl};
        for (String b : bases) {
            if (b == null || !b.startsWith("http")) continue;
            int slash = b.lastIndexOf('/');
            if (slash < 8) continue;
            String u = b.substring(0, slash + 1) + "muban.js";
            try {
                String c = Net.getQuick(u);
                if (c != null && c.length() > 200 && c.contains("muban")) return c;
            } catch (Exception ignored) {
            }
        }
        return "";
    }

    private static Rule parseRule(VodSite site, String code) throws Exception {
        Context cx = Context.enter();
        try {
            cx.setOptimizationLevel(-1);
            cx.setLanguageVersion(Context.VERSION_ES6);
            Scriptable scope = cx.initStandardObjects();
            // drpy 规则依赖引擎里的 muban 模板与工具函数，先尝试执行 drpy2 引擎
            String engine = engineCode(site);
            if (!engine.isEmpty()) {
                try {
                    cx.evaluateString(scope, "var window=this;var navigator={};var document={};",
                            "env.js", 1, null);
                    cx.evaluateString(scope, engine, "drpy.engine.js", 1, null);
                } catch (Throwable ignored) {
                    // 引擎含浏览器依赖时允许失败，后面仍有 muban.js 与 stub 兜底
                }
            }
            // drpy 规则常写 Object.assign(muban.首图, {...})，模板在同目录 muban.js
            if (code.contains("muban") && !(scope.get("muban", scope) instanceof Scriptable)) {
                String muban = mubanCode(site);
                if (!muban.isEmpty()) {
                    try {
                        cx.evaluateString(scope, muban, "muban.js", 1, null);
                    } catch (Exception ignored) {
                    }
                }
                if (!(scope.get("muban", scope) instanceof Scriptable)) {
                    // 兜底避免 ReferenceError 直接中断，规则自带字段仍可用
                    cx.evaluateString(scope, "var muban = muban || {};", "muban.stub", 1, null);
                }
            }
            cx.evaluateString(scope, code, "rule.js", 1, null);
            Object ro = scope.get("rule", scope);
            if (!(ro instanceof Scriptable)) throw new Exception("drpy 规则中没有 rule 对象，可能是专用脚本");
            Scriptable rule = (Scriptable) ro;

            Rule r = new Rule();
            r.host = getStr(rule, "host");
            r.homeUrl = getStr(rule, "homeUrl");
            r.url = getStr(rule, "url");
            r.searchUrl = getStr(rule, "searchUrl");
            r.listSel = getStr(rule, "一级");
            r.searchSel = getStr(rule, "搜索");
            Object playObj = get(rule, "播放");
            if (playObj instanceof String) r.play = (String) playObj;
            else if (playObj instanceof Scriptable) r.play = getStr((Scriptable) playObj, "url");

            String names = getStr(rule, "class_name");
            String urls = getStr(rule, "class_url");
            if (!names.isEmpty()) {
                String[] ns = names.split("&");
                String[] us = urls.isEmpty() ? new String[0] : urls.split("&");
                for (int i = 0; i < ns.length; i++) {
                    String n = ns[i].trim();
                    if (n.isEmpty()) continue;
                    r.classNames.add(n);
                    r.classUrls.add(i < us.length ? us[i].trim() : n);
                }
            }

            Object dObj = get(rule, "二级");
            if (dObj instanceof String) {
                String ds = (String) dObj;
                DetailRule d = new DetailRule();
                if ("*".equals(ds.trim())) d.direct = true;
                else d.lists = ds;
                r.detail = d;
            } else if (dObj instanceof Scriptable) {
                Scriptable d = (Scriptable) dObj;
                DetailRule dr = new DetailRule();
                dr.title = getStr(d, "title");
                dr.desc = getStr(d, "desc");
                dr.content = getStr(d, "content");
                dr.img = getStr(d, "img");
                dr.tabs = getStr(d, "tabs");
                dr.tabText = getStr(d, "tab_text");
                dr.lists = getStr(d, "lists");
                dr.listText = getStr(d, "list_text");
                dr.listUrl = getStr(d, "list_url");
                r.detail = dr;
            }
            if (r.listSel.isEmpty() && r.detail == null) {
                throw new Exception("不是标准 drpy 规则");
            }
            return r;
        } catch (Exception e) {
            throw e;
        } catch (Throwable t) {
            throw new Exception("drpy 规则解析失败：" + t.getMessage());
        } finally {
            Context.exit();
        }
    }

    private static Object get(Scriptable s, String name) {
        Object v = s.get(name, s);
        if (v == Scriptable.NOT_FOUND || v == null) return null;
        return v;
    }

    private static String getStr(Scriptable s, String name) {
        Object v = get(s, name);
        if (v == null) return "";
        if (v instanceof String) return ((String) v).trim();
        if (v instanceof Number || v instanceof Boolean) return String.valueOf(v);
        return "";
    }
}
