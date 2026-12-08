package com.maoge.tv;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class VodActivity extends AppCompatActivity {

    private final List<VodSite> allSites = new ArrayList<>();
    private final List<VodSite> cmsSites = new ArrayList<>();
    private final List<VodCategory> categories = new ArrayList<>();
    private final List<VodItem> items = new ArrayList<>();

    private VodSite site;
    private String tid = "";
    private String keyword = "";
    private boolean aggregated = false;
    private boolean showAllSites = false;
    private boolean loading = false;
    private boolean hasMore = false;
    private int page = 1;
    private int requestSeq = 0;
    private int catSeq = 0;
    private int selectedCat = 0;
    private boolean firstFocus = true;

    private TextView tvSite;
    private TextView tvStatus;
    private EditText etSearch;
    private LinearLayout catBar;
    private RecyclerView rvVideos;

    private VideoAdapter adapter;
    private final ExecutorService executor = Executors.newFixedThreadPool(6);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_vod);

        tvSite = findViewById(R.id.tvSite);
        tvStatus = findViewById(R.id.tvStatus);
        etSearch = findViewById(R.id.etSearch);
        catBar = findViewById(R.id.catBar);
        rvVideos = findViewById(R.id.rvVideos);

        adapter = new VideoAdapter();
        rvVideos.setLayoutManager(new GridLayoutManager(this,
                getResources().getInteger(R.integer.grid_columns)));
        rvVideos.setAdapter(adapter);
        rvVideos.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (loading || !hasMore || aggregated) return;
                RecyclerView.LayoutManager lm = rvVideos.getLayoutManager();
                if (lm instanceof LinearLayoutManager) {
                    int last = ((LinearLayoutManager) lm).findLastVisibleItemPosition();
                    if (last >= items.size() - 6) loadItems(true);
                }
            }
        });

        findViewById(R.id.btnSite).setOnClickListener(v -> showSiteDialog());
        findViewById(R.id.btnRefresh).setOnClickListener(v -> refreshCatalog());
        findViewById(R.id.btnSearch).setOnClickListener(v -> doSearch());
        findViewById(R.id.btnAgg).setOnClickListener(v -> doAggregatedSearch());
        etSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                doSearch();
                return true;
            }
            return false;
        });

        List<VodSite> peek = VodCatalog.peek(this);
        if (peek != null && !peek.isEmpty()) {
            applySites(peek);
        } else {
            tvStatus.setText("正在扫描点播聚合配置，请稍候…");
        }
        loadCatalog(false);
    }

    private void loadCatalog(boolean force) {
        VodCatalog.load(this, force, new VodCatalog.Listener() {
            @Override
            public void onProgress(int done, int total, List<VodSite> sites) {
                runOnUiThread(() -> {
                    if (site == null) {
                        tvStatus.setText("正在扫描点播配置 " + done + "/" + total
                                + "，已发现 " + sites.size() + " 个站点…");
                    }
                });
            }

            @Override
            public void onDone(List<VodSite> sites, String error) {
                runOnUiThread(() -> {
                    if (sites != null && !sites.isEmpty()) {
                        applySites(sites);
                        if (error != null) Util.toast(VodActivity.this, error);
                    } else if (error != null) {
                        tvStatus.setText(error);
                    }
                });
            }
        });
    }

    private void refreshCatalog() {
        if (VodCatalog.isLoading()) {
            Util.toast(this, "正在扫描中，请稍候…");
            return;
        }
        Util.toast(this, "重新扫描点播聚合…");
        VodCatalog.clear(this);
        allSites.clear();
        cmsSites.clear();
        site = null;
        items.clear();
        adapter.notifyDataSetChanged();
        catBar.removeAllViews();
        tvSite.setText("");
        tvStatus.setText("正在重新扫描点播聚合配置…");
        loadCatalog(true);
    }

    private void applySites(List<VodSite> sites) {
        allSites.clear();
        allSites.addAll(sites);
        cmsSites.clear();
        for (VodSite s : sites) {
            if (s.isCms()) cmsSites.add(s);
        }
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
            if (pick == null && !cmsSites.isEmpty()) pick = cmsSites.get(0);
            if (pick == null && !allSites.isEmpty()) pick = allSites.get(0);
            if (pick != null) selectSite(pick);
        } else {
            for (VodSite s : sites) {
                if (s.key.equals(site.key)) {
                    site = s;
                    break;
                }
            }
            tvSite.setText(site.name + "  [" + site.kindLabel() + "]");
        }
        if (cmsSites.isEmpty() && allSites.isEmpty()) {
            tvStatus.setText("没有解析到可用站点，可到设置里更换点播聚合接口");
        }
    }

    private void selectSite(VodSite s) {
        site = s;
        Prefs.setLastVodSite(this, s.key);
        tvSite.setText(s.name + "  [" + s.kindLabel() + "]");
        keyword = "";
        aggregated = false;
        tid = "";
        selectedCat = 0;
        etSearch.setText("");
        categories.clear();
        items.clear();
        adapter.showSite = false;
        adapter.notifyDataSetChanged();
        catBar.removeAllViews();
        hasMore = false;
        requestSeq++;
        catSeq++;

        if (s.isPy()) {
            tvStatus.setText("该站点使用 Python 爬虫，需要 TVBox 的 Python 运行时；当前版本暂不支持，请选择 CMS 站点");
            return;
        }
        if (s.isJs()) {
            tvStatus.setText("JS 实验站点：输入片名后点“搜索”。部分 drpy 脚本需要 TVBox 专用引擎");
            return;
        }
        loadCategories(s);
    }

    private void loadCategories(VodSite s) {
        final int seq = ++catSeq;
        tvStatus.setText("正在读取分类…");
        executor.execute(() -> {
            List<VodCategory> list = new ArrayList<>();
            String err = null;
            try {
                list = CmsApi.categories(s);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final List<VodCategory> result = list;
            final String error = err;
            runOnUiThread(() -> {
                if (seq != catSeq || site != s) return;
                categories.clear();
                categories.addAll(result);
                selectedCat = 0;
                buildCategoryChips(-1);
                if (error != null) {
                    tvStatus.setText("分类读取失败，仍可浏览最新内容（" + error + "）");
                }
                loadItems(false);
            });
        });
    }

    private void buildCategoryChips(int focusIndex) {
        catBar.removeAllViews();
        addChip("全部", 0, focusIndex == 0);
        for (int i = 0; i < categories.size(); i++) {
            addChip(categories.get(i).name, i + 1, focusIndex == i + 1);
        }
        if (focusIndex >= 0 && focusIndex < catBar.getChildCount()) {
            final View chip = catBar.getChildAt(focusIndex);
            chip.post(chip::requestFocus);
        }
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
            tid = index == 0 || index - 1 >= categories.size()
                    ? "" : categories.get(index - 1).id;
            keyword = "";
            etSearch.setText("");
            aggregated = false;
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
        aggregated = false;
        adapter.showSite = false;
        page = 1;
        hasMore = false;
        if (site.isPy()) {
            tvStatus.setText("该站点是 Python 爬虫，当前版本未内置 Python 运行时");
            return;
        }
        if (site.isJs()) {
            runJsSearch(site, word);
            return;
        }
        loadItems(false);
    }

    private void runJsSearch(VodSite s, String word) {
        final int seq = ++requestSeq;
        tvStatus.setText("JS 爬虫执行中…");
        items.clear();
        adapter.notifyDataSetChanged();
        executor.execute(() -> {
            JsSpider.Result r = JsSpider.search(s, word);
            runOnUiThread(() -> {
                if (seq != requestSeq) return;
                if (r.error != null) {
                    tvStatus.setText(r.error);
                    return;
                }
                items.clear();
                items.addAll(r.items);
                adapter.showSite = false;
                adapter.notifyDataSetChanged();
                tvStatus.setText("JS 站点 · " + r.items.size() + " 条结果");
            });
        });
    }

    private void doAggregatedSearch() {
        String word = etSearch.getText().toString().trim();
        if (word.isEmpty()) {
            Util.toast(this, "先输入要搜索的片名");
            return;
        }
        if (cmsSites.isEmpty()) {
            Util.toast(this, "没有可用的 CMS 站点，先到设置检查点播接口");
            return;
        }
        hideKeyboard();
        keyword = word;
        aggregated = true;
        final int seq = ++requestSeq;
        loading = true;
        hasMore = false;
        items.clear();
        adapter.showSite = true;
        adapter.notifyDataSetChanged();
        tvStatus.setText("正在聚合搜索 " + word + " …");

        List<VodSite> pool = pickSearchSites(18);
        final List<VodItem> results = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch latch = new CountDownLatch(pool.size());
        for (VodSite s : pool) {
            executor.execute(() -> {
                try {
                    List<VodItem> r = CmsApi.search(s, word, 1);
                    int n = 0;
                    synchronized (results) {
                        for (VodItem item : r) {
                            results.add(item);
                            if (++n >= 12) break;
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    latch.countDown();
                }
            });
        }
        executor.execute(() -> {
            try {
                latch.await(30, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
            runOnUiThread(() -> {
                if (seq != requestSeq) return;
                loading = false;
                items.clear();
                items.addAll(results);
                adapter.notifyDataSetChanged();
                tvStatus.setText("聚合搜索 · " + pool.size() + " 个站点 · "
                        + items.size() + " 条结果 · " + word);
                if (items.isEmpty()) tvStatus.setText("聚合搜索没有结果，换个片名试试");
                if (Util.isTv(VodActivity.this) && !items.isEmpty()) rvVideos.requestFocus();
            });
        });
    }

    private List<VodSite> pickSearchSites(int max) {
        LinkedHashMap<String, VodSite> onePerConfig = new LinkedHashMap<>();
        for (VodSite s : cmsSites) {
            if (!onePerConfig.containsKey(s.configName)) onePerConfig.put(s.configName, s);
        }
        List<VodSite> out = new ArrayList<>(onePerConfig.values());
        for (VodSite s : cmsSites) {
            if (out.size() >= max) break;
            if (!out.contains(s)) out.add(s);
        }
        if (out.size() > max) out = new ArrayList<>(out.subList(0, max));
        return out;
    }

    private void loadItems(boolean append) {
        if (site == null || !site.isCms()) return;
        if (loading && append) return;
        final VodSite curSite = site;
        final int seq = ++requestSeq;
        final int p = append ? page + 1 : 1;
        final String word = keyword;
        final String typeId = tid;
        final boolean searchMode = !word.isEmpty();
        loading = true;
        if (!append) {
            tvStatus.setText("加载中…");
        }
        executor.execute(() -> {
            List<VodItem> list = new ArrayList<>();
            String err = null;
            try {
                list = searchMode ? CmsApi.search(curSite, word, p)
                        : CmsApi.list(curSite, typeId, p);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final List<VodItem> result = list;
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
                if (error != null) {
                    tvStatus.setText("加载失败：" + error);
                    return;
                }
                if (items.isEmpty()) {
                    tvStatus.setText(searchMode ? "没有搜到「" + word + "」" : "该分类暂无内容");
                    return;
                }
                String catName = "全部";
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

    private void hideKeyboard() {
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(etSearch.getWindowToken(), 0);
        } catch (Exception ignored) {
        }
    }

    private List<VodSite> sitePool() {
        if (showAllSites) return new ArrayList<>(allSites);
        return new ArrayList<>(cmsSites);
    }

    private void showSiteDialog() {
        if (allSites.isEmpty()) {
            Util.toast(this, "站点还在扫描，请稍候…");
            return;
        }
        View content = LayoutInflater.from(this).inflate(R.layout.dialog_list, null);
        EditText filter = content.findViewById(R.id.etFilter);
        TextView count = content.findViewById(R.id.tvCount);
        TextView type = content.findViewById(R.id.tvType);
        RecyclerView rv = content.findViewById(R.id.rvList);
        rv.setLayoutManager(new LinearLayoutManager(this));

        final List<VodSite> shown = new ArrayList<>();
        final SiteAdapter siteAdapter = new SiteAdapter(shown);
        rv.setAdapter(siteAdapter);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("选择点播站点")
                .setView(content)
                .setNegativeButton("关闭", null)
                .create();

        final Runnable rebuild = new Runnable() {
            @Override
            public void run() {
                String f = filter.getText().toString().trim().toLowerCase();
                shown.clear();
                for (VodSite s : sitePool()) {
                    String text = (s.name + " " + s.configName + " " + s.kindLabel()).toLowerCase();
                    if (f.isEmpty() || text.contains(f)) shown.add(s);
                }
                count.setText("共 " + shown.size() + " 个站点"
                        + (showAllSites ? "（含 JS/PY 实验接口）" : "（仅 CMS 接口）"));
                type.setText(showAllSites ? "显示全部接口（含JS/PY）" : "仅显示 CMS 接口");
                siteAdapter.notifyDataSetChanged();
            }
        };

        type.setOnClickListener(v -> {
            showAllSites = !showAllSites;
            rebuild.run();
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
                    .load(item.pic)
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
    protected void onDestroy() {
        super.onDestroy();
        requestSeq++;
        executor.shutdownNow();
    }
}
