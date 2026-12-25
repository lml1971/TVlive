package com.maoge.tv;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class VodActivity extends BaseActivity {

    private static final String TAG = "VodActivity";

    private final List<VodSite> allSites = new ArrayList<>();
    private final List<VodCategory> categories = new ArrayList<>();
    private final List<VodItem> items = new ArrayList<>();
    private final List<VodCatalog.Line> lines = new ArrayList<>();

    private VodCatalog.Line line;
    private boolean pendingPicker = false;
    private int lineSeq = 0;
    private final java.util.Set<String> failedSites = new java.util.HashSet<>();
    private boolean userPickedLine = false;
    private int autoHops = 0;
    private int netFailStreak = 0;
    private String lastError = "";

    private VodSite site;
    private String tid = "";
    private String keyword = "";
    private boolean loading = false;
    private boolean hasMore = false;
    private int page = 1;
    private int requestSeq = 0;
    private int catSeq = 0;
    private int selectedCat = 0;
    private boolean firstFocus = true;
    private String autoKeyword = "";

    private TextView tvSite;
    private TextView tvStatus;
    private EditText etSearch;
    private LinearLayout catBar;
    private HorizontalScrollView catScroll;
    private final List<VodCategory> shownCats = new ArrayList<>();
    private final java.util.Set<String> emptyCats = new java.util.HashSet<>();
    private RecyclerView rvVideos;

    private VideoAdapter adapter;
    private final ExecutorService executor = Executors.newFixedThreadPool(6);
    private final ExecutorService categoryProbeExecutor = Executors.newSingleThreadExecutor();
    private Hud hud;
    private final android.os.Handler hudHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable hudTick = new Runnable() {
        @Override
        public void run() {
            if (hud != null) hud.tick();
            hudHandler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_vod);
        hud = new Hud(this);

        tvSite = findViewById(R.id.tvSite);
        tvStatus = findViewById(R.id.tvStatus);
        tvStatus.setFocusable(true);
        tvStatus.setClickable(true);
        tvStatus.setOnClickListener(v -> showDiag());
        etSearch = findViewById(R.id.etSearch);
        catBar = findViewById(R.id.catBar);
        catScroll = findViewById(R.id.catScroll);
        rvVideos = findViewById(R.id.rvVideos);

        String kw = getIntent().getStringExtra("keyword");
        if (kw != null && !kw.trim().isEmpty()) {
            autoKeyword = kw.trim();
            etSearch.setText(autoKeyword);
        }

        adapter = new VideoAdapter();
        rvVideos.setLayoutManager(new GridLayoutManager(this,
                getResources().getInteger(R.integer.grid_columns)));
        rvVideos.setAdapter(adapter);
        rvVideos.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (loading || !hasMore) return;
                RecyclerView.LayoutManager lm = rvVideos.getLayoutManager();
                if (lm instanceof LinearLayoutManager) {
                    int last = ((LinearLayoutManager) lm).findLastVisibleItemPosition();
                    if (last >= items.size() - 6) loadItems(true);
                }
            }
        });

        findViewById(R.id.btnInterface).setOnClickListener(v -> showInterfaceDialog());
        findViewById(R.id.btnSite).setOnClickListener(v -> showCurrentSitePicker());
        findViewById(R.id.btnRefresh).setOnClickListener(v -> refreshCatalog());
        findViewById(R.id.btnSearch).setOnClickListener(v -> doSearch());
        findViewById(R.id.btnHistory).setOnClickListener(v ->
                startActivity(new Intent(VodActivity.this, HistoryActivity.class)));
        findViewById(R.id.btnQrSearch).setOnClickListener(v -> PhoneInput.show(this,
                "手机扫码搜索", "手机扫码后输入片名，电视自动搜索", "",
                text -> {
                    etSearch.setText(text);
                    doSearch();
                }));
        etSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                doSearch();
                return true;
            }
            return false;
        });

        List<VodCatalog.Line> peekLines = VodCatalog.peekLines(this);
        if (peekLines != null && !peekLines.isEmpty()) {
            applyLines(peekLines);
        } else {
            tvStatus.setText("正在读取点播线路…");
            loadLines(false);
        }
    }

    private void loadLines(boolean force) {
        VodCatalog.loadLines(this, force, (result, error) -> runOnUiThread(() -> {
            if (result != null && !result.isEmpty()) {
                applyLines(result);
                if (error != null) Util.toast(VodActivity.this, error);
            } else if (error != null) {
                tvStatus.setText(error);
            }
        }));
    }

    private void applyLines(List<VodCatalog.Line> result) {
        lines.clear();
        lines.addAll(result);
        if (line == null) {
            // 设置里选定的默认线路优先；没设置就用上次看过的线路，最后才是第一条。
            String want = Prefs.defaultVodLine(this);
            if (!want.isEmpty()) {
                for (VodCatalog.Line l : lines) {
                    if (l.url.equals(want)) {
                        line = l;
                        break;
                    }
                }
            }
            if (line == null) {
                String last = Prefs.lastVodLine(this);
                if (!last.isEmpty()) {
                    for (VodCatalog.Line l : lines) {
                        if (l.url.equals(last)) {
                            line = l;
                            break;
                        }
                    }
                }
            }
            if (line == null) line = lines.get(0);
        } else {
            for (VodCatalog.Line l : lines) {
                if (l.url.equals(line.url)) {
                    line = l;
                    break;
                }
            }
        }
        Prefs.setLastVodLine(this, line.url);
        loadSitesFor(line, false);
    }

    private void loadSitesFor(VodCatalog.Line target, boolean force) {
        line = target;
        Prefs.setLastVodLine(this, target.url);
        // 网页点播：不扫描站点，直接打开全屏网页
        if (target.web) {
            openWebLine(target);
            return;
        }
        List<VodSite> cached = VodCatalog.peekSites(this, target.url);
        if (cached != null && !cached.isEmpty()) {
            applySites(cached);
            if (!force) {
                if (pendingPicker) {
                    pendingPicker = false;
                    if (!allSites.isEmpty()) showSitePicker(target.name, allSites);
                }
                return;
            }
        }
        final int seq = ++lineSeq;
        tvStatus.setText("正在加载线路「" + target.name + "」…");
        VodCatalog.loadSites(this, target, force, new VodCatalog.Listener() {
            @Override
            public void onProgress(int done, int total, List<VodSite> sites) {
                runOnUiThread(() -> {
                    if (seq != lineSeq) return;
                    tvStatus.setText("正在扫描线路「" + target.name + "」…");
                });
            }

            @Override
            public void onDone(List<VodSite> sites, String error) {
                runOnUiThread(() -> {
                    if (seq != lineSeq) return;
                    if (sites != null && !sites.isEmpty()) {
                        applySites(sites);
                        if (error != null) Util.toast(VodActivity.this, error);
                    } else if (error != null) {
                        if (!pendingPicker && autoNextLine(error)) return;
                        tvStatus.setText(error);
                    }
                    if (pendingPicker) {
                        pendingPicker = false;
                        if (!allSites.isEmpty()) showSitePicker(target.name, allSites);
                    }
                });
            }
        });
    }

    /** 打开网页点播线路：清空站点浏览状态，用全屏网页页打开，返回键回到点播列表。 */
    private void openWebLine(VodCatalog.Line target) {
        line = target;
        Prefs.setLastVodLine(this, target.url);
        pendingPicker = false;
        site = null;
        allSites.clear();
        categories.clear();
        items.clear();
        adapter.notifyDataSetChanged();
        catBar.removeAllViews();
        emptyCats.clear();
        updateCatBarVisibility();
        tvSite.setText(target.name);
        tvStatus.setText("网页点播：" + target.name);
        try {
            Intent i = new Intent(this, WebActivity.class);
            i.putExtra("url", target.url);
            i.putExtra("name", target.name);
            startActivity(i);
        } catch (Exception e) {
            Util.toast(this, "网页打开失败：" + e.getMessage());
        }
    }

    private void refreshCatalog() {
        if (line == null) {
            loadLines(true);
            return;
        }
        if (line.web) {
            openWebLine(line);
            return;
        }
        Util.toast(this, "重新扫描线路「" + line.name + "」…");
        VodCatalog.clearSites(this, line.url);
        Prefs.clearBadSites(this);
        failedSites.clear();
        autoHops = 0;
        allSites.clear();
        site = null;
        items.clear();
        adapter.notifyDataSetChanged();
        catBar.removeAllViews();
        emptyCats.clear();
        updateCatBarVisibility();
        tvSite.setText("");
        loadSitesFor(line, true);
    }

    private void applySites(List<VodSite> sites) {
        allSites.clear();
        allSites.addAll(sites);
        if (site == null) {
            String last = Prefs.lastVodSite(this);
            VodSite pick = null;
            if (last != null && !last.isEmpty()) {
                for (VodSite s : sites) {
                    if (last.equals(s.key)) {
                        pick = s;
                        break;
                    }
                }
            }
            if (pick == null && !allSites.isEmpty()) {
                for (VodSite s : allSites) {
                    if (!Prefs.isBadSite(this, s.key) && !failedSites.contains(s.key)) {
                        pick = s;
                        break;
                    }
                }
                if (pick == null) pick = allSites.get(0);
            }
            if (pick != null) selectSite(pick);
        } else {
            boolean found = false;
            for (VodSite s : sites) {
                if (s.key.equals(site.key)) {
                    site = s;
                    found = true;
                    break;
                }
            }
            if (found) {
                tvSite.setText((line != null ? line.name + " · " : "") + site.name
                        + "  [" + site.kindLabel() + "]");
            } else {
                selectSite(sites.get(0));
            }
        }
        if (allSites.isEmpty()) {
            tvStatus.setText("该线路没有可用站点，可切换其它线路");
        }
    }

    /** 当前源失败时自动尝试同线路下一个源，再尝试下一条线路。 */
    private boolean autoNextSite(String reason) {
        if (site == null) return false;
        // 连续多个源都是网络错误时熔断：多半是 VPN/代理或当前网络问题，继续跳 230 个源没意义
        netFailStreak = isNetError(reason) ? netFailStreak + 1 : 0;
        if (netFailStreak >= 4) {
            netFailStreak = 0;
            tvStatus.setText("连续多个源连接失败（" + (reason == null ? "" : reason) + "）\n"
                    + "疑似网络/VPN 问题：请关闭 VPN 或代理后重进点播，或点「站点」手动换源。");
            Util.toast(this, "多个源连接失败，请检查网络或关闭 VPN");
            return false;
        }
        failedSites.add(site.key);
        Prefs.markBadSite(this, site.key);
        int n = allSites.size();
        int start = allSites.indexOf(site);
        int pick = -1;
        for (int k = 1; k <= n; k++) {
            int i = (start + k) % n;
            VodSite s = allSites.get(i);
            if (s.key.equals(site.key) || failedSites.contains(s.key)) continue;
            if (pick < 0) pick = i;
            if (!Prefs.isBadSite(this, s.key)) {
                pick = i;
                break;
            }
        }
        if (pick >= 0) {
            String why = reason == null ? "" : reason.trim();
            if (why.length() > 60) why = why.substring(0, 60) + "…";
            Log.i(TAG, "源「" + site.name + "」失败" + (why.isEmpty() ? "" : "：" + why) + "，切下一个源");
            selectSite(allSites.get(pick));
            return true;
        }
        if (autoNextLine(reason)) {
            Log.i(TAG, "本线路源不可用，自动切换线路");
            return true;
        }
        return false;
    }

    private static boolean isNetError(String reason) {
        if (reason == null) return false;
        String r = reason.toLowerCase();
        return r.contains("connection closed") || r.contains("connection reset")
                || r.contains("timeout") || r.contains("timed out") || r.contains("ssl")
                || r.contains("failed to connect") || r.contains("unable to resolve host")
                || r.contains("unexpected end of stream") || r.contains("socket");
    }

    private boolean autoNextLine(String reason) {
        if (line == null || lines.size() < 2 || userPickedLine) return false;
        if (autoHops >= lines.size()) return false;
        int idx = lines.indexOf(line);
        if (idx < 0) return false;
        for (int k = 1; k <= lines.size(); k++) {
            VodCatalog.Line next = lines.get((idx + k) % lines.size());
            if (next.url.equals(line.url)) continue;
            autoHops++;
            switchLine(next, false);
            return true;
        }
        return false;
    }

    private void selectSite(VodSite s) {
        site = s;
        Prefs.setLastVodSite(this, s.key);
        tvSite.setText((line != null ? line.name + " · " : "") + s.name
                + "  [" + s.kindLabel() + "]");
        keyword = "";
        tid = "";
        selectedCat = 0;
        etSearch.setText("");
        categories.clear();
        items.clear();
        adapter.showSite = false;
        adapter.notifyDataSetChanged();
        catBar.removeAllViews();
        emptyCats.clear();
        updateCatBarVisibility();
        hasMore = false;
        requestSeq++;
        catSeq++;
        loadCategories(s);
    }

    private void loadCategories(VodSite s) {
        final int seq = ++catSeq;
        tvStatus.setText("正在读取分类…");
        executor.execute(() -> {
            List<VodCategory> list = new ArrayList<>();
            String err = null;
            try {
                list = SpiderHub.categories(s);
            } catch (Throwable e) {
                // 缺类等 Error 也要转成提示，否则后台线程直接崩掉
                err = e.toString();
            }
            final List<VodCategory> result = list;
            final String error = err;
            runOnUiThread(() -> {
                if (seq != catSeq || site != s) return;
                categories.clear();
                categories.addAll(result);
                // 非 CMS 源（CSP/DRPY/PY）空 tid 常返回空列表，默认落在第一个分类
                if (!result.isEmpty() && !s.isCms()) {
                    selectedCat = 1;
                    tid = catId(result.get(0));
                } else {
                    selectedCat = 0;
                    tid = "";
                }
                buildCategoryChips(-1);
                prune360EmptyCategories(s, result, seq);
                if (error != null) {
                    lastError = "分类读取：" + error;
                    tvStatus.setText("分类读取失败，仍可浏览最新内容（" + error + "）");
                } else if (result.isEmpty()) {
                    // 探测完 ac=list/videolist/detail 仍没有分类，说明是接口本身没给
                    tvStatus.setText("该站点没有返回分类（点此看诊断），已显示全部内容");
                }
                if (!autoKeyword.isEmpty()) {
                    String word = autoKeyword;
                    autoKeyword = "";
                    keyword = word;
                    etSearch.setText(word);
                    page = 1;
                    hasMore = false;
                    loadItems(false);
                    return;
                }
                loadItems(false);
            });
        });
    }

    /** 360 的分类逐个试取第一页，确认空列表后隐藏；请求失败不误删分类。 */
    private void prune360EmptyCategories(VodSite target, List<VodCategory> source, int seq) {
        String identity = (target.name == null ? "" : target.name) + " "
                + (target.api == null ? "" : target.api);
        if (!identity.contains("360")) return;
        for (VodCategory category : source) {
            if (category == null || category.id == null || category.id.isEmpty()) continue;
            categoryProbeExecutor.execute(() -> {
                final List<VodItem> probe;
                try {
                    probe = SpiderHub.list(target, category.id, 1);
                } catch (Throwable ignored) {
                    return;
                }
                if (probe == null || !probe.isEmpty()) return;
                runOnUiThread(() -> {
                    if (seq != catSeq || site != target) return;
                    String key = catKey(category);
                    if (emptyCats.contains(key)) return;
                    boolean selected = catId(category).equals(tid);
                    emptyCats.add(key);
                    if (selected) {
                        selectedCat = 0;
                        tid = "";
                    } else if (!tid.isEmpty()) {
                        int visibleIndex = 1;
                        selectedCat = 0;
                        for (VodCategory c : categories) {
                            if (emptyCats.contains(catKey(c))) continue;
                            if (catId(c).equals(tid)) {
                                selectedCat = visibleIndex;
                                break;
                            }
                            visibleIndex++;
                        }
                    }
                    buildCategoryChips(-1);
                    if (selected) loadItems(false);
                });
            });
        }
    }

    /** 部分 CSP 的 class 只有名称没有 type_id，非 CMS 源用名称当 tid 试一次。 */
    private String catId(VodCategory c) {
        if (c == null) return "";
        if (c.id != null && !c.id.isEmpty()) return c.id;
        return site != null && !site.isCms() ? c.name : "";
    }

    private void buildCategoryChips(int focusIndex) {
        catBar.removeAllViews();
        shownCats.clear();
        addChip("全部", 0, focusIndex == 0);
        for (VodCategory c : categories) {
            if (emptyCats.contains(catKey(c))) continue;
            shownCats.add(c);
            addChip(c.name, shownCats.size(), focusIndex == shownCats.size());
        }
        updateCatBarVisibility();
        if (focusIndex >= 0 && focusIndex < catBar.getChildCount()) {
            final View chip = catBar.getChildAt(focusIndex);
            chip.post(chip::requestFocus);
        }
    }

    /** 无分类（或分类全被判定为空）的站点不再占用屏幕显示分类栏。 */
    private void updateCatBarVisibility() {
        if (catScroll == null) return;
        int visible = 0;
        for (VodCategory c : categories) {
            if (!emptyCats.contains(catKey(c))) visible++;
        }
        catScroll.setVisibility(visible > 0 ? View.VISIBLE : View.GONE);
    }

    private String catKey(VodCategory c) {
        if (c == null) return "";
        if (c.id != null && !c.id.isEmpty()) return "id:" + c.id;
        return "name:" + c.name;
    }

    private VodCategory findCategory(String typeId) {
        for (VodCategory c : categories) {
            if (catId(c).equals(typeId)) return c;
        }
        return null;
    }

    private void addChip(String label, int index, boolean focused) {
        TextView chip = new TextView(this);
        chip.setText(label);
        chip.setTextSize(13);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setFocusable(true);
        chip.setClickable(true);
        chip.setPadding(Util.dp(this, 15), Util.dp(this, 8), Util.dp(this, 15), Util.dp(this, 8));
        if (index == selectedCat) {
            chip.setBackgroundResource(R.drawable.bg_chip_selected);
            chip.setTextColor(0xFF1A0D04);
        } else {
            chip.setBackgroundResource(R.drawable.bg_chip);
            chip.setTextColor(ContextCompat.getColorStateList(this, R.color.chip_text));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Util.dp(this, 8);
        catBar.addView(chip, lp);
        chip.setOnClickListener(v -> {
            if (loading) return;
            selectedCat = index;
            tid = index == 0 || index - 1 >= shownCats.size()
                    ? "" : catId(shownCats.get(index - 1));
            keyword = "";
            etSearch.setText("");
            adapter.showSite = false;
            page = 1;
            hasMore = false;
            buildCategoryChips(index);
            loadItems(false);
        });
    }

    private void doSearch() {
        if (site == null) {
            Util.toast(this, "站点还没准备好");
            return;
        }
        String word = etSearch.getText().toString().trim();
        if (word.isEmpty()) {
            Util.toast(this, "请输入片名");
            return;
        }
        hideKeyboard();
        keyword = word;
        adapter.showSite = false;
        page = 1;
        hasMore = false;
        loadItems(false);
    }

    private void loadItems(boolean append) {
        if (site == null) return;
        if (loading && append) return;
        final VodSite curSite = site;
        final int seq = ++requestSeq;
        final int p = append ? page + 1 : 1;
        final String word = keyword;
        final String typeId = tid;
        final boolean searchMode = !word.isEmpty();
        // 恢复首页豆瓣热播（国产最新优先）；点具体分类仍看站点自己的内容
        final boolean doubanHome = !curSite.isCactus() && !searchMode && typeId.isEmpty();
        loading = true;
        if (!append) {
            tvStatus.setText("加载中…");
        }
        executor.execute(() -> {
            List<VodItem> list = new ArrayList<>();
            String err = null;
            boolean doubanLoaded = false;
            try {
                if (searchMode) {
                    list = SpiderHub.search(curSite, word, p);
                } else if (doubanHome) {
                    try {
                        list = DoubanApi.home(curSite, p);
                        doubanLoaded = !list.isEmpty();
                    } catch (Exception ignored) {
                    }
                    if (!doubanLoaded && p == 1) {
                        try {
                            list = SpiderHub.homeItems(curSite);
                        } catch (Exception ignored) {
                        }
                        if (list.isEmpty()) list = SpiderHub.list(curSite, typeId, p);
                    }
                } else if (typeId.isEmpty() && p == 1) {
                    // 首页优先站点自己的推荐；没有分类的站点也能出内容
                    try {
                        list = SpiderHub.homeItems(curSite);
                    } catch (Exception ignored) {
                    }
                    if (list.isEmpty()) list = SpiderHub.list(curSite, typeId, p);
                } else {
                    list = SpiderHub.list(curSite, typeId, p);
                }
            } catch (Throwable e) {
                // JAR 爬虫可能抛 NoClassDefFoundError / StackOverflowError，
                // 只捕 Exception 会让后台线程崩溃，表现为软件直接退出
                err = e.toString();
            }
            final List<VodItem> result = list;
            final boolean showDouban = doubanLoaded || (doubanHome && p > 1);
            final String error = err;
            runOnUiThread(() -> {
                if (seq != requestSeq || site != curSite) return;
                loading = false;
                if (append) {
                    items.addAll(result);
                } else {
                    items.clear();
                    items.addAll(result);
                }
                page = p;
                hasMore = result.size() >= 12;
                adapter.notifyDataSetChanged();
                // 接口没给分类时，用影片条目自带的类型补一份，保证分类栏能出来
                if (!searchMode && p == 1 && categories.isEmpty() && !result.isEmpty()) {
                    java.util.LinkedHashMap<String, VodCategory> map = new java.util.LinkedHashMap<>();
                    for (VodItem it : result) {
                        if (it.typeName == null || it.typeName.isEmpty()) continue;
                        map.put(it.typeId + "|" + it.typeName, new VodCategory(it.typeId, it.typeName));
                    }
                    if (!map.isEmpty()) {
                        categories.addAll(new ArrayList<>(map.values()));
                        buildCategoryChips(-1);
                    }
                }
                if (error != null) {
                    lastError = error;
                    if (!searchMode && p == 1 && autoNextSite(error)) return;
                    tvStatus.setText("加载失败：" + error);
                    return;
                }
                if (items.isEmpty()) {
                    if (searchMode) {
                        tvStatus.setText("没有搜到「" + word + "」");
                    } else if (!categories.isEmpty() && typeId.isEmpty()) {
                        tvStatus.setText("该源需先点上方具体分类，或直接输入片名搜索");
                    } else if (!typeId.isEmpty()) {
                        VodCategory empty = findCategory(typeId);
                        if (empty != null) {
                            // 该分类没有内容就隐藏，回到全部，避免空分类一直占位置
                            emptyCats.add(catKey(empty));
                            selectedCat = 0;
                            tid = "";
                            buildCategoryChips(0);
                            loadItems(false);
                            return;
                        }
                        tvStatus.setText("该分类返回空列表，可换分类、换源，或直接搜索片名");
                    } else {
                        tvStatus.setText("暂无内容，可尝试输入片名搜索");
                    }
                    return;
                }
                String catName = showDouban ? "豆瓣热门"
                        : (categories.isEmpty() && typeId.isEmpty() ? "首页推荐" : "全部");
                for (VodCategory c : categories) {
                    if (c.id.equals(typeId)) {
                        catName = c.name;
                        break;
                    }
                }
                tvStatus.setText(curSite.name + " · " + (searchMode ? "搜索 " + word : catName)
                        + " · " + items.size() + " 条" + (hasMore ? " · 继续下滑加载" : ""));
                if (firstFocus && Util.isTv(VodActivity.this)) {
                    firstFocus = false;
                    rvVideos.requestFocus();
                }
            });
        });
    }

    /** 点状态栏查看完整错误与接口地址，toast 截断后也能拿到原文；地址做脱敏，避免线路外流。 */
    private void showDiag() {
        StringBuilder sb = new StringBuilder();
        if (line != null) sb.append("线路：").append(line.name).append('\n');
        if (site != null) {
            sb.append("源：").append(site.name).append("  [").append(site.kindLabel()).append("]\n");
            sb.append("API：").append(Obf.mask(site.api)).append('\n');
            if (site.ext != null && !site.ext.isEmpty()) sb.append("EXT：").append(Obf.mask(site.ext)).append('\n');
            if (site.spiderJar != null && !site.spiderJar.isEmpty()) {
                sb.append("Spider：").append(Obf.mask(site.spiderJar)).append('\n');
            }
            if (site.jar != null && !site.jar.isEmpty()) sb.append("Jar：").append(Obf.mask(site.jar)).append('\n');
        }
        sb.append("\n最近错误（完整）：\n")
                .append(lastError == null || lastError.isEmpty() ? "无" : lastError);
        if (site != null && site.isCms() && CmsApi.lastTrace != null && !CmsApi.lastTrace.isEmpty()) {
            sb.append("\n\n分类探测（判断源没给分类还是请求失败）：\n").append(CmsApi.lastTrace);
        }
        if (site != null && (site.isCsp() || site.isJar())) {
            String call = JarSpider.lastCall();
            if (!call.isEmpty()) sb.append("\n\n最近接口调用：").append(call);
            String raw = JarSpider.lastResult();
            if (raw != null && !raw.isEmpty()) {
                sb.append("\n\n最近接口返回（判断源失效还是解析问题）：\n").append(raw);
            }
        }
        sb.append("\n\n点上方分类或直接搜索可重试；把本页截图发给开发者。");
        final String text = sb.toString();
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTextIsSelectable(true);
        tv.setPadding(Util.dp(this, 16), Util.dp(this, 12), Util.dp(this, 16), Util.dp(this, 12));
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("源诊断")
                .setView(sv)
                .setPositiveButton("复制", (d, w) -> {
                    try {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                getSystemService(CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("diag", text));
                        Util.toast(this, "已复制");
                    } catch (Exception ignored) {
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void hideKeyboard() {
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(etSearch.getWindowToken(), 0);
        } catch (Exception ignored) {
        }
    }

    /** “站点”只在当前线路内快速选源。 */
    private void showCurrentSitePicker() {
        if (line == null) {
            Util.toast(this, "接口正在读取，请稍候…");
            return;
        }
        if (line.web) {
            Util.toast(this, "网页线路没有站点，请点“接口”重新选择");
            return;
        }
        if (!allSites.isEmpty()) {
            showSitePicker(line.name, allSites);
            return;
        }
        pendingPicker = true;
        loadSitesFor(line, false);
    }

    /** “接口”明确走两级选择：先选接口/线路，再选该线路的站点。 */
    private void showInterfaceDialog() {
        if (lines.isEmpty()) {
            Util.toast(this, "接口正在读取，请稍候…");
            return;
        }
        final String[] labels = new String[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            VodCatalog.Line l = lines.get(i);
            String mark = line != null && line.url.equals(l.url) ? "● " : "";
            if (l.web) {
                labels[i] = mark + l.name + "  (网页)";
                continue;
            }
            List<VodSite> cached = VodCatalog.peekSites(this, l.url);
            labels[i] = mark + l.name + "  (" + (cached == null ? "未扫描" : cached.size() + " 个源") + ")";
        }
        new AlertDialog.Builder(this)
                .setTitle("选择接口 / 线路")
                .setItems(labels, (d, which) -> {
                    VodCatalog.Line target = lines.get(which);
                    userPickedLine = true;
                    autoHops = 0;
                    if (line != null && line.url.equals(target.url) && !allSites.isEmpty()) {
                        showSitePicker(target.name, allSites);
                    } else {
                        switchLine(target, true);
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void switchLine(VodCatalog.Line target, boolean openPicker) {
        if (line != null && line.url.equals(target.url) && !allSites.isEmpty()) {
            if (openPicker) showSitePicker(target.name, allSites);
            return;
        }
        pendingPicker = openPicker;
        site = null;
        allSites.clear();
        categories.clear();
        items.clear();
        adapter.notifyDataSetChanged();
        catBar.removeAllViews();
        tvSite.setText(target.name);
        tvStatus.setText("正在加载线路「" + target.name + "」…");
        loadSitesFor(target, false);
    }

    private void showSitePicker(String configName, List<VodSite> pool) {
        View content = LayoutInflater.from(this).inflate(R.layout.dialog_list, null);
        EditText filter = content.findViewById(R.id.etFilter);
        TextView count = content.findViewById(R.id.tvCount);
        TextView type = content.findViewById(R.id.tvType);
        RecyclerView rv = content.findViewById(R.id.rvList);
        rv.setLayoutManager(new LinearLayoutManager(this));

        final List<VodSite> shown = new ArrayList<>(pool);
        final SiteAdapter siteAdapter = new SiteAdapter(shown);
        rv.setAdapter(siteAdapter);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("选择源 · " + configName)
                .setView(content)
                .setNegativeButton("关闭", null)
                .create();

        final Runnable rebuild = new Runnable() {
            @Override
            public void run() {
                String f = filter.getText().toString().trim().toLowerCase();
                shown.clear();
                for (VodSite s : pool) {
                    String text = (s.name + " " + s.kindLabel()).toLowerCase();
                    if (f.isEmpty() || text.contains(f)) shown.add(s);
                }
                int hidden = line != null ? VodCatalog.hiddenCsp(line.url) : 0;
                count.setText("共 " + shown.size() + " 个源"
                        + (hidden > 0 ? "（" + hidden + " 个 CSP 缺 spider 已隐藏）" : ""));
                type.setText("◀ 切换接口");
                siteAdapter.notifyDataSetChanged();
            }
        };

        type.setOnClickListener(v -> {
            dialog.dismiss();
            showInterfaceDialog();
        });
        filter.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count1, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count1) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                rebuild.run();
            }
        });
        siteAdapter.onPick = s -> {
            netFailStreak = 0; // 手动选源后重新计算网络失败熔断
            dialog.dismiss();
            selectSite(s);
        };
        rebuild.run();
        dialog.show();
    }

    private class SiteAdapter extends RecyclerView.Adapter<SiteAdapter.VH> {
        interface Pick {
            void onPick(VodSite s);
        }

        private final List<VodSite> data;
        Pick onPick;

        SiteAdapter(List<VodSite> data) {
            this.data = data;
        }

        class VH extends RecyclerView.ViewHolder {
            final TextView name;
            final TextView sub;

            VH(View v) {
                super(v);
                name = v.findViewById(R.id.tvName);
                sub = v.findViewById(R.id.tvSub);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_site, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            VodSite s = data.get(position);
            holder.name.setText(s.name);
            holder.sub.setText(s.configName + " · " + s.kindLabel()
                    + (s.searchable ? "" : " · 不支持搜索"));
            holder.itemView.setOnClickListener(v -> {
                int pos = holder.getAdapterPosition();
                if (pos >= 0 && onPick != null) onPick.onPick(data.get(pos));
            });
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }

    private class VideoAdapter extends RecyclerView.Adapter<VideoAdapter.VH> {
        boolean showSite = false;

        class VH extends RecyclerView.ViewHolder {
            final ImageView poster;
            final TextView name;
            final TextView remark;

            VH(View v) {
                super(v);
                poster = v.findViewById(R.id.imgPoster);
                name = v.findViewById(R.id.tvName);
                remark = v.findViewById(R.id.tvRemark);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_video, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            VodItem item = items.get(position);
            holder.name.setText(item.name);
            holder.remark.setText(item.subtitle(showSite));
            Glide.with(holder.poster.getContext())
                    .load(Util.imageUrl(item.pic))
                    .placeholder(R.drawable.bg_poster)
                    .error(R.drawable.bg_poster)
                    .centerCrop()
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(holder.poster);
            holder.itemView.setOnClickListener(v -> {
                VodSession.site = item.site != null ? item.site : site;
                VodSession.item = item;
                VodSession.detail = null;
                startActivity(new Intent(VodActivity.this, VodDetailActivity.class));
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (hud != null) {
            hud.setSpeedVisible(true);
            hud.start();
        }
        hudHandler.removeCallbacks(hudTick);
        hudHandler.post(hudTick);
    }

    @Override
    protected void onStop() {
        super.onStop();
        hudHandler.removeCallbacks(hudTick);
        if (hud != null) hud.stop();
    }

    @Override
    protected boolean dpadFocusFallback() {
        return true;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        hudHandler.removeCallbacks(hudTick);
        if (hud != null) hud.stop();
        requestSeq++;
        lineSeq++;
        catSeq++;
        executor.shutdownNow();
        categoryProbeExecutor.shutdownNow();
    }
}
