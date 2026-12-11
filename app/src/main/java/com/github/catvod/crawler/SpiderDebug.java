package com.github.catvod.crawler;

import android.util.Log;

/** TVBox SpiderDebug 兼容实现：把爬虫日志转到 logcat。 */
public final class SpiderDebug {

    private static final String TAG = "SpiderDebug";

    private SpiderDebug() {
    }

    public static void log(String msg) {
        Log.d(TAG, msg == null ? "" : msg);
    }

    public static void log(Throwable t) {
        Log.w(TAG, t == null ? "" : t.toString());
    }
}
