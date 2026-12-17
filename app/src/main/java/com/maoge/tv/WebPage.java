package com.maoge.tv;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 网页接口识别：直播 / 点播接口地址本身是网页时，交给全屏 WebView 打开，
 * 不再按频道列表或点播配置解析。
 */
final class WebPage {

    /** 网页里的频道链接，如 tv.cctv.com/live/ 上的 CCTV-1 ~ CCTV-17。 */
    private static final Pattern LINK = Pattern.compile(
            "<a\\s[^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TAG = Pattern.compile("<[^>]+>");
    private static final int MAX_CHANNELS = 200;
    private static final int MAX_NAME = 40;

    private WebPage() {
    }

    /** 判断接口返回的是网页而不是播放列表 / 配置：排除 m3u8 与 XML。 */
    static boolean isPage(String text) {
        if (text == null) return false;
        String s = text.trim();
        if (s.startsWith("\uFEFF")) s = s.substring(1).trim();
        if (s.isEmpty()) return false;
        if (s.length() > 1024) s = s.substring(0, 1024);
        String low = s.toLowerCase(Locale.US);
        if (low.startsWith("<?xml") || low.startsWith("#extm3u")) return false;
        return low.startsWith("<!doctype html") || low.startsWith("<html")
                || low.contains("<head") || low.contains("<body");
    }

    /** 地址形态像网页：.html/.htm/.shtml 或目录形式（以 / 结尾）。 */
    static boolean looksLikeUrl(String url) {
        if (url == null) return false;
        String low = url.trim().toLowerCase(Locale.US);
        int cut = low.indexOf('?');
        if (cut > 0) low = low.substring(0, cut);
        cut = low.indexOf('#');
        if (cut > 0) low = low.substring(0, cut);
        return low.endsWith(".html") || low.endsWith(".htm")
                || low.endsWith(".shtml") || low.endsWith("/");
    }

    /** 网页接口显示名：内置 / 自定义名称优先，其次域名，最后用 fallback。 */
    static String name(Context c, String url, String fallback) {
        String n = Prefs.sourceName(c, url);
        if (n == null || n.trim().isEmpty()) {
            try {
                java.net.URI u = new java.net.URI(url);
                n = u.getHost();
            } catch (Exception ignored) {
            }
        }
        if (n == null || n.trim().isEmpty()) n = fallback;
        return n == null ? "" : n.trim();
    }

    /**
     * 网页接口里的频道链接：同域、路径在 /live/ 下、链接带可读文字，按页面顺序去重。
     * 例：https://tv.cctv.com/live/ 抽出 CCTV-1 ~ CCTV-17 等频道页。
     */
    static List<Channel> channels(String html, String base) {
        List<Channel> out = new ArrayList<>();
        if (html == null || html.isEmpty() || base == null || base.trim().isEmpty()) return out;
        String host = hostOf(base);
        String self = pathOf(base);
        if (host == null) return out;
        Matcher m = LINK.matcher(html);
        while (m.find() && out.size() < MAX_CHANNELS) {
            String url = resolve(base, m.group(1));
            if (url == null || !host.equals(hostOf(url))) continue;
            String path = pathOf(url);
            if (path == null || !path.startsWith("/live/") || path.equals(self)) continue;
            String name = plain(m.group(2));
            if (name.isEmpty() || name.length() > MAX_NAME) continue;
            boolean dup = false;
            for (Channel c : out) {
                if (c.urls.contains(url)) {
                    dup = true;
                    break;
                }
            }
            if (dup) continue;
            Channel c = new Channel(name, "网页直播");
            c.web = true;
            c.addUrl(url);
            out.add(c);
        }
        return out;
    }

    private static String resolve(String base, String href) {
        String h = href == null ? "" : href.trim();
        if (h.isEmpty() || h.startsWith("#") || h.toLowerCase(Locale.US).startsWith("javascript:")) {
            return null;
        }
        try {
            java.net.URI u = new java.net.URI(base).resolve(h);
            String scheme = u.getScheme();
            if (scheme == null) return null;
            scheme = scheme.toLowerCase(Locale.US);
            if (!"http".equals(scheme) && !"https".equals(scheme)) return null;
            return u.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String hostOf(String url) {
        try {
            String h = new java.net.URI(url).getHost();
            return h == null ? null : h.toLowerCase(Locale.US);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String pathOf(String url) {
        try {
            return new java.net.URI(url).getPath();
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 链接文字：去掉标签与常见实体，压缩空白。 */
    private static String plain(String html) {
        String s = TAG.matcher(html).replaceAll(" ");
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">");
        return s.replaceAll("\\s+", " ").trim();
    }
}
