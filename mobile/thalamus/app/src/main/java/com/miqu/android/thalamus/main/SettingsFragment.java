package com.miqu.android.thalamus.main;

import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.assistant.VoiceModePreferenceManager;
import com.miqu.android.thalamus.assistant.VoicePlateActivity;
import com.miqu.android.thalamus.assistant.vision.TessDataManager;
import com.miqu.android.thalamus.textprocessors.define.DictionaryApiClient;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Pure Material 3 multi-screen settings fragment backed directly by {@link SharedPreferences}.
 */
public class SettingsFragment extends Fragment {

    private static final String SETTINGS_PREFS_NAME = com.miqu.android.thalamus.ThalamusContract.PREFS_SETTINGS;

    private static final String KEY_DIRECT_SEARCH_FOCUS = com.miqu.android.thalamus.ThalamusContract.KEY_DIRECT_SEARCH_FOCUS;
    private static final String KEY_WIDGET_DIRECT_SEARCH_FOCUS = com.miqu.android.thalamus.ThalamusContract.KEY_WIDGET_DIRECT_SEARCH_FOCUS;
    private static final String KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER = com.miqu.android.thalamus.ThalamusContract.KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER;
    private static final String KEY_CREATE_CUSTOM_LINK_FOR_SEARCH = com.miqu.android.thalamus.ThalamusContract.KEY_CREATE_CUSTOM_LINK_FOR_SEARCH;
    private static final String KEY_SELECTED_SEARCH_ENGINE_BROWSER = com.miqu.android.thalamus.ThalamusContract.KEY_SELECTED_SEARCH_ENGINE_BROWSER;
    private static final String KEY_API_KEY = com.miqu.android.thalamus.ThalamusContract.KEY_API_KEY;
    private static final String KEY_ENGINE_KEY = com.miqu.android.thalamus.ThalamusContract.KEY_ENGINE_KEY;
    private static final String KEY_CUSTOM_URL_TEMPLATE = com.miqu.android.thalamus.ThalamusContract.KEY_CUSTOM_URL_TEMPLATE;
    private static final String KEY_SELECTED_AI_PROVIDER = com.miqu.android.thalamus.ThalamusContract.KEY_SELECTED_AI_PROVIDER;
    private static final String KEY_API_KEY_CHAT_GPT = com.miqu.android.thalamus.ThalamusContract.KEY_API_KEY_CHAT_GPT;
    private static final String KEY_API_KEY_MISTRAL = com.miqu.android.thalamus.ThalamusContract.KEY_API_KEY_MISTRAL;
    private static final String KEY_SAVED_TRANSLATION_ENGINE = com.miqu.android.thalamus.ThalamusContract.KEY_SAVED_TRANSLATION_ENGINE;
    private static final String KEY_SAVED_TRANSLATE_TARGET_LANG_NAME = com.miqu.android.thalamus.ThalamusContract.KEY_SAVED_TRANSLATE_TARGET_LANG_NAME;
    private static final String KEY_SAVED_TRANSLATE_TARGET_LANG_CODE = com.miqu.android.thalamus.ThalamusContract.KEY_SAVED_TRANSLATE_TARGET_LANG_CODE;
    private static final String KEY_DEFINE_SHOW_PHONETICS = com.miqu.android.thalamus.ThalamusContract.KEY_DEFINE_SHOW_PHONETICS;
    private static final String KEY_DEFINE_SHOW_EXAMPLES = com.miqu.android.thalamus.ThalamusContract.KEY_DEFINE_SHOW_EXAMPLES;
    private static final String KEY_DEFINE_SHOW_SYNONYMS = com.miqu.android.thalamus.ThalamusContract.KEY_DEFINE_SHOW_SYNONYMS;

    private MediaStoreFileSearch fileIndexer;
    private String currentSection;
    private ActivityResultLauncher<Intent> tesseractPickerLauncher;
    private ActivityResultLauncher<Intent> allFilesPermissionLauncher;
    private ActivityResultLauncher<String> readStoragePermissionLauncher;
    private ActivityResultLauncher<String[]> runtimePermissionLauncher;
    private String lastRequestedPermission;
    private boolean pendingEnableGpsAfterPermission;

    // Live-refreshable row holders
    private SettingsUiHelper.RowHolder rootAssistantRow, rootPermissionsRow, rootLocationRow,
            rootSearchRow, rootWebRow, rootAiRow, rootTranslateRow, rootDefineRow, rootLensRow;
    private SettingsUiHelper.RowHolder reindexRow;
    private SettingsUiHelper.RowHolder clearDefineCacheRow;
    private SettingsUiHelper.RowHolder lensTesseractRow;

    private SettingsUiHelper.HeroCard assistantHero;
    private SettingsUiHelper.RowHolder assistantDefaultRow, assistantHandsFreeRow, assistantWebSearchRow, assistantVoiceCmdRow;

    private SettingsUiHelper.HeroCard permissionsHero;
    private SettingsUiHelper.RowHolder permAllFilesRow, permMicRow, permCameraRow, permContactsRow,
            permSmsRow, permPhoneRow, permLocationRow, permNotifRow, permTermuxRow;

    private SettingsUiHelper.HeroCard locationHero;
    private SettingsUiHelper.SwitchHolder locationGpsSwitch;
    private SettingsUiHelper.RowHolder locationGpsPermRow, locationLatRow, locationLonRow, locationTzRow;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Bundle args = getArguments();
        currentSection = args != null ? args.getString(SettingsActivity.EXTRA_SECTION) : null;
        fileIndexer = new MediaStoreFileSearch(requireContext());

        tesseractPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                        Uri uri = result.getData().getData();
                        if (uri != null) {
                            copyTesseractFileToAppDirectory(uri);
                        }
                    }
                });
        allFilesPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> refreshPermissionScreens());
        readStoragePermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> refreshPermissionScreens());
        runtimePermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                results -> {
                    if (lastRequestedPermission != null
                            && ContextCompat.checkSelfPermission(requireContext(), lastRequestedPermission)
                                    != PackageManager.PERMISSION_GRANTED
                            && !shouldShowRequestPermissionRationale(lastRequestedPermission)) {
                        showOpenAppInfoDialog("Permission denied",
                                "This permission was denied permanently. Open App Info → Permissions to enable it.");
                    }
                    lastRequestedPermission = null;
                    refreshPermissionScreens();
                });
    }

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        LinearLayout column = new LinearLayout(requireContext());
        View root = SettingsUiHelper.createRootScroll(requireContext(), column);

        if (SettingsActivity.SECTION_SEARCH.equals(currentSection)) {
            buildSearchSection(column);
        } else if (SettingsActivity.SECTION_WEB_SEARCH.equals(currentSection)) {
            buildWebSearchSection(column);
        } else if (SettingsActivity.SECTION_AI.equals(currentSection)) {
            buildAiSection(column);
        } else if (SettingsActivity.SECTION_TRANSLATE.equals(currentSection)) {
            buildTranslationSection(column);
        } else if (SettingsActivity.SECTION_DEFINE.equals(currentSection)) {
            buildDefineSection(column);
        } else if (SettingsActivity.SECTION_LENS.equals(currentSection)) {
            buildLensSection(column);
        } else if (SettingsActivity.SECTION_ASSISTANT.equals(currentSection)) {
            buildAssistantSection(column);
        } else if (SettingsActivity.SECTION_PERMISSIONS.equals(currentSection)) {
            buildPermissionsSection(column);
        } else if (SettingsActivity.SECTION_LOCATION.equals(currentSection)) {
            buildLocationSection(column);
        } else {
            buildRootDirectory(column);
        }
        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshCurrentSection();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (fileIndexer != null) {
            fileIndexer.close();
        }
    }

    private void refreshCurrentSection() {
        if (!isAdded()) return;
        if (currentSection == null) {
            updateRootSummaries();
        } else if (SettingsActivity.SECTION_SEARCH.equals(currentSection)) {
            updateFileIndexingStatus();
        } else if (SettingsActivity.SECTION_DEFINE.equals(currentSection)) {
            updateDefineCacheStatus();
        } else if (SettingsActivity.SECTION_LENS.equals(currentSection)) {
            updateTesseractStatus();
        } else if (SettingsActivity.SECTION_ASSISTANT.equals(currentSection)) {
            updateAssistantStatuses();
        } else if (SettingsActivity.SECTION_PERMISSIONS.equals(currentSection)) {
            updatePermissionsStatuses();
        } else if (SettingsActivity.SECTION_LOCATION.equals(currentSection)) {
            updateLocationPreferencesStatus();
        }
    }

    private void openSection(@NonNull String section) {
        if (getActivity() instanceof SettingsActivity) {
            ((SettingsActivity) getActivity()).openSection(section);
        }
    }

    // -------------------------------------------------------------------------
    // Root Directory
    // -------------------------------------------------------------------------

    private void buildRootDirectory(@NonNull LinearLayout col) {
        SettingsUiHelper.addSectionHeader(col, "System & Permissions", true);
        LinearLayout sysCard = SettingsUiHelper.addCardGroup(col);
        rootAssistantRow = SettingsUiHelper.addRow(sysCard, R.drawable.ic_assistant,
                "Assistant & Headset", "Default assistant and headset voice triggers",
                R.drawable.ic_chevron_right, v -> openSection(SettingsActivity.SECTION_ASSISTANT));
        SettingsUiHelper.addDivider(sysCard, true);
        rootPermissionsRow = SettingsUiHelper.addRow(sysCard, R.drawable.ic_settings,
                "Permissions", "Manage storage, microphone, camera, contacts, and more",
                R.drawable.ic_chevron_right, v -> openSection(SettingsActivity.SECTION_PERMISSIONS));
        SettingsUiHelper.addDivider(sysCard, true);
        rootLocationRow = SettingsUiHelper.addRow(sysCard, R.drawable.ic_location,
                "Location & Sun Times", "Sunrise/sunset coordinates, GPS permission, time zone",
                R.drawable.ic_chevron_right, v -> openSection(SettingsActivity.SECTION_LOCATION));

        SettingsUiHelper.addSectionHeader(col, "Search & AI", false);
        LinearLayout searchCard = SettingsUiHelper.addCardGroup(col);
        rootSearchRow = SettingsUiHelper.addRow(searchCard, R.drawable.ic_filter,
                "Search", "Direct focus and MediaStore file search",
                R.drawable.ic_chevron_right, v -> openSection(SettingsActivity.SECTION_SEARCH));
        SettingsUiHelper.addDivider(searchCard, true);
        rootWebRow = SettingsUiHelper.addRow(searchCard, R.drawable.ic_app,
                "Web Search", "Search mode, engine, custom URL",
                R.drawable.ic_chevron_right, v -> openSection(SettingsActivity.SECTION_WEB_SEARCH));
        SettingsUiHelper.addDivider(searchCard, true);
        rootAiRow = SettingsUiHelper.addRow(searchCard, R.drawable.ic_chat_ai,
                "AI Provider", "Default provider, API keys",
                R.drawable.ic_chevron_right, v -> openSection(SettingsActivity.SECTION_AI));

        SettingsUiHelper.addSectionHeader(col, "Tools & Content", false);
        LinearLayout toolsCard = SettingsUiHelper.addCardGroup(col);
        rootTranslateRow = SettingsUiHelper.addRow(toolsCard, R.drawable.baseline_translate_24,
                "Translation", "Translation engine, default language",
                R.drawable.ic_chevron_right, v -> openSection(SettingsActivity.SECTION_TRANSLATE));
        SettingsUiHelper.addDivider(toolsCard, true);
        rootDefineRow = SettingsUiHelper.addRow(toolsCard, R.drawable.ic_dictionary,
                "Definition Settings", "Phonetics, examples, synonyms, cache",
                R.drawable.ic_chevron_right, v -> openSection(SettingsActivity.SECTION_DEFINE));
        SettingsUiHelper.addDivider(toolsCard, true);
        rootLensRow = SettingsUiHelper.addRow(toolsCard, R.drawable.ic_lens,
                "Lens Settings", "Tesseract offline OCR data",
                R.drawable.ic_chevron_right, v -> openSection(SettingsActivity.SECTION_LENS));

        updateRootSummaries();
    }

    private void updateRootSummaries() {
        SharedPreferences prefs = getPrefs();
        if (rootAssistantRow != null) {
            int done = (isDefaultAssistant(requireContext()) ? 1 : 0)
                    + (isActionDefaultMiqu(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE) ? 1 : 0)
                    + (isActionDefaultMiqu(Intent.ACTION_VOICE_COMMAND) ? 1 : 0)
                    + (isActionDefaultMiqu(RecognizerIntent.ACTION_WEB_SEARCH) ? 1 : 0);
            rootAssistantRow.setSummary(done == 4
                    ? "All 4 defaults configured ✓"
                    : done + " of 4 defaults configured");
        }
        if (rootPermissionsRow != null) {
            int[] counts = countGrantedPermissions();
            rootPermissionsRow.setSummary(counts[0] == counts[1]
                    ? "All " + counts[1] + " permissions granted ✓"
                    : counts[0] + " of " + counts[1] + " permissions granted");
        }
        if (rootLocationRow != null) {
            LocationFeatureHelper.ResolvedLocation resolved =
                    LocationFeatureHelper.resolveLocation(requireContext());
            String tz = LocationFeatureHelper.resolveTimeZoneId(requireContext());
            if (resolved != null) {
                rootLocationRow.setSummary(String.format(Locale.US,
                        "%s (%.2f, %.2f) • %s",
                        resolved.source, resolved.latitude, resolved.longitude, tz));
            } else if (prefs.getBoolean(LocationFeatureHelper.KEY_USE_GPS_LOCATION, false)) {
                rootLocationRow.setSummary("GPS enabled (waiting for fix or permission) • " + tz);
            } else {
                rootLocationRow.setSummary("Not configured — sunrise/sunset needs coordinates or GPS");
            }
        }
        if (rootSearchRow != null && fileIndexer != null) {
            int count = fileIndexer.getFileCount();
            rootSearchRow.setSummary(count > 0
                    ? "MediaStore files: " + count
                    : "Direct focus and MediaStore file search");
        }
        if (rootWebRow != null) {
            boolean inChatReady = com.miqu.android.thalamus.websearch.GoogleCustomSearchClient
                    .isConfigured(requireContext());
            boolean useCustom = prefs.getBoolean(KEY_CREATE_CUSTOM_LINK_FOR_SEARCH, false);
            String engine = useCustom
                    ? "Custom URL"
                    : prefs.getString(KEY_SELECTED_SEARCH_ENGINE_BROWSER, "duck");
            rootWebRow.setSummary(inChatReady
                    ? "In-chat (preferred) • Fallback: " + engine
                    : "Browser • " + engine);
        }
        if (rootAiRow != null) {
            String provider = prefs.getString(KEY_SELECTED_AI_PROVIDER, "");
            rootAiRow.setSummary(!TextUtils.isEmpty(provider)
                    ? "Provider: " + provider
                    : "Default provider, API keys");
        }
        if (rootTranslateRow != null) {
            String engine = prefs.getString(KEY_SAVED_TRANSLATION_ENGINE, "google");
            String lang = prefs.getString(KEY_SAVED_TRANSLATE_TARGET_LANG_NAME, "Assamese");
            rootTranslateRow.setSummary(engine + " • " + lang);
        }
        if (rootDefineRow != null) {
            boolean phonetics = prefs.getBoolean(KEY_DEFINE_SHOW_PHONETICS, true);
            boolean examples = prefs.getBoolean(KEY_DEFINE_SHOW_EXAMPLES, true);
            boolean synonyms = prefs.getBoolean(KEY_DEFINE_SHOW_SYNONYMS, true);
            int enabledCount = (phonetics ? 1 : 0) + (examples ? 1 : 0) + (synonyms ? 1 : 0);
            rootDefineRow.setSummary(enabledCount + " of 3 display sections enabled");
        }
        if (rootLensRow != null) {
            rootLensRow.setSummary(tessDataExists()
                    ? "Tesseract OCR ready ✓"
                    : "Offline OCR setup required");
        }
    }

    // -------------------------------------------------------------------------
    // Search & Indexing
    // -------------------------------------------------------------------------

    private void buildSearchSection(@NonNull LinearLayout col) {
        SharedPreferences prefs = getPrefs();

        SettingsUiHelper.addSectionHeader(col, "Search Focus", true);
        LinearLayout focusCard = SettingsUiHelper.addCardGroup(col);
        SettingsUiHelper.addSwitchRow(focusCard, R.drawable.ic_widget_search,
                "Auto-focus when opening app",
                "Open search bar and keyboard immediately when launching from the app icon",
                prefs.getBoolean(KEY_DIRECT_SEARCH_FOCUS, false),
                newValue -> {
                    prefs.edit().putBoolean(KEY_DIRECT_SEARCH_FOCUS, newValue).apply();
                    return true;
                });
        SettingsUiHelper.addDivider(focusCard, true);
        SettingsUiHelper.addSwitchRow(focusCard, R.drawable.ic_keyboard,
                "Auto-focus from home widget",
                "Open search bar and keyboard immediately when tapping the home screen widget",
                prefs.getBoolean(KEY_WIDGET_DIRECT_SEARCH_FOCUS, true),
                newValue -> {
                    prefs.edit().putBoolean(KEY_WIDGET_DIRECT_SEARCH_FOCUS, newValue).apply();
                    return true;
                });

        SettingsUiHelper.addSectionHeader(col, "Suggestion Sources", false);
        LinearLayout sourcesCard = SettingsUiHelper.addCardGroup(col);
        SettingsUiHelper.addSwitchRow(sourcesCard, R.drawable.ic_app,
                "Apps",
                "Show matching installed apps as you type",
                prefs.getBoolean(ThalamusContract.KEY_INCLUDE_APPS, true),
                newValue -> {
                    prefs.edit().putBoolean(ThalamusContract.KEY_INCLUDE_APPS, newValue).apply();
                    return true;
                });
        SettingsUiHelper.addDivider(sourcesCard, true);
        SettingsUiHelper.addSwitchRow(sourcesCard, R.drawable.ic_contact,
                "Contacts",
                "Show matching contacts (requires Contacts permission)",
                prefs.getBoolean(ThalamusContract.KEY_INCLUDE_CONTACTS, true),
                newValue -> {
                    prefs.edit().putBoolean(ThalamusContract.KEY_INCLUDE_CONTACTS, newValue).apply();
                    return true;
                });
        SettingsUiHelper.addDivider(sourcesCard, true);
        SettingsUiHelper.addSwitchRow(sourcesCard, R.drawable.ic_file,
                "Device files",
                "Show matching MediaStore files (requires storage access)",
                prefs.getBoolean(ThalamusContract.KEY_INCLUDE_FILES, true),
                newValue -> {
                    prefs.edit().putBoolean(ThalamusContract.KEY_INCLUDE_FILES, newValue).apply();
                    return true;
                });
        SettingsUiHelper.addDivider(sourcesCard, true);
        SettingsUiHelper.addSwitchRow(sourcesCard, R.drawable.ic_message,
                "SMS messages",
                "Show matching text messages (requires SMS permission)",
                prefs.getBoolean(ThalamusContract.KEY_INCLUDE_MESSAGES, true),
                newValue -> {
                    prefs.edit().putBoolean(ThalamusContract.KEY_INCLUDE_MESSAGES, newValue).apply();
                    return true;
                });

        SettingsUiHelper.addSectionHeader(col, "Device Files", false);
        LinearLayout indexCard = SettingsUiHelper.addCardGroup(col);
        reindexRow = SettingsUiHelper.addRow(indexCard, R.drawable.ic_file,
                "MediaStore file search",
                "Uses Android's system index automatically — no manual scan needed",
                0,
                v -> {
                    if (!fileIndexer.hasStoragePermission()) {
                        openSection(SettingsActivity.SECTION_PERMISSIONS);
                    }
                });
        updateFileIndexingStatus();
    }

    private void updateFileIndexingStatus() {
        if (fileIndexer == null || reindexRow == null) return;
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

    private void buildWebSearchSection(@NonNull LinearLayout col) {
        SharedPreferences prefs = getPrefs();

        SettingsUiHelper.addSectionHeader(col, "In-Chat Search (Preferred)", true);
        LinearLayout apiCard = SettingsUiHelper.addCardGroup(col);

        android.widget.TextView note = new android.widget.TextView(requireContext());
        note.setText("If you set up both keys below, Thalamus will prefer answering with search results directly in chat (with a More button for extra pages). If left blank, searches open in your default browser.");
        note.setTextSize(13f);
        note.setLineSpacing(0f, 1.25f);
        note.setPadding(
                SettingsUiHelper.dp(requireContext(), 16),
                SettingsUiHelper.dp(requireContext(), 14),
                SettingsUiHelper.dp(requireContext(), 16),
                SettingsUiHelper.dp(requireContext(), 10));
        note.setTextColor(com.google.android.material.color.MaterialColors.getColor(
                requireContext(), com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666));
        apiCard.addView(note);
        SettingsUiHelper.addDivider(apiCard, false);

        String apiKey = prefs.getString(KEY_API_KEY, "");
        String engineId = prefs.getString(KEY_ENGINE_KEY, "");
        final SettingsUiHelper.RowHolder[] apiRow = new SettingsUiHelper.RowHolder[1];
        apiRow[0] = SettingsUiHelper.addRow(apiCard, R.drawable.ic_settings,
                "Google Custom Search API key",
                TextUtils.isEmpty(apiKey) ? "Not set (in-chat search disabled)" : maskSecret(apiKey),
                R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(requireContext(),
                        "Google Custom Search API key",
                        "When both API key and Search Engine ID are set, Thalamus prefers replying in chat.",
                        "API key",
                        prefs.getString(KEY_API_KEY, ""),
                        value -> {
                            String trimmed = value.trim();
                            prefs.edit().putString(KEY_API_KEY, trimmed).apply();
                            apiRow[0].setSummary(TextUtils.isEmpty(trimmed)
                                    ? "Not set (in-chat search disabled)"
                                    : maskSecret(trimmed));
                        }));
        SettingsUiHelper.addDivider(apiCard, true);

        final SettingsUiHelper.RowHolder[] idRow = new SettingsUiHelper.RowHolder[1];
        idRow[0] = SettingsUiHelper.addRow(apiCard, R.drawable.ic_filter,
                "Search Engine ID (cx)",
                TextUtils.isEmpty(engineId) ? "Not set" : engineId,
                R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(requireContext(),
                        "Search Engine ID (cx)",
                        "Required along with the API key for inline Google search results.",
                        "Search Engine ID",
                        prefs.getString(KEY_ENGINE_KEY, ""),
                        value -> {
                            String trimmed = value.trim();
                            prefs.edit().putString(KEY_ENGINE_KEY, trimmed).apply();
                            idRow[0].setSummary(TextUtils.isEmpty(trimmed) ? "Not set" : trimmed);
                        }));

        SettingsUiHelper.addSectionHeader(col, "Browser Fallback", false);
        LinearLayout fallbackCard = SettingsUiHelper.addCardGroup(col);

        String[] engineLabels = getResources().getStringArray(R.array.web_search_engines);
        String[] engineValues = getResources().getStringArray(R.array.web_search_engine_values);
        String saved = prefs.getString(KEY_SELECTED_SEARCH_ENGINE_BROWSER, "duck");
        SettingsUiHelper.addSegmentedControl(
                fallbackCard,
                R.drawable.ic_widget_search,
                "Browser search engine",
                "Used when opening web searches in your default browser",
                engineLabels,
                engineValues,
                saved,
                (val, lbl) -> prefs.edit()
                        .putBoolean(KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER, true)
                        .putString(KEY_SELECTED_SEARCH_ENGINE_BROWSER, val)
                        .apply());
        SettingsUiHelper.addDivider(fallbackCard, true);

        boolean useCustom = prefs.getBoolean(KEY_CREATE_CUSTOM_LINK_FOR_SEARCH, false);
        final SettingsUiHelper.RowHolder[] urlRow = new SettingsUiHelper.RowHolder[1];
        SettingsUiHelper.addSwitchRow(
                fallbackCard,
                R.drawable.ic_app,
                "Use custom search URL",
                "Override browser search engine with your own URL template",
                useCustom,
                checked -> {
                    prefs.edit().putBoolean(KEY_CREATE_CUSTOM_LINK_FOR_SEARCH, checked).apply();
                    if (urlRow[0] != null) {
                        urlRow[0].root.setAlpha(checked ? 1f : 0.5f);
                    }
                    return true;
                });
        SettingsUiHelper.addDivider(fallbackCard, true);

        String customUrl = prefs.getString(KEY_CUSTOM_URL_TEMPLATE, "");
        urlRow[0] = SettingsUiHelper.addRow(fallbackCard, R.drawable.ic_app,
                "Custom URL template",
                TextUtils.isEmpty(customUrl) ? "Use %query as the search query placeholder" : customUrl,
                R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(requireContext(),
                        "Custom URL template",
                        "Use %query as the search query placeholder",
                        "URL template",
                        prefs.getString(KEY_CUSTOM_URL_TEMPLATE, ""),
                        value -> {
                            String trimmed = value.trim();
                            prefs.edit().putString(KEY_CUSTOM_URL_TEMPLATE, trimmed).apply();
                            urlRow[0].setSummary(TextUtils.isEmpty(trimmed)
                                    ? "Use %query as the search query placeholder"
                                    : trimmed);
                        }));
        urlRow[0].root.setAlpha(useCustom ? 1f : 0.5f);
    }

    // -------------------------------------------------------------------------
    // AI Provider
    // -------------------------------------------------------------------------

    private void buildAiSection(@NonNull LinearLayout col) {
        SharedPreferences prefs = getPrefs();
        String[] labels = getResources().getStringArray(R.array.ai_provider_entries);
        String[] values = getResources().getStringArray(R.array.ai_provider_values);
        String current = prefs.getString(KEY_SELECTED_AI_PROVIDER, "");

        SettingsUiHelper.addSectionHeader(col, "AI Provider", true);
        LinearLayout providerCard = SettingsUiHelper.addCardGroup(col);

        final LinearLayout[] keyGroupRef = new LinearLayout[1];
        SettingsUiHelper.addSegmentedControl(
                providerCard,
                R.drawable.ic_chat_ai,
                "Default AI provider",
                "Select which AI model handles chat and assistant prompts",
                labels,
                values,
                current,
                (value, label) -> {
                    prefs.edit().putString(KEY_SELECTED_AI_PROVIDER, value).apply();
                    if (keyGroupRef[0] != null) {
                        populateAiKeyCard(keyGroupRef[0], value);
                    }
                });

        SettingsUiHelper.addSectionHeader(col, "Credentials", false);
        keyGroupRef[0] = SettingsUiHelper.addCardGroup(col);
        populateAiKeyCard(keyGroupRef[0], current);

        SettingsUiHelper.addSectionHeader(col, "Behavior", false);
        LinearLayout behaviorCard = SettingsUiHelper.addCardGroup(col);
        SettingsUiHelper.addSwitchRow(behaviorCard, R.drawable.ic_chat_ai,
                "Brief AI answers",
                "Appends \"Please answer briefly.\" to cloud AI prompts for faster reading & TTS",
                prefs.getBoolean(ThalamusContract.KEY_AI_BRIEF_ANSWERS, true),
                newVal -> {
                    prefs.edit().putBoolean(ThalamusContract.KEY_AI_BRIEF_ANSWERS, newVal).apply();
                    return true;
                });

        SettingsUiHelper.addSectionHeader(col, "Local AI (Ollama)", false);
        LinearLayout ollamaCard = SettingsUiHelper.addCardGroup(col);
        String currentOllamaUrl = prefs.getString(ThalamusContract.KEY_OLLAMA_URL, ThalamusContract.DEFAULT_OLLAMA_URL);
        final SettingsUiHelper.RowHolder[] ollamaUrlRow = new SettingsUiHelper.RowHolder[1];
        ollamaUrlRow[0] = SettingsUiHelper.addRow(ollamaCard, R.drawable.ic_app,
                "Endpoint URL",
                currentOllamaUrl,
                R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(requireContext(),
                        "Ollama endpoint URL",
                        "Used by the \"dolphin\" command for local streaming AI.",
                        ThalamusContract.DEFAULT_OLLAMA_URL,
                        prefs.getString(ThalamusContract.KEY_OLLAMA_URL, ThalamusContract.DEFAULT_OLLAMA_URL),
                        val -> {
                            String trimmed = val.trim();
                            String saved = trimmed.isEmpty() ? ThalamusContract.DEFAULT_OLLAMA_URL : trimmed;
                            prefs.edit().putString(ThalamusContract.KEY_OLLAMA_URL, saved).apply();
                            ollamaUrlRow[0].setSummary(saved);
                        }));
        SettingsUiHelper.addDivider(ollamaCard, true);
        String currentOllamaModel = prefs.getString(ThalamusContract.KEY_OLLAMA_MODEL, ThalamusContract.DEFAULT_OLLAMA_MODEL);
        final SettingsUiHelper.RowHolder[] ollamaModelRow = new SettingsUiHelper.RowHolder[1];
        ollamaModelRow[0] = SettingsUiHelper.addRow(ollamaCard, R.drawable.ic_settings,
                "Default model",
                currentOllamaModel,
                R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(requireContext(),
                        "Default Ollama model",
                        "Can be overridden inline with \"dolphin @model prompt\".",
                        ThalamusContract.DEFAULT_OLLAMA_MODEL,
                        prefs.getString(ThalamusContract.KEY_OLLAMA_MODEL, ThalamusContract.DEFAULT_OLLAMA_MODEL),
                        val -> {
                            String trimmed = val.trim();
                            String saved = trimmed.isEmpty() ? ThalamusContract.DEFAULT_OLLAMA_MODEL : trimmed;
                            prefs.edit().putString(ThalamusContract.KEY_OLLAMA_MODEL, saved).apply();
                            ollamaModelRow[0].setSummary(saved);
                        }));
    }

    private void populateAiKeyCard(@NonNull LinearLayout cardInner, @Nullable String provider) {
        cardInner.removeAllViews();
        SharedPreferences prefs = getPrefs();
        if ("CHAT_GPT".equals(provider)) {
            String key = prefs.getString(KEY_API_KEY_CHAT_GPT, "");
            final SettingsUiHelper.RowHolder[] holder = new SettingsUiHelper.RowHolder[1];
            holder[0] = SettingsUiHelper.addRow(cardInner, R.drawable.ic_settings,
                    "OpenAI API key",
                    TextUtils.isEmpty(key) ? "Not set — tap to enter key" : maskSecret(key),
                    R.drawable.ic_pen,
                    v -> SettingsUiHelper.showTextInputDialog(requireContext(),
                            "OpenAI API key", null, "sk-...",
                            prefs.getString(KEY_API_KEY_CHAT_GPT, ""),
                            val -> {
                                String trimmed = val.trim();
                                prefs.edit().putString(KEY_API_KEY_CHAT_GPT, trimmed).apply();
                                holder[0].setSummary(TextUtils.isEmpty(trimmed)
                                        ? "Not set — tap to enter key"
                                        : maskSecret(trimmed));
                            }));
        } else if ("MISTRAL".equals(provider)) {
            String key = prefs.getString(KEY_API_KEY_MISTRAL, "");
            final SettingsUiHelper.RowHolder[] holder = new SettingsUiHelper.RowHolder[1];
            holder[0] = SettingsUiHelper.addRow(cardInner, R.drawable.ic_settings,
                    "Mistral API key",
                    TextUtils.isEmpty(key) ? "Not set — tap to enter key" : maskSecret(key),
                    R.drawable.ic_pen,
                    v -> SettingsUiHelper.showTextInputDialog(requireContext(),
                            "Mistral API key", null, "API key",
                            prefs.getString(KEY_API_KEY_MISTRAL, ""),
                            val -> {
                                String trimmed = val.trim();
                                prefs.edit().putString(KEY_API_KEY_MISTRAL, trimmed).apply();
                                holder[0].setSummary(TextUtils.isEmpty(trimmed)
                                        ? "Not set — tap to enter key"
                                        : maskSecret(trimmed));
                            }));
        } else {
            SettingsUiHelper.addRow(cardInner, R.drawable.ic_info,
                    "No provider selected",
                    "Choose OpenAI (ChatGPT) or Mistral AI above to configure its API key",
                    0, null);
        }
    }

    // -------------------------------------------------------------------------
    // Translation
    // -------------------------------------------------------------------------

    private void buildTranslationSection(@NonNull LinearLayout col) {
        SharedPreferences prefs = getPrefs();
        String[] engineLabels = getResources().getStringArray(R.array.translation_engine_entries);
        String[] engineValues = getResources().getStringArray(R.array.translation_engine_values);
        String currentEngine = prefs.getString(KEY_SAVED_TRANSLATION_ENGINE, "google");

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
                (value, label) -> prefs.edit().putString(KEY_SAVED_TRANSLATION_ENGINE, value).apply());

        SettingsUiHelper.addSectionHeader(col, "Target Language", false);
        LinearLayout langCard = SettingsUiHelper.addCardGroup(col);
        String[] names = getResources().getStringArray(R.array.language_names);
        String[] codes = getResources().getStringArray(R.array.language_codes);
        String currentLang = prefs.getString(KEY_SAVED_TRANSLATE_TARGET_LANG_NAME, "Assamese");

        final SettingsUiHelper.RowHolder[] langRow = new SettingsUiHelper.RowHolder[1];
        langRow[0] = SettingsUiHelper.addRow(langCard, R.drawable.ic_translate,
                "Default target language",
                currentLang,
                R.drawable.ic_chevron_right,
                v -> {
                    String active = prefs.getString(KEY_SAVED_TRANSLATE_TARGET_LANG_NAME, "Assamese");
                    int idx = Arrays.asList(names).indexOf(active);
                    SettingsUiHelper.showListPickerSheet(
                            requireContext(),
                            "Default target language",
                            names,
                            idx,
                            pos -> {
                                String selectedName = names[pos];
                                SharedPreferences.Editor ed = prefs.edit()
                                        .putString(KEY_SAVED_TRANSLATE_TARGET_LANG_NAME, selectedName);
                                if (pos >= 0 && pos < codes.length) {
                                    ed.putString(KEY_SAVED_TRANSLATE_TARGET_LANG_CODE, codes[pos]);
                                }
                                ed.apply();
                                langRow[0].setSummary(selectedName);
                            });
                });
    }

    // -------------------------------------------------------------------------
    // Definition Settings
    // -------------------------------------------------------------------------

    private void buildDefineSection(@NonNull LinearLayout col) {
        SharedPreferences prefs = getPrefs();

        SettingsUiHelper.addSectionHeader(col, "Display Sections", true);
        LinearLayout displayCard = SettingsUiHelper.addCardGroup(col);
        SettingsUiHelper.addSwitchRow(displayCard, R.drawable.ic_speaking_person,
                "Show phonetics",
                "Display pronunciation guide when available",
                prefs.getBoolean(KEY_DEFINE_SHOW_PHONETICS, true),
                newVal -> {
                    prefs.edit().putBoolean(KEY_DEFINE_SHOW_PHONETICS, newVal).apply();
                    return true;
                });
        SettingsUiHelper.addDivider(displayCard, true);
        SettingsUiHelper.addSwitchRow(displayCard, R.drawable.ic_dictionary,
                "Show usage examples",
                "Include example sentences under definitions",
                prefs.getBoolean(KEY_DEFINE_SHOW_EXAMPLES, true),
                newVal -> {
                    prefs.edit().putBoolean(KEY_DEFINE_SHOW_EXAMPLES, newVal).apply();
                    return true;
                });
        SettingsUiHelper.addDivider(displayCard, true);
        SettingsUiHelper.addSwitchRow(displayCard, R.drawable.ic_app,
                "Show synonyms",
                "Display related words for each part of speech",
                prefs.getBoolean(KEY_DEFINE_SHOW_SYNONYMS, true),
                newVal -> {
                    prefs.edit().putBoolean(KEY_DEFINE_SHOW_SYNONYMS, newVal).apply();
                    return true;
                });

        SettingsUiHelper.addSectionHeader(col, "Storage", false);
        LinearLayout cacheCard = SettingsUiHelper.addCardGroup(col);
        clearDefineCacheRow = SettingsUiHelper.addRow(cacheCard, R.drawable.ic_settings,
                "Clear definition cache",
                "Remove cached word definitions from memory",
                0,
                v -> {
                    if (DictionaryApiClient.getCacheSize() > 0) {
                        DictionaryApiClient.clearCache();
                        Toast.makeText(requireContext(), "Definition cache cleared", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(requireContext(), "No cached definitions to clear", Toast.LENGTH_SHORT).show();
                    }
                    updateDefineCacheStatus();
                });
        updateDefineCacheStatus();
    }

    private void updateDefineCacheStatus() {
        if (clearDefineCacheRow == null) return;
        int count = DictionaryApiClient.getCacheSize();
        clearDefineCacheRow.setSummary(count > 0
                ? count + (count == 1 ? " cached word" : " cached words") + " — tap to clear"
                : "No cached definitions");
    }

    // -------------------------------------------------------------------------
    // Lens Settings
    // -------------------------------------------------------------------------

    private void buildLensSection(@NonNull LinearLayout col) {
        SettingsUiHelper.addSectionHeader(col, "Offline OCR Data", true);
        LinearLayout card = SettingsUiHelper.addCardGroup(col);
        lensTesseractRow = SettingsUiHelper.addRow(card, R.drawable.ic_lens,
                "Tesseract English data",
                "Checking...",
                0,
                v -> showTesseractOptionsDialog());
        updateTesseractStatus();
    }

    private void showTesseractOptionsDialog() {
        boolean exists = tessDataExists();
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Tesseract English OCR")
                .setMessage(exists
                        ? "eng.traineddata (" + TessDataManager.getInstalledSizeLabel(requireContext()) + ") is installed and ready for offline Lens OCR.\n\nYou can re-download, import a local file, or remove it."
                        : "Lens uses Tesseract for offline text recognition.\n\nDownload eng.traineddata (~4.1 MB) directly or import a local .traineddata file.")
                .setPositiveButton("Download (~4 MB)", (dialog, which) -> startTesseractDownload())
                .setNeutralButton(exists ? "Replace file" : "Import file", (dialog, which) -> launchTesseractPicker());
        if (exists) {
            builder.setNegativeButton("Remove", (dialog, which) -> {
                if (TessDataManager.deleteTrainedData(requireContext())) {
                    Toast.makeText(requireContext(), "Tesseract data removed", Toast.LENGTH_SHORT).show();
                }
                updateTesseractStatus();
            });
        } else {
            builder.setNegativeButton("Cancel", null);
        }
        builder.show();
    }

    private void launchTesseractPicker() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        tesseractPickerLauncher.launch(Intent.createChooser(intent, "Select eng.traineddata"));
    }

    private boolean tessDataExists() {
        return isAdded() && TessDataManager.isInstalled(requireContext());
    }

    private void updateTesseractStatus() {
        if (!isAdded() || lensTesseractRow == null) return;
        boolean installed = tessDataExists();
        lensTesseractRow.setSummary(installed
                ? "Installed (eng.traineddata • " + TessDataManager.getInstalledSizeLabel(requireContext()) + ")"
                : "Required for offline OCR — tap to download or import");
        lensTesseractRow.setStatusBadge(installed);
    }

    private void startTesseractDownload() {
        if (!isAdded()) return;
        Context ctx = requireContext();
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
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = pad / 2;
        progressBar.setLayoutParams(lp);
        container.addView(progressBar);

        final okhttp3.Call[] activeCall = new okhttp3.Call[1];
        androidx.appcompat.app.AlertDialog progressDialog = new MaterialAlertDialogBuilder(ctx)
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
                if (!isAdded() || !progressDialog.isShowing()) return;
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
                            "Downloading... %.1f MB",
                            downloadedBytes / (1024.0 * 1024.0)));
                }
            }

            @Override
            public void onSuccess() {
                if (progressDialog.isShowing()) progressDialog.dismiss();
                if (!isAdded()) return;
                Toast.makeText(requireContext(), "Tesseract OCR data installed", Toast.LENGTH_SHORT).show();
                updateTesseractStatus();
            }

            @Override
            public void onError(@NonNull String message) {
                if (progressDialog.isShowing()) progressDialog.dismiss();
                if (!isAdded()) return;
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                updateTesseractStatus();
            }
        });
    }

    private void copyTesseractFileToAppDirectory(Uri uri) {
        if (!isAdded()) return;
        Toast.makeText(requireContext(), "Importing eng.traineddata...", Toast.LENGTH_SHORT).show();
        TessDataManager.importFromUri(requireContext(), uri, new TessDataManager.OperationCallback() {
            @Override
            public void onSuccess() {
                if (!isAdded()) return;
                Toast.makeText(requireContext(), "Tesseract OCR data installed", Toast.LENGTH_SHORT).show();
                updateTesseractStatus();
            }

            @Override
            public void onError(@NonNull String message) {
                if (!isAdded()) return;
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                updateTesseractStatus();
            }
        });
    }

    // -------------------------------------------------------------------------
    // Assistant & Headset
    // -------------------------------------------------------------------------

    private void buildAssistantSection(@NonNull LinearLayout col) {
        assistantHero = SettingsUiHelper.addHeroCard(col, R.drawable.ic_assistant,
                "Assistant & headset setup",
                "Checking trigger defaults...");

        SettingsUiHelper.addSectionHeader(col, "System Assistant", false);
        LinearLayout sysCard = SettingsUiHelper.addCardGroup(col);
        assistantDefaultRow = SettingsUiHelper.addRow(sysCard, R.drawable.ic_assistant,
                "Default digital assistant",
                "Required for corner swipe and lockscreen assistant",
                R.drawable.ic_chevron_right,
                v -> openDefaultAssistantSettings());

        SettingsUiHelper.addSectionHeader(col, "Headset Button Long-Press", false);
        LinearLayout headsetCard = SettingsUiHelper.addCardGroup(col);
        assistantHandsFreeRow = SettingsUiHelper.addRow(headsetCard, R.drawable.ic_mic,
                "Screen off / locked headset",
                "Used when screen is off or locked",
                R.drawable.ic_chevron_right,
                v -> handleActionDefaultClick(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE));
        SettingsUiHelper.addDivider(headsetCard, true);
        assistantWebSearchRow = SettingsUiHelper.addRow(headsetCard, R.drawable.ic_widget_mic,
                "Screen on / unlocked headset",
                "Used when screen is on and unlocked",
                R.drawable.ic_chevron_right,
                v -> handleActionDefaultClick(RecognizerIntent.ACTION_WEB_SEARCH));
        SettingsUiHelper.addDivider(headsetCard, true);
        assistantVoiceCmdRow = SettingsUiHelper.addRow(headsetCard, R.drawable.ic_mic,
                "Bluetooth voice command",
                "Used by some Bluetooth headsets",
                R.drawable.ic_chevron_right,
                v -> handleActionDefaultClick(Intent.ACTION_VOICE_COMMAND));

        SharedPreferences prefs = getPrefs();
        SettingsUiHelper.addSectionHeader(col, "Voice & Speech", false);
        LinearLayout voiceCard = SettingsUiHelper.addCardGroup(col);
        SettingsUiHelper.addSwitchRow(voiceCard, R.drawable.ic_speaking_person,
                "Voice mode",
                "Speak responses aloud automatically when screen is on",
                VoiceModePreferenceManager.getVoiceMode(requireContext()),
                newVal -> {
                    VoiceModePreferenceManager.setVoiceMode(requireContext(), newVal);
                    return true;
                });
        SettingsUiHelper.addDivider(voiceCard, true);
        String[] langLabels = {"English (US)", "English (India)", "English (UK)", "Device default"};
        String[] langValues = {"en-US", "en-IN", "en-GB", "device"};
        String currentLang = prefs.getString(
                ThalamusContract.KEY_VOICE_RECOGNITION_LANG,
                ThalamusContract.DEFAULT_VOICE_RECOGNITION_LANG);
        final SettingsUiHelper.RowHolder[] voiceLangRow = new SettingsUiHelper.RowHolder[1];
        voiceLangRow[0] = SettingsUiHelper.addRow(voiceCard, R.drawable.ic_mic,
                "Speech recognition language",
                labelForVoiceLang(currentLang, langLabels, langValues),
                R.drawable.ic_chevron_right,
                v -> {
                    String active = prefs.getString(
                            ThalamusContract.KEY_VOICE_RECOGNITION_LANG,
                            ThalamusContract.DEFAULT_VOICE_RECOGNITION_LANG);
                    int idx = Arrays.asList(langValues).indexOf(active);
                    SettingsUiHelper.showListPickerSheet(
                            requireContext(),
                            "Speech recognition language",
                            langLabels,
                            idx,
                            pos -> {
                                String selected = langValues[pos];
                                prefs.edit().putString(ThalamusContract.KEY_VOICE_RECOGNITION_LANG, selected).apply();
                                voiceLangRow[0].setSummary(langLabels[pos]);
                            });
                });
        SettingsUiHelper.addDivider(voiceCard, true);
        int currentCutoff = prefs.getInt(
                ThalamusContract.KEY_TTS_CUTOFF_CHARS,
                ThalamusContract.DEFAULT_TTS_CUTOFF_CHARS);
        final SettingsUiHelper.RowHolder[] ttsCutoffRow = new SettingsUiHelper.RowHolder[1];
        ttsCutoffRow[0] = SettingsUiHelper.addRow(voiceCard, R.drawable.ic_speaking_person,
                "TTS chunk cutoff",
                currentCutoff > 0 ? currentCutoff + " characters before asking to continue" : "No limit (speak entire reply)",
                R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(requireContext(),
                        "TTS chunk cutoff (characters)",
                        "Set to 0 to speak the entire response without pausing.",
                        String.valueOf(ThalamusContract.DEFAULT_TTS_CUTOFF_CHARS),
                        String.valueOf(prefs.getInt(
                                ThalamusContract.KEY_TTS_CUTOFF_CHARS,
                                ThalamusContract.DEFAULT_TTS_CUTOFF_CHARS)),
                        val -> {
                            int parsed;
                            try {
                                parsed = Math.max(0, Integer.parseInt(val.trim()));
                            } catch (NumberFormatException e) {
                                Toast.makeText(requireContext(), "Enter a valid number", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            prefs.edit().putInt(ThalamusContract.KEY_TTS_CUTOFF_CHARS, parsed).apply();
                            ttsCutoffRow[0].setSummary(parsed > 0
                                    ? parsed + " characters before asking to continue"
                                    : "No limit (speak entire reply)");
                        }));

        SettingsUiHelper.addSectionHeader(col, "Ecosystem & Termux", false);
        LinearLayout ecoCard = SettingsUiHelper.addCardGroup(col);
        Intent watchHeadless = new Intent(ThalamusContract.WATCH_ACTION_PLAY_HEADLESS);
        watchHeadless.setClassName(ThalamusContract.WATCH_PACKAGE, ThalamusContract.WATCH_SERVICE_CLASS);
        boolean watchReady = requireContext().getPackageManager().resolveService(watchHeadless, 0) != null;
        SettingsUiHelper.RowHolder watchRow = SettingsUiHelper.addRow(ecoCard, R.drawable.ic_app,
                "Watch headless playback",
                watchReady
                        ? "Connected ✓ — \"play ...\" runs headlessly in Miqu Watch with feedback"
                        : "Watch not installed — \"play ...\" falls back to YouTube / YouTube Music",
                0,
                null);
        watchRow.setStatusBadge(watchReady);
        SettingsUiHelper.addDivider(ecoCard, true);
        String currentTermuxDir = prefs.getString(
                ThalamusContract.KEY_TERMUX_SCRIPT_DIR,
                ThalamusContract.DEFAULT_TERMUX_SCRIPT_DIR);
        final SettingsUiHelper.RowHolder[] termuxDirRow = new SettingsUiHelper.RowHolder[1];
        termuxDirRow[0] = SettingsUiHelper.addRow(ecoCard, R.drawable.ic_settings,
                "Termux script folder",
                "~/" + currentTermuxDir + "/",
                R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(requireContext(),
                        "Termux script folder",
                        "Folder relative to Termux home (~/) used by termux-<script>-<args>.",
                        ThalamusContract.DEFAULT_TERMUX_SCRIPT_DIR,
                        prefs.getString(
                                ThalamusContract.KEY_TERMUX_SCRIPT_DIR,
                                ThalamusContract.DEFAULT_TERMUX_SCRIPT_DIR),
                        val -> {
                            String cleaned = val.trim().replaceAll("^/+|/+$", "");
                            String saved = cleaned.isEmpty() ? ThalamusContract.DEFAULT_TERMUX_SCRIPT_DIR : cleaned;
                            prefs.edit().putString(ThalamusContract.KEY_TERMUX_SCRIPT_DIR, saved).apply();
                            termuxDirRow[0].setSummary("~/" + saved + "/");
                        }));

        updateAssistantStatuses();
    }

    private static String labelForVoiceLang(@Nullable String code, String[] labels, String[] values) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(code)) {
                return labels[i];
            }
        }
        return code != null && !code.isEmpty() ? code : labels[0];
    }

    private void updateAssistantStatuses() {
        if (!isAdded() || assistantHero == null) return;
        boolean defaultAssistant = isDefaultAssistant(requireContext());
        boolean handsFree = isActionDefaultMiqu(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE);
        boolean webSearch = isActionDefaultMiqu(RecognizerIntent.ACTION_WEB_SEARCH);
        boolean voiceCommand = isActionDefaultMiqu(Intent.ACTION_VOICE_COMMAND);
        int done = (defaultAssistant ? 1 : 0)
                + (handsFree ? 1 : 0)
                + (webSearch ? 1 : 0)
                + (voiceCommand ? 1 : 0);

        assistantHero.setHighlighted(done == 4);
        assistantHero.title.setText(done == 4
                ? "All 4 triggers configured ✓"
                : done + " of 4 triggers configured");
        assistantHero.summary.setText(done == 4
                ? "Corner swipe, lockscreen, and headset long-press triggers all point directly to Thalamus."
                : "Android uses separate defaults for corner swipe, lockscreen, and headset buttons. Tap each item below to prevent hidden system pickers.");

        if (assistantDefaultRow != null) {
            assistantDefaultRow.setSummary(defaultAssistant
                    ? "Configured ✓ — Corner swipe & lockscreen assistant open Thalamus"
                    : "Required for corner swipe & lockscreen assistant. Tap to choose Thalamus in system settings.");
            assistantDefaultRow.setStatusBadge(defaultAssistant);
        }
        updateActionDefaultRow(assistantHandsFreeRow, RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE,
                "Voice input starts directly when screen is off or locked",
                "Prevents invisible lockscreen picker. Tap to choose Thalamus → Always.");
        updateActionDefaultRow(assistantWebSearchRow, RecognizerIntent.ACTION_WEB_SEARCH,
                "Launches Thalamus voice search directly when unlocked",
                "Used when pressing headset button while unlocked. Tap to choose Thalamus → Always.");
        updateActionDefaultRow(assistantVoiceCmdRow, Intent.ACTION_VOICE_COMMAND,
                "Launches Thalamus directly for Bluetooth voice commands",
                "Used by some Bluetooth headsets. Tap to choose Thalamus → Always.");
    }

    private void updateActionDefaultRow(
            @Nullable SettingsUiHelper.RowHolder row,
            String action,
            String configuredDetail,
            String pickerPrompt) {
        if (row == null) return;
        Context context = requireContext();
        PackageManager pm = context.getPackageManager();
        ResolveInfo info = pm.resolveActivity(new Intent(action), PackageManager.MATCH_DEFAULT_ONLY);
        if (info == null || info.activityInfo == null) {
            row.setSummary("No handler available on this device");
            row.setStatusBadge(false);
        } else if (context.getPackageName().equals(info.activityInfo.packageName)) {
            row.setSummary("Configured ✓ — " + configuredDetail);
            row.setStatusBadge(true);
        } else if ("android".equals(info.activityInfo.packageName) || info.match == 0) {
            row.setSummary(pickerPrompt);
            row.setStatusBadge(false);
        } else {
            CharSequence label = info.loadLabel(pm);
            row.setSummary("Currently set to " + label + ". Tap to clear its defaults, then choose Thalamus → Always.");
            row.setStatusBadge(false);
        }
    }

    private void handleActionDefaultClick(String action) {
        Context context = requireContext();
        PackageManager pm = context.getPackageManager();
        ResolveInfo info = pm.resolveActivity(new Intent(action), PackageManager.MATCH_DEFAULT_ONLY);
        if (info == null || info.activityInfo == null) {
            Toast.makeText(context, "No handler available for this action", Toast.LENGTH_SHORT).show();
            return;
        }
        String resolvedPackage = info.activityInfo.packageName;
        if (context.getPackageName().equals(resolvedPackage)) {
            Toast.makeText(context, "Already set to Thalamus", Toast.LENGTH_SHORT).show();
            return;
        }
        if ("android".equals(resolvedPackage) || info.match == 0) {
            try {
                Intent setupIntent = new Intent(action);
                setupIntent.putExtra(VoicePlateActivity.EXTRA_SETUP_ONLY, true);
                startActivity(setupIntent);
            } catch (ActivityNotFoundException e) {
                Toast.makeText(context, "Unable to open picker", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        CharSequence label = info.loadLabel(pm);
        new MaterialAlertDialogBuilder(context)
                .setTitle("Clear existing default")
                .setMessage("Currently set to " + label + ".\n\nOpen App Info → Open by default (or Defaults) → Clear defaults, then return here and tap this option again to choose Thalamus → Always.")
                .setPositiveButton("Open App Info", (d, w) -> {
                    try {
                        startActivity(new Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", resolvedPackage, null)));
                    } catch (ActivityNotFoundException e) {
                        Toast.makeText(context, "Unable to open App Info", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openDefaultAssistantSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS));
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (ActivityNotFoundException ignored) {
                Toast.makeText(requireContext(), "Unable to open system settings", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private boolean isActionDefaultMiqu(String action) {
        Context context = requireContext();
        ResolveInfo info = context.getPackageManager()
                .resolveActivity(new Intent(action), PackageManager.MATCH_DEFAULT_ONLY);
        return info != null
                && info.activityInfo != null
                && context.getPackageName().equals(info.activityInfo.packageName);
    }

    private static boolean isDefaultAssistant(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RoleManager roleManager = context.getSystemService(RoleManager.class);
            if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                return roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT);
            }
        }
        String assistant = Settings.Secure.getString(context.getContentResolver(), "assistant");
        if (assistant == null || assistant.isEmpty()) {
            return false;
        }
        ComponentName component = ComponentName.unflattenFromString(assistant);
        return component != null && context.getPackageName().equals(component.getPackageName());
    }

    // -------------------------------------------------------------------------
    // Permissions
    // -------------------------------------------------------------------------

    private void buildPermissionsSection(@NonNull LinearLayout col) {
        permissionsHero = SettingsUiHelper.addHeroCard(col, R.drawable.ic_settings,
                "App permissions",
                "Thalamus only requests permissions for features you use. Tap any permission below to grant or manage it.");

        SettingsUiHelper.addSectionHeader(col, "Storage & Indexing", false);
        LinearLayout storageCard = SettingsUiHelper.addCardGroup(col);
        permAllFilesRow = SettingsUiHelper.addRow(storageCard, R.drawable.ic_file,
                "All files access", "Checking...", R.drawable.ic_chevron_right, v -> {
                    if (fileIndexer != null && fileIndexer.hasStoragePermission()) {
                        Toast.makeText(requireContext(), "All files access already granted", Toast.LENGTH_SHORT).show();
                    } else {
                        requestStoragePermission();
                    }
                });

        SettingsUiHelper.addSectionHeader(col, "Voice, Camera & Assistant", false);
        LinearLayout mediaCard = SettingsUiHelper.addCardGroup(col);
        permMicRow = SettingsUiHelper.addRow(mediaCard, R.drawable.ic_mic,
                "Microphone", "Checking...", R.drawable.ic_chevron_right,
                v -> requestRuntimePermission(new String[]{Manifest.permission.RECORD_AUDIO}));
        SettingsUiHelper.addDivider(mediaCard, true);
        permCameraRow = SettingsUiHelper.addRow(mediaCard, R.drawable.ic_lens,
                "Camera", "Checking...", R.drawable.ic_chevron_right,
                v -> requestRuntimePermission(new String[]{Manifest.permission.CAMERA}));

        SettingsUiHelper.addSectionHeader(col, "Contacts, Messages & Calls", false);
        LinearLayout commCard = SettingsUiHelper.addCardGroup(col);
        permContactsRow = SettingsUiHelper.addRow(commCard, R.drawable.ic_contact,
                "Contacts", "Checking...", R.drawable.ic_chevron_right,
                v -> requestRuntimePermission(new String[]{Manifest.permission.READ_CONTACTS}));
        SettingsUiHelper.addDivider(commCard, true);
        permSmsRow = SettingsUiHelper.addRow(commCard, R.drawable.ic_message,
                "SMS messages", "Checking...", R.drawable.ic_chevron_right,
                v -> requestRuntimePermission(new String[]{Manifest.permission.READ_SMS}));
        SettingsUiHelper.addDivider(commCard, true);
        permPhoneRow = SettingsUiHelper.addRow(commCard, R.drawable.ic_phone,
                "Phone calls", "Checking...", R.drawable.ic_chevron_right,
                v -> requestRuntimePermission(new String[]{Manifest.permission.CALL_PHONE}));

        SettingsUiHelper.addSectionHeader(col, "Location & Notifications", false);
        LinearLayout locCard = SettingsUiHelper.addCardGroup(col);
        permLocationRow = SettingsUiHelper.addRow(locCard, R.drawable.ic_location,
                "Location", "Checking...", R.drawable.ic_chevron_right,
                v -> requestRuntimePermission(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                }));
        SettingsUiHelper.addDivider(locCard, true);
        permNotifRow = SettingsUiHelper.addRow(locCard, R.drawable.ic_info,
                "Notifications", "Checking...", R.drawable.ic_chevron_right, v -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        if (isPermissionGranted(Manifest.permission.POST_NOTIFICATIONS)) {
                            Toast.makeText(requireContext(), "Notifications already granted", Toast.LENGTH_SHORT).show();
                        } else {
                            lastRequestedPermission = Manifest.permission.POST_NOTIFICATIONS;
                            runtimePermissionLauncher.launch(new String[]{Manifest.permission.POST_NOTIFICATIONS});
                        }
                    } else {
                        openAppInfoSettings();
                    }
                });

        SettingsUiHelper.addSectionHeader(col, "Advanced", false);
        LinearLayout advCard = SettingsUiHelper.addCardGroup(col);
        permTermuxRow = SettingsUiHelper.addRow(advCard, R.drawable.ic_settings,
                "Termux command execution", "Checking...", R.drawable.ic_chevron_right, v -> {
                    if (!isPackageInstalled("com.termux")) {
                        Toast.makeText(requireContext(), "Termux is not installed", Toast.LENGTH_SHORT).show();
                    } else if (isPermissionGranted("com.termux.permission.RUN_COMMAND")) {
                        Toast.makeText(requireContext(), "Termux permission already granted", Toast.LENGTH_SHORT).show();
                    } else {
                        lastRequestedPermission = "com.termux.permission.RUN_COMMAND";
                        runtimePermissionLauncher.launch(new String[]{"com.termux.permission.RUN_COMMAND"});
                    }
                });
        SettingsUiHelper.addDivider(advCard, true);
        SettingsUiHelper.addRow(advCard, R.drawable.ic_app,
                "Open system App Info",
                "Manage all app permissions and defaults in Android Settings",
                R.drawable.ic_chevron_right,
                v -> openAppInfoSettings());

        updatePermissionsStatuses();
    }

    private void updatePermissionsStatuses() {
        if (!isAdded() || permissionsHero == null) return;
        int[] counts = countGrantedPermissions();
        permissionsHero.setHighlighted(counts[0] == counts[1]);
        permissionsHero.title.setText(counts[0] == counts[1]
                ? "All " + counts[1] + " permissions granted ✓"
                : counts[0] + " of " + counts[1] + " permissions granted");

        applyPermStatus(permAllFilesRow, fileIndexer != null && fileIndexer.hasStoragePermission(),
                "Granted ✓ — Used to scan and index device files for search",
                "Needed to scan and index device files. Tap to grant.");
        applyPermStatus(permMicRow, isPermissionGranted(Manifest.permission.RECORD_AUDIO),
                "Granted ✓ — Used for voice search, assistant, and speech recognition",
                "Used for voice search and assistant. Tap to grant.");
        applyPermStatus(permCameraRow, isPermissionGranted(Manifest.permission.CAMERA),
                "Granted ✓ — Used by Thalamus Lens for visual search and OCR",
                "Used by Thalamus Lens for visual search and OCR. Tap to grant.");
        applyPermStatus(permContactsRow, isPermissionGranted(Manifest.permission.READ_CONTACTS),
                "Granted ✓ — Shows matching contacts in search suggestions",
                "Used to search your contacts. Tap to grant.");
        applyPermStatus(permSmsRow, isPermissionGranted(Manifest.permission.READ_SMS),
                "Granted ✓ — Shows matching SMS messages in search suggestions",
                "Used to search your SMS messages. Tap to grant.");
        applyPermStatus(permPhoneRow, isPermissionGranted(Manifest.permission.CALL_PHONE),
                "Granted ✓ — Enables one-tap calling from contact suggestions",
                "Used for one-tap calling from contacts. Tap to grant.");
        applyPermStatus(permLocationRow, isAnyPermissionGranted(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                }),
                "Granted ✓ — Used for sunrise and sunset calculation when GPS is enabled",
                "Used for sunrise and sunset calculation when GPS is enabled. Tap to grant.");

        boolean notifGranted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? isPermissionGranted(Manifest.permission.POST_NOTIFICATIONS)
                : NotificationManagerCompat.from(requireContext()).areNotificationsEnabled();
        applyPermStatus(permNotifRow, notifGranted,
                "Granted ✓ — Shows file indexing progress and assistant status",
                "Used for file indexing progress. Tap to grant.");

        if (permTermuxRow != null) {
            if (!isPackageInstalled("com.termux")) {
                permTermuxRow.setSummary("Optional — Termux is not installed");
                permTermuxRow.setStatusBadge(false);
            } else {
                applyPermStatus(permTermuxRow, isPermissionGranted("com.termux.permission.RUN_COMMAND"),
                        "Granted ✓ — Allows running Termux commands from assistant",
                        "Optional: allows running Termux commands. Tap to grant.");
            }
        }
    }

    private static void applyPermStatus(
            @Nullable SettingsUiHelper.RowHolder row,
            boolean granted,
            String grantedText,
            String missingText) {
        if (row == null) return;
        row.setSummary(granted ? grantedText : missingText);
        row.setStatusBadge(granted);
    }

    private void requestRuntimePermission(@NonNull String[] permissions) {
        if (isAnyPermissionGranted(permissions)) {
            Toast.makeText(requireContext(), "Already granted", Toast.LENGTH_SHORT).show();
        } else {
            lastRequestedPermission = permissions[0];
            runtimePermissionLauncher.launch(permissions);
        }
    }

    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.fromParts("package", requireContext().getPackageName(), null));
            allFilesPermissionLauncher.launch(intent);
        } else {
            readStoragePermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
    }

    private void refreshPermissionScreens() {
        if (SettingsActivity.SECTION_LOCATION.equals(currentSection)
                && pendingEnableGpsAfterPermission
                && LocationFeatureHelper.hasLocationPermission(requireContext())) {
            getPrefs().edit().putBoolean(LocationFeatureHelper.KEY_USE_GPS_LOCATION, true).apply();
            if (locationGpsSwitch != null) {
                locationGpsSwitch.materialSwitch.setChecked(true);
            }
        }
        pendingEnableGpsAfterPermission = false;
        refreshCurrentSection();
    }

    // -------------------------------------------------------------------------
    // Location & Sun Times
    // -------------------------------------------------------------------------

    private void buildLocationSection(@NonNull LinearLayout col) {
        SharedPreferences prefs = getPrefs();

        locationHero = SettingsUiHelper.addHeroCard(col, R.drawable.ic_sunrise,
                "Sunrise & Sunset Calculation",
                "Checking current configuration...");
        locationHero.card.setOnClickListener(v -> {
            updateLocationPreferencesStatus();
            Toast.makeText(requireContext(), "Location status refreshed", Toast.LENGTH_SHORT).show();
        });

        SettingsUiHelper.addSectionHeader(col, "GPS Location", false);
        LinearLayout gpsCard = SettingsUiHelper.addCardGroup(col);
        locationGpsSwitch = SettingsUiHelper.addSwitchRow(gpsCard, R.drawable.ic_location,
                "Use device GPS location",
                "Uses device GPS/network location when permitted (falls back to manual coordinates if no GPS fix yet)",
                prefs.getBoolean(LocationFeatureHelper.KEY_USE_GPS_LOCATION, false),
                enable -> {
                    if (enable && !LocationFeatureHelper.hasLocationPermission(requireContext())) {
                        pendingEnableGpsAfterPermission = true;
                        lastRequestedPermission = Manifest.permission.ACCESS_FINE_LOCATION;
                        runtimePermissionLauncher.launch(new String[]{
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                        });
                        return false;
                    }
                    pendingEnableGpsAfterPermission = false;
                    prefs.edit().putBoolean(LocationFeatureHelper.KEY_USE_GPS_LOCATION, enable).apply();
                    updateLocationPreferencesStatus();
                    return true;
                });
        SettingsUiHelper.addDivider(gpsCard, true);
        locationGpsPermRow = SettingsUiHelper.addRow(gpsCard, R.drawable.ic_settings,
                "Location permission",
                "Checking...",
                R.drawable.ic_chevron_right,
                v -> requestRuntimePermission(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                }));

        SettingsUiHelper.addSectionHeader(col, "Manual Coordinates & Time Zone", false);
        LinearLayout manualCard = SettingsUiHelper.addCardGroup(col);
        locationLatRow = SettingsUiHelper.addRow(manualCard, R.drawable.ic_location,
                "Latitude", "Not set", R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(requireContext(),
                        "Enter latitude",
                        "Decimal degrees between -90 and 90 (e.g. 26.33 for North, -33.86 for South). Leave blank if using GPS.",
                        "Latitude",
                        prefs.getString(LocationFeatureHelper.KEY_MANUAL_LATITUDE, ""),
                        value -> {
                            String raw = value.trim();
                            if (!raw.isEmpty()) {
                                Double val = LocationFeatureHelper.parseDoubleOrNull(raw);
                                if (val == null || val < -90.0 || val > 90.0) {
                                    Toast.makeText(requireContext(),
                                            "Latitude must be a number between -90 and 90",
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                            }
                            prefs.edit().putString(LocationFeatureHelper.KEY_MANUAL_LATITUDE, raw).apply();
                            updateLocationPreferencesStatus();
                        }));
        SettingsUiHelper.addDivider(manualCard, true);
        locationLonRow = SettingsUiHelper.addRow(manualCard, R.drawable.ic_location,
                "Longitude", "Not set", R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(requireContext(),
                        "Enter longitude",
                        "Decimal degrees between -180 and 180 (e.g. 90.88 for East, -74.00 for West). Leave blank if using GPS.",
                        "Longitude",
                        prefs.getString(LocationFeatureHelper.KEY_MANUAL_LONGITUDE, ""),
                        value -> {
                            String raw = value.trim();
                            if (!raw.isEmpty()) {
                                Double val = LocationFeatureHelper.parseDoubleOrNull(raw);
                                if (val == null || val < -180.0 || val > 180.0) {
                                    Toast.makeText(requireContext(),
                                            "Longitude must be a number between -180 and 180",
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                            }
                            prefs.edit().putString(LocationFeatureHelper.KEY_MANUAL_LONGITUDE, raw).apply();
                            updateLocationPreferencesStatus();
                        }));
        SettingsUiHelper.addDivider(manualCard, true);
        locationTzRow = SettingsUiHelper.addRow(manualCard, R.drawable.ic_sunset,
                "Time zone (optional)", "Device default", R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(requireContext(),
                        "Enter time zone ID",
                        "IANA time zone ID (e.g. Asia/Kolkata, America/New_York, UTC). Leave blank to use the device's current time zone automatically.",
                        "Time zone ID",
                        prefs.getString(LocationFeatureHelper.KEY_MANUAL_TIMEZONE, ""),
                        value -> {
                            String raw = value.trim();
                            if (!raw.isEmpty() && !LocationFeatureHelper.isValidTimeZoneId(raw)) {
                                Toast.makeText(requireContext(),
                                        "Invalid time zone ID (e.g. Asia/Kolkata, UTC)",
                                        Toast.LENGTH_SHORT).show();
                                return;
                            }
                            prefs.edit().putString(LocationFeatureHelper.KEY_MANUAL_TIMEZONE, raw).apply();
                            updateLocationPreferencesStatus();
                        }));

        updateLocationPreferencesStatus();
    }

    private void updateLocationPreferencesStatus() {
        if (!isAdded() || locationHero == null) return;
        Context ctx = requireContext();
        SharedPreferences prefs = getPrefs();

        applyPermStatus(locationGpsPermRow, LocationFeatureHelper.hasLocationPermission(ctx),
                "Granted ✓ — Device GPS/network location can be read",
                "Not granted — tap to grant Location permission");

        if (locationGpsSwitch != null) {
            boolean useGps = prefs.getBoolean(LocationFeatureHelper.KEY_USE_GPS_LOCATION, false);
            locationGpsSwitch.materialSwitch.setChecked(useGps);
            locationGpsSwitch.setSummary(useGps
                    ? "On — uses device GPS/network location when permitted (falls back to manual coordinates)"
                    : "Off — only manual latitude and longitude below are used");
        }

        if (locationLatRow != null) {
            String lat = prefs.getString(LocationFeatureHelper.KEY_MANUAL_LATITUDE, "");
            locationLatRow.setSummary(lat != null && !lat.trim().isEmpty() ? lat.trim() : "Not set");
        }
        if (locationLonRow != null) {
            String lon = prefs.getString(LocationFeatureHelper.KEY_MANUAL_LONGITUDE, "");
            locationLonRow.setSummary(lon != null && !lon.trim().isEmpty() ? lon.trim() : "Not set");
        }
        if (locationTzRow != null) {
            String tz = prefs.getString(LocationFeatureHelper.KEY_MANUAL_TIMEZONE, "");
            if (tz != null && !tz.trim().isEmpty() && LocationFeatureHelper.isValidTimeZoneId(tz.trim())) {
                locationTzRow.setSummary("Custom: " + TimeZone.getTimeZone(tz.trim()).getID());
            } else {
                locationTzRow.setSummary("Device default (" + TimeZone.getDefault().getID() + ")");
            }
        }

        LocationFeatureHelper.ResolvedLocation resolved = LocationFeatureHelper.resolveLocation(ctx);
        String tzId = LocationFeatureHelper.resolveTimeZoneId(ctx);
        String tzOrigin = LocationFeatureHelper.isCustomTimeZoneActive(ctx) ? "custom" : "device";
        if (resolved != null) {
            locationHero.setHighlighted(true);
            locationHero.title.setText("Location active ✓");
            String sunTimes = LocationFeatureHelper.formatSunTimesPreview(resolved, tzId);
            String base = String.format(Locale.US,
                    "Source: %s (%.4f, %.4f)\nTime zone: %s (%s)",
                    resolved.source, resolved.latitude, resolved.longitude, tzId, tzOrigin);
            locationHero.summary.setText(sunTimes != null ? base + "\n" + sunTimes : base);
        } else if (prefs.getBoolean(LocationFeatureHelper.KEY_USE_GPS_LOCATION, false)) {
            locationHero.setHighlighted(false);
            locationHero.title.setText("Waiting for GPS fix");
            locationHero.summary.setText(
                    "GPS is enabled, but no GPS fix or permission is available yet and no manual coordinates are set.\n"
                            + "Time zone: " + tzId + " (" + tzOrigin + ")");
        } else {
            locationHero.setHighlighted(false);
            locationHero.title.setText("Sunrise & Sunset Calculation");
            locationHero.summary.setText(
                    "Not configured — sunrise and sunset cannot be calculated until you enter latitude & longitude or enable GPS.\n"
                            + "Time zone: " + tzId + " (" + tzOrigin + ")");
        }
    }

    // -------------------------------------------------------------------------
    // Shared Utilities
    // -------------------------------------------------------------------------

    private int[] countGrantedPermissions() {
        int total = 8;
        int granted = 0;
        if (fileIndexer != null && fileIndexer.hasStoragePermission()) granted++;
        if (isPermissionGranted(Manifest.permission.RECORD_AUDIO)) granted++;
        if (isPermissionGranted(Manifest.permission.CAMERA)) granted++;
        if (isPermissionGranted(Manifest.permission.READ_CONTACTS)) granted++;
        if (isPermissionGranted(Manifest.permission.READ_SMS)) granted++;
        if (isPermissionGranted(Manifest.permission.CALL_PHONE)) granted++;
        if (isAnyPermissionGranted(new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
        })) granted++;
        boolean notifGranted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? isPermissionGranted(Manifest.permission.POST_NOTIFICATIONS)
                : NotificationManagerCompat.from(requireContext()).areNotificationsEnabled();
        if (notifGranted) granted++;
        return new int[]{granted, total};
    }

    private boolean isPermissionGranted(String permission) {
        return ContextCompat.checkSelfPermission(requireContext(), permission)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean isAnyPermissionGranted(String[] permissions) {
        for (String perm : permissions) {
            if (isPermissionGranted(perm)) return true;
        }
        return false;
    }

    private boolean isPackageInstalled(String packageName) {
        try {
            requireContext().getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void showOpenAppInfoDialog(String title, String message) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Open App Info", (d, w) -> openAppInfoSettings())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openAppInfoSettings() {
        try {
            startActivity(new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", requireContext().getPackageName(), null)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(requireContext(), "Unable to open App Info", Toast.LENGTH_SHORT).show();
        }
    }

    private static String maskSecret(@NonNull String value) {
        if (value.length() <= 8) return "••••••••";
        return value.substring(0, 4) + "••••" + value.substring(value.length() - 4);
    }

    private SharedPreferences getPrefs() {
        return requireContext().getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
    }
}
