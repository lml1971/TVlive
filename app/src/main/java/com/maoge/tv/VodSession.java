package com.maoge.tv;

public final class VodSession {

    public static VodSite site;
    public static VodItem item;
    public static VodDetail detail;
    public static int sourceIndex;
    public static int episodeIndex;

    private VodSession() {
    }

    /** 释放点播会话持有的详情数据，避免静态字段长期占用内存。 */
    public static void clear() {
        site = null;
        item = null;
        detail = null;
        sourceIndex = 0;
        episodeIndex = 0;
    }
}
