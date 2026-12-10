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
    private final List<VodCategory> categories = new ArrayList<>();
    private final List<VodItem> items = new ArrayList<>();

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
                if (loading || !hasMore) return;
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
        if (allSites.isEmpty()) {
            tvStatus.setText("没有解析到可用站点，可到设置里更换点播聚合接口");
        }
    }

    private void selectSite(VodSite s) {
        site = s;
        Prefs.setLastVodSite(this, s.key);
        tvSite.setText(s.name + "  [" + s.kindLabel() + "]");
        keyword = "";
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

        if (s.isJs()) {
            tvStatus.setText("JS 站点：输入片名后点“搜索”");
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
                list = SpiderHub.categories(s);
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
            String err = null;
            List<VodItem> found = new ArrayList<>();
            try {
                found = SpiderHub.search(s, word, 1);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final List<VodItem> r = found;
            final String error = err;
            runOnUiThread(() -> {
                if (seq != requestSeq) return;
                if (error != null) {
                    tvStatus.setText(error);
                    return;
                }
                items.clear();
                items.addAll(r);
                adapter.showSite = false;
                adapter.notifyDataSetChanged();
                tvStatus.setText("JS 站点 · " + r.size() + " 条结果");
            });
        });
    }

    private void loadItems(boolean append) {
        if (site == null || site.isJs()) return;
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
                list = searchMode ? SpiderHub.search(curSite, word, p)
                        : SpiderHub.list(curSite, typeId, p);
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

    /** 先选线路（配置），再选源（站点）。 */
    private void showSiteDialog() {
        if (allSites.isEmpty()) {
            Util.toast(this, "站点还在扫描，请稍候…");
            return;
        }
        LinkedHashMap<String, List<VodSite>> byConfig = new LinkedHashMap<>();
        for (VodSite s : allSites) {
            List<VodSite> group = byConfig.get(s.configName);
            if (group == null) {
                group = new ArrayList<>();
                byConfig.put(s.configName, group);
            }
            group.add(s);
        }
        final List<String> names = new ArrayList<>(byConfig.keySet());
        final String[] labels = new String[names.size()];
        for (int i = 0; i < names.size(); i++) {
            labels[i] = names.get(i) + "  (" + byConfig.get(names.get(i)).size() + " 个源)";
        }
        new AlertDialog.Builder(this)
                .setTitle("选择线路（配置）")
                .setItems(labels, (d, which) ->
                        showSitePicker(names.get(which), byConfig.get(names.get(which))))
                .setNegativeButton("关闭", null)
                .show();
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
                count.setText("共 " + shown.size() + " 个源");
                type.setText("◀ 切换线路");
                siteAdapter.notifyDataSetChanged();
            }
        };

        type.setOnClickListener(v -> {
            dialog.dismiss();
            showSiteDialog();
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
