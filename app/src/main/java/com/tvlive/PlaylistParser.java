package com.tvlive;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.ArrayList;

/** 直播源解析：M3U（#EXTINF）与 TXT（名字,地址）自动识别，同名频道合并为多线路 */
public class PlaylistParser {

    public static ArrayList<Channel> parse(String text) {
        ArrayList<Channel> out = new ArrayList<>();
        if (text == null) return out;
        boolean m3u = text.contains("#EXTINF");
        try (BufferedReader br = new BufferedReader(new StringReader(text))) {
            if (m3u) parseM3u(br, out); else parseTxt(br, out);
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void parseM3u(BufferedReader br, ArrayList<Channel> out) throws Exception {
        String line, name = null, group = null;
        while ((line = br.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXTINF")) {
                name = cut(line, "group-title=\"");
                group = null;
                int i = line.lastIndexOf(',');
                if (i >= 0 && i + 1 < line.length()) {
                    String n = line.substring(i + 1).trim();
                    if (!n.isEmpty()) name = n;
                }
                if (name == null || name.isEmpty()) name = "频道";
            } else if (!line.startsWith("#") && name != null) {
                add(out, name, group, line);
                name = null;
            }
        }
    }

    private static void parseTxt(BufferedReader br, ArrayList<Channel> out) throws Exception {
        String line;
        String currentGroup = "";
        while ((line = br.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                if (line.contains("#genre#")) {
                    int c = line.indexOf(',');
                    if (c > 0 && c + 1 < line.length()) currentGroup = line.substring(c + 1).trim();
                }
                continue;
            }
            String[] p = split(line);
            if (p.length == 2) add(out, p[0], currentGroup, p[1]);
            else if (p.length == 3) add(out, p[0], p[1], p[2]);
            else if (p.length == 1 && p[0].startsWith("http")) add(out, "频道" + (out.size() + 1), currentGroup, p[0]);
        }
    }

    private static void add(ArrayList<Channel> out, String name, String group, String url) {
        for (Channel c : out) {
            if (c.name.equals(name)) { c.addUrl(url); return; }
        }
        out.add(new Channel(name, group, url));
    }

    private static String cut(String s, String key) {
        int i = s.indexOf(key);
        if (i < 0) return null;
        int from = i + key.length();
        int end = s.indexOf('"', from);
        return end > from ? s.substring(from, end).trim() : null;
    }

    /** 兼容中英文逗号与顿号 */
    private static String[] split(String s) {
        String t = s.replace('，', ',').replace('、', ',');
        ArrayList<String> parts = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) == ',') { parts.add(t.substring(start, i).trim()); start = i + 1; }
        }
        parts.add(t.substring(start).trim());
        ArrayList<String> res = new ArrayList<>();
        for (String p : parts) if (!p.isEmpty()) res.add(p);
        return res.toArray(new String[0]);
    }
}
