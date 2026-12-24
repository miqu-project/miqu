package com.miqu.android.thalamus.assistant;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.textfield.TextInputEditText;
import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.search.LocalSuggestionEngine;
import com.miqu.android.thalamus.search.Suggestion;
import com.miqu.android.thalamus.search.SuggestionAdapter;
import com.miqu.android.thalamus.search.SuggestionType;

import java.util.ArrayList;
import java.util.List;

/**
 * Manages live local device suggestions, category filter chips, "See all" expansion,
 * and dynamic card sizing for VoicePlateActivity.
 */
final class VoicePlateSuggestionsController {

    interface Host {
        boolean isVoiceMode();
        boolean isInputSuppressed();
        boolean hasChatMessages();
        void onWebSearchRequested(@NonNull String query);
        void onSuggestionLaunched();
        void onVisibilityChanged();
    }

    private final Activity activity;
    private final Host host;
    @Nullable private final View contentFrame;
    @Nullable private final View suggestionsCard;
    @Nullable private final RecyclerView suggestionsRecyclerView;
    @Nullable private final TextView suggestionsEmptyView;
    @Nullable private final View suggestionsSeeAllFooter;
    @Nullable private final MaterialButton btnSuggestionsSeeAll;
    @Nullable private final ChipGroup suggestionChipGroup;
    @Nullable private final Chip chipSuggestAll;
    @Nullable private final Chip chipSuggestApps;
    @Nullable private final Chip chipSuggestContacts;
    @Nullable private final Chip chipSuggestFiles;
    @Nullable private final Chip chipSuggestMessages;
    @Nullable private final TextInputEditText inputEditText;

    private final List<Suggestion> suggestionList = new ArrayList<>();
    private final LocalSuggestionEngine suggestionEngine;
    private final SuggestionAdapter suggestionAdapter;
    private LocalSuggestionEngine.Category selectedCategory = LocalSuggestionEngine.Category.ALL;
    private boolean suggestionUnbounded = false;

    VoicePlateSuggestionsController(
            @NonNull Activity activity,
            @NonNull Host host,
            @Nullable View contentFrame,
            @Nullable View suggestionsCard,
            @Nullable RecyclerView suggestionsRecyclerView,
            @Nullable TextView suggestionsEmptyView,
            @Nullable View suggestionsSeeAllFooter,
            @Nullable MaterialButton btnSuggestionsSeeAll,
            @Nullable ChipGroup suggestionChipGroup,
            @Nullable Chip chipSuggestAll,
            @Nullable Chip chipSuggestApps,
            @Nullable Chip chipSuggestContacts,
            @Nullable Chip chipSuggestFiles,
            @Nullable Chip chipSuggestMessages,
            @Nullable TextInputEditText inputEditText
    ) {
        this.activity = activity;
        this.host = host;
        this.contentFrame = contentFrame;
        this.suggestionsCard = suggestionsCard;
        this.suggestionsRecyclerView = suggestionsRecyclerView;
        this.suggestionsEmptyView = suggestionsEmptyView;
        this.suggestionsSeeAllFooter = suggestionsSeeAllFooter;
        this.btnSuggestionsSeeAll = btnSuggestionsSeeAll;
        this.suggestionChipGroup = suggestionChipGroup;
        this.chipSuggestAll = chipSuggestAll;
        this.chipSuggestApps = chipSuggestApps;
        this.chipSuggestContacts = chipSuggestContacts;
        this.chipSuggestFiles = chipSuggestFiles;
        this.chipSuggestMessages = chipSuggestMessages;
        this.inputEditText = inputEditText;

        this.suggestionEngine = new LocalSuggestionEngine(activity);
        this.suggestionAdapter = new SuggestionAdapter(
                activity,
                suggestionList,
                R.layout.item_voice_plate_suggestion,
                suggestion -> {
                    SuggestionType type = suggestion.getType();
                    if (type == SuggestionType.WEB_SEARCH) {
                        clear();
                        host.onWebSearchRequested(suggestion.getAddress());
                        return;
                    }
                    if (type == SuggestionType.APP || type == SuggestionType.PHONE_NUMBER) {
                        host.onSuggestionLaunched();
                    }
                }
        );

        wire();
    }

    private void wire() {
        if (suggestionsRecyclerView != null) {
            suggestionsRecyclerView.setLayoutManager(new LinearLayoutManager(activity));
            suggestionsRecyclerView.setAdapter(suggestionAdapter);
        }
        setupSuggestionChips();
        if (contentFrame != null) {
            contentFrame.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if ((bottom - top) != (oldBottom - oldTop)
                        && suggestionsCard != null
                        && suggestionsCard.getVisibility() == View.VISIBLE) {
                    suggestionsCard.post(this::adjustSuggestionsCardHeight);
                }
            });
        }
        if (inputEditText != null) {
            inputEditText.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    if (host.isInputSuppressed() || inputEditText.getVisibility() != View.VISIBLE) {
                        clear();
                        return;
                    }
                    String text = s != null ? s.toString() : "";
                    if (text.trim().isEmpty()) {
                        clear();
                        return;
                    }
                    suggestionUnbounded = false;
                    runSuggestionSearch(text, LocalSuggestionEngine.DEFAULT_DEBOUNCE_MS);
                }
            });
        }
    }

    boolean isVisible() {
        return suggestionsCard != null && suggestionsCard.getVisibility() == View.VISIBLE;
    }

    void clear() {
        suggestionEngine.cancel();
        selectedCategory = LocalSuggestionEngine.Category.ALL;
        suggestionUnbounded = false;
        if (chipSuggestAll != null && !chipSuggestAll.isChecked()) {
            chipSuggestAll.setChecked(true);
        }
        if (!suggestionList.isEmpty()) {
            suggestionList.clear();
            suggestionAdapter.notifyDataSetChanged();
        }
        updateVisibility();
    }

    void updateVisibility() {
        boolean hasQuery = inputEditText != null
                && inputEditText.getVisibility() == View.VISIBLE
                && inputEditText.getText() != null
                && !inputEditText.getText().toString().trim().isEmpty();
        boolean hasResults = !suggestionList.isEmpty();
        boolean showSuggestions = !host.isVoiceMode() && hasQuery
                && (hasResults || selectedCategory != LocalSuggestionEngine.Category.ALL);
        boolean showSeeAll = showSuggestions
                && selectedCategory != LocalSuggestionEngine.Category.ALL
                && !suggestionUnbounded
                && suggestionList.size() >= LocalSuggestionEngine.MAX_CATEGORY_RESULTS;

        if (suggestionsCard != null) {
            suggestionsCard.setVisibility(showSuggestions ? View.VISIBLE : View.GONE);
            if (suggestionsRecyclerView != null) {
                suggestionsRecyclerView.setVisibility(hasResults ? View.VISIBLE : View.GONE);
            }
            if (suggestionsEmptyView != null) {
                suggestionsEmptyView.setVisibility(showSuggestions && !hasResults ? View.VISIBLE : View.GONE);
            }
            if (suggestionsSeeAllFooter != null) {
                suggestionsSeeAllFooter.setVisibility(showSeeAll ? View.VISIBLE : View.GONE);
            }
            if (showSeeAll && btnSuggestionsSeeAll != null) {
                btnSuggestionsSeeAll.setEnabled(true);
                btnSuggestionsSeeAll.setText(seeAllLabelForCategory(selectedCategory));
            }
            if (showSuggestions) {
                suggestionsCard.post(this::adjustSuggestionsCardHeight);
            }
        }
        host.onVisibilityChanged();
    }

    void release() {
        suggestionEngine.shutdown();
    }

    private void setupSuggestionChips() {
        syncSuggestionChipVisibility();
        if (btnSuggestionsSeeAll != null) {
            btnSuggestionsSeeAll.setOnClickListener(v -> {
                if (selectedCategory == LocalSuggestionEngine.Category.ALL || host.isVoiceMode()) {
                    return;
                }
                String text = inputEditText != null && inputEditText.getText() != null
                        ? inputEditText.getText().toString()
                        : "";
                if (text.trim().isEmpty()) {
                    return;
                }
                suggestionUnbounded = true;
                btnSuggestionsSeeAll.setEnabled(false);
                btnSuggestionsSeeAll.setText("Loading...");
                runSuggestionSearch(text, 0L);
            });
        }
        if (suggestionChipGroup == null) {
            return;
        }
        suggestionChipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            int checkedId = checkedIds.isEmpty() ? R.id.chip_suggest_all : checkedIds.get(0);
            LocalSuggestionEngine.Category next = categoryForChipId(checkedId);
            if (next == selectedCategory) {
                return;
            }
            selectedCategory = next;
            suggestionUnbounded = false;
            if (suggestionsRecyclerView != null) {
                suggestionsRecyclerView.scrollToPosition(0);
            }
            String text = inputEditText != null && inputEditText.getText() != null
                    ? inputEditText.getText().toString()
                    : "";
            if (!text.trim().isEmpty() && !host.isVoiceMode()) {
                runSuggestionSearch(text, 0L);
            }
        });
    }

    private void syncSuggestionChipVisibility() {
        SharedPreferences prefs = activity.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        if (chipSuggestApps != null) {
            chipSuggestApps.setVisibility(
                    prefs.getBoolean(ThalamusContract.KEY_INCLUDE_APPS, true) ? View.VISIBLE : View.GONE);
        }
        if (chipSuggestContacts != null) {
            chipSuggestContacts.setVisibility(
                    prefs.getBoolean(ThalamusContract.KEY_INCLUDE_CONTACTS, true) ? View.VISIBLE : View.GONE);
        }
        if (chipSuggestFiles != null) {
            chipSuggestFiles.setVisibility(
                    prefs.getBoolean(ThalamusContract.KEY_INCLUDE_FILES, true) ? View.VISIBLE : View.GONE);
        }
        if (chipSuggestMessages != null) {
            chipSuggestMessages.setVisibility(
                    prefs.getBoolean(ThalamusContract.KEY_INCLUDE_MESSAGES, true) ? View.VISIBLE : View.GONE);
        }
    }

    private LocalSuggestionEngine.Category categoryForChipId(int checkedId) {
        if (checkedId == R.id.chip_suggest_apps) {
            return LocalSuggestionEngine.Category.APPS;
        }
        if (checkedId == R.id.chip_suggest_contacts) {
            return LocalSuggestionEngine.Category.CONTACTS;
        }
        if (checkedId == R.id.chip_suggest_files) {
            return LocalSuggestionEngine.Category.FILES;
        }
        if (checkedId == R.id.chip_suggest_messages) {
            return LocalSuggestionEngine.Category.MESSAGES;
        }
        return LocalSuggestionEngine.Category.ALL;
    }

    private void runSuggestionSearch(String text, long delayMs) {
        syncSuggestionChipVisibility();
        suggestionEngine.searchDebounced(text, selectedCategory, suggestionUnbounded, delayMs, (query, results) -> {
            if (activity.isFinishing() || activity.isDestroyed() || host.isVoiceMode()) {
                return;
            }
            suggestionList.clear();
            suggestionList.addAll(results);
            suggestionAdapter.notifyDataSetChanged();
            updateVisibility();
        });
    }

    private String seeAllLabelForCategory(LocalSuggestionEngine.Category category) {
        switch (category) {
            case APPS:
                return "See all matching apps";
            case CONTACTS:
                return "See all matching contacts";
            case FILES:
                return "See all matching files";
            case MESSAGES:
                return "See all matching messages";
            default:
                return "See all matching results";
        }
    }

    private void adjustSuggestionsCardHeight() {
        if (suggestionsCard == null || suggestionsCard.getVisibility() != View.VISIBLE) {
            return;
        }
        int parentWidth = ((View) suggestionsCard.getParent()).getWidth();
        if (parentWidth <= 0) {
            return;
        }
        int screenHeight = activity.getResources().getDisplayMetrics().heightPixels;
        int marginPx = Math.round(12 * activity.getResources().getDisplayMetrics().density);
        int maxHeight;
        if (contentFrame != null && contentFrame.getHeight() > marginPx) {
            int available = contentFrame.getHeight() - marginPx;
            maxHeight = !host.hasChatMessages()
                    ? available
                    : Math.round(available * 0.70f);
        } else {
            maxHeight = Math.round(screenHeight * 0.55f);
        }

        suggestionsCard.measure(
                View.MeasureSpec.makeMeasureSpec(parentWidth, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(maxHeight + 1, View.MeasureSpec.AT_MOST)
        );
        int desiredHeight = suggestionsCard.getMeasuredHeight();
        int targetHeight = desiredHeight > maxHeight
                ? maxHeight
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        ViewGroup.LayoutParams lp = suggestionsCard.getLayoutParams();
        if (lp.height != targetHeight) {
            lp.height = targetHeight;
            suggestionsCard.setLayoutParams(lp);
        }
    }
}
