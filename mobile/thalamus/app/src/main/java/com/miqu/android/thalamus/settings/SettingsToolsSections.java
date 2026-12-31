package com.miqu.android.thalamus.settings;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.miqu.android.services.client.MiquServicesClient;
import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.search.MediaStoreFileSearch;
import com.miqu.android.thalamus.textprocessors.define.DictionaryApiClient;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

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
        Context ctx = fragment.requireContext();
        SettingsUiHelper.addSectionHeader(col, "AI Provider", true);
        LinearLayout card = SettingsUiHelper.addCardGroup(col);
        SettingsUiHelper.addRow(
                card,
                R.drawable.ic_chat_ai,
                "Open Miqu Services",
                "AI provider, API keys, local endpoint, and brief answers are now managed in Miqu Services.",
                R.drawable.ic_chevron_right,
                v -> com.miqu.android.services.client.MiquServicesClient.openServicesApp(ctx));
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
                "OCR engine (Miqu Services)",
                "Checking...",
                0,
                v -> MiquServicesClient.openServicesApp(fragment.requireContext()));
        updateTesseractStatus();
    }

    void updateTesseractStatus() {
        if (!fragment.isAdded() || lensTesseractRow == null) return;
        Context ctx = fragment.requireContext().getApplicationContext();
        if (!MiquServicesClient.isInstalled(ctx)) {
            lensTesseractRow.setSummary("Miqu Services not installed");
            lensTesseractRow.setStatusBadge(false);
            return;
        }
        new Thread(() -> {
            MiquServicesClient.OcrConnection conn = new MiquServicesClient.OcrConnection(ctx);
            boolean ready = false;
            String summary = "Tap to open Miqu Services → OCR & Text";
            try {
                ready = conn.isReady(2_500L);
                String status = conn.getStatusSummary(2_500L);
                if (ready) {
                    summary = status.isEmpty()
                            ? "Ready via Miqu Services"
                            : "Ready via Miqu Services (" + status + ")";
                } else {
                    summary = "Language data missing — tap to set up in Miqu Services";
                }
            } catch (Exception e) {
                summary = "Unable to reach Miqu Services OCR";
            } finally {
                conn.close();
            }
            final boolean fReady = ready;
            final String fSummary = summary;
            if (fragment.getActivity() != null) {
                fragment.getActivity().runOnUiThread(() -> {
                    if (!fragment.isAdded() || lensTesseractRow == null) return;
                    lensTesseractRow.setSummary(fSummary);
                    lensTesseractRow.setStatusBadge(fReady);
                });
            }
        }, "ocr-status-check").start();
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
