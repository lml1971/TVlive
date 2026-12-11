package com.github.catvod.net;

import java.util.HashMap;
import java.util.Map;

/** TVBox NetOptions 兼容占位，仅 jar 用到的 from(url) 需要工作。 */
public class NetOptions {

    public String url = "";
    public String method = "GET";
    public String body;
    public Map<String, String> headers = new HashMap<>();

    public static NetOptions from(String url) {
        NetOptions o = new NetOptions();
        o.url = url == null ? "" : url;
        return o;
    }
}
