package com.maoge.tv;

public class VodCategory {
    public String id = "";
    public String name = "";

    public VodCategory(String id, String name) {
        this.id = id == null ? "" : id;
        this.name = name == null ? "" : name;
    }
}
