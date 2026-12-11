package com.maoge.tv;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 点播内容安全过滤，统一作用于站点、分类、列表和自动寻源。 */
final class VodFilter {

    private static final Pattern BLOCKED = Pattern.compile(
            "伦理|成人|色情|情色|情欲|性爱|性交|口交|肛交|三级|无码|有码|限制级|"
                    + "女优|无套|中出|潮吹|自慰|乱伦|迷奸|强奸|偷拍|偷情|母子|父女|"
                    + "麻豆|果冻传媒|天美传媒|星空传媒|蜜桃传媒|乌鸦传媒|皇家华人|swag|写真|"
                    + "91(?:视频|制片|传媒|国产|porn)|18禁|十八禁|18\\+|"
                    + "(?:^|[^a-z])(?:porn|xxx|adult|hentai|jav|milf|anal|erotic|r18|uncensored|sex)(?:[^a-z]|$)",
            Pattern.CASE_INSENSITIVE);

    private VodFilter() {
    }

    static boolean isAdult(String... values) {
        if (values == null) return false;
        for (String value : values) {
            if (value != null && BLOCKED.matcher(value).find()) return true;
        }
        return false;
    }

    static boolean isAdult(VodItem item) {
        return item == null || isAdult(item.name, item.remarks,
                item.site == null ? "" : item.site.name);
    }

    static List<VodItem> items(List<VodItem> input) {
        List<VodItem> out = new ArrayList<>();
        if (input == null) return out;
        for (VodItem item : input) {
            if (!isAdult(item)) out.add(item);
        }
        return out;
    }

    static List<VodCategory> categories(List<VodCategory> input) {
        List<VodCategory> out = new ArrayList<>();
        if (input == null) return out;
        for (VodCategory category : input) {
            if (category != null && !isAdult(category.name)) out.add(category);
        }
        return out;
    }
}
