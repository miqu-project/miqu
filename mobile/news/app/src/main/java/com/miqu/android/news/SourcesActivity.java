package com.miqu.android.news;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.divider.MaterialDivider;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

public class SourcesActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "SettingsPrefs";
    private static final String CACHE_FILE_NAME = "news_articles_cache.json";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_sources);

        AppBarLayout appBar = findViewById(R.id.app_bar);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        ViewGroup scroll = findViewById(R.id.sources_scroll);
        LinearLayout container = findViewById(R.id.sources_container);

        toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.sources_root), (v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            appBar.setPadding(bars.left, bars.top, bars.right, 0);
            scroll.setPadding(bars.left, 0, bars.right, bars.bottom);
            return windowInsets;
        });

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        int dp20 = dp(20);
        int dp12 = dp(12);
        int dp8 = dp(8);
        int dp16 = dp(16);

        Map<String, Boolean> seenGroups = new LinkedHashMap<>();
        for (NewsFetcher.NewsSource source : NewsFetcher.ALL_SOURCES) {
            if (!seenGroups.containsKey(source.group)) {
                seenGroups.put(source.group, Boolean.TRUE);
                TextView header = new TextView(this);
                header.setText(source.group);
                header.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
                TypedValue colorPrimary = new TypedValue();
                getTheme().resolveAttribute(androidx.appcompat.R.attr.colorPrimary, colorPrimary, true);
                header.setTextColor(colorPrimary.data);
                header.setPadding(dp20, dp16, dp20, dp8);
                container.addView(header);
            } else {
                MaterialDivider divider = new MaterialDivider(this);
                divider.setDividerInsetStart(dp20);
                container.addView(divider);
            }

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp20, dp12, dp20, dp12);

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textLp.setMarginEnd(dp16);
            textCol.setLayoutParams(textLp);

            TextView title = new TextView(this);
            title.setText(source.label);
            title.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
            textCol.addView(title);

            if (source.summary != null && !source.summary.isEmpty()) {
                TextView summary = new TextView(this);
                summary.setText(source.summary);
                summary.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
                TypedValue muted = new TypedValue();
                getTheme().resolveAttribute(com.google.android.material.R.attr.colorOnSurfaceVariant, muted, true);
                summary.setTextColor(muted.data);
                textCol.addView(summary);
            }

            MaterialSwitch toggle = new MaterialSwitch(this);
            toggle.setChecked(prefs.getBoolean(source.prefKey, source.defaultEnabled));
            toggle.setOnCheckedChangeListener((btn, isChecked) -> {
                prefs.edit().putBoolean(source.prefKey, isChecked).apply();
                File cacheFile = new File(getCacheDir(), CACHE_FILE_NAME);
                if (cacheFile.exists()) {
                    cacheFile.delete();
                }
            });

            row.setOnClickListener(v -> toggle.setChecked(!toggle.isChecked()));
            row.addView(textCol);
            row.addView(toggle);
            container.addView(row);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
