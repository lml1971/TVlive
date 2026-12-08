package com.maoge.tv;

public class VodSite {

    public String key;
    public String name;
    public String type;
    public String api;
    public String ext;
    public String jar;
    public String configName;
    public String configUrl;
    public String kind = "cms";
    public boolean searchable = true;

    public boolean isCms() {
        return "cms".equals(kind);
    }

    public boolean isJs() {
        return "js".equals(kind);
    }

    public boolean isPy() {
        return "py".equals(kind);
    }

    public String kindLabel() {
        if (isCms()) return "CMS";
        if (isJs()) return "JS";
        if (isPy()) return "PY";
        return "?";
    }

    public static String cleanName(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replaceAll("^[^\\p{L}\\p{N}]+", "");
        return s.isEmpty() ? raw.trim() : s;
    }
}
