package com.miqu.android.gallery.main.mainactivity;

import android.app.Activity;
import android.view.MenuItem;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.miqu.android.gallery.R;

/**
 * Owns the floating selection counter pill, expandable selection action BottomSheet,
 * and action menu mirroring for {@link MainActivity}.
 */
public final class SelectionSheetController {

    public interface Host {
        void onSelectionStarted(float offsetPx, @NonNull PathInterpolator enterInterp);
        void onSelectionFinished(float offsetPx, @NonNull PathInterpolator exitInterp);
    }

    private final Activity activity;
    private final Host host;
    private final View topPillContainer;
    private final TextView countText;
    private final View closeButton;
    private final View bottomSheet;
    private final View sheetPeekContainer;
    private BottomSheetBehavior<View> sheetBehavior;
    private PopupMenu actionMenuHolder;
    private MainActivity.SelectionToolbarCallbacks callbacks;
    private int bottomSystemBarInset = 0;

    public SelectionSheetController(@NonNull Activity activity, @NonNull Host host) {
        this.activity = activity;
        this.host = host;
        this.topPillContainer = activity.findViewById(R.id.selection_top_pill_container);
        this.countText = activity.findViewById(R.id.selection_count_text);
        this.closeButton = activity.findViewById(R.id.selection_close_button);
        this.bottomSheet = activity.findViewById(R.id.selection_bottom_sheet);
        this.sheetPeekContainer = activity.findViewById(R.id.selection_sheet_peek_container);
        setup();
    }

    private void setup() {
        if (bottomSheet != null) {
            sheetBehavior = BottomSheetBehavior.from(bottomSheet);
            sheetBehavior.setHideable(true);
            sheetBehavior.setFitToContents(true);
            sheetBehavior.setState(BottomSheetBehavior.STATE_HIDDEN);
            sheetBehavior.addBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
                @Override
                public void onStateChanged(@NonNull View sheet, int newState) {
                    if (newState == BottomSheetBehavior.STATE_HIDDEN && isActive()) {
                        finish();
                    }
                }

                @Override
                public void onSlide(@NonNull View sheet, float slideOffset) {}
            });
            updatePeekHeight();
        }

        if (closeButton != null) {
            closeButton.setOnClickListener(v -> finish());
        }
        bindAction(R.id.selection_action_share, R.id.action_share);
        bindAction(R.id.selection_action_favourite, R.id.action_favourite);
        bindAction(R.id.selection_action_vault, R.id.action_move_to_vault);
        bindAction(R.id.selection_action_trash, R.id.action_trash);
        bindAction(R.id.selection_action_add_to_album, R.id.action_add_to_album);
        bindAction(R.id.selection_action_move_to_folder, R.id.action_move_to_folder);
        bindAction(R.id.selection_action_copy_to_folder, R.id.action_copy_to_folder);
        bindAction(R.id.selection_action_select_all, R.id.action_select_all);
        bindAction(R.id.selection_action_delete_from_device, R.id.action_delete_from_device);
    }

    public boolean isActive() {
        return callbacks != null;
    }

    public void setBottomSystemBarInset(int insetPx) {
        this.bottomSystemBarInset = insetPx;
        updatePeekHeight();
    }

    public boolean handleBack() {
        if (!isActive()) return false;
        if (sheetBehavior != null && sheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED) {
            sheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
            return true;
        }
        finish();
        return true;
    }

    public void start(@NonNull String title, @NonNull MainActivity.SelectionToolbarCallbacks cb) {
        this.callbacks = cb;
        if (countText != null) {
            countText.setText(title);
        }
        rebuildActionMenu();
        updatePeekHeight();

        float offsetPx = 20 * activity.getResources().getDisplayMetrics().density;
        PathInterpolator enterInterp = new PathInterpolator(0.2f, 0f, 0f, 1f);

        if (topPillContainer != null) {
            topPillContainer.animate().cancel();
            topPillContainer.setTranslationY(-offsetPx);
            topPillContainer.setAlpha(0f);
            topPillContainer.setVisibility(View.VISIBLE);
            topPillContainer.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(180)
                    .setInterpolator(enterInterp)
                    .start();
        }

        host.onSelectionStarted(offsetPx, enterInterp);

        if (sheetBehavior != null) {
            sheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        }
    }

    public void updateTitle(@NonNull String title) {
        if (countText != null) {
            countText.setText(title);
        }
    }

    public void finish() {
        if (callbacks == null) return;
        MainActivity.SelectionToolbarCallbacks cb = callbacks;
        callbacks = null;
        actionMenuHolder = null;

        float offsetPx = 20 * activity.getResources().getDisplayMetrics().density;
        PathInterpolator exitInterp = new PathInterpolator(0.4f, 0f, 1f, 1f);

        if (topPillContainer != null) {
            topPillContainer.animate().cancel();
            topPillContainer.animate()
                    .translationY(-offsetPx)
                    .alpha(0f)
                    .setDuration(140)
                    .setInterpolator(exitInterp)
                    .withEndAction(() -> {
                        if (!isActive() && topPillContainer != null) {
                            topPillContainer.setVisibility(View.GONE);
                            topPillContainer.setTranslationY(0f);
                            topPillContainer.setAlpha(1f);
                        }
                    })
                    .start();
        }

        if (sheetBehavior != null && sheetBehavior.getState() != BottomSheetBehavior.STATE_HIDDEN) {
            sheetBehavior.setState(BottomSheetBehavior.STATE_HIDDEN);
        }

        host.onSelectionFinished(offsetPx, exitInterp);
        cb.onSelectionClosed();
    }

    private void bindAction(int viewId, int menuItemId) {
        View v = activity.findViewById(viewId);
        if (v != null) {
            v.setOnClickListener(view -> dispatchAction(menuItemId));
        }
    }

    private void updatePeekHeight() {
        if (sheetBehavior == null || sheetPeekContainer == null) return;
        sheetPeekContainer.post(() -> {
            if (sheetBehavior == null || sheetPeekContainer == null) return;
            int peek = sheetPeekContainer.getHeight();
            if (peek <= 0) {
                sheetPeekContainer.measure(
                        View.MeasureSpec.makeMeasureSpec(
                                bottomSheet != null && bottomSheet.getWidth() > 0
                                        ? bottomSheet.getWidth()
                                        : activity.getResources().getDisplayMetrics().widthPixels,
                                View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                );
                peek = sheetPeekContainer.getMeasuredHeight();
            }
            if (peek > 0) {
                sheetBehavior.setPeekHeight(peek + bottomSystemBarInset, false);
            }
        });
    }

    private void rebuildActionMenu() {
        if (bottomSheet == null) return;
        PopupMenu holder = new PopupMenu(activity, bottomSheet);
        holder.getMenuInflater().inflate(R.menu.menu_gallery_activity_action_mode, holder.getMenu());
        if (callbacks != null) {
            callbacks.onConfigureMenu(holder.getMenu());
        }
        actionMenuHolder = holder;
        syncActionVisibility(R.id.selection_action_share, R.id.action_share);
        syncActionVisibility(R.id.selection_action_favourite, R.id.action_favourite);
        syncActionVisibility(R.id.selection_action_vault, R.id.action_move_to_vault);
        syncActionVisibility(R.id.selection_action_trash, R.id.action_trash);
        syncActionVisibility(R.id.selection_action_add_to_album, R.id.action_add_to_album);
        syncActionVisibility(R.id.selection_action_move_to_folder, R.id.action_move_to_folder);
        syncActionVisibility(R.id.selection_action_copy_to_folder, R.id.action_copy_to_folder);
        syncActionVisibility(R.id.selection_action_select_all, R.id.action_select_all);
        syncActionVisibility(R.id.selection_action_delete_from_device, R.id.action_delete_from_device);
    }

    private void syncActionVisibility(int viewId, int menuItemId) {
        View view = activity.findViewById(viewId);
        if (view == null || actionMenuHolder == null) return;
        MenuItem item = actionMenuHolder.getMenu().findItem(menuItemId);
        view.setVisibility(item != null && item.isVisible() ? View.VISIBLE : View.GONE);
    }

    private void dispatchAction(int itemId) {
        if (callbacks == null) return;
        if (actionMenuHolder == null) {
            rebuildActionMenu();
        }
        if (actionMenuHolder == null) return;
        MenuItem item = actionMenuHolder.getMenu().findItem(itemId);
        if (item != null) {
            callbacks.onMenuItemClicked(item);
        }
    }
}
