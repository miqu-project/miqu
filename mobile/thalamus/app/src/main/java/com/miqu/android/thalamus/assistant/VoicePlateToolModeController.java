package com.miqu.android.thalamus.assistant;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.chip.ChipGroup;
import com.google.android.material.textfield.TextInputEditText;
import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.search.BrowserSearchUrlBuilder;

import java.util.Locale;

/**
 * Manages quick tool-mode chips (Search, Translate, Define, Synonyms, OCR),
 * query prefixing, and browser web search launches for VoicePlateActivity.
 */
final class VoicePlateToolModeController {

    enum ToolMode {
        NONE, SEARCH, TRANSLATE, DEFINE, SYNONYMS, OCR
    }

    interface Host {
        boolean isImageAttached();
        void onToolModeActivated();
    }

    private final Activity activity;
    private final Host host;
    @Nullable private final ChipGroup toolModeChipGroup;
    @Nullable private final TextInputEditText inputEditText;

    private ToolMode activeToolMode = ToolMode.NONE;

    VoicePlateToolModeController(
            @NonNull Activity activity,
            @NonNull Host host,
            @Nullable ChipGroup toolModeChipGroup,
            @Nullable TextInputEditText inputEditText
    ) {
        this.activity = activity;
        this.host = host;
        this.toolModeChipGroup = toolModeChipGroup;
        this.inputEditText = inputEditText;

        setupToolModeChips();
    }

    boolean isToolActive() {
        return activeToolMode != ToolMode.NONE;
    }

    boolean isOcrMode() {
        return activeToolMode == ToolMode.OCR;
    }

    boolean isSearchMode() {
        return activeToolMode == ToolMode.SEARCH;
    }

    String applyActiveToolPrefix(@Nullable String query) {
        if (query == null) {
            return "";
        }
        String trimmed = query.trim();
        if (trimmed.isEmpty() || activeToolMode == ToolMode.NONE) {
            return query;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        switch (activeToolMode) {
            case TRANSLATE:
                if (lower.startsWith("translate ")) {
                    return trimmed;
                }
                return "translate " + trimmed;
            case DEFINE:
                if (lower.startsWith("define ")
                        || lower.startsWith("meaning of ")
                        || lower.startsWith("what is the meaning of ")) {
                    return trimmed;
                }
                return "define " + trimmed;
            case SYNONYMS:
                if (lower.startsWith("synonym")) {
                    return trimmed;
                }
                return "synonyms of " + trimmed;
            default:
                return query;
        }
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

    private void setupToolModeChips() {
        if (toolModeChipGroup == null) {
            return;
        }
        toolModeChipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) {
                activeToolMode = ToolMode.NONE;
            } else {
                int id = checkedIds.get(0);
                if (id == R.id.chip_tool_search) {
                    activeToolMode = ToolMode.SEARCH;
                } else if (id == R.id.chip_tool_translate) {
                    activeToolMode = ToolMode.TRANSLATE;
                } else if (id == R.id.chip_tool_define) {
                    activeToolMode = ToolMode.DEFINE;
                } else if (id == R.id.chip_tool_synonyms) {
                    activeToolMode = ToolMode.SYNONYMS;
                } else if (id == R.id.chip_tool_ocr) {
                    activeToolMode = ToolMode.OCR;
                } else {
                    activeToolMode = ToolMode.NONE;
                }
            }
            if (activeToolMode != ToolMode.NONE) {
                host.onToolModeActivated();
            }
            updateHint();
        });
    }

    private void updateHint() {
        if (inputEditText == null) {
            return;
        }
        switch (activeToolMode) {
            case SEARCH:
                inputEditText.setHint("Search in browser...");
                break;
            case TRANSLATE:
                inputEditText.setHint("Text to translate...");
                break;
            case DEFINE:
                inputEditText.setHint("Word to define...");
                break;
            case SYNONYMS:
                inputEditText.setHint("Word for synonyms...");
                break;
            case OCR:
                inputEditText.setHint(host.isImageAttached()
                        ? "Tap send to extract text..."
                        : "Attach image or tap send for OCR...");
                break;
            default:
                inputEditText.setHint("Ask anything...");
                break;
        }
    }
}
