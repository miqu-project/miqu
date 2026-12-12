package com.miqu.android.search.main;

import com.miqu.android.search.assistant.VoicePlateActivity;
import com.miqu.android.search.lens.TessDataManager;
import com.miqu.android.search.news.NewsFetcher;
import com.miqu.android.search.textprocessors.define.DictionaryApiClient;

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
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.preference.EditTextPreference;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroupAdapter;
import androidx.preference.PreferenceScreen;
import androidx.preference.PreferenceViewHolder;
import androidx.preference.SwitchPreferenceCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.shape.MaterialShapeDrawable;
import com.google.android.material.shape.ShapeAppearanceModel;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.miqu.android.search.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Multi-screen PreferenceFragmentCompat: renders the top-level settings directory
 * when no section argument is passed, or the requested sub-screen.
 */
public class SettingsFragment extends PreferenceFragmentCompat {

    private static final String SETTINGS_PREFS_NAME = "SettingsPrefs";
    private static final String NEWS_CACHE_FILE_NAME = "news_articles_cache.json";

    private static final String KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER = "open_search_in_default_browser";
    private static final String KEY_OPEN_SEARCH_IN_SELF_ACTIVITY = "open_search_in_self_activity";
    private static final String KEY_CREATE_CUSTOM_LINK_FOR_SEARCH = "create_custom_link_for_search";
    private static final String KEY_SAVED_TRANSLATE_TARGET_LANGUAGE_CODE = "saved_translate_target_lang_code";
    private static final String KEY_SHOW_HOME_NEWS_FEED = "show_home_news_feed";

    private FileIndexer fileIndexer;
    private String currentSection;
    private ActivityResultLauncher<Intent> tesseractPickerLauncher;
    private ActivityResultLauncher<Intent> allFilesPermissionLauncher;
    private ActivityResultLauncher<String> readStoragePermissionLauncher;
    private ActivityResultLauncher<String[]> runtimePermissionLauncher;
    private String lastRequestedPermission;
    private boolean pendingEnableGpsAfterPermission;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        tesseractPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                        Uri uri = result.getData().getData();
                        if (uri != null) {
                            copyTesseractFileToAppDirectory(uri);
                        }
                    }
                }
        );
        allFilesPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> refreshPermissionScreens()
        );
        readStoragePermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> refreshPermissionScreens()
        );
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
                }
        );
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        getPreferenceManager().setSharedPreferencesName(SETTINGS_PREFS_NAME);
        getPreferenceManager().setSharedPreferencesMode(Context.MODE_PRIVATE);

        Bundle args = getArguments();
        currentSection = args != null ? args.getString(SettingsActivity.EXTRA_SECTION) : null;
        fileIndexer = new FileIndexer(requireContext());

        if (SettingsActivity.SECTION_SEARCH.equals(currentSection)) {
            setPreferencesFromResource(R.xml.preferences_search, rootKey);
            setupFileIndexing();
        } else if (SettingsActivity.SECTION_WEB_SEARCH.equals(currentSection)) {
            setPreferencesFromResource(R.xml.preferences_web_search, rootKey);
            setupWebSearchPreferences();
        } else if (SettingsActivity.SECTION_AI.equals(currentSection)) {
            setPreferencesFromResource(R.xml.preferences_ai, rootKey);
            setupAiPreferences();
        } else if (SettingsActivity.SECTION_TRANSLATE.equals(currentSection)) {
            setPreferencesFromResource(R.xml.preferences_translate, rootKey);
            setupTranslationPreferences();
        } else if (SettingsActivity.SECTION_DEFINE.equals(currentSection)) {
            setPreferencesFromResource(R.xml.preferences_define, rootKey);
            setupDefinePreferences();
        } else if (SettingsActivity.SECTION_LENS.equals(currentSection)) {
            setPreferencesFromResource(R.xml.preferences_lens, rootKey);
            setupLensPreferences();
        } else if (SettingsActivity.SECTION_NEWS.equals(currentSection)) {
            setPreferencesFromResource(R.xml.preferences_news, rootKey);
            setupNewsPreferences();
        } else if (SettingsActivity.SECTION_ASSISTANT.equals(currentSection)) {
            setPreferencesFromResource(R.xml.preferences_assistant, rootKey);
            setupAssistantPreferences();
        } else if (SettingsActivity.SECTION_PERMISSIONS.equals(currentSection)) {
            setPreferencesFromResource(R.xml.preferences_permissions, rootKey);
            setupPermissionsPreferences();
        } else if (SettingsActivity.SECTION_LOCATION.equals(currentSection)) {
            setPreferencesFromResource(R.xml.preferences_location, rootKey);
            setupLocationPreferences();
        } else {
            setPreferencesFromResource(R.xml.root_preferences, rootKey);
            updateRootSummaries();
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        setDivider(null);
        setDividerHeight(0);
        RecyclerView listView = getListView();
        if (listView != null) {
            float density = getResources().getDisplayMetrics().density;
            int hPad = Math.round(16f * density);
            int topPad = Math.round(8f * density);
            int bottomPad = Math.round(40f * density);
            listView.setClipToPadding(false);
            listView.setPadding(hPad, topPad, hPad, bottomPad);
            listView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        }
    }

    @NonNull
    @Override
    protected RecyclerView.Adapter onCreateAdapter(@NonNull PreferenceScreen preferenceScreen) {
        return new Material3PreferenceGroupAdapter(preferenceScreen);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (currentSection == null) {
            updateRootSummaries();
        } else if (SettingsActivity.SECTION_SEARCH.equals(currentSection)) {
            updateFileIndexingStatus();
        } else if (SettingsActivity.SECTION_DEFINE.equals(currentSection)) {
            updateDefineCacheStatus();
        } else if (SettingsActivity.SECTION_LENS.equals(currentSection)) {
            updateTesseractStatus();
        } else if (SettingsActivity.SECTION_NEWS.equals(currentSection)) {
            updateNewsCacheStatus();
        } else if (SettingsActivity.SECTION_ASSISTANT.equals(currentSection)) {
            updateAssistantStatuses();
        } else if (SettingsActivity.SECTION_PERMISSIONS.equals(currentSection)) {
            updatePermissionsStatuses();
        } else if (SettingsActivity.SECTION_LOCATION.equals(currentSection)) {
            updateLocationPreferencesStatus();
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (fileIndexer != null) {
            fileIndexer.close();
        }
    }

    private void updateRootSummaries() {
        SharedPreferences prefs = getPrefs();

        Preference assistantPref = findPreference("pref_screen_assistant");
        if (assistantPref != null) {
            int done = (isDefaultAssistant(requireContext()) ? 1 : 0)
                    + (isActionDefaultMiqu(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE) ? 1 : 0)
                    + (isActionDefaultMiqu(Intent.ACTION_VOICE_COMMAND) ? 1 : 0)
                    + (isActionDefaultMiqu(RecognizerIntent.ACTION_WEB_SEARCH) ? 1 : 0);
            assistantPref.setSummary(done == 4
                    ? "All 4 defaults configured ✓"
                    : done + " of 4 defaults configured");
        }

        Preference permissionsPref = findPreference("pref_screen_permissions");
        if (permissionsPref != null) {
            int[] counts = countGrantedPermissions();
            permissionsPref.setSummary(counts[0] == counts[1]
                    ? "All " + counts[1] + " permissions granted ✓"
                    : counts[0] + " of " + counts[1] + " permissions granted");
        }

        Preference locationPref = findPreference("pref_screen_location");
        if (locationPref != null) {
            LocationFeatureHelper.ResolvedLocation resolved =
                    LocationFeatureHelper.resolveLocation(requireContext());
            String tz = LocationFeatureHelper.resolveTimeZoneId(requireContext());
            if (resolved != null) {
                locationPref.setSummary(String.format(Locale.US,
                        "%s (%.2f, %.2f) • %s",
                        resolved.source, resolved.latitude, resolved.longitude, tz));
            } else if (prefs.getBoolean(LocationFeatureHelper.KEY_USE_GPS_LOCATION, false)) {
                locationPref.setSummary("GPS enabled (waiting for fix or permission) • " + tz);
            } else {
                locationPref.setSummary("Not configured — sunrise/sunset needs coordinates or GPS");
            }
        }

        Preference searchPref = findPreference("pref_screen_search");
        if (searchPref != null && fileIndexer != null) {
            int count = fileIndexer.getFileCount();
            searchPref.setSummary(count > 0
                    ? "Indexed files: " + count
                    : "Direct focus, all files access, file index");
        }

        Preference webPref = findPreference("pref_screen_web_search");
        if (webPref != null) {
            if (prefs.getBoolean(KEY_OPEN_SEARCH_IN_SELF_ACTIVITY, false)) {
                webPref.setSummary("Mode: In-app results");
            } else if (prefs.getBoolean(KEY_CREATE_CUSTOM_LINK_FOR_SEARCH, false)) {
                webPref.setSummary("Mode: Custom URL");
            } else {
                String engine = prefs.getString("selected_search_engine_browser", "duck");
                webPref.setSummary("Browser • " + engine);
            }
        }

        Preference aiPref = findPreference("pref_screen_ai");
        if (aiPref != null) {
            String provider = prefs.getString("selected_ai_provider", "");
            aiPref.setSummary(provider != null && !provider.isEmpty()
                    ? "Provider: " + provider
                    : "Default provider, API keys");
        }

        Preference translatePref = findPreference("pref_screen_translate");
        if (translatePref != null) {
            String engine = prefs.getString("saved_translation_engine", "google");
            String lang = prefs.getString("saved_translate_target_lang_name", "Assamese");
            translatePref.setSummary(engine + " • " + lang);
        }

        Preference definePref = findPreference("pref_screen_define");
        if (definePref != null) {
            boolean phonetics = prefs.getBoolean("define_show_phonetics", true);
            boolean examples = prefs.getBoolean("define_show_examples", true);
            boolean synonyms = prefs.getBoolean("define_show_synonyms", true);
            int enabledCount = (phonetics ? 1 : 0) + (examples ? 1 : 0) + (synonyms ? 1 : 0);
            definePref.setSummary(enabledCount + " of 3 display sections enabled");
        }

        Preference lensPref = findPreference("pref_screen_lens");
        if (lensPref != null) {
            lensPref.setSummary(tessDataExists()
                    ? "Tesseract OCR ready"
                    : "Offline OCR setup required");
        }

        Preference newsPref = findPreference("pref_screen_news");
        if (newsPref != null) {
            boolean showFeed = prefs.getBoolean(KEY_SHOW_HOME_NEWS_FEED, true);
            int sourceCount = NewsFetcher.getEnabledSourceCount(requireContext());
            newsPref.setSummary(showFeed
                    ? "Home feed enabled • " + sourceCount + (sourceCount == 1 ? " source" : " sources")
                    : "Home feed hidden");
        }
    }

    private void setupFileIndexing() {
        Preference reindexPref = findPreference("pref_reindex_files");
        if (reindexPref != null) {
            reindexPref.setOnPreferenceClickListener(preference -> {
                if (!fileIndexer.hasStoragePermission()) {
                    new MaterialAlertDialogBuilder(requireContext())
                            .setTitle("All files access required")
                            .setMessage("To scan and index your device files, grant All files access in Permissions.")
                            .setPositiveButton("Go to Permissions", (dialog, which) -> navigateToPermissionsSection())
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                    return true;
                }
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle("Refresh file index?")
                        .setMessage("This will scan your device storage to update file search suggestions.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Refresh", (dialog, which) -> startFileIndexing(reindexPref))
                        .show();
                return true;
            });
        }
        updateFileIndexingStatus();
    }

    private void navigateToPermissionsSection() {
        if (getActivity() instanceof SettingsActivity) {
            Preference target = new Preference(requireContext());
            target.setFragment(SettingsFragment.class.getName());
            target.getExtras().putString(SettingsActivity.EXTRA_SECTION, SettingsActivity.SECTION_PERMISSIONS);
            ((SettingsActivity) getActivity()).onPreferenceStartFragment(this, target);
        } else {
            requestStoragePermission();
        }
    }

    private void startFileIndexing(Preference reindexPref) {
        reindexPref.setEnabled(false);
        reindexPref.setSummary("Indexing device files...");
        Toast.makeText(requireContext(), "Indexing started", Toast.LENGTH_SHORT).show();
        fileIndexer.startIndexing(() -> {
            if (!isAdded()) {
                return;
            }
            reindexPref.setEnabled(true);
            updateFileIndexingStatus();
            Toast.makeText(
                    requireContext(),
                    "Indexed " + fileIndexer.getFileCount() + " files",
                    Toast.LENGTH_SHORT
            ).show();
        });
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

    private void updateFileIndexingStatus() {
        if (fileIndexer == null) {
            return;
        }
        Preference reindexPref = findPreference("pref_reindex_files");
        if (reindexPref != null && reindexPref.isEnabled()) {
            if (!fileIndexer.hasStoragePermission()) {
                reindexPref.setSummary("All files access required — tap to go to Permissions");
            } else {
                int count = fileIndexer.getFileCount();
                reindexPref.setSummary(count > 0
                        ? "Indexed files: " + count + " — tap to refresh"
                        : "Not indexed yet — tap to scan");
            }
        }
    }

    private void refreshPermissionScreens() {
        if (SettingsActivity.SECTION_SEARCH.equals(currentSection)) {
            updateFileIndexingStatus();
        } else if (SettingsActivity.SECTION_PERMISSIONS.equals(currentSection)) {
            updatePermissionsStatuses();
        } else if (SettingsActivity.SECTION_LOCATION.equals(currentSection)) {
            if (pendingEnableGpsAfterPermission && LocationFeatureHelper.hasLocationPermission(requireContext())) {
                SwitchPreferenceCompat gpsSwitch = findPreference(LocationFeatureHelper.KEY_USE_GPS_LOCATION);
                if (gpsSwitch != null) {
                    gpsSwitch.setChecked(true);
                }
            }
            pendingEnableGpsAfterPermission = false;
            updateLocationPreferencesStatus();
        } else if (currentSection == null) {
            updateRootSummaries();
        }
    }

    private void setupWebSearchPreferences() {
        SharedPreferences prefs = getPrefs();
        ListPreference modePref = findPreference("pref_web_search_mode");
        ListPreference browserEnginePref = findPreference("selected_search_engine_browser");
        EditTextPreference apiKeyPref = findPreference("api_key");
        EditTextPreference engineIdPref = findPreference("engine_key");
        EditTextPreference customUrlPref = findPreference("custom_url_template");

        String currentMode = "browser";
        if (prefs.getBoolean(KEY_OPEN_SEARCH_IN_SELF_ACTIVITY, false)) {
            currentMode = "activity";
        } else if (prefs.getBoolean(KEY_CREATE_CUSTOM_LINK_FOR_SEARCH, false)) {
            currentMode = "custom";
        }

        if (modePref != null) {
            modePref.setValue(currentMode);
            updateWebSearchVisibility(currentMode, browserEnginePref, apiKeyPref, engineIdPref, customUrlPref);
            modePref.setOnPreferenceChangeListener((preference, newValue) -> {
                String mode = String.valueOf(newValue);
                prefs.edit()
                        .putBoolean(KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER, "browser".equals(mode))
                        .putBoolean(KEY_OPEN_SEARCH_IN_SELF_ACTIVITY, "activity".equals(mode))
                        .putBoolean(KEY_CREATE_CUSTOM_LINK_FOR_SEARCH, "custom".equals(mode))
                        .apply();
                updateWebSearchVisibility(mode, browserEnginePref, apiKeyPref, engineIdPref, customUrlPref);
                return true;
            });
        }
    }

    private static void updateWebSearchVisibility(
            String mode,
            @Nullable Preference browserEnginePref,
            @Nullable Preference apiKeyPref,
            @Nullable Preference engineIdPref,
            @Nullable Preference customUrlPref) {
        if (browserEnginePref != null) {
            browserEnginePref.setVisible("browser".equals(mode));
        }
        boolean isActivity = "activity".equals(mode);
        if (apiKeyPref != null) {
            apiKeyPref.setVisible(isActivity);
        }
        if (engineIdPref != null) {
            engineIdPref.setVisible(isActivity);
        }
        if (customUrlPref != null) {
            customUrlPref.setVisible("custom".equals(mode));
        }
    }

    private void setupAiPreferences() {
        ListPreference providerPref = findPreference("selected_ai_provider");
        EditTextPreference chatGptKeyPref = findPreference("api_key_chat_gpt");
        EditTextPreference mistralKeyPref = findPreference("api_key_mistral");

        if (providerPref != null) {
            updateAiVisibility(providerPref.getValue(), chatGptKeyPref, mistralKeyPref);
            providerPref.setOnPreferenceChangeListener((preference, newValue) -> {
                updateAiVisibility(String.valueOf(newValue), chatGptKeyPref, mistralKeyPref);
                return true;
            });
        }
    }

    private static void updateAiVisibility(
            @Nullable String provider,
            @Nullable Preference chatGptKeyPref,
            @Nullable Preference mistralKeyPref) {
        if (chatGptKeyPref != null) {
            chatGptKeyPref.setVisible("CHAT_GPT".equals(provider));
        }
        if (mistralKeyPref != null) {
            mistralKeyPref.setVisible("MISTRAL".equals(provider));
        }
    }

    private void setupTranslationPreferences() {
        ListPreference targetLangPref = findPreference("saved_translate_target_lang_name");
        if (targetLangPref != null) {
            String[] names = getResources().getStringArray(R.array.language_names);
            String[] codes = getResources().getStringArray(R.array.language_codes);
            targetLangPref.setOnPreferenceChangeListener((preference, newValue) -> {
                String selectedName = String.valueOf(newValue);
                int index = Arrays.asList(names).indexOf(selectedName);
                if (index >= 0 && index < codes.length) {
                    getPrefs().edit()
                            .putString(KEY_SAVED_TRANSLATE_TARGET_LANGUAGE_CODE, codes[index])
                            .apply();
                }
                return true;
            });
        }
    }

    private void setupLensPreferences() {
        updateTesseractStatus();
        Preference lensPref = findPreference("pref_lens_tesseract");
        if (lensPref != null) {
            lensPref.setOnPreferenceClickListener(preference -> {
                boolean exists = tessDataExists();
                com.google.android.material.dialog.MaterialAlertDialogBuilder builder =
                        new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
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
                return true;
            });
        }
    }

    private void setupDefinePreferences() {
        updateDefineCacheStatus();
        Preference clearDefineCachePref = findPreference("pref_clear_define_cache");
        if (clearDefineCachePref != null) {
            clearDefineCachePref.setOnPreferenceClickListener(preference -> {
                if (DictionaryApiClient.getCacheSize() > 0) {
                    DictionaryApiClient.clearCache();
                    Toast.makeText(requireContext(), "Definition cache cleared", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(requireContext(), "No cached definitions to clear", Toast.LENGTH_SHORT).show();
                }
                updateDefineCacheStatus();
                return true;
            });
        }
    }

    private void updateDefineCacheStatus() {
        Preference clearDefineCachePref = findPreference("pref_clear_define_cache");
        if (clearDefineCachePref != null) {
            int count = DictionaryApiClient.getCacheSize();
            clearDefineCachePref.setSummary(count > 0
                    ? count + (count == 1 ? " cached word" : " cached words") + " — tap to clear"
                    : "No cached definitions");
        }
    }

    private void setupNewsPreferences() {
        updateNewsCacheStatus();
        Preference clearCachePref = findPreference("pref_clear_news_cache");
        if (clearCachePref != null) {
            clearCachePref.setOnPreferenceClickListener(preference -> {
                File cacheFile = new File(requireContext().getCacheDir(), NEWS_CACHE_FILE_NAME);
                if (cacheFile.exists() && cacheFile.delete()) {
                    Toast.makeText(requireContext(), "News cache cleared", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(requireContext(), "No cached news to clear", Toast.LENGTH_SHORT).show();
                }
                updateNewsCacheStatus();
                return true;
            });
        }

        Preference.OnPreferenceChangeListener sourceChangeListener = (preference, newValue) -> {
            File cacheFile = new File(requireContext().getCacheDir(), NEWS_CACHE_FILE_NAME);
            if (cacheFile.exists()) {
                cacheFile.delete();
            }
            updateNewsCacheStatus();
            return true;
        };

        PreferenceScreen screen = getPreferenceScreen();
        if (screen != null) {
            Context prefContext = getPreferenceManager().getContext();
            Map<String, PreferenceCategory> categories = new LinkedHashMap<>();
            for (NewsFetcher.NewsSource source : NewsFetcher.ALL_SOURCES) {
                PreferenceCategory category = categories.get(source.group);
                if (category == null) {
                    category = new PreferenceCategory(prefContext);
                    category.setTitle(source.group);
                    screen.addPreference(category);
                    categories.put(source.group, category);
                }
                SwitchPreferenceCompat toggle = new SwitchPreferenceCompat(prefContext);
                toggle.setKey(source.prefKey);
                toggle.setTitle(source.label);
                toggle.setSummary(source.summary);
                toggle.setDefaultValue(source.defaultEnabled);
                toggle.setOnPreferenceChangeListener(sourceChangeListener);
                category.addPreference(toggle);
            }
        }
    }

    private void updateNewsCacheStatus() {
        Preference clearCachePref = findPreference("pref_clear_news_cache");
        if (clearCachePref != null) {
            File cacheFile = new File(requireContext().getCacheDir(), NEWS_CACHE_FILE_NAME);
            clearCachePref.setSummary(cacheFile.exists()
                    ? "Cached articles stored locally — tap to clear"
                    : "No cached articles");
        }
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
        if (!isAdded()) return;
        Preference lensPref = findPreference("pref_lens_tesseract");
        if (lensPref != null) {
            lensPref.setSummary(tessDataExists()
                    ? "Installed (eng.traineddata • " + TessDataManager.getInstalledSizeLabel(requireContext()) + ")"
                    : "Required for offline OCR — tap to download or import");
        }
    }

    private void startTesseractDownload() {
        if (!isAdded()) return;
        android.content.Context ctx = requireContext();
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);

        android.widget.LinearLayout container = new android.widget.LinearLayout(ctx);
        container.setOrientation(android.widget.LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, pad / 2);

        android.widget.TextView statusText = new android.widget.TextView(ctx);
        statusText.setText("Connecting...");
        container.addView(statusText);

        com.google.android.material.progressindicator.LinearProgressIndicator progressBar =
                new com.google.android.material.progressindicator.LinearProgressIndicator(ctx);
        progressBar.setIndeterminate(true);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        );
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
                    statusText.setText(String.format(java.util.Locale.US,
                            "Downloading... %d%% (%.1f / %.1f MB)",
                            percent,
                            downloadedBytes / (1024.0 * 1024.0),
                            totalBytes / (1024.0 * 1024.0)));
                } else {
                    statusText.setText(String.format(java.util.Locale.US,
                            "Downloading... %.1f MB",
                            downloadedBytes / (1024.0 * 1024.0)));
                }
            }

            @Override
            public void onSuccess() {
                if (progressDialog.isShowing()) {
                    progressDialog.dismiss();
                }
                if (!isAdded()) return;
                Toast.makeText(requireContext(), "Tesseract OCR data installed", Toast.LENGTH_SHORT).show();
                updateTesseractStatus();
            }

            @Override
            public void onError(@androidx.annotation.NonNull String message) {
                if (progressDialog.isShowing()) {
                    progressDialog.dismiss();
                }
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
            public void onError(@androidx.annotation.NonNull String message) {
                if (!isAdded()) return;
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                updateTesseractStatus();
            }
        });
    }

    @Override
    public void onDisplayPreferenceDialog(@NonNull Preference preference) {
        if (preference instanceof ListPreference) {
            ListPreference listPreference = (ListPreference) preference;
            CharSequence[] entries = listPreference.getEntries();
            CharSequence[] entryValues = listPreference.getEntryValues();
            int checkedIndex = listPreference.findIndexOfValue(listPreference.getValue());
            CharSequence title = listPreference.getDialogTitle() != null
                    ? listPreference.getDialogTitle()
                    : listPreference.getTitle();
            showListPickerSheet(title != null ? title.toString() : "", entries, checkedIndex, which -> {
                if (which >= 0 && entryValues != null && which < entryValues.length) {
                    String value = entryValues[which].toString();
                    if (listPreference.callChangeListener(value)) {
                        listPreference.setValue(value);
                    }
                }
            });
            return;
        }
        if (preference instanceof EditTextPreference) {
            EditTextPreference editPref = (EditTextPreference) preference;
            View dialogView = LayoutInflater.from(requireContext())
                    .inflate(R.layout.dialog_edit_text_preference, null);
            TextInputLayout inputLayout = dialogView.findViewById(R.id.textInputLayout);
            TextInputEditText editText = dialogView.findViewById(R.id.editText);
            if (editPref.getTitle() != null) {
                inputLayout.setHint(editPref.getTitle());
            }
            if (editPref.getText() != null) {
                editText.setText(editPref.getText());
                if (editText.getText() != null) {
                    editText.setSelection(editText.getText().length());
                }
            }
            CharSequence title = editPref.getDialogTitle() != null
                    ? editPref.getDialogTitle()
                    : editPref.getTitle();
            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(title)
                    .setView(dialogView)
                    .setPositiveButton(
                            editPref.getPositiveButtonText() != null
                                    ? editPref.getPositiveButtonText()
                                    : getString(android.R.string.ok),
                            (dialog, which) -> {
                                String value = editText.getText() != null
                                        ? editText.getText().toString()
                                        : "";
                                if (editPref.callChangeListener(value)) {
                                    editPref.setText(value);
                                }
                            })
                    .setNegativeButton(
                            editPref.getNegativeButtonText() != null
                                    ? editPref.getNegativeButtonText()
                                    : getString(android.R.string.cancel),
                            null);
            if (editPref.getDialogMessage() != null) {
                builder.setMessage(editPref.getDialogMessage());
            }
            builder.show();
            editText.requestFocus();
            return;
        }
        super.onDisplayPreferenceDialog(preference);
    }

    private void setupPermissionsPreferences() {
        Preference allFilesPref = findPreference("pref_perm_all_files");
        if (allFilesPref != null) {
            allFilesPref.setOnPreferenceClickListener(p -> {
                if (fileIndexer != null && fileIndexer.hasStoragePermission()) {
                    Toast.makeText(requireContext(), "All files access already granted", Toast.LENGTH_SHORT).show();
                } else {
                    requestStoragePermission();
                }
                return true;
            });
        }

        bindRuntimePermission("pref_perm_microphone", new String[]{Manifest.permission.RECORD_AUDIO});
        bindRuntimePermission("pref_perm_camera", new String[]{Manifest.permission.CAMERA});
        bindRuntimePermission("pref_perm_contacts", new String[]{Manifest.permission.READ_CONTACTS});
        bindRuntimePermission("pref_perm_sms", new String[]{Manifest.permission.READ_SMS});
        bindRuntimePermission("pref_perm_phone", new String[]{Manifest.permission.CALL_PHONE});
        bindRuntimePermission("pref_perm_location", new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
        });

        Preference notifPref = findPreference("pref_perm_notifications");
        if (notifPref != null) {
            notifPref.setOnPreferenceClickListener(p -> {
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
                return true;
            });
        }

        Preference termuxPref = findPreference("pref_perm_termux");
        if (termuxPref != null) {
            termuxPref.setOnPreferenceClickListener(p -> {
                if (!isPackageInstalled("com.termux")) {
                    Toast.makeText(requireContext(), "Termux is not installed", Toast.LENGTH_SHORT).show();
                } else if (isPermissionGranted("com.termux.permission.RUN_COMMAND")) {
                    Toast.makeText(requireContext(), "Termux permission already granted", Toast.LENGTH_SHORT).show();
                } else {
                    lastRequestedPermission = "com.termux.permission.RUN_COMMAND";
                    runtimePermissionLauncher.launch(new String[]{"com.termux.permission.RUN_COMMAND"});
                }
                return true;
            });
        }

        Preference appInfoPref = findPreference("pref_perm_app_info");
        if (appInfoPref != null) {
            appInfoPref.setOnPreferenceClickListener(p -> {
                openAppInfoSettings();
                return true;
            });
        }

        updatePermissionsStatuses();
    }

    private void setupLocationPreferences() {
        Preference statusPref = findPreference("pref_location_status");
        if (statusPref != null) {
            statusPref.setOnPreferenceClickListener(p -> {
                updateLocationPreferencesStatus();
                Toast.makeText(requireContext(), "Location status refreshed", Toast.LENGTH_SHORT).show();
                return true;
            });
        }

        SwitchPreferenceCompat gpsSwitch = findPreference(LocationFeatureHelper.KEY_USE_GPS_LOCATION);
        if (gpsSwitch != null) {
            gpsSwitch.setOnPreferenceChangeListener((pref, newValue) -> {
                boolean enable = Boolean.TRUE.equals(newValue);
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
                pref.getSharedPreferences().edit()
                        .putBoolean(LocationFeatureHelper.KEY_USE_GPS_LOCATION, enable)
                        .apply();
                updateLocationPreferencesStatus();
                return true;
            });
        }

        bindRuntimePermission("pref_location_gps_permission", new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
        });

        EditTextPreference latPref = findPreference(LocationFeatureHelper.KEY_MANUAL_LATITUDE);
        if (latPref != null) {
            latPref.setOnPreferenceChangeListener((pref, newValue) -> {
                String raw = newValue != null ? newValue.toString().trim() : "";
                if (!raw.isEmpty()) {
                    Double val = LocationFeatureHelper.parseDoubleOrNull(raw);
                    if (val == null || val < -90.0 || val > 90.0) {
                        Toast.makeText(requireContext(),
                                "Latitude must be a number between -90 and 90",
                                Toast.LENGTH_SHORT).show();
                        return false;
                    }
                }
                pref.getSharedPreferences().edit()
                        .putString(LocationFeatureHelper.KEY_MANUAL_LATITUDE, raw)
                        .apply();
                updateLocationPreferencesStatus();
                return true;
            });
        }

        EditTextPreference lonPref = findPreference(LocationFeatureHelper.KEY_MANUAL_LONGITUDE);
        if (lonPref != null) {
            lonPref.setOnPreferenceChangeListener((pref, newValue) -> {
                String raw = newValue != null ? newValue.toString().trim() : "";
                if (!raw.isEmpty()) {
                    Double val = LocationFeatureHelper.parseDoubleOrNull(raw);
                    if (val == null || val < -180.0 || val > 180.0) {
                        Toast.makeText(requireContext(),
                                "Longitude must be a number between -180 and 180",
                                Toast.LENGTH_SHORT).show();
                        return false;
                    }
                }
                pref.getSharedPreferences().edit()
                        .putString(LocationFeatureHelper.KEY_MANUAL_LONGITUDE, raw)
                        .apply();
                updateLocationPreferencesStatus();
                return true;
            });
        }

        EditTextPreference tzPref = findPreference(LocationFeatureHelper.KEY_MANUAL_TIMEZONE);
        if (tzPref != null) {
            tzPref.setOnPreferenceChangeListener((pref, newValue) -> {
                String raw = newValue != null ? newValue.toString().trim() : "";
                if (!raw.isEmpty() && !LocationFeatureHelper.isValidTimeZoneId(raw)) {
                    Toast.makeText(requireContext(),
                            "Invalid time zone ID (e.g. Asia/Kolkata, UTC)",
                            Toast.LENGTH_SHORT).show();
                    return false;
                }
                pref.getSharedPreferences().edit()
                        .putString(LocationFeatureHelper.KEY_MANUAL_TIMEZONE, raw)
                        .apply();
                updateLocationPreferencesStatus();
                return true;
            });
        }

        updateLocationPreferencesStatus();
    }

    private void updateLocationPreferencesStatus() {
        Context ctx = requireContext();
        SharedPreferences prefs = getPrefs();

        setPermissionSummary("pref_location_gps_permission",
                LocationFeatureHelper.hasLocationPermission(ctx),
                "Granted ✓ — Device GPS/network location can be read",
                "Not granted — tap to grant Location permission");

        EditTextPreference latPref = findPreference(LocationFeatureHelper.KEY_MANUAL_LATITUDE);
        if (latPref != null) {
            String lat = prefs.getString(LocationFeatureHelper.KEY_MANUAL_LATITUDE, "");
            latPref.setSummary(lat != null && !lat.trim().isEmpty() ? lat.trim() : "Not set");
        }

        EditTextPreference lonPref = findPreference(LocationFeatureHelper.KEY_MANUAL_LONGITUDE);
        if (lonPref != null) {
            String lon = prefs.getString(LocationFeatureHelper.KEY_MANUAL_LONGITUDE, "");
            lonPref.setSummary(lon != null && !lon.trim().isEmpty() ? lon.trim() : "Not set");
        }

        EditTextPreference tzPref = findPreference(LocationFeatureHelper.KEY_MANUAL_TIMEZONE);
        if (tzPref != null) {
            String tz = prefs.getString(LocationFeatureHelper.KEY_MANUAL_TIMEZONE, "");
            if (tz != null && !tz.trim().isEmpty() && LocationFeatureHelper.isValidTimeZoneId(tz.trim())) {
                tzPref.setSummary("Custom: " + TimeZone.getTimeZone(tz.trim()).getID());
            } else {
                tzPref.setSummary("Device default (" + TimeZone.getDefault().getID() + ")");
            }
        }

        Preference statusPref = findPreference("pref_location_status");
        if (statusPref != null) {
            LocationFeatureHelper.ResolvedLocation resolved = LocationFeatureHelper.resolveLocation(ctx);
            String tzId = LocationFeatureHelper.resolveTimeZoneId(ctx);
            String tzOrigin = LocationFeatureHelper.isCustomTimeZoneActive(ctx) ? "custom" : "device";
            if (resolved != null) {
                String sunTimes = LocationFeatureHelper.formatSunTimesPreview(resolved, tzId);
                String base = String.format(Locale.US,
                        "Source: %s (%.4f, %.4f)\nTime zone: %s (%s)",
                        resolved.source, resolved.latitude, resolved.longitude, tzId, tzOrigin);
                statusPref.setSummary(sunTimes != null ? base + "\n" + sunTimes : base);
            } else if (prefs.getBoolean(LocationFeatureHelper.KEY_USE_GPS_LOCATION, false)) {
                statusPref.setSummary(
                        "GPS is enabled, but no GPS fix or permission is available yet and no manual coordinates are set.\n"
                                + "Time zone: " + tzId + " (" + tzOrigin + ")");
            } else {
                statusPref.setSummary(
                        "Not configured — sunrise and sunset cannot be calculated until you enter latitude & longitude or enable GPS.\n"
                                + "Time zone: " + tzId + " (" + tzOrigin + ")");
            }
        }
    }

    private void bindRuntimePermission(String key, String[] permissions) {
        Preference pref = findPreference(key);
        if (pref == null) {
            return;
        }
        pref.setOnPreferenceClickListener(p -> {
            if (isAnyPermissionGranted(permissions)) {
                Toast.makeText(requireContext(), "Already granted", Toast.LENGTH_SHORT).show();
            } else {
                lastRequestedPermission = permissions[0];
                runtimePermissionLauncher.launch(permissions);
            }
            return true;
        });
    }

    private void updatePermissionsStatuses() {
        int[] counts = countGrantedPermissions();
        Preference introPref = findPreference("pref_permissions_intro");
        if (introPref != null) {
            introPref.setTitle(counts[0] == counts[1]
                    ? "All " + counts[1] + " permissions granted ✓"
                    : counts[0] + " of " + counts[1] + " permissions granted");
        }

        boolean hasAllFiles = fileIndexer != null && fileIndexer.hasStoragePermission();
        setPermissionSummary("pref_perm_all_files", hasAllFiles,
                "Granted ✓ — Used to scan and index device files for search",
                "Needed to scan and index device files. Tap to grant.");

        setPermissionSummary("pref_perm_microphone",
                isPermissionGranted(Manifest.permission.RECORD_AUDIO),
                "Granted ✓ — Used for voice search, assistant, and speech recognition",
                "Used for voice search and assistant. Tap to grant.");

        setPermissionSummary("pref_perm_camera",
                isPermissionGranted(Manifest.permission.CAMERA),
                "Granted ✓ — Used by Miqu Lens for visual search and OCR",
                "Used by Miqu Lens for visual search and OCR. Tap to grant.");

        setPermissionSummary("pref_perm_contacts",
                isPermissionGranted(Manifest.permission.READ_CONTACTS),
                "Granted ✓ — Shows matching contacts in search suggestions",
                "Used to search your contacts. Tap to grant.");

        setPermissionSummary("pref_perm_sms",
                isPermissionGranted(Manifest.permission.READ_SMS),
                "Granted ✓ — Shows matching SMS messages in search suggestions",
                "Used to search your SMS messages. Tap to grant.");

        setPermissionSummary("pref_perm_phone",
                isPermissionGranted(Manifest.permission.CALL_PHONE),
                "Granted ✓ — Enables one-tap calling from contact suggestions",
                "Used for one-tap calling from contacts. Tap to grant.");

        setPermissionSummary("pref_perm_location",
                isAnyPermissionGranted(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                }),
                "Granted ✓ — Used for sunrise and sunset calculation when GPS is enabled",
                "Used for sunrise and sunset calculation when GPS is enabled. Tap to grant.");

        boolean notifGranted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? isPermissionGranted(Manifest.permission.POST_NOTIFICATIONS)
                : NotificationManagerCompat.from(requireContext()).areNotificationsEnabled();
        setPermissionSummary("pref_perm_notifications",
                notifGranted,
                "Granted ✓ — Shows file indexing progress and assistant status",
                "Used for file indexing progress. Tap to grant.");

        Preference termuxPref = findPreference("pref_perm_termux");
        if (termuxPref != null) {
            if (!isPackageInstalled("com.termux")) {
                termuxPref.setSummary("Optional — Termux is not installed");
            } else {
                setPermissionSummary("pref_perm_termux",
                        isPermissionGranted("com.termux.permission.RUN_COMMAND"),
                        "Granted ✓ — Allows running Termux commands from assistant",
                        "Optional: allows running Termux commands. Tap to grant.");
            }
        }
    }

    private void setPermissionSummary(String key, boolean granted, String grantedText, String missingText) {
        Preference pref = findPreference(key);
        if (pref != null) {
            pref.setSummary(granted ? grantedText : missingText);
        }
    }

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
            if (isPermissionGranted(perm)) {
                return true;
            }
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

    private void setupAssistantPreferences() {
        Preference defaultAssistantPref = findPreference("pref_assistant_default");
        if (defaultAssistantPref != null) {
            defaultAssistantPref.setOnPreferenceClickListener(p -> {
                openDefaultAssistantSettings();
                return true;
            });
        }

        bindActionDefaultPreference("pref_assistant_hands_free", RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE);
        bindActionDefaultPreference("pref_assistant_voice_command", Intent.ACTION_VOICE_COMMAND);
        bindActionDefaultPreference("pref_assistant_web_search", RecognizerIntent.ACTION_WEB_SEARCH);
        updateAssistantStatuses();
    }

    private void bindActionDefaultPreference(String key, String action) {
        Preference pref = findPreference(key);
        if (pref == null) {
            return;
        }
        pref.setOnPreferenceClickListener(p -> {
            handleActionDefaultClick(action);
            return true;
        });
    }

    private void updateAssistantStatuses() {
        boolean defaultAssistant = isDefaultAssistant(requireContext());
        boolean handsFree = isActionDefaultMiqu(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE);
        boolean webSearch = isActionDefaultMiqu(RecognizerIntent.ACTION_WEB_SEARCH);
        boolean voiceCommand = isActionDefaultMiqu(Intent.ACTION_VOICE_COMMAND);
        int done = (defaultAssistant ? 1 : 0)
                + (handsFree ? 1 : 0)
                + (webSearch ? 1 : 0)
                + (voiceCommand ? 1 : 0);

        Preference introPref = findPreference("pref_assistant_intro");
        if (introPref != null) {
            introPref.setTitle(done == 4
                    ? "All 4 triggers configured ✓"
                    : done + " of 4 triggers configured");
            introPref.setSummary(done == 4
                    ? "Corner swipe, lockscreen, and headset long-press triggers all point directly to Miqu."
                    : "Android uses separate defaults for corner swipe, lockscreen, and headset buttons. Tap each item below to prevent hidden system pickers.");
        }

        Preference defaultAssistantPref = findPreference("pref_assistant_default");
        if (defaultAssistantPref != null) {
            defaultAssistantPref.setSummary(defaultAssistant
                    ? "Configured ✓ — Corner swipe & lockscreen assistant open Miqu"
                    : "Required for corner swipe & lockscreen assistant. Tap to choose Miqu in system settings.");
        }
        updateActionDefaultSummary(
                "pref_assistant_hands_free",
                RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE,
                "Voice input starts directly when screen is off or locked",
                "Prevents invisible lockscreen picker. Tap to choose Miqu → Always.");
        updateActionDefaultSummary(
                "pref_assistant_web_search",
                RecognizerIntent.ACTION_WEB_SEARCH,
                "Launches Miqu voice search directly when unlocked",
                "Used when pressing headset button while unlocked. Tap to choose Miqu → Always.");
        updateActionDefaultSummary(
                "pref_assistant_voice_command",
                Intent.ACTION_VOICE_COMMAND,
                "Launches Miqu directly for Bluetooth voice commands",
                "Used by some Bluetooth headsets. Tap to choose Miqu → Always.");
    }

    private void updateActionDefaultSummary(
            String key,
            String action,
            String configuredDetail,
            String pickerPrompt) {
        Preference pref = findPreference(key);
        if (pref == null) {
            return;
        }
        Context context = requireContext();
        PackageManager pm = context.getPackageManager();
        ResolveInfo info = pm.resolveActivity(new Intent(action), PackageManager.MATCH_DEFAULT_ONLY);
        if (info == null || info.activityInfo == null) {
            pref.setSummary("No handler available on this device");
        } else if (context.getPackageName().equals(info.activityInfo.packageName)) {
            pref.setSummary("Configured ✓ — " + configuredDetail);
        } else if ("android".equals(info.activityInfo.packageName) || info.match == 0) {
            pref.setSummary(pickerPrompt);
        } else {
            CharSequence label = info.loadLabel(pm);
            pref.setSummary("Currently set to " + label + ". Tap to clear its defaults, then choose Miqu → Always.");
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
            Toast.makeText(context, "Already set to Miqu", Toast.LENGTH_SHORT).show();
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
                .setMessage("Currently set to " + label + ".\n\nOpen App Info → Open by default (or Defaults) → Clear defaults, then return here and tap this option again to choose Miqu → Always.")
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

    private SharedPreferences getPrefs() {
        return requireContext().getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
    }

    private interface OnListOptionSelected {
        void onSelected(int position);
    }

    private void showListPickerSheet(
            @NonNull String title,
            @Nullable CharSequence[] entries,
            int selectedIndex,
            @NonNull OnListOptionSelected listener) {
        if (entries == null || entries.length == 0) {
            return;
        }
        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        View sheetView = getLayoutInflater().inflate(R.layout.dialog_settings_picker, null);
        dialog.setContentView(sheetView);

        TextView titleView = sheetView.findViewById(R.id.textPickerTitle);
        titleView.setText(title);

        RecyclerView recyclerView = sheetView.findViewById(R.id.recyclerPickerOptions);
        recyclerView.setAdapter(new RecyclerView.Adapter<PickerOptionHolder>() {
            @NonNull
            @Override
            public PickerOptionHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                View itemView = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_settings_picker, parent, false);
                return new PickerOptionHolder(itemView);
            }

            @Override
            public void onBindViewHolder(@NonNull PickerOptionHolder holder, int position) {
                boolean isSelected = position == selectedIndex;
                holder.label.setText(entries[position]);
                holder.checkIcon.setVisibility(isSelected ? View.VISIBLE : View.GONE);

                int bgColor = isSelected
                        ? MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorPrimaryContainer)
                        : Color.TRANSPARENT;
                int textColor = isSelected
                        ? MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnPrimaryContainer)
                        : MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnSurface);

                holder.card.setCardBackgroundColor(bgColor);
                holder.label.setTextColor(textColor);
                holder.card.setOnClickListener(v -> {
                    dialog.dismiss();
                    listener.onSelected(position);
                });
            }

            @Override
            public int getItemCount() {
                return entries.length;
            }
        });

        dialog.show();
    }

    private static class PickerOptionHolder extends RecyclerView.ViewHolder {
        final MaterialCardView card;
        final TextView label;
        final ImageView checkIcon;

        PickerOptionHolder(@NonNull View itemView) {
            super(itemView);
            card = itemView.findViewById(R.id.cardOption);
            label = itemView.findViewById(R.id.textOptionLabel);
            checkIcon = itemView.findViewById(R.id.iconOptionSelected);
        }
    }

    private static class Material3PreferenceGroupAdapter extends PreferenceGroupAdapter {

        Material3PreferenceGroupAdapter(@NonNull PreferenceScreen preferenceGroup) {
            super(preferenceGroup);
        }

        @Override
        public void onBindViewHolder(@NonNull PreferenceViewHolder holder, int position) {
            super.onBindViewHolder(holder, position);
            Preference pref = getItem(position);
            View itemView = holder.itemView;
            float density = itemView.getResources().getDisplayMetrics().density;

            if (pref instanceof PreferenceCategory) {
                itemView.setBackground(null);
                int hPad = Math.round(8f * density);
                int topPad = Math.round((position == 0 ? 4f : 16f) * density);
                int bottomPad = Math.round(6f * density);
                itemView.setPadding(hPad, topPad, hPad, bottomPad);
                TextView title = (TextView) holder.findViewById(android.R.id.title);
                if (title != null) {
                    title.setTextColor(MaterialColors.getColor(itemView, androidx.appcompat.R.attr.colorPrimary));
                    title.setTextSize(13f);
                    title.setLetterSpacing(0.03f);
                }
                return;
            }

            boolean isFirstInGroup = position == 0 || (getItem(position - 1) instanceof PreferenceCategory);
            boolean isLastInGroup = position == getItemCount() - 1 || (getItem(position + 1) instanceof PreferenceCategory);

            float outerRadius = 24f * density;
            float innerRadius = 4f * density;
            float topR = isFirstInGroup ? outerRadius : innerRadius;
            float bottomR = isLastInGroup ? outerRadius : innerRadius;

            ShapeAppearanceModel shape = ShapeAppearanceModel.builder()
                    .setTopLeftCornerSize(topR)
                    .setTopRightCornerSize(topR)
                    .setBottomLeftCornerSize(bottomR)
                    .setBottomRightCornerSize(bottomR)
                    .build();

            MaterialShapeDrawable bgDrawable = new MaterialShapeDrawable(shape);
            int cardColor = MaterialColors.getColor(itemView, com.google.android.material.R.attr.colorSurfaceContainerLow);
            bgDrawable.setFillColor(ColorStateList.valueOf(cardColor));

            int rippleColor = MaterialColors.getColor(itemView, androidx.appcompat.R.attr.colorControlHighlight);
            RippleDrawable ripple = new RippleDrawable(ColorStateList.valueOf(rippleColor), bgDrawable, bgDrawable);
            itemView.setBackground(ripple);
            itemView.setClipToOutline(true);

            int hPad = Math.round(16f * density);
            int vPad = Math.round(14f * density);
            itemView.setPadding(hPad, vPad, hPad, vPad);

            ViewGroup.LayoutParams lp = itemView.getLayoutParams();
            if (lp instanceof RecyclerView.LayoutParams) {
                RecyclerView.LayoutParams rlp = (RecyclerView.LayoutParams) lp;
                rlp.topMargin = Math.round((isFirstInGroup ? 2f : 1f) * density);
                rlp.bottomMargin = Math.round((isLastInGroup ? 8f : 1f) * density);
                itemView.setLayoutParams(rlp);
            }

            View iconView = holder.findViewById(android.R.id.icon);
            if (iconView instanceof ImageView) {
                int tint = MaterialColors.getColor(itemView, com.google.android.material.R.attr.colorOnSecondaryContainer);
                ((ImageView) iconView).setImageTintList(ColorStateList.valueOf(tint));
            }
        }
    }
}
