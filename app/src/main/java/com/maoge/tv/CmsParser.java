package com.maoge.tv;

import android.util.Xml;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class CmsParser {

    private CmsParser() {
    }

    public static List<VodCategory> parseClasses(String text) {
        List<VodCategory> out = new ArrayList<>();
        if (text == null) return out;
        String t = text.trim();
        try {
            if (t.startsWith("{")) {
                JSONObject root = new JSONObject(JsonUtil.clean(t));
                JSONObject data = root.optJSONObject("data");
                if (data == null) data = root.optJSONObject("video");
                if (data != null && root.optJSONArray("class") == null
                        && root.optJSONArray("classes") == null
                        && root.optJSONArray("categories") == null) root = data;
                JSONArray arr = root.optJSONArray("class");
                if (arr == null) arr = root.optJSONArray("classes");
                if (arr == null) arr = root.optJSONArray("categories");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        Object o = arr.opt(i);
                        if (o instanceof JSONObject) {
                            JSONObject j = (JSONObject) o;
                            String id = JsonUtil.optString(j, "type_id", "id", "tid");
                            String name = JsonUtil.optString(j, "type_name", "name", "title");
                            if (!name.isEmpty()) out.add(new VodCategory(id, name));
                        } else if (o != null) {
                            // 少数接口把分类写成纯名称数组
                            String name = String.valueOf(o).trim();
                            if (!name.isEmpty()) out.add(new VodCategory("", name));
                        }
                    }
                } else {
                    // 还有接口把分类写成 {"1":"电影","2":"连续剧"} 这种对象
                    for (String k : new String[]{"class", "classes", "categories"}) {
                        JSONObject obj = root.optJSONObject(k);
                        if (obj == null) continue;
                        JSONArray keys = obj.names();
                        if (keys == null) continue;
                        for (int i = 0; i < keys.length(); i++) {
                            String key = keys.optString(i);
                            Object v = obj.opt(key);
                            String name = "";
                            String id = key;
                            if (v instanceof JSONObject) {
                                JSONObject j = (JSONObject) v;
                                name = JsonUtil.optString(j, "type_name", "name", "title");
                                String inner = JsonUtil.optString(j, "type_id", "id", "tid");
                                if (!inner.isEmpty()) id = inner;
                            } else if (v != null) {
                                name = String.valueOf(v).trim();
                            }
                            if (!name.isEmpty()) out.add(new VodCategory(id, name));
                        }
                        break;
                    }
                }
            } else if (t.startsWith("<")) {
                out.addAll(parseXml(t).classes);
            }
        } catch (Exception ignored) {
        }
        return dedupCategories(out);
    }

    /** 从影片列表反推分类：部分接口没有 class 字段，只在每条数据里带类型。 */
    public static List<VodCategory> classesFromList(String text) {
        List<VodCategory> out = new ArrayList<>();
        try {
            String t = text == null ? "" : text.trim();
            JSONArray arr = null;
            if (t.startsWith("{")) {
                arr = listArray(new JSONObject(JsonUtil.clean(t)));
            } else if (t.startsWith("[")) {
                arr = new JSONArray(JsonUtil.clean(t));
            } else if (t.startsWith("<")) {
                // XML 采集同样可能只在 <video> 里给 tid/type，没有 <class>
                XmlDoc doc = parseXml(t);
                for (Map<String, String> v : doc.videos) {
                    String id = val(v, "tid", "type_id");
                    String name = val(v, "type", "type_name");
                    if (!name.isEmpty()) out.add(new VodCategory(id, name));
                }
            }
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject j = arr.optJSONObject(i);
                    if (j == null) continue;
                    String id = JsonUtil.optString(j, "type_id", "tid");
                    String name = JsonUtil.optString(j, "type_name", "type");
                    if (!name.isEmpty()) out.add(new VodCategory(id, name));
                }
            }
        } catch (Exception ignored) {
        }
        return dedupCategories(out);
    }

    private static List<VodCategory> dedupCategories(List<VodCategory> in) {
        LinkedHashMap<String, VodCategory> map = new LinkedHashMap<>();
        for (VodCategory c : in) {
            if (c.name == null || c.name.isEmpty()) continue;
            String key = c.id + "|" + c.name;
            if (!map.containsKey(key)) map.put(key, c);
        }
        return new ArrayList<>(map.values());
    }

    public static List<VodItem> parseList(String text, VodSite site) {
        List<VodItem> out = new ArrayList<>();
        if (text == null) return out;
        String t = text.trim();
        try {
            JSONArray arr = null;
            if (t.startsWith("{")) {
                arr = listArray(new JSONObject(JsonUtil.clean(t)));
            } else if (t.startsWith("[")) {
                arr = new JSONArray(JsonUtil.clean(t));
            } else if (t.startsWith("<")) {
                XmlDoc doc = parseXml(t);
                for (Map<String, String> v : doc.videos) {
                    VodItem item = fromMap(v, site);
                    if (item != null) out.add(item);
                }
            }
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject j = arr.optJSONObject(i);
                    if (j == null) continue;
                    VodItem item = fromJson(j, site);
                    if (item != null) out.add(item);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static JSONArray listArray(JSONObject root) {
        for (String key : new String[]{"list", "rows", "items", "result", "data", "video"}) {
            JSONArray arr = root.optJSONArray(key);
            if (arr != null) return arr;
        }
        for (String key : new String[]{"data", "result", "video"}) {
            JSONObject nested = root.optJSONObject(key);
            if (nested == null) continue;
            for (String listKey : new String[]{"list", "rows", "items", "data", "video"}) {
                JSONArray arr = nested.optJSONArray(listKey);
                if (arr != null) return arr;
            }
        }
        return null;
    }

    public static VodDetail parseDetail(String text, VodSite site) {
        VodDetail detail = new VodDetail();
        detail.site = site;
        if (text == null) return detail;
        String t = text.trim();
        try {
            if (t.startsWith("{")) {
                JSONObject root = new JSONObject(JsonUtil.clean(t));
                JSONArray arr = listArray(root);
                JSONObject j = null;
                if (arr != null && arr.length() > 0) j = arr.optJSONObject(0);
                if (j == null) {
                    j = root.optJSONObject("data");
                    if (j == null) j = root.optJSONObject("video");
                    if (j == null) j = root;
                }
                fillJsonDetail(detail, j);
            } else if (t.startsWith("<")) {
                XmlDoc doc = parseXml(t);
                if (!doc.videos.isEmpty()) {
                    Map<String, String> v = doc.videos.get(0);
                    detail.id = val(v, "id", "vod_id");
                    detail.name = val(v, "name", "vod_name");
                    detail.pic = val(v, "pic", "vod_pic");
                    detail.remarks = val(v, "remarks", "note", "vod_remarks");
                    detail.year = val(v, "year", "vod_year");
                    detail.area = val(v, "area", "vod_area");
                    detail.actor = val(v, "actor", "vod_actor");
                    detail.director = val(v, "director", "vod_director");
                    detail.desc = val(v, "des", "content", "vod_content", "blurb");
                    if (!doc.dd.isEmpty()) {
                        List<String[]> dds = doc.dd.get(0);
                        for (String[] dd : dds) {
                            if (dd.length < 2) continue;
                            addSource(detail, dd[0], dd[1]);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        detail.pic = Util.abs(site == null ? "" : site.api, detail.pic);
        if (detail.id.isEmpty() && detail.name.isEmpty() && detail.sources.isEmpty()) {
            return detail;
        }
        return detail;
    }

    private static void fillJsonDetail(VodDetail d, JSONObject j) {
        d.id = JsonUtil.optString(j, "vod_id", "id", "ids");
        d.name = Util.stripHtml(JsonUtil.optString(j, "vod_name", "name", "title"));
        d.pic = JsonUtil.optString(j, "vod_pic", "pic", "vod_pic_thumb", "pic_thumb", "vod_pic_slide", "cover", "poster", "image");
        d.remarks = JsonUtil.optString(j, "vod_remarks", "vod_note", "remarks", "note");
        d.year = JsonUtil.optString(j, "vod_year", "year");
        d.area = JsonUtil.optString(j, "vod_area", "area");
        d.actor = JsonUtil.optString(j, "vod_actor", "actor");
        d.director = JsonUtil.optString(j, "vod_director", "director");
        d.desc = JsonUtil.optString(j, "vod_content", "vod_blurb", "content", "des", "blurb");
        if (!d.desc.isEmpty()) d.desc = Util.stripHtml(d.desc);

        String from = JsonUtil.optString(j, "vod_play_from", "play_from");
        String play = JsonUtil.optString(j, "vod_play_url", "play_url");
        String[] froms = from.isEmpty() ? new String[]{""} : from.split("\\$\\$\\$");
        String[] plays = play.split("\\$\\$\\$");
        if (play.isEmpty()) plays = new String[0];
        int n = Math.max(froms.length, plays.length);
        for (int i = 0; i < n; i++) {
            String f = i < froms.length ? froms[i] : "";
            String p = i < plays.length ? plays[i] : "";
            if (p == null || p.trim().isEmpty()) continue;
            addSource(d, f, p);
        }
    }

    private static void addSource(VodDetail d, String flag, String playText) {
        if (playText == null || playText.trim().isEmpty()) return;
        boolean allowReference = d.site != null && d.site.isSpider();
        List<VodDetail.Episode> eps = parseEpisodes(playText, allowReference);
        if (eps.isEmpty()) return;
        String name = flag == null ? "" : flag.trim();
        if (name.isEmpty()) name = "线路" + (d.sources.size() + 1);
        VodDetail.VodSource src = new VodDetail.VodSource(name);
        src.episodes.addAll(eps);
        d.sources.add(src);
    }

    private static List<VodDetail.Episode> parseEpisodes(String play, boolean allowReference) {
        List<VodDetail.Episode> eps = new ArrayList<>();
        String[] parts = play.split("#");
        for (String part : parts) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            String name = "";
            String url = p;
            int dollar = p.indexOf('$');
            if (dollar > 0) {
                name = p.substring(0, dollar).trim();
                url = p.substring(dollar + 1).trim();
            }
            int extra = url.indexOf('$');
            if (extra > 0) url = url.substring(0, extra).trim();
            if (url.isEmpty()) continue;
            String lower = url.toLowerCase();
            boolean direct = lower.startsWith("http") || lower.startsWith("rtmp")
                    || lower.startsWith("magnet");
            // Spider 可返回影片/视频 ID，点击选集后由 playerContent 二次解析。
            if (!direct && !allowReference) continue;
            if (name.isEmpty()) name = "第" + (eps.size() + 1) + "集";
            eps.add(new VodDetail.Episode(Util.stripHtml(name), url));
        }
        return eps;
    }

    private static VodItem fromJson(JSONObject j, VodSite site) {
        VodItem item = new VodItem();
        item.id = JsonUtil.optString(j, "vod_id", "id", "ids");
        item.name = Util.stripHtml(JsonUtil.optString(j, "vod_name", "name", "title"));
        if (item.name.isEmpty()) return null;
        item.pic = JsonUtil.optString(j, "vod_pic", "pic", "vod_pic_thumb", "pic_thumb", "vod_pic_slide", "cover", "poster", "image");
        item.remarks = Util.stripHtml(JsonUtil.optString(j, "vod_remarks", "vod_note", "remarks", "note"));
        item.year = JsonUtil.optString(j, "vod_year", "year");
        item.area = JsonUtil.optString(j, "vod_area", "area");
        item.typeId = JsonUtil.optString(j, "type_id", "tid");
        item.typeName = Util.stripHtml(JsonUtil.optString(j, "type_name", "type"));
        item.site = site;
        item.pic = Util.abs(site == null ? "" : site.api, item.pic);
        return item;
    }

    private static VodItem fromMap(Map<String, String> v, VodSite site) {
        VodItem item = new VodItem();
        item.id = val(v, "id", "vod_id");
        item.name = Util.stripHtml(val(v, "name", "vod_name", "title"));
        if (item.name.isEmpty()) return null;
        item.pic = val(v, "pic", "vod_pic");
        item.remarks = val(v, "remarks", "note", "vod_remarks");
        item.year = val(v, "year", "vod_year");
        item.area = val(v, "area", "vod_area");
        item.typeId = val(v, "tid", "type_id");
        item.typeName = val(v, "type", "type_name");
        item.site = site;
        item.pic = Util.abs(site == null ? "" : site.api, item.pic);
        return item;
    }

    private static String val(Map<String, String> m, String... keys) {
        for (String k : keys) {
            String v = m.get(k);
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    static class XmlDoc {
        final List<Map<String, String>> videos = new ArrayList<>();
        final List<List<String[]>> dd = new ArrayList<>();
        final List<VodCategory> classes = new ArrayList<>();
    }

    private static XmlDoc parseXml(String text) {
        XmlDoc doc = new XmlDoc();
        try {
            XmlPullParser p = Xml.newPullParser();
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            p.setInput(new StringReader(text));
            int ev;
            Map<String, String> cur = null;
            List<String[]> curDd = null;
            String tag = null;
            String ddFlag = null;
            String tyId = null;
            StringBuilder buf = null;
            while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    String name = p.getName();
                    if ("video".equals(name) || "item".equals(name)) {
                        cur = new HashMap<>();
                        curDd = new ArrayList<>();
                        tag = null;
                        buf = null;
                    } else if ("dd".equals(name) && cur != null) {
                        ddFlag = p.getAttributeValue(null, "flag");
                        buf = new StringBuilder();
                        tag = "dd";
                    } else if ("ty".equals(name)) {
                        tyId = p.getAttributeValue(null, "id");
                        buf = new StringBuilder();
                        tag = "ty";
                    } else if (cur != null) {
                        tag = name;
                        buf = new StringBuilder();
                    }
                } else if (ev == XmlPullParser.TEXT || ev == XmlPullParser.CDSECT) {
                    if (buf != null) buf.append(p.getText());
                } else if (ev == XmlPullParser.END_TAG) {
                    String name = p.getName();
                    if ("video".equals(name) || "item".equals(name)) {
                        if (cur != null) {
                            doc.videos.add(cur);
                            doc.dd.add(curDd == null ? new ArrayList<>() : curDd);
                        }
                        cur = null;
                        curDd = null;
                        tag = null;
                        buf = null;
                    } else if ("dd".equals(name) && cur != null) {
                        if (curDd != null) {
                            curDd.add(new String[]{ddFlag == null ? "" : ddFlag,
                                    buf == null ? "" : buf.toString().trim()});
                        }
                        tag = null;
                        buf = null;
                    } else if ("ty".equals(name)) {
                        if (buf != null && buf.length() > 0) {
                            doc.classes.add(new VodCategory(tyId == null ? "" : tyId, buf.toString().trim()));
                        }
                        tag = null;
                        buf = null;
                    } else if (cur != null && tag != null) {
                        cur.put(tag, buf == null ? "" : buf.toString().trim());
                        tag = null;
                        buf = null;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return doc;
    }
}
