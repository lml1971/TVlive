package com.tvlive;

import java.util.ArrayList;
import java.util.List;

public class M3UParser {

    /** 兼容两种格式：
     *  1) 标准 M3U：#EXTINF:-1 tvg-name="CCTV1",CCTV1  \n  http://...m3u8
     *  2) 纯列表：每行一个直链 url（无 #EXTINF），名称取末段
     */
    public static List<Channel> parse(String content) {
        List<Channel> list = new ArrayList<>();
        if (content == null) return list;

        String[] lines = content.split("\\r?\\n");
        String pendingName = null;

        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#EXTM3U")) continue;

            if (line.startsWith("#EXTINF")) {
                // 逗号后面是频道名
                int comma = line.indexOf(',');
                if (comma >= 0 && comma < line.length() - 1) {
                    pendingName = line.substring(comma + 1).trim();
                } else {
                    pendingName = null;
                }
                continue;
            }

            if (line.startsWith("#")) continue; // 其它注释行跳过

            // 这一行是播放地址
            String url = line;
            String name = pendingName != null ? pendingName : guessName(url);
            list.add(new Channel(name, url));
            pendingName = null;
        }
        return list;
    }

    private static String guessName(String url) {
        try {
            String path = url.split("\\?")[0];
            int slash = path.lastIndexOf('/');
            String seg = slash >= 0 ? path.substring(slash + 1) : path;
            int dot = seg.lastIndexOf('.');
            if (dot > 0) seg = seg.substring(0, dot);
            return seg.isEmpty() ? "频道" : seg;
        } catch (Exception e) {
            return "频道";
        }
    }
}
