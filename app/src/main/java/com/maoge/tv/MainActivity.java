package com.maoge.tv;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;

public class MainActivity extends BaseActivity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean bannerReady = false;
    private final Runnable bannerReplay = this::startBanner;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        HomeBackground.apply(this, findViewById(R.id.homeRoot));
        fitLaunchContent();
        // 回到首页时释放上次点播会话，避免静态持有整份详情
        VodSession.clear(this);
        // 启动即清掉旧版直播列表缓存，避免用过期频道地址起播
        LiveCache.clearLegacy(this);

        TextView version = findViewById(R.id.tvVersion);
        String vn = "";
        try {
            vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        version.setText("v" + (vn == null ? "" : vn));

        // 开机条幅读取 banner.txt；直播/点播跑马灯读取 notice.txt，两份内容互不影响。
        Notice.loadBanner(this, ok -> runOnUiThread(() -> {
            if (!ok || isDestroyed() || Notice.bannerText().isEmpty()) return;
            TextView bannerText = findViewById(R.id.bannerText);
            bannerText.setText(Notice.bannerText());
            bannerReady = true;
            startBanner();
        }));

        View live = findViewById(R.id.cardLive);
        View vod = findViewById(R.id.cardVod);
        View settings = findViewById(R.id.btnSettings);

        live.setOnClickListener(v -> startActivity(new Intent(this, LiveActivity.class)));
        vod.setOnClickListener(v -> startActivity(new Intent(this, VodActivity.class)));
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));

        addFocusScale(live);
        addFocusScale(vod);
        addFocusScale(settings);
        live.requestFocus();

        // 不再自动弹更新：升级后首次启动把开关复位为关闭，只有用户自己在设置里打开才会在启动时检查。
        Prefs.resetAutoUpdateOnce(this);
        AppUpdate.check(this, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        HomeBackground.apply(this, findViewById(R.id.homeRoot));
        if (bannerReady) startBanner();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopBanner();
    }

    /** 大屏保持原始比例，小屏整体等比缩小，避免横屏手机启动页拥挤或裁切。 */
    private void fitLaunchContent() {
        final View root = findViewById(R.id.homeRoot);
        final View content = findViewById(R.id.mainContent);
        final View footer = findViewById(R.id.homeFooter);
        root.post(() -> {
            if (root.getHeight() < Util.dp(this, 480)) footer.setVisibility(View.GONE);
            int reserved = footer.getVisibility() == View.VISIBLE
                    ? footer.getHeight() + Util.dp(this, 24) : Util.dp(this, 16);
            int available = Math.max(1, root.getHeight() - reserved);
            float scale = content.getHeight() > available
                    ? available / (float) content.getHeight() : 1f;
            content.setPivotX(content.getWidth() / 2f);
            content.setPivotY(content.getHeight() / 2f);
            content.setScaleX(scale);
            content.setScaleY(scale);
            content.setTranslationY(-reserved / 2f);
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        stopBanner();
    }

    private void stopBanner() {
        handler.removeCallbacks(bannerReplay);
        View banner = findViewById(R.id.banner);
        TextView text = findViewById(R.id.bannerText);
        if (text != null) text.animate().cancel();
        if (banner != null) banner.animate().cancel();
    }

    /** 条幅文字从右往左循环飘过（约 110dp/s），每轮结束停留 2.5 秒再播。 */
    private void startBanner() {
        if (isDestroyed() || isFinishing()) return;
        final View banner = findViewById(R.id.banner);
        final TextView text = findViewById(R.id.bannerText);
        if (banner == null || text == null) return;
        // wrap_content 受父布局屏宽约束，先按完整正文计算宽度，长文才能从头滚到尾。
        int fullWidth = (int) Math.ceil(Layout.getDesiredWidth(text.getText(), text.getPaint()))
                + text.getCompoundPaddingLeft() + text.getCompoundPaddingRight();
        android.view.ViewGroup.LayoutParams lp = text.getLayoutParams();
        lp.width = Math.max(1, fullWidth);
        text.setLayoutParams(lp);
        handler.removeCallbacks(bannerReplay);
        banner.setVisibility(View.VISIBLE);
        banner.post(() -> {
            int parentWidth = banner.getWidth();
            int textWidth = Math.max(text.getWidth(), fullWidth);
            if (parentWidth <= 0 || textWidth <= 0) {
                banner.setVisibility(View.GONE);
                return;
            }
            float density = getResources().getDisplayMetrics().density;
            long duration = (long) ((parentWidth + textWidth) / density / 110f * 1000f);
            text.setTranslationX(parentWidth);
            text.animate()
                    .translationX(-textWidth)
                    .setDuration(Math.max(2500L, duration))
                    .setInterpolator(new LinearInterpolator())
                    .withEndAction(() -> {
                        banner.setVisibility(View.GONE);
                        handler.postDelayed(bannerReplay, 2500L);
                    })
                    .start();
        });
    }

    private void addFocusScale(View v) {
        v.setOnFocusChangeListener((view, hasFocus) -> {
            // 抬升 Z 轴，避免放大后右侧相邻卡片把选中边框压住
            view.setTranslationZ(hasFocus ? 4f : 0f);
            view.animate()
                    .scaleX(hasFocus ? 1.035f : 1f)
                    .scaleY(hasFocus ? 1.035f : 1f)
                    .setDuration(130)
                    .start();
        });
    }
}
