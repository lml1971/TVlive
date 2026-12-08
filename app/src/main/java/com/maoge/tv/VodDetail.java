package com.maoge.tv;

import java.util.ArrayList;
import java.util.List;

public class VodDetail {

    public String id = "";
    public String name = "";
    public String pic = "";
    public String remarks = "";
    public String year = "";
    public String area = "";
    public String actor = "";
    public String director = "";
    public String desc = "";
    public VodSite site;
    public final List<VodSource> sources = new ArrayList<>();

    public static class VodSource {
        public String name;
        public final List<Episode> episodes = new ArrayList<>();

        public VodSource(String name) {
            this.name = name;
        }
    }

    public static class Episode {
        public String name;
        public String url;

        public Episode(String name, String url) {
            this.name = name;
            this.url = url;
        }
    }

    public VodSource source(int index) {
        if (sources.isEmpty()) return null;
        if (index < 0) index = 0;
        if (index >= sources.size()) index = sources.size() - 1;
        return sources.get(index);
    }
}
