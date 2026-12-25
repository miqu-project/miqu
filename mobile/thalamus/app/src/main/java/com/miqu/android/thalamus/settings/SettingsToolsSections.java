package com.miqu.android.thalamus.settings;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.TextUtils;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.assistant.vision.TessDataManager;
import com.miqu.android.thalamus.search.MediaStoreFileSearch;
import com.miqu.android.thalamus.textprocessors.define.DictionaryApiClient;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import okhttp3.Call;

/**
 * Builds and refreshes the Search, Web Search, AI Provider, Translation, Definition,
 * and Lens OCR settings sections.
 */
final class SettingsToolsSections {

    private final SettingsFragment fragment;
    private final MediaStoreFileSearch fileIndexer;

    @Nullable private SettingsUiHelper.RowHolder reindexRow;
    @Nullable private SettingsUiHelper.RowHolder clearDefineCacheRow;
    @Nullable private SettingsUiHelper.RowHolder lensTesseractRow;

    SettingsToolsSections(@NonNull SettingsFragment fragment, @NonNull MediaStoreFileSearch fileIndexer) {
        this.fragment = fragment;
        this.fileIndexer = fileIndexer;
    }

    // -------------------------------------------------------------------------
    // Search & Indexing
    // -------------------------------------------------------------------------

    void buildSearchSection(@NonNull LinearLayout col) {
        SharedPreferences prefs = fragment.getPrefs();

        SettingsUiHelper.addSectionHeader(col, "Search Focus", true);
        LinearLayout focusCard = SettingsUiHelper.addCardGroup(col);
        addPrefSwitch(focusCard, prefs, R.drawable.ic_widget_search,
                "Auto-focus when opening app",
                "Open search bar and keyboard immediately when launching from the app icon",
                ThalamusContract.KEY_DIRECT_SEARCH_FOCUS, false);
        SettingsUiHelper.addDivider(focusCard, true);
        addPrefSwitch(focusCard, prefs, R.drawable.ic_keyboard,
                "Auto-focus from home widget",
                "Open search bar and keyboard immediately when tapping the home screen widget",
                ThalamusContract.KEY_WIDGET_DIRECT_SEARCH_FOCUS, true);

        SettingsUiHelper.addSectionHeader(col, "Suggestion Sources", false);
        LinearLayout sourcesCard = SettingsUiHelper.addCardGroup(col);
        addPrefSwitch(sourcesCard, prefs, R.drawable.ic_app,
                "Apps", "Show matching installed apps as you type",
                ThalamusContract.KEY_INCLUDE_APPS, true);
        SettingsUiHelper.addDivider(sourcesCard, true);
        addPrefSwitch(sourcesCard, prefs, R.drawable.ic_contact,
                "Contacts", "Show matching contacts (requires Contacts permission)",
                ThalamusContract.KEY_INCLUDE_CONTACTS, true);
        SettingsUiHelper.addDivider(sourcesCard, true);
        addPrefSwitch(sourcesCard, prefs, R.drawable.ic_file,
                "Device files", "Show matching MediaStore files (requires storage access)",
                ThalamusContract.KEY_INCLUDE_FILES, true);
        SettingsUiHelper.addDivider(sourcesCard, true);
        addPrefSwitch(sourcesCard, prefs, R.drawable.ic_message,
                "SMS messages", "Show matching text messages (requires SMS permission)",
                ThalamusContract.KEY_INCLUDE_MESSAGES, true);

        SettingsUiHelper.addSectionHeader(col, "Device Files", false);
        LinearLayout indexCard = SettingsUiHelper.addCardGroup(col);
        reindexRow = SettingsUiHelper.addRow(indexCard, R.drawable.ic_file,
                "MediaStore file search",
                "Uses Android's system index automatically — no manual scan needed",
                0,
                v -> {
                    if (!fileIndexer.hasStoragePermission()) {
                        fragment.openSection(SettingsActivity.SECTION_PERMISSIONS);
                    }
                });
        updateFileIndexingStatus();
    }

    void updateFileIndexingStatus() {
        if (reindexRow == null) return;
        if (!fileIndexer.hasStoragePermission()) {
            reindexRow.setSummary("Storage access required — tap to go to Permissions");
        } else {
            int count = fileIndexer.getFileCount();
            reindexRow.setSummary(count > 0
                    ? "Live MediaStore files: " + count + " (managed by Android)"
                    : "Uses Android's system MediaStore index");
        }
    }

    // -------------------------------------------------------------------------
    // Web Search
    // -------------------------------------------------------------------------

    void buildWebSearchSection(@NonNull LinearLayout col) {
        SharedPreferences prefs = fragment.getPrefs();
        Context ctx = fragment.requireContext();

        SettingsUiHelper.addSectionHeader(col, "Browser Search", true);
        LinearLayout card = SettingsUiHelper.addCardGroup(col);

        String[] engineLabels = fragment.getResources().getStringArray(R.array.web_search_engines);
        String[] engineValues = fragment.getResources().getStringArray(R.array.web_search_engine_values);
        String saved = prefs.getString(ThalamusContract.KEY_SELECTED_SEARCH_ENGINE_BROWSER, "duck");
        SettingsUiHelper.addSegmentedControl(
                card,
                R.drawable.ic_widget_search,
                "Browser search engine",
                "Used when opening web searches in your default browser",
                engineLabels,
                engineValues,
                saved,
                (val, lbl) -> prefs.edit()
                        .putBoolean(ThalamusContract.KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER, true)
                        .putString(ThalamusContract.KEY_SELECTED_SEARCH_ENGINE_BROWSER, val)
                        .apply());
        SettingsUiHelper.addDivider(card, true);

        boolean useCustom = prefs.getBoolean(ThalamusContract.KEY_CREATE_CUSTOM_LINK_FOR_SEARCH, false);
        final SettingsUiHelper.RowHolder[] urlRow = new SettingsUiHelper.RowHolder[1];
        SettingsUiHelper.addSwitchRow(card, R.drawable.ic_app,
                "Use custom search URL",
                "Override browser search engine with your own URL template",
                useCustom,
                checked -> {
                    prefs.edit().putBoolean(ThalamusContract.KEY_CREATE_CUSTOM_LINK_FOR_SEARCH, checked).apply();
                    if (urlRow[0] != null) {
                        urlRow[0].root.setAlpha(checked ? 1f : 0.5f);
                    }
                    return true;
                });
        SettingsUiHelper.addDivider(card, true);

        String customUrl = prefs.getString(ThalamusContract.KEY_CUSTOM_URL_TEMPLATE, "");
        urlRow[0] = SettingsUiHelper.addRow(card, R.drawable.ic_app,
                "Custom URL template",
                TextUtils.isEmpty(customUrl) ? "Use %query as the search query placeholder" : customUrl,
                R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(ctx,
                        "Custom URL template",
                        "Use %query as the search query placeholder",
                        "URL template",
                        prefs.getString(ThalamusContract.KEY_CUSTOM_URL_TEMPLATE, ""),
                        value -> {
                            String trimmed = value.trim();
                            prefs.edit().putString(ThalamusContract.KEY_CUSTOM_URL_TEMPLATE, trimmed).apply();
                            urlRow[0].setSummary(TextUtils.isEmpty(trimmed)
                                    ? "Use %query as the search query placeholder"
                                    : trimmed);
                        }));
        urlRow[0].root.setAlpha(useCustom ? 1f : 0.5f);
    }

    // -------------------------------------------------------------------------
    // AI Provider
    // -------------------------------------------------------------------------

    void buildAiSection(@NonNull LinearLayout col) {
        SharedPreferences prefs = fragment.getPrefs();
        Context ctx = fragment.requireContext();
        String[] labels = fragment.getResources().getStringArray(R.array.ai_provider_entries);
        String[] values = fragment.getResources().getStringArray(R.array.ai_provider_values);
        String current = prefs.getString(ThalamusContract.KEY_SELECTED_AI_PROVIDER, "");
        int currentIdx = Arrays.asList(values).indexOf(current);
        String currentLabel = currentIdx >= 0 && currentIdx < labels.length
                ? labels[currentIdx]
                : "Not selected";

        SettingsUiHelper.addSectionHeader(col, "AI Provider", true);
        LinearLayout providerCard = SettingsUiHelper.addCardGroup(col);

        final LinearLayout[] keyGroupRef = new LinearLayout[1];
        final SettingsUiHelper.RowHolder[] providerRow = new SettingsUiHelper.RowHolder[1];
        providerRow[0] = SettingsUiHelper.addRow(
                providerCard,
                R.drawable.ic_chat_ai,
                "Default AI provider",
                currentLabel,
                R.drawable.ic_chevron_right,
                v -> {
                    String active = prefs.getString(ThalamusContract.KEY_SELECTED_AI_PROVIDER, "");
                    int idx = Arrays.asList(values).indexOf(active);
                    SettingsUiHelper.showListPickerSheet(
                            ctx,
                            "Default AI provider",
                            labels,
                            idx,
                            position -> {
                                String selectedValue = values[position];
                                prefs.edit().putString(ThalamusContract.KEY_SELECTED_AI_PROVIDER, selectedValue).apply();
                                providerRow[0].setSummary(labels[position]);
                                if (keyGroupRef[0] != null) {
                                    populateAiKeyCard(keyGroupRef[0], selectedValue);
                                }
                            });
                });

        SettingsUiHelper.addSectionHeader(col, "Credentials & Model", false);
        keyGroupRef[0] = SettingsUiHelper.addCardGroup(col);
        populateAiKeyCard(keyGroupRef[0], current);

        SettingsUiHelper.addSectionHeader(col, "Behavior", false);
        LinearLayout behaviorCard = SettingsUiHelper.addCardGroup(col);
        addPrefSwitch(behaviorCard, prefs, R.drawable.ic_chat_ai,
                "Brief AI answers",
                "Appends \"Please answer briefly.\" to AI prompts for faster reading & TTS",
                ThalamusContract.KEY_AI_BRIEF_ANSWERS, true);
    }

    private void populateAiKeyCard(@NonNull LinearLayout cardInner, @Nullable String provider) {
        cardInner.removeAllViews();
        if ("CHAT_GPT".equals(provider)) {
            addAiCredentialRows(cardInner, "OpenAI",
                    ThalamusContract.KEY_API_KEY_CHAT_GPT, "sk-...",
                    ThalamusContract.KEY_MODEL_CHAT_GPT, ThalamusContract.DEFAULT_MODEL_CHAT_GPT,
                    "Leave blank to use default (" + ThalamusContract.DEFAULT_MODEL_CHAT_GPT + ").");
        } else if ("MISTRAL".equals(provider)) {
            addAiCredentialRows(cardInner, "Mistral",
                    ThalamusContract.KEY_API_KEY_MISTRAL, "API key",
                    ThalamusContract.KEY_MODEL_MISTRAL, ThalamusContract.DEFAULT_MODEL_MISTRAL,
                    "Leave blank to use default (" + ThalamusContract.DEFAULT_MODEL_MISTRAL + ").");
        } else if ("GEMINI".equals(provider)) {
            addAiCredentialRows(cardInner, "Gemini",
                    ThalamusContract.KEY_API_KEY_GEMINI, "AIza...",
                    ThalamusContract.KEY_MODEL_GEMINI, ThalamusContract.DEFAULT_MODEL_GEMINI,
                    "Uses Gemini's OpenAI-compatible endpoint. Leave blank for default (" + ThalamusContract.DEFAULT_MODEL_GEMINI + ").");
        } else if ("DEEPSEEK".equals(provider)) {
            addAiCredentialRows(cardInner, "DeepSeek",
                    ThalamusContract.KEY_API_KEY_DEEPSEEK, "sk-...",
                    ThalamusContract.KEY_MODEL_DEEPSEEK, ThalamusContract.DEFAULT_MODEL_DEEPSEEK,
                    "Leave blank to use default (" + ThalamusContract.DEFAULT_MODEL_DEEPSEEK + ").");
        } else if ("LOCAL".equals(provider)) {
            addLocalAiRows(cardInner);
        } else {
            SettingsUiHelper.addRow(cardInner, R.drawable.ic_info,
                    "No provider selected",
                    "Choose OpenAI, Mistral AI, Google Gemini, DeepSeek, or Local / Custom above to configure it",
                    0, null);
        }
    }

    private void addLocalAiRows(@NonNull LinearLayout cardInner) {
        SharedPreferences prefs = fragment.getPrefs();
        Context ctx = fragment.requireContext();

        addDefaultedTextRow(cardInner, prefs, R.drawable.ic_app,
                "Endpoint URL",
                "Local / custom endpoint URL",
                "OpenAI-compatible /v1/chat/completions URL (e.g. Ollama, llama-server, or LM Studio).",
                ThalamusContract.KEY_LOCAL_AI_URL,
                ThalamusContract.DEFAULT_LOCAL_AI_URL);

        SettingsUiHelper.addDivider(cardInner, true);

        String savedModel = prefs.getString(ThalamusContract.KEY_MODEL_LOCAL, "");
        String trimmedModel = savedModel != null ? savedModel.trim() : "";
        final SettingsUiHelper.RowHolder[] modelHolder = new SettingsUiHelper.RowHolder[1];
        modelHolder[0] = SettingsUiHelper.addRow(cardInner, R.drawable.ic_chat_ai,
                "Model (optional)",
                trimmedModel.isEmpty() ? "Server default (not sent)" : trimmedModel,
                R.drawable.ic_pen,
                v -> showLocalModelPickerDialog(ctx, prefs, modelHolder[0]));

        SettingsUiHelper.addDivider(cardInner, true);

        String key = prefs.getString(ThalamusContract.KEY_API_KEY_LOCAL, "");
        final SettingsUiHelper.RowHolder[] keyHolder = new SettingsUiHelper.RowHolder[1];
        keyHolder[0] = SettingsUiHelper.addRow(cardInner, R.drawable.ic_settings,
                "API key (optional)",
                TextUtils.isEmpty(key) ? "Not set (optional for local servers)" : maskSecret(key),
                R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(ctx,
                        "API key (optional)",
                        "Leave blank for local servers that do not require authentication.",
                        "Optional API key",
                        prefs.getString(ThalamusContract.KEY_API_KEY_LOCAL, ""),
                        val -> {
                            String trimmed = val.trim();
                            prefs.edit().putString(ThalamusContract.KEY_API_KEY_LOCAL, trimmed).apply();
                            keyHolder[0].setSummary(TextUtils.isEmpty(trimmed)
                                    ? "Not set (optional for local servers)"
                                    : maskSecret(trimmed));
                        }));
    }

    private static final int MAX_LOCAL_MODEL_HISTORY = 15;

    private void showLocalModelPickerDialog(
            @NonNull Context ctx,
            @NonNull SharedPreferences prefs,
            @NonNull SettingsUiHelper.RowHolder modelHolder) {
        String current = prefs.getString(ThalamusContract.KEY_MODEL_LOCAL, "");
        String currentTrimmed = current != null ? current.trim() : "";
        List<String> history = loadLocalModelHistory(prefs, currentTrimmed);

        if (history.isEmpty()) {
            showLocalModelInputDialog(ctx, prefs, modelHolder, currentTrimmed);
            return;
        }

        CharSequence[] items = new CharSequence[history.size() + 1];
        int checkedItem = history.size();
        for (int i = 0; i < history.size(); i++) {
            String m = history.get(i);
            items[i] = m;
            if (m.equals(currentTrimmed)) {
                checkedItem = i;
            }
        }
        items[history.size()] = "Server default (not sent)";

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(ctx)
                .setTitle("Model (optional)")
                .setSingleChoiceItems(items, checkedItem, (dialog, which) -> {
                    String selected = (which == history.size()) ? "" : history.get(which);
                    saveLocalModelSelection(prefs, modelHolder, selected);
                    dialog.dismiss();
                })
                .setPositiveButton("Add new", (dialog, which) ->
                        showLocalModelInputDialog(ctx, prefs, modelHolder, currentTrimmed))
                .setNeutralButton("Clear history", (dialog, which) -> {
                    prefs.edit().remove(ThalamusContract.KEY_MODEL_LOCAL_HISTORY).apply();
                    Toast.makeText(ctx, "Model history cleared", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null);
        builder.show();
    }

    private void showLocalModelInputDialog(
            @NonNull Context ctx,
            @NonNull SharedPreferences prefs,
            @NonNull SettingsUiHelper.RowHolder modelHolder,
            @NonNull String initialValue) {
        SettingsUiHelper.showTextInputDialog(ctx,
                "Model (optional)",
                "Leave blank to let a single-model server (e.g. llama-server) pick its loaded model, or enter a model name (e.g. qwen2.5:1.5b).",
                "Server default",
                initialValue,
                val -> saveLocalModelSelection(prefs, modelHolder, val.trim()));
    }

    @NonNull
    private List<String> loadLocalModelHistory(@NonNull SharedPreferences prefs, @NonNull String currentTrimmed) {
        String raw = prefs.getString(ThalamusContract.KEY_MODEL_LOCAL_HISTORY, "");
        List<String> list = new ArrayList<>();
        if (raw != null && !raw.isEmpty()) {
            String[] parts = raw.split("\n");
            for (String part : parts) {
                String t = part.trim();
                if (!t.isEmpty() && !list.contains(t)) {
                    list.add(t);
                }
            }
        }
        if (!currentTrimmed.isEmpty() && !list.contains(currentTrimmed)) {
            list.add(0, currentTrimmed);
            prefs.edit().putString(ThalamusContract.KEY_MODEL_LOCAL_HISTORY, TextUtils.join("\n", list)).apply();
        }
        return list;
    }

    private void saveLocalModelSelection(
            @NonNull SharedPreferences prefs,
            @NonNull SettingsUiHelper.RowHolder modelHolder,
            @NonNull String trimmed) {
        SharedPreferences.Editor editor = prefs.edit().putString(ThalamusContract.KEY_MODEL_LOCAL, trimmed);
        if (!trimmed.isEmpty()) {
            List<String> history = loadLocalModelHistory(prefs, "");
            history.remove(trimmed);
            history.add(0, trimmed);
            if (history.size() > MAX_LOCAL_MODEL_HISTORY) {
                history = new ArrayList<>(history.subList(0, MAX_LOCAL_MODEL_HISTORY));
            }
            editor.putString(ThalamusContract.KEY_MODEL_LOCAL_HISTORY, TextUtils.join("\n", history));
        }
        editor.apply();
        modelHolder.setSummary(trimmed.isEmpty() ? "Server default (not sent)" : trimmed);
    }

    private void addAiCredentialRows(
            @NonNull LinearLayout cardInner,
            @NonNull String providerLabel,
            @NonNull String apiKeyPref,
            @NonNull String apiKeyHint,
            @NonNull String modelPref,
            @NonNull String defaultModel,
            @NonNull String modelDialogMessage) {
        SharedPreferences prefs = fragment.getPrefs();
        Context ctx = fragment.requireContext();
        String key = prefs.getString(apiKeyPref, "");
        final SettingsUiHelper.RowHolder[] keyHolder = new SettingsUiHelper.RowHolder[1];
        keyHolder[0] = SettingsUiHelper.addRow(cardInner, R.drawable.ic_settings,
                providerLabel + " API key",
                TextUtils.isEmpty(key) ? "Not set — tap to enter key" : maskSecret(key),
                R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(ctx,
                        providerLabel + " API key", null, apiKeyHint,
                        prefs.getString(apiKeyPref, ""),
                        val -> {
                            String trimmed = val.trim();
                            prefs.edit().putString(apiKeyPref, trimmed).apply();
                            keyHolder[0].setSummary(TextUtils.isEmpty(trimmed)
                                    ? "Not set — tap to enter key"
                                    : maskSecret(trimmed));
                        }));

        SettingsUiHelper.addDivider(cardInner, true);

        String savedModel = prefs.getString(modelPref, "");
        String displayedModel = TextUtils.isEmpty(savedModel != null ? savedModel.trim() : "")
                ? defaultModel + " (default)"
                : savedModel.trim();
        final SettingsUiHelper.RowHolder[] modelHolder = new SettingsUiHelper.RowHolder[1];
        modelHolder[0] = SettingsUiHelper.addRow(cardInner, R.drawable.ic_chat_ai,
                providerLabel + " model",
                displayedModel,
                R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(ctx,
                        providerLabel + " model",
                        modelDialogMessage,
                        defaultModel,
                        prefs.getString(modelPref, ""),
                        val -> {
                            String trimmed = val.trim();
                            prefs.edit().putString(modelPref, trimmed).apply();
                            modelHolder[0].setSummary(trimmed.isEmpty()
                                    ? defaultModel + " (default)"
                                    : trimmed);
                        }));
    }

    // -------------------------------------------------------------------------
    // Translation & Definition
    // -------------------------------------------------------------------------

    void buildTranslationSection(@NonNull LinearLayout col) {
        SharedPreferences prefs = fragment.getPrefs();
        String[] engineLabels = fragment.getResources().getStringArray(R.array.translation_engine_entries);
        String[] engineValues = fragment.getResources().getStringArray(R.array.translation_engine_values);
        String currentEngine = prefs.getString(ThalamusContract.KEY_SAVED_TRANSLATION_ENGINE, "google");

        SettingsUiHelper.addSectionHeader(col, "Engine", true);
        LinearLayout engineCard = SettingsUiHelper.addCardGroup(col);
        SettingsUiHelper.addSegmentedControl(
                engineCard,
                R.drawable.baseline_translate_24,
                "Translation engine",
                "Backend service used for text translation",
                engineLabels,
                engineValues,
                currentEngine,
                (value, label) -> prefs.edit()
                        .putString(ThalamusContract.KEY_SAVED_TRANSLATION_ENGINE, value)
                        .apply());

        SettingsUiHelper.addSectionHeader(col, "Target Language", false);
        LinearLayout langCard = SettingsUiHelper.addCardGroup(col);
        String[] names = fragment.getResources().getStringArray(R.array.language_names);
        String[] codes = fragment.getResources().getStringArray(R.array.language_codes);
        String currentLang = prefs.getString(ThalamusContract.KEY_SAVED_TRANSLATE_TARGET_LANG_NAME, "Assamese");

        final SettingsUiHelper.RowHolder[] langRow = new SettingsUiHelper.RowHolder[1];
        langRow[0] = SettingsUiHelper.addRow(langCard, R.drawable.ic_translate,
                "Default target language",
                currentLang,
                R.drawable.ic_chevron_right,
                v -> {
                    String active = prefs.getString(
                            ThalamusContract.KEY_SAVED_TRANSLATE_TARGET_LANG_NAME, "Assamese");
                    int idx = Arrays.asList(names).indexOf(active);
                    SettingsUiHelper.showListPickerSheet(
                            fragment.requireContext(),
                            "Default target language",
                            names,
                            idx,
                            pos -> {
                                String selectedName = names[pos];
                                SharedPreferences.Editor ed = prefs.edit()
                                        .putString(ThalamusContract.KEY_SAVED_TRANSLATE_TARGET_LANG_NAME, selectedName);
                                if (pos >= 0 && pos < codes.length) {
                                    ed.putString(ThalamusContract.KEY_SAVED_TRANSLATE_TARGET_LANG_CODE, codes[pos]);
                                }
                                ed.apply();
                                langRow[0].setSummary(selectedName);
                            });
                });
    }

    void buildDefineSection(@NonNull LinearLayout col) {
        SharedPreferences prefs = fragment.getPrefs();

        SettingsUiHelper.addSectionHeader(col, "Display Sections", true);
        LinearLayout displayCard = SettingsUiHelper.addCardGroup(col);
        addPrefSwitch(displayCard, prefs, R.drawable.ic_speaking_person,
                "Show phonetics", "Display pronunciation guide when available",
                ThalamusContract.KEY_DEFINE_SHOW_PHONETICS, true);
        SettingsUiHelper.addDivider(displayCard, true);
        addPrefSwitch(displayCard, prefs, R.drawable.ic_dictionary,
                "Show usage examples", "Include example sentences under definitions",
                ThalamusContract.KEY_DEFINE_SHOW_EXAMPLES, true);
        SettingsUiHelper.addDivider(displayCard, true);
        addPrefSwitch(displayCard, prefs, R.drawable.ic_app,
                "Show synonyms", "Display related words for each part of speech",
                ThalamusContract.KEY_DEFINE_SHOW_SYNONYMS, true);

        SettingsUiHelper.addSectionHeader(col, "Storage", false);
        LinearLayout cacheCard = SettingsUiHelper.addCardGroup(col);
        clearDefineCacheRow = SettingsUiHelper.addRow(cacheCard, R.drawable.ic_settings,
                "Clear definition cache",
                "Remove cached word definitions from memory",
                0,
                v -> {
                    if (DictionaryApiClient.getCacheSize() > 0) {
                        DictionaryApiClient.clearCache();
                        Toast.makeText(fragment.requireContext(), "Definition cache cleared", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(fragment.requireContext(), "No cached definitions to clear", Toast.LENGTH_SHORT).show();
                    }
                    updateDefineCacheStatus();
                });
        updateDefineCacheStatus();
    }

    void updateDefineCacheStatus() {
        if (clearDefineCacheRow == null) return;
        int count = DictionaryApiClient.getCacheSize();
        clearDefineCacheRow.setSummary(count > 0
                ? count + (count == 1 ? " cached word" : " cached words") + " — tap to clear"
                : "No cached definitions");
    }

    // -------------------------------------------------------------------------
    // Lens OCR
    // -------------------------------------------------------------------------

    void buildLensSection(@NonNull LinearLayout col) {
        SettingsUiHelper.addSectionHeader(col, "Offline OCR Data", true);
        LinearLayout card = SettingsUiHelper.addCardGroup(col);
        lensTesseractRow = SettingsUiHelper.addRow(card, R.drawable.ic_lens,
                "Tesseract English data",
                "Checking...",
                0,
                v -> showTesseractOptionsDialog());
        updateTesseractStatus();
    }

    void updateTesseractStatus() {
        if (!fragment.isAdded() || lensTesseractRow == null) return;
        boolean installed = TessDataManager.isInstalled(fragment.requireContext());
        lensTesseractRow.setSummary(installed
                ? "Installed (eng.traineddata • " + TessDataManager.getInstalledSizeLabel(fragment.requireContext()) + ")"
                : "Required for offline OCR — tap to download or import");
        lensTesseractRow.setStatusBadge(installed);
    }

    void importTesseractFromUri(@NonNull Uri uri) {
        if (!fragment.isAdded()) return;
        Toast.makeText(fragment.requireContext(), "Importing eng.traineddata...", Toast.LENGTH_SHORT).show();
        TessDataManager.importFromUri(fragment.requireContext(), uri, new TessDataManager.OperationCallback() {
            @Override
            public void onSuccess() {
                if (!fragment.isAdded()) return;
                Toast.makeText(fragment.requireContext(), "Tesseract OCR data installed", Toast.LENGTH_SHORT).show();
                updateTesseractStatus();
            }

            @Override
            public void onError(@NonNull String message) {
                if (!fragment.isAdded()) return;
                Toast.makeText(fragment.requireContext(), message, Toast.LENGTH_LONG).show();
                updateTesseractStatus();
            }
        });
    }

    private void showTesseractOptionsDialog() {
        Context ctx = fragment.requireContext();
        boolean exists = TessDataManager.isInstalled(ctx);
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(ctx)
                .setTitle("Tesseract English OCR")
                .setMessage(exists
                        ? "eng.traineddata (" + TessDataManager.getInstalledSizeLabel(ctx) + ") is installed and ready for offline Lens OCR.\n\nYou can re-download, import a local file, or remove it."
                        : "Lens uses Tesseract for offline text recognition.\n\nDownload eng.traineddata (~4.1 MB) directly or import a local .traineddata file.")
                .setPositiveButton("Download (~4 MB)", (dialog, which) -> startTesseractDownload())
                .setNeutralButton(exists ? "Replace file" : "Import file", (dialog, which) -> fragment.launchTesseractPicker());
        if (exists) {
            builder.setNegativeButton("Remove", (dialog, which) -> {
                if (TessDataManager.deleteTrainedData(ctx)) {
                    Toast.makeText(ctx, "Tesseract data removed", Toast.LENGTH_SHORT).show();
                }
                updateTesseractStatus();
            });
        } else {
            builder.setNegativeButton("Cancel", null);
        }
        builder.show();
    }

    private void startTesseractDownload() {
        if (!fragment.isAdded()) return;
        Context ctx = fragment.requireContext();
        int pad = SettingsUiHelper.dp(ctx, 24);

        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, pad / 2);

        TextView statusText = new TextView(ctx);
        statusText.setText("Connecting...");
        container.addView(statusText);

        LinearProgressIndicator progressBar = new LinearProgressIndicator(ctx);
        progressBar.setIndeterminate(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = pad / 2;
        progressBar.setLayoutParams(lp);
        container.addView(progressBar);

        final Call[] activeCall = new Call[1];
        AlertDialog progressDialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle("Downloading eng.traineddata")
                .setView(container)
                .setCancelable(false)
                .setNegativeButton("Cancel", (d, w) -> {
                    if (activeCall[0] != null) {
                        activeCall[0].cancel();
                    }
                })
                .show();

        activeCall[0] = TessDataManager.downloadEngTrainedData(ctx, new TessDataManager.DownloadCallback() {
            @Override
            public void onProgress(int percent, long downloadedBytes, long totalBytes) {
                if (!fragment.isAdded() || !progressDialog.isShowing()) return;
                if (percent >= 0) {
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(percent);
                    statusText.setText(String.format(Locale.US,
                            "Downloading... %d%% (%.1f / %.1f MB)",
                            percent,
                            downloadedBytes / (1024.0 * 1024.0),
                            totalBytes / (1024.0 * 1024.0)));
                } else {
                    statusText.setText(String.format(Locale.US,
                            "Downloading... %.1f MB", downloadedBytes / (1024.0 * 1024.0)));
                }
            }

            @Override
            public void onSuccess() {
                if (progressDialog.isShowing()) progressDialog.dismiss();
                if (!fragment.isAdded()) return;
                Toast.makeText(fragment.requireContext(), "Tesseract OCR data installed", Toast.LENGTH_SHORT).show();
                updateTesseractStatus();
            }

            @Override
            public void onError(@NonNull String message) {
                if (progressDialog.isShowing()) progressDialog.dismiss();
                if (!fragment.isAdded()) return;
                Toast.makeText(fragment.requireContext(), message, Toast.LENGTH_LONG).show();
                updateTesseractStatus();
            }
        });
    }

    // -------------------------------------------------------------------------
    // Shared Row Helpers
    // -------------------------------------------------------------------------

    private static void addPrefSwitch(
            @NonNull LinearLayout card,
            @NonNull SharedPreferences prefs,
            int iconRes,
            @NonNull String title,
            @NonNull String summary,
            @NonNull String prefKey,
            boolean defaultValue) {
        SettingsUiHelper.addSwitchRow(card, iconRes, title, summary,
                prefs.getBoolean(prefKey, defaultValue),
                newValue -> {
                    prefs.edit().putBoolean(prefKey, newValue).apply();
                    return true;
                });
    }

    private void addDefaultedTextRow(
            @NonNull LinearLayout card,
            @NonNull SharedPreferences prefs,
            int iconRes,
            @NonNull String title,
            @NonNull String dialogTitle,
            @NonNull String dialogMessage,
            @NonNull String prefKey,
            @NonNull String defaultValue) {
        final SettingsUiHelper.RowHolder[] holder = new SettingsUiHelper.RowHolder[1];
        holder[0] = SettingsUiHelper.addRow(card, iconRes, title,
                prefs.getString(prefKey, defaultValue),
                R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(fragment.requireContext(),
                        dialogTitle, dialogMessage, defaultValue,
                        prefs.getString(prefKey, defaultValue),
                        val -> {
                            String trimmed = val.trim();
                            String saved = trimmed.isEmpty() ? defaultValue : trimmed;
                            prefs.edit().putString(prefKey, saved).apply();
                            holder[0].setSummary(saved);
                        }));
    }

    private static String maskSecret(@NonNull String value) {
        if (value.length() <= 8) return "••••••••";
        return value.substring(0, 4) + "••••" + value.substring(value.length() - 4);
    }
}
