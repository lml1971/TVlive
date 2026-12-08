package com.maoge.tv;

import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class VodDetailActivity extends AppCompatActivity {

    private final List<VodDetail.Episode> episodes = new ArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private VodSite site;
    private VodItem item;
    private VodDetail detail;
    private int sourceIndex = 0;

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
            Util.toast(this, "详情已失效，请返回重选");
            finish();
            return;
        }

        imgPoster = findViewById(R.id.imgPoster);
        tvTitle = findViewById(R.id.tvTitle);
        tvMeta = findViewById(R.id.tvMeta);
        tvDesc = findViewById(R.id.tvDesc);
        tvStatus = findViewById(R.id.tvStatus);
        tvSourceLabel = findViewById(R.id.tvSourceLabel);
        tvEpisodeLabel = findViewById(R.id.tvEpisodeLabel);
        sourceBar = findViewById(R.id.sourceBar);
        rvEpisodes = findViewById(R.id.rvEpisodes);

        adapter = new EpisodeAdapter();
        rvEpisodes.setLayoutManager(new GridLayoutManager(this,
                getResources().getInteger(R.integer.episode_columns)));
        rvEpisodes.setAdapter(adapter);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnPlay).setOnClickListener(v -> playEpisode(0));
        tvTitle.setText(item.name);
        tvMeta.setText(metaOf(item.remarks, item.year, item.area, site.name, null));
        tvDesc.setText("正在加载详情…");
        Glide.with(this).load(item.pic)
                .placeholder(R.drawable.bg_poster)
                .error(R.drawable.bg_poster)
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .into(imgPoster);

        loadDetail();
    }

    private void loadDetail() {
        if (!site.isCms() && !site.isJs()) {
            tvStatus.setText("该接口暂不支持详情");
            tvDesc.setText("该站点是 Python 爬虫接口，需要 TVBox 的 Python 运行时，当前版本无法使用。");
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
                d = site.isCms() ? CmsApi.detail(site, id) : JsSpider.detail(site, item.id);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final VodDetail result = d;
            final String error = err;
            runOnUiThread(() -> {
                if (result == null || (result.sources.isEmpty() && result.name.isEmpty())) {
                    tvStatus.setText("详情加载失败" + (error == null ? "" : "：" + error));
                    tvDesc.setText("没有取到播放地址，可返回换一个站点试试。");
                    return;
                }
                detail = result;
                bindDetail();
            });
        });
    }

    private void bindDetail() {
        VodSession.detail = detail;
        String name = detail.name.isEmpty() ? item.name : detail.name;
        tvTitle.setText(name);
        String pic = detail.pic.isEmpty() ? item.pic : detail.pic;
        if (!pic.isEmpty()) {
            Glide.with(this).load(pic)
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
        buildSourceChips();
        buildEpisodes();
        tvStatus.setText(detail.sources.isEmpty()
                ? "该接口没有返回播放地址"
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
            Util.toast(this, "详情还在加载中");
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
