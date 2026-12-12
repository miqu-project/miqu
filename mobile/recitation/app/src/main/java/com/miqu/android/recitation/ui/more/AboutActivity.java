package com.miqu.android.recitation.ui.more;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.miqu.android.recitation.databinding.ActivityAboutBinding;

import java.util.Random;

public class AboutActivity extends AppCompatActivity {

    private static final int[] BUBBLE_COLORS = {
            0x88FF6F61, 0x886B5B95, 0x8888B04B, 0x8845B8AC,
            0x88EFC050, 0x885B5EA6, 0x8800A591, 0x88D65076
    };

    private ActivityAboutBinding binding;
    private final Random random = new Random();

    @SuppressLint("ClickableViewAccessibility")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityAboutBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(binding.scrollView, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            int pad = Math.round(16 * getResources().getDisplayMetrics().density);
            v.setPadding(pad, pad, pad, pad + navBars.bottom);
            return insets;
        });

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.textVersion.setText("Version " + getAppVersionName());

        binding.btnTanzil.setOnClickListener(v -> openUrl("http://tanzil.info"));
        binding.btnCorpus.setOnClickListener(v -> openUrl("http://corpus.quran.com"));
        binding.btnGithub.setOnClickListener(v -> openUrl("https://github.com/miqu-project"));
        binding.btnLicenses.setOnClickListener(v -> showLicensesDialog());

        binding.cardHero.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                int[] loc = new int[2];
                v.getLocationInWindow(loc);
                int[] overlayLoc = new int[2];
                binding.bubbleOverlay.getLocationInWindow(overlayLoc);
                float x = loc[0] - overlayLoc[0] + event.getX();
                float y = loc[1] - overlayLoc[1] + event.getY();
                spawnBubble(x, y);
            }
            return false;
        });
    }

    private String getAppVersionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName != null ? info.versionName : "1.0";
        } catch (Exception e) {
            return "1.0";
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception ignored) {
        }
    }

    private void spawnBubble(float x, float y) {
        View bubble = new View(this);
        int size = random.nextInt(90) + 70;
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(BUBBLE_COLORS[random.nextInt(BUBBLE_COLORS.length)]);
        drawable.setStroke(2, Color.argb(120, 255, 255, 255));
        bubble.setBackground(drawable);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size, size);
        params.leftMargin = Math.round(x - size / 2f);
        params.topMargin = Math.round(y - size / 2f);
        bubble.setLayoutParams(params);
        binding.bubbleOverlay.addView(bubble);

        AnimatorSet set = new AnimatorSet();
        set.playTogether(
                ObjectAnimator.ofFloat(bubble, "alpha", 1f, 0f),
                ObjectAnimator.ofFloat(bubble, "scaleX", 0.8f, 1.6f),
                ObjectAnimator.ofFloat(bubble, "scaleY", 0.8f, 1.6f),
                ObjectAnimator.ofFloat(bubble, "translationY", 0f, -280f)
        );
        set.setDuration(1400 + random.nextInt(900));
        set.setInterpolator(new AccelerateDecelerateInterpolator());
        set.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                binding.bubbleOverlay.post(() -> binding.bubbleOverlay.removeView(bubble));
            }
        });
        set.start();
    }

    private void showLicensesDialog() {
        final String[] libraries = {
                "Markwon (Apache-2.0)",
                "Lottie (Apache-2.0)",
                "LiteRT (Apache-2.0)",
                "SentencePiece4J (Apache-2.0)",
                "Android YouTube Player (MIT)",
                "Glide (BSD-2-Clause / MIT / Apache-2.0)",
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
                return "Markwon (io.noties.markwon)\nCopyright 2017 Dimitry Ivanov (noties.io)\n\n" + APACHE_2_0_NOTICE;
            case 1:
                return "Lottie for Android (com.airbnb.android:lottie)\nCopyright Airbnb, Inc.\n\n" + APACHE_2_0_NOTICE;
            case 2:
                return "LiteRT (com.google.ai.edge.litert:litert)\nCopyright The TensorFlow / LiteRT Authors\n\n" + APACHE_2_0_NOTICE;
            case 3:
                return "SentencePiece4J (io.github.eix128:sentencepiece4j)\nCopyright eix128\n\n" + APACHE_2_0_NOTICE;
            case 4:
                return "Android YouTube Player (com.pierfrancescosoffritti.androidyoutubeplayer)\nCopyright 2018 Pierfrancesco Soffritti\n\n" + MIT_NOTICE;
            case 5:
                return "Glide (com.github.bumptech.glide:glide)\nCopyright 2014 Google, Inc. / Sam Judd\n\n" + APACHE_2_0_NOTICE;
            case 6:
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
}
