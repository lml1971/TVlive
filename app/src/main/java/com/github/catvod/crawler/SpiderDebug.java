package com.github.catvod.crawler;

import android.util.Log;

/** 兼容部分 jar 爬虫对 SpiderDebug 的调用。 */
public final class SpiderDebug {

    private SpiderDebug() {
    }

    public static void log(String tag, String msg) {
        Log.d(tag == null ? "Spider" : tag, String.valueOf(msg));
    }

    public static void log(String msg) {
        log("Spider", msg);
    }

    public static void error(String tag, String msg) {
        Log.e(tag == null ? "Spider" : tag, String.valueOf(msg));
    }
}
