package com.github.catvod;

import android.content.Context;
import android.widget.Toast;

/**
 * TVBox catvod SDK 兼容层：给第三方 jar 爬虫提供宿主能力。
 * 这里只做最小实现，供 com.github.catvod.* 下的兼容类调用。
 */
public final class Runtime {

    private static Context context;

    private Runtime() {
    }

    /** 由 JarSpider 在加载 jar 前注入应用上下文。 */
    public static void init(Context c) {
        if (c != null) context = c.getApplicationContext();
    }

    public static Context context() {
        if (context != null) return context;
        try {
            return com.maoge.tv.App.ctx();
        } catch (Throwable t) {
            return null;
        }
    }

    public static void toast(String msg) {
        try {
            Context c = context();
            if (c != null) Toast.makeText(c, msg, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }
}
