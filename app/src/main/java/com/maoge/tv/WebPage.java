package com.maoge.tv;

import android.content.Context;

import java.util.Locale;

/**
 * 网页接口识别：直播 / 点播接口地址本身是网页时，交给全屏 WebView 打开，
 * 不再按频道列表或点播配置解析。
 */
final class WebPage {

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

    /** 裸域名地址（如 https://xxx.top 或 https://xxx.top/）：远程配置网页接口时最常见。 */
    static boolean looksLikeBareHost(String url) {
        if (url == null) return false;
        String low = url.trim().toLowerCase(Locale.US);
        int scheme;
        if (low.startsWith("https://")) scheme = 8;
        else if (low.startsWith("http://")) scheme = 7;
        else return false;
        String rest = low.substring(scheme);
        int cut = rest.indexOf('?');
        if (cut >= 0) rest = rest.substring(0, cut);
        cut = rest.indexOf('#');
        if (cut >= 0) rest = rest.substring(0, cut);
        int slash = rest.indexOf('/');
        return slash < 0 || slash == rest.length() - 1;
    }

    /** 明确的媒体直链；其余已声明为网页的频道线路交给 WebView。 */
    static boolean isMediaUrl(String url) {
        if (url == null) return false;
        String low = url.trim().toLowerCase(Locale.US);
        if (low.startsWith("rtmp://") || low.startsWith("rtsp://")
                || low.startsWith("udp://") || low.startsWith("rtp://")) return true;
        String[] extensions = {".m3u8", ".mpd", ".mp4", ".m4v", ".flv", ".ts",
                ".m2ts", ".mkv", ".mp3", ".m4a", ".aac"};
        for (String extension : extensions) {
            if (low.contains(extension)) return true;
        }
        return false;
    }

    /** 网页接口显示名：同一类接口的自定义名称优先，其次域名，最后用 fallback。 */
    static String name(Context c, String slot, String url, String fallback) {
        String n = Prefs.sourceName(c, slot, url);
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
}
