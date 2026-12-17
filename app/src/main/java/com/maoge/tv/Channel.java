package com.maoge.tv;

import java.util.ArrayList;
import java.util.List;

public class Channel {

    public String name;
    public String group;
    public String logo;
    /** 网页直播：接口地址本身是一个网页，起播时用全屏 WebView 打开。 */
    public boolean web;
    public final List<String> urls = new ArrayList<>();

    public Channel(String name, String group) {
        this.name = name == null ? "" : name.trim();
        this.group = group == null ? "" : group.trim();
    }

    public void addUrl(String url) {
        if (url == null) return;
        String u = url.trim();
        if (u.isEmpty()) return;
        if (!urls.contains(u)) urls.add(u);
    }

    public String key() {
        return group + "\u0001" + name;
    }
}
