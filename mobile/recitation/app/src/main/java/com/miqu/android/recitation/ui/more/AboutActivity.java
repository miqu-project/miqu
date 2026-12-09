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

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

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
}
