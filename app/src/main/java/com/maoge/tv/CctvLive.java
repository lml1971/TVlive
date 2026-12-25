package com.maoge.tv;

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
 * 2. 频道以 cctv://&lt;频道id&gt; 占位，点击后用全屏 WebView 打开官方播放器；
 * 3. 新版动态鉴权和内容保护由官方网页处理，不再直接解码旧接口的受保护流。
 */
final class CctvLive {

    private static final String PAGE = "https://tv.cctv.com/live/";
    private static final String SCHEME = "cctv://";
    /** 央视频网页播放页：播放器比 tv.cctv.com 老版轻量，电视端不卡顿。 */
    private static final String YSP_PAGE = "https://www.yangshipin.cn/tv/home?pid=";

    /** tv.cctv.com 频道 id → 央视频 pid；未收录的频道继续用央视网老页面。 */
    private static String yspPid(String cid) {
        switch (cid) {
            case "cctv1": return "600001859";
            case "cctv2": return "600001800";
            case "cctv3": return "600001801";
            case "cctv4": return "600001814";
            case "cctv5": return "600001818";
            case "cctv6": return "600001802";
            case "cctv7": return "600004092";
            case "cctv8": return "600001803";
            case "cctvjilu": return "600004078";
            case "cctv10": return "600001805";
            case "cctv11": return "600001806";
            case "cctv12": return "600001807";
            case "cctv13": return "600001811";
            case "cctv14": return "600001809";
            case "cctv15": return "600001815";
            case "cctv16": return "600098637";
            case "cctv17": return "600001810";
            default: return "";
        }
    }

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

    /** 频道对应的官方网页地址：优先央视频，未收录的频道回到央视网。 */
    static String pageUrl(String id) {
        String cid = id == null ? "" : id.trim();
        if (cid.isEmpty()) return PAGE;
        String pid = yspPid(cid);
        if (!pid.isEmpty()) return YSP_PAGE + pid;
        if ("cctveurope".equals(cid)) return PAGE + "cctveurope/index.shtml";
        return PAGE + cid + "/";
    }

    /** 央视网老播放页，作为央视频页面打不开时的回退。 */
    static String cctvPageUrl(String id) {
        String cid = id == null ? "" : id.trim();
        if (cid.isEmpty()) return PAGE;
        if ("cctveurope".equals(cid)) return PAGE + "cctveurope/index.shtml";
        return PAGE + cid + "/";
    }

    private static String cleanName(String html) {
        String s = TAG.matcher(html == null ? "" : html).replaceAll(" ");
        s = s.replace("&nbsp;", " ").replace("&amp;", "&")
                .replace("&quot;", "\"").replace("&#39;", "'");
        return s.replaceAll("\\s+", " ").trim();
    }
}
