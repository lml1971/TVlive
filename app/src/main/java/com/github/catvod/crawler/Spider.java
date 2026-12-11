package com.github.catvod.crawler;

import android.app.Activity;
import android.content.Context;

import com.github.catvod.net.Net;
import com.github.catvod.utils.Dialog;
import com.github.catvod.utils.Js;
import com.github.catvod.utils.Local;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * TVBox Spider 基类兼容实现。
 * 第三方 jar 里的爬虫继承本类并覆写 homeContent/categoryContent 等方法，
 * 因此这里的字段名、方法签名必须与 catvod SDK 保持一致。
 */
public class Spider {

    public String siteKey = "";
    public Net net = new Net();
    public Local local = new Local();
    public Js js = new Js();

    public void init(Context context, String extend) {
    }

    public void init(Context context) {
    }

    /** 部分爬虫（如 ztha 系 Guard）用 action 做扩展指令。 */
    public String action(String action) {
        return "";
    }

    public String homeContent(boolean filter) {
        return "";
    }

    public String homeVideoContent() {
        return "";
    }

    public String categoryContent(String tid, String pg, boolean filter,
                                  HashMap<String, String> extend) {
        return "";
    }

    public String detailContent(List<String> ids) {
        return "";
    }

    public String searchContent(String key, boolean quick) {
        return "";
    }

    public String searchContent(String key, boolean quick, String pg) {
        return "";
    }

    public String playerContent(String flag, String id, List<String> vipFlags) {
        return "";
    }

    public String playerContent(String flag, String id) {
        return "";
    }

    public boolean manualVideoCheck() {
        return false;
    }

    public boolean isVideoFormat(String url) {
        return false;
    }

    public Object[] proxyLocal(HashMap<String, String> params) {
        return null;
    }

    public void destroy() {
    }

    public JSONObject dialog(JSONObject object) {
        return object;
    }

    public JSONObject dialog(JSONObject object, Dialog.Callback callback) {
        return object;
    }

    public String proxyUrl(Map<String, String> params) {
        return "";
    }

    public String danmakuUrl(String url) {
        return "";
    }

    public Activity getActivity() {
        return null;
    }
}
