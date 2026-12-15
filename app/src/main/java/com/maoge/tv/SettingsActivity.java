package com.maoge.tv;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;

import java.util.ArrayList;
import java.util.List;

public class SettingsActivity extends AppCompatActivity {

    private static final int REQ_LOCAL_LIVE = 1001;
    private static final int REQ_LOCAL_SCRIPT = 1002;
    private static final int REQ_LOCAL_VOD = 1003;
    private static final int REQ_LOCAL_VOD_SCRIPT = 1004;

    // 扫码录入的接口类别
    private static final String SOURCE_LIVE = "live";
    private static final String SOURCE_LIVE_SCRIPT = "live_script";
    private static final String SOURCE_VOD = "vod";
    private static final String SOURCE_VOD_SCRIPT = "vod_script";

    private EditText etLive;
    private EditText etLiveScript;
    private EditText etVod;
    private EditText etVodScript;
    private EditText etNameLive;
    private EditText etNameLiveScript;
    private EditText etNameVod;
    private EditText etNameVodScript;
    private LinearLayout listCustom;
    private LinearLayout mirrorChips;
    private TextView tvSpeedTestResult;
    private TextView tvAutoUpdate;
    private final List<TextView> chipViews = new ArrayList<>();
    private boolean speedTesting = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        etLive = findViewById(R.id.etLive);
        etLiveScript = findViewById(R.id.etLiveScript);
        etVod = findViewById(R.id.etVod);
        etVodScript = findViewById(R.id.etVodScript);
        etNameLive = findViewById(R.id.etNameLive);
        etNameLiveScript = findViewById(R.id.etNameLiveScript);
        etNameVod = findViewById(R.id.etNameVod);
        etNameVodScript = findViewById(R.id.etNameVodScript);
        listCustom = findViewById(R.id.listCustom);
        fill();
        bindVersion();
        bindUpdatePanel();

        Button save = findViewById(R.id.btnSave);
        Button def = findViewById(R.id.btnDefault);
        Button clear = findViewById(R.id.btnClear);

        save.setOnClickListener(v -> saveAndAdd());
        findViewById(R.id.btnQrLive).setOnClickListener(v ->
                scanSource(SOURCE_LIVE, "手机添加直播接口", "填写 m3u/m3u8/txt/json 等完整直播源地址"));
        findViewById(R.id.btnQrLiveScript).setOnClickListener(v ->
                scanSource(SOURCE_LIVE_SCRIPT, "手机添加直播脚本", "填写 .js 或 .py 的 http 地址"));
        findViewById(R.id.btnQrVod).setOnClickListener(v ->
                scanSource(SOURCE_VOD, "手机添加点播接口", "填写完整 http 地址"));
        findViewById(R.id.btnQrVodScript).setOnClickListener(v ->
                scanSource(SOURCE_VOD_SCRIPT, "手机添加点播脚本", "填写 TVBox Python .py 脚本地址"));
        findViewById(R.id.btnLocalLive).setOnClickListener(v -> pickLocal(REQ_LOCAL_LIVE));
        findViewById(R.id.btnLocalLiveScript).setOnClickListener(v -> pickLocal(REQ_LOCAL_SCRIPT));
        findViewById(R.id.btnLocalVod).setOnClickListener(v -> pickLocal(REQ_LOCAL_VOD));
        findViewById(R.id.btnLocalVodScript).setOnClickListener(v -> pickLocal(REQ_LOCAL_VOD_SCRIPT));
        def.setOnClickListener(v -> {
            Prefs.restoreBuiltin(this);
            etLive.setText("");
            etLiveScript.setText("");
            etVod.setText("");
            etVodScript.setText("");
            buildCustomList();
            invalidateSources();
            Util.toast(this, "已恢复内置源，自定义接口已全部清空");
        });
        clear.setOnClickListener(v -> {
            clearAllCaches();
            Util.toast(this, "缓存已清空，下次进入点播会重新扫描当前线路");
        });
    }

    private void invalidateSources() {
        VodCatalog.clear(this);
        LiveCache.clear(this);
        Prefs.clearBadSites(this);
        PySpider.clear();
        JarSpider.clear(this);
    }

    private void clearAllCaches() {
        invalidateSources();
        Glide.get(this).clearMemory();
        new Thread(() -> Glide.get(getApplicationContext()).clearDiskCache()).start();
    }

    /** 说明里的版本号取实际安装版本，避免和构建号不一致。 */
    private void bindVersion() {
        TextView about = findViewById(R.id.tvAbout);
        if (about == null) return;
        String vn = "";
        try {
            vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        about.setText(getString(R.string.about_text, "v" + (vn == null ? "" : vn)));
    }

    /** GitHub 镜像源面板：测速、手动检查更新、主页、二维码、自动更新开关。 */
    private void bindUpdatePanel() {
        mirrorChips = findViewById(R.id.mirrorChips);
        tvSpeedTestResult = findViewById(R.id.tvSpeedTestResult);
        tvAutoUpdate = findViewById(R.id.tvAutoUpdate);
        buildMirrorChips();
        refreshMirrorHighlight();
        refreshAutoUpdate();

        int best = Prefs.bestMirrorLine(this);
        if (best >= 0) {
            tvSpeedTestResult.setText("上次最快：" + GhMirrors.LINES[best].name);
        } else if (best == -1) {
            tvSpeedTestResult.setText("上次最快：直连");
        }

        Button btnSpeed = findViewById(R.id.btnSpeedTest);
        btnSpeed.setOnClickListener(v -> runSpeedTest());
        findViewById(R.id.btnCheckUpdate).setOnClickListener(v -> AppUpdate.check(this, true));
        findViewById(R.id.rowGithubHome).setOnClickListener(v -> openUrl(GhMirrors.HOME));
        ((TextView) findViewById(R.id.tvGithubUrl)).setText(GhMirrors.HOME);
        showQr((ImageView) findViewById(R.id.ivGithubQr), GhMirrors.HOME);
        loadQr((ImageView) findViewById(R.id.ivAuthorQr), "author_qr");
        loadQr((ImageView) findViewById(R.id.ivTeaQr), "tea_qr");

        tvAutoUpdate.setOnClickListener(v -> {
            Prefs.setAutoUpdate(this, !Prefs.autoUpdate(this));
            refreshAutoUpdate();
            Util.toast(this, Prefs.autoUpdate(this)
                    ? "已开启启动自动检查更新" : "已关闭自动检查更新");
        });
    }

    private void buildMirrorChips() {
        if (mirrorChips == null) return;
        mirrorChips.removeAllViews();
        chipViews.clear();
        String[] names = GhMirrors.names();
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(names[i]);
            chip.setTextColor(ContextCompat.getColor(this, R.color.text));
            chip.setTextSize(12);
            chip.setGravity(Gravity.CENTER);
            int pad = dp(9);
            chip.setPadding(pad, dp(6), pad, dp(6));
            chip.setBackgroundResource(R.drawable.bg_chip);
            chip.setClickable(true);
            chip.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(dp(8));
            chip.setLayoutParams(lp);
            chip.setTag(idx);
            chip.setOnClickListener(v -> selectMirror(idx));
            mirrorChips.addView(chip);
            chipViews.add(chip);
        }
    }

    /** 点选某条线路作为优先线路（前缀线路还会用于查询/下载）。 */
    private void selectMirror(int idx) {
        GhMirrors.Line line = GhMirrors.LINES[idx];
        if (line.isPrefix()) Prefs.setBestMirrorPrefix(this, idx);
        Prefs.setBestMirrorLine(this, idx);
        refreshMirrorHighlight();
        tvSpeedTestResult.setText("已选择：" + line.name
                + (line.isPrefix() ? "（查询/下载优先）" : "（仅 raw 加速）"));
    }

    private void refreshMirrorHighlight() {
        int best = Prefs.bestMirrorLine(this);
        for (TextView chip : chipViews) {
            Object tag = chip.getTag();
            int idx = tag instanceof Integer ? (Integer) tag : -2;
            if (idx == best) {
                chip.setBackgroundResource(R.drawable.bg_chip_selected);
                chip.setTextColor(Color.BLACK);
            } else {
                chip.setBackgroundResource(R.drawable.bg_chip);
                chip.setTextColor(ContextCompat.getColor(this, R.color.text));
            }
        }
    }

    private void refreshAutoUpdate() {
        if (tvAutoUpdate == null) return;
        tvAutoUpdate.setText(Prefs.autoUpdate(this)
                ? R.string.auto_update_on : R.string.auto_update_off);
    }

    private void runSpeedTest() {
        if (speedTesting) return;
        speedTesting = true;
        Button btn = findViewById(R.id.btnSpeedTest);
        btn.setText("测速中…");
        btn.setEnabled(false);
        tvSpeedTestResult.setText("正在并发测速所有线路…");
        GhMirrors.speedTest(this, (text, bestIdx) -> {
            speedTesting = false;
            btn.setText(R.string.auto_speed_test);
            btn.setEnabled(true);
            tvSpeedTestResult.setText(text);
            refreshMirrorHighlight();
            Util.toast(SettingsActivity.this, text);
        });
    }

    private void openUrl(String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Util.toast(this, "无法打开：" + url);
        }
    }

    private void showQr(ImageView iv, String text) {
        try {
            int size = dp(150);
            BitMatrix matrix = new MultiFormatWriter()
                    .encode(text, BarcodeFormat.QR_CODE, size, size);
            int w = matrix.getWidth();
            int h = matrix.getHeight();
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    pixels[y * w + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
                }
            }
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            bmp.setPixels(pixels, 0, w, 0, 0, w, h);
            iv.setImageBitmap(bmp);
        } catch (WriterException e) {
            Util.toast(this, "二维码生成失败");
        }
    }

    /** 二维码图放在 res/drawable/<name>.jpg；缺失时占位，避免编译/运行崩溃。 */
    private void loadQr(ImageView iv, String name) {
        if (iv == null) return;
        int id = getResources().getIdentifier(name, "drawable", getPackageName());
        if (id != 0) {
            iv.setImageResource(id);
        } else {
            iv.setBackgroundColor(Color.WHITE);
            iv.setImageDrawable(null);
        }
    }

    private void fill() {
        // 输入框只用于“新增”，已有接口在下面的列表里单独删除
        etLive.setText("");
        etLiveScript.setText("");
        etVod.setText("");
        etVodScript.setText("");
        etNameLive.setText("");
        etNameLiveScript.setText("");
        etNameVod.setText("");
        etNameVodScript.setText("");
        buildCustomList();
    }

    /** 渲染已添加的接口，每条都可单独删除；内置源不在列表中，也不会被删除。 */
    private void buildCustomList() {
        if (listCustom == null) return;
        listCustom.removeAllViews();
        int count = 0;
        String live = Prefs.customLiveUrl(this);
        if (!live.isEmpty()) {
            addRow("直播接口", Prefs.sourceName(this, live), live, () -> Prefs.removeLiveUrl(this, live));
            count++;
        }
        for (String v : Prefs.extraLives(this)) {
            final String item = v;
            addRow("直播接口", Prefs.sourceName(this, item), item, () -> Prefs.removeLiveUrl(this, item));
            count++;
        }
        String liveScript = Prefs.customLiveScript(this);
        if (!liveScript.isEmpty()) {
            addRow("直播脚本", Prefs.sourceName(this, liveScript), liveScript, () -> Prefs.removeLiveScript(this, liveScript));
            count++;
        }
        for (String v : Prefs.extraLiveScripts(this)) {
            final String item = v;
            addRow("直播脚本", Prefs.sourceName(this, item), item, () -> Prefs.removeLiveScript(this, item));
            count++;
        }
        String vod = Prefs.customVodUrl(this);
        if (!vod.isEmpty()) {
            addRow("点播接口", Prefs.sourceName(this, vod), vod, () -> Prefs.removeVodUrl(this, vod));
            count++;
        }
        for (String v : Prefs.extraVods(this)) {
            final String item = v;
            addRow("点播接口", Prefs.sourceName(this, item), item, () -> Prefs.removeVodUrl(this, item));
            count++;
        }
        String vodScript = Prefs.customVodScript(this);
        if (!vodScript.isEmpty()) {
            addRow("点播脚本", Prefs.sourceName(this, vodScript), vodScript, () -> Prefs.removeVodScript(this, vodScript));
            count++;
        }
        for (String v : Prefs.extraVodScripts(this)) {
            final String item = v;
            addRow("点播脚本", Prefs.sourceName(this, item), item, () -> Prefs.removeVodScript(this, item));
            count++;
        }
        if (count == 0) {
            TextView empty = new TextView(this);
            empty.setText("当前仅使用内置源");
            empty.setTextColor(ContextCompat.getColor(this, R.color.text_faint));
            empty.setTextSize(12);
            empty.setPadding(0, dp(8), 0, dp(8));
            listCustom.addView(empty);
        }
    }

    private void addRow(String type, String name, String url, Runnable deleteAction) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));

        TextView label = new TextView(this);
        String text = (name == null || name.isEmpty()) ? (type + "  " + url)
                : (type + "  " + name + "  ·  " + url);
        label.setText(text);
        label.setTextColor(ContextCompat.getColor(this, R.color.text_dim));
        label.setTextSize(12);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        label.setLayoutParams(lp);
        row.addView(label);

        TextView del = new TextView(this);
        del.setText("删除");
        del.setTextColor(ContextCompat.getColor(this, R.color.text));
        del.setTextSize(12);
        del.setGravity(Gravity.CENTER);
        del.setPadding(dp(12), dp(6), dp(12), dp(6));
        del.setBackgroundResource(R.drawable.bg_chip);
        del.setClickable(true);
        del.setFocusable(true);
        del.setOnClickListener(v -> {
            deleteAction.run();
            buildCustomList();
            invalidateSources();
            Util.toast(this, "已删除，返回直播/点播后生效");
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.setMarginStart(dp(10));
        del.setLayoutParams(dlp);
        row.addView(del);

        listCustom.addView(row);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void saveAndAdd() {
        String live = etLive.getText().toString().trim();
        String liveScript = etLiveScript.getText().toString().trim();
        String vod = etVod.getText().toString().trim();
        String vodScript = etVodScript.getText().toString().trim();
        if (!live.isEmpty() && !live.startsWith("http") && !LocalConfig.isLocal(live)) {
            Util.toast(this, "直播源需要以 http 开头，或点「本地」选择文件");
            return;
        }
        if (!vod.isEmpty() && !vod.startsWith("http") && !LocalConfig.isLocal(vod)) {
            Util.toast(this, "点播聚合地址需要以 http 开头，或点「本地」选择文件");
            return;
        }
        if (!liveScript.isEmpty()) {
            String low = liveScript.toLowerCase();
            boolean src = low.startsWith("http") || LocalConfig.isLocal(low);
            if (!src || !(low.contains(".js") || low.contains(".py"))) {
                Util.toast(this, "直播脚本需要是 .js 或 .py 的 http 地址或本地文件");
                return;
            }
        }
        if (!vodScript.isEmpty()) {
            String low = vodScript.toLowerCase();
            boolean src = low.startsWith("http://") || low.startsWith("https://")
                    || LocalConfig.isLocal(low);
            if (!src || !low.matches(".*\\.py([?#].*)?")) {
                Util.toast(this, "点播脚本需要是 TVBox Python .py 的 http 地址或本地文件");
                return;
            }
        }
        if (live.isEmpty() && liveScript.isEmpty() && vod.isEmpty() && vodScript.isEmpty()) {
            Util.toast(this, "输入框为空，没有新增接口");
            return;
        }
        Prefs.addLiveUrl(this, live);
        Prefs.addLiveScript(this, liveScript);
        Prefs.addVodUrl(this, vod);
        Prefs.addVodScript(this, vodScript);
        // 给本次新增的接口命名：留空则在直播源里按 脚本1/内置1/配置1… 自动编号
        Prefs.setSourceName(this, live, etNameLive.getText().toString());
        Prefs.setSourceName(this, liveScript, etNameLiveScript.getText().toString());
        Prefs.setSourceName(this, vod, etNameVod.getText().toString());
        Prefs.setSourceName(this, vodScript, etNameVodScript.getText().toString());
        etLive.setText("");
        etLiveScript.setText("");
        etVod.setText("");
        etVodScript.setText("");
        etNameLive.setText("");
        etNameLiveScript.setText("");
        etNameVod.setText("");
        etNameVodScript.setText("");
        VodCatalog.clear(this);
        PySpider.clear();
        buildCustomList();
        Util.toast(this, "已添加，内置源保留；返回直播/点播后生效");
    }

    /** 选择本地接口文件：导入到私有目录后，把 file:// 地址填进对应输入框。 */
    private void pickLocal(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(i, req);
        } catch (Exception e) {
            try {
                Intent g = new Intent(Intent.ACTION_GET_CONTENT);
                g.addCategory(Intent.CATEGORY_OPENABLE);
                g.setType("*/*");
                startActivityForResult(g, req);
            } catch (Exception ex) {
                Util.toast(this, "当前设备没有文件选择器，可用扫码或手动输入");
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final EditText target;
        final String slot;
        final String tip;
        switch (requestCode) {
            case REQ_LOCAL_LIVE:
                target = etLive;
                slot = "live";
                tip = "直播源支持 .m3u/.m3u8/.txt/.json 文件";
                break;
            case REQ_LOCAL_SCRIPT:
                target = etLiveScript;
                slot = "live_script";
                tip = "直播脚本支持 .js/.py 文件";
                break;
            case REQ_LOCAL_VOD:
                target = etVod;
                slot = "vod";
                tip = "点播接口支持 .json/.txt 文件";
                break;
            case REQ_LOCAL_VOD_SCRIPT:
                target = etVodScript;
                slot = "vod_script";
                tip = "点播脚本支持 TVBox Python .py 文件";
                break;
            default:
                return;
        }
        Uri uri = data.getData();
        String name = LocalConfig.displayName(this, uri).toLowerCase();
        // 某些文件提供方拿不到文件名，此时放行，由解析层按内容识别（脚本除外）
        boolean unknownName = !name.contains(".");
        boolean ok;
        if (requestCode == REQ_LOCAL_SCRIPT) {
            ok = name.endsWith(".js") || name.endsWith(".py");
        } else if (requestCode == REQ_LOCAL_VOD_SCRIPT) {
            ok = name.endsWith(".py");
        } else if (requestCode == REQ_LOCAL_VOD) {
            ok = name.endsWith(".json") || name.endsWith(".txt") || unknownName;
        } else {
            ok = name.endsWith(".m3u") || name.endsWith(".m3u8") || name.endsWith(".txt")
                    || name.endsWith(".json") || name.endsWith(".js") || name.endsWith(".py")
                    || unknownName;
        }
        if (!ok) {
            Util.toast(this, tip);
            return;
        }
        new Thread(() -> {
            try {
                String url = LocalConfig.importFrom(this, uri, slot);
                runOnUiThread(() -> {
                    target.setText(url);
                    target.setSelection(target.getText().length());
                    Util.toast(this, "已导入本地文件，点「保存」后追加");
                });
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> Util.toast(this, "导入失败：" + msg));
            }
        }, "local-config").start();
    }

    /**
     * 手机扫码录入接口：手机上可同时填名称与地址，每次提交都会“新增”一个独立接口，
     * 不会覆盖之前添加的接口（可以连续提交多个）。
     */
    private void scanSource(final String kind, String title, String hint) {
        PhoneInput.showNamed(this, title, hint, (name, text) -> {
            if (text == null || text.trim().isEmpty()) return;
            addSourceFromPhone(kind, text.trim(), name == null ? "" : name.trim());
        });
    }

    private void addSourceFromPhone(String kind, String url, String name) {
        if (!validSource(kind, url)) return;
        boolean builtin;
        switch (kind) {
            case SOURCE_LIVE:
                builtin = url.equals(Prefs.DEFAULT_LIVE);
                break;
            case SOURCE_LIVE_SCRIPT:
                builtin = url.equals(Prefs.DEFAULT_LIVE_SCRIPT);
                break;
            case SOURCE_VOD:
                builtin = url.equals(Prefs.DEFAULT_VOD);
                break;
            default:
                builtin = url.equals(Prefs.DEFAULT_VOD_SCRIPT);
                break;
        }
        if (builtin) {
            Util.toast(this, "该地址已经是内置接口，无需重复添加");
            return;
        }
        switch (kind) {
            case SOURCE_LIVE:
                Prefs.addLiveUrl(this, url);
                break;
            case SOURCE_LIVE_SCRIPT:
                Prefs.addLiveScript(this, url);
                break;
            case SOURCE_VOD:
                Prefs.addVodUrl(this, url);
                break;
            default:
                Prefs.addVodScript(this, url);
                break;
        }
        Prefs.setSourceName(this, url, name);
        invalidateSources();
        buildCustomList();
        Util.toast(this, "已添加接口：" + (name.isEmpty() ? url : name) + "，返回直播/点播后生效");
    }

    /** 与「保存」按钮一致的地址校验。 */
    private boolean validSource(String kind, String url) {
        String low = url.toLowerCase();
        boolean local = LocalConfig.isLocal(low);
        if (SOURCE_LIVE.equals(kind) || SOURCE_VOD.equals(kind)) {
            if (!low.startsWith("http") && !local) {
                Util.toast(this, SOURCE_LIVE.equals(kind)
                        ? "直播源需要以 http 开头" : "点播聚合地址需要以 http 开头");
                return false;
            }
            return true;
        }
        if (SOURCE_LIVE_SCRIPT.equals(kind)) {
            boolean src = low.startsWith("http") || local;
            if (!src || !(low.contains(".js") || low.contains(".py"))) {
                Util.toast(this, "直播脚本需要是 .js 或 .py 的 http 地址");
                return false;
            }
            return true;
        }
        boolean src = low.startsWith("http://") || low.startsWith("https://") || local;
        if (!src || !low.matches(".*\\.py([?#].*)?")) {
            Util.toast(this, "点播脚本需要是 TVBox Python .py 的 http 地址");
            return false;
        }
        return true;
    }

    public void onBackClick(View v) {
        finish();
    }
}
