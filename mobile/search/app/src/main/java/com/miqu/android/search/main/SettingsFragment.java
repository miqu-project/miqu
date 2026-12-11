package com.miqu.android.search.main;

import com.miqu.android.search.lens.TessDataManager;
import com.miqu.android.search.textprocessors.define.DictionaryApiClient;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.EditTextPreference;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.miqu.android.search.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;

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
                result -> updateFileIndexingStatus()
        );
        readStoragePermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> updateFileIndexingStatus()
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
        } else {
            setPreferencesFromResource(R.xml.root_preferences, rootKey);
            updateRootSummaries();
        }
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
            boolean ddEnabled = prefs.getBoolean("news_source_dd_news", true);
            boolean bbcEnabled = prefs.getBoolean("news_source_bbc_news", true);
            int sourceCount = (ddEnabled ? 1 : 0) + (bbcEnabled ? 1 : 0);
            newsPref.setSummary(showFeed
                    ? "Home feed enabled • " + sourceCount + (sourceCount == 1 ? " source" : " sources")
                    : "Home feed hidden");
        }
    }

    private void setupFileIndexing() {
        Preference permissionPref = findPreference("pref_file_storage_permission");
        if (permissionPref != null) {
            permissionPref.setOnPreferenceClickListener(preference -> {
                requestStoragePermission();
                return true;
            });
        }

        Preference reindexPref = findPreference("pref_reindex_files");
        if (reindexPref != null) {
            reindexPref.setOnPreferenceClickListener(preference -> {
                if (!fileIndexer.hasStoragePermission()) {
                    Toast.makeText(requireContext(), "Grant all files access first", Toast.LENGTH_SHORT).show();
                    requestStoragePermission();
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
        boolean hasPermission = fileIndexer.hasStoragePermission();
        Preference permissionPref = findPreference("pref_file_storage_permission");
        if (permissionPref != null) {
            permissionPref.setSummary(hasPermission
                    ? "Permission granted"
                    : "Required to index device files — tap to grant");
        }

        Preference reindexPref = findPreference("pref_reindex_files");
        if (reindexPref != null && reindexPref.isEnabled()) {
            int count = fileIndexer.getFileCount();
            reindexPref.setSummary(count > 0
                    ? "Indexed files: " + count + " — tap to refresh"
                    : "Not indexed yet — tap to scan");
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
        Preference ddPref = findPreference("news_source_dd_news");
        if (ddPref != null) {
            ddPref.setOnPreferenceChangeListener(sourceChangeListener);
        }
        Preference bbcPref = findPreference("news_source_bbc_news");
        if (bbcPref != null) {
            bbcPref.setOnPreferenceChangeListener(sourceChangeListener);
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
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(title)
                    .setSingleChoiceItems(entries, checkedIndex, (dialog, which) -> {
                        if (which >= 0 && entryValues != null && which < entryValues.length) {
                            String value = entryValues[which].toString();
                            if (listPreference.callChangeListener(value)) {
                                listPreference.setValue(value);
                            }
                        }
                        dialog.dismiss();
                    })
                    .setNegativeButton(listPreference.getNegativeButtonText(), null)
                    .show();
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

    private SharedPreferences getPrefs() {
        return requireContext().getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
    }
}
