package com.maoge.tv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public final class Prefs {

    // 远程接口地址不以明文硬编码在包内，由远程配置统一下发。
    // 拉取失败时沿用本地缓存；没有缓存的内置接口暂不可用。
    public static final String DEFAULT_LIVE = "";
    public static final String DEFAULT_VOD = "";
    /** 内置点播脚本由远程配置下发。 */
    public static final String DEFAULT_VOD_SCRIPT = "";
    /** 内置直播脚本由远程配置下发。 */
    public static final String DEFAULT_LIVE_SCRIPT = "";

    // 直播源模式：内置（含点播接口内置的直播频道）/ JS-PY 脚本
    public static final String LIVE_MODE_BUILTIN = "builtin";
    public static final String LIVE_MODE_SCRIPT = "script";

    // 接口类型：同一地址可以同时作为直播、点播或脚本，名称必须按类型分开存
    public static final String SLOT_LIVE = "live";
    public static final String SLOT_LIVE_SCRIPT = "live_script";
    public static final String SLOT_VOD = "vod";
    public static final String SLOT_VOD_SCRIPT = "vod_script";

    public static final String PLAYER_AUTO = "auto";
    public static final String PLAYER_EXO = "exo";
    public static final String PLAYER_SYSTEM = "system";

    private static final String NAME = "maoge_tv";

    /** 内置脚本可被远程配置覆盖，未配置时用代码内常量。 */
    private static String builtinLiveScript() {
        String v = BuiltinConfig.liveScript();
        return v == null || v.trim().isEmpty() ? DEFAULT_LIVE_SCRIPT : v.trim();
    }

    private static String builtinVodScript() {
        String v = BuiltinConfig.vodScript();
        return v == null || v.trim().isEmpty() ? DEFAULT_VOD_SCRIPT : v.trim();
    }

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    /** 内置直播接口始终保留，用户添加的接口见 liveUrls()。 */
    public static String liveUrl(Context c) {
        String v = BuiltinConfig.live();
        return v == null || v.trim().isEmpty() ? DEFAULT_LIVE : v.trim();
    }

    public static void setLiveUrl(Context c, String v) {
        sp(c).edit().putString("live_url", v == null ? "" : v.trim()).apply();
    }

    public static String vodUrl(Context c) {
        String v = BuiltinConfig.vod();
        return v == null || v.trim().isEmpty() ? DEFAULT_VOD : v.trim();
    }

    public static void setVodUrl(Context c, String v) {
        sp(c).edit().putString("vod_url", v == null ? "" : v.trim()).apply();
    }

    /** 内置（可多条）+ 用户添加的直播接口；内置始终保留。 */
    public static List<String> liveUrls(Context c) {
        List<String> out = new ArrayList<>();
        for (String s : BuiltinConfig.liveUrls()) addUrl(out, s);
        addUrl(out, customLiveUrl(c));
        for (String s : extraLives(c)) addUrl(out, s);
        return out;
    }

    /** 内置（可多条）+ 用户添加的点播聚合接口；内置始终保留。 */
    public static List<String> vodUrls(Context c) {
        List<String> out = new ArrayList<>();
        for (String s : BuiltinConfig.vodUrls()) addUrl(out, s);
        addUrl(out, customVodUrl(c));
        for (String s : extraVods(c)) addUrl(out, s);
        return out;
    }

    private static void addUrl(List<String> out, String url) {
        if (url == null) return;
        String s = url.trim();
        if (!s.isEmpty() && !out.contains(s)) out.add(s);
    }

    /** 追加直播接口：第一条存自定义位，其余进入追加列表。 */
    public static void addLiveUrl(Context c, String v) {
        String s = v == null ? "" : v.trim();
        if (s.isEmpty() || s.equals(DEFAULT_LIVE)) return;
        if (customLiveUrl(c).isEmpty()) {
            setLiveUrl(c, s);
            return;
        }
        List<String> list = extraLives(c);
        if (!list.contains(s)) {
            list.add(s);
            setExtraLives(c, joinLines(list));
        }
    }

    public static void addVodUrl(Context c, String v) {
        String s = v == null ? "" : v.trim();
        if (s.isEmpty() || s.equals(DEFAULT_VOD)) return;
        if (customVodUrl(c).isEmpty()) {
            setVodUrl(c, s);
            return;
        }
        List<String> list = extraVods(c);
        if (!list.contains(s)) {
            list.add(s);
            setExtraVods(c, joinLines(list));
        }
    }

    public static void removeLiveUrl(Context c, String v) {
        if (v == null) return;
        setSourceName(c, SLOT_LIVE, v, "");
        if (v.equals(customLiveUrl(c))) {
            sp(c).edit().remove("live_url").apply();
            return;
        }
        List<String> list = extraLives(c);
        if (list.remove(v)) setExtraLives(c, joinLines(list));
    }

    public static void removeVodUrl(Context c, String v) {
        if (v == null) return;
        setSourceName(c, SLOT_VOD, v, "");
        if (v.equals(customVodUrl(c))) {
            sp(c).edit().remove("vod_url").apply();
            return;
        }
        List<String> list = extraVods(c);
        if (list.remove(v)) setExtraVods(c, joinLines(list));
    }

    private static String joinLines(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(s);
        }
        return sb.toString();
    }

    /** 实际使用的点播脚本：用户自定义优先，留空使用内置大师兄。 */
    public static String vodScript(Context c) {
        String v = sp(c).getString("vod_script", "");
        return v == null || v.trim().isEmpty() ? builtinVodScript() : v.trim();
    }

    /** 设置页只显示用户自定义地址，避免把内置地址当成用户配置。 */
    public static String customVodScript(Context c) {
        String v = sp(c).getString("vod_script", "");
        return v == null ? "" : v.trim();
    }

    public static void setVodScript(Context c, String v) {
        sp(c).edit().putString("vod_script", v == null ? "" : v.trim()).apply();
    }

    public static String customLiveUrl(Context c) {
        String v = sp(c).getString("live_url", "");
        return v == null ? "" : v.trim();
    }

    public static String customVodUrl(Context c) {
        String v = sp(c).getString("vod_url", "");
        return v == null ? "" : v.trim();
    }

    public static List<String> extraLives(Context c) {
        return lines(sp(c).getString("extra_lives", ""));
    }

    public static void setExtraLives(Context c, String v) {
        sp(c).edit().putString("extra_lives", v == null ? "" : v.trim()).apply();
    }

    public static List<String> extraVods(Context c) {
        return lines(sp(c).getString("extra_vods", ""));
    }

    public static void setExtraVods(Context c, String v) {
        sp(c).edit().putString("extra_vods", v == null ? "" : v.trim()).apply();
    }

    public static List<String> extraLiveScripts(Context c) {
        return lines(sp(c).getString("extra_live_scripts", ""));
    }

    public static void setExtraLiveScripts(Context c, String v) {
        sp(c).edit().putString("extra_live_scripts", v == null ? "" : v.trim()).apply();
    }

    public static List<String> extraVodScripts(Context c) {
        return lines(sp(c).getString("extra_vod_scripts", ""));
    }

    public static void setExtraVodScripts(Context c, String v) {
        sp(c).edit().putString("extra_vod_scripts", v == null ? "" : v.trim()).apply();
    }

    /** 用户脚本优先，内置脚本（可多条）始终作为最后的兜底。 */
    public static List<String> liveScripts(Context c) {
        List<String> out = new ArrayList<>();
        addUrl(out, customLiveScript(c));
        for (String s : extraLiveScripts(c)) addUrl(out, s);
        for (String s : BuiltinConfig.liveScriptUrls()) addUrl(out, s);
        addUrl(out, builtinLiveScript());
        return out;
    }

    public static List<String> vodScripts(Context c) {
        List<String> out = new ArrayList<>();
        addUrl(out, customVodScript(c));
        for (String s : extraVodScripts(c)) addUrl(out, s);
        for (String s : BuiltinConfig.vodScriptUrls()) addUrl(out, s);
        addUrl(out, builtinVodScript());
        return out;
    }

    public static void addLiveScript(Context c, String v) {
        String s = v == null ? "" : v.trim();
        if (s.isEmpty() || BuiltinConfig.liveScriptUrls().contains(s)) return;
        if (customLiveScript(c).isEmpty()) {
            setLiveScript(c, s);
            return;
        }
        List<String> list = extraLiveScripts(c);
        if (!list.contains(s)) {
            list.add(s);
            setExtraLiveScripts(c, joinLines(list));
        }
    }

    public static void addVodScript(Context c, String v) {
        String s = v == null ? "" : v.trim();
        if (s.isEmpty() || BuiltinConfig.vodScriptUrls().contains(s)) return;
        if (customVodScript(c).isEmpty()) {
            setVodScript(c, s);
            return;
        }
        List<String> list = extraVodScripts(c);
        if (!list.contains(s)) {
            list.add(s);
            setExtraVodScripts(c, joinLines(list));
        }
    }

    public static void removeLiveScript(Context c, String v) {
        if (v == null) return;
        setSourceName(c, SLOT_LIVE_SCRIPT, v, "");
        if (v.equals(customLiveScript(c))) {
            sp(c).edit().remove("live_script").apply();
            return;
        }
        List<String> list = extraLiveScripts(c);
        if (list.remove(v)) setExtraLiveScripts(c, joinLines(list));
    }

    public static void removeVodScript(Context c, String v) {
        if (v == null) return;
        setSourceName(c, SLOT_VOD_SCRIPT, v, "");
        if (v.equals(customVodScript(c))) {
            sp(c).edit().remove("vod_script").apply();
            return;
        }
        List<String> list = extraVodScripts(c);
        if (list.remove(v)) setExtraVodScripts(c, joinLines(list));
    }

    /** 恢复内置源：清空所有用户添加的接口与脚本，只保留内置。 */
    public static void restoreBuiltin(Context c) {
        sp(c).edit()
                .remove("live_url")
                .remove("vod_url")
                .remove("live_script")
                .remove("vod_script")
                .remove("extra_lives")
                .remove("extra_vods")
                .remove("extra_live_scripts")
                .remove("extra_vod_scripts")
                .remove("live_source_builtin")
                .remove("live_source_config")
                .remove("live_source_script")
                .remove("source_names")
                .remove("default_live_mode")
                .remove("default_live_source")
                .remove("default_vod_line")
                .remove("last_vod_line")
                .remove("last_vod_site")
                .apply();
    }

    public static String lastLiveGroup(Context c) {
        return sp(c).getString("last_group", "");
    }

    public static String lastLiveChannel(Context c) {
        return sp(c).getString("last_channel", "");
    }

    public static int lastLiveSource(Context c) {
        return sp(c).getInt("last_source", 0);
    }

    public static void setLastLive(Context c, String group, String channel, int source) {
        sp(c).edit()
                .putString("last_group", group)
                .putString("last_channel", channel)
                .putInt("last_source", source)
                .apply();
    }

    /** 上次实际使用的直播接口，设置里没指定默认时用它，避免强推内置源。 */
    public static String lastLiveInterfaceMode(Context c) {
        return sp(c).getString("last_iface_mode", LIVE_MODE_BUILTIN);
    }

    public static String lastLiveInterfaceUrl(Context c) {
        String v = sp(c).getString("last_iface_url", "");
        return v == null ? "" : v.trim();
    }

    public static void setLastLiveInterface(Context c, String mode, String url) {
        if (url == null || url.trim().isEmpty()) return;
        sp(c).edit()
                .putString("last_iface_mode",
                        LIVE_MODE_SCRIPT.equals(mode) ? LIVE_MODE_SCRIPT : LIVE_MODE_BUILTIN)
                .putString("last_iface_url", url.trim())
                .apply();
    }

    /** 每个频道上次真正出过画面的线路，下次进台优先使用。 */
    public static int channelSource(Context c, String group, String channel) {
        if (channel == null || channel.isEmpty()) return -1;
        return sp(c).getInt("chsrc_" + Math.abs((group + "|" + channel).hashCode()), -1);
    }

    public static void setChannelSource(Context c, String group, String channel, int source) {
        if (channel == null || channel.isEmpty() || source < 0) return;
        sp(c).edit()
                .putInt("chsrc_" + Math.abs((group + "|" + channel).hashCode()), source)
                .apply();
    }

    public static String lastVodSite(Context c) {
        return sp(c).getString("last_vod_site", "");
    }

    public static void setLastVodSite(Context c, String key) {
        sp(c).edit().putString("last_vod_site", key).apply();
    }

    public static String lastVodLine(Context c) {
        return sp(c).getString("last_vod_line", "");
    }

    public static void setLastVodLine(Context c, String url) {
        sp(c).edit().putString("last_vod_line", url == null ? "" : url).apply();
    }

    /** 进入直播时默认加载的接口；未设置时沿用内置默认（茂哥直播）。 */
    public static String defaultLiveMode(Context c) {
        String v = sp(c).getString("default_live_mode", "");
        return LIVE_MODE_SCRIPT.equals(v) ? LIVE_MODE_SCRIPT : LIVE_MODE_BUILTIN;
    }

    public static String defaultLiveSource(Context c) {
        String v = sp(c).getString("default_live_source", "");
        return v == null ? "" : v.trim();
    }

    /** 传空地址表示取消设置，回到内置默认。 */
    public static void setDefaultLiveSource(Context c, String mode, String url) {
        String u = url == null ? "" : url.trim();
        if (u.isEmpty()) {
            sp(c).edit().remove("default_live_mode").remove("default_live_source").apply();
            return;
        }
        sp(c).edit()
                .putString("default_live_mode",
                        LIVE_MODE_SCRIPT.equals(mode) ? LIVE_MODE_SCRIPT : LIVE_MODE_BUILTIN)
                .putString("default_live_source", u)
                .apply();
    }

    /** 进入点播时默认加载的线路地址；未设置时沿用内置默认（大师兄）。 */
    public static String defaultVodLine(Context c) {
        String v = sp(c).getString("default_vod_line", "");
        return v == null ? "" : v.trim();
    }

    public static void setDefaultVodLine(Context c, String url) {
        String u = url == null ? "" : url.trim();
        if (u.isEmpty()) {
            sp(c).edit().remove("default_vod_line").apply();
            return;
        }
        sp(c).edit().putString("default_vod_line", u).apply();
    }

    public static String liveScript(Context c) {
        String v = sp(c).getString("live_script", "");
        return v == null || v.trim().isEmpty() ? builtinLiveScript() : v.trim();
    }

    /** 用户自定义的直播脚本地址（为空表示使用内置脚本）。 */
    public static String customLiveScript(Context c) {
        String v = sp(c).getString("live_script", "");
        return v == null ? "" : v.trim();
    }

    public static void setLiveScript(Context c, String v) {
        sp(c).edit().putString("live_script", v == null ? "" : v.trim()).apply();
    }

    /** 接口自定义名称：类型 + 地址 → 名称；同一地址在直播/点播里可分别命名。 */
    private static final String KEY_SOURCE_NAMES = "source_names";

    public static String sourceName(Context c, String url) {
        return sourceName(c, null, url);
    }

    /**
     * 按接口类型取名称：直播接口、直播脚本、点播接口、点播脚本互不影响。
     * slot 为空时只按地址查，兼容旧版数据。
     */
    public static String sourceName(Context c, String slot, String url) {
        if (url == null) return "";
        String s = url.trim();
        if (s.isEmpty()) return "";
        // 内置接口（直播 / 点播 / 两类脚本）的名称统一由远程配置下发
        String builtin = BuiltinConfig.name(s);
        if (!builtin.isEmpty()) return builtin;
        try {
            JSONObject map = nameMap(c);
            if (slot != null && !slot.isEmpty()) {
                String key = nameKey(slot, s);
                // 该类型显式命名或显式清空过，就不再回退到旧版共享名称
                if (map.has(key)) return map.optString(key, "");
            }
            // 旧版本只按地址保存名称，继续沿用
            return map.optString(s, "");
        } catch (Exception e) {
            return "";
        }
    }

    /** 自定义接口未命名时的默认显示名：直播自定义N / 点播自定义N（按添加顺序编号）。 */
    public static String customLabel(Context c, String url, boolean live) {
        if (url == null) return "";
        String s = url.trim();
        if (s.isEmpty()) return "";
        List<String> urls = new ArrayList<>();
        String first = live ? customLiveUrl(c) : customVodUrl(c);
        if (first != null && !first.trim().isEmpty()) urls.add(first.trim());
        urls.addAll(live ? extraLives(c) : extraVods(c));
        String script = live ? customLiveScript(c) : customVodScript(c);
        if (script != null && !script.trim().isEmpty()) urls.add(script.trim());
        urls.addAll(live ? extraLiveScripts(c) : extraVodScripts(c));
        int n = 0;
        for (String u : urls) {
            if (u == null || u.trim().isEmpty()) continue;
            n++;
            if (s.equals(u.trim())) return (live ? "直播自定义" : "点播自定义") + n;
        }
        return "";
    }

    public static void setSourceName(Context c, String url, String name) {
        setSourceName(c, null, url, name);
    }

    /** 保存某类接口的名称；留空表示恢复默认名称。 */
    public static void setSourceName(Context c, String slot, String url, String name) {
        if (url == null) return;
        String s = url.trim();
        if (s.isEmpty()) return;
        String n = name == null ? "" : name.trim();
        try {
            JSONObject map = nameMap(c);
            String key = (slot == null || slot.isEmpty()) ? s : nameKey(slot, s);
            // 留空写空值而不是删除：其它类型若还有旧版共享名称，不会被一起清掉
            map.put(key, n);
            sp(c).edit().putString(KEY_SOURCE_NAMES, map.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static String nameKey(String slot, String url) {
        return slot + "|" + url;
    }

    private static JSONObject nameMap(Context c) throws JSONException {
        String raw = sp(c).getString(KEY_SOURCE_NAMES, "");
        if (raw == null || raw.isEmpty()) return new JSONObject();
        try {
            return new JSONObject(raw);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    // ---- 当日失效源记忆，避免每次开机都先撞一遍 ----

    private static String today() {
        return new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                .format(new java.util.Date());
    }

    public static void markBadSite(Context c, String key) {
        if (key == null || key.isEmpty()) return;
        java.util.Set<String> old = sp(c).getStringSet("bad_sites",
                java.util.Collections.<String>emptySet());
        java.util.Set<String> set = new java.util.HashSet<>(old);
        java.util.Iterator<String> it = set.iterator();
        while (it.hasNext()) {
            if (!it.next().startsWith(today() + "|")) it.remove();
        }
        set.add(today() + "|" + key);
        sp(c).edit().putStringSet("bad_sites", set).apply();
    }

    public static boolean isBadSite(Context c, String key) {
        if (key == null || key.isEmpty()) return false;
        java.util.Set<String> set = sp(c).getStringSet("bad_sites",
                java.util.Collections.<String>emptySet());
        return set.contains(today() + "|" + key);
    }

    public static void clearBadSites(Context c) {
        sp(c).edit().remove("bad_sites").apply();
    }

    public static int skipIntro(Context c, String key) {
        return sp(c).getInt("skip_intro_" + Util.md5(key), 0);
    }

    public static int skipOutro(Context c, String key) {
        return sp(c).getInt("skip_outro_" + Util.md5(key), 0);
    }

    public static void setSkipTimes(Context c, String key, int intro, int outro) {
        sp(c).edit()
                .putInt("skip_intro_" + Util.md5(key), Math.max(0, intro))
                .putInt("skip_outro_" + Util.md5(key), Math.max(0, outro))
                .apply();
    }

    /** 自动模式按协议选择内核，失败时在两个内核间切换；手动模式固定所选内核。 */
    public static String playerEngine(Context c) {
        String value = sp(c).getString("player_engine", PLAYER_AUTO);
        if (PLAYER_EXO.equals(value) || PLAYER_SYSTEM.equals(value)) return value;
        return PLAYER_AUTO;
    }

    public static void setPlayerEngine(Context c, String value) {
        if (!PLAYER_EXO.equals(value) && !PLAYER_SYSTEM.equals(value)) value = PLAYER_AUTO;
        sp(c).edit().putString("player_engine", value).apply();
    }

    public static String playerEngineLabel(Context c) {
        String value = playerEngine(c);
        if (PLAYER_EXO.equals(value)) return "Media3 EXO（固定）";
        if (PLAYER_SYSTEM.equals(value)) return "系统 MediaPlayer（固定）";
        return "自动双内核（推荐）";
    }

    /** 常驻播放倍速，切集和重进播放器都沿用。 */
    public static float speed(Context c) {
        return sp(c).getFloat("play_speed", 1f);
    }

    public static void setSpeed(Context c, float speed) {
        sp(c).edit().putFloat("play_speed", speed).apply();
    }

    /** 默认不在开机时提示更新；用户可在设置的检查更新区域主动开启。 */
    public static boolean autoUpdate(Context c) {
        return sp(c).getBoolean("auto_update", false);
    }

    public static void setAutoUpdate(Context c, boolean v) {
        sp(c).edit().putBoolean("auto_update", v).apply();
    }

    /** v2.0.125 起不再默认自动检查更新：升级后首次启动复位为关闭，避免旧设置继续弹更新框。 */
    public static void resetAutoUpdateOnce(Context c) {
        SharedPreferences p = sp(c);
        if (p.getBoolean("auto_update_reset_2_0_125", false)) return;
        p.edit()
                .putBoolean("auto_update", false)
                .putBoolean("auto_update_reset_2_0_125", true)
                .apply();
    }

    /** 启动页背景样式：0~3 内置渐变，4 为自定义图片。 */
    public static int homeBackgroundStyle(Context c) {
        return Math.max(0, Math.min(4, sp(c).getInt("home_background_style", 0)));
    }

    public static void setHomeBackgroundStyle(Context c, int style) {
        sp(c).edit().putInt("home_background_style", Math.max(0, Math.min(4, style))).apply();
    }

    /** 自定义启动页背景：远程图片地址或本地导入的 file:// 地址。 */
    public static String homeBackgroundCustomUrl(Context c) {
        String v = sp(c).getString("home_background_custom", "");
        return v == null ? "" : v.trim();
    }

    public static void setHomeBackgroundCustomUrl(Context c, String url) {
        sp(c).edit().putString("home_background_custom", url == null ? "" : url.trim()).apply();
    }

    /** 启动页渐变不透明度：0 完全透明，100 完全不透明。 */
    public static int homeBackgroundAlpha(Context c) {
        return Math.max(0, Math.min(100, sp(c).getInt("home_background_alpha", 100)));
    }

    public static void setHomeBackgroundAlpha(Context c, int alpha) {
        sp(c).edit().putInt("home_background_alpha", Math.max(0, Math.min(100, alpha))).apply();
    }

    /** 测速选出的最快前缀线路下标（用于查询 release / 下载），-1 表示暂无。 */
    public static int bestMirrorPrefix(Context c) {
        return sp(c).getInt("best_mirror_prefix", -1);
    }

    public static void setBestMirrorPrefix(Context c, int idx) {
        sp(c).edit().putInt("best_mirror_prefix", idx).apply();
    }

    /** 测速选出的最快线路下标（含直连 -1 / 全部不可达 -2），仅用于展示高亮。 */
    public static int bestMirrorLine(Context c) {
        return sp(c).getInt("best_mirror_line", -2);
    }

    public static void setBestMirrorLine(Context c, int idx) {
        sp(c).edit().putInt("best_mirror_line", idx).apply();
    }

    /** 每个站点记住上次选中的播放源（线路）名称。 */
    public static String lastVodSource(Context c, String siteKey) {
        if (siteKey == null || siteKey.isEmpty()) return "";
        return sp(c).getString("last_vod_src_" + Util.md5(siteKey), "");
    }

    public static void setLastVodSource(Context c, String siteKey, String sourceName) {
        if (siteKey == null || siteKey.isEmpty()) return;
        if (sourceName == null || sourceName.trim().isEmpty()) return;
        sp(c).edit().putString("last_vod_src_" + Util.md5(siteKey), sourceName.trim()).apply();
    }

    private static List<String> lines(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String line : raw.split("\\r?\\n")) {
            String s = line.trim();
            if (!s.isEmpty() && !out.contains(s)) out.add(s);
        }
        return out;
    }
}
