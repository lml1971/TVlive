package com.maoge.tv;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import dalvik.system.DexClassLoader;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * TVBox 专用 jar / csp_ 接口加载器。
 * 通过 DexClassLoader 加载配置自带的 spider jar，并反射调用 TVBox 爬虫方法。
 */
public final class JarSpider {

    private static final String TAG = "JarSpider";
    private static final ExecutorService EXEC = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "jar-spider");
        t.setDaemon(true);
        return t;
    });

    private static final Map<String, DexClassLoader> LOADERS = new HashMap<>();
    private static final Map<String, Object> INSTANCES = new HashMap<>();

    private JarSpider() {
    }

    public static String home(Context c, VodSite site) throws Exception {
        return invoke(c, site, "homeContent", new Object[]{true});
    }

    public static String homeVideo(Context c, VodSite site) throws Exception {
        return invoke(c, site, "homeVideoContent", new Object[0]);
    }

    public static String category(Context c, VodSite site, String tid, int page) throws Exception {
        HashMap<String, String> ext = new HashMap<>();
        return invoke(c, site, "categoryContent",
                new Object[]{tid == null ? "" : tid, String.valueOf(Math.max(1, page)),
                        true, ext});
    }

    public static String detail(Context c, VodSite site, String id) throws Exception {
        List<String> ids = new ArrayList<>();
        ids.add(id);
        return invoke(c, site, "detailContent", new Object[]{ids});
    }

    public static String search(Context c, VodSite site, String word) throws Exception {
        Object[] three = new Object[]{word == null ? "" : word, false, "1"};
        try {
            return invoke(c, site, "searchContent", three);
        } catch (Exception e) {
            if (!isNoSuchMethod(e)) throw e;
            return invoke(c, site, "searchContent",
                    new Object[]{word == null ? "" : word, false});
        }
    }

    public static String player(Context c, VodSite site, String flag, String id) throws Exception {
        Object[] three = new Object[]{flag == null ? "" : flag, id == null ? "" : id,
                new ArrayList<String>()};
        try {
            return invoke(c, site, "playerContent", three);
        } catch (Exception e) {
            if (!isNoSuchMethod(e)) throw e;
            return invoke(c, site, "playerContent",
                    new Object[]{flag == null ? "" : flag, id == null ? "" : id});
        }
    }

    private static boolean isNoSuchMethod(Throwable e) {
        while (e != null) {
            if (e instanceof NoSuchMethodException) return true;
            e = e.getCause();
        }
        return false;
    }

    private static String invoke(Context ctx, VodSite site, String name, Object[] args) throws Exception {
        String brief = java.util.Arrays.toString(args);
        if (brief.length() > 90) brief = brief.substring(0, 90) + "…";
        LAST_CALL = site.name + " · " + name + brief;
        final Object spider;
        try {
            spider = obtain(ctx, site);
        } catch (Exception e) {
            throw e;
        } catch (Throwable e) {
            // DexClassLoader 可能抛 OutOfMemoryError 等，不能让它击穿调用线程
            throw new IOException("JAR 爬虫加载失败：" + e, e);
        }
        Future<String> f = EXEC.submit(() -> {
            Method m = findMethod(spider.getClass(), name, args);
            if (m == null) throw new NoSuchMethodException(name);
            m.setAccessible(true);
            Object r = m.invoke(spider, args);
            if (r == null) return "";
            return r instanceof String ? (String) r : String.valueOf(r);
        });
        try {
            String out = f.get(40, TimeUnit.SECONDS);
            out = out == null ? "" : out;
            // 记录最近一次接口返回，供“源诊断”判断是源失效还是解析问题
            String parsed = "";
            if (name.startsWith("home") || name.equals("categoryContent")
                    || name.equals("searchContent")) {
                parsed = "；解析分类 " + CmsParser.parseClasses(out).size()
                        + " 个，影片 " + CmsParser.parseList(out, site).size() + " 条";
            } else if (name.equals("detailContent")) {
                VodDetail d = CmsParser.parseDetail(out, site);
                int episodes = 0;
                for (VodDetail.VodSource src : d.sources) episodes += src.episodes.size();
                parsed = "；解析线路 " + d.sources.size() + " 条，选集 " + episodes + " 个";
            }
            String head = out.length() > 800 ? out.substring(0, 800) + "…" : out;
            if (name.equals("detailContent") && out.length() > 800) {
                head += "\n末尾返回：\n" + out.substring(out.length() - 800);
            }
            LAST = site.name + " · " + name + brief + " → 返回 " + out.length() + " 字符"
                    + parsed + "\n" + head;
            return out;
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof java.lang.reflect.InvocationTargetException
                    && cause.getCause() != null) {
                cause = cause.getCause();
            }
            if (cause instanceof NoClassDefFoundError) throw new IOException(unsupported(cause), cause);
            if (cause instanceof Exception) {
                String message = cause.getMessage();
                if (message == null || message.trim().isEmpty()) {
                    throw new IOException(name + " 执行失败：\n" + Log.getStackTraceString(cause), cause);
                }
                throw (Exception) cause;
            }
            throw new IOException(cause == null ? "爬虫执行失败" : String.valueOf(cause), cause);
        } catch (java.util.concurrent.TimeoutException e) {
            throw new IOException("接口响应超时（40 秒）", e);
        } finally {
            f.cancel(true);
        }
    }

    private static volatile String LAST = "";
    private static volatile String LAST_CALL = "";

    /** 最近一次 jar/csp 调用的返回摘要（含原始 JSON 前 800 字）。 */
    public static String lastResult() {
        return LAST;
    }

    /** 最近一次实际调用，失败时也能区分 home/category/detail。 */
    public static String lastCall() {
        return LAST_CALL;
    }

    /** 缺类错误翻译成用户能看懂的说明，避免只看到 com/github/... 或直接闪退。 */
    private static String unsupported(Throwable e) {
        String m = e.getMessage();
        if (m == null || m.trim().isEmpty()) m = "缺少依赖类";
        return "该 JAR 需要额外依赖（" + m.replace('/', '.')
                + "），当前版本不支持；可改用 CMS/JS/PY 接口";
    }

    private static Method findMethod(Class<?> clazz, String name, Object[] args) {
        for (Method m : clazz.getMethods()) {
            if (!m.getName().equals(name)) continue;
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length != args.length) continue;
            boolean ok = true;
            for (int i = 0; i < ps.length; i++) {
                Object a = args[i];
                if (a == null) {
                    if (ps[i].isPrimitive()) ok = false;
                } else if (!ps[i].isAssignableFrom(a.getClass()) && !ps[i].isPrimitive()) {
                    ok = false;
                } else if (ps[i].isPrimitive() && a instanceof Boolean && ps[i] != boolean.class) {
                    ok = false;
                }
                if (!ok) break;
            }
            if (ok) return m;
        }
        return null;
    }

    private static synchronized Object obtain(Context ctx, VodSite site) throws Exception {
        String key = site.key + "|" + site.api;
        Object cached = INSTANCES.get(key);
        if (cached != null) return cached;

        String jarUrl = resolveJar(site);
        if (jarUrl.isEmpty()) throw new IOException("该接口缺少 spider jar，无法加载");

        DexClassLoader loader = loadJar(ctx, jarUrl, site.spiderMd5);
        String className = resolveClass(loader, site, jarUrl);
        if (className.isEmpty()) {
            // 兼容层验证失败或缓存里固化了旧/损坏 JAR 时，清缓存重新下载加载一次再判断
            LOADERS.remove(jarUrl);
            File stale = jarCacheFile(ctx, jarUrl);
            if (stale.exists()) {
                //noinspection ResultOfMethodCallIgnored
                stale.delete();
            }
            loader = loadJar(ctx, jarUrl, site.spiderMd5);
            className = resolveClass(loader, site, jarUrl);
        }
        if (className.isEmpty()) throw new ClassNotFoundException("jar 中未找到爬虫类");

        com.github.catvod.Runtime.init(ctx);
        Class<?> clazz;
        Object spider;
        try {
            clazz = loader.loadClass(className);
            spider = clazz.getDeclaredConstructor().newInstance();
        } catch (NoClassDefFoundError e) {
            throw new IOException(unsupported(e), e);
        } catch (ExceptionInInitializerError e) {
            throw new IOException(unsupported(e), e);
        } catch (ClassNotFoundException e) {
            throw new IOException("jar 中未找到爬虫类：" + className, e);
        } catch (Throwable e) {
            // native guard 等可能抛 UnsatisfiedLinkError，不能让它击穿后台线程导致闪退
            throw new IOException("JAR 爬虫初始化失败：" + e, e);
        }
        // TVBox 会把站点 key 注入基类字段，部分爬虫靠它做缓存
        try {
            java.lang.reflect.Field f = spider.getClass().getField("siteKey");
            f.set(spider, site.key == null ? "" : site.key);
        } catch (Throwable ignored) {
        }
        try {
            Method init = clazz.getMethod("init", Context.class, String.class);
            init.invoke(spider, ctx, site.ext == null ? "" : site.ext);
        } catch (NoSuchMethodException ignored) {
        } catch (Exception e) {
            Log.w(TAG, "init failed: " + e);
        }
        INSTANCES.put(key, spider);
        return spider;
    }

    private static String resolveJar(VodSite site) {
        String jar = usableJar(site.jar);
        if (!jar.isEmpty()) return jar;
        return usableJar(site.spiderJar);
    }

    /**
     * spider 字段不一定以 .jar 结尾：fan.txt、jpg 等都可能是伪装 jar；
     * 不凭后缀排除，下载后由 looksLikeJar 按 ZIP/DEX 魔数校验。
     */
    private static String usableJar(String raw) {
        if (raw == null) return "";
        String u = raw.trim();
        if (u.isEmpty()) return "";
        int semi = u.indexOf(';');
        if (semi > 0) u = u.substring(0, semi).trim();
        String low = u.toLowerCase(Locale.US);
        if (low.startsWith("http://") || low.startsWith("https://") || low.startsWith("file://")) {
            return u;
        }
        return low.contains(".jar") ? u : "";
    }

    private static String resolveClass(DexClassLoader loader, VodSite site, String jarUrl) {
        List<String> candidates = new ArrayList<>();
        if (site.isCsp()) {
            String base = site.api != null && site.api.length() > 4 ? site.api.substring(4) : "";
            if (!base.isEmpty()) {
                candidates.add("com.github.catvod.spider." + base);
                candidates.add("com.github.catvod.spider." + base + "Guard");
                if (base.endsWith("Guard") && base.length() > 5) {
                    String noGuard = base.substring(0, base.length() - 5);
                    candidates.add("com.github.catvod.spider." + noGuard);
                    candidates.add("com.github.catvod.spider." + noGuard + "Guard");
                }
            }
        } else {
            String cls = site.jarClass == null ? "" : site.jarClass.trim();
            String api = site.api == null ? "" : site.api.trim();
            int semi = api.indexOf(';');
            String fromApi = semi > 0 ? api.substring(semi + 1).trim() : "";
            if (!cls.isEmpty()) candidates.add(cls);
            if (!fromApi.isEmpty() && !fromApi.equals(cls)) candidates.add(fromApi);
            if (cls.isEmpty() && fromApi.isEmpty() && api.contains(".")) candidates.add(api);
        }
        for (String c : candidates) {
            try {
                loader.loadClass(c);
                return c;
            } catch (Throwable ignored) {
            }
        }
        for (String c : candidates) {
            String simple = c.substring(c.lastIndexOf('.') + 1);
            String found = scanJarClass(jarUrl, simple);
            if (!found.isEmpty()) return found;
        }
        return "";
    }

    /** 粗扫描 jar 内 classes.dex 的类描述符，用于兜底匹配。 */
    private static String scanJarClass(String jarUrl, String simple) {
        try {
            File f = jarCacheFile(App.ctx(), jarUrl);
            if (!f.exists()) return "";
            byte[] dex = readEntry(f, "classes.dex");
            if (dex == null) return "";
            String text = new String(dex, StandardCharsets.ISO_8859_1);
            String needle = "Lcom/github/catvod/spider/" + simple;
            int idx = text.indexOf(needle + ";");
            if (idx < 0) idx = text.indexOf(needle);
            if (idx < 0) return "";
            int end = text.indexOf(';', idx);
            if (end < 0) return "";
            String desc = text.substring(idx + 1, end);
            return desc.replace('/', '.');
        } catch (Exception e) {
            return "";
        }
    }

    /** 校验 spider 文件确实是 jar(zip) 或 dex，避免把图片/HTML 当 dex 加载。 */
    private static boolean looksLikeJar(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] h = new byte[4];
            int n = in.read(h);
            if (n < 4) return false;
            return (h[0] == 'P' && h[1] == 'K')
                    || (h[0] == 'd' && h[1] == 'e' && h[2] == 'x' && h[3] == '\n');
        } catch (Exception e) {
            return false;
        }
    }

    private static byte[] readEntry(File zip, String name) {
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip)) {
            java.util.zip.ZipEntry e = zf.getEntry(name);
            if (e == null) return null;
            try (InputStream in = zf.getInputStream(e)) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                return bos.toByteArray();
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static synchronized DexClassLoader loadJar(Context ctx, String url, String md5)
            throws Exception {
        DexClassLoader cached = LOADERS.get(url);
        if (cached != null) return cached;

        File jar = jarCacheFile(ctx, url);
        boolean need = !jar.exists() || jar.length() < 2048;
        if (!need && md5 != null && !md5.isEmpty()) {
            need = !md5.equalsIgnoreCase(Util.md5(readAll(jar)));
        }
        if (need) {
            jar.getParentFile().mkdirs();
            byte[] data = download(url);
            if (data == null || data.length < 1024) throw new IOException("spider jar 下载失败");
            File tmp = new File(jar.getParentFile(), jar.getName() + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(data);
            }
            if (!tmp.renameTo(jar)) {
                //noinspection ResultOfMethodCallIgnored
                jar.delete();
                //noinspection ResultOfMethodCallIgnored
                tmp.renameTo(jar);
            }
        }

        File opt = new File(ctx.getCacheDir(), "spider_opt");
        //noinspection ResultOfMethodCallIgnored
        opt.mkdirs();
        // Android 14+ 禁止加载可写 dex（Writable dex file ... is not allowed），必须先设只读
        try {
            //noinspection ResultOfMethodCallIgnored
            jar.setReadOnly();
        } catch (Exception ignored) {
        }
        if (!looksLikeJar(jar)) {
            //noinspection ResultOfMethodCallIgnored
            jar.delete();
            throw new IOException("spider 不是有效的 JAR（可能指向图片或下载被拦截）");
        }
        DexClassLoader loader = new DexClassLoader(jar.getAbsolutePath(),
                opt.getAbsolutePath(), null, JarSpider.class.getClassLoader());
        tryInit(ctx, loader);
        LOADERS.put(url, loader);
        return loader;
    }

    /** 部分 jar 依赖自带的 Init 类初始化 native/解密资源。 */
    private static void tryInit(Context ctx, DexClassLoader loader) {
        try {
            Class<?> init = loader.loadClass("com.github.catvod.spider.Init");
            for (Method m : init.getMethods()) {
                if (!"init".equals(m.getName())) continue;
                Class<?>[] ps = m.getParameterTypes();
                if (ps.length == 0 || ps[0] != Context.class) continue;
                Object[] args = new Object[ps.length];
                args[0] = ctx;
                for (int i = 1; i < ps.length; i++) {
                    args[i] = ps[i] == boolean.class ? Boolean.FALSE
                            : ps[i] == int.class ? 0 : null;
                }
                try {
                    m.invoke(null, args);
                } catch (Throwable ignored) {
                }
                return;
            }
        } catch (Throwable ignored) {
        }
    }

    static File jarCacheFile(Context ctx, String url) {
        File dir = new File(ctx.getFilesDir(), "spider");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, Util.md5(url) + ".jar");
    }

    private static byte[] download(String url) {
        byte[] d = downloadOnce(url);
        if (d == null) {
            // 代理加速失效时回退直连，避免 spider jar 拉不到导致整条 CSP 线路不可用
            String direct = Net.stripProxy(url);
            if (!direct.equals(url)) d = downloadOnce(direct);
        }
        return d;
    }

    private static byte[] downloadOnce(String url) {
        OkHttpClient client = Net.api();
        for (int i = 0; i < 2; i++) {
            try (Response resp = client.newCall(new Request.Builder()
                    .url(url).header("User-Agent", Net.UA).build()).execute()) {
                if (resp.body() != null) {
                    byte[] d = resp.body().bytes();
                    if (d.length > 1024) return d;
                }
            } catch (Exception e) {
                Log.w(TAG, "download jar failed: " + e.getMessage());
            }
        }
        return null;
    }

    private static byte[] readAll(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    public static void clear(Context ctx) {
        synchronized (JarSpider.class) {
            INSTANCES.clear();
            LOADERS.clear();
        }
    }
}
