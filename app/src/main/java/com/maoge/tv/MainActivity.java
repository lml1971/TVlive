package com.maoge.tv;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

public class MainActivity extends AppCompatActivity {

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
    }

    private void addFocusScale(View v) {
        v.setOnFocusChangeListener((view, hasFocus) -> view.animate()
                .scaleX(hasFocus ? 1.035f : 1f)
                .scaleY(hasFocus ? 1.035f : 1f)
                .setDuration(130)
                .start());
    }
}
