package com.maoge.tv;

public class VodSite {

    public static final String KIND_CMS = "cms";
    public static final String KIND_JS = "js";
    public static final String KIND_DRPY = "drpy";
    public static final String KIND_PY = "py";
    public static final String KIND_JAR = "jar";
    public static final String KIND_CSP = "csp";
    public static final String KIND_CACTUS = "cactus";
    public static final String KIND_OTHER = "other";

    public String key;
    public String name;
    public String type;
    public String api;
    public String ext;
    /** site 级 jar 地址 */
    public String jar;
    /** 配置根节点 spider 的 jar 地址（csp_/jar 类所在） */
    public String spiderJar;
    public String spiderMd5;
    /** jar 中要加载的类名 */
    public String jarClass;
    public String configName;
    public String configUrl;
    public String kind = KIND_CMS;
    public boolean searchable = true;

    public boolean isCms() {
        return KIND_CMS.equals(kind);
    }

    public boolean isJs() {
        return KIND_JS.equals(kind);
    }

    public boolean isDrpy() {
        return KIND_DRPY.equals(kind);
    }

    public boolean isPy() {
        return KIND_PY.equals(kind);
    }

    public boolean isJar() {
        return KIND_JAR.equals(kind);
    }

    public boolean isCsp() {
        return KIND_CSP.equals(kind);
    }

    public boolean isCactus() {
        return KIND_CACTUS.equals(kind);
    }

    /** csp_/jar/py/drpy/Cactus 等非 CMS 直连接口 */
    public boolean isSpider() {
        return isJs() || isDrpy() || isPy() || isJar() || isCsp() || isCactus();
    }

    public String kindLabel() {
        if (isCms()) return "CMS";
        if (isDrpy()) return "DRPY";
        if (isJs()) return "JS";
        if (isPy()) return "PY";
        if (isJar()) return "JAR";
        if (isCsp()) return "CSP";
        if (isCactus()) return "Cactus";
        return "专用";
    }

    public static String cleanName(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replaceAll("^[^\\p{L}\\p{N}]+", "");
        return s.isEmpty() ? raw.trim() : s;
    }
}
