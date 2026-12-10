package com.maoge.tv;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

public class MainActivity extends AppCompatActivity {

    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        TextView version = findViewById(R.id.tvVersion);
        String vn = "";
        try {
            vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        version.setText("v" + (vn == null ? "" : vn));

        // 开机条幅：自用软件，禁止传播（显示 5 秒）
        View banner = findViewById(R.id.banner);
        banner.setVisibility(View.VISIBLE);
        handler.postDelayed(() -> banner.setVisibility(View.GONE), 5000);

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

        // 启动时检查更新（不阻塞 UI）
        AppUpdate.check(this);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
    }

    private void addFocusScale(View v) {
        v.setOnFocusChangeListener((view, hasFocus) -> view.animate()
                .scaleX(hasFocus ? 1.035f : 1f)
                .scaleY(hasFocus ? 1.035f : 1f)
                .setDuration(130)
                .start());
    }
}
