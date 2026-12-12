package com.miqu.android.gallery.about;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.miqu.android.gallery.R;

public class AboutActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);

        View appBarLayout = findViewById(R.id.appBarLayout);
        View scrollView = findViewById(R.id.scrollView);

        ViewCompat.setOnApplyWindowInsetsListener(appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(scrollView, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            int pad = Math.round(16 * getResources().getDisplayMetrics().density);
            v.setPadding(pad, pad, pad, pad + navBars.bottom);
            return insets;
        });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeButtonEnabled(true);
        }

        TextView textVersion = findViewById(R.id.textVersion);
        textVersion.setText("Version " + getAppVersionName());

        findViewById(R.id.btnGithub).setOnClickListener(v ->
                openUrl("https://github.com/miqu-project"));

        findViewById(R.id.btnLicenses).setOnClickListener(v -> showLicensesDialog());
    }

    private void showLicensesDialog() {
        final String[] libraries = {
                "Glide (BSD-2-Clause / MIT / Apache-2.0)",
                "AndroidX Media3 ExoPlayer (Apache-2.0)",
                "PhotoView (Apache-2.0)",
                "GestureViews (Apache-2.0)",
                "Subsampling Scale Image View (Apache-2.0)",
                "Android-Image-Cropper (Apache-2.0)",
                "GPUImage for Android (Apache-2.0)",
                "Shimmer for Android (BSD-3-Clause)",
                "AndroidX & Material Components (Apache-2.0)"
        };

        new MaterialAlertDialogBuilder(this)
                .setTitle("Open Source Licenses")
                .setItems(libraries, (dialog, which) -> showLicenseDetailDialog(libraries[which], getLicenseText(which)))
                .setNegativeButton("Close", null)
                .show();
    }

    private void showLicenseDetailDialog(String title, String text) {
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12f);
        tv.setTextIsSelectable(true);
        tv.setPadding(pad, pad / 2, pad, pad / 2);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(tv);

        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton("Back", (d, w) -> showLicensesDialog())
                .setNegativeButton("Close", null)
                .show();
    }

    private String getLicenseText(int index) {
        switch (index) {
            case 0:
                return "Glide (com.github.bumptech.glide:glide)\nCopyright 2014 Google, Inc. / Sam Judd\n\n" + BSD_NOTICE + "\n\n" + APACHE_2_0_NOTICE;
            case 1:
                return "AndroidX Media3 ExoPlayer\nCopyright The Android Open Source Project\n\n" + APACHE_2_0_NOTICE;
            case 2:
                return "PhotoView (com.github.chrisbanes:PhotoView)\nCopyright 2018 Chris Banes\n\n" + APACHE_2_0_NOTICE;
            case 3:
                return "GestureViews (com.alexvasilkov:gesture-views)\nCopyright 2016 Alex Vasilkov\n\n" + APACHE_2_0_NOTICE;
            case 4:
                return "Subsampling Scale Image View (com.davemorrissey.labs:subsampling-scale-image-view)\nCopyright 2018 David Morrissey\n\n" + APACHE_2_0_NOTICE;
            case 5:
                return "Android-Image-Cropper (com.vanniktech:android-image-cropper)\nCopyright 2016 Arthur Hub / Niklas Baudy\n\n" + APACHE_2_0_NOTICE;
            case 6:
                return "GPUImage for Android (jp.co.cyberagent.android:gpuimage)\nCopyright 2018 CyberAgent, Inc.\n\n" + APACHE_2_0_NOTICE;
            case 7:
                return "Shimmer for Android (com.facebook.shimmer:shimmer)\nCopyright Facebook, Inc.\n\n" + BSD_NOTICE;
            case 8:
            default:
                return "AndroidX & Material Components for Android\nCopyright The Android Open Source Project\n\n" + APACHE_2_0_NOTICE;
        }
    }

    private static final String APACHE_2_0_NOTICE =
            "Licensed under the Apache License, Version 2.0 (the \"License\");\n"
            + "you may not use this file except in compliance with the License.\n"
            + "You may obtain a copy of the License at\n\n"
            + "    https://www.apache.org/licenses/LICENSE-2.0\n\n"
            + "Unless required by applicable law or agreed to in writing, software\n"
            + "distributed under the License is distributed on an \"AS IS\" BASIS,\n"
            + "WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.\n"
            + "See the License for the specific language governing permissions and\n"
            + "limitations under the License.";

    private static final String BSD_NOTICE =
            "Redistribution and use in source and binary forms, with or without\n"
            + "modification, are permitted provided that the following conditions are met:\n\n"
            + "1. Redistributions of source code must retain the above copyright notice,\n"
            + "this list of conditions and the following disclaimer.\n\n"
            + "2. Redistributions in binary form must reproduce the above copyright notice,\n"
            + "this list of conditions and the following disclaimer in the documentation\n"
            + "and/or other materials provided with the distribution.\n\n"
            + "THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS \"AS IS\"\n"
            + "AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE\n"
            + "IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE\n"
            + "DISCLAIMED.";

    private String getAppVersionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName != null ? info.versionName : "1.0.0";
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception ignored) {}
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
