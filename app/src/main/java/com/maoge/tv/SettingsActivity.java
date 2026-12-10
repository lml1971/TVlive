package com.maoge.tv;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;

import androidx.appcompat.app.AppCompatActivity;

import com.bumptech.glide.Glide;

public class SettingsActivity extends AppCompatActivity {

    private EditText etLive;
    private EditText etVod;
    private EditText etExtraLive;
    private EditText etExtraVod;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        etLive = findViewById(R.id.etLive);
        etVod = findViewById(R.id.etVod);
        etExtraLive = findViewById(R.id.etExtraLive);
        etExtraVod = findViewById(R.id.etExtraVod);

        fill();

        Button save = findViewById(R.id.btnSave);
        Button def = findViewById(R.id.btnDefault);
        Button clear = findViewById(R.id.btnClear);

        save.setOnClickListener(v -> saveAndExit());
        def.setOnClickListener(v -> {
            etLive.setText("");
            etVod.setText("");
            etExtraLive.setText("");
            etExtraVod.setText("");
            Util.toast(this, "已恢复内置源，点保存后生效");
        });
        clear.setOnClickListener(v -> {
            VodCatalog.clear(this);
            PySpider.clear();
            JarSpider.clear(this);
            Glide.get(this).clearMemory();
            new Thread(() -> Glide.get(getApplicationContext()).clearDiskCache()).start();
            Util.toast(this, "缓存已清空，重新进入点播会自动扫描");
        });
    }

    private void fill() {
        etLive.setText(Prefs.customLiveUrl(this));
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
        String vod = etVod.getText().toString().trim();
        if (!live.isEmpty() && !live.startsWith("http")) {
            Util.toast(this, "直播源地址需要以 http 开头，或留空使用内置源");
            return;
        }
        if (!vod.isEmpty() && !vod.startsWith("http")) {
            Util.toast(this, "点播聚合地址需要以 http 开头，或留空使用内置源");
            return;
        }
        Prefs.setLiveUrl(this, live);
        Prefs.setVodUrl(this, vod);
        Prefs.setExtraLives(this, etExtraLive.getText().toString());
        Prefs.setExtraVods(this, etExtraVod.getText().toString());
        VodCatalog.clear(this);
        Util.toast(this, "已保存，下次进入生效");
        finish();
    }

    public void onBackClick(View v) {
        finish();
    }
}
