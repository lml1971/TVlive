package com.maoge.tv;

import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 频道台标：优先用源里带的 logo，取不到就按频道名到 myTVlogo 仓库找同名图片。
 * 命名规则是“频道名.png”，同一频道常见 CCTV1 / -CCTV1 / CCTV-1综合 几种写法，
 * 因此按候选名依次尝试，第一个加载成功的即止。
 */
final class TvLogo {

    /** myTVlogo 台标库；github.com/raw 会二次跳转且在部分网络下 404，直接用 raw 域名。 */
    private static final String BASE =
            "https://raw.githubusercontent.com/mytv-android/myTVlogo/master/img/";
    private static final int MAX_CANDIDATES = 4;
    private static final long FAIL_TTL_MS = 10 * 60 * 1000L;
    /** 全部候选都失败的频道，10 分钟内不再重复请求，避免频道墙反复打网络。 */
    private static final java.util.Map<String, Long> FAILED = new java.util.HashMap<>();

    private TvLogo() {
    }

    static void load(ImageView iv, String channelName, String explicitLogo) {
        if (iv == null) return;
        Long failAt = FAILED.get(channelName);
        if (failAt != null && System.currentTimeMillis() - failAt < FAIL_TTL_MS) {
            iv.setImageDrawable(null);
            return;
        }
        List<Object> urls = new ArrayList<>();
        if (explicitLogo != null && !explicitLogo.trim().isEmpty()) {
            urls.add(Util.imageUrl(explicitLogo.trim()));
        }
        for (String name : candidates(channelName)) {
            urls.add(BASE + enc(name) + ".png");
        }
        attempt(iv, urls, 0, channelName);
    }

    /** 依次尝试候选地址，全部失败时清空图片，露出圆形占位底。 */
    private static void attempt(final ImageView iv, final List<Object> urls,
                                final int index, final String channelName) {
        if (iv == null) return;
        if (index >= urls.size()) {
            iv.setImageDrawable(null);
            if (channelName != null) FAILED.put(channelName, System.currentTimeMillis());
            return;
        }
        Glide.with(iv.getContext())
                .load(urls.get(index))
                .placeholder(R.drawable.bg_logo_round)
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .fitCenter()
                .listener(new RequestListener<Drawable>() {
                    @Override
                    public boolean onLoadFailed(com.bumptech.glide.load.engine.GlideException e,
                                                Object model, Target<Drawable> target,
                                                boolean isFirstResource) {
                        attempt(iv, urls, index + 1, channelName);
                        return true;
                    }

                    @Override
                    public boolean onResourceReady(Drawable resource, Object model,
                                                   Target<Drawable> target,
                                                   com.bumptech.glide.load.DataSource dataSource,
                                                   boolean isFirstResource) {
                        return false;
                    }
                })
                .into(iv);
    }

    /** 频道名 → 可能的台标文件名（不含 .png），按优先级去重。 */
    static List<String> candidates(String channelName) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (channelName == null) return new ArrayList<>();
        String raw = channelName.trim();
        if (raw.isEmpty()) return new ArrayList<>();
        out.add(raw);
        String clean = raw.replaceAll("\\s+", "");
        out.add(clean);
        String plain = clean.replaceAll("(?i)(超高清|高清|超清|标清|蓝光|高码率|高码|原画|4K|8K|HD|HEVC)", "");
        out.add(plain);
        // CCTV 台：CCTV-1 综合 / CCTV1高清 / CCTV5+ 之类统一成 CCTV1、-CCTV1
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)cctv[-_ ]?(\\d{1,2})(\\+?)").matcher(plain);
        if (m.find()) {
            String std = "CCTV" + m.group(1) + m.group(2);
            out.add(std);
            out.add("-" + std);
            out.add(std + "综合");
        }
        // 去掉末尾的节目修饰词再试一次，例如“湖南卫视高清” → “湖南卫视”
        String trimmed = plain.replaceAll("(综合|国际|电影|新闻|体育|纪录|少儿|音乐|戏曲|财经|中文|频道)$", "");
        if (!trimmed.isEmpty() && !trimmed.equals(plain)) out.add(trimmed);
        List<String> list = new ArrayList<>(out);
        return list.size() > MAX_CANDIDATES ? list.subList(0, MAX_CANDIDATES) : list;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s;
        }
    }
}
