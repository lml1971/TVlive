package com.maoge.tv;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class HistoryActivity extends AppCompatActivity {

    private final List<VodHistory.Entry> entries = new ArrayList<>();
    private final SimpleDateFormat timeFmt =
            new SimpleDateFormat("MM-dd HH:mm", Locale.US);
    private TextView tvEmpty;
    private Adapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_history);

        tvEmpty = findViewById(R.id.tvEmpty);
        RecyclerView rv = findViewById(R.id.rvHistory);
        rv.setLayoutManager(new LinearLayoutManager(this));
        adapter = new Adapter();
        rv.setAdapter(adapter);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnClear).setOnClickListener(v -> confirmClear());

        load();
    }

    private void load() {
        entries.clear();
        entries.addAll(VodHistory.all(this));
        adapter.notifyDataSetChanged();
        tvEmpty.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void confirmClear() {
        if (entries.isEmpty()) {
            Util.toast(this, "暂无播放记录");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("清空播放历史")
                .setMessage("确定要清空全部 " + entries.size() + " 条记录吗？")
                .setPositiveButton("清空", (d, w) -> {
                    VodHistory.clear(this);
                    load();
                    Util.toast(this, "已清空播放历史");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void play(VodHistory.Entry e) {
        VodDetail detail = VodHistory.detailOf(e);
        if (detail == null || detail.sources.isEmpty()) {
            Util.toast(this, "该记录已失效，请重新搜索播放");
            return;
        }
        VodSession.detail = detail;
        VodSession.site = detail.site;
        VodSession.item = null;
        int source = Math.max(0, Math.min(e.sourceIndex, detail.sources.size() - 1));
        VodSession.sourceIndex = source;
        VodSession.episodeIndex = Math.max(0, e.episodeIndex);
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra("position", e.position);
        startActivity(intent);
    }

    private String subOf(VodHistory.Entry e) {
        StringBuilder sb = new StringBuilder();
        if (e.episode != null && !e.episode.isEmpty()) sb.append(e.episode);
        if (e.siteName != null && !e.siteName.isEmpty()) {
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(e.siteName);
        }
        if (e.position > 0) {
            if (sb.length() > 0) sb.append("  ·  ");
            long sec = e.position / 1000;
            sb.append(String.format(Locale.US, "看到 %02d:%02d", sec / 60, sec % 60));
        }
        if (e.updatedAt > 0) {
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(timeFmt.format(new Date(e.updatedAt)));
        }
        return sb.toString();
    }

    private class Adapter extends RecyclerView.Adapter<Adapter.VH> {

        class VH extends RecyclerView.ViewHolder {
            final View play;
            final TextView name;
            final TextView sub;
            final TextView delete;

            VH(View v) {
                super(v);
                play = v.findViewById(R.id.rowPlay);
                name = v.findViewById(R.id.tvName);
                sub = v.findViewById(R.id.tvSub);
                delete = v.findViewById(R.id.tvDelete);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_history, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            VodHistory.Entry e = entries.get(position);
            holder.name.setText(e.title);
            holder.sub.setText(subOf(e));
            holder.play.setOnClickListener(v -> {
                int pos = holder.getAdapterPosition();
                if (pos >= 0) play(entries.get(pos));
            });
            holder.delete.setOnClickListener(v -> {
                int pos = holder.getAdapterPosition();
                if (pos >= 0) confirmDelete(entries.get(pos));
            });
        }

        @Override
        public int getItemCount() {
            return entries.size();
        }
    }

    private void confirmDelete(final VodHistory.Entry e) {
        new AlertDialog.Builder(this)
                .setTitle("删除这条记录")
                .setMessage(e.title + "\n仅从播放历史中移除，不影响片源")
                .setPositiveButton("删除", (d, w) -> {
                    VodHistory.delete(this, e.key);
                    load();
                    Util.toast(this, "已删除该记录");
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
