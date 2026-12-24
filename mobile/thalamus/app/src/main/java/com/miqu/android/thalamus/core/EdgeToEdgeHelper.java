package com.miqu.android.thalamus.core;

import android.view.View;
import android.view.ViewGroup;

import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * Applies edge-to-edge system bar and IME insets on toolbar-based screens.
 */
public final class EdgeToEdgeHelper {

    private EdgeToEdgeHelper() {
    }

    public static void applyToolbarScreen(
            ComponentActivity activity,
            View root,
            @Nullable View appBar,
            @Nullable View scrollingView,
            @Nullable View bottomImeView) {
        EdgeToEdge.enable(activity);
        if (root == null) {
            return;
        }

        final int rootLeft = root.getPaddingLeft();
        final int rootRight = root.getPaddingRight();
        final int appBarLeft = appBar != null ? appBar.getPaddingLeft() : 0;
        final int appBarTop = appBar != null ? appBar.getPaddingTop() : 0;
        final int appBarRight = appBar != null ? appBar.getPaddingRight() : 0;
        final int appBarBottom = appBar != null ? appBar.getPaddingBottom() : 0;

        final int scrollLeft = scrollingView != null ? scrollingView.getPaddingLeft() : 0;
        final int scrollTop = scrollingView != null ? scrollingView.getPaddingTop() : 0;
        final int scrollRight = scrollingView != null ? scrollingView.getPaddingRight() : 0;
        final int scrollBottom = scrollingView != null ? scrollingView.getPaddingBottom() : 0;

        final int bottomImeMargin = (bottomImeView != null
                && bottomImeView.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)
                ? ((ViewGroup.MarginLayoutParams) bottomImeView.getLayoutParams()).bottomMargin
                : 0;

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            int bottomInset = Math.max(systemBars.bottom, ime.bottom);

            v.setPadding(rootLeft + systemBars.left, 0, rootRight + systemBars.right, 0);

            if (appBar != null) {
                appBar.setPadding(
                        appBarLeft, appBarTop + systemBars.top, appBarRight, appBarBottom);
            }

            if (bottomImeView != null
                    && bottomImeView.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp =
                        (ViewGroup.MarginLayoutParams) bottomImeView.getLayoutParams();
                lp.bottomMargin = bottomImeMargin + bottomInset;
                bottomImeView.setLayoutParams(lp);
            } else if (scrollingView != null) {
                scrollingView.setPadding(
                        scrollLeft, scrollTop, scrollRight, scrollBottom + bottomInset);
            }

            return insets;
        });
        ViewCompat.requestApplyInsets(root);
    }
}
