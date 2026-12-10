package com.maoge.tv;

import android.content.Context;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 播放失败后的自动寻源：
 * 1. 同线路的其它站点；
 * 2. 其它线路已缓存的站点；
 * 3. 必要时扫描一两条没有缓存的线路。
 */
final class AutoSource {

    interface Callback {
        boolean isCancelled();

        void onProgress(String message);

        void onFound(VodSite site, VodItem item, VodDetail detail, int sourceIndex, int episodeIndex);

        void onExhausted();
    }

    private static final int MAX_SITES = 16;
    private static final int SAME_LINE_LIMIT = 10;
    private static final int OTHER_CACHED_LIMIT = 6;
    private static final int LINE_SCAN_LIMIT = 3;
    private static final long LINE_SCAN_WAIT_MS = 7000L;

    private AutoSource() {
    }

    static void search(Context context, String title, String episodeName, int episodeIndex,
                       int episodeCount, VodSite currentSite, Set<String> excludeKeys,
                       Callback cb) {
        searchInternal(context, title, episodeName, episodeIndex, episodeCount,
                currentSite, excludeKeys, false, cb);
    }

    static void searchIncludingCurrent(Context context, String title, String episodeName,
                                       int episodeIndex, int episodeCount, VodSite currentSite,
                                       Set<String> excludeKeys, Callback cb) {
        searchInternal(context, title, episodeName, episodeIndex, episodeCount,
                currentSite, excludeKeys, true, cb);
    }

    private static void searchInternal(Context context, String title, String episodeName,
                                       int episodeIndex, int episodeCount, VodSite currentSite,
                                       Set<String> excludeKeys, boolean includeCurrent, Callback cb) {
        if (title == null || title.trim().isEmpty()) {
            cb.onExhausted();
            return;
        }
        Context app = context.getApplicationContext();
        List<VodSite> candidates = buildCandidates(app, currentSite, excludeKeys, includeCurrent);
        if (candidates.isEmpty()) {
            cb.onExhausted();
            return;
        }
        int tried = 0;
        for (VodSite s : candidates) {
            if (cb.isCancelled()) return;
            if (tried >= MAX_SITES) break;
            if (!s.searchable || s.key == null) continue;
            tried++;
            String line = s.configName == null || s.configName.isEmpty() ? "" : "[" + s.configName + "] ";
            cb.onProgress("正在尝试 " + line + s.name);
            try {
                Found found = trySite(app, s, title, episodeName, episodeIndex, episodeCount);
                if (found != null) {
                    cb.onFound(s, found.item, found.detail, found.sourceIndex, found.episodeIndex);
                    return;
                }
            } catch (Exception ignored) {
            }
        }
        if (!cb.isCancelled()) cb.onExhausted();
    }

    private static List<VodSite> buildCandidates(Context app, VodSite current, Set<String> exclude,
                                                 boolean includeCurrent) {
        Set<String> seen = new HashSet<>();
        if (exclude != null) seen.addAll(exclude);
        if (current != null && !includeCurrent) seen.add(current.key);

        List<VodCatalog.Line> lines = VodCatalog.peekLines(app);
        if (lines == null) lines = new ArrayList<>();

        List<VodSite> sameLine = new ArrayList<>();
        if (current != null) {
            if (includeCurrent && current.key != null && !seen.contains(current.key)) {
                sameLine.add(current);
                seen.add(current.key);
            }
            if (current.configUrl != null) {
                append(sameLine, VodCatalog.peekSites(app, current.configUrl), seen);
            }
        }
        List<VodSite> others = new ArrayList<>();
        List<VodCatalog.Line> missing = new ArrayList<>();
        for (VodCatalog.Line l : lines) {
            if (current != null && l.url.equals(current.configUrl)) continue;
            List<VodSite> sites = VodCatalog.peekSites(app, l.url);
            if (sites == null || sites.isEmpty()) {
                missing.add(l);
            } else {
                append(others, sites, seen);
            }
        }

        List<VodSite> out = new ArrayList<>();
        addLimited(out, orderGoodFirst(app, sameLine), SAME_LINE_LIMIT);
        addLimited(out, orderGoodFirst(app, others), OTHER_CACHED_LIMIT);

        if (out.size() < MAX_SITES) {
            int scanned = 0;
            for (VodCatalog.Line l : missing) {
                if (scanned >= LINE_SCAN_LIMIT) break;
                List<VodSite> sites = loadLine(app, l);
                if (sites == null || sites.isEmpty()) continue;
                scanned++;
                append(out, orderGoodFirst(app, sites), seen);
                if (out.size() >= MAX_SITES) break;
            }
        }
        return out;
    }

    private static List<VodSite> loadLine(Context app, VodCatalog.Line line) {
        final List<VodSite> out = new ArrayList<>();
        final CountDownLatch latch = new CountDownLatch(1);
        try {
            VodCatalog.loadSites(app, line, false, new VodCatalog.Listener() {
                @Override
                public void onProgress(int done, int total, List<VodSite> sites) {
                }

                @Override
                public void onDone(List<VodSite> sites, String error) {
                    if (sites != null) out.addAll(sites);
                    latch.countDown();
                }
            });
            latch.await(LINE_SCAN_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void append(List<VodSite> out, List<VodSite> sites, Set<String> seen) {
        if (sites == null) return;
        for (VodSite s : sites) {
            if (s == null || s.key == null || seen.contains(s.key)) continue;
            seen.add(s.key);
            out.add(s);
        }
    }

    private static void addLimited(List<VodSite> out, List<VodSite> sites, int limit) {
        int n = 0;
        for (VodSite s : sites) {
            if (n >= limit) break;
            out.add(s);
            n++;
        }
    }

    /** 今天没被标记失败的站点优先，但不彻底排除，避免全部不可用时无源可换。 */
    private static List<VodSite> orderGoodFirst(Context app, List<VodSite> sites) {
        List<VodSite> good = new ArrayList<>();
        List<VodSite> bad = new ArrayList<>();
        for (VodSite s : sites) {
            if (Prefs.isBadSite(app, s.key)) bad.add(s);
            else good.add(s);
        }
        good.addAll(bad);
        return good;
    }

    private static Found trySite(Context app, VodSite site, String title, String episodeName,
                                 int episodeIndex, int episodeCount) throws Exception {
        if (VodFilter.isAdult(site.name)) return null;
        VodItem best = null;
        for (String query : titleVariants(title)) {
            List<VodItem> hits = VodFilter.items(SpiderHub.search(site, query, 1));
            best = pickItem(hits, query);
            if (best == null && !query.equals(title)) best = pickItem(hits, title);
            if (best != null) break;
        }
        if (best == null) return null;
        if (best.site == null) best.site = site;

        VodDetail detail = SpiderHub.detail(site, best.id);
        if (detail == null || detail.sources.isEmpty()) return null;
        if (detail.site == null) detail.site = site;

        int si = pickSource(detail, episodeName, episodeIndex, episodeCount);
        VodDetail.VodSource src = detail.source(si);
        if (src == null || src.episodes.isEmpty()) return null;
        int ei = pickEpisode(src, episodeName, episodeIndex);
        return new Found(best, detail, si, ei);
    }

    /** 豆瓣标题常带副标题、季数、年份，取几种主要写法依次尝试搜索。 */
    private static List<String> titleVariants(String title) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        String raw = title == null ? "" : title.trim();
        out.add(raw);
        out.add(baseTitle(raw));
        String main = raw.replaceAll("[（(【\\[].*?[)）】\\]]", "")
                .split("[\\s:：·|/—\\-]+")[0].trim();
        out.add(main);
        out.add(main.replaceAll("第[一二三四五六七八九十0-9]+季", "").trim());
        out.remove("");
        return new ArrayList<>(out);
    }

    private static VodItem pickItem(List<VodItem> hits, String title) {
        if (hits == null || hits.isEmpty()) return null;
        String target = norm(title);
        if (target.isEmpty()) return null;
        VodItem prefix = null;
        VodItem contain = null;
        for (VodItem item : hits) {
            if (item == null || item.name == null) continue;
            String n = norm(item.name);
            if (n.isEmpty()) continue;
            if (n.equals(target)) return item;               // 精确命中（年份已归一）
            if (prefix == null && target.length() >= 2 && n.startsWith(target)) prefix = item;
            else if (contain == null && (n.contains(target) || target.contains(n))) contain = item;
        }
        // 关键字匹配：优先前缀，再退到包含，让“故土”能命中站点里的“故土2026”
        return prefix != null ? prefix : contain;
    }

    private static int pickSource(VodDetail detail, String episodeName, int episodeIndex,
                                  int episodeCount) {
        int best = 0;
        int bestScore = -1;
        for (int i = 0; i < detail.sources.size(); i++) {
            VodDetail.VodSource s = detail.sources.get(i);
            if (s.episodes.isEmpty()) continue;
            int score = 1;
            if (s.episodes.size() == episodeCount) score += 4;
            if (s.episodes.size() > episodeIndex) score += 1;
            if (episodeName != null && !episodeName.isEmpty()
                    && indexOfEpisode(s, episodeName) >= 0) {
                score += 10;
            }
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    private static int indexOfEpisode(VodDetail.VodSource src, String name) {
        String target = norm(name);
        for (int i = 0; i < src.episodes.size(); i++) {
            if (norm(src.episodes.get(i).name).equals(target)) return i;
        }
        return -1;
    }

    private static int pickEpisode(VodDetail.VodSource src, String episodeName, int episodeIndex) {
        int idx = indexOfEpisode(src, episodeName);
        if (idx >= 0) return idx;
        if (episodeIndex < 0) return 0;
        if (episodeIndex >= src.episodes.size()) return src.episodes.size() - 1;
        return episodeIndex;
    }

    /** 去掉标点、空白、季数、清晰度等噪音，便于跨站匹配片名。 */
    static String norm(String raw) {
        if (raw == null) return "";
        String s = raw.toLowerCase(Locale.US);
        s = s.replaceAll("第[一二三四五六七八九十百0-9]+季", "");
        s = s.replaceAll("第0*(\\d+)", "第$1");
        s = s.replaceAll("(高清|超清|蓝光|完整版|国语版?|粤语版?|中字|hd|4k|1080p|720p)", "");
        s = s.replaceAll("[\\s\\p{P}\\p{S}]", "");
        // 去掉片名末尾的年份（带“年”也可），让“故土”与站点“故土2026/故土2026年”归一为同一片名；
        // 用非数字前缀的后顾，避免纯数字片名（如“2012”）被误删。
        s = s.replaceAll("(?<=\\D)(?:19|20)\\d{2}年?$", "");
        return s;
    }

    private static String baseTitle(String title) {
        if (title == null) return "";
        String s = title.trim()
                .replaceAll("第[一二三四五六七八九十百0-9]+季", "")
                .replaceAll("[（(]\\s*(国语|粤语|高清|完整版)\\s*[)）]", "")
                .trim();
        return s;
    }

    private static final class Found {
        final VodItem item;
        final VodDetail detail;
        final int sourceIndex;
        final int episodeIndex;

        Found(VodItem item, VodDetail detail, int sourceIndex, int episodeIndex) {
            this.item = item;
            this.detail = detail;
            this.sourceIndex = sourceIndex;
            this.episodeIndex = episodeIndex;
        }
    }
}
