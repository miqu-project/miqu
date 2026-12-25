package com.miqu.android.thalamus.assistant;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.widget.HorizontalScrollView;
import android.widget.Toast;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.textfield.TextInputEditText;
import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.search.BrowserSearchUrlBuilder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Stateless horizontal tool suggestion strip for VoicePlateActivity.
 * Reorders matching tools to the front as the user types; tapping any item inserts
 * its canonical command prefix straight into the text input.
 */
final class VoicePlateToolModeController {

    private static final class ToolItem {
        final String label;
        final String insertText;
        final String trimmedCommand;
        final boolean isPrefix;
        @DrawableRes final int iconRes;
        final String[] keywords;

        ToolItem(
                @NonNull String label,
                @NonNull String insertText,
                @DrawableRes int iconRes,
                @NonNull String... keywords) {
            this.label = label;
            this.insertText = insertText;
            this.trimmedCommand = insertText.trim().toLowerCase(Locale.ROOT);
            this.isPrefix = insertText.endsWith(" ") || insertText.endsWith("-");
            this.iconRes = iconRes;
            this.keywords = keywords;
        }

        int matchScore(@NonNull String lowerQuery) {
            if (lowerQuery.isEmpty()) {
                return 0;
            }
            String lowerLabel = label.toLowerCase(Locale.ROOT);
            if (trimmedCommand.equals(lowerQuery) || lowerLabel.equals(lowerQuery)) {
                return 100;
            }
            if (trimmedCommand.startsWith(lowerQuery)) {
                return 90;
            }
            if (lowerLabel.startsWith(lowerQuery)) {
                return 80;
            }
            for (String kw : keywords) {
                if (kw.startsWith(lowerQuery)) {
                    return 70;
                }
            }
            if (trimmedCommand.contains(lowerQuery) || lowerLabel.contains(lowerQuery)) {
                return 40;
            }
            for (String kw : keywords) {
                if (kw.contains(lowerQuery)) {
                    return 30;
                }
            }
            return 0;
        }

        boolean matchesPartialOrKeyword(@NonNull String lowerTrimmed) {
            if (lowerTrimmed.isEmpty()) {
                return true;
            }
            if (trimmedCommand.startsWith(lowerTrimmed)
                    || label.toLowerCase(Locale.ROOT).startsWith(lowerTrimmed)) {
                return true;
            }
            for (String kw : keywords) {
                if (kw.startsWith(lowerTrimmed)) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final List<ToolItem> DEFAULT_TOOLS = Arrays.asList(
            new ToolItem("Search", "search ", R.drawable.ic_widget_search, "web", "google", "browse", "lookup"),
            new ToolItem("Translate", "translate ", R.drawable.ic_translate, "lang", "language", "meaning"),
            new ToolItem("Define", "define ", R.drawable.ic_dictionary, "dictionary", "meaning", "word"),
            new ToolItem("Synonyms", "synonyms ", R.drawable.ic_dictionary, "synonym", "similar"),
            new ToolItem("OCR", "ocr", R.drawable.ic_text_extract, "get text", "read text", "extract", "lens", "scan"),
            new ToolItem("Play", "play ", R.drawable.ic_file_audio, "music", "song", "video", "watch", "listen"),
            new ToolItem("Call", "call ", R.drawable.ic_phone, "phone", "dial", "ring"),
            new ToolItem("WhatsApp", "whatsapp ", R.drawable.ic_message, "msg", "message", "text", "wa"),
            new ToolItem("Open", "open ", R.drawable.ic_app, "app", "launch", "start"),
            new ToolItem("Torch On", "torch on", R.drawable.ic_lens, "flashlight", "light on"),
            new ToolItem("Torch Off", "torch off", R.drawable.ic_lens, "flashlight", "light off"),
            new ToolItem("Sunrise", "sunrise", R.drawable.ic_sunrise, "sun rise", "fajr"),
            new ToolItem("Sunset", "sunset", R.drawable.ic_sunset, "sun set", "maghrib"),
            new ToolItem("News", "news", R.drawable.ic_file_text, "briefing", "headlines"),
            new ToolItem("Voice On", "voice on", R.drawable.ic_speaking_person, "speak", "unmute"),
            new ToolItem("Voice Off", "voice off", R.drawable.ic_speaking_person, "mute", "quiet", "silent"),
            new ToolItem("Car Mode On", "car mode on", R.drawable.ic_home, "driving"),
            new ToolItem("Car Mode Off", "car mode off", R.drawable.ic_home, "driving", "exit car"),
            new ToolItem("Clear Chat", "clear chat", R.drawable.ic_close, "reset", "new chat"),
            new ToolItem("Termux", "termux-", R.drawable.ic_settings, "shell", "terminal", "cmd"),
            new ToolItem("Dolphin", "dolphin ", R.drawable.ic_chat_ai, "ollama", "local ai")
    );

    private final Activity activity;
    @Nullable private final HorizontalScrollView scrollView;
    @Nullable private final ChipGroup chipGroup;
    @Nullable private final TextInputEditText inputEditText;
    private final List<Chip> toolChips = new ArrayList<>();
    private final int[] currentOrder = new int[DEFAULT_TOOLS.size()];

    VoicePlateToolModeController(
            @NonNull Activity activity,
            @Nullable HorizontalScrollView scrollView,
            @Nullable ChipGroup chipGroup,
            @Nullable TextInputEditText inputEditText
    ) {
        this.activity = activity;
        this.scrollView = scrollView;
        this.chipGroup = chipGroup;
        this.inputEditText = inputEditText;

        setupChips();
        wireTextWatcher();
    }

    void startWebSearch(@Nullable String query) {
        if (query == null || query.trim().isEmpty()) {
            return;
        }
        String url = BrowserSearchUrlBuilder.build(activity, query);
        if (url == null) {
            Toast.makeText(activity, "Custom search URL is not configured.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, "No browser found to open search.", Toast.LENGTH_SHORT).show();
        }
    }

    private void setupChips() {
        if (chipGroup == null) {
            return;
        }
        chipGroup.removeAllViews();
        toolChips.clear();

        float density = activity.getResources().getDisplayMetrics().density;
        int iconSizePx = Math.round(16 * density);
        int minHeightPx = Math.round(32 * density);
        int cornerRadiusPx = Math.round(16 * density);

        for (int i = 0; i < DEFAULT_TOOLS.size(); i++) {
            final ToolItem item = DEFAULT_TOOLS.get(i);
            Chip chip = new Chip(activity);
            chip.setText(item.label);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            chip.setCheckable(false);
            chip.setClickable(true);
            chip.setChipIconResource(item.iconRes);
            chip.setChipIconSize(iconSizePx);
            chip.setChipIconVisible(true);
            chip.setChipMinHeight(minHeightPx);
            chip.setChipCornerRadius(cornerRadiusPx);
            chip.setEnsureMinTouchTargetSize(false);
            chip.setOnClickListener(v -> applyToolInsert(item));
            chipGroup.addView(chip);
            toolChips.add(chip);
            currentOrder[i] = i;
        }
    }

    private void wireTextWatcher() {
        if (inputEditText == null) {
            return;
        }
        inputEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                reorderForQuery(s != null ? s.toString() : "");
            }
        });
    }

    private void reorderForQuery(@NonNull String rawQuery) {
        if (chipGroup == null || toolChips.isEmpty()) {
            return;
        }
        String lower = rawQuery.trim().toLowerCase(Locale.ROOT);
        int n = DEFAULT_TOOLS.size();
        Integer[] indices = new Integer[n];
        final int[] scores = new int[n];
        for (int i = 0; i < n; i++) {
            indices[i] = i;
            scores[i] = DEFAULT_TOOLS.get(i).matchScore(lower);
        }
        Arrays.sort(indices, (a, b) -> {
            int cmp = Integer.compare(scores[b], scores[a]);
            return cmp != 0 ? cmp : Integer.compare(a, b);
        });

        boolean changed = false;
        for (int i = 0; i < n; i++) {
            if (currentOrder[i] != indices[i]) {
                changed = true;
                break;
            }
        }
        if (!changed) {
            return;
        }
        chipGroup.removeAllViews();
        for (int i = 0; i < n; i++) {
            currentOrder[i] = indices[i];
            chipGroup.addView(toolChips.get(indices[i]));
        }
        if (scrollView != null) {
            scrollView.scrollTo(0, 0);
        }
    }

    private void applyToolInsert(@NonNull ToolItem item) {
        if (inputEditText == null) {
            return;
        }
        String current = inputEditText.getText() != null ? inputEditText.getText().toString() : "";
        String trimmed = current.trim();
        String lowerTrimmed = trimmed.toLowerCase(Locale.ROOT);

        String next;
        if (trimmed.isEmpty() || item.matchesPartialOrKeyword(lowerTrimmed)) {
            next = item.insertText;
        } else if (item.isPrefix) {
            if (lowerTrimmed.startsWith(item.insertText.toLowerCase(Locale.ROOT))) {
                next = current;
            } else {
                next = item.insertText + trimmed;
            }
        } else {
            next = item.insertText;
        }

        inputEditText.setText(next);
        inputEditText.setSelection(next.length());
        inputEditText.requestFocus();
    }
}
