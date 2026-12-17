package com.maoge.tv;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 央视网页直播适配（https://tv.cctv.com/live/）：
 * 1. 从频道列表页解析 CCTV-1 综合 … CCTV-17 农业农村等频道，放进直播频道墙；
 * 2. 频道先以 cctv://&lt;频道id&gt; 占位，点击后实时向央视接口解析 HLS 地址再起播；
 * 3. 解析失败时退回打开该频道的网页直播，旧行为不受影响。
 */
final class CctvLive {

    private static final String API = "https://vdn.live.cntv.cn/api2/live.do?channel=";
    private static final String PAGE = "https://tv.cctv.com/live/";
    private static final String SCHEME = "cctv://";

    private static final Pattern LINK = Pattern.compile(
            "<a[^>]+href=[\"'](?:https?:)?//tv\\.cctv\\.(?:com|cn)/live/([a-z0-9]+)(?:/[^\"']*)?[\"'][^>]*>(.*?)</a>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TAG = Pattern.compile("<[^>]+>");
    private static final Pattern ID = Pattern.compile("^cctv[a-z0-9]*$");

    private CctvLive() {
    }

    /** 是否是央视直播网页（频道列表页或单个频道页）。 */
    static boolean isLivePage(String url) {
        if (url == null) return false;
        try {
            java.net.URI u = new java.net.URI(url.trim());
            String host = u.getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.US);
            if (!host.equals("tv.cctv.com") && !host.equals("tv.cctv.cn")) return false;
            String path = u.getPath();
            return path != null && (path.equals("/live") || path.startsWith("/live/"));
        } catch (Exception e) {
            String s = url.trim().toLowerCase(Locale.US);
            return s.contains("tv.cctv.com/live") || s.contains("tv.cctv.cn/live");
        }
    }

    /** 解析频道列表；页面结构变化时返回空列表，由调用方回退到普通网页直播。 */
    static List<LiveGroup> parse(String html) {
        if (html == null || html.trim().isEmpty()) return Collections.emptyList();
        LiveGroup group = new LiveGroup("央视");
        Set<String> seen = new LinkedHashSet<>();
        Matcher m = LINK.matcher(html);
        while (m.find()) {
            String id = m.group(1) == null ? "" : m.group(1).toLowerCase(Locale.US);
            if (!ID.matcher(id).matches() || seen.contains(id)) continue;
            String name = cleanName(m.group(2));
            if (name.isEmpty() || !name.toUpperCase(Locale.US).startsWith("CCTV")) continue;
            seen.add(id);
            Channel c = new Channel(name, group.name);
            c.addUrl(SCHEME + id);
            group.channels.add(c);
        }
        if (group.channels.isEmpty()) return Collections.emptyList();
        List<LiveGroup> out = new ArrayList<>();
        out.add(group);
        return out;
    }

    static boolean isApiUrl(String url) {
        return url != null && url.trim().startsWith(SCHEME);
    }

    static String channelId(String url) {
        if (!isApiUrl(url)) return "";
        return url.trim().substring(SCHEME.length()).trim();
    }

    /** 频道对应的网页地址，接口解析失败时用 WebView 打开。 */
    static String pageUrl(String id) {
        String cid = id == null ? "" : id.trim();
        if (cid.isEmpty()) return PAGE;
        if ("cctveurope".equals(cid)) return PAGE + "cctveurope/index.shtml";
        return PAGE + cid + "/";
    }

    /**
     * 向央视直播接口解析真实 HLS 地址。
     * 返回按优先级排好的 m3u8 列表（hls1 为默认线路，其余作为换线备用）。
     */
    static List<String> resolve(String id) throws Exception {
        String cid = id == null ? "" : id.trim().toLowerCase(Locale.US);
        if (!ID.matcher(cid).matches()) throw new IOException("频道参数无效");
        // channel 参数必须保持 pd:// 原样，URL 编码后接口会判定频道不存在
        String raw = Net.getSmart(API + "pd://cctv_p2p_hd" + cid + "&client=html5");
        JSONObject o = new JSONObject(jsonBody(raw));
        if (!"yes".equalsIgnoreCase(o.optString("ack"))) {
            String msg = o.optString("tip_msg", "");
            throw new IOException(msg.isEmpty() ? "央视直播接口未返回可用地址" : msg);
        }
        JSONObject hls = o.optJSONObject("hls_url");
        if (hls == null) throw new IOException("央视直播接口没有 HLS 地址");
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        addHls(urls, hls, "hls1");
        addHls(urls, hls, "hls4");
        addHls(urls, hls, "hls2");
        addHls(urls, hls, "hls6");
        java.util.Iterator<String> keys = hls.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            if (k != null && k.startsWith("hls")) addHls(urls, hls, k);
        }
        if (urls.isEmpty()) throw new IOException("央视直播接口没有可播放的 m3u8");
        return new ArrayList<>(urls);
    }

    private static void addHls(Set<String> out, JSONObject hls, String key) {
        String u = hls.optString(key, "").trim();
        if (u.isEmpty()) return;
        String low = u.toLowerCase(Locale.US);
        if (!low.startsWith("http") || !low.contains(".m3u8")) return;
        if (low.contains("yangshi") || low.contains("/audio/")) return;
        out.add(u);
    }

    /** 接口有时会把 JSON 包在脚本里（var html5VideoData = '{...}'），截取最外层对象。 */
    private static String jsonBody(String raw) {
        String s = raw == null ? "" : raw.trim();
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        return start >= 0 && end > start ? s.substring(start, end + 1) : s;
    }

    private static String cleanName(String html) {
        String s = TAG.matcher(html == null ? "" : html).replaceAll(" ");
        s = s.replace("&nbsp;", " ").replace("&amp;", "&")
                .replace("&quot;", "\"").replace("&#39;", "'");
        return s.replaceAll("\\s+", " ").trim();
    }
}
