package com.maoge.tv;

import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class VodDetailActivity extends BaseActivity {

    private final List<VodDetail.Episode> episodes = new ArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private VodSite site;
    private VodItem item;
    private VodDetail detail;
    private int sourceIndex = 0;
    private boolean doubanLoading = false;
    private boolean pendingPlay = false;
    private int pendingEpisode = 0;
    private boolean suggestSearch = false;
    private String lastError = "";
    private TextView btnPlay;

    private ImageView imgPoster;
    private TextView tvTitle;
    private TextView tvMeta;
    private TextView tvDesc;
    private TextView tvStatus;
    private TextView tvSourceLabel;
    private TextView tvEpisodeLabel;
    private LinearLayout sourceBar;
    private RecyclerView rvEpisodes;
    private EpisodeAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_vod_detail);

        site = VodSession.site;
        item = VodSession.item;
        if (site == null || item == null) {
            // 页面被系统回收 / 进程重启：先从上次会话快照恢复
            VodSession.restore(this);
            site = VodSession.site;
            item = VodSession.item;
        }
        if (site == null || item == null) {
            Util.toast(this, "详情已失效，请返回重选");
            finish();
            return;
        }
        imgPoster = findViewById(R.id.imgPoster);
        tvTitle = findViewById(R.id.tvTitle);
        tvMeta = findViewById(R.id.tvMeta);
        tvDesc = findViewById(R.id.tvDesc);
        tvStatus = findViewById(R.id.tvStatus);
        tvStatus.setOnClickListener(v -> showDiag());
        tvSourceLabel = findViewById(R.id.tvSourceLabel);
        tvEpisodeLabel = findViewById(R.id.tvEpisodeLabel);
        sourceBar = findViewById(R.id.sourceBar);
        rvEpisodes = findViewById(R.id.rvEpisodes);

        adapter = new EpisodeAdapter();
        rvEpisodes.setLayoutManager(new GridLayoutManager(this,
                getResources().getInteger(R.integer.episode_columns)));
        rvEpisodes.setAdapter(adapter);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        btnPlay = findViewById(R.id.btnPlay);
        btnPlay.setOnClickListener(v -> requestPlay(0));
        fitShortScreen();
        tvTitle.setText(item.name);
        tvMeta.setText(metaOf(item.remarks, item.year, item.area, site.name, null));
        tvDesc.setText("正在加载详情…");
        Glide.with(this).load(Util.imageUrl(item.pic))
                .placeholder(R.drawable.bg_poster)
                .error(R.drawable.bg_poster)
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .into(imgPoster);

        // 同一影片已加载过详情：先直接显示缓存内容，再后台刷新，避免重新请求失败后详情页空白
        detail = VodSession.detail;
        if (detail != null && sameItem(detail)) {
            bindDetail();
        } else {
            detail = null;
        }
        loadDetail();
    }

    /** 缓存的详情是否属于当前影片（同一站点、同一详情 ID / 片名）。 */
    private boolean sameItem(VodDetail d) {
        if (d == null || item == null) return false;
        VodSite ds = d.site != null ? d.site : site;
        if (ds != null && site != null && ds.key != null && site.key != null
                && !ds.key.equals(site.key)) return false;
        String want = item.id == null ? "" : item.id.trim();
        String got = d.id == null ? "" : d.id.trim();
        if (!want.isEmpty() && !got.isEmpty()) return want.equals(got);
        return item.name != null && item.name.equals(d.name);
    }

    /**
     * 手机横屏可用高度只有 500dp 左右，300dp 海报区会把下方的线路和选集挤出屏幕。
     * 这里按屏幕高度压缩海报区，并让整页像海报墙一样可以上下滑动。
     */
    private void fitShortScreen() {
        Configuration cfg = getResources().getConfiguration();
        int shortSide = Math.min(cfg.screenWidthDp, cfg.screenHeightDp);
        if (shortSide <= 0 || shortSide >= 540) return;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int padH = Util.dp(this, 14);
        int padTop = Util.dp(this, 10);
        int padBottom = Util.dp(this, 8);
        findViewById(R.id.detailRoot).setPadding(padH, padTop, padH, padBottom);

        int screenDp = Math.round(dm.heightPixels / dm.density);
        int boxDp = Math.max(130, Math.min(screenDp - 200, 210));

        View box = findViewById(R.id.detailBox);
        ViewGroup.LayoutParams boxLp = box.getLayoutParams();
        boxLp.height = Util.dp(this, boxDp);
        box.setLayoutParams(boxLp);

        int posterDp = boxDp - 12;
        ViewGroup.LayoutParams posterLp = imgPoster.getLayoutParams();
        posterLp.width = Util.dp(this, posterDp * 5f / 7f);
        posterLp.height = Util.dp(this, posterDp);
        imgPoster.setLayoutParams(posterLp);

        tvTitle.setTextSize(20);
        tvDesc.setMaxLines(boxDp < 165 ? 1 : 2);
        View back = findViewById(R.id.btnBack);
        for (View btn : new View[]{btnPlay, back}) {
            ViewGroup.LayoutParams lp = btn.getLayoutParams();
            lp.height = Util.dp(this, 40);
            btn.setLayoutParams(lp);
        }

        // 选集不再自己滚动，改为按内容高度展开，交给外层 ScrollView 一起上下滑
        ViewGroup.LayoutParams rvLp = rvEpisodes.getLayoutParams();
        if (rvLp instanceof LinearLayout.LayoutParams) {
            ((LinearLayout.LayoutParams) rvLp).weight = 0f;
        }
        rvLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        rvEpisodes.setLayoutParams(rvLp);

        View root = findViewById(R.id.detailRoot);
        if (root.getParent() instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) root.getParent();
            parent.removeView(root);
            NestedScrollView scroll = new NestedScrollView(this);
            scroll.setFillViewport(true);
            scroll.addView(root, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            parent.addView(scroll, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    private void showDiag() {
        if (site == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append("源：").append(site.name).append("  [").append(site.kindLabel()).append("]\n")
                .append("API：").append(Obf.mask(site.api)).append('\n');
        if (site.ext != null && !site.ext.isEmpty()) sb.append("EXT：").append(Obf.mask(site.ext)).append('\n');
        if (site.spiderJar != null && !site.spiderJar.isEmpty()) {
            sb.append("Spider：").append(Obf.mask(site.spiderJar)).append('\n');
        }
        if (site.jar != null && !site.jar.isEmpty()) sb.append("Jar：").append(Obf.mask(site.jar)).append('\n');
        if (item != null) {
            sb.append("影片：").append(item.name).append('\n')
                    .append("详情 ID：").append(item.id).append('\n');
        }
        sb.append("\n最近错误（完整）：\n")
                .append(lastError.isEmpty() ? "无" : lastError);
        if (site.isCsp() || site.isJar()) {
            String call = JarSpider.lastCall();
            if (!call.isEmpty()) sb.append("\n\n最近接口调用：").append(call);
            String raw = JarSpider.lastResult();
            if (raw != null && !raw.isEmpty()) {
                sb.append("\n\n最近接口返回（含详情解析结果）：\n").append(raw);
            }
        }
        sb.append("\n\n复制本页内容发给开发者。");
        final String text = sb.toString();
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTextIsSelectable(true);
        tv.setPadding(Util.dp(this, 16), Util.dp(this, 12), Util.dp(this, 16), Util.dp(this, 12));
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(tv);
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("详情诊断")
                .setView(sv)
                .setPositiveButton("复制", (d, w) -> {
                    try {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                getSystemService(CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("detail_diag", text));
                        Util.toast(this, "已复制");
                    } catch (Exception ignored) {
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void loadDetail() {
        if (item.id != null && item.id.startsWith("douban:")) {
            loadDoubanDetail();
            return;
        }
        executor.execute(() -> {
            VodDetail d = null;
            String err = null;
            try {
                String id = item.id;
                if (site.isCms() && (id == null || id.isEmpty())) {
                    List<VodItem> found = CmsApi.search(site, item.name, 1);
                    if (!found.isEmpty()) id = found.get(0).id;
                }
                d = SpiderHub.detail(site, id);
            } catch (Throwable e) {
                // JAR 爬虫异常可能是 Error（缺类、栈溢出），不能让它击穿线程
                err = e.toString();
            }
            final VodDetail result = d;
            final String error = err;
            runOnUiThread(() -> {
                if (result == null || (result.sources.isEmpty() && result.name.isEmpty())) {
                    lastError = error == null ? "详情接口没有返回可解析内容" : error;
                    // 已有缓存详情时不把整页替换成失败提示，先保证选集可用
                    if (detail != null && !detail.sources.isEmpty()) {
                        tvStatus.setText("详情刷新失败，沿用已缓存内容（点我诊断）");
                        return;
                    }
                    tvStatus.setText("详情加载失败：" + lastError + "（点我查看诊断）");
                    tvDesc.setText("没有取到播放地址，可返回换一个站点试试。");
                    return;
                }
                detail = result;
                lastError = result.sources.isEmpty() ? "该接口没有返回播放地址" : "";
                bindDetail();
            });
        });
    }

    private void loadDoubanDetail() {
        if (doubanLoading) return;
        doubanLoading = true;
        final String title = item.name;
        final String poster = item.pic;
        final String remarks = item.remarks;
        tvStatus.setText("正在按片名匹配播放源…");
        if (detail == null) tvDesc.setText("正在从各站点匹配《" + title + "》，找到后即可播放。");
        executor.execute(() -> AutoSource.searchIncludingCurrent(getApplicationContext(), title, null,
                0, 1, site, java.util.Collections.<String>emptySet(), new AutoSource.Callback() {
                    @Override
                    public boolean isCancelled() {
                        return isFinishing() || isDestroyed();
                    }

                    @Override
                    public void onProgress(String message) {
                        runOnUiThread(() -> {
                            if (!isFinishing()) tvStatus.setText(message);
                        });
                    }

                    @Override
                    public void onFound(VodSite foundSite, VodItem foundItem, VodDetail foundDetail,
                                        int foundSource, int foundEpisode) {
                        runOnUiThread(() -> {
                            doubanLoading = false;
                            if (isFinishing()) return;
                            site = foundSite;
                            item = foundItem;
                            if (!poster.isEmpty()) item.pic = poster;
                            if (!remarks.isEmpty()) item.remarks = remarks;
                            item.area = "豆瓣";
                            detail = foundDetail;
                            VodSession.site = site;
                            VodSession.item = item;
                            suggestSearch = false;
                            if (btnPlay != null) btnPlay.setText("播放");
                            bindDetail();
                            if (pendingPlay) {
                                pendingPlay = false;
                                playEpisode(pendingEpisode);
                            }
                        });
                    }

                    @Override
                    public void onExhausted() {
                        runOnUiThread(() -> {
                            doubanLoading = false;
                            pendingPlay = false;
                            suggestSearch = true;
                            if (isFinishing()) return;
                            if (btnPlay != null) btnPlay.setText("按片名搜索");
                            tvStatus.setText("自动匹配未找到，可手动搜索");
                            tvDesc.setText("已保留豆瓣海报与片名，点击「按片名搜索」到点播页搜索该片。");
                        });
                    }
                }));
    }

    /** 详情还没就绪时点击播放：豆瓣片先匹配源，匹配成功后自动开始播放。 */
    private void requestPlay(int index) {
        if (suggestSearch) {
            openSearch();
            return;
        }
        if (detail != null) {
            playEpisode(index);
            return;
        }
        if (item.id != null && item.id.startsWith("douban:")) {
            pendingPlay = true;
            pendingEpisode = index;
            tvStatus.setText("正在匹配播放源，找到后自动播放…");
            loadDoubanDetail();
            return;
        }
        if (!lastError.isEmpty()) {
            Util.toast(this, "详情加载失败，点状态文字查看原因");
            return;
        }
        Util.toast(this, "详情还在加载中");
    }

    private void openSearch() {
        Intent intent = new Intent(this, VodActivity.class);
        intent.putExtra("keyword", item.name == null ? "" : item.name);
        startActivity(intent);
    }

    private void bindDetail() {
        VodSession.detail = detail;
        VodSession.site = detail.site != null ? detail.site : site;
        VodSession.save(this);
        String name = detail.name.isEmpty() ? item.name : detail.name;
        tvTitle.setText(name);
        String pic = detail.pic.isEmpty() ? item.pic : detail.pic;
        if (!pic.isEmpty()) {
            Glide.with(this).load(Util.imageUrl(pic))
                    .placeholder(R.drawable.bg_poster)
                    .error(R.drawable.bg_poster)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(imgPoster);
        }
        tvMeta.setText(metaOf(
                detail.remarks.isEmpty() ? item.remarks : detail.remarks,
                detail.year, detail.area, detail.site == null ? site.name : detail.site.name,
                detail.actor));
        String desc = detail.desc == null ? "" : detail.desc.trim();
        tvDesc.setText(desc.isEmpty() ? "暂无简介" : desc);
        sourceIndex = 0;
        // 恢复该站点上次选中的播放源（线路）
        VodSite srcSite = detail.site != null ? detail.site : site;
        String lastSrc = srcSite == null ? "" : Prefs.lastVodSource(this, srcSite.key);
        if (!lastSrc.isEmpty()) {
            for (int i = 0; i < detail.sources.size(); i++) {
                if (lastSrc.equals(detail.sources.get(i).name)) {
                    sourceIndex = i;
                    break;
                }
            }
        }
        buildSourceChips();
        buildEpisodes();
        tvStatus.setText(detail.sources.isEmpty()
                ? "该接口没有返回播放地址 · 点我诊断"
                : "线路 " + (sourceIndex + 1) + "/" + detail.sources.size());
    }

    private String metaOf(String remarks, String year, String area, String siteName, String actor) {
        StringBuilder sb = new StringBuilder();
        append(sb, remarks);
        append(sb, year);
        append(sb, area);
        if (actor != null && !actor.isEmpty()) append(sb, "主演 " + actor);
        append(sb, siteName);
        return sb.toString();
    }

    private void append(StringBuilder sb, String s) {
        if (s == null) return;
        String v = s.trim();
        if (v.isEmpty()) return;
        if (sb.length() > 0) sb.append("  ·  ");
        sb.append(v);
    }

    private void buildSourceChips() {
        sourceBar.removeAllViews();
        if (detail == null) return;
        tvSourceLabel.setVisibility(detail.sources.size() > 1 ? View.VISIBLE : View.GONE);
        for (int i = 0; i < detail.sources.size(); i++) {
            final int index = i;
            VodDetail.VodSource src = detail.sources.get(i);
            TextView chip = new TextView(this);
            chip.setText(src.name + " (" + src.episodes.size() + ")");
            chip.setTextSize(13);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setPadding(Util.dp(this, 15), Util.dp(this, 8),
                    Util.dp(this, 15), Util.dp(this, 8));
            if (i == sourceIndex) {
                chip.setBackgroundResource(R.drawable.bg_chip_selected);
                chip.setTextColor(0xFF1A0D04);
            } else {
                chip.setBackgroundResource(R.drawable.bg_chip);
                chip.setTextColor(ContextCompat.getColorStateList(this, R.color.chip_text));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Util.dp(this, 8);
            sourceBar.addView(chip, lp);
            chip.setOnClickListener(v -> {
                sourceIndex = index;
                VodSite picked = detail.site != null ? detail.site : site;
                Prefs.setLastVodSource(this, picked == null ? "" : picked.key,
                        detail.sources.get(index).name);
                buildSourceChips();
                buildEpisodes();
                tvStatus.setText("线路 " + (sourceIndex + 1) + "/" + detail.sources.size());
            });
            if (i == sourceIndex) {
                final View c = chip;
                chip.post(c::requestFocus);
            }
        }
    }

    private void buildEpisodes() {
        episodes.clear();
        if (detail != null && detail.source(sourceIndex) != null) {
            episodes.addAll(detail.source(sourceIndex).episodes);
            tvEpisodeLabel.setText("选集 · 共 " + episodes.size() + " 集");
        } else {
            tvEpisodeLabel.setText("选集");
        }
        adapter.notifyDataSetChanged();
        rvEpisodes.scrollToPosition(0);
    }

    private void playEpisode(int index) {
        if (detail == null) {
            requestPlay(index);
            return;
        }
        VodDetail.VodSource src = detail.source(sourceIndex);
        if (src == null || src.episodes.isEmpty()) {
            Util.toast(this, "该线路没有播放地址");
            return;
        }
        if (index < 0) index = 0;
        if (index >= src.episodes.size()) index = src.episodes.size() - 1;
        VodSession.detail = detail;
        VodSession.site = detail.site == null ? site : detail.site;
        VodSession.sourceIndex = sourceIndex;
        VodSession.episodeIndex = index;
        VodSession.save(this);
        startActivity(new Intent(this, PlayerActivity.class));
    }

    private class EpisodeAdapter extends RecyclerView.Adapter<EpisodeAdapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            final TextView text;

            VH(View v) {
                super(v);
                text = v.findViewById(R.id.tvEpisode);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_episode, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            VodDetail.Episode ep = episodes.get(position);
            holder.text.setText(ep.name);
            holder.text.setOnClickListener(v -> {
                int pos = holder.getAdapterPosition();
                if (pos >= 0) playEpisode(pos);
            });
        }

        @Override
        public int getItemCount() {
            return episodes.size();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
