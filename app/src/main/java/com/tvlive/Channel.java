package com.tvlive;

import java.util.ArrayList;
import java.util.List;

public class Channel {

    /** 频道名 */
    public String name;
    /** 分组名，可能为空串 */
    public String group;
    /** 第一个可用地址，保留给只认单地址的旧代码使用 */
    public String url;
    /** 该频道的全部地址（同名频道合并后会有多个源） */
    public final List<String> urls = new ArrayList<>();

    /** 旧版两参构造，保留兼容 */
    public Channel(String name, String url) {
        this.name = name;
        this.group = "";
        this.url = url;
        if (url != null && !url.trim().isEmpty()) {
            this.urls.add(url.trim());
        }
    }

    /** 新版三参构造，PlaylistParser 使用 */
    public Channel(String name, String group, String url) {
        this.name = name;
        this.group = (group == null) ? "" : group;
        addUrl(url);
    }

    /** 追加一个播放地址，自动去重；首次调用时同时写入 url 字段 */
    public void addUrl(String u) {
        if (u == null) return;
        u = u.trim();
        if (u.isEmpty()) return;
        if (!urls.contains(u)) {
            urls.add(u);
        }
        if (url == null || url.isEmpty()) {
            url = u;
        }
    }

    public String getName() {
        return name;
    }

    public String getGroup() {
        return group;
    }

    public String getUrl() {
        return url;
    }

    public List<String> getUrls() {
        return urls;
    }

    @Override
    public String toString() {
        return name == null ? "" : name;
    }
}
