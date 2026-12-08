package com.tvlive;

import java.util.ArrayList;

/** 频道：一个频道可挂多条线路（同名多次出现即为备用源） */
public class Channel {
    public String name;
    public String group = "";
    public final ArrayList<String> urls = new ArrayList<>();
    private int sourceIndex = 0;

    public Channel(String name, String group, String url) {
        this.name = name;
        this.group = group == null ? "" : group;
        if (url != null) urls.add(url);
    }

    public void addUrl(String url) {
        if (url != null && !urls.contains(url)) urls.add(url);
    }

    public void setSourceIndex(int i) {
        if (i >= 0 && i < urls.size()) sourceIndex = i;
    }

    public String currentUrl() {
        if (urls.isEmpty()) return "";
        return urls.get(Math.min(sourceIndex, urls.size() - 1));
    }

    public int sourceCount() {
        return urls.size();
    }

    /** 保持插入顺序的分组列表 */
    public static ArrayList<String> groups(ArrayList<Channel> channels) {
        ArrayList<String> out = new ArrayList<>();
        if (channels == null) return out;
        for (Channel c : channels) {
            String g = c.group == null ? "" : c.group;
            if (g.isEmpty()) g = "默认";
            if (!out.contains(g)) out.add(g);
        }
        return out;
    }
}
