package com.maoge.tv;

import org.json.JSONObject;

import java.util.Iterator;
import java.util.List;

/** 点播各类接口的统一调度层：CMS / Cactus / JS / DRPY / PY / JAR / CSP。 */
public final class SpiderHub {

    private SpiderHub() {
    }

    public static boolean canBrowse(VodSite s) {
        return s.isCactus() || !s.isJs();
    }

    public static List<VodCategory> categories(VodSite s) throws Exception {
        if (s.isCms()) return CmsApi.categories(s);
        if (s.isCactus()) return CactusApi.categories(s);
        if (s.isDrpy()) return DrpySpider.categories(s);
        if (s.isJs()) {
            try {
                return DrpySpider.categories(s);
            } catch (Exception e) {
                throw new Exception("JS 站点请直接输入片名搜索");
            }
        }
        if (s.isPy()) {
            if (!PySpider.available()) throw new Exception("Python 运行时不可用");
            return classesOrList(PySpider.home(s));
        }
        if (s.isJar() || s.isCsp()) {
            String home = JarSpider.home(App.ctx(), s);
            List<VodCategory> out = classesOrList(home);
            if (!out.isEmpty()) return out;
            // 部分守卫源 home 只给影片，不给 class；再退到 homeVideo 试一次
            return classesOrList(JarSpider.homeVideo(App.ctx(), s));
        }
        throw new Exception("该接口类型暂不支持");
    }

    /** 先按 class 字段解析；没有 class 时从影片条目里的 type 反推分类。 */
    private static List<VodCategory> classesOrList(String text) {
        List<VodCategory> out = CmsParser.parseClasses(text);
        return out.isEmpty() ? CmsParser.classesFromList(text) : out;
    }

    /** 首页推荐：站点没有分类时用 home 列表兜底，避免“分类空就什么都没有”。 */
    public static List<VodItem> homeItems(VodSite s) throws Exception {
        if (s.isCms()) return CmsApi.list(s, "", 1);
        if (s.isCactus()) return CactusApi.homeItems(s);
        if (s.isJar() || s.isCsp()) {
            List<VodItem> out = CmsParser.parseList(JarSpider.home(App.ctx(), s), s);
            if (!out.isEmpty()) return out;
            return CmsParser.parseList(JarSpider.homeVideo(App.ctx(), s), s);
        }
        if (s.isPy()) {
            if (!PySpider.available()) throw new Exception("Python 运行时不可用");
            List<VodItem> out = CmsParser.parseList(PySpider.home(s), s);
            if (!out.isEmpty()) return out;
            return CmsParser.parseList(PySpider.homeVideo(s), s);
        }
        return list(s, "", 1);
    }

    public static List<VodItem> list(VodSite s, String tid, int page) throws Exception {
        if (s.isCms()) return CmsApi.list(s, tid, page);
        if (s.isCactus()) return CactusApi.list(s, tid, page);
        if (s.isDrpy()) return DrpySpider.list(s, tid, page);
        if (s.isJs()) {
            try {
                return DrpySpider.list(s, tid, page);
            } catch (Exception e) {
                throw new Exception("JS 站点请直接输入片名搜索");
            }
        }
        if (s.isPy()) {
            if (!PySpider.available()) throw new Exception("Python 运行时不可用");
            return CmsParser.parseList(PySpider.category(s, tid, page), s);
        }
        if (s.isJar() || s.isCsp()) {
            return CmsParser.parseList(JarSpider.category(App.ctx(), s, tid, page), s);
        }
        throw new Exception("该接口类型暂不支持");
    }

    public static List<VodItem> search(VodSite s, String word, int page) throws Exception {
        if (s.isCms()) return CmsApi.search(s, word, page);
        if (s.isCactus()) return CactusApi.search(s, word, page);
        if (s.isDrpy()) return DrpySpider.search(s, word, page);
        if (s.isJs()) {
            JsSpider.Result r = JsSpider.search(s, word);
            if (r.error == null && !r.items.isEmpty()) return r.items;
            try {
                return DrpySpider.search(s, word, page);
            } catch (Exception e) {
                throw new Exception(r.error != null ? r.error : "没有搜索到结果");
            }
        }
        if (s.isPy()) {
            if (!PySpider.available()) throw new Exception("Python 运行时不可用");
            return CmsParser.parseList(PySpider.search(s, word), s);
        }
        if (s.isJar() || s.isCsp()) {
            return CmsParser.parseList(JarSpider.search(App.ctx(), s, word), s);
        }
        throw new Exception("该接口类型暂不支持");
    }

    public static VodDetail detail(VodSite s, String id) throws Exception {
        if (s.isCms()) return CmsApi.detail(s, id);
        if (s.isCactus()) return CactusApi.detail(s, id);
        if (s.isDrpy()) return DrpySpider.detail(s, id);
        if (s.isJs()) {
            try {
                return JsSpider.detail(s, id);
            } catch (Exception e) {
                return DrpySpider.detail(s, id);
            }
        }
        if (s.isPy()) {
            if (!PySpider.available()) throw new Exception("Python 运行时不可用");
            return CmsParser.parseDetail(PySpider.detail(s, id), s);
        }
        if (s.isJar() || s.isCsp()) {
            return CmsParser.parseDetail(JarSpider.detail(App.ctx(), s, id), s);
        }
        throw new Exception("该接口类型暂不支持");
    }

    /** 某些接口的播放地址需要在点击时二次解析。 */
    public static String play(VodSite s, String flag, String id) throws Exception {
        if (s.isCactus()) return CactusApi.play(s, flag, id);
        if (s.isDrpy()) return DrpySpider.play(s, flag, id);
        String json;
        if (s.isJar() || s.isCsp()) json = JarSpider.player(App.ctx(), s, flag, id);
        else if (s.isPy()) json = PySpider.player(s, flag, id);
        else return id;
        return parsePlayer(json, id);
    }

    private static String parsePlayer(String json, String fallback) throws Exception {
        if (json == null || json.trim().isEmpty()) return directFallback(fallback);
        String t = json.trim();
        if (!t.startsWith("{")) {
            if (t.startsWith("http")) return t;
            return directFallback(fallback);
        }
        JSONObject o = new JSONObject(t);
        String url = JsonUtil.optString(o, "url", "playUrl");
        // TVBox 允许 url 返回数组，取第一个可播放地址。
        if (url.startsWith("[")) {
            String first = new org.json.JSONArray(url).optString(0, "");
            url = first == null ? "" : first.trim();
        }
        if (url.isEmpty()) return directFallback(fallback);
        JSONObject header = o.optJSONObject("header");
        if (header == null) header = o.optJSONObject("headers");
        if (header == null || header.length() == 0) return url;

        StringBuilder sb = new StringBuilder();
        Iterator<String> it = header.keys();
        while (it.hasNext()) {
            String k = it.next();
            String v = header.optString(k);
            if (k == null || k.isEmpty() || v == null) continue;
            if (sb.length() > 0) sb.append('&');
            // Players.parse 会再解码，避免 Cookie 等值里的 &、+、% 被误拆。
            sb.append(k).append('=').append(java.net.URLEncoder.encode(v, "UTF-8"));
        }
        return sb.length() == 0 ? url : url + "|" + sb;
    }

    private static String directFallback(String id) throws Exception {
        String url = id == null ? "" : id.trim();
        String low = url.toLowerCase(java.util.Locale.US);
        if (low.startsWith("http://") || low.startsWith("https://")
                || low.startsWith("rtmp://") || low.startsWith("rtsp://")
                || low.startsWith("magnet:")) {
            return url;
        }
        throw new Exception("脚本未返回有效播放地址");
    }
}
