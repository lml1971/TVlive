package com.maoge.tv;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class LiveParser {


    private LiveParser() {
    }

    public static List<LiveGroup> parse(String content, String sourceUrl) {
        List<LiveGroup> groups = new ArrayList<>();
        if (content == null) return groups;
        String text = content.trim();
        if (text.isEmpty()) return groups;

        String upper = text.length() > 4000 ? text.substring(0, 4000) : text;
        if (upper.toUpperCase(Locale.US).contains("#EXT-X-TARGETDURATION")
                || upper.toUpperCase(Locale.US).contains("#EXT-X-STREAM-INF")) {
            // This is a single media playlist, not a channel list.
            LiveGroup g = new LiveGroup("直播");
            Channel c = new Channel("直播源", "直播");
            c.addUrl(sourceUrl);
            g.channels.add(c);
            groups.add(g);
            return groups;
        }

        char c0 = text.charAt(0);
        if (c0 == '{' || c0 == '[') {
            List<LiveGroup> j = parseJson(text);
            if (!j.isEmpty()) return j;
        }

        if (upper.toUpperCase(Locale.US).contains("#EXTINF")
                || upper.toUpperCase(Locale.US).startsWith("#EXTM3U")) {
            return parseM3u(text);
        }
        return parseTxt(text);
    }

    /**
     * 兼容 JSON 形态的直播源：
     * 1) TVBox/CatVodOpen：{"lives":[{"name","url","group","logo"}]}
     * 2) 分组对象：{"央视":{"CCTV1":"http://..."}}，值可为字符串或数组
     * 3) 扁平对象：{"CCTV1":"http://..."}（归入“直播”）
     * 4) 数组：[{"name","url"}] 或 [["频道","url"]]
     */
    private static List<LiveGroup> parseJson(String text) {
        LinkedHashMap<String, LiveGroup> map = new LinkedHashMap<>();
        try {
            String body = JsonUtil.clean(text);
            if (body.startsWith("[")) {
                JSONArray a = new JSONArray(body);
                for (int i = 0; i < a.length(); i++) {
                    Object o = a.opt(i);
                    if (o instanceof JSONObject) {
                        addChannelFromObj((JSONObject) o, map);
                    } else if (o instanceof JSONArray) {
                        JSONArray row = (JSONArray) o;
                        if (row.length() >= 2) {
                            addChannel(map, "直播", row.optString(0), row.optString(1));
                        }
                    }
                }
            } else {
                JSONObject o = new JSONObject(JsonUtil.unpack(text));
                JSONArray lives = o.optJSONArray("lives");
                if (lives != null) {
                    for (int i = 0; i < lives.length(); i++) {
                        JSONObject ch = lives.optJSONObject(i);
                        if (ch != null) addChannelFromObj(ch, map);
                    }
                } else {
                    walkLiveMap(o, "直播", map);
                }
            }
        } catch (Exception ignored) {
        }
        List<LiveGroup> out = new ArrayList<>();
        for (LiveGroup g : map.values()) {
            if (!g.channels.isEmpty()) out.add(g);
        }
        return out;
    }

    private static void addChannelFromObj(JSONObject ch, Map<String, LiveGroup> map) {
        String name = JsonUtil.optString(ch, "name", "title", "channel");
        String url = JsonUtil.optString(ch, "url", "playUrl", "play_url");
        String group = JsonUtil.optString(ch, "group", "groupName", "group-title", "category");
        String logo = JsonUtil.optString(ch, "logo", "tvg-logo", "icon");
        Channel c = addChannel(map, group, name, url);
        // WebViewTV 等列表用 urls 保存同一频道的多条线路。
        JSONArray urls = ch.optJSONArray("urls");
        if (urls != null) {
            for (int i = 0; i < urls.length(); i++) {
                Channel added = addChannel(map, group, name, urls.optString(i));
                if (c == null) c = added;
            }
        }
        if (c != null && c.logo == null && !logo.isEmpty()) c.logo = logo;
    }

    private static void walkLiveMap(JSONObject o, String fallbackGroup, Map<String, LiveGroup> map) {
        JSONArray names = o.names();
        if (names == null) return;
        boolean nested = false;
        for (int i = 0; i < names.length(); i++) {
            if (o.opt(names.optString(i)) instanceof JSONObject) {
                nested = true;
                break;
            }
        }
        for (int i = 0; i < names.length(); i++) {
            String key = names.optString(i);
            Object v = o.opt(key);
            if (v instanceof JSONObject) {
                walkLiveMap((JSONObject) v, key, map);
            } else if (v instanceof String) {
                addChannel(map, nested ? fallbackGroup : "直播", key, (String) v);
            } else if (v instanceof JSONArray) {
                JSONArray arr = (JSONArray) v;
                for (int k = 0; k < arr.length(); k++) {
                    addChannel(map, nested ? fallbackGroup : "直播", key, arr.optString(k));
                }
            }
        }
    }

    private static Channel addChannel(Map<String, LiveGroup> map, String group, String name, String url) {
        if (name == null || url == null) return null;
        String n = name.trim();
        String u = url.trim();
        if (n.isEmpty() || u.isEmpty() || !isUrl(u)) return null;
        String g = (group == null || group.trim().isEmpty()) ? "未分组" : group.trim();
        LiveGroup grp = map.get(g);
        if (grp == null) {
            grp = new LiveGroup(g);
            map.put(g, grp);
        }
        Channel ch = findChannel(grp, n);
        if (ch == null) {
            ch = new Channel(n, g);
            grp.channels.add(ch);
        }
        addSources(ch, u);
        return ch;
    }

    private static boolean isUrl(String s) {
        if (s == null) return false;
        String low = s.trim().toLowerCase(Locale.US);
        return low.matches("^[a-z][a-z0-9+.-]*://.*")
                || low.startsWith("rtmp://") || low.startsWith("rtsp://")
                || low.startsWith("udp://") || low.startsWith("rtp://");
    }

    private static List<LiveGroup> parseTxt(String text) {
        LinkedHashMap<String, LiveGroup> map = new LinkedHashMap<>();
        LiveGroup cur = new LiveGroup("未分组");
        map.put(cur.name, cur);
        Channel lastChannel = null;

        for (String raw : text.split("\\r?\\n")) {
            String line = raw.replace("\uFEFF", "").trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("//")) continue;

            if (line.toLowerCase(Locale.US).contains("#genre#")) {
                int comma = line.indexOf(',');
                int chineseComma = line.indexOf('，');
                if (chineseComma >= 0 && (comma < 0 || chineseComma < comma)) comma = chineseComma;
                String g = comma > 0 ? line.substring(0, comma) : line.replace("#genre#", "").replace("#GENRE#", "");
                g = g.trim().replaceAll("[,，]+$", "").trim();
                if (g.isEmpty()) g = "未分组";
                cur = map.get(g);
                if (cur == null) {
                    cur = new LiveGroup(g);
                    map.put(g, cur);
                }
                lastChannel = null;
                continue;
            }
            if (line.startsWith("#")) continue;

            int comma = line.indexOf(',');
            if (comma > 0) {
                String name = line.substring(0, comma).trim();
                String rest = line.substring(comma + 1).trim();
                if (name.isEmpty() || rest.isEmpty()) continue;
                Channel ch = findChannel(cur, name);
                if (ch == null) {
                    ch = new Channel(name, cur.name);
                    cur.channels.add(ch);
                }
                addSources(ch, rest);
                lastChannel = ch;
            } else if (isUrl(line)) {
                if (lastChannel != null) {
                    lastChannel.addUrl(line);
                } else {
                    Channel ch = findChannel(cur, "直播源");
                    if (ch == null) {
                        ch = new Channel("直播源", cur.name);
                        cur.channels.add(ch);
                    }
                    ch.addUrl(line);
                    lastChannel = ch;
                }
            }
        }

        List<LiveGroup> out = new ArrayList<>();
        for (LiveGroup g : map.values()) {
            if (!g.channels.isEmpty()) out.add(g);
        }
        if (out.isEmpty() && isUrl(text)) {
            LiveGroup g = new LiveGroup("直播");
            Channel c = new Channel("直播源", "直播");
            c.addUrl(text);
            g.channels.add(c);
            out.add(g);
        }
        return out;
    }

    private static Channel findChannel(LiveGroup g, String name) {
        for (Channel c : g.channels) {
            if (c.name.equals(name)) return c;
        }
        return null;
    }

    private static void addSources(Channel ch, String rest) {
        if (rest == null) return;
        String value = rest.trim().replace("&amp;", "&");
        if (value.isEmpty()) return;
        // 请求头 JSON 里的逗号和 # 都不是多线路分隔符。
        if (value.toLowerCase(Locale.US).contains("#headers#")) {
            if (isUrl(value)) ch.addUrl(value);
            return;
        }
        int start = 0;
        for (int i = 0; i <= value.length(); i++) {
            boolean end = i == value.length();
            if (!end && value.charAt(i) != ',' && value.charAt(i) != '，') continue;
            if (!end && !isUrl(value.substring(i + 1).trim())) continue;
            addHashSources(ch, value.substring(start, i).trim());
            start = i + 1;
        }
    }

    /** 只有 # 后紧跟另一个完整 URL 才拆线路，保留普通 URL 锚点及 | 请求头。 */
    private static void addHashSources(Channel ch, String value) {
        int start = 0;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) != '#') continue;
            String next = value.substring(i + 1).trim();
            if (!isUrl(next)) continue;
            addSource(ch, value.substring(start, i));
            start = i + 1;
        }
        addSource(ch, value.substring(start));
    }

    private static void addSource(Channel ch, String value) {
        String url = value == null ? "" : value.trim();
        if (isUrl(url)) ch.addUrl(url);
    }

    /** M3U 属性兼容双引号、单引号与未加引号三种写法。 */
    private static String attr(String line, String name) {
        Pattern pattern = Pattern.compile("(?:^|\\s)" + Pattern.quote(name)
                + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s,]+))", Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(line);
        if (!matcher.find()) return null;
        for (int i = 1; i <= 3; i++) {
            String value = matcher.group(i);
            if (value != null && !value.trim().isEmpty()) return value.trim();
        }
        return null;
    }

    /** 取引号外第一个逗号后的频道名，频道名里的后续逗号原样保留。 */
    private static String extInfName(String line) {
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if (c == '\"' || c == '\'') {
                quote = c;
            } else if (c == ',') {
                return line.substring(i + 1).trim();
            }
        }
        return "";
    }

    private static List<LiveGroup> parseM3u(String text) {
        LinkedHashMap<String, LiveGroup> map = new LinkedHashMap<>();
        LiveGroup cur = new LiveGroup("未分组");
        map.put(cur.name, cur);
        String pendingName = null;
        String pendingGroup = null;
        String pendingLogo = null;
        String pendingHeaders = null;

        for (String raw : text.split("\\r?\\n")) {
            String line = raw.replace("\uFEFF", "").trim();
            if (line.isEmpty()) continue;
            String upper = line.toUpperCase(Locale.US);

            if (upper.startsWith("#EXTINF")) {
                pendingName = attr(line, "tvg-name");
                pendingGroup = attr(line, "group-title");
                if (pendingGroup == null) pendingGroup = attr(line, "group");
                pendingLogo = attr(line, "tvg-logo");
                if (pendingLogo == null) pendingLogo = attr(line, "logo");
                if (pendingName == null || pendingName.isEmpty()) pendingName = extInfName(line);
                pendingHeaders = null;
                continue;
            }
            if (upper.startsWith("#EXTGRP:")) {
                pendingGroup = line.substring(8).trim();
                continue;
            }
            if (upper.startsWith("#EXTHTTP:")) {
                // 常见写法：#EXTHTTP:{"User-Agent":"...","Referer":"..."}，用于防盗链/防劫持
                String json = line.substring(9).trim();
                try {
                    org.json.JSONObject o = new org.json.JSONObject(json);
                    java.util.Iterator<String> it = o.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        String v = o.optString(k, "");
                        if (k == null || k.isEmpty() || v == null || v.isEmpty()) continue;
                        if ("http-user-agent".equalsIgnoreCase(k)) k = "User-Agent";
                        else if ("http-referrer".equalsIgnoreCase(k)
                                || "http-referer".equalsIgnoreCase(k)) k = "Referer";
                        else if ("http-cookie".equalsIgnoreCase(k)) k = "Cookie";
                        else if ("http-origin".equalsIgnoreCase(k)) k = "Origin";
                        if (k.toLowerCase(Locale.US).startsWith("http-")) continue;
                        pendingHeaders = (pendingHeaders == null ? "" : pendingHeaders + "&")
                                + k + "=" + java.net.URLEncoder.encode(v, "UTF-8");
                    }
                } catch (Exception ignored) {
                }
                continue;
            }
            if (upper.startsWith("#EXTVLCOPT:")) {
                String opt = line.substring(11).trim();
                int eq = opt.indexOf('=');
                if (eq > 0) {
                    String k = opt.substring(0, eq).trim();
                    String v = opt.substring(eq + 1).trim();
                    if ("http-user-agent".equalsIgnoreCase(k)) k = "User-Agent";
                    else if ("http-referrer".equalsIgnoreCase(k) || "http-referer".equalsIgnoreCase(k)) k = "Referer";
                    else if ("http-cookie".equalsIgnoreCase(k)) k = "Cookie";
                    else if ("http-origin".equalsIgnoreCase(k)) k = "Origin";
                    else if (k.toLowerCase(Locale.US).startsWith("http-")) continue;
                    pendingHeaders = (pendingHeaders == null ? "" : pendingHeaders + "&")
                            + k + "=" + Net.encode(v);
                }
                continue;
            }
            if (line.startsWith("#")) continue;
            if (!isUrl(line)) continue;

            String g = pendingGroup == null || pendingGroup.isEmpty() ? "未分组" : pendingGroup.trim();
            LiveGroup group = map.get(g);
            if (group == null) {
                group = new LiveGroup(g);
                map.put(g, group);
            }
            String name = pendingName == null || pendingName.isEmpty() ? ("频道" + (group.channels.size() + 1)) : pendingName.trim();
            Channel ch = findChannel(group, name);
            if (ch == null) {
                ch = new Channel(name, g);
                ch.logo = pendingLogo;
                group.channels.add(ch);
            }
            addSources(ch, pendingHeaders == null ? line : line + "|" + pendingHeaders);
            pendingName = null;
            pendingGroup = null;
            pendingLogo = null;
            pendingHeaders = null;
        }

        List<LiveGroup> out = new ArrayList<>();
        for (LiveGroup g : map.values()) {
            if (!g.channels.isEmpty()) out.add(g);
        }
        return out;
    }
}
