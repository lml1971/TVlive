package com.maoge.tv;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;

import androidx.appcompat.app.AppCompatActivity;

import com.bumptech.glide.Glide;

public class SettingsActivity extends AppCompatActivity {

    private EditText etLive;
    private EditText etLiveScript;
    private EditText etVod;
    private EditText etExtraLive;
    private EditText etExtraVod;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        etLive = findViewById(R.id.etLive);
        etLiveScript = findViewById(R.id.etLiveScript);
        etVod = findViewById(R.id.etVod);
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
        findViewById(R.id.btnQrExtraLive).setOnClickListener(v ->
                scan(etExtraLive, "扫码填写扩展直播源", "每行一个地址，发送后覆盖本框内容"));
        findViewById(R.id.btnQrExtraVod).setOnClickListener(v ->
                scan(etExtraVod, "扫码填写扩展点播接口", "每行一个地址，发送后覆盖本框内容"));
        def.setOnClickListener(v -> {
            etLive.setText("");
            etLiveScript.setText("");
            etVod.setText("");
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
        if (!live.isEmpty() && !live.startsWith("http")) {
            Util.toast(this, "直播源地址需要以 http 开头，或留空使用内置源");
            return;
        }
        if (!vod.isEmpty() && !vod.startsWith("http")) {
            Util.toast(this, "点播聚合地址需要以 http 开头，或留空使用内置源");
            return;
        }
        if (!liveScript.isEmpty()) {
            String low = liveScript.toLowerCase();
            if (!low.startsWith("http") || !(low.contains(".js") || low.contains(".py"))) {
                Util.toast(this, "直播脚本需要是 .js 或 .py 的 http 地址");
                return;
            }
        }
        Prefs.setLiveUrl(this, live);
        Prefs.setLiveScript(this, liveScript);
        Prefs.setVodUrl(this, vod);
        Prefs.setExtraLives(this, etExtraLive.getText().toString());
        Prefs.setExtraVods(this, etExtraVod.getText().toString());
        VodCatalog.clear(this);
        Util.toast(this, "已保存，下次进入生效");
        finish();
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
