package com.miqu.android.thalamus;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.color.MaterialColors;

/**
 * Applies edge-to-edge system bar and IME insets matching sibling apps
 * (Gallery, Reader, Recitation):
 * - Floating SearchBar screens get a top status-bar gradient scrim and
 *   margin-offset SearchBar with content scrolling edge-to-edge underneath.
 * - Toolbar/AppBarLayout screens extend the AppBarLayout behind the status bar
 *   and pad scrolling content or pinned bottom input bars for nav/IME insets.
 */
public final class EdgeToEdgeHelper {

    private EdgeToEdgeHelper() {
    }

    public static void apply(ComponentActivity activity) {
        EdgeToEdge.enable(activity);
        View content = activity.findViewById(android.R.id.content);
        if (content == null) {
            return;
        }
        applyToView(content);
    }

    public static void applyFloatingSearchBarWithScrim(
            ComponentActivity activity,
            View root,
            @Nullable View statusBarScrim,
            @Nullable View searchBar,
            @Nullable View scrollingView,
            @Nullable View searchViewRecycler) {
        EdgeToEdge.enable(activity);
        if (root == null) {
            return;
        }

        final float density = activity.getResources().getDisplayMetrics().density;
        final int baseSearchMargin = Math.round(8 * density);
        final int scrimFadePx = Math.round(14 * density);

        if (statusBarScrim != null) {
            int bgColor = MaterialColors.getColor(
                    statusBarScrim, android.R.attr.colorBackground, Color.BLACK);
            int topAlpha = ColorUtils.setAlphaComponent(bgColor, 220);
            int midAlpha = ColorUtils.setAlphaComponent(bgColor, 140);
            statusBarScrim.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{topAlpha, midAlpha, Color.TRANSPARENT}
            ));
        }

        final int rootLeft = root.getPaddingLeft();
        final int rootRight = root.getPaddingRight();
        final int scrollLeft = scrollingView != null ? scrollingView.getPaddingLeft() : 0;
        final int scrollTop = scrollingView != null ? scrollingView.getPaddingTop() : 0;
        final int scrollRight = scrollingView != null ? scrollingView.getPaddingRight() : 0;
        final int scrollBottom = scrollingView != null ? scrollingView.getPaddingBottom() : 0;
        final int recyclerLeft = searchViewRecycler != null ? searchViewRecycler.getPaddingLeft() : 0;
        final int recyclerTop = searchViewRecycler != null ? searchViewRecycler.getPaddingTop() : 0;
        final int recyclerRight = searchViewRecycler != null ? searchViewRecycler.getPaddingRight() : 0;
        final int recyclerBottom = searchViewRecycler != null ? searchViewRecycler.getPaddingBottom() : 0;

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());

            v.setPadding(rootLeft + systemBars.left, 0, rootRight + systemBars.right, 0);

            if (statusBarScrim != null) {
                ViewGroup.LayoutParams scrimLp = statusBarScrim.getLayoutParams();
                scrimLp.height = systemBars.top + scrimFadePx;
                statusBarScrim.setLayoutParams(scrimLp);
            }

            if (searchBar != null && searchBar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp =
                        (ViewGroup.MarginLayoutParams) searchBar.getLayoutParams();
                lp.topMargin = baseSearchMargin + systemBars.top;
                searchBar.setLayoutParams(lp);
            }

            if (scrollingView != null) {
                scrollingView.setPadding(
                        scrollLeft, scrollTop, scrollRight, scrollBottom + systemBars.bottom);
            }

            if (searchViewRecycler != null) {
                int bottomInset = Math.max(systemBars.bottom, ime.bottom);
                searchViewRecycler.setPadding(
                        recyclerLeft, recyclerTop, recyclerRight, recyclerBottom + bottomInset);
            }

            return insets;
        });
        ViewCompat.requestApplyInsets(root);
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

    public static void applyToView(View target) {
        final int initialLeft = target.getPaddingLeft();
        final int initialTop = target.getPaddingTop();
        final int initialRight = target.getPaddingRight();
        final int initialBottom = target.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(target, (v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.mandatorySystemGestures()
                            | WindowInsetsCompat.Type.ime()
            );
            v.setPadding(
                    initialLeft + bars.left,
                    initialTop + bars.top,
                    initialRight + bars.right,
                    initialBottom + bars.bottom
            );
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(target);
    }
}
