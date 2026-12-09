package com.anis.android.watch.home.homeutils;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.OnApplyWindowInsetsListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.anis.android.watch.R;
import com.google.android.material.appbar.MaterialToolbar;

/**
 * Utility class for controlling visibility and insets of system UI elements
 * (status bar and navigation bar).
 */
public class SystemUiUtils {

    /**
     * Shows or hides the system bars (status + navigation).
     *
     * @param activity Activity whose window is being modified.
     * @param visible  true to show system bars, false to hide them.
     */
    public static void setSystemBarsVisible(Activity activity, boolean visible) {
        WindowInsetsControllerCompat controller =
                new WindowInsetsControllerCompat(activity.getWindow(), activity.getWindow().getDecorView());

        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars());
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                activity.getWindow().setDecorFitsSystemWindows(false);
            }
            controller.hide(WindowInsetsCompat.Type.systemBars());
            controller.setSystemBarsBehavior(
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    /**
     * Applies system bar insets as padding to the given view.
     * Useful for edge-to-edge layouts.
     *
     * @param rootView Root view to apply insets on.
     */
    public static void applySystemBarInsets(View rootView) {
        ViewCompat.setOnApplyWindowInsetsListener(rootView,
                new OnApplyWindowInsetsListener() {
                    @NonNull
                    @Override
                    public WindowInsetsCompat onApplyWindowInsets(
                            @NonNull View v, @NonNull WindowInsetsCompat insets) {
                        Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                        v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
                        return insets;
                    }
                });
    }

}
