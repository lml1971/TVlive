package com.maoge.tv;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 解析点播配置里的 lives：type 0/外链直接抓取，type 3/脚本执行后取频道。
 */
public final class ConfigLives {

    private static final String TAG = "ConfigLives";

    private ConfigLives() {
    }

    public static List<LiveGroup> parse(Context c, String configText) {
        List<LiveGroup> all = new ArrayList<>();
        if (configText == null || configText.trim().isEmpty()) return all;
        JSONObject root;
        try {
            root = new JSONObject(JsonUtil.unpack(configText));
        } catch (Exception e) {
            return all;
        }
        JSONArray lives = root.optJSONArray("lives");
        if (lives == null) return all;

        for (int i = 0; i < lives.length(); i++) {
            JSONObject item = lives.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("name", "").trim();
            String api = item.optString("api", "").trim();
            String url = item.optString("url", "").trim();
            String ext = extString(item.opt("ext"));
            int type = item.optInt("type", 0);
            try {
                String text;
                if (!api.isEmpty() && isScript(api, type)) {
                    text = LiveScript.fetchApi(c, api, ext, url);
                } else if (!url.isEmpty()) {
                    text = Net.getSmart(url);
                } else if (item.optJSONArray("channels") != null) {
                    text = inlineJson(name, item.optJSONArray("channels"));
                } else {
                    continue;
                }
                if (text == null || text.trim().isEmpty()) {
                    Log.w(TAG, "live empty: " + name);
                    continue;
                }
                List<LiveGroup> parsed = LiveParser.parse(
                        LiveScript.normalize(text), url.isEmpty() ? api : url);
                LiveRepository.merge(all, parsed);
            } catch (Exception e) {
                Log.w(TAG, "live failed: " + name + " " + e);
            }
        }
        return all;
    }

    private static boolean isScript(String api, int type) {
        if (type == 3) return true;
        String low = api.toLowerCase(java.util.Locale.US);
        return low.contains(".py") || low.contains(".js");
    }

    private static String inlineJson(String name, JSONArray channels) {
        try {
            JSONObject g = new JSONObject();
            g.put("name", name.isEmpty() ? "默认" : name);
            g.put("channels", channels);
            JSONArray arr = new JSONArray();
            arr.put(g);
            JSONObject root = new JSONObject();
            root.put("lives", arr);
            return root.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String extString(Object ext) {
        if (ext == null) return "";
        if (ext instanceof JSONObject || ext instanceof JSONArray) return ext.toString();
        String s = String.valueOf(ext).trim();
        return "null".equals(s) ? "" : s;
    }
}
