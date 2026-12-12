package com.maoge.tv;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** 豆瓣热门海报。豆瓣只负责展示，播放详情仍由 TVBox 站点按片名匹配。 */
final class DoubanApi {

    private static final int PAGE_SIZE = 20;

    private DoubanApi() {
    }

    /**
     * 首页豆瓣热播：国产最新电视剧、国产最新电影排最前面，再用豆瓣热门补足。
     * 第 2 页起继续豆瓣热门，保证下滑仍能翻页。
     */
    static List<VodItem> home(VodSite site, int page) throws Exception {
        int safePage = Math.max(1, page);
        List<VodItem> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (safePage == 1) {
            add(out, seen, fetch(site, "tv", "国产剧", "time", 0, 10), "国产剧最新");
            add(out, seen, fetch(site, "movie", "华语", "time", 0, 10), "华语新片");
            if (out.size() < PAGE_SIZE) {
                add(out, seen, fetch(site, "movie", "热门", "recommend", 0, PAGE_SIZE), "豆瓣热门");
            }
        } else {
            add(out, seen, fetch(site, "movie", "热门", "recommend",
                    (safePage - 1) * PAGE_SIZE, PAGE_SIZE), "豆瓣热门");
        }
        if (out.isEmpty()) throw new Exception("豆瓣返回格式不正确");
        return out;
    }

    private static void add(List<VodItem> out, Set<String> seen, List<VodItem> items, String label) {
        for (VodItem item : items) {
            String key = item.name == null ? "" : item.name.trim();
            if (key.isEmpty() || !seen.add(key)) continue;
            item.remarks = item.remarks == null || item.remarks.isEmpty()
                    ? label : label + " · " + item.remarks;
            out.add(item);
        }
    }

    private static List<VodItem> fetch(VodSite site, String type, String tag, String sort,
                                       int start, int limit) {
        List<VodItem> out = new ArrayList<>();
        try {
            String url = "https://movie.douban.com/j/search_subjects?type=" + type
                    + "&tag=" + Net.encode(tag) + "&sort=" + sort
                    + "&page_limit=" + limit + "&page_start=" + Math.max(0, start);
            OkHttpClient client = Net.api().newBuilder()
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)
                    .callTimeout(18, TimeUnit.SECONDS)
                    .build();
            Request request = Net.request(url, null)
                    .header("Referer", "https://movie.douban.com/")
                    .header("Accept", "application/json, text/javascript, */*; q=0.01")
                    .build();
            String text;
            try (Response response = client.newCall(request).execute()) {
                if (!response.isSuccessful()) return out;
                ResponseBody body = response.body();
                text = body == null ? "" : body.string();
            }
            JSONArray subjects = new JSONObject(JsonUtil.clean(text)).optJSONArray("subjects");
            if (subjects == null) return out;
            for (int i = 0; i < subjects.length(); i++) {
                JSONObject subject = subjects.optJSONObject(i);
                if (subject == null) continue;
                String name = JsonUtil.optString(subject, "title", "name");
                if (name.isEmpty()) continue;
                VodItem item = new VodItem();
                item.id = "douban:" + JsonUtil.optString(subject, "id", "url");
                item.name = name;
                item.pic = JsonUtil.optString(subject, "cover", "pic");
                String rate = JsonUtil.optString(subject, "rate", "rating");
                item.remarks = rate.isEmpty() || "0.0".equals(rate) ? "" : "豆瓣 " + rate + " 分";
                item.area = "豆瓣";
                item.site = site;
                if (!VodFilter.isAdult(item)) out.add(item);
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
