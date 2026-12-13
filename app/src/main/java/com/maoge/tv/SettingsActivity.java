package com.maoge.tv;

import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;

public class SettingsActivity extends AppCompatActivity {

    private static final int REQ_LOCAL_LIVE = 1001;
    private static final int REQ_LOCAL_SCRIPT = 1002;
    private static final int REQ_LOCAL_VOD = 1003;
    private static final int REQ_LOCAL_VOD_SCRIPT = 1004;

    private EditText etLive;
    private EditText etLiveScript;
    private EditText etVod;
    private EditText etVodScript;
    private LinearLayout listCustom;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        etLive = findViewById(R.id.etLive);
        etLiveScript = findViewById(R.id.etLiveScript);
        etVod = findViewById(R.id.etVod);
        etVodScript = findViewById(R.id.etVodScript);
        listCustom = findViewById(R.id.listCustom);
        fill();
        bindVersion();

        Button save = findViewById(R.id.btnSave);
        Button def = findViewById(R.id.btnDefault);
        Button clear = findViewById(R.id.btnClear);

        save.setOnClickListener(v -> saveAndAdd());
        findViewById(R.id.btnQrLive).setOnClickListener(v -> scan(etLive, "扫码填写直播源", "填写完整 http 地址"));
        findViewById(R.id.btnQrLiveScript).setOnClickListener(v ->
                scan(etLiveScript, "扫码填写直播脚本", "填写 .js 或 .py 的 http 地址"));
        findViewById(R.id.btnQrVod).setOnClickListener(v -> scan(etVod, "扫码填写点播接口", "填写完整 http 地址"));
        findViewById(R.id.btnQrVodScript).setOnClickListener(v ->
                scan(etVodScript, "扫码填写点播脚本", "填写 TVBox Python .py 脚本地址"));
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

    private void fill() {
        // 输入框只用于“新增”，已有接口在下面的列表里单独删除
        etLive.setText("");
        etLiveScript.setText("");
        etVod.setText("");
        etVodScript.setText("");
        buildCustomList();
    }

    /** 渲染已添加的接口，每条都可单独删除；内置源不在列表中，也不会被删除。 */
    private void buildCustomList() {
        if (listCustom == null) return;
        listCustom.removeAllViews();
        int count = 0;
        String live = Prefs.customLiveUrl(this);
        if (!live.isEmpty()) {
            addRow("直播接口", live, () -> Prefs.removeLiveUrl(this, live));
            count++;
        }
        for (String v : Prefs.extraLives(this)) {
            final String item = v;
            addRow("直播接口", item, () -> Prefs.removeLiveUrl(this, item));
            count++;
        }
        String liveScript = Prefs.customLiveScript(this);
        if (!liveScript.isEmpty()) {
            addRow("直播脚本", liveScript, () -> Prefs.removeLiveScript(this, liveScript));
            count++;
        }
        for (String v : Prefs.extraLiveScripts(this)) {
            final String item = v;
            addRow("直播脚本", item, () -> Prefs.removeLiveScript(this, item));
            count++;
        }
        String vod = Prefs.customVodUrl(this);
        if (!vod.isEmpty()) {
            addRow("点播接口", vod, () -> Prefs.removeVodUrl(this, vod));
            count++;
        }
        for (String v : Prefs.extraVods(this)) {
            final String item = v;
            addRow("点播接口", item, () -> Prefs.removeVodUrl(this, item));
            count++;
        }
        String vodScript = Prefs.customVodScript(this);
        if (!vodScript.isEmpty()) {
            addRow("点播脚本", vodScript, () -> Prefs.removeVodScript(this, vodScript));
            count++;
        }
        for (String v : Prefs.extraVodScripts(this)) {
            final String item = v;
            addRow("点播脚本", item, () -> Prefs.removeVodScript(this, item));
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

    private void addRow(String type, String url, Runnable deleteAction) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));

        TextView label = new TextView(this);
        label.setText(type + "  " + url);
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
        etLive.setText("");
        etLiveScript.setText("");
        etVod.setText("");
        etVodScript.setText("");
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

    private void scan(EditText target, String title, String hint) {
        PhoneInput.show(this, title, hint, target.getText().toString(), text -> {
            if (text == null || text.isEmpty()) return;
            target.setText(text);
            target.setSelection(target.getText().length());
            Util.toast(this, "已填入，点「保存」后追加");
        });
    }

    public void onBackClick(View v) {
        finish();
    }
}
