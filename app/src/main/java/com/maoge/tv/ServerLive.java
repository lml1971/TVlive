package com.maoge.tv;

import android.content.Context;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;

import java.io.File;

/**
 * 服务端型直播脚本：在 App 内启动本地 HTTP 服务（如 ysp-live），
 * 再读取 http://127.0.0.1:端口/all.m3u 作为直播源。
 */
public final class ServerLive {

    private ServerLive() {
    }

    public static String fetch(Context c, String scriptUrl) throws Exception {
        if (!PySpider.available()) throw new Exception("Python 运行时不可用");
        File dir = new File(c.getFilesDir(), "serverlive");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        PyObject mod = Python.getInstance().getModule("serverlive");
        PyObject r = mod.callAttr("start",
                scriptUrl == null ? "" : scriptUrl.trim(), dir.getAbsolutePath());
        String text = r == null ? "" : r.toString();
        if (text == null || text.trim().isEmpty() || "None".equals(text)) {
            throw new Exception("本地直播服务没有返回频道");
        }
        return text;
    }
}
