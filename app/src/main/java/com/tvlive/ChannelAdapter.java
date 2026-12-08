package com.tvlive;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

/** 频道列表适配器：单选高亮，点击回调。 */
public class ChannelAdapter extends RecyclerView.Adapter<ChannelAdapter.Holder> {

    public interface OnPick {
        void onPick(int position);
    }

    private final List<Channel> data;
    private final OnPick onPick;
    private int selected = 0;

    public ChannelAdapter(List<Channel> data, OnPick onPick) {
        this.data = data;
        this.onPick = onPick;
    }

    public void setSelected(int position) {
        selected = position;
    }

    @Override
    public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_channel, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(Holder h, int position) {
        Channel c = data.get(position);
        h.name.setText(c.name);
        h.itemView.setSelected(position == selected);
        h.itemView.setOnClickListener(v -> {
            int p = h.getBindingAdapterPosition();
            if (p != RecyclerView.NO_POSITION && onPick != null) {
                onPick.onPick(p);
            }
        });
    }

    @Override
    public int getItemCount() {
        return data.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView name;

        Holder(View v) {
            super(v);
            name = (TextView) v.findViewById(R.id.tv_name);
        }
    }
}
