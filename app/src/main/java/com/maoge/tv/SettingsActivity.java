package com.maoge.tv;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;

import androidx.appcompat.app.AppCompatActivity;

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
    private EditText etExtraLive;
    private EditText etExtraVod;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        etLive = findViewById(R.id.etLive);
        etLiveScript = findViewById(R.id.etLiveScript);
        etVod = findViewById(R.id.etVod);
        etVodScript = findViewById(R.id.etVodScript);
        etExtraLive = findViewById(R.id.etExtraLive);
        etExtraVod = findViewById(R.id.etExtraVod);

        fill();

        Button save = findViewById(R.id.btnSave);
        Button def = findViewById(R.id.btnDefault);
        Button clear = findViewById(R.id.btnClear);

        save.setOnClickListener(v -> saveAndExit());
        findViewById(R.id.btnQrLive).setOnClickListener(v -> scan(etLive, "扫码填写直播源", "填写完整 http 地址"));
        findViewById(R.id.btnQrLiveScript).setOnClickListener(v ->
                scan(etLiveScript, "扫码填写直播脚本", "填写 .js 或 .py 的 http 地址"));
        findViewById(R.id.btnQrVod).setOnClickListener(v -> scan(etVod, "扫码填写点播接口", "填写完整 http 地址"));
        findViewById(R.id.btnQrVodScript).setOnClickListener(v ->
                scan(etVodScript, "扫码填写点播脚本", "填写 TVBox Python .py 脚本地址"));
        findViewById(R.id.btnQrExtraLive).setOnClickListener(v ->
                scan(etExtraLive, "扫码填写扩展直播源", "每行一个地址，发送后覆盖本框内容"));
        findViewById(R.id.btnQrExtraVod).setOnClickListener(v ->
                scan(etExtraVod, "扫码填写扩展点播接口", "每行一个地址，发送后覆盖本框内容"));
        findViewById(R.id.btnLocalLive).setOnClickListener(v -> pickLocal(REQ_LOCAL_LIVE));
        findViewById(R.id.btnLocalLiveScript).setOnClickListener(v -> pickLocal(REQ_LOCAL_SCRIPT));
        findViewById(R.id.btnLocalVod).setOnClickListener(v -> pickLocal(REQ_LOCAL_VOD));
        findViewById(R.id.btnLocalVodScript).setOnClickListener(v -> pickLocal(REQ_LOCAL_VOD_SCRIPT));
        def.setOnClickListener(v -> {
            etLive.setText("");
            etLiveScript.setText("");
            etVod.setText("");
            etVodScript.setText("");
            etExtraLive.setText("");
            etExtraVod.setText("");
            Util.toast(this, "已恢复内置源，点保存后生效");
        });
        clear.setOnClickListener(v -> {
            VodCatalog.clear(this);
            Prefs.clearBadSites(this);
            PySpider.clear();
            JarSpider.clear(this);
            Glide.get(this).clearMemory();
            new Thread(() -> Glide.get(getApplicationContext()).clearDiskCache()).start();
            Util.toast(this, "缓存已清空，下次进入点播会重新扫描当前线路");
        });
    }

    private void fill() {
        etLive.setText(Prefs.customLiveUrl(this));
        etLiveScript.setText(Prefs.customLiveScript(this));
        etVod.setText(Prefs.customVodUrl(this));
        etVodScript.setText(Prefs.customVodScript(this));
        etExtraLive.setText(join(Prefs.extraLives(this)));
        etExtraVod.setText(join(Prefs.extraVods(this)));
    }

    private String join(java.util.List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String s : lines) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(s);
        }
        return sb.toString();
    }

    private void saveAndExit() {
        String live = etLive.getText().toString().trim();
        String liveScript = etLiveScript.getText().toString().trim();
        String vod = etVod.getText().toString().trim();
        String vodScript = etVodScript.getText().toString().trim();
        if (!live.isEmpty() && !live.startsWith("http") && !LocalConfig.isLocal(live)) {
            Util.toast(this, "直播源需要以 http 开头，或点「本地」选择文件，或留空使用内置源");
            return;
        }
        if (!vod.isEmpty() && !vod.startsWith("http") && !LocalConfig.isLocal(vod)) {
            Util.toast(this, "点播聚合地址需要以 http 开头，或点「本地」选择文件，或留空使用内置源");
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
        Prefs.setLiveUrl(this, live);
        Prefs.setLiveScript(this, liveScript);
        Prefs.setVodUrl(this, vod);
        Prefs.setVodScript(this, vodScript);
        Prefs.setExtraLives(this, etExtraLive.getText().toString());
        Prefs.setExtraVods(this, etExtraVod.getText().toString());
        VodCatalog.clear(this);
        PySpider.clear();
        Util.toast(this, "已保存，下次进入生效");
        finish();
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
                    Util.toast(this, "已导入本地文件，点保存后生效");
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
            Util.toast(this, "已填入，修改后点保存生效");
        });
    }

    public void onBackClick(View v) {
        finish();
    }
}
