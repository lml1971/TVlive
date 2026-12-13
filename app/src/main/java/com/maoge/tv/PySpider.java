package com.maoge.tv;

import android.content.Context;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/** 基于 Chaquopy 的内置 Python 爬虫运行时。 */
public final class PySpider {

    private static final Set<String> INITED = new HashSet<>();
    /** tvspider 只持有一个全局 _spider，load→call 必须串行，避免多线程互相串台。 */
    private static final Object LOCK = new Object();

    private PySpider() {
    }

    public static boolean available() {
        try {
            return Python.getInstance() != null;
        } catch (Throwable t) {
            return false;
        }
    }

    public static String home(VodSite site) throws Exception {
        return call(site, "homeContent", true);
    }

    public static String homeVideo(VodSite site) throws Exception {
        return call(site, "homeVideoContent");
    }

    public static String category(VodSite site, String tid, int page) throws Exception {
        return call(site, "categoryContent", tid == null ? "" : tid,
                String.valueOf(Math.max(1, page)), true, pythonDict());
    }

    public static String detail(VodSite site, String id) throws Exception {
        return call(site, "detailContent", pythonList(id == null ? "" : id));
    }

    public static String search(VodSite site, String word) throws Exception {
        return call(site, "searchContent", word == null ? "" : word, false, "1");
    }

    public static String player(VodSite site, String flag, String id) throws Exception {
        return call(site, "playerContent", flag == null ? "" : flag,
                id == null ? "" : id, pythonList());
    }

    /** TVBox 脚本会对参数取下标或调用 dict.get，必须传 Python 原生容器。 */
    private static PyObject pythonList(String... values) {
        PyObject list = Python.getInstance().getModule("builtins").callAttr("list");
        for (String value : values) list.callAttr("append", value);
        return list;
    }

    private static PyObject pythonDict() {
        return Python.getInstance().getModule("builtins").callAttr("dict");
    }

    private static String call(VodSite site, String method, Object... args) throws Exception {
        synchronized (LOCK) {
            Context ctx = App.ctx();
            String path = ensureScript(ctx, site.api);
            Python py = Python.getInstance();
            PyObject mod = py.getModule("tvspider");
            mod.callAttr("load", path);
            if (INITED.add(site.key + "|" + path)) {
                try {
                    mod.callAttr("call", "init", site.ext == null ? "" : site.ext);
                } catch (Throwable ignored) {
                }
            }
            Object[] all = new Object[args.length + 1];
            all[0] = method;
            for (int i = 0; i < args.length; i++) {
                all[i + 1] = args[i] instanceof PyObject
                        ? args[i] : PyObject.fromJava(args[i]);
            }
            PyObject res = mod.callAttr("call", all);
            return res == null ? "" : res.toString();
        }
    }

    private static String ensureScript(Context ctx, String url) throws Exception {
        if (url == null) throw new Exception("Python 脚本地址无效");
        boolean local = LocalConfig.isLocal(url);
        String low = url.toLowerCase();
        if (!local && !low.startsWith("http://") && !low.startsWith("https://")) {
            throw new Exception("Python 脚本地址无效");
        }
        String code = local
                ? new String(LocalConfig.readBytes(ctx, url), StandardCharsets.UTF_8) : null;
        File dir = new File(ctx.getFilesDir(), "py");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        // 本地文件按内容生成缓存名，重新导入同名文件后能立即加载新版本。
        File f = new File(dir, Util.md5(local ? url + "|" + code : url) + ".py");
        if (!f.exists() || f.length() < 16) {
            if (code == null) code = Net.get(url);
            if (code == null || code.trim().isEmpty()) throw new Exception("Python 脚本下载为空");
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(code.getBytes(StandardCharsets.UTF_8));
            }
        }
        return f.getAbsolutePath();
    }

    public static void clear() {
        INITED.clear();
        try {
            if (Python.isStarted()) {
                Python.getInstance().getModule("tvspider").callAttr("reset");
            }
        } catch (Throwable ignored) {
        }
    }
}
