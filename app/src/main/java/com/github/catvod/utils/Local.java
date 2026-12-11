package com.github.catvod.utils;

import android.content.Context;
import android.content.SharedPreferences;

import com.github.catvod.Runtime;

/** TVBox Local 存储兼容实现：键值都按字符串保存，供爬虫缓存使用。 */
public class Local {

    private static final String NAME = "catvod_local";

    private static SharedPreferences sp() {
        Context c = Runtime.context();
        if (c == null) return null;
        return c.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public void set(String key, String value) {
        SharedPreferences p = sp();
        if (p == null || key == null) return;
        p.edit().putString(key, value == null ? "" : value).apply();
    }

    public String get(String key) {
        SharedPreferences p = sp();
        if (p == null || key == null) return "";
        return p.getString(key, "");
    }

    public void delete(String key) {
        SharedPreferences p = sp();
        if (p == null || key == null) return;
        p.edit().remove(key).apply();
    }
}
