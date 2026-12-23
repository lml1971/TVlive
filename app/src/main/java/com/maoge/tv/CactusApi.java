package com.maoge.tv;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** CactusTV 的原生 JSON 接口，不作为网页线路打开。 */
public final class CactusApi {

    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String HOME_PREFIX = "home:";
    private static final String SOURCE_PREFIX = "cactus:";
    private static final String PLAY_PREFIX = "cactus-play:";

    private CactusApi() {
    }

    public static boolean isCactus(String html) {
        if (html == null) return false;
        String low = html.toLowerCase(java.util.Locale.US);
        return low.contains("cactustv") && low.contains("/js/api.js");
    }

    /** 已知 CactusTV 部署直接走原生 API，首页临时失败也不能降级成网页线路。 */
    public static boolean isCactusUrl(String url) {
        try {
            String host = new java.net.URI(url).getHost();
            return "cctv.bi8bo.cyou".equalsIgnoreCase(host);
        } catch (Exception e) {
            return false;
        }
    }

    public static VodSite site(String name, String url) {
        VodSite site = new VodSite();
        site.name = VodSite.cleanName(name);
        if (site.name.isEmpty()) site.name = "CactusTV";
        site.key = Util.md5(VodSite.KIND_CACTUS + "|" + url + "|");
        site.type = "3";
        site.api = url;
        site.ext = "";
        site.configName = site.name;
        site.configUrl = url;
        site.kind = VodSite.KIND_CACTUS;
        site.searchable = true;
        return site;
    }

    public static List<VodCategory> categories(VodSite site) throws Exception {
        return parseCategories(getJson(site, "/api/home"));
    }

    static List<VodCategory> parseCategories(JSONObject root) {
        List<VodCategory> out = new ArrayList<>();
        JSONArray sections = root == null ? null : root.optJSONArray("sections");
        if (sections == null) return out;
        for (int i = 0; i < sections.length(); i++) {
            JSONObject section = sections.optJSONObject(i);
            if (section == null) continue;
            String id = JsonUtil.optString(section, "id").trim();
            String title = JsonUtil.optString(section, "title", "name").trim();
            if (!id.isEmpty() && !title.isEmpty()) out.add(new VodCategory(id, title));
        }
        return out;
    }

    public static List<VodItem> homeItems(VodSite site) throws Exception {
        return list(site, "", 1);
    }

    public static List<VodItem> list(VodSite site, String tid, int page) throws Exception {
        if (page > 1) return new ArrayList<>();
        return parseHomeItems(getJson(site, "/api/home"), site, tid);
    }

    static List<VodItem> parseHomeItems(JSONObject root, VodSite site, String tid) {
        List<VodItem> out = new ArrayList<>();
        JSONArray sections = root == null ? null : root.optJSONArray("sections");
        if (sections == null) return out;
        String wanted = tid == null ? "" : tid.trim();
        for (int i = 0; i < sections.length(); i++) {
            JSONObject section = sections.optJSONObject(i);
            if (section == null) continue;
            String sectionId = JsonUtil.optString(section, "id").trim();
            if (!wanted.isEmpty() && !wanted.equals(sectionId)) continue;
            String sectionTitle = JsonUtil.optString(section, "title", "name").trim();
            JSONArray items = section.optJSONArray("items");
            if (items == null) continue;
            for (int j = 0; j < items.length(); j++) {
                JSONObject raw = items.optJSONObject(j);
                VodItem item = homeItem(raw, site, sectionId, sectionTitle);
                if (item != null) out.add(item);
            }
        }
        return out;
    }

    private static VodItem homeItem(JSONObject raw, VodSite site, String sectionId, String sectionTitle) {
        if (raw == null) return null;
        String name = JsonUtil.optString(raw, "name", "title").trim();
        if (name.isEmpty()) return null;
        VodItem item = new VodItem();
        String provider = JsonUtil.optString(raw, "provider").trim();
        String realId = JsonUtil.optString(raw, "id").trim();
        item.id = provider.isEmpty() || realId.isEmpty()
                ? HOME_PREFIX + name : sourceId(provider, realId);
        item.name = name;
        item.pic = Util.abs(site.api, JsonUtil.optString(raw, "pic", "poster"));
        item.remarks = JsonUtil.optString(raw, "remarks", "note").trim();
        if (item.remarks.isEmpty()) {
            String rating = JsonUtil.optString(raw, "rating").trim();
            if (!rating.isEmpty() && !"0".equals(rating) && !"0.0".equals(rating)) {
                item.remarks = "豆瓣 " + rating + " 分";
            }
        }
        item.year = JsonUtil.optString(raw, "year").trim();
        item.area = JsonUtil.optString(raw, "area").trim();
        item.typeId = sectionId;
        item.typeName = sectionTitle;
        item.site = site;
        return item;
    }

    public static List<VodItem> search(VodSite site, String word, int page) throws Exception {
        if (page > 1) return new ArrayList<>();
        String query = word == null ? "" : word.trim();
        return parseSearchItems(getJson(site, "/api/search?q=" + Net.encode(query)), site);
    }

    static List<VodItem> parseSearchItems(JSONObject root, VodSite site) {
        List<VodItem> out = new ArrayList<>();
        JSONArray items = root == null ? null : root.optJSONArray("items");
        if (items == null) return out;
        for (int i = 0; i < items.length(); i++) {
            JSONObject raw = items.optJSONObject(i);
            if (raw == null) continue;
            String name = JsonUtil.optString(raw, "name", "title").trim();
            JSONArray sources = raw.optJSONArray("sources");
            if (name.isEmpty() || sources == null) continue;
            for (int j = 0; j < sources.length(); j++) {
                JSONObject source = sources.optJSONObject(j);
                if (source == null) continue;
                String provider = JsonUtil.optString(source, "provider").trim();
                String realId = JsonUtil.optString(source, "id").trim();
                if (realId.isEmpty()) realId = JsonUtil.optString(raw, "id").trim();
                if (provider.isEmpty() || realId.isEmpty()) continue;

                VodItem item = new VodItem();
                item.id = sourceId(provider, realId);
                item.name = name;
                item.pic = Util.abs(site.api, JsonUtil.optString(raw, "pic", "poster"));
                item.year = JsonUtil.optString(raw, "year").trim();
                item.area = JsonUtil.optString(raw, "area").trim();
                item.typeName = JsonUtil.optString(raw, "type", "typeName").trim();
                String providerName = JsonUtil.optString(source, "providerName").trim();
                if (providerName.isEmpty()) providerName = provider;
                String remarks = JsonUtil.optString(source, "remarks", "note").trim();
                if (remarks.isEmpty()) remarks = JsonUtil.optString(raw, "remarks", "note").trim();
                item.remarks = providerName + (remarks.isEmpty() ? "" : " · " + remarks);
                item.site = site;
                out.add(item);
            }
        }
        return out;
    }

    public static VodDetail detail(VodSite site, String id) throws Exception {
        String value = id == null ? "" : id.trim();
        if (value.startsWith(HOME_PREFIX)) {
            String title = value.substring(HOME_PREFIX.length()).trim();
            List<VodItem> found = search(site, title, 1);
            Exception last = null;
            for (VodItem candidate : found) {
                try {
                    VodDetail detail = detail(site, candidate.id);
                    if (!detail.sources.isEmpty()) return detail;
                } catch (Exception e) {
                    last = e;
                }
            }
            if (last != null) throw new Exception("没有找到可播放源：" + last.getMessage());
            throw new Exception("按片名没有找到可播放源");
        }
        String[] source = decodeSourceId(value);
        JSONObject root = getJson(site, "/api/detail?provider=" + Net.encode(source[0])
                + "&id=" + Net.encode(source[1]));
        return parseDetail(root, site, value, source[0]);
    }

    static VodDetail parseDetail(JSONObject root, VodSite site, String requestedId, String provider) {
        VodDetail detail = new VodDetail();
        detail.site = site;
        detail.id = requestedId;
        JSONObject raw = root == null ? null : root.optJSONObject("item");
        if (raw == null) return detail;
        detail.name = JsonUtil.optString(raw, "name", "title").trim();
        detail.pic = Util.abs(site.api, JsonUtil.optString(raw, "pic", "poster"));
        detail.remarks = JsonUtil.optString(raw, "remarks", "note").trim();
        detail.year = JsonUtil.optString(raw, "year").trim();
        detail.area = JsonUtil.optString(raw, "area").trim();
        detail.director = JsonUtil.optString(raw, "director").trim();
        detail.actor = JsonUtil.optString(raw, "actors", "actor").trim();
        detail.desc = JsonUtil.optString(raw, "content", "description").trim();
        String actualProvider = JsonUtil.optString(raw, "provider").trim();
        if (actualProvider.isEmpty()) actualProvider = provider;

        JSONArray lines = raw.optJSONArray("lines");
        if (lines == null) return detail;
        for (int i = 0; i < lines.length(); i++) {
            JSONObject rawLine = lines.optJSONObject(i);
            if (rawLine == null) continue;
            String lineName = JsonUtil.optString(rawLine, "name", "rawName").trim();
            if (lineName.isEmpty()) lineName = "线路 " + (i + 1);
            VodDetail.VodSource line = new VodDetail.VodSource(lineName);
            JSONArray episodes = rawLine.optJSONArray("episodes");
            if (episodes == null) continue;
            for (int j = 0; j < episodes.length(); j++) {
                JSONObject rawEpisode = episodes.optJSONObject(j);
                if (rawEpisode == null) continue;
                String url = JsonUtil.optString(rawEpisode, "url", "playbackUrl").trim();
                String playbackUrl = JsonUtil.optString(rawEpisode, "playbackUrl", "url").trim();
                if (url.isEmpty() && playbackUrl.isEmpty()) continue;
                String episodeName = JsonUtil.optString(rawEpisode, "name", "title").trim();
                if (episodeName.isEmpty()) episodeName = "第" + (j + 1) + "集";
                line.episodes.add(new VodDetail.Episode(episodeName,
                        playId(actualProvider, url, playbackUrl)));
            }
            if (!line.episodes.isEmpty()) detail.sources.add(line);
        }
        return detail;
    }

    public static String play(VodSite site, String flag, String id) throws Exception {
        String value = id == null ? "" : id.trim();
        if (!value.startsWith(PLAY_PREFIX)) {
            if (value.startsWith("http://") || value.startsWith("https://")) return value;
            throw new Exception("Cactus 播放地址无效");
        }
        String[] parts = value.substring(PLAY_PREFIX.length()).split(":", -1);
        if (parts.length != 3) throw new Exception("Cactus 播放信息无效");
        String provider = decode(parts[0]);
        String url = decode(parts[1]);
        String playbackUrl = decode(parts[2]);
        Exception failure = null;
        if (!provider.isEmpty() && !url.isEmpty()) {
            try {
                JSONObject root = getJson(site, "/api/resolve?provider=" + Net.encode(provider)
                        + "&url=" + Net.encode(url));
                String resolved = JsonUtil.optString(root, "url", "playUrl").trim();
                if (!resolved.isEmpty()) return resolved;
            } catch (Exception e) {
                failure = e;
            }
        }
        if (!playbackUrl.isEmpty()) return playbackUrl;
        if (!url.isEmpty()) return url;
        if (failure != null) throw failure;
        throw new Exception("Cactus 没有返回播放地址");
    }

    private static JSONObject getJson(VodSite site, String path) throws Exception {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", UA);
        headers.put("Accept", "application/json");
        Request request = Net.request(Util.abs(site.api, path), headers).get().build();
        try (Response response = Net.api().newCall(request).execute()) {
            if (!response.isSuccessful()) throw new IOException("HTTP " + response.code());
            ResponseBody body = response.body();
            if (body == null) throw new IOException("Cactus 返回空内容");
            return new JSONObject(body.string());
        }
    }

    private static String sourceId(String provider, String realId) {
        return SOURCE_PREFIX + encode(provider) + ":" + encode(realId);
    }

    private static String[] decodeSourceId(String id) throws Exception {
        if (!id.startsWith(SOURCE_PREFIX)) throw new Exception("Cactus 详情 ID 无效");
        String[] parts = id.substring(SOURCE_PREFIX.length()).split(":", -1);
        if (parts.length != 2) throw new Exception("Cactus 详情 ID 无效");
        String provider = decode(parts[0]);
        String realId = decode(parts[1]);
        if (provider.isEmpty() || realId.isEmpty()) throw new Exception("Cactus 详情 ID 无效");
        return new String[]{provider, realId};
    }

    private static String playId(String provider, String url, String playbackUrl) {
        return PLAY_PREFIX + encode(provider) + ":" + encode(url) + ":" + encode(playbackUrl);
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception e) {
            return value == null ? "" : value;
        }
    }

    private static String decode(String value) throws Exception {
        return URLDecoder.decode(value, "UTF-8");
    }
}
