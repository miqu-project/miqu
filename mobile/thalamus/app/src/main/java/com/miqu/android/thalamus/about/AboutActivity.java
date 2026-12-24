package com.miqu.android.thalamus.about;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Bundle;
import android.view.MenuItem;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.core.EdgeToEdgeHelper;

/**
 * Displays Thalamus version, project links, and open-source license notices.
 */
public class AboutActivity extends AppCompatActivity {

    private static final String[] LICENSE_LIBRARIES = {
            "Tesseract4Android & Tesseract OCR (Apache-2.0)",
            "Retrofit & Converter-Gson (Apache-2.0)",
            "Gson (Apache-2.0)",
            "Glide (BSD-2-Clause / MIT / Apache-2.0)",
            "jsoup (MIT)",
            "Volley (Apache-2.0)",
            "AndroidX, CameraX & Material Components (Apache-2.0)"
    };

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

    private static final String MIT_NOTICE =
            "Permission is hereby granted, free of charge, to any person obtaining a copy\n"
            + "of this software and associated documentation files (the \"Software\"), to deal\n"
            + "in the Software without restriction, including without limitation the rights\n"
            + "to use, copy, modify, merge, publish, distribute, sublicense, and/or sell\n"
            + "copies of the Software, and to permit persons to whom the Software is\n"
            + "furnished to do so, subject to the following conditions:\n\n"
            + "The above copyright notice and this permission notice shall be included in all\n"
            + "copies or substantial portions of the Software.\n\n"
            + "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR\n"
            + "IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,\n"
            + "FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);
        EdgeToEdgeHelper.applyToolbarScreen(
                this,
                findViewById(R.id.root),
                findViewById(R.id.appBarLayout),
                findViewById(R.id.scrollView),
                null
        );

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

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void showLicensesDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Open Source Licenses")
                .setItems(LICENSE_LIBRARIES, (dialog, which) ->
                        showLicenseDetailDialog(LICENSE_LIBRARIES[which], getLicenseText(which)))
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

    private static String getLicenseText(int index) {
        switch (index) {
            case 0:
                return "Tesseract4Android (cz.adaptech.tesseract4android)\nCopyright Adaptech s.r.o. / Tesseract OCR Authors\n\n" + APACHE_2_0_NOTICE;
            case 1:
                return "Retrofit & Converter-Gson (com.squareup.retrofit2)\nCopyright Square, Inc.\n\n" + APACHE_2_0_NOTICE;
            case 2:
                return "Gson (com.google.code.gson:gson)\nCopyright Google Inc.\n\n" + APACHE_2_0_NOTICE;
            case 3:
                return "Glide (com.github.bumptech.glide:glide)\nCopyright 2014 Google, Inc. / Sam Judd\n\n" + APACHE_2_0_NOTICE;
            case 4:
                return "jsoup (org.jsoup:jsoup)\nCopyright 2009-2022 Jonathan Hedley\n\n" + MIT_NOTICE;
            case 5:
                return "Volley (com.android.volley:volley)\nCopyright Google Inc.\n\n" + APACHE_2_0_NOTICE;
            default:
                return "AndroidX, CameraX & Material Components for Android\nCopyright The Android Open Source Project\n\n" + APACHE_2_0_NOTICE;
        }
    }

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
        } catch (Exception ignored) {
        }
    }
}
