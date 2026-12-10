package com.maoge.tv;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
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

    static List<VodItem> home(VodSite site, int page) throws Exception {
        int safePage = Math.max(1, page);
        String url = "https://movie.douban.com/j/search_subjects?type=movie&tag="
                + Net.encode("热门") + "&page_limit=" + PAGE_SIZE
                + "&page_start=" + (safePage - 1) * PAGE_SIZE;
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
            if (!response.isSuccessful()) throw new Exception("豆瓣 HTTP " + response.code());
            ResponseBody body = response.body();
            text = body == null ? "" : body.string();
        }
        JSONArray subjects = new JSONObject(JsonUtil.clean(text)).optJSONArray("subjects");
        if (subjects == null) throw new Exception("豆瓣返回格式不正确");

        List<VodItem> out = new ArrayList<>();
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
            item.remarks = rate.isEmpty() || "0.0".equals(rate) ? "豆瓣热门" : "豆瓣 " + rate + " 分";
            item.area = "豆瓣";
            item.site = site;
            if (!VodFilter.isAdult(item)) out.add(item);
        }
        return out;
    }
}
