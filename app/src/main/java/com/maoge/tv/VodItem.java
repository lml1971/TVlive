package com.maoge.tv;

public class VodItem {
    public String id = "";
    public String name = "";
    public String pic = "";
    public String remarks = "";
    public String year = "";
    public String area = "";
    public String typeId = "";
    public String typeName = "";
    public VodSite site;

    public String subtitle(boolean withSite) {
        String r = remarks == null ? "" : remarks.trim();
        if (withSite && site != null) {
            return r.isEmpty() ? site.name : site.name + " · " + r;
        }
        return r;
    }
}
