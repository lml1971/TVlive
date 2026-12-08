package com.maoge.tv;

import java.util.ArrayList;
import java.util.List;

public class LiveGroup {

    public String name;
    public final List<Channel> channels = new ArrayList<>();

    public LiveGroup(String name) {
        this.name = name == null ? "" : name.trim();
    }
}
